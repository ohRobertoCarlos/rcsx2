// Memory card virtual no formato bruto do PS2 (.ps2, mesmo layout usado pelo PCSX2).
//
// É assim que o progresso é salvo "como em um PS2": o próprio jogo grava no cartão pelo
// menu dele; o arquivo persiste no aparelho e pode ser exportado/importado.
// Um cartão novo é criado "em branco" (0xFF, igual à flash apagada); o BIOS ou o jogo
// oferecem formatá-lo na primeira vez, como no console.
#pragma once

#include <cstdint>
#include <cstdio>
#include <string>
#include <vector>

namespace ember {

class MemoryCard {
 public:
  static constexpr uint32_t kPageSize = 512;
  static constexpr uint32_t kSpareSize = 16;  // ECC
  static constexpr uint32_t kRawPageSize = kPageSize + kSpareSize;
  static constexpr uint32_t kPagesPerBlock = 16;
  static constexpr uint32_t kPagesPerMegabyte = 2048;  // 8 MB = 16384 páginas
  static constexpr uint64_t RawSizeForMegabytes(uint32_t mb) { return uint64_t(mb) * kPagesPerMegabyte * kRawPageSize; }
  static bool IsValidRawSize(uint64_t size);

  static bool CreateBlank(const std::string& path, uint32_t megabytes, std::string* error);

  MemoryCard() = default;
  ~MemoryCard();
  MemoryCard(const MemoryCard&) = delete;
  MemoryCard& operator=(const MemoryCard&) = delete;

  bool Open(const std::string& path, std::string* error);
  void Close();
  bool IsOpen() const { return file_ != nullptr; }
  const std::string& Path() const { return path_; }
  uint32_t PageCount() const { return pageCount_; }

  // Interface usada pela emulação do SIO2 (comandos de leitura/escrita/apagamento do cartão).
  // O BIOS do PS2 envia/valida o ECC junto com os dados; aqui só armazenamos as 528 bytes.
  bool ReadPage(uint32_t page, uint8_t* out528);
  bool WritePage(uint32_t page, const uint8_t* data528);
  bool EraseBlock(uint32_t block);
  void Flush();

 private:
  FILE* file_ = nullptr;
  std::string path_;
  uint32_t pageCount_ = 0;
  bool dirty_ = false;
};

struct McSave {
  std::string directory;  // ex.: "BASLUS-20312GAME"
  std::string title;      // título do icon.sys (convertido de Shift-JIS)
  uint32_t sizeBytes = 0;
  std::string modified;   // "AAAA-MM-DD HH:MM"
};

struct McDirectory {
  bool ok = false;         // arquivo lido
  bool formatted = false;  // superbloco presente
  std::string error;
  uint32_t sizeMegabytes = 0;
  uint32_t freeBytes = 0;
  std::vector<McSave> saves;
};

// Lê o sistema de arquivos do cartão (superbloco, FAT indireta, diretório raiz).
McDirectory ReadMemoryCardDirectory(const std::string& path);
McDirectory ParseMemoryCardImage(const std::vector<uint8_t>& image);

// Converte o título Shift-JIS do icon.sys (caracteres de largura total) para UTF-8.
std::string SjisTitleToUtf8(const uint8_t* sjis, size_t maxLen);

}  // namespace ember
