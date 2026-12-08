# Build, release e testes

## Ferramentas

| Ferramenta | Versão | Onde |
| --- | --- | --- |
| Android SDK | compileSdk 36 | `~/Android/Sdk` |
| NDK | 27.1.12297006 | `~/Android/Sdk/ndk/` |
| CMake (do SDK) | 3.22.1 | `~/Android/Sdk/cmake/` |
| JDK para o Gradle | 17 | `/usr/lib/jvm/java-17-openjdk` (o Gradle não roda no Java 26) |
| Gradle / AGP / Kotlin | 9.6.0 / 9.4.1 / 2.2.10 (embutido no AGP) | wrapper do projeto |
| qemu-user-static | qualquer recente | só para o harness diferencial (`sudo pacman -S qemu-user-static`) |

A máquina de desenvolvimento é limitada: os scripts usam 2 núcleos com `nice`. Nunca extraia nem compile
em `/tmp`, que aqui é RAM.

## Build do zero

```sh
git submodule update --init --depth 1
git -C core switch android-port

scripts/android/build-deps.sh       # 1x: dependências estáticas em deps-android/ (retoma se parar)
scripts/android/build-core.sh       # núcleo: build-android/core/bin/libcore.so → app/src/main/jniLibs/
scripts/android/fetch-patches.sh    # patches de jogos do PCSX2 (build-android/patches/patches.zip)

JAVA_HOME=/usr/lib/jvm/java-17-openjdk nice -n 19 ./gradlew assembleDebug --max-workers=2
```

- **Saída:** `app/build/outputs/apk/debug/app-debug.apk`, instalado como "RCSX2 (debug)"
  (`app.rcsx2.debug`), separado do release.
- **Erros de compilação do núcleo:** para ver todos de uma vez,
  `cmake --build build-android/core --target ps2core --parallel 2 -- -k 0`
  (com o CMake do SDK no PATH).

## Release assinado

```sh
JAVA_HOME=/usr/lib/jvm/java-17-openjdk nice -n 19 ./gradlew assembleRelease --max-workers=2
```

- **Otimização:** R8 ligado (minify e shrink de recursos).
- **Assinatura:** usa `keystore.properties` + `signing/rcsx2-release.jks`. Sem eles, cai na chave de debug
  e o Gradle avisa.
- **Saída:** `app/build/outputs/apk/release/app-release.apk` (`app.rcsx2`).
- **Conferir a assinatura:** `apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk`.
- **Chave nova** (só se perder a atual; atualizações exigem a mesma chave):
  ```sh
  keytool -genkeypair -keystore signing/rcsx2-release.jks -storetype PKCS12 -alias rcsx2 \
    -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=RCSX2"
  ```
  Depois crie o `keystore.properties` com `storeFile`, `storePassword`, `keyAlias` e `keyPassword`.

## CI (GitHub Actions)

O arquivo é `.github/workflows/ci.yml`.

| Job | Quando | O que faz |
| --- | --- | --- |
| Testes do núcleo demo | Todo push e PR | `./tests/host/run.sh` |
| App (compilação, sem o núcleo) | Todo push e PR | `./gradlew assembleDebug`; checagem rápida (~5 min), sem a `libcore.so` |
| APK completo | Manual (Actions → CI → "Run workflow") ou tag `v*` | Dependências (com cache), núcleo PCSX2, patches de jogos, APK de debug (artefato `rcsx2-debug`) e release assinado se houver a chave nos secrets |

Para o release assinado no CI, cadastre em Settings → Secrets and variables → Actions:
- `RELEASE_KEYSTORE_B64`: saída de `base64 -w0 signing/rcsx2-release.jks`;
- `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`: os valores do `keystore.properties`.

O job remove a chave do disco do runner logo depois de assinar. A primeira execução do APK completo é
lenta (compila todas as dependências); as seguintes reaproveitam o cache.

## Identidade do app (`gradle.properties`)

| Chave | Para quê |
| --- | --- |
| `app.name` | Nome no launcher e nas telas |
| `app.id` | Id de instalação: mudar cria outro app, com outra pasta de dados |
| `app.versionName` / `app.versionCode` | Versão (aumente o `versionCode` a cada release publicado) |
| `app.sourceUrl` | Link do código-fonte em Configurações → Sobre (exigência da GPLv3 ao distribuir) |
| `app.telemetry` / `app.telemetryUrl` / `app.telemetryKey` | Telemetria: chave geral (hoje `false`), endereço do servidor de coleta e chave enviada no cabeçalho |
| `app.privacyContact` | Contato mostrado na Política de Privacidade |

O ícone vem de `app/src/main/icon/app-icon.svg`. Depois de editar o SVG, rode
`python3 scripts/icon/svg2vector.py`.

## Instalar no celular

**Pelo computador (USB):** ligue a depuração USB no celular (Opções do desenvolvedor) e conecte o cabo.

