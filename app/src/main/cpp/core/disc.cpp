#include "core/disc.h"

#include <sys/stat.h>
#include <unistd.h>
#include <zlib.h>

#include <algorithm>
#include <cctype>
#include <cerrno>
#include <cstring>
#include <vector>

#include "core/common.h"

namespace ember {

namespace {

class FdFile {
 public:
  explicit FdFile(int fd) : fd_(fd) {}
  ~FdFile() {
    if (fd_ >= 0) ::close(fd_);
  }
  FdFile(const FdFile&) = delete;
  FdFile& operator=(const FdFile&) = delete;

  bool PRead(void* dst, size_t len, uint64_t offset) const {
    auto* p = static_cast<uint8_t*>(dst);
    while (len > 0) {
      const ssize_t r = ::pread(fd_, p, len, off_t(offset));
      if (r < 0) {
        if (errno == EINTR) continue;
        return false;
      }
      if (r == 0) return false;
      p += r;
      len -= size_t(r);
      offset += uint64_t(r);
    }
    return true;
  }

  uint64_t Size() const {
    struct stat st {};
    if (::fstat(fd_, &st) != 0) return 0;
    return uint64_t(st.st_size);
  }

 private:
  int fd_;
};

bool EndsWithCi(const std::string& s, const char* suffix) {
  const size_t n = std::strlen(suffix);
  if (s.size() < n) return false;
  for (size_t i = 0; i < n; ++i) {
    if (std::tolower(static_cast<unsigned char>(s[s.size() - n + i])) != suffix[i]) return false;
  }
  return true;
}

// ISO 2048 ou BIN "raw" 2352 (modo 1 ou modo 2 form 1).
class IsoImage final : public DiscImage {
 public:
  static std::unique_ptr<DiscImage> Create(int fd, std::string* error) {
    auto img = std::unique_ptr<IsoImage>(new IsoImage(fd));
    const uint64_t size = img->file_.Size();
    if (size < 17ull * kSectorSize) {
      if (error) *error = "Imagem de disco pequena demais.";
      return nullptr;
    }
    static const uint8_t kSync[12] = {0x00, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0x00};
    uint8_t head[16];
    bool raw = false;
    if (img->file_.PRead(head, sizeof(head), 0) && std::memcmp(head, kSync, 12) == 0) raw = true;
    else if (size % kSectorSize != 0 && size % 2352 == 0) raw = true;

    if (raw) {
      img->sectorSize_ = 2352;
      uint8_t hdr[16];
      if (!img->file_.PRead(hdr, sizeof(hdr), 16ull * 2352)) {
        if (error) *error = "Falha ao ler o cabeçalho do setor.";
        return nullptr;
      }
      img->dataOffset_ = hdr[15] == 2 ? 24 : 16;
    }
    img->count_ = uint32_t(size / img->sectorSize_);
    return img;
  }

  bool ReadSector(uint32_t lba, uint8_t* out) override {
    if (lba >= count_) return false;
    return file_.PRead(out, kSectorSize, uint64_t(lba) * sectorSize_ + dataOffset_);
  }
  uint32_t SectorCount() const override { return count_; }
  const char* FormatName() const override { return sectorSize_ == 2352 ? "BIN" : "ISO"; }

 private:
  explicit IsoImage(int fd) : file_(fd) {}
  FdFile file_;
  uint32_t sectorSize_ = kSectorSize;
  uint32_t dataOffset_ = 0;
  uint32_t count_ = 0;
};

// CSO (CISO v1): blocos deflate "raw" com tabela de índices.
class CsoImage final : public DiscImage {
 public:
  static std::unique_ptr<DiscImage> Create(int fd, std::string* error) {
    auto img = std::unique_ptr<CsoImage>(new CsoImage(fd));
    if (!img->Init(error)) return nullptr;
    return img;
  }
  ~CsoImage() override { inflateEnd(&zs_); }

  bool ReadSector(uint32_t lba, uint8_t* out) override {
    uint64_t pos = uint64_t(lba) * kSectorSize;
    if (pos + kSectorSize > totalBytes_) return false;
    size_t remaining = kSectorSize;
    while (remaining > 0) {
      const uint32_t block = uint32_t(pos / blockSize_);
      const uint32_t within = uint32_t(pos % blockSize_);
      if (!LoadBlock(block)) return false;
      const size_t n = std::min<size_t>(remaining, blockSize_ - within);
      std::memcpy(out, blockBuf_.data() + within, n);
      out += n;
      pos += n;
      remaining -= n;
    }
    return true;
  }
  uint32_t SectorCount() const override { return uint32_t(totalBytes_ / kSectorSize); }
  const char* FormatName() const override { return "CSO"; }

