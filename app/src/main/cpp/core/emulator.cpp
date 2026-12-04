#include "core/emulator.h"

#include <algorithm>
#include <chrono>
#include <ctime>

namespace ember {

using Clock = std::chrono::steady_clock;

Emulator::Emulator(PresenterFactory factory, std::unique_ptr<AudioOutput> audio)
    : factory_(std::move(factory)), audio_(std::move(audio)) {}

Emulator::~Emulator() { Stop(); }

bool Emulator::Start(std::unique_ptr<EmuCore> core, BootParams params, std::string* error) {
  Stop();
  if (!core || !core->Boot(params, error)) return false;
  core_ = std::move(core);
  {
    std::lock_guard<std::mutex> lock(mutex_);
    coreName_ = core_->Name();
    stats_ = EmuStats{};
    // Força a criação do presenter para a janela atual (se já existir uma).
    windowApplied_ = windowSerial_ - 1;
  }
  stopRequested_ = false;
  paused_ = false;
  running_ = true;
  if (audio_) audio_->Start();
  thread_ = std::thread(&Emulator::ThreadMain, this);
  return true;
}

void Emulator::Stop() {
  if (!thread_.joinable()) return;
  stopRequested_ = true;
  cv_.notify_all();
  thread_.join();
  running_ = false;
  if (audio_) audio_->Stop();
  core_.reset();
}

std::string Emulator::CoreName() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return coreName_;
}

void Emulator::SetPaused(bool paused) {
  paused_ = paused;
  if (audio_) audio_->SetPaused(paused);
  cv_.notify_all();
}

void Emulator::SetWindow(void* window) {
  std::unique_lock<std::mutex> lock(mutex_);
  window_ = window;
  const uint64_t serial = ++windowSerial_;
  if (!running_) {
    windowApplied_ = serial;  // nada usando a janela; será aplicada no próximo Start
    return;
  }
  cv_.notify_all();
  cv_.wait_for(lock, std::chrono::seconds(3), [&] { return windowApplied_ >= serial || !running_; });
}

void Emulator::ApplySettings(const CoreSettings& s) {
  std::lock_guard<std::mutex> lock(mutex_);
  settings_ = s;
  settings_.resolutionScale = std::clamp(s.resolutionScale, 0.25f, 8.0f);
  settings_.frameskip = std::clamp(s.frameskip, 0, 4);
  settings_.speedPercent = std::clamp(s.speedPercent, 0, 1000);
  settings_.volume = std::clamp(s.volume, 0, 100);
}

void Emulator::SetPad(int port, const PadState& state) {
  if (port < 0 || port > 1) return;
  std::lock_guard<std::mutex> lock(mutex_);
  pads_[port] = state;
}

EmuStats Emulator::GetStats() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return stats_;
}

bool Emulator::RunOnEmuThread(std::function<bool(std::string*)> fn, std::string* error) {
  auto cmd = std::make_shared<Command>();
  cmd->fn = std::move(fn);
  auto fut = cmd->result.get_future();
  {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!running_) {
      if (error) *error = "A emulação não está em execução.";
      return false;
    }
    commands_.push_back(cmd);
  }
  cv_.notify_all();
  auto [ok, msg] = fut.get();
  if (!ok && error) *error = msg;
  return ok;
}

bool Emulator::SaveState(const std::string& path, const std::string& serial, std::string* error) {
  return RunOnEmuThread(
      [this, path, serial](std::string* err) {
        StateWriter w;
        core_->SaveState(w);
        StateMeta meta;
        meta.coreId = core_->StateId();
        meta.serial = serial;
        meta.timestamp = int64_t(std::time(nullptr));
        const Frame& f = core_->GetFrame();
        core_->FlushMemoryCards();
        return w.WriteToFile(path, meta, MakeThumbnail(f, f.displayAspect), err);
      },
      error);
}

bool Emulator::LoadState(const std::string& path, const std::string& expectedSerial, std::string* error) {
  return RunOnEmuThread(
      [this, path, expectedSerial](std::string* err) {
        StateReader r;
        if (!r.LoadFromFile(path, err)) return false;
        if (r.Meta().coreId != core_->StateId()) {
          *err = "Este estado foi criado por outro núcleo de emulação.";
          return false;
        }
        if (!expectedSerial.empty() && !r.Meta().serial.empty() && r.Meta().serial != expectedSerial) {
          *err = "Este estado pertence a outro jogo (" + r.Meta().serial + ").";
          return false;
        }
        if (!core_->LoadState(r, err)) return false;
        CoreSettings s;
        {
          std::lock_guard<std::mutex> lock(mutex_);
          s = settings_;
        }
        PresentCurrent(s);
        return true;
      },
      error);
}

void Emulator::ProcessCommands() {
  for (;;) {
    std::shared_ptr<Command> cmd;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      if (commands_.empty()) return;
      cmd = commands_.front();
      commands_.pop_front();
    }
    std::string err;
    const bool ok = cmd->fn(&err);
    cmd->result.set_value({ok, err});
  }
}