```sh
adb devices                                                 # o celular tem de aparecer como "device"
adb install -r app/build/outputs/apk/debug/app-debug.apk    # debug: "RCSX2 (debug)", app.rcsx2.debug
adb install -r app/build/outputs/apk/release/app-release.apk  # release: "RCSX2", app.rcsx2
```

- `-r` atualiza mantendo os dados (BIOS escolhido, pastas, saves, configurações).
- `unauthorized` no `adb devices`: desbloqueie o celular e aceite "Permitir depuração USB". Se o aviso
  não aparecer, `adb kill-server` e tente de novo.
- Debug e release são apps separados (ids diferentes) e podem ficar instalados juntos, cada um com os
  próprios dados.
- `INSTALL_FAILED_UPDATE_INCOMPATIBLE`: já existe o mesmo id assinado com outra chave (por exemplo, um
  release feito com a chave de debug). Desinstale o antigo (perde os dados dele) ou use a chave certa.

**Sem computador:** copie o `.apk` para o celular (cabo, Drive, mensageiro) e abra pelo gerenciador de
arquivos. O Android pede para permitir "Instalar apps desconhecidos" para o app que abriu o arquivo.

**Primeira abertura:** aceitar os Termos e a Política → escolher o arquivo do BIOS do seu console →
escolher a pasta dos jogos.

## Ver logs

```sh
adb logcat -s PS2Core                     # o núcleo e o app usam essa tag
adb logcat -d -b crash                    # crashes nativos
```

Para traduzir os endereços de um crash nativo, use a `libcore.so` **não-strippada** do mesmo build:

```sh
~/Android/Sdk/ndk/27.1.12297006/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-symbolizer \
  --obj=build-android/core/bin/libcore.so 0x<pc> ...
```

## Testes

| Teste | Comando | O que cobre |
| --- | --- | --- |
| Núcleo demo no PC | `./tests/host/run.sh` | Memory card, save state, disco, BIOS, display (rápido; rode sempre) |
| Kotlin na JVM | `./gradlew testDebugUnitTest` | Lógica pura do app (`app/src/test/`): comparação de versões e texto das novidades |
| Harness diferencial | `scripts/android/vu-harness.sh` (~45 min) | Interpretador × JIT bit a bit, flags incluídos: VU0, VU1, COP2 macro e FPU (COP1), via qemu-aarch64 |
| No aparelho (só no build de debug) | Configurações → Avançado → Diagnóstico | Autoteste da ponte, BIOS sozinho, bisseção do JIT do EE |

Opções do harness (variáveis de ambiente):
- `VU_HARNESS_VU=0|1`: qual VU testar;
- `VU_HARNESS_OPS=fmac,div,efu`: famílias de instruções;
- `VU_HARNESS_ONLY=<n>`: detalha um programa;
- `VU_HARNESS_PROG=...`: roda um programa fixo;
- `VU_HARNESS_HAZARDS=1`: inclui as diferenças de modelo conhecidas e os operandos especiais;
- `VU_HARNESS_FPU_CLAMP=0..3` / `VU_HARNESS_VU_CLAMP=0..3`: modo de clamp (operandos com expoente
  255 só batem no clamp 2 da FPU e 3 do VU: no padrão o JIT não grampeia as entradas);
- `VU_HARNESS_LISTFLAGS=1`: lista os programas que só diferem nos flags;
- `VU_HARNESS_FLAGHACK=1`: liga o speedhack de flags do VU (o harness o desliga).

Modos de um só uso: `scripts/android/vu-harness.sh fpu 1000 1 0` (modo, programas, semente, tolerância
em ULP) e `scripts/android/vu-harness.sh fpuops` (cada operação da FPU com operandos especiais).

Detalhes em `CLAUDE.md`.

## Desempenho

Com o jogo rodando no trecho lento e o build de **debug** instalado:

```sh
scripts/android/profile.sh 15             # simpleperf; relatório em build-android/profile/report.txt
```

Para separar por thread e biblioteca:

```sh
~/Android/Sdk/ndk/27.1.12297006/simpleperf/bin/linux/x86_64/simpleperf report \
  -i build-android/profile/perf.data --symfs build-android/profile/binary_cache --sort comm,dso
```

O código gerado pelo JIT aparece como "unknown".

## Diagnóstico visual no aparelho

- **Captura de tela** (só com o RCSX2 em primeiro plano): `adb exec-out screencap -p > tela.png`.
- **Preferências do build de debug:** `adb shell run-as app.rcsx2.debug cat shared_prefs/app_prefs.xml`.
- **Opções do GS por jogo:** `Android/data/<id>/files/pcsx2/gamesettings/<CRC>.ini`, seção `[EmuCore/GS]`.
- **Bisseção de problemas de imagem:**
  1. renderizador por software (Configurações → Avançado): se a imagem melhorar, o problema está no GPU
     ou no driver;
  2. VUs interpretados: se melhorar, o problema está no JIT dos VUs.
