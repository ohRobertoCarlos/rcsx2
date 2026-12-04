// Interface que todo núcleo de emulação implementa.
//
// O app (UI, vídeo, áudio, entrada, save states, memory cards) fala só com esta interface.
// Hoje existe o DemoCore (padrão de teste para validar o pipeline); o núcleo real
// derivado do PCSX2 (EE/IOP/VU/GS) deve implementar exatamente esta classe — ver README.
#pragma once

#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>

#include "core/common.h"
#include "core/disc.h"
#include "core/frame.h"
#include "core/memcard.h"
#include "core/savestate.h"

namespace ember {

struct BootParams {
  std::string biosPath;
  std::unique_ptr<DiscImage> disc;  // nullptr = iniciar só o BIOS (navegador de memory card)
  DiscInfo discInfo;
  std::string memcardPath[2];       // vazio = slot vazio
};

class EmuCore {
 public:
  virtual ~EmuCore() = default;

  virtual const char* Name() const = 0;
  virtual uint32_t StateId() const = 0;  // impede carregar estado de outro core

  virtual bool Boot(BootParams& params, std::string* error) = 0;

  // Qualidade: 0.5 (baixa) ... 1.0 (nativa) ... 4.0+ (alta). Pode mudar entre quadros.
  virtual void SetRenderScale(float scale) = 0;

  // Emula um quadro de vídeo (até o próximo VSYNC).
  virtual void RunFrame() = 0;
  virtual const Frame& GetFrame() const = 0;
  virtual float RefreshRate() const = 0;  // 59.94 (NTSC) ou 50 (PAL)
  virtual int NativeHeight() const = 0;

  virtual void SetPad(int port, const PadState& state) = 0;

  // Áudio PCM estéreo 48 kHz gerado desde a última chamada.
  virtual size_t ReadAudio(int16_t* stereo, size_t maxFrames) = 0;

  virtual void SaveState(StateWriter& w) = 0;
  virtual bool LoadState(const StateReader& r, std::string* error) = 0;

  // Grava os memory cards em disco (chamado ao pausar/sair).
  virtual void FlushMemoryCards() = 0;
};

std::unique_ptr<EmuCore> CreateDemoCore();

}  // namespace ember
