// Utilitários comuns do core (sem dependências de plataforma).
#pragma once

#include <cstdint>
#include <cstdio>
#include <string>

#if defined(__ANDROID__)
#include <android/log.h>
#define EMU_LOG(...) __android_log_print(ANDROID_LOG_INFO, "PS2Core", __VA_ARGS__)
#define EMU_ERR(...) __android_log_print(ANDROID_LOG_ERROR, "PS2Core", __VA_ARGS__)
#else
#define EMU_LOG(...) (std::fprintf(stderr, __VA_ARGS__), std::fputc('\n', stderr))
#define EMU_ERR(...) EMU_LOG(__VA_ARGS__)
#endif

namespace ember {

inline uint16_t ReadLE16(const uint8_t* p) { return uint16_t(p[0] | (p[1] << 8)); }
inline uint32_t ReadLE32(const uint8_t* p) {
  return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
}
inline uint64_t ReadLE64(const uint8_t* p) { return uint64_t(ReadLE32(p)) | (uint64_t(ReadLE32(p + 4)) << 32); }
inline void WriteLE32(uint8_t* p, uint32_t v) {
  p[0] = uint8_t(v);
  p[1] = uint8_t(v >> 8);
  p[2] = uint8_t(v >> 16);
  p[3] = uint8_t(v >> 24);
}
inline void WriteLE64(uint8_t* p, uint64_t v) {
  WriteLE32(p, uint32_t(v));
  WriteLE32(p + 4, uint32_t(v >> 32));
}

constexpr uint32_t FourCC(char a, char b, char c, char d) {
  return uint32_t(uint8_t(a)) | (uint32_t(uint8_t(b)) << 8) | (uint32_t(uint8_t(c)) << 16) |
         (uint32_t(uint8_t(d)) << 24);
}

inline std::string JsonEscape(const std::string& s) {
  std::string out;
  out.reserve(s.size() + 2);
  for (unsigned char c : s) {
    switch (c) {
      case '"': out += "\\\""; break;
      case '\\': out += "\\\\"; break;
      case '\n': out += "\\n"; break;
      case '\r': out += "\\r"; break;
      case '\t': out += "\\t"; break;
      default:
        if (c < 0x20) {
          char buf[8];
          std::snprintf(buf, sizeof(buf), "\\u%04x", c);
          out += buf;
        } else {
          out += char(c);
        }
    }
  }
  return out;
}

// Botões do DualShock 2 (mesma ordem de bits usada no Kotlin: PadButtons.kt).
enum PadButton : uint32_t {
  kPadSelect = 1u << 0,
  kPadL3 = 1u << 1,
  kPadR3 = 1u << 2,
  kPadStart = 1u << 3,
  kPadUp = 1u << 4,
  kPadRight = 1u << 5,
  kPadDown = 1u << 6,
  kPadLeft = 1u << 7,
  kPadL2 = 1u << 8,
  kPadR2 = 1u << 9,
  kPadL1 = 1u << 10,
  kPadR1 = 1u << 11,
  kPadTriangle = 1u << 12,
  kPadCircle = 1u << 13,
  kPadCross = 1u << 14,
  kPadSquare = 1u << 15,
};

struct PadState {
  uint32_t buttons = 0;
  float lx = 0, ly = 0, rx = 0, ry = 0;  // -1..1
};

}  // namespace ember
