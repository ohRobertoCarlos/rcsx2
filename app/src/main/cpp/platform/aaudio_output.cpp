// Saída de áudio de baixa latência via AAudio (48 kHz, estéreo, int16).
// A thread de emulação escreve num ring buffer SPSC; o callback do AAudio lê.
// Se faltar áudio (emulação lenta) toca silêncio em vez de repetir lixo.
#include <aaudio/AAudio.h>

#include <atomic>
#include <cstring>
#include <vector>

#include "core/common.h"
#include "platform/presenters.h"

namespace ember {
namespace {

constexpr int32_t kRate = 48000;
constexpr size_t kRingFrames = 8192;  // ~170 ms; potência de 2

class AAudioOutput final : public AudioOutput {
 public:
  AAudioOutput() : ring_(kRingFrames * 2) {}
  ~AAudioOutput() override { Stop(); }

  void Start() override {
    Stop();
    read_ = write_ = 0;
    AAudioStreamBuilder* b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return;
    AAudioStreamBuilder_setDirection(b, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSampleRate(b, kRate);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(b, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_GAME);
    AAudioStreamBuilder_setContentType(b, AAUDIO_CONTENT_TYPE_SONIFICATION);
    AAudioStreamBuilder_setDataCallback(b, &AAudioOutput::DataCallback, this);
    AAudioStreamBuilder_setErrorCallback(b, &AAudioOutput::ErrorCallback, this);
    const aaudio_result_t r = AAudioStreamBuilder_openStream(b, &stream_);
    AAudioStreamBuilder_delete(b);
    if (r != AAUDIO_OK) {
      EMU_ERR("AAudio: falha ao abrir stream: %s", AAudio_convertResultToText(r));
      stream_ = nullptr;
      return;
    }
    // Dois bursts de buffer: latência baixa sem estalos na maioria dos aparelhos.
    AAudioStream_setBufferSizeInFrames(stream_, AAudioStream_getFramesPerBurst(stream_) * 2);
    AAudioStream_requestStart(stream_);
    needRestart_ = false;
  }

  void Stop() override {
    if (!stream_) return;
    AAudioStream_requestStop(stream_);
    AAudioStream_close(stream_);
    stream_ = nullptr;
  }

  void SetPaused(bool paused) override { paused_ = paused; }

  void Push(const int16_t* stereo, size_t frames) override {
    if (needRestart_.exchange(false)) Start();  // ex.: fone desconectado
    const size_t r = read_.load(std::memory_order_acquire);
    size_t w = write_.load(std::memory_order_relaxed);
    const size_t space = kRingFrames - (w - r);
    if (frames > space) frames = space;  // cheio (turbo): descarta o excesso
    for (size_t i = 0; i < frames; ++i, ++w) {
      const size_t idx = (w & (kRingFrames - 1)) * 2;
      ring_[idx] = stereo[i * 2];
      ring_[idx + 1] = stereo[i * 2 + 1];
    }
    write_.store(w, std::memory_order_release);
  }

 private:
  static aaudio_data_callback_result_t DataCallback(AAudioStream*, void* user, void* audioData, int32_t numFrames) {
    auto* self = static_cast<AAudioOutput*>(user);
    auto* out = static_cast<int16_t*>(audioData);
    size_t r = self->read_.load(std::memory_order_relaxed);
    const size_t w = self->write_.load(std::memory_order_acquire);
    size_t avail = self->paused_ ? 0 : (w - r);
    int32_t i = 0;
    for (; i < numFrames && avail > 0; ++i, ++r, --avail) {
      const size_t idx = (r & (kRingFrames - 1)) * 2;
      out[i * 2] = self->ring_[idx];
      out[i * 2 + 1] = self->ring_[idx + 1];
    }
    if (i < numFrames) std::memset(out + i * 2, 0, size_t(numFrames - i) * 2 * sizeof(int16_t));
    self->read_.store(r, std::memory_order_release);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
  }

  static void ErrorCallback(AAudioStream*, void* user, aaudio_result_t error) {
    if (error == AAUDIO_ERROR_DISCONNECTED) static_cast<AAudioOutput*>(user)->needRestart_ = true;
  }

  AAudioStream* stream_ = nullptr;
  std::vector<int16_t> ring_;
  std::atomic<size_t> read_{0}, write_{0};
  std::atomic<bool> paused_{false}, needRestart_{false};
};

}  // namespace

std::unique_ptr<AudioOutput> CreateAAudioOutput() { return std::make_unique<AAudioOutput>(); }

}  // namespace ember
