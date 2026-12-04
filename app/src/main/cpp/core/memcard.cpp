#include "core/memcard.h"

#include <unistd.h>

#include <algorithm>
#include <cstring>

#include "core/common.h"

namespace ember {

// ---------------------------------------------------------------------------------------------
// Arquivo do cartão
// ---------------------------------------------------------------------------------------------

bool MemoryCard::IsValidRawSize(uint64_t size) {
  for (uint32_t mb : {8u, 16u, 32u, 64u}) {
    if (size == RawSizeForMegabytes(mb)) return true;
  }
  return false;
}

bool MemoryCard::CreateBlank(const std::string& path, uint32_t megabytes, std::string* error) {
  if (!IsValidRawSize(RawSizeForMegabytes(megabytes))) {
    if (error) *error = "Tamanho de memory card inválido (use 8, 16, 32 ou 64 MB).";
    return false;
  }
  const std::string tmp = path + ".tmp";
  FILE* f = std::fopen(tmp.c_str(), "wb");
  if (!f) {
    if (error) *error = "Não foi possível criar o arquivo do memory card.";
    return false;
  }
  std::vector<uint8_t> block(size_t(kRawPageSize) * kPagesPerBlock, 0xFF);
  const uint32_t blocks = megabytes * kPagesPerMegabyte / kPagesPerBlock;
  bool ok = true;
  for (uint32_t i = 0; i < blocks && ok; ++i) ok = std::fwrite(block.data(), 1, block.size(), f) == block.size();
  ok = (std::fflush(f) == 0) && ok;
  if (ok) ::fsync(fileno(f));
  std::fclose(f);
  if (!ok || std::rename(tmp.c_str(), path.c_str()) != 0) {
    std::remove(tmp.c_str());
    if (error) *error = "Falha ao gravar o memory card (espaço insuficiente?).";
    return false;
  }
  return true;
}

MemoryCard::~MemoryCard() { Close(); }

bool MemoryCard::Open(const std::string& path, std::string* error) {
  Close();
  FILE* f = std::fopen(path.c_str(), "r+b");
  if (!f) {
    if (error) *error = "Não foi possível abrir o memory card: " + path;
    return false;
  }
  std::fseek(f, 0, SEEK_END);
  const uint64_t size = uint64_t(std::ftell(f));
  if (!IsValidRawSize(size)) {
    std::fclose(f);
    if (error) *error = "Arquivo não é um memory card .ps2 válido (tamanho inesperado).";
    return false;
  }
  file_ = f;
  path_ = path;
  pageCount_ = uint32_t(size / kRawPageSize);
  return true;
}

void MemoryCard::Close() {
  if (!file_) return;
  Flush();
  std::fclose(file_);
  file_ = nullptr;
  pageCount_ = 0;
}

bool MemoryCard::ReadPage(uint32_t page, uint8_t* out528) {
  if (!file_ || page >= pageCount_) return false;
  if (std::fseek(file_, long(uint64_t(page) * kRawPageSize), SEEK_SET) != 0) return false;
  return std::fread(out528, 1, kRawPageSize, file_) == kRawPageSize;
}

bool MemoryCard::WritePage(uint32_t page, const uint8_t* data528) {
  if (!file_ || page >= pageCount_) return false;
  if (std::fseek(file_, long(uint64_t(page) * kRawPageSize), SEEK_SET) != 0) return false;
  dirty_ = true;
  return std::fwrite(data528, 1, kRawPageSize, file_) == kRawPageSize;
}

bool MemoryCard::EraseBlock(uint32_t block) {
  const uint32_t first = block * kPagesPerBlock;
  if (!file_ || first + kPagesPerBlock > pageCount_) return false;
  static const std::vector<uint8_t> ff(size_t(kRawPageSize) * kPagesPerBlock, 0xFF);
  if (std::fseek(file_, long(uint64_t(first) * kRawPageSize), SEEK_SET) != 0) return false;
  dirty_ = true;
  return std::fwrite(ff.data(), 1, ff.size(), file_) == ff.size();
}

void MemoryCard::Flush() {
  if (!file_ || !dirty_) return;
  std::fflush(file_);
  ::fsync(fileno(file_));
  dirty_ = false;
}

// ---------------------------------------------------------------------------------------------
// Sistema de arquivos do cartão (somente leitura, para o gerenciador de saves)
// ---------------------------------------------------------------------------------------------

namespace {

constexpr char kMagic[] = "Sony PS2 Memory Card Format ";
constexpr uint16_t kModeExists = 0x8000;
constexpr uint16_t kModeDir = 0x0020;
constexpr uint32_t kDirEntrySize = 512;

class CardFs {
 public:
  explicit CardFs(const std::vector<uint8_t>& img) : img_(img) {}

