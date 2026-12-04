// SPDX-FileCopyrightText: 2026 RCSX2 contributors
// SPDX-License-Identifier: GPL-3.0+
//
// Ponte JNI do core do PCSX2 (Kotlin: app.embersx.core.Ps2Core).
//
// M0.2 — plataforma: JNI_OnLoad próprio (o do SDL foi renomeado em build-deps.sh), log -> logcat,
//        pastas vindas do app, checagem de hardware, thread da CPU emulada.
// M0.3 — API mínima: init, loadBios, bootGame, pause, resume, stop, setSurface, sendInput.
//
// Modelo de threads: toda chamada que mexe na VM vira um comando na fila da thread da CPU.
// Com a VM rodando, a thread fica dentro de VMManager::Execute() e a fila é atendida a cada
// VSYNC por Host::PumpMessagesOnCPUThread(); parada, a thread espera comandos.

#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <unistd.h>

#include <array>
#include <atomic>
#include <condition_variable>
#include <deque>
#include <functional>
#include <future>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "common/Console.h"
#include "common/Error.h"
#include "common/FileSystem.h"
#include "common/MemorySettingsInterface.h"
#include "common/Path.h"

#include "pcsx2/PrecompiledHeader.h"

#include "pcsx2/CDVD/CDVD.h"
#include "pcsx2/Config.h"
#include "pcsx2/Host.h"
#include "pcsx2/MTGS.h"
#include "pcsx2/GS/GS.h"
#include "pcsx2/PerformanceMetrics.h"
#include "pcsx2/SaveState.h"
#include "pcsx2/ImGui/ImGuiManager.h"
#include "pcsx2/SIO/Pad/Pad.h"
#include "pcsx2/SIO/Pad/PadDualshock2.h"
#include "pcsx2/VMManager.h"
#include "pcsx2/ps2/BiosTools.h"

#include "svnrev.h"

// arm64/iR5900-arm64.cpp (ARMSX2 port): EE instruction groups forced to the interpreter.
bool RecFallbackConfigure(const char* list, std::string* error);

namespace
{
	constexpr const char* kTag = "PS2Core";

	JavaVM* s_vm = nullptr;
	MemorySettingsInterface s_settings;

	// ---- thread da CPU e fila de comandos ----
	std::mutex s_mutex;
	std::condition_variable s_cv;
	std::thread s_cpu_thread;
	std::thread::id s_cpu_thread_id;
	std::deque<std::function<void()>> s_commands;
	bool s_cpu_ready = false;
	bool s_cpu_ok = false;

	// ---- disco aberto via SAF (fd mantido aberto enquanto a VM existir) ----
	int s_disc_fd = -1;
	// Pasta no armazenamento interno: o externo (Android/data, FUSE) não aceita links simbólicos.
	std::string s_scratch_dir;

	// ---- superfície de vídeo: ANativeWindow da SurfaceView (uma referência nossa) ----
	std::mutex s_window_mutex;
	ANativeWindow* s_window = nullptr;

	WindowInfo CurrentWindowInfo()
	{
		std::lock_guard<std::mutex> lock(s_window_mutex);
		WindowInfo wi;  // Surfaceless se não houver superfície
		if (s_window)
		{
			wi.type = WindowInfo::Type::Android;
			wi.window_handle = s_window;
			wi.surface_width = static_cast<u32>(ANativeWindow_getWidth(s_window));
			wi.surface_height = static_cast<u32>(ANativeWindow_getHeight(s_window));
			wi.surface_scale = 1.0f;
		}
		return wi;
	}

	// ---- entrada: último estado de cada porta, aplicado no pad a cada VSYNC ----
	struct PadInput
	{
		std::atomic<uint32_t> buttons{0};
		std::array<std::atomic<float>, 4> axes{};  // lx, ly, rx, ry em -1..1
	};
	std::array<PadInput, 2> s_pads;
	std::atomic<bool> s_input_dirty{false};

