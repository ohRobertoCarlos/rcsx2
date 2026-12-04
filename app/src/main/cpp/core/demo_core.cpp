// Núcleo de demonstração: NÃO emula o PS2. Existe para validar, de ponta a ponta e em
// aparelhos reais, tudo o que fica em volta do core: escala de resolução (baixa/nativa/alta),
// formato de tela, apresentação Vulkan, áudio, entrada, ritmo de quadros e save states.
//
// O cenário é desenhado no espaço nativo do PS2 (640x448 NTSC / 640x512 PAL) e renderizado
// na resolução interna escolhida — com escala maior as linhas e bordas ficam visivelmente
// mais finas e nítidas. O círculo do jogador só fica redondo em 4:3 (como um jogo 4:3 real).
#include <algorithm>
#include <cmath>
#include <cstring>
#include <vector>

#include "core/display.h"
#include "core/emu_core.h"

namespace ember {
namespace {

constexpr uint32_t kDemoStateTag = FourCC('D', 'E', 'M', 'O');
constexpr int kOrbs = 6;
constexpr int kSampleRate = 48000;

struct DemoState {
  uint32_t version;
  float px, py;
  uint32_t score;
  uint64_t frame;
  uint32_t rng;
  float orbX[kOrbs], orbY[kOrbs];
};

class DemoCore final : public EmuCore {
 public:
  const char* Name() const override { return "Demo (padrão de teste)"; }
  uint32_t StateId() const override { return FourCC('D', 'M', 'O', '1'); }

  bool Boot(BootParams& p, std::string* error) override {
    info_ = p.discInfo;
    disc_ = std::move(p.disc);
    pal_ = info_.videoMode == "PAL";
    nativeH_ = pal_ ? kNativeHeightPal : kNativeHeightNtsc;
    for (int i = 0; i < 2; ++i) {
      if (p.memcardPath[i].empty()) continue;
      std::string err;
      if (!cards_[i].Open(p.memcardPath[i], &err)) EMU_ERR("Memory card %d: %s", i + 1, err.c_str());
    }
    (void)error;
    s_ = DemoState{};
    s_.version = 1;
    s_.px = kNativeWidth / 2.0f;
    s_.py = nativeH_ / 2.0f;
    s_.rng = 0xC0FFEEu;
    for (int i = 0; i < kOrbs; ++i) RespawnOrb(i);
    Render();
    return true;
  }

  void SetRenderScale(float scale) override { scale_ = scale; }
  float RefreshRate() const override { return pal_ ? 50.0f : 59.94f; }
  int NativeHeight() const override { return nativeH_; }
  const Frame& GetFrame() const override { return frame_; }
  void SetPad(int port, const PadState& st) override {
    if (port >= 0 && port < 2) pads_[port] = st;
  }

  void RunFrame() override {
    ++s_.frame;
    const PadState& pad = pads_[0];
    float dx = pad.lx, dy = pad.ly;
    if (pad.buttons & kPadLeft) dx = -1;
    if (pad.buttons & kPadRight) dx = 1;
    if (pad.buttons & kPadUp) dy = -1;
    if (pad.buttons & kPadDown) dy = 1;
    const float speed = (pad.buttons & kPadR1) ? 9.0f : 5.0f;
    s_.px = std::clamp(s_.px + dx * speed / PixelAspect(), 20.0f, kNativeWidth - 20.0f);
    s_.py = std::clamp(s_.py + dy * speed, 20.0f, nativeH_ - 20.0f);

    for (int i = 0; i < kOrbs; ++i) {
      const float ox = (s_.orbX[i] - s_.px) * PixelAspect();
      const float oy = s_.orbY[i] - s_.py;
      if (ox * ox + oy * oy < 38.0f * 38.0f) {
        ++s_.score;
        RespawnOrb(i);
        beepFrames_ = 6;
      }
    }
    GenerateAudio((pad.buttons & kPadCross) != 0);
    Render();
  }

  size_t ReadAudio(int16_t* out, size_t maxFrames) override {
    const size_t n = std::min(maxFrames, audio_.size() / 2);
    std::memcpy(out, audio_.data(), n * 2 * sizeof(int16_t));
    audio_.erase(audio_.begin(), audio_.begin() + long(n * 2));
    return n;
  }

  void SaveState(StateWriter& w) override { w.AddPod(kDemoStateTag, s_); }