  bool Init(std::string* error) {
    if (img_.size() % MemoryCard::kRawPageSize == 0) stride_ = MemoryCard::kRawPageSize;
    else if (img_.size() % MemoryCard::kPageSize == 0) stride_ = MemoryCard::kPageSize;
    else {
      *error = "Tamanho de arquivo inválido.";
      return false;
    }
    pages_ = uint32_t(img_.size() / stride_);
    const uint8_t* sb = img_.data();
    if (std::memcmp(sb, kMagic, sizeof(kMagic) - 1) != 0) return false;  // não formatado
    pageLen_ = ReadLE16(sb + 0x28);
    pagesPerCluster_ = ReadLE16(sb + 0x2A);
    clustersPerCard_ = ReadLE32(sb + 0x30);
    allocOffset_ = ReadLE32(sb + 0x34);
    allocEnd_ = ReadLE32(sb + 0x38);
    rootCluster_ = ReadLE32(sb + 0x3C);
    if (pageLen_ != MemoryCard::kPageSize || pagesPerCluster_ == 0 || pagesPerCluster_ > 16 ||
        clustersPerCard_ == 0 || clustersPerCard_ * pagesPerCluster_ > pages_ || allocEnd_ > clustersPerCard_) {
      *error = "Superbloco corrompido.";
      return false;
    }
    clusterSize_ = uint32_t(pageLen_) * pagesPerCluster_;
    const uint32_t perCluster = clusterSize_ / 4;

    // FAT em dois níveis: ifc_list -> clusters indiretos -> clusters de FAT.
    std::vector<uint8_t> buf(clusterSize_), fatBuf(clusterSize_);
    for (uint32_t i = 0; i < 32 && fat_.size() < allocEnd_; ++i) {
      const uint32_t ifc = ReadLE32(sb + 0x50 + i * 4);
      if (ifc == 0xFFFFFFFFu || !ReadCluster(ifc, buf.data())) break;
      for (uint32_t j = 0; j < perCluster && fat_.size() < allocEnd_; ++j) {
        const uint32_t fc = ReadLE32(buf.data() + j * 4);
        if (fc == 0xFFFFFFFFu || !ReadCluster(fc, fatBuf.data())) break;
        for (uint32_t k = 0; k < perCluster && fat_.size() < allocEnd_; ++k)
          fat_.push_back(ReadLE32(fatBuf.data() + k * 4));
      }
    }
    if (fat_.empty()) {
      *error = "FAT ilegível.";
      return false;
    }
    formatted_ = true;
    return true;
  }

  bool Formatted() const { return formatted_; }
  uint32_t ClusterSize() const { return clusterSize_; }
  uint32_t RootCluster() const { return rootCluster_; }

  uint32_t FreeClusters() const {
    uint32_t n = 0;
    for (uint32_t e : fat_) n += (e & 0x80000000u) ? 0 : 1;
    return n;
  }

  bool ReadCluster(uint32_t absCluster, uint8_t* out) const {
    const uint64_t firstPage = uint64_t(absCluster) * pagesPerCluster_;
    if (firstPage + pagesPerCluster_ > pages_) return false;
    for (uint32_t p = 0; p < pagesPerCluster_; ++p)
      std::memcpy(out + p * pageLen_, img_.data() + (firstPage + p) * stride_, pageLen_);
    return true;
  }