	void LogcatCallback(LOGLEVEL level, ConsoleColors color, std::string_view message)
	{
		int prio = ANDROID_LOG_INFO;
		switch (level)
		{
			case LOGLEVEL_ERROR: prio = ANDROID_LOG_ERROR; break;
			case LOGLEVEL_WARNING: prio = ANDROID_LOG_WARN; break;
			case LOGLEVEL_INFO: prio = ANDROID_LOG_INFO; break;
			case LOGLEVEL_DEV: prio = ANDROID_LOG_DEBUG; break;
			default: prio = ANDROID_LOG_VERBOSE; break;
		}
		while (!message.empty() && (message.back() == '\n' || message.back() == '\r'))
			message.remove_suffix(1);
		__android_log_print(prio, kTag, "%.*s", static_cast<int>(message.size()), message.data());
	}

	std::string ToString(JNIEnv* env, jstring s)
	{
		if (!s)
			return {};
		const char* c = env->GetStringUTFChars(s, nullptr);
		std::string out = c ? c : "";
		if (c)
			env->ReleaseStringUTFChars(s, c);
		return out;
	}

	jstring ErrorOrNull(JNIEnv* env, const std::string& err)
	{
		if (err.empty())
			return nullptr;
		__android_log_print(ANDROID_LOG_ERROR, kTag, "%s", err.c_str());
		return env->NewStringUTF(err.c_str());
	}

	bool OnCPUThread() { return std::this_thread::get_id() == s_cpu_thread_id; }

	void ProcessCommands()
	{
		std::deque<std::function<void()>> pending;
		{
			std::lock_guard<std::mutex> lock(s_mutex);
			pending.swap(s_commands);
		}
		for (auto& cmd : pending)
			cmd();
	}

	// Executa fn na thread da CPU e espera o resultado (string vazia = sucesso), no máximo
	// timeout_s segundos: um comando preso não pode travar quem chamou (UI/Kotlin).
	std::string RunOnCPUThreadSync(const char* what, std::function<std::string()> fn, int timeout_s = 10)
	{
		if (!s_cpu_thread.joinable())
			return "Core não inicializado.";
		if (OnCPUThread())
			return fn();
		auto task = std::make_shared<std::packaged_task<std::string()>>([what, fn = std::move(fn)]() {
			DEV_LOG("[cmd] {}: início na thread da CPU", what);
			std::string r = fn();
			DEV_LOG("[cmd] {}: fim{}", what, r.empty() ? "" : " (erro: " + r + ")");
			return r;
		});
		auto result = task->get_future();
		{
			std::lock_guard<std::mutex> lock(s_mutex);
			s_commands.emplace_back([task]() { (*task)(); });
		}
		s_cv.notify_all();
		if (result.wait_for(std::chrono::seconds(timeout_s)) != std::future_status::ready)
		{
			ERROR_LOG("[cmd] {}: sem resposta da thread da CPU em {} s (estado da VM: {})", what, timeout_s,
				static_cast<int>(VMManager::GetState()));
			return fmt::format("Tempo esgotado: a thread da CPU não respondeu a '{}' em {} s.", what, timeout_s);
		}
		return result.get();
	}

