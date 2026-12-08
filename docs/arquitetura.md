# Arquitetura: como o app funciona

## Visão geral

```
┌───────────────────────────── App Android (Kotlin + Compose) ─────────────────────────────┐
│ MainActivity: biblioteca, configurações, BIOS, memory cards, privacidade                  │
│ EmulationActivity: tela de jogo (superfície, controles na tela, menu de pausa)            │
│ TouchLayoutEditorActivity · CoreTestActivity (BIOS sozinho, diagnóstico)                  │
│                                                                                           │
│   EmuBackend ──► Pcsx2Backend ──► Ps2Core (JNI) ─────────┐                                │
│              └─► DemoBackend  ──► NativeBridge (JNI) ──┐ │                                │
└────────────────────────────────────────────────────────┼─┼────────────────────────────────┘
                                                         │ │
              libembersx.so (núcleo demo, app/src/main/cpp)│ libcore.so
                                                           │ ├─ pcsx2-host/ (AndroidJni, AndroidHost,
                                                           │ │  AndroidAudio, AndroidCDVD)
                                                           │ └─ PCSX2 (submódulo core/, branch android-port)
                                                           │    EE/IOP/VU (JIT ARM64), GS (Vulkan), SPU2...
```

O app tem dois núcleos atrás da mesma interface (`emu/EmuBackend.kt`):

- **PCSX2** (`Pcsx2Backend` → `core/Ps2Core.kt` → `libcore.so`): o emulador de verdade.
- **Demo** (`DemoBackend` → `NativeBridge.kt` → `libembersx.so`): um núcleo de teste da primeira fase
  do projeto (desenha um padrão). Só é usado se o APK for gerado sem a `libcore.so`.

## Bibliotecas nativas no APK

| Biblioteca | Origem | Conteúdo |
| --- | --- | --- |
| `libcore.so` | `scripts/android/build-core.sh` | PCSX2 inteiro + a camada Android em `app/src/main/cpp/pcsx2-host/` |
| `libshaderc_shared.so` | `scripts/android/build-deps.sh` | Compilador de shaders GLSL→SPIR-V, carregado pelo Vulkan do PCSX2 em tempo de execução |
| `libembersx.so` | CMake do Gradle (`app/src/main/cpp/`) | Núcleo demo, presenter Vulkan próprio, utilitários (BIOS, memory card, leitura de disco) |

A `libembersx.so` também fornece funções que o app usa com qualquer núcleo: validar o BIOS
(`BiosManager`), ler o serial de um disco (`GameLibrary`) e criar ou listar memory cards (`MemoryCards`).

## Threads

| Thread | Quem cria | Faz |
| --- | --- | --- |
| UI (main) | Android | Compose, eventos de toque e de controle |
| CPU Thread | `AndroidJni.cpp` | Roda o EE (CPU principal do PS2) e o IOP; atende os comandos do app numa fila |
| GS | PCSX2 (MTGS) | Desenho: renderizador Vulkan por hardware ou software |
| MTVU | PCSX2 | VU1 (geometria 3D) em paralelo, com o JIT do microVU |
| SW renderer (×3) | PCSX2 | Só no renderizador por software |
| AAudio | Android | Callback de áudio, lê o buffer do SPU2 |
| ps2core-ui | `Pcsx2Backend` | Pausa e opções em ordem, fora da UI |

**Regra importante:** quase tudo que mexe na VM tem de rodar na CPU Thread. O app manda um comando
(`RunOnCPUThreadSync` em `AndroidJni.cpp`), que é atendido entre quadros (`Host::PumpMessagesOnCPUThread`,
chamado a cada VSYNC dentro de `VMManager::Execute`). Nunca chame `VMManager::Shutdown` de dentro da
execução: marque `VMState::Stopping` e deixe o laço sair.

## Do toque no jogo até a imagem

1. A biblioteca (`LibraryScreen`) abre a `EmulationActivity` com a URI do arquivo (Storage Access
   Framework), o nome, o serial e o núcleo.
2. `Pcsx2Backend.start` espera o núcleo estar pronto (`EmberApp.awaitCore`: extrai os recursos do PCSX2
   dos assets e sobe a CPU Thread), carrega o BIOS, aponta os memory cards, aplica as opções do app
   (`Ps2Core.applyEmuSettings`) e o modo dos VUs.
3. `Ps2Core.bootGame(fd)`: o descritor do arquivo vira um link simbólico
   `<cache>/disc/current.iso → /proc/self/fd/N`, porque o PCSX2 escolhe o leitor pela extensão e o SAF
   não dá caminho de arquivo. O link fica no armazenamento interno, já que o externo (FUSE) não aceita
   links simbólicos. O patch 0004 faz o PCSX2 reaproveitar o descritor em vez de reabrir o caminho.
4. `VMManager::Initialize` sobe a VM. O BIOS roda, lê o disco e carrega o executável do jogo (o CRC
   identifica a versão).
5. A `SurfaceView` entrega a `Surface` para `nativeSetSurface`. O PCSX2 cria a superfície Vulkan
   Android (patch 0005) e apresenta cada quadro nela.

## Vídeo

- O renderizador por **hardware** usa Vulkan (`GSDeviceVK`) e faz o upscaling. O por **software** desenha na
  CPU, mas também precisa de um dispositivo Vulkan para apresentar a imagem.
- **GPUs Mali** (driver de fábrica):
  - não têm `VK_KHR_push_descriptor`: o patch 0015 cria descriptor sets por quadro;
  - não têm `dualSrcBlend`: o patch 0016 faz o blend no shader.