  // Lê `count` bytes seguindo a cadeia da FAT a partir do cluster relativo `first`.
  bool ReadChain(uint32_t first, uint32_t count, std::vector<uint8_t>& out) const {
    out.clear();
    std::vector<uint8_t> buf(clusterSize_);
    uint32_t c = first;
    for (uint32_t guard = 0; out.size() < count && guard < fat_.size() + 1; ++guard) {
      if (c >= fat_.size() || !ReadCluster(c + allocOffset_, buf.data())) return false;
      const size_t n = std::min<size_t>(clusterSize_, count - out.size());
      out.insert(out.end(), buf.begin(), buf.begin() + long(n));
      const uint32_t e = fat_[c];
      if ((e & 0x80000000u) == 0) return out.size() >= count;  // cluster livre: cadeia quebrada
      const uint32_t next = e & 0x7FFFFFFFu;
      if (next == 0x7FFFFFFFu) break;
      c = next;
    }
    return out.size() >= count;
  }

 private:
  const std::vector<uint8_t>& img_;
  uint32_t stride_ = 0, pages_ = 0;
  uint16_t pageLen_ = 0, pagesPerCluster_ = 0;
  uint32_t clustersPerCard_ = 0, allocOffset_ = 0, allocEnd_ = 0, rootCluster_ = 0, clusterSize_ = 0;
  std::vector<uint32_t> fat_;
  bool formatted_ = false;
};

struct DirEntry {
  uint16_t mode;
  uint32_t length;
  uint32_t cluster;
  uint8_t modified[8];
  std::string name;
};

DirEntry ParseEntry(const uint8_t* e) {
  DirEntry d;
  d.mode = ReadLE16(e);
  d.length = ReadLE32(e + 4);
  d.cluster = ReadLE32(e + 0x10);
  std::memcpy(d.modified, e + 0x18, 8);
  const char* n = reinterpret_cast<const char*>(e + 0x40);
  d.name.assign(n, strnlen(n, 32));
  return d;
}

bool ReadDirectory(const CardFs& fs, uint32_t cluster, uint32_t maxEntries, std::vector<DirEntry>& out) {
  std::vector<uint8_t> raw;
  // A primeira entrada (".") informa quantas entradas o diretório tem.
  if (!fs.ReadChain(cluster, kDirEntrySize, raw)) return false;
  const uint32_t count = std::min(ParseEntry(raw.data()).length, maxEntries);
  if (!fs.ReadChain(cluster, count * kDirEntrySize, raw)) return false;
  out.clear();
  for (uint32_t i = 0; i < count; ++i) out.push_back(ParseEntry(raw.data() + i * kDirEntrySize));
  return true;
}

std::string FormatTimestamp(const uint8_t t[8]) {
  const unsigned year = ReadLE16(t + 6);
  if (year < 1990 || year > 2200 || t[5] == 0 || t[5] > 12) return {};
  char buf[32];
  std::snprintf(buf, sizeof(buf), "%04u-%02u-%02u %02u:%02u", year, t[5], t[4], t[3], t[2]);
  return buf;
}

}  // namespace

std::string SjisTitleToUtf8(const uint8_t* s, size_t maxLen) {
  std::string out;
  for (size_t i = 0; i < maxLen && s[i] != 0;) {
    const uint8_t b = s[i];
    if (b < 0x80) {
      out += char(b);
      ++i;
      continue;
    }
    if (i + 1 >= maxLen) break;
    const uint16_t c = uint16_t((b << 8) | s[i + 1]);
    i += 2;
    char ch = '?';
    if (c >= 0x824F && c <= 0x8258) ch = char('0' + (c - 0x824F));
    else if (c >= 0x8260 && c <= 0x8279) ch = char('A' + (c - 0x8260));
    else if (c >= 0x8281 && c <= 0x829A) ch = char('a' + (c - 0x8281));
    else {
      switch (c) {
        case 0x8140: ch = ' '; break;
        case 0x8143: ch = ','; break;
        case 0x8144: ch = '.'; break;
        case 0x8146: ch = ':'; break;
        case 0x8147: ch = ';'; break;
        case 0x8148: ch = '?'; break;
        case 0x8149: ch = '!'; break;
        case 0x8151: ch = '_'; break;
        case 0x815B: case 0x815C: case 0x815D: case 0x817C: ch = '-'; break;
        case 0x815E: ch = '/'; break;
        case 0x8166: ch = '\''; break;
        case 0x8168: ch = '"'; break;
        case 0x8169: ch = '('; break;
        case 0x816A: ch = ')'; break;
        case 0x816D: ch = '['; break;
        case 0x816E: ch = ']'; break;
        case 0x817B: ch = '+'; break;
        case 0x8181: ch = '='; break;
        case 0x8190: ch = '$'; break;
        case 0x8193: ch = '%'; break;
        case 0x8194: ch = '#'; break;
        case 0x8195: ch = '&'; break;
        case 0x8196: ch = '*'; break;
        case 0x8197: ch = '@'; break;
        default: break;
      }
    }
    out += ch;
  }
  // Remove espaços repetidos/finais.
  std::string compact;
  for (char c : out) {
    if (c == ' ' && (compact.empty() || compact.back() == ' ')) continue;
    compact += c;
  }
  while (!compact.empty() && compact.back() == ' ') compact.pop_back();
  return compact;
}

McDirectory ParseMemoryCardImage(const std::vector<uint8_t>& image) {
  McDirectory dir;
  dir.ok = true;
  CardFs fs(image);
  std::string err;
  const bool hasFs = fs.Init(&err);
  dir.sizeMegabytes = uint32_t(image.size() / (MemoryCard::kPagesPerMegabyte *
                                               (image.size() % MemoryCard::kRawPageSize == 0
                                                    ? MemoryCard::kRawPageSize
                                                    : MemoryCard::kPageSize)));
  if (!hasFs) {
    dir.error = err;  // vazio = simplesmente não formatado
    return dir;
  }
  dir.formatted = true;
  dir.freeBytes = fs.FreeClusters() * fs.ClusterSize();

  std::vector<DirEntry> root;
  if (!ReadDirectory(fs, fs.RootCluster(), 4096, root)) {
    dir.error = "Diretório raiz ilegível.";
    return dir;
  }
  for (const DirEntry& e : root) {
    if ((e.mode & kModeExists) == 0 || (e.mode & kModeDir) == 0) continue;
    if (e.name == "." || e.name == "..") continue;
    McSave save;
    save.directory = e.name;
    save.modified = FormatTimestamp(e.modified);
    uint32_t clusters = (e.length + 1) / 2;  // 2 entradas por cluster de 1 KB
    std::vector<DirEntry> files;
    if (ReadDirectory(fs, e.cluster, 512, files)) {
      for (const DirEntry& f : files) {
        if ((f.mode & kModeExists) == 0 || (f.mode & kModeDir) != 0) continue;
        clusters += (f.length + fs.ClusterSize() - 1) / fs.ClusterSize();
        if (f.name == "icon.sys" && f.length >= 0xC0 + 68) {
          std::vector<uint8_t> icon;
          if (fs.ReadChain(f.cluster, 0xC0 + 68, icon) && std::memcmp(icon.data(), "PS2D", 4) == 0)
            save.title = SjisTitleToUtf8(icon.data() + 0xC0, 68);
        }
      }
    }
    save.sizeBytes = clusters * fs.ClusterSize();
    if (save.title.empty()) save.title = save.directory;
    dir.saves.push_back(std::move(save));
  }
  return dir;
}

McDirectory ReadMemoryCardDirectory(const std::string& path) {
  McDirectory dir;
  FILE* f = std::fopen(path.c_str(), "rb");
  if (!f) {
    dir.error = "Não foi possível abrir o cartão.";
    return dir;
  }
  std::fseek(f, 0, SEEK_END);
  const long size = std::ftell(f);
  std::fseek(f, 0, SEEK_SET);
  if (size <= 0 || size > long(MemoryCard::RawSizeForMegabytes(64))) {
    std::fclose(f);
    dir.error = "Tamanho de cartão inválido.";
    return dir;
  }
  std::vector<uint8_t> img(static_cast<size_t>(size));
  const bool ok = std::fread(img.data(), 1, img.size(), f) == img.size();
  std::fclose(f);
  if (!ok) {
    dir.error = "Falha ao ler o cartão.";
    return dir;
  }
  return ParseMemoryCardImage(img);
}

}  // namespace ember
