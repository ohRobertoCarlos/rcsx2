# CLAUDE.md

## Objetivo
Emulador de PS2 nativo para Android, **RCSX2** (nome em `gradle.properties` → `app.name`; o código interno ainda usa o nome antigo EmberSX/`app.embersx`). Kotlin + Compose na UI, C++20 via NDK
no core, Vulkan, AAudio. O histórico por marcos está em `docs/historico-de-construcao.md`. Licença: GPLv3.

## Estado
- App completo (biblioteca, BIOS, qualidade, formato de tela, memory cards, save states, controles
  remapeáveis e editáveis, menu de pausa, privacidade/telemetria opcional) sobre o núcleo PCSX2.
- Núcleo: PCSX2 upstream + 22 patches no fork; JIT ARM64 (do ARMSX2) no EE, FPU (exceto modo Full),
  IOP, VU0/VU1 (microVU) e COP2. O `DemoCore` só é usado se o APK for gerado sem a `libcore.so`.
- Núcleo no submódulo `core/` (raso): fork `ohRobertoCarlos/pcsx2`, branch `android-port`. Envie
  primeiro o submódulo (`git -C core push origin android-port`), depois o repositório principal.
- PCSX2 upstream no ARM64 só tinha o dynarec do VIF e o unpack em NEON; os recompiladores de
  EE/IOP/VU/COP2 vieram do ARMSX2 (ver `docs/pcsx2-e-armsx2.md`).
- Regras do próprio PCSX2 para agentes: `core/AGENTS.md`. Valem para o código dentro de `core/`;
  em especial, não abrir PRs no upstream sem revisão humana.

## Nome do app
Para renomear: `gradle.properties` → `app.name` (nome no launcher e nas telas, via `AppInfo.name`) e,
se quiser instalar como app separado, `app.id`. `app.sourceUrl` aparece em Configurações → Sobre
(GPLv3). Pacote e classes internas (`app.embersx`, `Ember*`) não aparecem ao usuário.
Ícone: fonte em `app/src/main/icon/app-icon.svg` (grupos `background` e `foreground`, grade de
108 com área segura de 66). Depois de editar: `python3 scripts/icon/svg2vector.py` gera
`res/drawable/ic_launcher_{background,foreground}.xml`; prévia com `rsvg-convert -w 432`.
Frente = desenho do usuário (`app/src/main/icon/ps2-original.svg`, grade de 256) com escala 0.245 sobre fundo azul; botões de
ação só coloridos (sem os símbolos △○✕□, marca da Sony). O conversor
cobre path/circle/rect/polygon, stroke, grupos aninhados e degradês linear/radial (inclusive em %). Tema do app: preto fosco + azul do PS2, só cores sólidas (sem degradê), texto claro com contraste AA
(`ui/theme/Theme.kt`, `res/values/colors.xml` app_background).

## Interface (dez/2026)
Biblioteca (capas provisórias em degradê, "Continuar jogando" por `AppPrefs.lastPlayed`, ordenação,
folha de ações do jogo, menu ⋮ com pastas/atualizar/memory cards); Configurações em categorias
(`SettingsCategory`: Vídeo, Áudio, Controles, Saves, Sistema, Avançado com diagnóstico, Sobre);
blocos reaproveitáveis em `ui/components/SettingsWidgets.kt` (VideoSettings, AudioSettings...),
usados também no menu de pausa e nas configurações por jogo. Controles: remapear o controle físico
(`ControllerMappingScreen`, `GamepadMapper.mapping` em `AppPrefs.padMapping`) e editor dos controles
na tela (`TouchLayoutEditorActivity`, `TouchCustom` em `AppPrefs.touchLayout`: deslocamento em dp e
escala por elemento). Menu de pausa com Reiniciar
(`Ps2Core.reset`) e confirmação ao sair. O núcleo demo só é usado sem a libcore.so.
Modo console (spec em `ESPECIFICACAO-UI-MODO-CONSOLE.md`, fora do git): `input/` (UiInput: `UiAction`,
`UiKeyMap` fixo, `StickNavigator`, `ComboDetector`/`MenuCombo`; `ControllerMonitor`; `UiModeController` +
`ModePolicy` puro; `UiInputRouter` traduz o controle: confirmar → DPAD_CENTER, voltar → onBackPressed, o
resto → `UiActionHandler`). Tema: `LocalUiMode`, `LocalButtonLabels`, `FocusFrameIndication` (moldura de
foco via `LocalIndication`, por isso os botões são `EmberButton`/`EmberOutlinedButton`... e não os do M3).
`EmberDialog` trata o controle na própria janela. Telas: `ui/console/ConsoleHome.kt`, `SettingsPaneScreen`
(duas colunas no console e com largura ≥ 840 dp), `PauseMenu` nos dois modos. Prefs em Sistema → Interface.

