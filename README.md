# RCSX2 — emulador de PS2 nativo para Android

Emulador de PlayStation 2 para aparelhos Android ARM64 com Vulkan. A interface é em Kotlin + Jetpack
Compose. O núcleo de emulação é o [PCSX2](https://github.com/PCSX2/pcsx2) com os recompiladores ARM64
(JIT) portados do [ARMSX2](https://github.com/ARMSX2/ARMSX2). Licença: **GPLv3**.

O app não inclui nem indica onde obter BIOS ou jogos: use o BIOS do seu próprio console e cópias dos
seus próprios discos.

## Estado

- O núcleo do PCSX2 roda com JIT ARM64 na CPU principal (EE), na FPU, no IOP, nos VUs (microVU) e no
  COP2. Jogos que o banco de dados marca com o modo "Full" da FPU usam o interpretador nas contas da FPU.
- **Vídeo:** Vulkan por hardware (com upscaling) ou por software. Inclui correções para GPUs Mali, que não
  têm push descriptors nem dual-source blending.
- **Desempenho:** o jogo de teste (SLUS-21358) roda a 100% em batalha num aparelho de entrada (Galaxy A03,
  Unisoc T606, Mali-G57).
- **Validação:** um harness diferencial (interpretador × JIT) roda no PC via qemu-aarch64.

## Funcionalidades

| Área | O que existe |
| --- | --- |
| **Biblioteca** | Pastas via Storage Access Framework (sem permissão ampla de armazenamento); ISO, BIN, CSO e CHD; identificação pelo serial do disco; "Continuar jogando", busca, ordenação e configurações por jogo |
| **Qualidade** | Baixa (nativa com efeitos simplificados), Nativa (1×) e Alta (2×–5×, até ~4K); predefinições, filtro, pular quadros repetidos, limite de velocidade |
| **Formato da tela** | Automático, 4:3, 16:9, 16:10, 3:2, 21:9, esticar, escala inteira; patches widescreen do PCSX2 |
| **Saves** | Memory cards virtuais de 8 MB (gerenciador que lista os saves), cartão separado por jogo, 10 save states por jogo com miniatura e "Continuar de onde parou" |
| **Controles** | Controles na tela com multitoque e editor de posição e tamanho; controle físico (Bluetooth/USB) remapeável |
| **Menu de pausa** | Salvar e carregar estado, vídeo, controles e som durante o jogo, reiniciar, sair |
| **Áudio** | AAudio com buffer adaptativo |
| **Privacidade** | Termos de Uso e Política de Privacidade no primeiro uso; compartilhamento opcional (desligado por padrão) de dados de uso e erros |

## Compilar

Requisitos: JDK 17, Android SDK 36, NDK 27.1.12297006, CMake 3.22.1 (do SDK).

```bash
git clone --recurse-submodules --shallow-submodules git@github.com:ohRobertoCarlos/rcsx2.git
cd rcsx2 && git -C core switch android-port

scripts/android/build-deps.sh        # dependências estáticas (uma vez)
scripts/android/build-core.sh        # núcleo PCSX2 → libcore.so
scripts/android/fetch-patches.sh     # patches de jogos do PCSX2
JAVA_HOME=/usr/lib/jvm/java-17-openjdk ./gradlew assembleDebug --max-workers=2
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

O release assinado sai com `./gradlew assembleRelease`, usando a chave em `keystore.properties`. Detalhes
em [docs/build-e-testes.md](docs/build-e-testes.md), que também explica como instalar no celular (com ou sem
computador) e o que fazer na primeira abertura.

Nome, id de instalação, versão e endereços ficam no `gradle.properties` (`app.name`, `app.id`...). Os dados do
usuário ficam em `Android/data/app.rcsx2/files/`.

## Documentação

| Guia | Conteúdo |
| --- | --- |
| [docs/arquitetura.md](docs/arquitetura.md) | Como o app funciona: camadas, threads, vídeo, áudio, controles, saves |
| [docs/historico-de-construcao.md](docs/historico-de-construcao.md) | Como o app foi construído, marco a marco |
| [docs/pcsx2-e-armsx2.md](docs/pcsx2-e-armsx2.md) | Como o PCSX2 e o ARMSX2 são usados; os patches do fork |
| [docs/build-e-testes.md](docs/build-e-testes.md) | Build, release, testes, perfil, diagnóstico |
| [docs/terceiros.md](docs/terceiros.md) | Componentes de terceiros e licenças |

Também na raiz: o `CLAUDE.md` (notas de trabalho do projeto).

## Licença e marcas

O RCSX2 é software livre sob a GNU GPL versão 3 (texto completo em [LICENSE](LICENSE)). O PCSX2 e o
ARMSX2 também são GPLv3. "PlayStation" é
marca da Sony Interactive Entertainment; o RCSX2 não é afiliado à Sony.
