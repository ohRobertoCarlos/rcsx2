#include "core/savestate.h"

#include <unistd.h>
#include <zlib.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>

#include "core/common.h"

namespace ember {

namespace {
constexpr char kMagic[8] = {'E', 'M', 'B', 'R', 'S', 'T', 'A', 'T'};
constexpr size_t kHeaderSize = 64;
constexpr uint32_t kMaxThumb = 512;
constexpr uint32_t kMaxPayload = 512u << 20;

bool ParseHeader(const uint8_t* h, StateMeta& meta, uint32_t& tw, uint32_t& th, uint32_t& sections,
                 uint32_t& payloadSize, uint32_t& compSize, uint32_t& crc) {
  if (std::memcmp(h, kMagic, 8) != 0) return false;
  meta.version = ReadLE32(h + 8);
  meta.coreId = ReadLE32(h + 12);
  const char* s = reinterpret_cast<const char*>(h + 16);
  meta.serial.assign(s, strnlen(s, 16));
  meta.timestamp = int64_t(ReadLE64(h + 32));
  tw = ReadLE32(h + 40);
  th = ReadLE32(h + 44);
  sections = ReadLE32(h + 48);
  payloadSize = ReadLE32(h + 52);
  compSize = ReadLE32(h + 56);
  crc = ReadLE32(h + 60);
  return meta.version == 1 && tw <= kMaxThumb && th <= kMaxThumb && payloadSize <= kMaxPayload &&
         compSize <= kMaxPayload;
}
}  // namespace

Thumbnail MakeThumbnail(const Frame& frame, float displayAspect, uint32_t maxWidth) {
  Thumbnail t;
  if (!frame.Valid() || maxWidth == 0) return t;
  if (!(displayAspect > 0.1f)) displayAspect = 4.0f / 3.0f;
  t.width = std::min(maxWidth, kMaxThumb);
  t.height = std::clamp(uint32_t(std::lround(t.width / displayAspect)), 1u, kMaxThumb);
  t.rgba.resize(size_t(t.width) * t.height);
  // Média de caixa 2x2 sobre amostras pontuais: barato e sem serrilhado forte.
  for (uint32_t y = 0; y < t.height; ++y) {
    const uint32_t sy0 = uint32_t((uint64_t(y) * 2 + 0) * frame.height / (t.height * 2));
    const uint32_t sy1 = uint32_t((uint64_t(y) * 2 + 1) * frame.height / (t.height * 2));
    for (uint32_t x = 0; x < t.width; ++x) {
      const uint32_t sx0 = uint32_t((uint64_t(x) * 2 + 0) * frame.width / (t.width * 2));
      const uint32_t sx1 = uint32_t((uint64_t(x) * 2 + 1) * frame.width / (t.width * 2));
      const uint32_t p[4] = {frame.pixels[size_t(sy0) * frame.width + sx0], frame.pixels[size_t(sy0) * frame.width + sx1],
                             frame.pixels[size_t(sy1) * frame.width + sx0], frame.pixels[size_t(sy1) * frame.width + sx1]};
      uint32_t r = 0, g = 0, b = 0;
      for (uint32_t v : p) {
        r += v & 0xFF;
        g += (v >> 8) & 0xFF;
        b += (v >> 16) & 0xFF;
      }
      t.rgba[size_t(y) * t.width + x] = PackRGBA(r / 4, g / 4, b / 4);
    }
  }
  return t;
}

void StateWriter::AddSection(uint32_t tag, const void* data, size_t size) {
  uint8_t hdr[8];
  WriteLE32(hdr, tag);
  WriteLE32(hdr + 4, uint32_t(size));
  payload_.insert(payload_.end(), hdr, hdr + 8);
  const auto* p = static_cast<const uint8_t*>(data);
  payload_.insert(payload_.end(), p, p + size);
  ++sections_;
}

bool StateWriter::WriteToFile(const std::string& path, const StateMeta& meta, const Thumbnail& thumb,
                              std::string* error) const {
  uLongf compSize = compressBound(uLong(payload_.size()));
  std::vector<uint8_t> comp(compSize);
  // Nível 1: rápido (o save state é gravado no meio da partida, não pode engasgar).
  if (compress2(comp.data(), &compSize, payload_.data(), uLong(payload_.size()), 1) != Z_OK) {
    if (error) *error = "Falha ao comprimir o estado.";
    return false;
  }
  const uint32_t crc = uint32_t(crc32(0L, payload_.data(), uInt(payload_.size())));

  uint8_t h[kHeaderSize] = {};
  std::memcpy(h, kMagic, 8);
  WriteLE32(h + 8, 1);
  WriteLE32(h + 12, meta.coreId);
  std::memcpy(h + 16, meta.serial.data(), std::min<size_t>(meta.serial.size(), 16));
  WriteLE64(h + 32, uint64_t(meta.timestamp));
  const bool hasThumb = thumb.rgba.size() == size_t(thumb.width) * thumb.height && thumb.width <= kMaxThumb &&
                        thumb.height <= kMaxThumb;
  WriteLE32(h + 40, hasThumb ? thumb.width : 0);
  WriteLE32(h + 44, hasThumb ? thumb.height : 0);
  WriteLE32(h + 48, sections_);
  WriteLE32(h + 52, uint32_t(payload_.size()));
  WriteLE32(h + 56, uint32_t(compSize));
  WriteLE32(h + 60, crc);

  const std::string tmp = path + ".tmp";
  FILE* f = std::fopen(tmp.c_str(), "wb");
  if (!f) {
    if (error) *error = "Não foi possível criar o arquivo de estado.";
    return false;
  }
  bool ok = std::fwrite(h, 1, sizeof(h), f) == sizeof(h);
  if (ok && hasThumb && !thumb.rgba.empty())
    ok = std::fwrite(thumb.rgba.data(), 4, thumb.rgba.size(), f) == thumb.rgba.size();
  if (ok) ok = std::fwrite(comp.data(), 1, compSize, f) == compSize;
  ok = (std::fflush(f) == 0) && ok;
  if (ok) ::fsync(fileno(f));
  std::fclose(f);
  if (!ok || std::rename(tmp.c_str(), path.c_str()) != 0) {
    std::remove(tmp.c_str());
    if (error) *error = "Falha ao gravar o estado (espaço insuficiente?).";
    return false;
  }
  return true;
}

bool StateReader::ReadHeader(const std::string& path, StateMeta* meta, Thumbnail* thumb) {
  FILE* f = std::fopen(path.c_str(), "rb");
  if (!f) return false;
  uint8_t h[kHeaderSize];
  StateMeta m;
  uint32_t tw, th, sections, payloadSize, compSize, crc;
  bool ok = std::fread(h, 1, sizeof(h), f) == sizeof(h) &&
            ParseHeader(h, m, tw, th, sections, payloadSize, compSize, crc);
  if (ok && thumb) {
    thumb->width = tw;
    thumb->height = th;
    thumb->rgba.resize(size_t(tw) * th);
    ok = thumb->rgba.empty() || std::fread(thumb->rgba.data(), 4, thumb->rgba.size(), f) == thumb->rgba.size();
  }
  std::fclose(f);
  if (ok && meta) *meta = m;
  return ok;
}

bool StateReader::LoadFromFile(const std::string& path, std::string* error) {
  auto fail = [&](const char* msg) {
    if (error) *error = msg;
    return false;
  };
  FILE* f = std::fopen(path.c_str(), "rb");
  if (!f) return fail("Estado não encontrado.");
  uint8_t h[kHeaderSize];
  uint32_t tw, th, sections, payloadSize, compSize, crc;
  if (std::fread(h, 1, sizeof(h), f) != sizeof(h) ||
      !ParseHeader(h, meta_, tw, th, sections, payloadSize, compSize, crc)) {
    std::fclose(f);
    return fail("Arquivo de estado inválido ou de versão incompatível.");
  }
  std::fseek(f, long(kHeaderSize + size_t(tw) * th * 4), SEEK_SET);
  std::vector<uint8_t> comp(compSize);
  const bool readOk = std::fread(comp.data(), 1, comp.size(), f) == comp.size();
  std::fclose(f);
  if (!readOk) return fail("Arquivo de estado truncado.");

  payload_.resize(payloadSize);
  uLongf outSize = payloadSize;
  if (uncompress(payload_.data(), &outSize, comp.data(), uLong(comp.size())) != Z_OK || outSize != payloadSize)
    return fail("Estado corrompido (descompressão falhou).");
  if (uint32_t(crc32(0L, payload_.data(), uInt(payload_.size()))) != crc) return fail("Estado corrompido (CRC).");

  sections_.clear();
  size_t pos = 0;
  for (uint32_t i = 0; i < sections; ++i) {
    if (pos + 8 > payload_.size()) return fail("Estado corrompido (seções).");
    const uint32_t tag = ReadLE32(payload_.data() + pos);
    const uint32_t size = ReadLE32(payload_.data() + pos + 4);
    pos += 8;
    if (pos + size > payload_.size()) return fail("Estado corrompido (seções).");
    sections_[tag] = {pos, size};
    pos += size;
  }
  return true;
}

bool StateReader::GetSection(uint32_t tag, const uint8_t** data, size_t* size) const {
  auto it = sections_.find(tag);
  if (it == sections_.end()) return false;
  *data = payload_.data() + it->second.first;
  *size = it->second.second;
  return true;
}

}  // namespace ember
