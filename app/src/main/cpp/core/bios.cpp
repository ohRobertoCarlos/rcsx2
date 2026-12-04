#include "core/bios.h"

#include <algorithm>
#include <cctype>
#include <cstdio>
#include <cstring>
#include <vector>

#include "core/common.h"

namespace ember {

static const char* RegionName(char c) {
  switch (c) {
    case 'J': return "Japão";
    case 'A': return "EUA";
    case 'E': return "Europa";
    case 'H': return "Ásia";
    case 'C': return "China";
    case 'T': return "T10K";
    case 'X': return "Teste";
    case 'P': return "Livre";
    default: return "Desconhecida";
  }
}

BiosInfo ParseBios(const uint8_t* d, size_t n) {
  BiosInfo info;
  if (n < (1u << 20)) {
    info.error = "Arquivo pequeno demais para um BIOS de PS2 (esperado ~4 MB).";
    return info;
  }
  if (n > (32u << 20)) {
    info.error = "Arquivo grande demais para um BIOS de PS2.";
    return info;
  }

  // O ROMDIR começa com a entrada "RESET" (alinhada a 16 bytes) perto do início da ROM.
  size_t romdir = SIZE_MAX;
  const size_t limit = std::min<size_t>(n, 0x40000);
  for (size_t off = 0; off + 16 <= limit; off += 16) {
    if (std::memcmp(d + off, "RESET\0", 6) == 0) {
      romdir = off;
      break;
    }
  }
  if (romdir == SIZE_MAX) {
    info.error = "ROMDIR não encontrado: o arquivo não parece um BIOS de PS2.";
    return info;
  }

  // Cada entrada: nome[10], tamanho extinfo u16, tamanho u32. Arquivos consecutivos, alinhados a 16.
  size_t fileOff = 0;
  bool foundRomver = false;
  for (size_t e = romdir; e + 16 <= n; e += 16) {
    const uint8_t* ent = d + e;
    if (ent[0] == 0) break;
    char name[11] = {};
    std::memcpy(name, ent, 10);
    const uint32_t size = ReadLE32(ent + 12);
    if (std::strcmp(name, "ROMVER") == 0) {
      if (fileOff + 14 <= n && size >= 14) {
        info.romver.assign(reinterpret_cast<const char*>(d + fileOff), 14);
        foundRomver = true;
      }
      break;
    }
    fileOff += (size_t(size) + 15) & ~size_t(15);
    if (fileOff > n) break;
  }
  if (!foundRomver) {
    info.error = "Entrada ROMVER não encontrada no BIOS.";
    return info;
  }

  const std::string& r = info.romver;  // VVvvRTYYYYMMDD
  for (int i : {0, 1, 2, 3, 6, 7, 8, 9, 10, 11, 12, 13}) {
    if (!std::isdigit(static_cast<unsigned char>(r[i]))) {
      info.error = "ROMVER inválido: " + r;
      return info;
    }
  }
  const int major = (r[0] - '0') * 10 + (r[1] - '0');
  info.version = std::to_string(major) + "." + r.substr(2, 2);
  info.region = RegionName(r[4]);
  info.type = r[5] == 'D' ? "Dev" : "Retail";
  info.date = r.substr(6, 4) + "-" + r.substr(10, 2) + "-" + r.substr(12, 2);
  info.valid = true;
  return info;
}

BiosInfo ParseBiosFile(const std::string& path) {
  BiosInfo info;
  FILE* f = std::fopen(path.c_str(), "rb");
  if (!f) {
    info.error = "Não foi possível abrir o arquivo de BIOS.";
    return info;
  }
  std::fseek(f, 0, SEEK_END);
  const long size = std::ftell(f);
  std::fseek(f, 0, SEEK_SET);
  if (size <= 0 || size > (32l << 20)) {
    std::fclose(f);
    info.error = "Tamanho de BIOS inválido.";
    return info;
  }
  std::vector<uint8_t> data(static_cast<size_t>(size));
  const size_t got = std::fread(data.data(), 1, data.size(), f);
  std::fclose(f);
  if (got != data.size()) {
    info.error = "Falha ao ler o BIOS.";
    return info;
  }
  return ParseBios(data.data(), data.size());
}

}  // namespace ember