 private:
  explicit CsoImage(int fd) : file_(fd) { std::memset(&zs_, 0, sizeof(zs_)); }

  bool Init(std::string* error) {
    uint8_t h[24];
    if (!file_.PRead(h, sizeof(h), 0) || std::memcmp(h, "CISO", 4) != 0) {
      if (error) *error = "Cabeçalho CSO inválido.";
      return false;
    }
    totalBytes_ = ReadLE64(h + 8);
    blockSize_ = ReadLE32(h + 16);
    const uint8_t ver = h[20];
    align_ = h[21];
    if (ver > 1 || blockSize_ < kSectorSize || blockSize_ > (1u << 20) || totalBytes_ == 0) {
      if (error) *error = "Variante de CSO não suportada.";
      return false;
    }
    const uint64_t blocks = (totalBytes_ + blockSize_ - 1) / blockSize_;
    index_.resize(size_t(blocks) + 1);
    std::vector<uint8_t> raw(index_.size() * 4);
    if (!file_.PRead(raw.data(), raw.size(), 24)) {
      if (error) *error = "Falha ao ler o índice do CSO.";
      return false;
    }
    for (size_t i = 0; i < index_.size(); ++i) index_[i] = ReadLE32(raw.data() + i * 4);
    blockBuf_.resize(blockSize_);
    if (inflateInit2(&zs_, -15) != Z_OK) {
      if (error) *error = "Falha ao iniciar o zlib.";
      return false;
    }
    return true;
  }

  bool LoadBlock(uint32_t block) {
    if (block == cachedBlock_) return true;
    if (block + 1 >= index_.size()) return false;
    const uint32_t i0 = index_[block], i1 = index_[block + 1];
    const bool plain = (i0 & 0x80000000u) != 0;
    const uint64_t start = uint64_t(i0 & 0x7FFFFFFFu) << align_;
    const uint64_t end = uint64_t(i1 & 0x7FFFFFFFu) << align_;
    if (end < start) return false;
    const uint64_t expected = std::min<uint64_t>(blockSize_, totalBytes_ - uint64_t(block) * blockSize_);

    if (plain) {
      if (!file_.PRead(blockBuf_.data(), size_t(expected), start)) return false;
    } else {
      compBuf_.resize(size_t(end - start));
      if (compBuf_.empty() || !file_.PRead(compBuf_.data(), compBuf_.size(), start)) return false;
      inflateReset(&zs_);
      zs_.next_in = compBuf_.data();
      zs_.avail_in = uInt(compBuf_.size());
      zs_.next_out = blockBuf_.data();
      zs_.avail_out = uInt(blockSize_);
      const int r = inflate(&zs_, Z_FINISH);
      if (r != Z_STREAM_END && !(r == Z_BUF_ERROR && zs_.avail_out == 0) && r != Z_OK) return false;
      if (zs_.total_out < expected) return false;
    }
    cachedBlock_ = block;
    return true;
  }

