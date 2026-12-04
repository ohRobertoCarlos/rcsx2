// Ponte JNI fina entre o Kotlin (app.embersx.NativeBridge) e o core.
#include <android/native_window_jni.h>
#include <jni.h>
#include <unistd.h>

#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "core/bios.h"
#include "core/common.h"
#include "core/disc.h"
#include "core/emulator.h"
#include "core/memcard.h"
#include "core/savestate.h"
#include "platform/presenters.h"

using namespace ember;

namespace {

std::mutex g_mutex;  // serializa chamadas de controle vindas da UI
std::unique_ptr<Emulator> g_emu;
ANativeWindow* g_window = nullptr;
std::string g_serial;

std::string ToString(JNIEnv* env, jstring s) {
  if (!s) return {};
  const char* c = env->GetStringUTFChars(s, nullptr);
  std::string out = c ? c : "";
  if (c) env->ReleaseStringUTFChars(s, c);
  return out;
}

jstring ToJString(JNIEnv* env, const std::string& s) { return env->NewStringUTF(s.c_str()); }

std::unique_ptr<Presenter> MakePresenter(void* w) {
  auto* window = static_cast<ANativeWindow*>(w);
  if (auto p = CreateVulkanPresenter(window)) return p;
  EMU_ERR("Vulkan indisponível; usando apresentação por software");
  return CreateSoftwarePresenter(window);
}

Emulator& Emu() {
  if (!g_emu) g_emu = std::make_unique<Emulator>(MakePresenter, CreateAAudioOutput());
  return *g_emu;
}

std::string DiscInfoJson(const DiscInfo& d) {
  return std::string("{\"ok\":") + (d.ok ? "true" : "false") + ",\"error\":\"" + JsonEscape(d.error) +
         "\",\"serial\":\"" + JsonEscape(d.serial) + "\",\"elf\":\"" + JsonEscape(d.bootElf) +
         "\",\"version\":\"" + JsonEscape(d.version) + "\",\"videoMode\":\"" + JsonEscape(d.videoMode) +
         "\",\"format\":\"" + JsonEscape(d.format) + "\",\"isPs1\":" + (d.isPs1 ? "true" : "false") + "}";
}

}  // namespace

#define JNI_FN(name) extern "C" JNIEXPORT auto JNICALL Java_app_embersx_NativeBridge_##name

JNI_FN(validateBios)(JNIEnv* env, jobject, jstring path)->jstring {
  const BiosInfo b = ParseBiosFile(ToString(env, path));
  const std::string json = std::string("{\"valid\":") + (b.valid ? "true" : "false") + ",\"error\":\"" +
                           JsonEscape(b.error) + "\",\"version\":\"" + JsonEscape(b.version) + "\",\"region\":\"" +
                           JsonEscape(b.region) + "\",\"type\":\"" + JsonEscape(b.type) + "\",\"date\":\"" +
                           JsonEscape(b.date) + "\"}";
  return ToJString(env, json);
}

JNI_FN(probeDisc)(JNIEnv* env, jobject, jint fd, jstring name)->jstring {
  std::string err;
  auto disc = OpenDiscImage(fd, ToString(env, name), &err);  // assume a posse do fd
  DiscInfo info;
  if (!disc) info.error = err;
  else info = ProbeDisc(*disc);
  return ToJString(env, DiscInfoJson(info));
}

JNI_FN(startEmulation)(JNIEnv* env, jobject, jstring biosPath, jint fd, jstring name, jstring mc1,
                       jstring mc2)->jstring {
  std::lock_guard<std::mutex> lock(g_mutex);
  BootParams p;
  p.biosPath = ToString(env, biosPath);
  const BiosInfo bios = ParseBiosFile(p.biosPath);
  if (!bios.valid) {
    if (fd >= 0) ::close(fd);
    return ToJString(env, "BIOS inválido: " + bios.error);
  }
  std::string err;
  p.disc = OpenDiscImage(fd, ToString(env, name), &err);
  if (!p.disc) return ToJString(env, err);
  p.discInfo = ProbeDisc(*p.disc);
  if (!p.discInfo.ok) return ToJString(env, p.discInfo.error);
  p.memcardPath[0] = ToString(env, mc1);
  p.memcardPath[1] = ToString(env, mc2);
  for (const std::string& mc : p.memcardPath) {
    if (!mc.empty() && access(mc.c_str(), F_OK) != 0 && !MemoryCard::CreateBlank(mc, 8, &err))
      return ToJString(env, err);
  }
  g_serial = p.discInfo.serial;

  // TODO(core): trocar pelo núcleo real (PCSX2 portado) quando disponível — ver README.
  if (!Emu().Start(CreateDemoCore(), std::move(p), &err)) return ToJString(env, err.empty() ? "Falha ao iniciar." : err);
  EMU_LOG("Emulação iniciada: %s (BIOS %s %s)", g_serial.c_str(), bios.version.c_str(), bios.region.c_str());
  return nullptr;
}

JNI_FN(stopEmulation)(JNIEnv*, jobject)->void {
  std::lock_guard<std::mutex> lock(g_mutex);
  if (g_emu) g_emu->Stop();
}


JNI_FN(getCoreName)(JNIEnv* env, jobject)->jstring { return ToJString(env, g_emu ? g_emu->CoreName() : ""); }

JNI_FN(setPaused)(JNIEnv*, jobject, jboolean paused)->void {
  if (g_emu) g_emu->SetPaused(paused);
}