	void ApplyPadInput()
	{
		if (!s_input_dirty.exchange(false) || !VMManager::HasValidVM())
			return;

		// Bits iguais a ember::PadButton (app/src/main/cpp/core/common.h).
		static constexpr std::array<std::pair<uint32_t, u32>, 16> kButtons = {{
			{1u << 0, PadDualshock2::Inputs::PAD_SELECT},
			{1u << 1, PadDualshock2::Inputs::PAD_L3},
			{1u << 2, PadDualshock2::Inputs::PAD_R3},
			{1u << 3, PadDualshock2::Inputs::PAD_START},
			{1u << 4, PadDualshock2::Inputs::PAD_UP},
			{1u << 5, PadDualshock2::Inputs::PAD_RIGHT},
			{1u << 6, PadDualshock2::Inputs::PAD_DOWN},
			{1u << 7, PadDualshock2::Inputs::PAD_LEFT},
			{1u << 8, PadDualshock2::Inputs::PAD_L2},
			{1u << 9, PadDualshock2::Inputs::PAD_R2},
			{1u << 10, PadDualshock2::Inputs::PAD_L1},
			{1u << 11, PadDualshock2::Inputs::PAD_R1},
			{1u << 12, PadDualshock2::Inputs::PAD_TRIANGLE},
			{1u << 13, PadDualshock2::Inputs::PAD_CIRCLE},
			{1u << 14, PadDualshock2::Inputs::PAD_CROSS},
			{1u << 15, PadDualshock2::Inputs::PAD_SQUARE},
		}};

		for (u32 port = 0; port < s_pads.size(); port++)
		{
			const uint32_t b = s_pads[port].buttons.load();
			for (const auto& [bit, bind] : kButtons)
				Pad::SetControllerState(port, bind, (b & bit) ? 1.0f : 0.0f);

			const float lx = s_pads[port].axes[0], ly = s_pads[port].axes[1];
			const float rx = s_pads[port].axes[2], ry = s_pads[port].axes[3];
			Pad::SetControllerState(port, PadDualshock2::Inputs::PAD_L_LEFT, lx < 0 ? -lx : 0.0f);
			Pad::SetControllerState(port, PadDualshock2::Inputs::PAD_L_RIGHT, lx > 0 ? lx : 0.0f);
			Pad::SetControllerState(port, PadDualshock2::Inputs::PAD_L_UP, ly < 0 ? -ly : 0.0f);
			Pad::SetControllerState(port, PadDualshock2::Inputs::PAD_L_DOWN, ly > 0 ? ly : 0.0f);
			Pad::SetControllerState(port, PadDualshock2::Inputs::PAD_R_LEFT, rx < 0 ? -rx : 0.0f);
			Pad::SetControllerState(port, PadDualshock2::Inputs::PAD_R_RIGHT, rx > 0 ? rx : 0.0f);
			Pad::SetControllerState(port, PadDualshock2::Inputs::PAD_R_UP, ry < 0 ? -ry : 0.0f);
			Pad::SetControllerState(port, PadDualshock2::Inputs::PAD_R_DOWN, ry > 0 ? ry : 0.0f);
		}
	}

	void CloseDisc()
	{
		if (s_disc_fd >= 0)
		{
			close(s_disc_fd);
			s_disc_fd = -1;
		}
	}

	void ShutdownVM()
	{
		// HasValidVM() não cobre Stopping: checar o estado diretamente, senão a VM nunca desliga.
		if (VMManager::GetState() != VMState::Shutdown)
			VMManager::Shutdown(false);
		CloseDisc();
	}

	void CPUThreadMain()
	{
		s_cpu_thread_id = std::this_thread::get_id();
		const bool ok = VMManager::Internal::CPUThreadInitialize();
		{
			std::lock_guard<std::mutex> lock(s_mutex);
			s_cpu_ready = true;
			s_cpu_ok = ok;
		}
		s_cv.notify_all();
		if (ok)
		{
			INFO_LOG("Thread da CPU inicializada.");
			VMManager::ApplySettings();
			for (;;)
			{
				ProcessCommands();
				const VMState state = VMManager::GetState();
				if (state == VMState::Running)
				{
					VMManager::Execute();  // volta quando o estado deixa de ser Running
					continue;
				}
				if (state == VMState::Stopping)
				{
					ShutdownVM();
					continue;
				}
				// A thread vive o processo todo: o Android encerra o processo sem avisar o app.
				std::unique_lock<std::mutex> lock(s_mutex);
				s_cv.wait_for(lock, std::chrono::milliseconds(100), [] { return !s_commands.empty(); });
				lock.unlock();
				VMManager::IdlePollUpdate();
			}
		}
	}

	// ------------------------------------------------------------------ API

