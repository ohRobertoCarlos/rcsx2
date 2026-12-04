#pragma once

#include <cstdint>
#include <vector>

namespace ember {

// Quadro de vídeo produzido pelo core, na resolução interna (nativa * escala).
// Pixels RGBA8 (byte 0 = R), linha 0 no topo.
struct Frame {
  uint32_t width = 0;
  uint32_t height = 0;
  std::vector<uint32_t> pixels;
  float displayAspect = 4.0f / 3.0f;  // formato que o jogo pede (4:3 ou 16:9)

  bool Valid() const { return width > 0 && height > 0 && pixels.size() == size_t(width) * height; }
};

constexpr uint32_t PackRGBA(uint32_t r, uint32_t g, uint32_t b, uint32_t a = 255) {
  return (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | ((a & 0xFF) << 24);
}

}  // namespace ember