- **Formatos de tela que o PCSX2 não tem** (16:10, 3:2, 21:9): o PCSX2 estica a imagem, e a própria tela
  do app limita a área da superfície.

## Áudio

`pcsx2-host/AndroidAudio.cpp` implementa o `AudioStream` do PCSX2 sobre AAudio (patch 0006). O buffer é
adaptativo: começa em 20 ms e cresce um "burst" a cada falha (underrun), até ~100 ms.

## Controles

- **Físico:** `PadInput` junta botões, gatilhos e analógicos. `GamepadMapper.mapping` é remapeável
  (Configurações → Controles) e fica em `AppPrefs.padMapping`.
- **Na tela:** `TouchControls`, com multitoque. Posições e tamanhos são personalizáveis no
  `TouchLayoutEditorActivity` (`AppPrefs.touchLayout`).
- **Envio ao núcleo:** o estado combinado vai para `Ps2Core.sendInput` → `Pad::SetControllerState`. O app
  não usa os mapeamentos de teclado do PCSX2 (seção `Pad1` vazia; aviso desligado pelo patch 0017).

## Saves

- **Memory cards:** arquivos `.ps2` de 8 MB na pasta do app (`files/memcards`). Podem ser separados por
  jogo. O PCSX2 os usa direto (`Folders/MemoryCards`).
- **Save states:** `files/sstates/<serial>/slotN.p2s`, gerados pelo `VMManager::SaveState`, com miniatura
  (`SaveState_ReadScreenshot`). O slot 0 é o automático, gravado ao sair.

## Configurações

- **Globais:** `files/settings.json`. **Por jogo:** `files/gamesettings/<serial>.json` (`SettingsStore`).
- **Aplicação:** `Ps2Core.applyEmuSettings` converte cada opção do app nas chaves do PCSX2. Por
  exemplo, "Baixa" vira resolução nativa com blending mínimo, porque o PCSX2 não desenha abaixo de 1×.
- **Arquivo do PCSX2:** além disso, o PCSX2 lê `pcsx2/gamesettings/<CRC>.ini`.

## Recursos do PCSX2

- **Origem:** `core/bin/resources` (shaders, fontes, GameDB) mais o `patches.zip`
  (`scripts/android/fetch-patches.sh`) vão como assets.
- **Extração:** `Pcsx2Resources.kt` extrai tudo para `files/pcsx2/resources` na primeira execução e a
  cada atualização do app.

## Privacidade e telemetria

- **Chave geral:** `app.telemetry` no `gradle.properties` (hoje `false`). Desligada, o app não coleta
  nada, não mostra a opção de compartilhar e usa os trechos `[[sem-coleta]]` dos textos legais.
- **Consentimento:** o primeiro uso pede o aceite dos termos (`ConsentScreen`). O compartilhamento de
  dados é opcional e desligado por padrão (`PrivacyStore`).
- **Coleta:** com ele ligado, `telemetry/` registra sessões (`SessionTracker`: tempo, FPS, velocidade),
  erros e crashes, incluindo crashes nativos lidos por `getHistoricalProcessExitReasons`.
- **Envio:** por HTTPS para `app.telemetryUrl`, em lotes de até 20 eventos. Erros e crashes saem na hora
  (crashes do processo, no início seguinte); sessões, uma vez por dia (ao abrir o app ou fechar um jogo,
  passadas 24 h do último envio). Falhou, fica na fila. O servidor de coleta não está neste repositório. Detalhes na
  Política de Privacidade (`app/src/main/assets/legal/`).

## Aviso de versão nova

- **Quando:** só no build de release, com `app.sourceUrl` apontando para um repositório do GitHub; ao
  abrir o app, no máximo uma vez por dia (desligável em Configurações → Sobre → Atualizações).
- **Como:** `update/UpdateChecker.kt` lê a última release pela API pública do GitHub, sem dados do
  aparelho, e compara a tag (`v0.2.0`) com o `versionName`. Se for maior, `UpdateDialog` mostra as
  novidades; "Baixar" abre a página do release no navegador.
- **O que não faz:** não baixa nem instala APKs. O app não tem a permissão `REQUEST_INSTALL_PACKAGES`.
- **Para publicar uma versão:** aumente `app.versionName` e `app.versionCode` e crie a release com a
  tag `v<versionName>`, assinada com a mesma chave.

## Mapa das pastas

```
app/src/main/java/app/embersx/
  EmberApp.kt, AppInfo.kt         inicialização, nome e versão do app
  core/                           Ps2Core (JNI do PCSX2), CoreTestActivity, diagnóstico, recursos
  emu/                            EmulationActivity, EmuBackend, PadInput, TouchControls, PauseMenu, editor
  data/                           biblioteca, BIOS, memory cards, save states, configurações, privacidade
  telemetry/                      dados de uso e erros
  ui/                             telas Compose, componentes, tema
app/src/main/cpp/
  pcsx2-host/                     camada Android do PCSX2 (vai para a libcore.so)
  core/, platform/, jni/          núcleo demo e utilitários (libembersx.so)
app/src/main/assets/legal/        Termos e Política (modelos)
app/src/main/icon/                fonte SVG do ícone
core/                             submódulo: fork do PCSX2
patches/pcsx2/                    os commits do fork exportados como patches
scripts/android/                  build das dependências e do núcleo, patches, perfil, harness
scripts/icon/                     SVG → VectorDrawable
tests/host/                       testes do núcleo demo no PC
tests/arm64/                      harness diferencial dos recompiladores (roda com qemu)
```