## Jogar na TV (modo A da spec §7.2)
`emu/tv/`: `TvDisplays` (displays da categoria PRESENTATION, cabo/Miracast), `TvPresentation` (Presentation
sem foco nem toque: a entrada fica no celular, SurfaceView com proporção), `TvMath` (modo da TV, escala
interna por altura, painel × controles na tela; testes em `test/emu/tv`). A `EmulationActivity` troca a
superfície do núcleo (`Ps2Core.setSurface`, sem mudança no core), escurece o celular após 15 s; com o menu aberto esconde a Presentation (`tvMirror`: a TV espelha o
celular e mostra o menu, o núcleo desenha no celular) e, se a TV
cair, pausa e volta ao celular (reconecta sozinha se o mesmo display voltar). Prefs `AppPrefs.tv*`, UI em
`TvSettings` (Vídeo e menu de pausa). Ícone de TV na barra superior da biblioteca (dois modos, `ui/components/TvCast.kt`):
o app não pode conectar Miracast sozinho (CONFIGURE_WIFI_DISPLAY é do sistema), então abre o painel do aparelho
(Smart View/Transmitir); o ícone e as opções só aparecem com suporte (`TvSupport.wireless`: Smart View nos Samsung,
`config_enableWifiDisplay` nos outros) ou com uma TV já ligada no cabo; sem isso, Vídeo mostra um aviso. `AppPrefs.tvAutoStart` manda o jogo para a TV assim que ela aparece. Modos B (app receptor + WebRTC) e C (Cast) não implementados.

## Privacidade e telemetria (LGPD)
- **Telemetria desligada por enquanto** (`app.telemetry=false` no gradle.properties → `BuildConfig.TELEMETRY_ENABLED`):
  sem coleta, sem a opção de compartilhar na tela, textos legais na variante `[[sem-coleta]]`
  (`selectVariant` em PrivacyScreens.kt). Ligar = `true` + `app.telemetryUrl`; o app pede o aceite de novo.
- Primeiro uso: `ConsentScreen` (aceite dos Termos e da Política, obrigatório; compartilhamento de dados
  separado e desligado por padrão). `PrivacyStore` (prefs "privacy"): versão aceita (`TERMS_VERSION`:
  aumentar quando os textos mudarem), `shareUsageData`, `installId` (UUID trocável).
- Textos: `app/src/main/assets/legal/{termos,privacidade}.md` (modelos a revisar; `{APP}`/`{CONTATO}`).
  A política descreve exatamente o que `telemetry/` coleta: mudou a coleta, mude o texto.
- `telemetry/Telemetry.kt`: fila em filesDir/telemetry/queue (tipo no nome do arquivo), envio HTTPS
  em lotes de 20 para `app.telemetryUrl` (vazio = não sai do aparelho): erros/crashes na hora, sessões
  1×/dia (`last_daily_send`). A tela de Privacidade mostra em tabela o que é enviado, com os valores
  reais do aparelho (`DeviceInfo.collect`); crashes Kotlin (handler) e nativos/ANR/memória
  (`getHistoricalProcessExitReasons` no início seguinte, atribuídos ao `running_game`), `sanitize`
  remove caminhos. `SessionTracker`: tempo jogado e desempenho por sessão (serial + CRC do jogo).