  FdFile file_;
  uint64_t totalBytes_ = 0;
  uint32_t blockSize_ = 0;
  uint8_t align_ = 0;
  std::vector<uint32_t> index_;
  std::vector<uint8_t> blockBuf_, compBuf_;
  uint32_t cachedBlock_ = UINT32_MAX;
  z_stream zs_;
};

std::string Trim(const std::string& s) {
  size_t a = 0, b = s.size();
  while (a < b && std::isspace(static_cast<unsigned char>(s[a]))) ++a;
  while (b > a && std::isspace(static_cast<unsigned char>(s[b - 1]))) --b;
  return s.substr(a, b - a);
}

std::string ToUpper(std::string s) {
  for (char& c : s) c = char(std::toupper(static_cast<unsigned char>(c)));
  return s;
}

}  // namespace

std::unique_ptr<DiscImage> OpenDiscImage(int fd, const std::string& nameHint, std::string* error) {
  if (fd < 0) {
    if (error) *error = "Arquivo inválido.";
    return nullptr;
  }
  if (EndsWithCi(nameHint, ".chd")) {
    ::close(fd);
    if (error) *error = "CHD ainda não é suportado nesta versão (requer libchdr). Use ISO, BIN ou CSO.";
    return nullptr;
  }
  if (EndsWithCi(nameHint, ".cso")) return CsoImage::Create(fd, error);
  return IsoImage::Create(fd, error);
}

bool ReadRootFile(DiscImage& disc, const std::string& name, std::string& out, size_t maxBytes) {
  uint8_t sec[kSectorSize];
  if (!disc.ReadSector(16, sec) || sec[0] != 1 || std::memcmp(sec + 1, "CD001", 5) != 0) return false;
  const uint8_t* root = sec + 156;
  const uint32_t rootLba = ReadLE32(root + 2);
  const uint32_t rootSize = ReadLE32(root + 10);
  const uint32_t rootSectors = std::min<uint32_t>((rootSize + kSectorSize - 1) / kSectorSize, 64);
  const std::string wanted = ToUpper(name);

  for (uint32_t s = 0; s < rootSectors; ++s) {
    if (!disc.ReadSector(rootLba + s, sec)) return false;
    size_t pos = 0;
    while (pos + 34 <= kSectorSize) {
      const uint8_t len = sec[pos];
      if (len < 34 || pos + len > kSectorSize) break;
      const uint8_t nameLen = sec[pos + 32];
      std::string entry(reinterpret_cast<const char*>(sec + pos + 33), std::min<size_t>(nameLen, len - 33));
      const size_t semi = entry.find(';');
      if (semi != std::string::npos) entry.resize(semi);
      const bool isDir = (sec[pos + 25] & 2) != 0;
      if (!isDir && ToUpper(entry) == wanted) {
        const uint32_t lba = ReadLE32(sec + pos + 2);
        const uint32_t size = std::min<uint32_t>(ReadLE32(sec + pos + 10), uint32_t(maxBytes));
        out.clear();
        uint8_t data[kSectorSize];
        for (uint32_t done = 0, i = 0; done < size; ++i) {
          if (!disc.ReadSector(lba + i, data)) return false;
          const uint32_t n = std::min<uint32_t>(kSectorSize, size - done);
          out.append(reinterpret_cast<const char*>(data), n);
          done += n;
        }
        return true;
      }
      pos += len;
    }
  }
  return false;
}

std::string SerialFromBootPath(const std::string& boot) {
  std::string s = boot;
  const size_t slash = s.find_last_of("\\/:");
  if (slash != std::string::npos) s = s.substr(slash + 1);
  const size_t semi = s.find(';');
  if (semi != std::string::npos) s.resize(semi);
  std::string out;
  for (char c : s) {
    if (c == '_') out += '-';
    else if (c != '.') out += char(std::toupper(static_cast<unsigned char>(c)));
  }
  return out;
}

DiscInfo ProbeDisc(DiscImage& disc) {
  DiscInfo info;
  info.format = disc.FormatName();
  info.sectors = disc.SectorCount();
  std::string cnf;
  if (!ReadRootFile(disc, "SYSTEM.CNF", cnf, 4096)) {
    info.error = "SYSTEM.CNF não encontrado: não parece um disco de PS2.";
    return info;
  }
  size_t start = 0;
  std::string boot1;
  while (start < cnf.size()) {
    size_t end = cnf.find_first_of("\r\n", start);
    if (end == std::string::npos) end = cnf.size();
    const std::string line = cnf.substr(start, end - start);
    start = end + 1;
    const size_t eq = line.find('=');
    if (eq == std::string::npos) continue;
    const std::string key = ToUpper(Trim(line.substr(0, eq)));
    const std::string value = Trim(line.substr(eq + 1));
    if (key == "BOOT2") info.bootElf = value;
    else if (key == "BOOT") boot1 = value;
    else if (key == "VER") info.version = value;
    else if (key == "VMODE") info.videoMode = ToUpper(value);
  }
  if (info.bootElf.empty()) {
    if (!boot1.empty()) {
      info.isPs1 = true;
      info.serial = SerialFromBootPath(boot1);
      info.error = "Disco de PS1 detectado (não suportado).";
    } else {
      info.error = "SYSTEM.CNF sem BOOT2.";
    }
    return info;
  }
  info.serial = SerialFromBootPath(info.bootElf);
  if (info.videoMode.empty()) info.videoMode = "NTSC";
  info.ok = true;
  return info;
}

}  // namespace ember
