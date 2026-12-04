# Componentes de terceiros

O RCSX2 é distribuído sob a **GPLv3**. Todos os componentes abaixo têm licenças compatíveis com ela.
Quem distribuir o APK precisa oferecer o código-fonte correspondente, o que inclui o fork do PCSX2. A
tela Configurações → Sobre mostra a licença e o link de `app.sourceUrl`.

Ao atualizar um componente, confira a licença no próprio pacote: as indicações abaixo são um resumo.

## Núcleo de emulação

| Componente | Licença | Como entra |
| --- | --- | --- |
| [PCSX2](https://github.com/PCSX2/pcsx2) | GPLv3+ | Submódulo `core/` (fork com 19 patches); compilado na `libcore.so` |
| [ARMSX2](https://github.com/ARMSX2/ARMSX2) | GPLv3 | Código copiado para o fork: recompiladores ARM64 (IOP, EE, microVU, iCOP2) e modelos numéricos |
| [pcsx2_patches](https://github.com/PCSX2/pcsx2_patches) | ver o repositório | `patches.zip` (widescreen e correções por jogo), baixado no build e colocado nos assets |

## Bibliotecas embutidas no PCSX2 (`core/3rdparty/`, compiladas na `libcore.so`)

| Biblioteca | Licença | Para quê |
| --- | --- | --- |
| VIXL | BSD-3-Clause | Emissor de código ARM64 (base de todos os JITs) |
| Vulkan Headers | Apache-2.0 / MIT | API gráfica |
| fmt | MIT | Formatação de texto |
| Dear ImGui | MIT | OSD (mensagens na tela do PCSX2) |
| libchdr | BSD-3-Clause | Imagens CHD |
| libzip | BSD-3-Clause | Save states e `patches.zip` |
| LZMA SDK | Domínio público | Compressão |
| cpuinfo | BSD-2-Clause | Detecção da CPU |
| cubeb | ISC | Backend de áudio (o RCSX2 usa o próprio, AAudio) |
| rcheevos | MIT | RetroAchievements (compilado, não usado pela interface) |
| discord-rpc | MIT | Compilado, sem uso no Android |
| SimpleIni | MIT | Arquivos .ini |
| RapidJSON | MIT | JSON |
| fast_float | Apache-2.0 / MIT | Conversão de números |
| SoundTouch | LGPL-2.1 | Ajuste de tempo do áudio |
| FreeSurround | GPL-2.0+ | Expansão de áudio para surround |
| demangler (libiberty) | GPL | Nomes de símbolos no depurador |
| ccc | MIT | Leitura de símbolos de jogos (depurador) |

## Dependências compiladas para Android (`scripts/android/build-deps.sh`)

Compiladas estaticamente na `libcore.so`, exceto o shaderc. As versões e os hashes SHA-256 estão no
próprio script.

| Biblioteca | Versão | Licença |
| --- | --- | --- |
| SDL3 | 3.4.20 | zlib |
| shaderc (+ glslang, SPIRV-Tools, SPIRV-Headers) | 2026.2 | Apache-2.0 / BSD-3 (glslang) |
| libjpeg-turbo | 3.2.0 | IJG / BSD-3 / zlib |
| libpng (com patch APNG) | 1.6.58 | libpng |
| libwebp | 1.6.0 | BSD-3-Clause |
| zstd | 1.5.7 | BSD-3-Clause (ou GPLv2) |
| lz4 | 1.10.0 | BSD-2-Clause |
| PlutoVG / PlutoSVG | 1.3.3 / 0.0.8 | MIT |
| rapidyaml | 0.12.1 | MIT |
| FreeType | 2.13.3 | FTL (ou GPLv2) |
| curl | 8.11.1 | curl (MIT-like) |
| libpcap | 1.10.5 | BSD-3-Clause |
| FFmpeg | 9.0.1 | Só os cabeçalhos (a captura de vídeo não é usada) |

O `libshaderc_shared.so` vai no APK como biblioteca separada e é carregado pelo Vulkan do PCSX2 em tempo
de execução.

## App Android

| Biblioteca | Licença |
| --- | --- |
| AndroidX Core, Activity, Lifecycle, DocumentFile | Apache-2.0 |
| Jetpack Compose (BOM 2025.05.01), Material 3, Material Icons Core | Apache-2.0 |
| kotlinx.coroutines | Apache-2.0 |
| Kotlin stdlib | Apache-2.0 |
| Bibliotecas do sistema (NDK): Vulkan, AAudio, EGL/GLES, liblog, libandroid, zlib | Parte do Android |

## Ferramentas de desenvolvimento (não vão no APK)

- **Build:** Android SDK/NDK, CMake, Gradle/AGP, JDK 17.
- **Testes e diagnóstico:** qemu-user-static (harness diferencial), simpleperf (perfil, vem no NDK).
- **Ícone:** rsvg-convert e ImageMagick (prévias do ícone).

## Marcas

"PlayStation" e os símbolos dos botões são marcas da Sony Interactive Entertainment. O RCSX2 não os usa no
nome nem no ícone e não é afiliado à Sony. BIOS e jogos não são incluídos nem indicados.