- O servidor de coleta não faz parte deste repositório; o app só precisa da URL (`app.telemetryUrl`).

## Aviso de versão nova
`update/UpdateChecker.kt`: só no release e se `app.sourceUrl` for um repositório do GitHub. Uma vez por
dia (`AppPrefs.updateCheckEnabled`/`lastUpdateCheck`) consulta `api.github.com/.../releases/latest`,
compara a tag (`v0.2.0`) com `versionName` e mostra `UpdateDialog` (ui/screens/UpdateUi.kt); "Baixar" só
abre a página do release no navegador. De propósito, o app não baixa nem instala APKs (sem
`REQUEST_INSTALL_PACKAGES`). Configurações → Sobre → Atualizações (desligar, "Verificar agora").
Publicar versão: aumentar `app.versionName`/`versionCode` e criar a release com a tag `v<versionName>`.

## Documentação
`docs/` (índice em `docs/README.md`): arquitetura, histórico de construção, PCSX2/ARMSX2 e patches,
build/release/testes, componentes de terceiros e licenças.
Ao mudar algo grande (novo patch no fork, nova dependência, novo fluxo), atualize o guia correspondente.

## Estrutura
```
app/src/main/java/app/embersx/   Kotlin: core/ (Ps2Core), emu/ (tela de jogo), data/, ui/, telemetry/,
                                 NativeBridge.kt (núcleo demo)
app/src/main/cpp/pcsx2-host/     camada Android do PCSX2 (JNI, Host::*, AAudio) → libcore.so
app/src/main/cpp/core/           núcleo demo e utilitários portáveis (BIOS, disco, memory card,
                                 save state, display) → libembersx.so, testados no PC
app/src/main/cpp/platform/, jni/ Vulkan/AAudio do núcleo demo e sua ponte JNI
core/                            submódulo: fork do PCSX2, branch android-port
patches/pcsx2/                   commits do fork exportados como patches
scripts/android/, scripts/icon/  build (deps, núcleo, patches), perfil, harness; SVG → VectorDrawable
tests/host/, tests/arm64/        testes do núcleo demo; harness diferencial dos JITs
docs/                            documentação
```

## Comandos
- Testes do core no PC (rápidos, use sempre): `./tests/host/run.sh`
- Testes de unidade do Kotlin (JVM, sem aparelho): `./gradlew testDebugUnitTest` (em `app/src/test/`)
- Core do PCSX2 para Android:
  1. `scripts/android/build-deps.sh` — dependências estáticas em `deps-android/` (uma vez; retoma).
  2. `scripts/android/build-core.sh` — gera `build-android/core/bin/libcore.so`. Usa 2 núcleos com
     `nice`; para ver todos os erros de uma vez: `cmake --build build-android/core --target ps2core -- -k 0`.
- Patch do PCSX2: commits no branch local `android-port` do submódulo, exportados com
  `git -C core format-patch` para `patches/pcsx2/`. Num clone novo sem o fork:
  `git -C core am ../patches/pcsx2/*.patch`. Código Android que não precisa estar no core fica em
  `app/src/main/cpp/pcsx2-host/` (host `Host::*`, stubs de drive físico).
- Build do APK (AGP 9.4.1, Gradle 9.6.0, Kotlin embutido no AGP 2.2.10):
  `JAVA_HOME=/usr/lib/jvm/java-17-openjdk nice -n 19 ./gradlew assembleDebug --max-workers=2`
  (~3,5 min do zero). O Java 26 do sistema não roda o Gradle. Rode
  `scripts/android/build-core.sh` antes: ele copia a `libcore.so` para `app/src/main/jniLibs/`.
- Patches de jogos (widescreen e correções do PCSX2): `scripts/android/fetch-patches.sh` baixa o
  `patches.zip` (repositório público PCSX2/pcsx2_patches) para `build-android/patches/`; o build o
  põe nos recursos do PCSX2. Sem ele o Gradle avisa e "Patches widescreen" não tem efeito.