  bool LoadState(const StateReader& r, std::string* error) override {
    DemoState st;
    if (!r.ReadPod(kDemoStateTag, st) || st.version != 1) {
      if (error) *error = "Estado sem dados do núcleo de demonstração.";
      return false;
    }
    s_ = st;
    Render();
    return true;
  }

  void FlushMemoryCards() override {
    for (auto& c : cards_) c.Flush();
  }

 private:
  // Largura de um pixel nativo em relação à altura, numa tela 4:3.
  float PixelAspect() const { return (4.0f / 3.0f) * float(nativeH_) / float(kNativeWidth); }

  uint32_t Rand() {
    s_.rng ^= s_.rng << 13;
    s_.rng ^= s_.rng >> 17;
    s_.rng ^= s_.rng << 5;
    return s_.rng;
  }
  void RespawnOrb(int i) {
    s_.orbX[i] = 40.0f + float(Rand() % uint32_t(kNativeWidth - 80));
    s_.orbY[i] = 60.0f + float(Rand() % uint32_t(nativeH_ - 100));
  }

  void GenerateAudio(bool tone) {
    const int frames = int(std::lround(kSampleRate / RefreshRate()));
    const bool beep = beepFrames_ > 0;
    if (beepFrames_ > 0) --beepFrames_;
    const float freq = beep ? 880.0f : 440.0f;
    const float amp = (beep || tone) ? 3000.0f : 0.0f;
    if (audio_.size() > size_t(kSampleRate)) audio_.clear();  // ninguém consumindo
    for (int i = 0; i < frames; ++i) {
      phase_ += freq / kSampleRate;
      if (phase_ >= 1.0f) phase_ -= 1.0f;
      const auto v = int16_t(std::sin(phase_ * 6.2831853f) * amp);
      audio_.push_back(v);
      audio_.push_back(v);
    }
  }

  // ---- renderização na resolução interna ----
  void Render() {
    int w, h;
    ComputeInternalResolution(scale_, kNativeWidth, nativeH_, w, h);
    if (frame_.width != uint32_t(w) || frame_.height != uint32_t(h)) {
      frame_.width = uint32_t(w);
      frame_.height = uint32_t(h);
      frame_.pixels.assign(size_t(w) * h, 0);
    }
    frame_.displayAspect = 4.0f / 3.0f;
    sx_ = float(w) / kNativeWidth;
    sy_ = float(h) / nativeH_;

    // Fundo em degradê.
    for (int y = 0; y < h; ++y) {
      const float t = float(y) / float(h);
      const uint32_t c = PackRGBA(uint32_t(18 + 40 * t), uint32_t(16 + 10 * t), uint32_t(48 + 60 * t));
      std::fill_n(frame_.pixels.data() + size_t(y) * w, w, c);
    }
    // Grade de 1 pixel *interno*: fica mais fina quanto maior a resolução.
    const uint32_t grid = PackRGBA(70, 70, 120);
    for (int gx = 0; gx <= kNativeWidth; gx += 32) {
      const int x = std::min(int(gx * sx_), w - 1);
      for (int y = 0; y < h; ++y) frame_.pixels[size_t(y) * w + x] = grid;
    }
    for (int gy = 0; gy <= nativeH_; gy += 32) {
      const int y = std::min(int(gy * sy_), h - 1);
      std::fill_n(frame_.pixels.data() + size_t(y) * w, w, grid);
    }
    // Moldura de área segura (overscan).
    StrokeRect(16, 16, kNativeWidth - 32, nativeH_ - 32, 2, PackRGBA(220, 120, 60));

    const float pulse = 1.0f + 0.08f * std::sin(float(s_.frame) * 0.15f);
    for (int i = 0; i < kOrbs; ++i) FillEllipse(s_.orbX[i], s_.orbY[i], 11.0f * pulse, PackRGBA(255, 210, 80));
    const bool cross = (pads_[0].buttons & kPadCross) != 0;
    FillEllipse(s_.px, s_.py, 30.0f, cross ? PackRGBA(120, 255, 160) : PackRGBA(90, 180, 255));
    FillEllipse(s_.px, s_.py, 12.0f, PackRGBA(255, 255, 255));

    DrawNumber(s_.score, 28, 28, 14, 24, PackRGBA(255, 255, 255));
    DrawNumber(uint32_t(s_.frame % 100000), kNativeWidth - 28 - 5 * 18, 28, 9, 16, PackRGBA(160, 160, 200));
  }

