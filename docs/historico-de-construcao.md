# Como o app foi construído

O trabalho seguiu marcos (M0–M3) definidos numa especificação inicial, sempre com uma tarefa por vez e um critério de
aceite verificável (teste, build ou log no aparelho).

## Fase 0 — App e núcleo de demonstração

Primeiro veio o app inteiro em volta de um núcleo falso (`DemoCore`):
- biblioteca de jogos via Storage Access Framework (sem permissão ampla de armazenamento);
- validação de BIOS, memory cards de 8 MB, save states e configurações globais e por jogo;
- qualidade (baixa, nativa, alta), formato de tela, controles na tela e físicos, menu de pausa;
- presenter Vulkan próprio e áudio AAudio.

Isso permitiu validar a interface antes de existir emulação.

## Escolha do núcleo

Duas opções foram avaliadas: o **PCSX2 oficial** e o **ARMSX2**, um fork do PCSX2 para ARM64. A escolha
foi o PCSX2 oficial como base, num submódulo (`core/`, fork próprio). As peças do ARMSX2 seriam trazidas
uma a uma, como patches, só onde o upstream não tem nada.

Motivo: manter o núcleo próximo do upstream, que é mantido, e entender cada peça portada.

## M0 — O PCSX2 rodando no Android

| Etapa | Resultado | O que foi preciso |
| --- | --- | --- |
| M0.1 | `libcore.so` compila e linka | Dependências estáticas para Android (`build-deps.sh`), CMake do PCSX2 para Android (patch 0001), stubs de host |
| M0.2 | Núcleo carrega no aparelho | Páginas de 4 KB (patch 0002), memória compartilhada via ASharedMemory |
| M0.3 | Boot do BIOS e de disco | Fila de comandos na CPU Thread, link simbólico para o disco do SAF (patch 0004) |
| M0.5 | Imagem na tela | Superfície Vulkan Android (patch 0005); o renderizador Null aborta, então começou pelo software |
| M0.6 | Controles e som | `Pad::SetControllerState`, AAudio com buffer adaptativo (patch 0006) |
| M0.7 | Tela de título do jogo de teste | ~30% de velocidade, só interpretadores |

## M1 — Recompiladores ARM64 (JIT)

O PCSX2 oficial não tem JIT para ARM64 da CPU do PS2. A estratégia escolhida foi portar os
recompiladores do ARMSX2, peça por peça, validando cada uma:

1. **IOP** (piloto, patch 0007): 30% → 46%.
2. **EE** (CPU principal, patch 0008): 100% na tela de título.
   - O primeiro boot ficou em tela preta. Uma ferramenta de **bisseção no aparelho**, que desliga o JIT
     por grupo de instruções, apontou os acessos à memória.
   - Causa: o JIT do ARMSX2 espera que as funções de memória preservem os registradores x9–x15
     (`preserve_most`). Corrigido no patch 0010.
3. **Perfil** com simpleperf (`scripts/android/profile.sh`): no gameplay, ~70% do tempo ia para o
   interpretador do VU1. Por isso o próximo alvo foi o microVU, não a FPU.
4. **microVU** (VU0/VU1, patch 0013): ~38 mil linhas.
   - As funções matemáticas que o JIT chama (divisão, raiz, EFU) estavam misturadas com o interpretador
     do ARMSX2 e foram extraídas para arquivos próprios.
   - Contrato de layout: a memória do VU1 precisa ficar logo depois dos registradores (`VuStateStore`).
5. **iCOP2** (instruções vetoriais do EE no VU0, patch 0014): exige a estrutura `EeCop2RecState` dentro
   dos registradores do EE.

**Validação sem aparelho:** um harness diferencial (`tests/arm64/vu_diff_harness.cpp`) roda milhares de
programas aleatórios no interpretador e no JIT, por qemu-aarch64, e compara os resultados.
- Inteiros e desvios: exatos.
- Ponto flutuante: até poucos ULP.
- As diferenças restantes estão documentadas: são do modelo do console no ARMSX2, não do porte.

## M3 — Tela de jogo completa com o PCSX2

- `EmuBackend` liga a tela de jogo ao PCSX2.
- As opções do app viram chaves do PCSX2.
- Save states `.p2s` com miniatura e "Reiniciar jogo".

## Aparelho fraco (Mali)

No Galaxy A03 (GPU Mali-G57):
- o Vulkan não abria, por falta de push descriptors (patch 0015);
- logos e menus saíam como silhuetas brancas, porque falta dual-source blending (patch 0016).

O diagnóstico foi por bisseção com capturas de tela pelo adb: leitura do framebuffer, VUs interpretados,
renderizador por software.

Resultado: o jogo de teste roda a 100% em batalha no aparelho fraco.

## Acabamento

- **Identidade:** nome RCSX2 e id `app.rcsx2`, configuráveis no `gradle.properties`; ícone em SVG com
  conversor próprio; tema azul.
- **Interface:** configurações por categoria, biblioteca com "Continuar jogando", controles
  remapeáveis e editor dos controles na tela.
- **Distribuição:** patches de jogos do PCSX2 (`patches.zip`) e release assinado com R8.
- **Privacidade:** termos e política, telemetria opcional (desligada por enquanto).

## O que ainda não foi feito

- **FPU (COP1) em JIT:** exige trocar o formato dos registradores de ponto flutuante no núcleo inteiro.
  O perfil não justificou até agora.
- **Testes:** em mais jogos e aparelhos.