- Release: `./gradlew assembleRelease` (R8 ligado) assina com `keystore.properties` +
  `signing/rcsx2-release.jks` (fora do git; o usuário precisa guardar backup). Sem eles, cai na
  chave de debug com aviso. Ids (gradle.properties `app.id`): release = `app.rcsx2`, debug =
  `app.rcsx2.debug` ("RCSX2 (debug)", app separado; para `run-as` e o profiler, use esse id).
  Instalações antigas com o id `app.embersx` são outro app (dados em Android/data/app.embersx).
- Instalar: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
- Logs: `adb logcat -s PS2Core` (o core do PCSX2 e o app usam essa tag)

## Máquina de desenvolvimento
Máquina limitada (8 núcleos, ~10 GB de RAM, sem swap). Evite builds Gradle completos sem
necessidade. Prefira `./tests/host/run.sh` e checagens de sintaxe com `g++ -fsyntax-only`.
NDK 27.1 e CMake 3.22.1 instalados em `~/Android/Sdk`. `/tmp` é tmpfs (RAM): nunca extrair ou compilar lá.

## Aparelho de teste
Atual (dez/2026): SM-A035M (Galaxy A03), Unisoc T606, GPU Mali-G57 (sem
VK_KHR_push_descriptor: patch 0015 usa descriptor sets por quadro), 3,5 GB de RAM (~1 GB livre), tela
1600×720, 8 núcleos em 2 clusters. Aparelho fraco: referência de desempenho mínimo.
O driver Mali de fábrica não tem dualSrcBlend: patch 0016 faz o blend no shader (sem ele, sprites com
alpha saíam como silhuetas brancas em caixas pretas). Resultado (dez/2026): SLUS-21358 em batalha a
100% (59,94 Hz) com EE/IOP/VU em JIT + MTVU e renderizador HW; perfil: EE 36%, GS 36%, MTVU 24%
(VU1 quase todo em JIT); maior custo restante no EE é spu2Mix (~12% da thread). Usuário pediu foco
em eficiência geral, não em otimizar para este aparelho.
Testes no aparelho: `adb exec-out screencap` só com o RCSX2 em primeiro plano (o usuário usa o
celular); preferências via `adb shell run-as app.rcsx2.debug` (shared_prefs/app_prefs.xml); opções do
GS por jogo em Android/data/<id>/files/pcsx2/gamesettings/<CRC>.ini.
Anterior (não disponível mais): Galaxy S25 (Snapdragon 8 Elite, Adreno 830), onde o M0 e o M1 (IOP e
EE) foram validados.

## Notas técnicas do núcleo (o histórico por marcos está em docs/historico-de-construcao.md)
- Thread da CPU (`AndroidJni.cpp`): comandos numa fila (`RunOnCPUThreadSync`); com a VM rodando são
  atendidos dentro de `VMManager::Execute()` a cada VSYNC (`Host::PumpMessagesOnCPUThread`). Nunca
  chamar `VMManager::Shutdown` dali: marcar `VMState::Stopping` e deixar o laço desligar. A thread
  vive o processo todo.
- `VMManager::HasValidVM()` não cobre `Stopping`: para saber se ainda há VM, compare com `Shutdown`.
- Troca de superfície passa pela thread da CPU (`MTGS::UpdateDisplayWindow` + `WaitGS`) antes de
  liberar a janela antiga.
- Vídeo: todo renderizador do PCSX2 (inclusive SW e Null) precisa de um GSDevice (Vulkan aqui); o Null
  aborta em primitivas AA1. O shaderc é carregado em tempo de execução (`libshaderc_shared.so` no APK).
- Disco do SAF: link simbólico `<cacheDir interno>/disc/current.<ext>` → `/proc/self/fd/N` (o PCSX2
  escolhe o leitor pela extensão); precisa ser armazenamento interno (o externo, FUSE, não aceita links).
- Configurações do PCSX2 a partir do Kotlin: `Ps2Core.applySettings(Triple(seção, chave, valor)...)`
  (grava e reaplica na thread da CPU; valores como texto). O host desliga os avisos de controle sem
  mapeamento (`[Pad] WarnUnconfigured`, patch 0017) e de configurações inseguras.