	std::string Initialize(const std::string& data_dir, const std::string& resources_dir, const std::string& scratch_dir)
	{
		if (s_cpu_thread.joinable())
			return {};
		s_scratch_dir = scratch_dir;

		Log::SetHostOutputLevel(LOGLEVEL_DEV, LogcatCallback);
		INFO_LOG("PCSX2 {} — Android arm64, interpretadores", GIT_REV);

		if (!FileSystem::EnsureDirectoryExists(data_dir.c_str(), true))
			return "Não foi possível criar a pasta de dados: " + data_dir;

		EmuFolders::AppRoot = data_dir;
		EmuFolders::DataRoot = data_dir;
		EmuFolders::Settings = Path::Combine(data_dir, "inis");
		EmuFolders::Resources = resources_dir;
		INFO_LOG("Dados: {}  Recursos: {}", EmuFolders::DataRoot, EmuFolders::Resources);

		const char* hw_error = nullptr;
		if (!VMManager::PerformEarlyHardwareChecks(&hw_error))
			return hw_error ? hw_error : "Falha na checagem de hardware.";

		// O frontend precisa informar as fontes do ImGui (texto na tela); sem isso o GS não abre.
		// FontInfo guarda só um span: o arquivo fica mapeado durante toda a vida do processo.
		{
			const std::string roboto = Path::Combine(resources_dir, "fonts/Roboto-Regular.ttf");
			const std::span<const u8> data = FileSystem::MapBinaryFileForRead(roboto.c_str());
			if (data.empty())
				return "Fonte não encontrada: " + roboto + " (recursos do PCSX2 extraídos?)";
			ImGuiManager::FontInfo fi{};
			fi.data = data;
			fi.face_name = nullptr;
			fi.is_emoji_font = false;
			ImGuiManager::SetFonts({fi});
		}

		Host::Internal::SetBaseSettingsLayer(&s_settings);
		VMManager::SetDefaultSettings(s_settings, true, true, true, true, true);
		s_settings.SetBoolValue("InputSources", "SDL", false);  // entrada vem do Kotlin (sendInput)
		// Atalhos e mapeamentos de teclado do desktop não servem aqui (o pad recebe o estado direto
		// por Pad::SetControllerState) e geravam dezenas de "Invalid binding". Sem a seção, a porta 1
		// volta ao tipo padrão (DualShock 2).
		s_settings.ClearSection("Hotkeys");
		s_settings.ClearSection("Pad1");
		// O app entrega o estado do controle direto (Pad::SetControllerState) e escolhe o renderizador
		// de propósito: os avisos do PCSX2 sobre controle sem mapeamento e "configurações inseguras"
		// (Graphics API fora do automático) não se aplicam aqui.
		s_settings.SetBoolValue("Pad", "WarnUnconfigured", false);
		s_settings.SetBoolValue("EmuCore", "WarnAboutUnsafeSettings", false);
		// MTVU (VU1 numa thread própria) fica no padrão do PCSX2 (ligado com 3+ núcleos): com o VU1 ainda
		// interpretado, tirá-lo da thread do EE é um ganho grande. (O travamento ao pausar no M0.3 era o
		// renderizador Null, não o MTVU.)
		// Renderizador por software (apresenta via Vulkan; sem janela até o M0.5). O Null do PCSX2 não
		// implementa IsCoverageAlphaSupported() e aborta na primeira primitiva com AA1 (menu do BIOS).
		s_settings.SetIntValue("EmuCore/GS", "Renderer", static_cast<int>(GSRendererType::SW));
		VMManager::Internal::LoadStartupSettings();

		{
			std::lock_guard<std::mutex> lock(s_mutex);
			s_cpu_ready = s_cpu_ok = false;
			s_commands.clear();
		}
		s_cpu_thread = std::thread(CPUThreadMain);

		std::unique_lock<std::mutex> lock(s_mutex);
		s_cv.wait(lock, [] { return s_cpu_ready; });
		if (!s_cpu_ok)
		{
			lock.unlock();
			s_cpu_thread.join();
			return "VMManager::Internal::CPUThreadInitialize() falhou (veja o logcat).";
		}
		return {};
	}

