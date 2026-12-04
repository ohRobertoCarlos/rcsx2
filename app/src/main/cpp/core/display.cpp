#include "core/display.h"

#include <algorithm>
#include <cmath>

namespace ember {

AspectMode AspectModeFromInt(int v) {
  if (v < 0 || v > int(AspectMode::Stretch)) return AspectMode::Auto;
  return AspectMode(v);
}

float TargetAspect(AspectMode mode, float gameAspect) {
  switch (mode) {
    case AspectMode::Auto: return gameAspect > 0.1f ? gameAspect : 4.0f / 3.0f;
    case AspectMode::Ratio4_3: return 4.0f / 3.0f;
    case AspectMode::Ratio16_9: return 16.0f / 9.0f;
    case AspectMode::Ratio16_10: return 16.0f / 10.0f;
    case AspectMode::Ratio3_2: return 3.0f / 2.0f;
    case AspectMode::Ratio21_9: return 21.0f / 9.0f;
    case AspectMode::Stretch: return 0.0f;
  }
  return 4.0f / 3.0f;
}

static Rect Centered(int surfaceW, int surfaceH, int w, int h) {
  w = std::clamp(w, 1, surfaceW);
  h = std::clamp(h, 1, surfaceH);
  return Rect{(surfaceW - w) / 2, (surfaceH - h) / 2, w, h};
}

Rect ComputeViewport(int surfaceW, int surfaceH, AspectMode mode, float gameAspect, bool integerScale,
                     int nativeHeight) {
  if (surfaceW <= 0 || surfaceH <= 0) return Rect{};
  const float ar = TargetAspect(mode, gameAspect);
  if (ar <= 0.0f) return Rect{0, 0, surfaceW, surfaceH};

  if (integerScale && nativeHeight > 0) {
    for (int k = surfaceH / nativeHeight; k >= 1; --k) {
      const int h = k * nativeHeight;
      const int w = int(std::lround(h * ar));
      if (w <= surfaceW) return Centered(surfaceW, surfaceH, w, h);
    }
    // Tela menor que 1x nativo: cai para o ajuste normal.
  }

  const float surfaceAr = float(surfaceW) / float(surfaceH);
  int w, h;
  if (surfaceAr > ar) {
    h = surfaceH;
    w = int(std::lround(surfaceH * ar));
  } else {
    w = surfaceW;
    h = int(std::lround(surfaceW / ar));
  }
  return Centered(surfaceW, surfaceH, w, h);
}

void ComputeInternalResolution(float scale, int nativeW, int nativeH, int& outW, int& outH) {
  if (!(scale > 0.0f)) scale = 1.0f;
  scale = std::clamp(scale, 0.25f, 8.0f);
  int w = int(std::lround(nativeW * scale));
  int h = int(std::lround(nativeH * scale));
  w = std::clamp(w, 16, kMaxInternalDimension) & ~1;
  h = std::clamp(h, 16, kMaxInternalDimension) & ~1;
  outW = w;
  outH = h;
}

}  // namespace ember
