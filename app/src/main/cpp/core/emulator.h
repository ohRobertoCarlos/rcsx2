// Orquestra a thread de emulação: ritmo de quadros, apresentação, áudio, comandos da UI.
// Independente de plataforma: Android injeta o Presenter (Vulkan/ANativeWindow) e o áudio (AAudio).
#pragma once

#include <atomic>
#include <condition_variable>
#include <deque>
#include <functional>
#include <future>
#include <memory>
#include <mutex>
#include <string>
#include <thread>

#include "core/display.h"
#include "core/emu_core.h"

namespace ember {

struct CoreSettings {
  float resolutionScale = 1.0f;
  AspectMode aspect = AspectMode::Auto;
  bool linearFilter = true;
  bool integerScaling = false;
  int frameskip = 0;        // 0 = desligado; N = apresenta 1 de cada N+1 quadros
  int speedPercent = 100;   // 0 = ilimitado (turbo)
  bool audioEnabled = true;
  int volume = 100;         // 0..100
};

struct PresentParams {
  AspectMode aspect = AspectMode::Auto;
  float gameAspect = 4.0f / 3.0f;
  bool integerScaling = false;
  int nativeHeight = kNativeHeightNtsc;
  bool linearFilter = true;
};

class Presenter {
 public:
  virtual ~Presenter() = default;
  virtual const char* Name() const = 0;
  // false = falha irrecuperável (o emulador recria o presenter).
  virtual bool Present(const Frame& frame, const PresentParams& params) = 0;
};

class AudioOutput {
 public:
  virtual ~AudioOutput() = default;
  virtual void Start() = 0;
  virtual void Stop() = 0;
  virtual void SetPaused(bool paused) = 0;
  virtual void Push(const int16_t* stereo, size_t frames) = 0;
};

struct EmuStats {
  float fps = 0;           // quadros apresentados por segundo
  float speedPercent = 0;  // velocidade relativa ao console
  int internalWidth = 0, internalHeight = 0;
  float frameTimeMs = 0;   // custo médio de emular + apresentar um quadro
};

class Emulator {
 public:
  using PresenterFactory = std::function<std::unique_ptr<Presenter>(void* window)>;

  Emulator(PresenterFactory factory, std::unique_ptr<AudioOutput> audio);
  ~Emulator();

  bool Start(std::unique_ptr<EmuCore> core, BootParams params, std::string* error);
  void Stop();
  bool IsRunning() const { return running_.load(); }
  std::string CoreName() const;

  void SetPaused(bool paused);
  bool IsPaused() const { return paused_.load(); }

  // Troca a superfície de vídeo. Bloqueia até a thread de emulação parar de usar a anterior
  // (obrigatório no Android antes de surfaceDestroyed retornar).
  void SetWindow(void* window);

  void ApplySettings(const CoreSettings& s);
  void SetPad(int port, const PadState& state);

  bool SaveState(const std::string& path, const std::string& serial, std::string* error);
  bool LoadState(const std::string& path, const std::string& expectedSerial, std::string* error);

  EmuStats GetStats() const;

 private:
  struct Command {
    std::function<bool(std::string*)> fn;
    std::promise<std::pair<bool, std::string>> result;
  };

  void ThreadMain();
  bool RunOnEmuThread(std::function<bool(std::string*)> fn, std::string* error);
  void ProcessCommands();
  void ApplyWindowIfChanged();
  void PresentCurrent(const CoreSettings& s);

  PresenterFactory factory_;
  std::unique_ptr<AudioOutput> audio_;
  std::unique_ptr<EmuCore> core_;
  std::unique_ptr<Presenter> presenter_;

  mutable std::mutex mutex_;
  std::condition_variable cv_;
  std::thread thread_;
  std::atomic<bool> running_{false};
  std::atomic<bool> paused_{false};
  std::atomic<bool> stopRequested_{false};

  // Protegidos por mutex_:
  void* window_ = nullptr;
  uint64_t windowSerial_ = 1;
  uint64_t windowApplied_ = 1;
  std::deque<std::shared_ptr<Command>> commands_;
  CoreSettings settings_;
  PadState pads_[2];
  EmuStats stats_;
  std::string coreName_;
};

}  // namespace ember