	std::string LoadBios(const std::string& path, std::string* description)
	{
		u32 version = 0, region = 0;
		std::string desc, zone;
		if (!IsBIOS(path.c_str(), version, desc, region, zone))
			return "O arquivo não é um BIOS de PS2 válido: " + path;
		if (description)
			*description = desc;

		return RunOnCPUThreadSync("loadBios", [path, desc]() -> std::string {
			if (VMManager::HasValidVM())
				return "Pare a emulação antes de trocar o BIOS.";
			s_settings.SetStringValue("Folders", "Bios", std::string(Path::GetDirectory(path)).c_str());
			s_settings.SetStringValue("Filenames", "BIOS", std::string(Path::GetFileName(path)).c_str());
			VMManager::Internal::LoadStartupSettings();  // recarrega EmuFolders (pasta do BIOS)
			VMManager::ApplySettings();
			INFO_LOG("BIOS selecionado: {} ({})", desc, path);
			return {};
		});
	}

	// fd < 0: sobe só o BIOS (sem disco). Assume a posse do fd.
	std::string BootGame(int fd, const std::string& name)
	{
		return RunOnCPUThreadSync("bootGame", [fd, name]() -> std::string {
			if (VMManager::GetState() != VMState::Shutdown)
			{
				if (fd >= 0)
					close(fd);
				return "Já existe uma emulação em andamento (ou terminando).";
			}

			VMBootParameters params;
			if (fd < 0)
			{
				params.source_type = CDVD_SourceType::NoDisc;
			}
			else
			{
				// O PCSX2 escolhe o leitor pela extensão; fds do SAF não têm caminho. Um link
				// simbólico com a extensão original apontando para /proc/self/fd/N resolve.
				const std::string ext(Path::GetExtension(name));
				const std::string dir = Path::Combine(s_scratch_dir, "disc");
				FileSystem::EnsureDirectoryExists(dir.c_str(), true);
				const std::string link = Path::Combine(dir, "current." + (ext.empty() ? std::string("iso") : ext));
				unlink(link.c_str());
				if (symlink(fmt::format("/proc/self/fd/{}", fd).c_str(), link.c_str()) != 0)
				{
					close(fd);
					return "Não foi possível preparar o disco (symlink falhou).";
				}
				CloseDisc();
				s_disc_fd = fd;
				params.filename = link;
				params.source_type = CDVD_SourceType::Iso;
			}

			Error error;
			const VMBootResult result = VMManager::Initialize(params, &error);
			if (result != VMBootResult::StartupSuccess)
			{
				CloseDisc();
				const std::string desc(error.GetDescription());
				return "Falha ao iniciar a VM" + (desc.empty() ? std::string(".") : ": " + desc);
			}
			VMManager::SetState(VMState::Running);
			INFO_LOG("VM iniciada ({}).", fd < 0 ? "só BIOS" : name);
			return {};
		}, 60);
	}

	// Grava pares (seção, chave, valor) e reaplica as configurações, na thread da CPU (onde o core
	// as lê). LoadStartupSettings recarrega as pastas (EmuFolders), ApplySettings o resto.
	std::string ApplySettingsBatch(std::vector<std::array<std::string, 3>> entries)
	{
		return RunOnCPUThreadSync("applySettings", [entries = std::move(entries)]() -> std::string {
			for (const auto& [section, key, value] : entries)
			{
				s_settings.SetStringValue(section.c_str(), key.c_str(), value.c_str());
				DEV_LOG("Configuração: [{}] {} = {}", section, key, value);
			}
			VMManager::Internal::LoadStartupSettings();
			VMManager::ApplySettings();
			return {};
		});
	}