JNI_FN(setSurface)(JNIEnv* env, jobject, jobject surface)->void {
  std::lock_guard<std::mutex> lock(g_mutex);
  ANativeWindow* next = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
  if (next && next == g_window) {
    // Mesma janela (surfaceChanged): a swapchain se ajusta sozinha ao novo tamanho.
    ANativeWindow_release(next);
    return;
  }
  Emu().SetWindow(next);  // bloqueia até a thread de emulação largar a janela anterior
  if (g_window) ANativeWindow_release(g_window);
  g_window = next;
}

JNI_FN(applySettings)(JNIEnv*, jobject, jfloat scale, jint aspect, jboolean linear, jboolean integer, jint frameskip,
                      jint speedPercent, jboolean audio, jint volume)->void {
  CoreSettings s;
  s.resolutionScale = scale;
  s.aspect = AspectModeFromInt(aspect);
  s.linearFilter = linear;
  s.integerScaling = integer;
  s.frameskip = frameskip;
  s.speedPercent = speedPercent;
  s.audioEnabled = audio;
  s.volume = volume;
  Emu().ApplySettings(s);
}

JNI_FN(setPadState)(JNIEnv*, jobject, jint port, jint buttons, jfloat lx, jfloat ly, jfloat rx, jfloat ry)->void {
  if (!g_emu) return;
  PadState st;
  st.buttons = uint32_t(buttons);
  st.lx = lx;
  st.ly = ly;
  st.rx = rx;
  st.ry = ry;
  g_emu->SetPad(port, st);
}

JNI_FN(saveState)(JNIEnv* env, jobject, jstring path)->jstring {
  if (!g_emu) return ToJString(env, "A emulação não está em execução.");
  std::string err;
  if (!g_emu->SaveState(ToString(env, path), g_serial, &err)) return ToJString(env, err);
  return nullptr;
}

JNI_FN(loadState)(JNIEnv* env, jobject, jstring path)->jstring {
  if (!g_emu) return ToJString(env, "A emulação não está em execução.");
  std::string err;
  if (!g_emu->LoadState(ToString(env, path), g_serial, &err)) return ToJString(env, err);
  return nullptr;
}

// Retorna [largura, altura, timestamp_lo, timestamp_hi, ARGB...] ou null.
JNI_FN(readStateThumbnail)(JNIEnv* env, jobject, jstring path)->jintArray {
  StateMeta meta;
  Thumbnail t;
  if (!StateReader::ReadHeader(ToString(env, path), &meta, &t)) return nullptr;
  const size_t n = t.rgba.size();
  jintArray arr = env->NewIntArray(jsize(4 + n));
  if (!arr) return nullptr;
  std::vector<jint> data(4 + n);
  data[0] = jint(t.width);
  data[1] = jint(t.height);
  data[2] = jint(uint32_t(uint64_t(meta.timestamp)));
  data[3] = jint(uint32_t(uint64_t(meta.timestamp) >> 32));
  for (size_t i = 0; i < n; ++i) {
    const uint32_t p = t.rgba[i];  // RGBA (R no byte baixo) -> ARGB do Android
    data[4 + i] = jint(0xFF000000u | ((p & 0xFF) << 16) | (p & 0xFF00) | ((p >> 16) & 0xFF));
  }
  env->SetIntArrayRegion(arr, 0, jsize(data.size()), data.data());
  return arr;
}

// [fps, velocidade %, largura interna, altura interna, ms por quadro]
JNI_FN(getStats)(JNIEnv* env, jobject)->jfloatArray {
  const EmuStats s = g_emu ? g_emu->GetStats() : EmuStats{};
  const jfloat v[5] = {s.fps, s.speedPercent, jfloat(s.internalWidth), jfloat(s.internalHeight), s.frameTimeMs};
  jfloatArray arr = env->NewFloatArray(5);
  if (arr) env->SetFloatArrayRegion(arr, 0, 5, v);
  return arr;
}

JNI_FN(createMemoryCard)(JNIEnv* env, jobject, jstring path, jint sizeMb)->jstring {
  std::string err;
  if (!MemoryCard::CreateBlank(ToString(env, path), uint32_t(sizeMb), &err)) return ToJString(env, err);
  return nullptr;
}

JNI_FN(isValidMemoryCardSize)(JNIEnv*, jobject, jlong size)->jboolean {
  return MemoryCard::IsValidRawSize(uint64_t(size));
}

JNI_FN(listMemoryCard)(JNIEnv* env, jobject, jstring path)->jstring {
  const McDirectory d = ReadMemoryCardDirectory(ToString(env, path));
  std::string json = std::string("{\"ok\":") + (d.ok ? "true" : "false") +
                     ",\"formatted\":" + (d.formatted ? "true" : "false") + ",\"error\":\"" + JsonEscape(d.error) +
                     "\",\"sizeMb\":" + std::to_string(d.sizeMegabytes) +
                     ",\"freeBytes\":" + std::to_string(d.freeBytes) + ",\"saves\":[";
  for (size_t i = 0; i < d.saves.size(); ++i) {
    const McSave& s = d.saves[i];
    if (i) json += ',';
    json += "{\"dir\":\"" + JsonEscape(s.directory) + "\",\"title\":\"" + JsonEscape(s.title) +
            "\",\"size\":" + std::to_string(s.sizeBytes) + ",\"modified\":\"" + JsonEscape(s.modified) + "\"}";
  }
  json += "]}";
  return ToJString(env, json);
}