void Emulator::ApplyWindowIfChanged() {
  void* window;
  uint64_t serial;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    if (windowApplied_ == windowSerial_) return;
    window = window_;
    serial = windowSerial_;
  }
  presenter_.reset();  // libera a superfície antiga ANTES de sinalizar
  if (window) {
    presenter_ = factory_(window);
    if (presenter_) EMU_LOG("Presenter: %s", presenter_->Name());
    else EMU_ERR("Nenhum presenter de vídeo disponível");
  }
  {
    std::lock_guard<std::mutex> lock(mutex_);
    windowApplied_ = serial;
  }
  cv_.notify_all();
}

// Somente na thread de emulação, sem mutex_ travado.
void Emulator::PresentCurrent(const CoreSettings& s) {
  if (!presenter_ || !core_) return;
  const Frame& f = core_->GetFrame();
  if (!f.Valid()) return;
  PresentParams p;
  p.aspect = s.aspect;
  p.gameAspect = f.displayAspect;
  p.integerScaling = s.integerScaling;
  p.nativeHeight = core_->NativeHeight();
  p.linearFilter = s.linearFilter;
  if (!presenter_->Present(f, p)) {
    EMU_ERR("Presenter falhou; recriando na próxima iteração");
    presenter_.reset();
    std::lock_guard<std::mutex> lock(mutex_);
    windowApplied_ = windowSerial_ - 1;
  }
}

void Emulator::ThreadMain() {
  std::vector<int16_t> audioBuf(4096 * 2);
  auto nextFrame = Clock::now();
  auto statsStart = Clock::now();
  uint32_t framesEmulated = 0, framesPresented = 0, skipCounter = 0;
  double workSeconds = 0;
  auto lastPausedPresent = Clock::now();

  while (!stopRequested_) {
    ApplyWindowIfChanged();
    ProcessCommands();

    CoreSettings s;
    PadState pads[2];
    {
      std::lock_guard<std::mutex> lock(mutex_);
      s = settings_;
      pads[0] = pads_[0];
      pads[1] = pads_[1];
    }

    if (paused_) {
      // Pausado: continua atendendo comandos e redesenha o último quadro de vez em quando
      // (rotação, troca de formato de tela pelo menu, etc.).
      core_->SetRenderScale(s.resolutionScale);
      if (Clock::now() - lastPausedPresent > std::chrono::milliseconds(100)) {
        PresentCurrent(s);
        lastPausedPresent = Clock::now();
      }
      std::unique_lock<std::mutex> lock(mutex_);
      cv_.wait_for(lock, std::chrono::milliseconds(50), [&] {
        return stopRequested_ || !paused_ || !commands_.empty() || windowApplied_ != windowSerial_;
      });
      nextFrame = Clock::now();
      continue;
    }

    const auto workStart = Clock::now();
    core_->SetRenderScale(s.resolutionScale);
    core_->SetPad(0, pads[0]);
    core_->SetPad(1, pads[1]);
    core_->RunFrame();
    ++framesEmulated;

    const size_t got = core_->ReadAudio(audioBuf.data(), audioBuf.size() / 2);
    if (audio_ && s.audioEnabled && got > 0 && s.speedPercent == 100) {
      if (s.volume < 100) {
        for (size_t i = 0; i < got * 2; ++i) audioBuf[i] = int16_t(audioBuf[i] * s.volume / 100);
      }
      audio_->Push(audioBuf.data(), got);
    }

    const bool present = s.frameskip == 0 || (skipCounter++ % uint32_t(s.frameskip + 1)) == 0;
    if (present) {
      PresentCurrent(s);
      ++framesPresented;
    }
    workSeconds += std::chrono::duration<double>(Clock::now() - workStart).count();

    // Ritmo: 59.94/50 Hz * velocidade. Se atrasar muito, reancora em vez de "correr atrás".
    if (s.speedPercent > 0) {
      const double period = 1.0 / (core_->RefreshRate() * (s.speedPercent / 100.0));
      nextFrame += std::chrono::duration_cast<Clock::duration>(std::chrono::duration<double>(period));
      const auto now = Clock::now();
      if (now > nextFrame + std::chrono::milliseconds(100)) nextFrame = now;
      else std::this_thread::sleep_until(nextFrame);
    } else {
      nextFrame = Clock::now();
    }

    const auto now = Clock::now();
    const double elapsed = std::chrono::duration<double>(now - statsStart).count();
    if (elapsed >= 1.0) {
      const Frame& f = core_->GetFrame();
      std::lock_guard<std::mutex> lock(mutex_);
      stats_.fps = float(framesPresented / elapsed);
      stats_.speedPercent = float(framesEmulated / elapsed / core_->RefreshRate() * 100.0);
      stats_.internalWidth = int(f.width);
      stats_.internalHeight = int(f.height);
      stats_.frameTimeMs = framesEmulated ? float(workSeconds / framesEmulated * 1000.0) : 0.0f;
      framesEmulated = framesPresented = 0;
      workSeconds = 0;
      statsStart = now;
    }
  }

  // Encerramento: grava memory cards, libera superfície e falha comandos pendentes.
  core_->FlushMemoryCards();
  presenter_.reset();
  std::deque<std::shared_ptr<Command>> pending;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    running_ = false;
    pending.swap(commands_);
    windowApplied_ = windowSerial_;
  }
  cv_.notify_all();
  for (auto& c : pending) c->result.set_value({false, "A emulação foi encerrada."});
}

}  // namespace ember