  void FillRectInternal(int x0, int y0, int x1, int y1, uint32_t c) {
    const int w = int(frame_.width), h = int(frame_.height);
    x0 = std::max(x0, 0);
    y0 = std::max(y0, 0);
    x1 = std::min(x1, w);
    y1 = std::min(y1, h);
    for (int y = y0; y < y1; ++y) std::fill(frame_.pixels.begin() + y * w + x0, frame_.pixels.begin() + y * w + x1, c);
  }
  void FillRect(float x, float y, float rw, float rh, uint32_t c) {
    FillRectInternal(int(x * sx_), int(y * sy_), int((x + rw) * sx_), int((y + rh) * sy_), c);
  }
  void StrokeRect(float x, float y, float rw, float rh, float t, uint32_t c) {
    FillRect(x, y, rw, t, c);
    FillRect(x, y + rh - t, rw, t, c);
    FillRect(x, y, t, rh, c);
    FillRect(x + rw - t, y, t, rh, c);
  }

  // Elipse com borda suavizada; `r` em pixels nativos verticais (corrigido pelo aspecto do pixel).
  void FillEllipse(float cx, float cy, float r, uint32_t color) {
    const float rx = r / PixelAspect() * sx_, ry = r * sy_;
    const float icx = cx * sx_, icy = cy * sy_;
    const int w = int(frame_.width), h = int(frame_.height);
    const int x0 = std::max(0, int(icx - rx - 1)), x1 = std::min(w - 1, int(icx + rx + 1));
    const int y0 = std::max(0, int(icy - ry - 1)), y1 = std::min(h - 1, int(icy + ry + 1));
    const float cr = color & 0xFF, cg = (color >> 8) & 0xFF, cb = (color >> 16) & 0xFF;
    for (int y = y0; y <= y1; ++y) {
      const float ny = (y + 0.5f - icy) / ry;
      for (int x = x0; x <= x1; ++x) {
        const float nx = (x + 0.5f - icx) / rx;
        const float d = std::sqrt(nx * nx + ny * ny);
        const float a = std::clamp((1.0f - d) * std::min(rx, ry), 0.0f, 1.0f);
        if (a <= 0.0f) continue;
        uint32_t& px = frame_.pixels[size_t(y) * w + x];
        const float br = px & 0xFF, bg = (px >> 8) & 0xFF, bb = (px >> 16) & 0xFF;
        px = PackRGBA(uint32_t(br + (cr - br) * a), uint32_t(bg + (cg - bg) * a), uint32_t(bb + (cb - bb) * a));
      }
    }
  }

  void DrawDigit(int digit, float x, float y, float dw, float dh, uint32_t c) {
    static const uint8_t kSeg[10] = {0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F};
    const uint8_t m = kSeg[digit % 10];
    const float t = std::max(2.0f, dw / 5.0f), hh = dh / 2.0f;
    if (m & 0x01) FillRect(x, y, dw, t, c);                    // a
    if (m & 0x02) FillRect(x + dw - t, y, t, hh, c);           // b
    if (m & 0x04) FillRect(x + dw - t, y + hh, t, hh, c);      // c
    if (m & 0x08) FillRect(x, y + dh - t, dw, t, c);           // d
    if (m & 0x10) FillRect(x, y + hh, t, hh, c);               // e
    if (m & 0x20) FillRect(x, y, t, hh, c);                    // f
    if (m & 0x40) FillRect(x, y + hh - t / 2, dw, t, c);       // g
  }
  void DrawNumber(uint32_t v, float x, float y, float dw, float dh, uint32_t c) {
    char buf[16];
    const int n = std::snprintf(buf, sizeof(buf), "%u", v);
    for (int i = 0; i < n; ++i) DrawDigit(buf[i] - '0', x + i * (dw + dw * 0.5f), y, dw, dh, c);
  }

  DiscInfo info_;
  std::unique_ptr<DiscImage> disc_;
  MemoryCard cards_[2];
  bool pal_ = false;
  int nativeH_ = kNativeHeightNtsc;
  float scale_ = 1.0f, sx_ = 1.0f, sy_ = 1.0f;
  Frame frame_;
  PadState pads_[2];
  DemoState s_{};
  std::vector<int16_t> audio_;
  float phase_ = 0.0f;
  int beepFrames_ = 0;
};

}  // namespace

std::unique_ptr<EmuCore> CreateDemoCore() { return std::make_unique<DemoCore>(); }

}  // namespace ember
