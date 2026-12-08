# PCSX2 e ARMSX2 no RCSX2

## Resumo

- **PCSX2** (https://github.com/PCSX2/pcsx2, GPLv3+) é o núcleo de emulação. Entra como **submódulo
  git** em `core/`, apontando para um fork próprio (`git@github.com:ohRobertoCarlos/pcsx2.git`, branch
  `android-port`).
- **ARMSX2** (https://github.com/ARMSX2/ARMSX2, GPLv3) é um fork do PCSX2 para ARM64. Ele **não** é
  dependência do build: é uma fonte de onde copiamos, arquivo por arquivo, os recompiladores ARM64 e duas
  soluções para GPUs móveis. O que foi trazido está dentro do fork, como commits.

As duas licenças são GPLv3, compatíveis com o RCSX2 (também GPLv3). Os cabeçalhos de copyright originais
foram mantidos.

## Como o PCSX2 entra no build

1. **Base:** o fork parte do upstream no commit `943f4334` ("GS:HW: Bump shader cache version", 29/11/2026).
2. **Mudanças:** todas são commits no branch `android-port` do fork. Hoje são 19 (17 de código e 2 de notas e nomes), também exportados como
   patches em `patches/pcsx2/` (cópia de segurança).
3. **Compilação:** `scripts/android/build-core.sh` compila o PCSX2 com o NDK, usando o CMake do próprio
   PCSX2 (com `USE_VULKAN=ON` e as dependências de `deps-android/`). Ele inclui a camada Android de
   `app/src/main/cpp/pcsx2-host/` pelo gancho `PCSX2_EXTERNAL_FRONTEND_DIR` (patch 0001).
4. **Resultado:** a `libcore.so`, copiada para `app/src/main/jniLibs/arm64-v8a/`.
5. **Ponte com o app:** o app fala com o PCSX2 só pela ponte JNI em
   `app/src/main/cpp/pcsx2-host/AndroidJni.cpp` (Kotlin: `core/Ps2Core.kt`).

A camada `pcsx2-host/` fica **fora** do submódulo, de propósito. É código do app, que o PCSX2 desktop não
precisa:
- `Host::*` (`AndroidHost.cpp`);
- ponte JNI e fila de comandos da CPU Thread (`AndroidJni.cpp`);
- áudio AAudio (`AndroidAudio.cpp`);
- stubs de leitor de disco físico (`AndroidCDVD.cpp`).

## Os patches do fork

| # | Patch | Por quê |
| --- | --- | --- |
| 0001 | Build do núcleo com o NDK (arm64-v8a) | CMake para Android, sem X11/DBus/Fontconfig, ASharedMemory no lugar de shm_open, gancho do frontend externo |
| 0002 | Páginas de 4 KB por padrão | O núcleo foi compilado para 16 KB; os aparelhos testados usam 4 KB |
| 0003 | Recursão da API de render; nome do shaderc no Android | Sem dispositivo gráfico, o PCSX2 entrava em recursão infinita |
| 0004 | Reaproveitar descritores do SAF | `/proc/self/fd/N` não pode ser reaberto pelo caminho no Android |
| 0005 | Superfície Vulkan Android | `VK_KHR_android_surface`, `SUBOPTIMAL` tratado como sucesso |
| 0006 | Frontend fornece o stream de áudio | Permite o AAudio do app |
| 0007 | Recompilador do IOP (ARMSX2, piloto) | Primeiro JIT ARM64 |
| 0008 | Recompilador do EE (ARMSX2) | JIT da CPU principal; FPU e COP2 ainda interpretados |
| 0009 | Filtro de fallback no Android | Bisseção do JIT no aparelho (Configurações → Avançado → Diagnóstico, só no debug) |
| 0010 | `preserve_most` no vtlb | Contrato implícito do JIT do ARMSX2: as funções de memória preservam x9–x15 |
| 0011 | MTVU com o VU1 interpretado | Experimento: o 3D saiu preto |
| 0012 | Reverte o 0011 | — |
| 0013 | microVU (JIT do VU0/VU1, ARMSX2) | O VU1 interpretado era o gargalo (~70% do tempo) |
| 0014 | iCOP2 (COP2 em modo macro, ARMSX2) | Instruções vetoriais que o EE executa no VU0 |
| 0015 | `VK_KHR_push_descriptor` opcional | GPUs Mali não têm; descriptor sets por quadro (ideia do ARMSX2) |
| 0016 | Blend no shader sem dual-source | GPUs Mali não têm `dualSrcBlend` (ideia do ARMSX2) |
| 0017 | Aviso de controle sem mapeamento opcional | O app entrega o estado do controle direto ao núcleo |
| 0018 | Notas do porte atualizadas | Só documentação (`ARMSX2-PORT.md`) |
| 0019 | Nome RCSX2 nos comentários e na macro do harness | Troca do nome antigo (EmberSX) |
| 0020 | JIT da FPU (iFPU do ARMSX2, caminho de precisão simples) | A FPU (COP1) era interpretada; corrige também o LWC1/SWC1 no modo Full e a troca do delay slot do BC1 |
| 0021 | Interpretadores da FPU e do VU alinhados aos JITs | Guard bits, `FPUDivFPCR` e flags I/D na FPU; sem FMA (`-ffp-contract=off`) em `FPU.cpp`/`VUops.cpp`: o harness passa a bater bit a bit |
| 0022 | Mais correções nos interpretadores da FPU e do VU | SQRT/RSQRT de expoente 255, MAC da lane W no OPMULA/OPMSUB, flags do COP2 macro e sticky I/D do VU: harness bit a bit com flags |

## O que veio do ARMSX2

Origem: ARMSX2, commit `c727c2d1` (28/11/2026). Os arquivos ficam em `core/pcsx2/arm64/`, com as notas
técnicas em `core/pcsx2/arm64/ARMSX2-PORT.md`.

- **IOP:** `iR3000A-arm64.*`, `iR3000Atables-arm64.cpp`.
- **Infraestrutura comum:** `iCore-arm64.*` (alocador de registradores), `AsmHelpers.*`, `BlockLut-*`,
  `BaseblockEx-*`, `RecCrashReport-*`, `RecErrorReport-*`.
- **EE:** `iR5900*-arm64.*`, `iCOP0-arm64.cpp`, `iMMI-arm64.cpp`, `recVTLB-arm64.cpp`, `RecStubs.cpp`,
  `R5900IssueModel.*`.
- **VU0/VU1:** `microVU*-arm64.*`, `vuaot/` (compilado, mas desligado), `VuFmacFlags-arm64.h`,
  `FPU-divunit-arm64.*`.
- **Modelos numéricos que o JIT chama:** `pcsx2/EeFpuModel.cpp` e `pcsx2/VuEfuModel.cpp`, extraídos do
  interpretador do ARMSX2 para arquivos próprios. O interpretador do upstream só mudou no patch 0021.
- **COP2 macro:** `iCOP2-arm64.cpp`.
- **FPU (COP1):** `iFPU-arm64.cpp`, o caminho de precisão simples (modos de clamp 0 a 2, o padrão).
  Adaptado ao upstream: só o FCR31 (`fpuRegs.fcr31`; o FCR0 é a constante `FPU_REVISION`) e guard bits
  sempre ligados, como no JIT x86. No modo "Full" (gamedb `eeClampMode: 3`) as contas chamam o
  interpretador; movimentos, LWC1/SWC1, conversões, CFC1/CTC1 e BC1 continuam no JIT.
- **Vulkan (ideias, reescritas no código do upstream):** descriptor sets sem push descriptors e blend
  sem dual-source.

**Não foi trazido** (fica no interpretador ou desligado):
- o nível de precisão dupla da FPU (`iFPUd-arm64`, modo "Full"), que exige o formato de FPR do ARMSX2
  (slots de 64 bits realocados, `EeFpuFormat.h`); no upstream os FPRs têm 32 bits. Os helpers de slot
  (`armEeFprSlotReg` e vizinhos, `iR5900-arm64.h`) ficam fixos no formato de 32 bits
  (`kEeFprSlotsRelocated = false`): antes, no modo Full, o LWC1 do JIT gravava 64 bits e pisava no FPR
  seguinte;
- o "exact mode" e o compilador antecipado de VU (vu-aot);
- o driver Vulkan próprio para Mali (`malisx2`);
- mudanças do ARMSX2 em arquivos comuns que só servem a testes ou desempenho.

### Contratos implícitos (o que quebra se for esquecido)

Ao portar mais código do ARMSX2, procure sempre suposições escondidas:
- **Convenções de chamada:** `vtlb_memRead/Write` = `preserve_most` (patch 0010); os modelos numéricos =
  `preserve_all` (`EEFPU_MODEL_CALL`).
- **Layout de estruturas:**
  - a memória do VU1 logo depois dos registradores dos VUs (`VuStateStore`, `kVU1MemFromState`);
  - `EeCop2RecState` dentro do `cpuRegistersPack`;
  - o formato dos FPRs (32 bits no upstream, slot de 64 bits no ARMSX2; ver `kEeFprSlotsRelocated`);
  - campos do anel de call-ret do EE.
- **Mudanças do ARMSX2 em arquivos comuns:** compare com `git -C core diff HEAD armsx2/master -- <arquivo>`.

## Como o ARMSX2 é consultado

O submódulo tem um remoto `armsx2` (clone raso, só leitura). Para ver um arquivo ou comparar:

```sh
git -C core fetch --depth 1 armsx2 master                 # atualizar a referência (opcional)
git -C core show armsx2/master:pcsx2/arm64/iFPU-arm64.cpp | less
git -C core diff HEAD armsx2/master -- pcsx2/VU.h
```

Nada do ARMSX2 entra no build sem virar um commit no `android-port`.

## Validação

Todo trabalho de JIT é validado pelo harness diferencial, que compara interpretador e JIT. Ele roda no PC
com qemu-aarch64 (`scripts/android/vu-harness.sh`): VU0, VU1 e o COP2 macro pelo JIT do EE. Os
resultados estão em `CLAUDE.md` (seção "Validação sem aparelho").