- JIT do ARMSX2: ao portar mais código, procure contratos implícitos (convenções de chamada como o
  `preserve_most` do vtlb no patch 0010, layout de estruturas, mudanças do ARMSX2 em arquivos comuns).
- Diagnóstico no aparelho (só no build de debug; o release esconde o grupo e não declara a
  `CoreTestActivity`, que fica em `app/src/debug/AndroidManifest.xml`): Configurações → Avançado → Diagnóstico (autoteste da ponte, BIOS sozinho na
  `CoreTestActivity`, bisseção do JIT do EE por grupos de instruções) e o seletor dos VUs.
- Crashes nativos: `adb logcat -d -b crash` e simbolizar com a lib não-strippada do mesmo build:
  `llvm-symbolizer --obj=build-android/core/bin/libcore.so --inlining 0x<pc>...` (confira o BuildId).
- O PCSX2 sempre inicializa a fonte SDL uma vez, mesmo desligada (falha inofensiva no log).

## Regras
- **Nunca quebrar o build do interpretador.** O JIT é opcional e precisa sempre poder cair no
  interpretador.
- Uma tarefa por sessão, com critério de aceite que roda sozinho (teste, build ou log).
- Todo trabalho de JIT é validado pelo harness diferencial (interpretador × JIT).
- Mudanças no core portátil vêm com teste em `tests/host/host_tests.cpp`.
- Não incluir, baixar nem indicar fontes de BIOS ou jogos. Não usar "PlayStation" no nome ou ícone.
- Bits de botão do pad: `core/common.h` (`PadButton`) e `emu/PadInput.kt` (`PadButtons`) precisam
  ficar iguais. Códigos de formato de tela: `display.h` (`AspectMode`) e `Settings.kt`
  (`AspectRatioMode.code`).
- Bugs visuais: não dá para ver a tela do aparelho; peça ao usuário descrição ou captura de tela.

## microVU (JIT do VU0/VU1, patch 0013) e iCOP2 (patch 0014)
- Feito: `pcsx2/arm64/microVU*-arm64.*`, `vuaot/` (compilado, hooks desligados), FPU-divunit,
  VuFmacFlags. VU1Trace/vu_capture/microVU_Divtrace vêm como estão (inertes fora dos testes).
- Modelos numéricos extraídos do ARMSX2 para arquivos próprios: `pcsx2/EeFpuModel.cpp` (de FPU.cpp,
  namespace `EeFpuModelDetail`) e `pcsx2/VuEfuModel.cpp` (de VUops.cpp, com `g_vuMulBand`). Os
  interpretadores só mudaram no patch 0021 (abaixo). `EEFPU_MODEL_CALL` = preserve_all (vem do cabeçalho).
- Contrato de layout: no ARM64 a memória de dados do VU1 fica em `vuState.vu1Mem`, logo depois de
  `vuRegs` (`VuStateStore` em VU.h, `kVU1MemFromState`); o JIT a alcança pelo ponteiro dos registradores.
- Config: `CHECK_VU_EXACT`/`EnableVUAot` existem mas ficam desligados; `UseVUProgramCache()` = false.
  `REC_VU1`/`THREAD_VU1` agora valem no ARM64. VMManager reserva/escolhe CpuMicroVU0/1 e loga
  "ARM64 CPU providers: ... VU0 ..., VU1 ..., MTVU ...".
- COP2 em modo macro: iCOP2 do ARMSX2 portado (patch 0014, `arm64/iCOP2-arm64.cpp`), com os
  `mVUmacroEmit_*` do microVU e o LQC2/SQC2 do recVTLB. Contrato: `EeCop2RecState cop2Rec` dentro do
  `cpuRegistersPack` (acessado por RSTATE). A FPU (COP1) segue no interpretador
  (`arm64/iFPU-fallback-arm64.cpp`). `recEeExecuteBlock` também existe no Android (harness).
