// Cálculo de resolução interna (qualidade) e da área de exibição (formato de tela).
#pragma once

#include <cstdint>

namespace ember {

// Os códigos são persistidos no Kotlin (AspectRatioMode.code) — não reordenar.
enum class AspectMode : int {
  Auto = 0,       // usa o formato informado pelo jogo (4:3 ou 16:9)
  Ratio4_3 = 1,
  Ratio16_9 = 2,
  Ratio16_10 = 3,
  Ratio3_2 = 4,
  Ratio21_9 = 5,
  Stretch = 6,    // preenche a tela inteira
};

struct Rect {
  int x = 0, y = 0, w = 0, h = 0;
};

constexpr int kNativeWidth = 640;
constexpr int kNativeHeightNtsc = 448;
constexpr int kNativeHeightPal = 512;
constexpr int kMaxInternalDimension = 8192;

AspectMode AspectModeFromInt(int v);

// Proporção de destino; retorna <= 0 para "esticar".
float TargetAspect(AspectMode mode, float gameAspect);

// Retângulo centralizado (letterbox/pillarbox) dentro da superfície.
// integerScale: usa múltiplos inteiros da altura nativa (pixels uniformes, sem shimmering).
Rect ComputeViewport(int surfaceW, int surfaceH, AspectMode mode, float gameAspect, bool integerScale,
                     int nativeHeight);

// Resolução interna de renderização: nativa (640x448/512) * escala.
// scale < 1 = qualidade baixa (mais leve), 1 = nativa, > 1 = alta (upscaling).
void ComputeInternalResolution(float scale, int nativeW, int nativeH, int& outW, int& outH);

}  // namespace ember
