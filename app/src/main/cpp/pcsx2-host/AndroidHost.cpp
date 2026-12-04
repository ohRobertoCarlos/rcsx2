// SPDX-FileCopyrightText: 2002-2026 PCSX2 Dev Team, 2026 RCSX2 contributors
// SPDX-License-Identifier: GPL-3.0+
//
// Host do PCSX2 para Android: implementa os callbacks Host::* que o core espera do frontend.
// Derivado dos stubs de core/pcsx2-gsrunner/Main.cpp. No M0.1 tudo é stub (o objetivo é linkar
// a libcore.so completa); janela, entrada e log no logcat entram no M0.2/M0.3.

#include <algorithm>
#include <cstring>
#include <functional>
#include <optional>
#include <string>

#include "fmt/format.h"

#include "common/Assertions.h"
#include "common/Console.h"
#include "common/ProgressCallback.h"
#include "common/SmallString.h"
#include "common/WindowInfo.h"

#include "pcsx2/PrecompiledHeader.h"

#include "pcsx2/Achievements.h"
#include "pcsx2/GS/GS.h"
#include "pcsx2/ImGui/FullscreenUI.h"
#include "pcsx2/ImGui/ImGuiFullscreen.h"
#include "pcsx2/ImGui/ImGuiManager.h"
#include "pcsx2/Host.h"
#include "pcsx2/Input/InputManager.h"
#include "pcsx2/VMManager.h"

#include "svnrev.h"

// ------------------------------------------------------------------------------------------
// Configurações e interface
// ------------------------------------------------------------------------------------------

void Host::CommitBaseSettingChanges() {}
void Host::LoadSettings(SettingsInterface& si, std::unique_lock<std::mutex>& lock) {}
void Host::CheckForSettingsChanges(const Pcsx2Config& old_config) {}
bool Host::RequestResetSettings(bool folders, bool core, bool controllers, bool hotkeys, bool ui) { return false; }
void Host::SetDefaultUISettings(SettingsInterface& si) {}
bool Host::LocaleCircleConfirm() { return false; }

std::unique_ptr<ProgressCallback> Host::CreateHostProgressCallback()
{
	return ProgressCallback::CreateNullProgressCallback();
}

void Host::ReportInfoAsync(const std::string_view title, const std::string_view message)
{
	INFO_LOG("ReportInfoAsync: {}: {}", title, message);
}

void Host::ReportErrorAsync(const std::string_view title, const std::string_view message)
{
	ERROR_LOG("ReportErrorAsync: {}: {}", title, message);
}

void Host::OpenURL(const std::string_view url) {}
bool Host::CopyTextToClipboard(const std::string_view text) { return false; }
std::string Host::GetTextFromClipboard() { return {}; }
void Host::BeginTextInput() {}
void Host::EndTextInput() {}

// ------------------------------------------------------------------------------------------
// Janela de renderização (M0.5: ANativeWindow da SurfaceView)
// ------------------------------------------------------------------------------------------

// Host::GetTopLevelWindowInfo / AcquireRenderWindow / ReleaseRenderWindow: em AndroidJni.cpp
// (a janela é a ANativeWindow da SurfaceView, entregue por setSurface).
void Host::BeginPresentFrame() {}
void Host::RequestResizeHostDisplay(s32 width, s32 height) {}
bool Host::IsFullscreen() { return true; }
void Host::SetFullscreen(bool enabled) {}

// ------------------------------------------------------------------------------------------
// Entrada (M0.6: gamepad/toque vindos do Kotlin)
// ------------------------------------------------------------------------------------------

void Host::OnInputDeviceConnected(const std::string_view identifier, const std::string_view device_name) {}
void Host::OnInputDeviceDisconnected(const InputBindingKey key, const std::string_view identifier) {}
void Host::SetMouseMode(bool relative_mode, bool hide_cursor) {}
void Host::SetMouseLock(bool state) {}

std::optional<u32> InputManager::ConvertHostKeyboardStringToCode(const std::string_view str) { return std::nullopt; }
std::optional<std::string> InputManager::ConvertHostKeyboardCodeToString(u32 code) { return std::nullopt; }
const char* InputManager::ConvertHostKeyboardCodeToIcon(u32 code) { return nullptr; }