- App: Configurações → Avançado → "Unidades vetoriais": Interpretados / JIT só no VU1 / JIT VU0+VU1 /
  JIT + MTVU (padrão), aplicado no boot (`Ps2Core.setVuMode`). Serve de bisseção se o 3D sair errado.
- Validado no aparelho (Galaxy A03): imagem correta e 100% com JIT + MTVU.

## FPU em JIT (patch 0020)
- `arm64/iFPU-arm64.cpp` do ARMSX2, só o caminho de precisão simples (clamp 0-2, o padrão). Adaptações:
  `fpuRegs.fcr31` no lugar de `fprc[31]`, FCR0 = `FPU_REVISION`, `CHECK_FPU_GUARDED` fixo em 1 (como o
  `FPU_CORRECT_ADD_SUB` do x86). Modo Full (`eeClampMode: 3`): as contas chamam o interpretador
  (`recFpuFullModeInterp`); o `iFPUd` do ARMSX2 exige FPRs de 64 bits.
- `kEeFprSlotsRelocated = false` (iR5900-arm64.h): os helpers de slot e o LWC1 nunca usam o formato
  realocado (antes, no modo Full, o LWC1 do JIT gravava 64 bits num FPR de 32).
- `TrySwapDelaySlot`: C.F e CTC1 não vão mais para antes do BC1 (o x86 do upstream tem o mesmo erro com C.F).
- Patch 0021, interpretadores alinhados aos JITs (são o fallback deles): `FPU.cpp` aplica os guard bits
  no ADD/SUB/MADD/MSUB(A) (como o x86 e o ARM64), arredonda o produto antes da soma, faz DIV/SQRT/RSQRT
  sob `FPUDivFPCR` e o DIV limpa I/D antes; `FPU.cpp` e `VUops.cpp` compilam com `-ffp-contract=off`
  (o `-ffp-contract=fast` do PCSX2 virava FMA no ARM64 e ignora pragmas).
- Patch 0022: SQRT/RSQRT de expoente 255 no interpretador como o console e o JIT (`fpuSqrtAbs`).
- Harness `fpu`/`fpuops` (`tests/arm64`): bit a bit (0 ULP, flags iguais), inclusive operandos
  especiais no clamp 2 ou 3. No clamp padrão (1) o JIT não grampeia as entradas (ver "Modo de clamp").
- Bisseção no aparelho: grupo `fpu` do fallback (Diagnóstico) põe COP1 + LWC1/SWC1 no interpretador.
- No aparelho (dez/2026): o gramado do SLPM-66374 (base do Bomba Patch), que às vezes piscava em
  verde/preto, ficou estável com a FPU em JIT (a FMA e os guard bits do interpretador antigo são os
  suspeitos). Ganho de desempenho ainda não medido.
- Diagnóstico (debug): "Forçar no interpretador (EE)" (`AppPrefs.coreRecFallback`, aplicado no boot
  por `Pcsx2Backend`) põe grupos do EE no interpretador durante o jogo (`fpu`, `fpu:mul:madd`, `cop2`...).

## Validação sem aparelho
- O usuário não tem mais o S25. O emulador Android do SDK (AVD x86_64 com tradução ARM) cai nesta
  máquina (detector de travamento do QEMU) — não usar.
- Harness diferencial (interpretador × JIT): `tests/arm64/vu_diff_harness.cpp`,
  `scripts/android/vu-harness.sh` (executável ARM64 estático com as libs do core, roda com
  `qemu-aarch64-static`, já instalado). Sem argumentos roda a suíte de aceite (~45 min com nice), que
  exige tudo bit a bit (tolerância 0) e flags iguais: self/int/div/fmac nos dois VUs, cop2, fpu,
  fpu com hazards e fpuops. Só o EFU × `VuEfuModel` apenas informa.
  Modos: `self int float mix efu cop2 fpu fpuops`. Variáveis: `VU_HARNESS_VU=0|1`, `_OPS=fmac,div,efu`,
  `_LEN=n`, `_ONLY=n` (detalha um programa), `_TRACE=1`, `_PROG="upper:lower,..."`, `_HAZARDS=1`,
  `_VERBOSE=1`, `_LISTFLAGS=1` (lista programas que só diferem em flags), `_FPU_CLAMP=0..3` e
  `_VU_CLAMP=0..3` (modo de clamp), `_FLAGHACK=1` (liga o speedhack de flags, desligado no harness),
  `_OP=NOME` (fpuops); `BUILD_ONLY=1`. Redutor: `build-android/vu-harness/reduce.py` (fora do git).
