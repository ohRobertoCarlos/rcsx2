// Save states: fotografia completa da máquina emulada, com miniatura.
//
// Formato (little-endian):
//   0  "EMBRSTAT"   8  u32 versão   12 u32 id do core   16 char serial[16]
//   32 i64 timestamp (unix)   40 u32 largura miniatura   44 u32 altura miniatura
//   48 u32 nº de seções   52 u32 tamanho payload   56 u32 tamanho comprimido   60 u32 crc32
//   64 miniatura RGBA (não comprimida, leitura rápida na lista de slots)
//   .. payload zlib: [u32 tag][u32 tamanho][dados] ...
#pragma once

#include <cstdint>
#include <string>
#include <unordered_map>
#include <vector>

#include "core/frame.h"

namespace ember {

struct StateMeta {
  uint32_t version = 1;
  uint32_t coreId = 0;
  std::string serial;
  int64_t timestamp = 0;
};

struct Thumbnail {
  uint32_t width = 0, height = 0;
  std::vector<uint32_t> rgba;
};

Thumbnail MakeThumbnail(const Frame& frame, float displayAspect, uint32_t maxWidth = 192);

class StateWriter {
 public:
  void AddSection(uint32_t tag, const void* data, size_t size);
  template <class T>
  void AddPod(uint32_t tag, const T& v) {
    AddSection(tag, &v, sizeof(T));
  }
  // Grava em arquivo temporário e renomeia (nunca deixa um slot corrompido pela metade).
  bool WriteToFile(const std::string& path, const StateMeta& meta, const Thumbnail& thumb, std::string* error) const;

 private:
  std::vector<uint8_t> payload_;
  uint32_t sections_ = 0;
};

class StateReader {
 public:
  bool LoadFromFile(const std::string& path, std::string* error);
  const StateMeta& Meta() const { return meta_; }
  bool GetSection(uint32_t tag, const uint8_t** data, size_t* size) const;
  template <class T>
  bool ReadPod(uint32_t tag, T& out) const {
    const uint8_t* d;
    size_t n;
    if (!GetSection(tag, &d, &n) || n != sizeof(T)) return false;
    __builtin_memcpy(&out, d, sizeof(T));
    return true;
  }

  static bool ReadHeader(const std::string& path, StateMeta* meta, Thumbnail* thumb);

 private:
  StateMeta meta_;
  std::vector<uint8_t> payload_;
  std::unordered_map<uint32_t, std::pair<size_t, size_t>> sections_;
};

}  // namespace ember
