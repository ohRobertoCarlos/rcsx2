// Fallback por software: escala nearest na CPU direto no buffer da ANativeWindow.
// O buffer é limitado a 1280 px de largura (o compositor do Android amplia o resto),
// para não pesar em aparelhos fracos.
#include <android/native_window.h>

#include <algorithm>
#include <cstring>
#include <vector>

#include "core/common.h"
#include "core/display.h"
#include "platform/presenters.h"

namespace ember {
namespace {

class SoftwarePresenter final : public Presenter {
 public:
  explicit SoftwarePresenter(ANativeWindow* w) : window_(w) {}
  const char* Name() const override { return "Software (ANativeWindow)"; }

  bool Present(const Frame& f, const PresentParams& p) override {
    if (!f.Valid()) return true;
    const int ww = ANativeWindow_getWidth(window_);
    const int wh = ANativeWindow_getHeight(window_);
    if (ww <= 0 || wh <= 0) return true;
    int bw = ww, bh = wh;
    if (bw > 1280) {
      bh = int(int64_t(bh) * 1280 / bw);
      bw = 1280;
    }
    if (bw != bufW_ || bh != bufH_) {
      if (ANativeWindow_setBuffersGeometry(window_, bw, bh, WINDOW_FORMAT_RGBA_8888) != 0) return false;
      bufW_ = bw;
      bufH_ = bh;
    }
    ANativeWindow_Buffer buf;
    if (ANativeWindow_lock(window_, &buf, nullptr) != 0) return true;

    // Escala inteira não faz sentido com o buffer reduzido; usa só o aspecto.
    const Rect vp = ComputeViewport(buf.width, buf.height, p.aspect, p.gameAspect, false, p.nativeHeight);
    auto* dst = static_cast<uint32_t*>(buf.bits);
    xmap_.resize(size_t(std::max(vp.w, 0)));
    for (int x = 0; x < vp.w; ++x) xmap_[size_t(x)] = uint32_t(int64_t(x) * f.width / vp.w);

    for (int y = 0; y < buf.height; ++y) {
      uint32_t* row = dst + size_t(y) * buf.stride;
      if (y < vp.y || y >= vp.y + vp.h) {
        std::memset(row, 0, size_t(buf.width) * 4);
        continue;
      }
      std::memset(row, 0, size_t(vp.x) * 4);
      const uint32_t sy = uint32_t(int64_t(y - vp.y) * f.height / vp.h);
      const uint32_t* src = f.pixels.data() + size_t(sy) * f.width;
      for (int x = 0; x < vp.w; ++x) row[vp.x + x] = src[xmap_[size_t(x)]] | 0xFF000000u;
      std::memset(row + vp.x + vp.w, 0, size_t(buf.width - vp.x - vp.w) * 4);
    }
    ANativeWindow_unlockAndPost(window_);
    return true;
  }

 private:
  ANativeWindow* window_;
  int bufW_ = 0, bufH_ = 0;
  std::vector<uint32_t> xmap_;
};

}  // namespace

std::unique_ptr<Presenter> CreateSoftwarePresenter(ANativeWindow* window) {
  return std::make_unique<SoftwarePresenter>(window);
}

}  // namespace ember