	std::string SetPaused(bool paused)
	{
		return RunOnCPUThreadSync(paused ? "pause" : "resume", [paused]() -> std::string {
			if (!VMManager::HasValidVM())
				return "Nenhuma emulação em andamento.";
			VMManager::SetPaused(paused);
			return {};
		});
	}

	std::string Stop()
	{
		return RunOnCPUThreadSync("stop", []() -> std::string {
			// Com a VM rodando, este comando é atendido dentro de Execute() (no VSYNC): desligar
			// ali é inseguro. Marca Stopping; o laço da thread desliga quando Execute() retornar.
			if (VMManager::GetState() == VMState::Running)
				VMManager::SetState(VMState::Stopping);
			else
				ShutdownVM();
			return {};
		});
	}
} // namespace

// ------------------------------------------------------------------ Host (chamados pelo core)

void Host::RunOnCPUThread(std::function<void()> function, bool block /* = false */)
{
	if (OnCPUThread())
	{
		function();
		return;
	}
	if (!block)
	{
		{
			std::lock_guard<std::mutex> lock(s_mutex);
			s_commands.emplace_back(std::move(function));
		}
		s_cv.notify_all();
		return;
	}
	// Bloqueante a pedido do core: sem prazo (o core conta com a execução).
	RunOnCPUThreadSync("Host::RunOnCPUThread", [&function]() -> std::string {
		function();
		return {};
	}, 3600);
}

std::optional<WindowInfo> Host::GetTopLevelWindowInfo()
{
	return CurrentWindowInfo();
}

std::optional<WindowInfo> Host::AcquireRenderWindow(bool recreate_window)
{
	const WindowInfo wi = CurrentWindowInfo();
	INFO_LOG("GS: janela {} ({}x{})", wi.type == WindowInfo::Type::Android ? "Android" : "Surfaceless",
		wi.surface_width, wi.surface_height);
	return wi;
}

void Host::ReleaseRenderWindow()
{
}

void Host::PumpMessagesOnCPUThread()
{
	static u32 s_vsyncs = 0;
	if (++s_vsyncs % 300 == 0)
		DEV_LOG("[vsync] {} quadros emulados", s_vsyncs);
	ProcessCommands();
	ApplyPadInput();
}

// ------------------------------------------------------------------ JNI

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void* /*reserved*/)
{
	s_vm = vm;
	return JNI_VERSION_1_6;
}

#define PS2CORE_FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_app_embersx_core_Ps2Core_##name

PS2CORE_FN(jstring, nativeVersion)(JNIEnv* env, jclass)
{
	return env->NewStringUTF(GIT_REV);
}

PS2CORE_FN(jstring, nativeInitialize)(JNIEnv* env, jclass, jstring data_dir, jstring resources_dir, jstring scratch_dir)
{
	return ErrorOrNull(env, Initialize(ToString(env, data_dir), ToString(env, resources_dir), ToString(env, scratch_dir)));
}

PS2CORE_FN(jstring, nativeLoadBios)(JNIEnv* env, jclass, jstring path)
{
	return ErrorOrNull(env, LoadBios(ToString(env, path), nullptr));
}

PS2CORE_FN(jstring, nativeBootGame)(JNIEnv* env, jclass, jint fd, jstring name)
{
	return ErrorOrNull(env, BootGame(fd, ToString(env, name)));
}

// entries = [seção0, chave0, valor0, seção1, chave1, valor1, ...]
PS2CORE_FN(jstring, nativeApplySettings)(JNIEnv* env, jclass, jobjectArray entries)
{
	const jsize n = entries ? env->GetArrayLength(entries) : 0;
	if (n % 3 != 0)
		return ErrorOrNull(env, "applySettings: número de itens precisa ser múltiplo de 3.");
	std::vector<std::array<std::string, 3>> list;
	for (jsize i = 0; i < n; i += 3)
	{
		std::array<std::string, 3> e;
		for (jsize j = 0; j < 3; j++)
		{
			auto s = static_cast<jstring>(env->GetObjectArrayElement(entries, i + j));
			e[static_cast<size_t>(j)] = ToString(env, s);
			env->DeleteLocalRef(s);
		}
		list.push_back(std::move(e));
	}
	return ErrorOrNull(env, ApplySettingsBatch(std::move(list)));
}