BEGIN_HOTKEY_LIST(g_host_hotkeys)
END_HOTKEY_LIST()

// ------------------------------------------------------------------------------------------
// Eventos da VM
// ------------------------------------------------------------------------------------------

void Host::OnVMStarting() {}
void Host::OnVMStarted() {}
void Host::OnVMDestroyed() {}
void Host::OnVMPaused() {}
void Host::OnVMResumed() {}
void Host::OnGameChanged(const std::string& title, const std::string& elf_override, const std::string& disc_path,
	const std::string& disc_serial, u32 disc_crc, u32 current_crc) {}
void Host::OnPerformanceMetricsUpdated() {}
void Host::OnSaveStateLoading(const std::string_view filename) {}
void Host::OnSaveStateLoaded(const std::string_view filename, bool was_successful) {}
void Host::OnSaveStateSaved(const std::string_view filename) {}
void Host::OnCaptureStarted(const std::string& filename) {}
void Host::OnCaptureStopped() {}
// Host::RunOnCPUThread e Host::PumpMessagesOnCPUThread: em AndroidJni.cpp (fila da thread da CPU).

void Host::RequestExitApplication(bool allow_confirm) {}
void Host::RequestExitBigPicture() {}

void Host::RequestVMShutdown(bool allow_confirm, bool allow_save_state, bool default_save_state)
{
	VMManager::SetState(VMState::Stopping);
}

// ------------------------------------------------------------------------------------------
// Lista de jogos, conquistas, seletor de arquivos (o app Kotlin cuida disso)
// ------------------------------------------------------------------------------------------

void Host::RefreshGameListAsync(bool invalidate_cache) {}
void Host::CancelGameListRefresh() {}
void Host::OnGameListFavoriteChanged(const std::string& path) {}
void Host::OnGameSettingsChanged(const std::string& path) {}

void Host::OnAchievementsLoginSuccess(const char* username, u32 points, u32 sc_points, u32 unread_messages) {}
void Host::OnAchievementsLoginRequested(Achievements::LoginRequestReason reason) {}
void Host::OnAchievementsHardcoreModeChanged(bool enabled) {}
void Host::OnAchievementsRefreshed() {}

bool Host::InBatchMode() { return false; }
bool Host::InNoGUIMode() { return true; }
bool Host::ShouldPreferHostFileSelector() { return false; }

void Host::OpenHostFileSelectorAsync(std::string_view title, bool select_directory, FileSelectorCallback callback,
	FileSelectorFilters filters, std::string_view initial_directory)
{
	callback(std::string());
}

// ------------------------------------------------------------------------------------------
// Tradução (sem traduções do core por enquanto; a UI do app é em Kotlin)
// ------------------------------------------------------------------------------------------

int Host::LocaleSensitiveCompare(std::string_view lhs, std::string_view rhs)
{
	const int res = std::strncmp(lhs.data(), rhs.data(), std::min(lhs.size(), rhs.size()));
	if (res != 0)
		return res;
	return lhs.size() > rhs.size() ? 1 : (lhs.size() < rhs.size() ? -1 : 0);
}

s32 Host::Internal::GetTranslatedStringImpl(
	const std::string_view context, const std::string_view msg, char* tbuf, size_t tbuf_space)
{
	if (msg.size() > tbuf_space)
		return -1;
	else if (msg.empty())
		return 0;
	std::memcpy(tbuf, msg.data(), msg.size());
	return static_cast<s32>(msg.size());
}

std::string Host::TranslatePluralToString(const char* context, const char* msg, const char* disambiguation, int count)
{
	TinyString count_str = TinyString::from_format("{}", count);
	std::string ret(msg);
	for (;;)
	{
		const std::string::size_type pos = ret.find("%n");
		if (pos == std::string::npos)
			break;
		ret.replace(pos, 2, count_str.view());
	}
	return ret;
}

// Ponto de entrada mínimo, usado para conferir que a biblioteca carrega (M0.2 loga a versão).
extern "C" __attribute__((visibility("default"))) const char* ps2core_version()
{
	return GIT_REV;
}