- Armadilhas do harness (já tratadas): o microVU só troca o FPCR quando o do VU difere do do EE, então
  o modo micro roda sob `FPUFPCR` como a thread da CPU; o speedhack `vuFlagHack` (ligado por padrão)
  pula flags; o ACC nunca contém expoente 255 (toda escrita é grampeada).
- Modo de clamp: os interpretadores sempre grampeiam as entradas (expoente 255 → ±FLT_MAX). O JIT, como
  o x86, só faz isso no clamp 2+ da FPU e 3 do VU; no padrão (1) só grampeia resultados, e operandos
  NaN/infinito dão outro resultado. Não é bug: é a troca de velocidade que o gamedb escolhe por jogo.
- Resultado (dez/2026, patches 0021-0022): bit a bit, flags incluídos, nos dois VUs (inteiro, DIV/
  SQRT/RSQRT, FMAC), no COP2 macro e na FPU, inclusive com operandos especiais no clamp adequado.
  Correções nos interpretadores do upstream que levaram a isso: sem FMA (`-ffp-contract=off`), guard
  bits/`FPUDivFPCR`/I-D na FPU, SQRT/RSQRT de expoente 255 como o console, MAC da lane W no
  OPMULA/OPMSUB, máscaras de flags do COP2 macro (SYNCMSFLAGS/SYNCFDIV) e sticky I/D no DIV do VU.
  - EFU: segue o modelo do ARMSX2 (ESQRT/ESIN/ELENG ≤3 ULP; EEXP/ESUM/EATAN 13–149 ULP no caminho
    rápido sem "exact mode"). O interpretador do upstream erra mais (EATAN sem redução de argumento).
  - Diferenças de modelo conhecidas, excluídas do modo padrão (`_HAZARDS=1`): hazard de desvio
    (IBxx/BAL logo após escrita no VI, inclusive via delay slot) e FMEQ/FMAND/FMOR logo após escrita
    no VI (o ARMSX2 reescreveu essa parte do interpretador, VIWrites; o upstream não); no cop2, Q lido
    sem VWAITQ após DIV, CTC2 em VI1-15/CLIP/CMSAR0 (o upstream grava 32 bits), CFC2 de flags,
    VFTOI/VMFIR relidos como float.
  - Sem crash nem travamento em 1000 programas mistos com hazards.

## M3: tela de jogo completa com o PCSX2
- `emu/EmuBackend.kt`: `DemoBackend` (NativeBridge) e `Pcsx2Backend` (Ps2Core). A `EmulationActivity`
  escolhe pelo extra `EXTRA_CORE`; a biblioteca abre o PCSX2 (o demo só sem a libcore.so).
  A `CoreTestActivity` fica só para o BIOS sozinho (Configurações → Avançado → Diagnóstico).
- `Ps2Core.applyEmuSettings`: upscale (Baixa = nativa com blending mínimo/sem mipmap: o PCSX2 não
  desenha abaixo de 1×), AspectRatio (16:10/3:2/21:9 = Stretch + superfície limitada na tela),
  linear_present_mode, IntegerScaling, SkipDuplicateFrames, EnableWideScreenPatches,
  Framerate/NominalScalar (ilimitado = 10×), SPU2/Output StandardVolume/OutputMuted.
- Save states por núcleo: `slotN.p2s` (PCSX2, miniatura via `SaveState_ReadScreenshot`) e
  `slotN.embst` (demo). JNI: nativeSaveState/LoadState/ReadStateScreenshot/GetStats/Reset.
- Validado no aparelho (Galaxy A03): jogo, menu de pausa e qualidade/formato.