PS2CORE_FN(jstring, nativeSetPaused)(JNIEnv* env, jclass, jboolean paused)
{
	return ErrorOrNull(env, SetPaused(paused));
}

PS2CORE_FN(jstring, nativeStop)(JNIEnv* env, jclass)
{
	return ErrorOrNull(env, Stop());
}

// Reinicia o jogo (como o botão reset do console).
PS2CORE_FN(jstring, nativeReset)(JNIEnv* env, jclass)
{
	return ErrorOrNull(env, RunOnCPUThreadSync("reset", []() -> std::string {
		if (!VMManager::HasValidVM())
			return "Nenhuma emulação em andamento.";
		VMManager::Reset();
		return {};
	}));
}

// Save state num arquivo (síncrono: a compactação roda nesta chamada, não numa thread à parte).
PS2CORE_FN(jstring, nativeSaveState)(JNIEnv* env, jclass, jstring path)
{
	const std::string file = ToString(env, path);
	return ErrorOrNull(env, RunOnCPUThreadSync("saveState", [file]() -> std::string {
		if (!VMManager::HasValidVM())
			return "Nenhuma emulação em andamento.";
		std::string error;
		VMManager::SaveState(file.c_str(), false, false, [&error](const std::string& msg) { error = msg; });
		if (error.empty() && !FileSystem::FileExists(file.c_str()))
			error = "O save state não foi gravado.";
		return error;
	}, 60));
}

PS2CORE_FN(jstring, nativeLoadState)(JNIEnv* env, jclass, jstring path)
{
	const std::string file = ToString(env, path);
	return ErrorOrNull(env, RunOnCPUThreadSync("loadState", [file]() -> std::string {
		if (!VMManager::HasValidVM())
			return "Nenhuma emulação em andamento.";
		if (!FileSystem::FileExists(file.c_str()))
			return "Não há save state neste slot.";
		Error error;
		if (!VMManager::LoadState(file.c_str(), &error))
			return error.GetDescription().empty() ? std::string("Não foi possível carregar o save state.") : error.GetDescription();
		return {};
	}, 60));
}

// Miniatura de um save state do PCSX2: [largura, altura, 0, 0, ARGB...] (no máximo 320 de largura),
// no mesmo formato que NativeBridge.readStateThumbnail; null se o arquivo não tem captura.
PS2CORE_FN(jintArray, nativeReadStateScreenshot)(JNIEnv* env, jclass, jstring path)
{
	u32 w = 0, h = 0;
	std::vector<u32> px;
	if (!SaveState_ReadScreenshot(ToString(env, path), &w, &h, &px) || w == 0 || h == 0 || px.size() < size_t(w) * h)
		return nullptr;
	const u32 step = (w + 319) / 320;
	const u32 ow = w / step, oh = h / step;
	std::vector<jint> out(4 + size_t(ow) * oh);
	out[0] = static_cast<jint>(ow);
	out[1] = static_cast<jint>(oh);
	for (u32 y = 0; y < oh; y++)
	{
		for (u32 x = 0; x < ow; x++)
		{
			const u32 p = px[size_t(y * step) * w + x * step]; // RGBA na memória = 0xAABBGGRR
			out[4 + size_t(y) * ow + x] = static_cast<jint>(0xFF000000u | ((p & 0xFFu) << 16) | (p & 0xFF00u) | ((p >> 16) & 0xFFu));
		}
	}
	jintArray arr = env->NewIntArray(static_cast<jsize>(out.size()));
	env->SetIntArrayRegion(arr, 0, static_cast<jsize>(out.size()), out.data());
	return arr;
}

