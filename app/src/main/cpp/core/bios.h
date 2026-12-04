// Validação do BIOS do usuário (dump do próprio console). Nada de BIOS é distribuído.
#pragma once

#include <cstddef>
#include <cstdint>
#include <string>

namespace ember {

struct BiosInfo {
  bool valid = false;
  std::string error;
  std::string romver;   // ex.: "0220EC20060905"
  std::string version;  // ex.: "2.20"
  std::string region;   // ex.: "Europa"
  std::string type;     // "Retail" / "Dev"
  std::string date;     // "2006-09-05"
};

BiosInfo ParseBios(const uint8_t* data, size_t size);
BiosInfo ParseBiosFile(const std::string& path);

}  // namespace ember
