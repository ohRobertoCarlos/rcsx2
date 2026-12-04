// Leitura de imagens de disco (ISO, BIN 2352, CSO) e identificação do jogo (SYSTEM.CNF).
#pragma once

#include <cstdint>
#include <memory>
#include <string>

namespace ember {

constexpr uint32_t kSectorSize = 2048;

class DiscImage {
 public:
  virtual ~DiscImage() = default;
  // Lê um setor de dados de 2048 bytes (modo 1 / modo 2 form 1).
  virtual bool ReadSector(uint32_t lba, uint8_t* out) = 0;
  virtual uint32_t SectorCount() const = 0;
  virtual const char* FormatName() const = 0;
};

// Assume a posse do file descriptor (fecha ao destruir). nameHint decide o formato pela extensão.
std::unique_ptr<DiscImage> OpenDiscImage(int fd, const std::string& nameHint, std::string* error);

struct DiscInfo {
  bool ok = false;
  std::string error;
  std::string serial;     // ex.: "SLUS-20312"
  std::string bootElf;    // ex.: "cdrom0:\SLUS_203.12;1"
  std::string version;    // VER do SYSTEM.CNF
  std::string videoMode;  // "NTSC" / "PAL"
  bool isPs1 = false;
  std::string format;
  uint32_t sectors = 0;
};

DiscInfo ProbeDisc(DiscImage& disc);

// Lê um arquivo da raiz do ISO9660 (nome sem ";1", sem diferenciar maiúsculas).
bool ReadRootFile(DiscImage& disc, const std::string& name, std::string& out, size_t maxBytes);

// "cdrom0:\SLUS_203.12;1" -> "SLUS-20312"
std::string SerialFromBootPath(const std::string& boot);

}  // namespace ember