// FPS, velocidade (%), resolução interna (largura, altura) e tempo médio de quadro (ms).
PS2CORE_FN(jfloatArray, nativeGetStats)(JNIEnv* env, jclass)
{
	float v[5] = {};
	if (VMManager::GetState() == VMState::Running || VMManager::GetState() == VMState::Paused)
	{
		v[0] = PerformanceMetrics::GetFPS();
		v[1] = PerformanceMetrics::GetSpeed();
		int w = 0, h = 0;
		GSgetInternalResolution(&w, &h);
		v[2] = static_cast<float>(w);
		v[3] = static_cast<float>(h);
		v[4] = PerformanceMetrics::GetAverageFrameTime();
	}
	jfloatArray arr = env->NewFloatArray(5);
	env->SetFloatArrayRegion(arr, 0, 5, v);
	return arr;
}

// Diagnóstico do JIT do EE: grupos de instruções (ex.: "arith,branch") forçados ao interpretador.
PS2CORE_FN(jstring, nativeSetRecFallback)(JNIEnv* env, jclass, jstring groups)
{
	const std::string list = ToString(env, groups);
	return ErrorOrNull(env, RunOnCPUThreadSync("setRecFallback", [list]() -> std::string {
		std::string err;
		if (!RecFallbackConfigure(list.c_str(), &err))
			return "Grupos inválidos: " + err;
		return {};
	}));
}

// CRC do ELF em execução (0 até o BIOS carregar o jogo).
PS2CORE_FN(jint, nativeGetGameCrc)(JNIEnv*, jclass)
{
	return static_cast<jint>(VMManager::GetCurrentCRC());
}

PS2CORE_FN(jint, nativeGetState)(JNIEnv*, jclass)
{
	return static_cast<jint>(VMManager::GetState());
}

// Chamado pela UI em surfaceCreated/Changed (superfície) e surfaceDestroyed (null). Ao retornar,
// o GS já não usa a janela anterior (exigência do Android para surfaceDestroyed).
PS2CORE_FN(void, nativeSetSurface)(JNIEnv* env, jclass, jobject surface)
{
	ANativeWindow* next = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
	ANativeWindow* old;
	{
		std::lock_guard<std::mutex> lock(s_window_mutex);
		old = s_window;
		s_window = next;
	}

	if (next && next == old)
	{
		// Mesma janela (surfaceChanged): só o tamanho pode ter mudado.
		ANativeWindow_release(next);  // descarta a referência extra
		const u32 w = static_cast<u32>(ANativeWindow_getWidth(next));
		const u32 h = static_cast<u32>(ANativeWindow_getHeight(next));
		if (s_cpu_thread.joinable())
		{
			RunOnCPUThreadSync("resizeSurface", [w, h]() -> std::string {
				if (MTGS::IsOpen())
					MTGS::ResizeDisplayWindow(w, h, 1.0f);
				return {};
			});
		}
		return;
	}

	// O MTGS só aceita comandos da thread da CPU (fila com um único produtor).
	if (s_cpu_thread.joinable())
	{
		RunOnCPUThreadSync("setSurface", []() -> std::string {
			if (MTGS::IsOpen())
			{
				MTGS::UpdateDisplayWindow();  // o GS chama Host::AcquireRenderWindow de novo
				MTGS::WaitGS(false);          // e larga a janela antiga antes de seguirmos
			}
			return {};
		});
	}
	if (old)
		ANativeWindow_release(old);
	INFO_LOG("Superfície {}.", next ? "recebida" : "removida");
}

PS2CORE_FN(void, nativeSendInput)(JNIEnv*, jclass, jint port, jint buttons, jfloat lx, jfloat ly, jfloat rx, jfloat ry)
{
	if (port < 0 || port >= static_cast<jint>(s_pads.size()))
		return;
	PadInput& p = s_pads[static_cast<size_t>(port)];
	p.buttons = static_cast<uint32_t>(buttons);
	p.axes[0] = lx;
	p.axes[1] = ly;
	p.axes[2] = rx;
	p.axes[3] = ry;
	s_input_dirty = true;
}
