#!/usr/bin/env bash
# Compila as dependências do core do PCSX2 para Android arm64 (bibliotecas estáticas).
# Derivado de core/.github/workflows/scripts/linux/build-dependencies-qt.sh (mesmas versões
# e SHA-256 onde coincidem), sem Qt e sem nada de desktop.
#
# Uso: scripts/android/build-deps.sh            (retoma de onde parou; cada lib tem um "stamp")
# Variáveis: ANDROID_NDK, ANDROID_SDK, JOBS (padrão 2), PREFIX, WORK
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ANDROID_SDK="${ANDROID_SDK:-$HOME/Android/Sdk}"
ANDROID_NDK="${ANDROID_NDK:-$ANDROID_SDK/ndk/27.1.12297006}"
CMAKE_BIN="${CMAKE_BIN:-$ANDROID_SDK/cmake/3.22.1/bin}"
JOBS="${JOBS:-2}"
API=29
PREFIX="${PREFIX:-$ROOT/deps-android}"
WORK="${WORK:-$ROOT/build-android/deps}"   # em disco: /tmp é tmpfs (RAM) nesta máquina
TC="$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64"

export PATH="$CMAKE_BIN:$PATH"
NICE="nice -n 19"

# Versões (iguais ao script oficial do Linux, exceto as marcadas com *).
LIBJPEGTURBO=3.2.0
LIBPNG=1.6.58
LIBWEBP=1.6.0
SDLMINOR=3.4.20
SDL=SDL3-$SDLMINOR
LZ4=1.10.0
ZSTD=1.5.7
PLUTOVG=1.3.3
PLUTOSVG=0.0.8
RAPIDYAML=0.12.1
FFMPEG=9.0.1
SHADERC=2026.2
SHADERC_GLSLANG=275822a6261ee689aadb1da5f09a0ec2f058685c
SHADERC_SPIRVHEADERS=58006c901d1d5c37dece6b6610e9af87fa951375
SHADERC_SPIRVTOOLS=6337eb62cadd7d124ac6789bf39c0f71148f0a73
FREETYPE=2.13.3   # *
CURL=8.11.1       # *
LIBPCAP=1.10.5    # *

mkdir -p "$WORK/src" "$PREFIX"
cd "$WORK/src"

cat > SHASUMS <<EOF
6f30092cef9fb839779646608f4ee14ae3cbac989c47fa05e841b0841f09878e  libjpeg-turbo-$LIBJPEGTURBO.tar.gz
28eb403f51f0f7405249132cecfe82ea5c0ef97f1b32c5a65828814ae0d34775  libpng-$LIBPNG.tar.xz
eee7dea22ed502868017971c86c63c4ed1e6085de0baebfdcc3d3322f00f3eb0  libpng-$LIBPNG-apng.patch.gz
e4ab7009bf0629fd11982d4c2aa83964cf244cffba7347ecd39019a9e38c4564  libwebp-$LIBWEBP.tar.gz
f3bb06f55bed9557227a700af2ea62e49497ebdf58037732a731a5fb3ef8581f  $SDL.tar.gz
537512904744b35e232912055ccf8ec66d768639ff3abe5788d90d792ec5f48b  lz4-$LZ4.tar.gz
eb33e51f49a15e023950cd7825ca74a4a2b43db8354825ac24fc1b7ee09e6fa3  zstd-$ZSTD.tar.gz
2b0d17a6e016f47b86f9c00e2cb82600041b1ea1f7d2a00c2d46ae542cbfed3c  plutovg-$PLUTOVG.tar.gz
49d5cfe772d3aa10cd4879f2f6e189f5083c08e4c8ea01bf3d5b87c97dfca7d2  plutosvg-$PLUTOSVG.tar.gz
e9efcdd17f86287748793cf21d106e461fcad8d103a3e5a23632afe93828660d  rapidyaml-$RAPIDYAML-src.tgz
cf38e0e28c7e5605942c4a77755349b0145804a397af37eb1fb4c77cb237f635  ffmpeg-$FFMPEG.tar.xz
f924178e75e3293082481b25ed64d5e48a795b479dac3bd3c83d23070855df42  shaderc-$SHADERC.tar.gz
971848a1cc639ce8dc244e778b17efe0f690e32ac398a75e31d1c67ad06d3e0a  shaderc-glslang-$SHADERC_GLSLANG.tar.gz
a6cb1b300bb8171795e116457e858e555334749f9cacaed8068ae0ef8681110c  shaderc-spirv-headers-$SHADERC_SPIRVHEADERS.tar.gz
e156be0bd81c8812f1bff8e520422bfa9df61b3045587b9eb483185f1074a7b2  shaderc-spirv-tools-$SHADERC_SPIRVTOOLS.tar.gz
EOF
# Hashes das libs marcadas com * ficam em SHASUMS.extra (gravados no primeiro download).
EXTRA="$ROOT/scripts/android/SHASUMS.extra"

fetch() {  # fetch <arquivo> <url>
  [ -f "$1" ] || curl -fL --retry 3 -o "$1.part" "$2" && { [ -f "$1" ] || mv "$1.part" "$1"; }
}
fetch "libjpeg-turbo-$LIBJPEGTURBO.tar.gz" "https://github.com/libjpeg-turbo/libjpeg-turbo/releases/download/$LIBJPEGTURBO/libjpeg-turbo-$LIBJPEGTURBO.tar.gz"
fetch "libpng-$LIBPNG.tar.xz" "https://downloads.sourceforge.net/project/libpng/libpng16/$LIBPNG/libpng-$LIBPNG.tar.xz"
fetch "libpng-$LIBPNG-apng.patch.gz" "https://download.sourceforge.net/libpng-apng/libpng-$LIBPNG-apng.patch.gz"
fetch "libwebp-$LIBWEBP.tar.gz" "https://storage.googleapis.com/downloads.webmproject.org/releases/webp/libwebp-$LIBWEBP.tar.gz"
fetch "$SDL.tar.gz" "https://github.com/libsdl-org/SDL/releases/download/release-$SDLMINOR/$SDL.tar.gz"
fetch "lz4-$LZ4.tar.gz" "https://github.com/lz4/lz4/releases/download/v$LZ4/lz4-$LZ4.tar.gz"
fetch "zstd-$ZSTD.tar.gz" "https://github.com/facebook/zstd/releases/download/v$ZSTD/zstd-$ZSTD.tar.gz"
fetch "plutovg-$PLUTOVG.tar.gz" "https://github.com/sammycage/plutovg/archive/v$PLUTOVG/plutovg-$PLUTOVG.tar.gz"
fetch "plutosvg-$PLUTOSVG.tar.gz" "https://github.com/sammycage/plutosvg/archive/v$PLUTOSVG/plutosvg-$PLUTOSVG.tar.gz"
fetch "rapidyaml-$RAPIDYAML-src.tgz" "https://github.com/biojppm/rapidyaml/releases/download/v$RAPIDYAML/rapidyaml-$RAPIDYAML-src.tgz"
fetch "ffmpeg-$FFMPEG.tar.xz" "https://ffmpeg.org/releases/ffmpeg-$FFMPEG.tar.xz"
fetch "shaderc-$SHADERC.tar.gz" "https://github.com/google/shaderc/archive/v$SHADERC/shaderc-$SHADERC.tar.gz"
fetch "shaderc-glslang-$SHADERC_GLSLANG.tar.gz" "https://github.com/KhronosGroup/glslang/archive/$SHADERC_GLSLANG/shaderc-glslang-$SHADERC_GLSLANG.tar.gz"
fetch "shaderc-spirv-headers-$SHADERC_SPIRVHEADERS.tar.gz" "https://github.com/KhronosGroup/SPIRV-Headers/archive/$SHADERC_SPIRVHEADERS/shaderc-spirv-headers-$SHADERC_SPIRVHEADERS.tar.gz"
fetch "shaderc-spirv-tools-$SHADERC_SPIRVTOOLS.tar.gz" "https://github.com/KhronosGroup/SPIRV-Tools/archive/$SHADERC_SPIRVTOOLS/shaderc-spirv-tools-$SHADERC_SPIRVTOOLS.tar.gz"
fetch "freetype-$FREETYPE.tar.xz" "https://download.savannah.gnu.org/releases/freetype/freetype-$FREETYPE.tar.xz"
fetch "curl-$CURL.tar.xz" "https://curl.se/download/curl-$CURL.tar.xz"
fetch "libpcap-$LIBPCAP.tar.xz" "https://www.tcpdump.org/release/libpcap-$LIBPCAP.tar.xz"

sha256sum --check --strict --quiet SHASUMS
if [ -f "$EXTRA" ]; then
  sha256sum --check --strict --quiet "$EXTRA"
else
  sha256sum "freetype-$FREETYPE.tar.xz" "curl-$CURL.tar.xz" "libpcap-$LIBPCAP.tar.xz" > "$EXTRA"
  echo "Hashes novos gravados em $EXTRA (confira e versione)."
fi

CMAKE_ANDROID=(
  -G Ninja
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake"
  -DANDROID_ABI=arm64-v8a
  -DANDROID_PLATFORM=android-$API
  -DCMAKE_BUILD_TYPE=Release
  -DCMAKE_INSTALL_PREFIX="$PREFIX"
  -DCMAKE_PREFIX_PATH="$PREFIX"
  -DCMAKE_FIND_ROOT_PATH="$PREFIX"
  -DCMAKE_POSITION_INDEPENDENT_CODE=ON
  -DBUILD_SHARED_LIBS=OFF
)

stamp() { [ -f "$WORK/.done-$1" ]; }
done_() { touch "$WORK/.done-$1"; }

cmake_lib() {  # cmake_lib <nome> <dir-fonte> [args...]
  local name="$1" src="$2"; shift 2
  stamp "$name" && { echo "== $name: já compilado"; return; }
  echo "== Compilando $name"
  rm -rf "$WORK/build-$name"
  cmake -S "$src" -B "$WORK/build-$name" "${CMAKE_ANDROID[@]}" "$@" > "$WORK/$name.configure.log"
  $NICE cmake --build "$WORK/build-$name" --parallel "$JOBS" > "$WORK/$name.build.log"
  cmake --install "$WORK/build-$name" > /dev/null
  done_ "$name"
}

unpack() { [ -d "$2" ] || tar xf "$1"; }

unpack "zstd-$ZSTD.tar.gz" "zstd-$ZSTD"
cmake_lib zstd "zstd-$ZSTD/build/cmake" -DZSTD_BUILD_SHARED=OFF -DZSTD_BUILD_STATIC=ON -DZSTD_BUILD_PROGRAMS=OFF

unpack "lz4-$LZ4.tar.gz" "lz4-$LZ4"
cmake_lib lz4 "lz4-$LZ4/build/cmake" -DLZ4_BUILD_CLI=OFF -DLZ4_BUILD_LEGACY_LZ4C=OFF

if [ ! -d "libpng-$LIBPNG" ]; then
  tar xf "libpng-$LIBPNG.tar.xz"
  gzip -kdf "libpng-$LIBPNG-apng.patch.gz"
  (cd "libpng-$LIBPNG" && patch -p1 -s < "../libpng-$LIBPNG-apng.patch")
fi
cmake_lib libpng "libpng-$LIBPNG" -DPNG_SHARED=OFF -DPNG_STATIC=ON -DPNG_TESTS=OFF -DPNG_TOOLS=OFF

unpack "libjpeg-turbo-$LIBJPEGTURBO.tar.gz" "libjpeg-turbo-$LIBJPEGTURBO"
cmake_lib libjpeg "libjpeg-turbo-$LIBJPEGTURBO" -DENABLE_SHARED=OFF -DENABLE_STATIC=ON -DWITH_TURBOJPEG=OFF -DCMAKE_INSTALL_DEFAULT_LIBDIR=lib

unpack "libwebp-$LIBWEBP.tar.gz" "libwebp-$LIBWEBP"
cmake_lib webp "libwebp-$LIBWEBP" -DWEBP_BUILD_ANIM_UTILS=OFF -DWEBP_BUILD_CWEBP=OFF -DWEBP_BUILD_DWEBP=OFF \
  -DWEBP_BUILD_GIF2WEBP=OFF -DWEBP_BUILD_IMG2WEBP=OFF -DWEBP_BUILD_VWEBP=OFF -DWEBP_BUILD_WEBPINFO=OFF \
  -DWEBP_BUILD_WEBPMUX=OFF -DWEBP_BUILD_EXTRAS=OFF

unpack "freetype-$FREETYPE.tar.xz" "freetype-$FREETYPE"
cmake_lib freetype "freetype-$FREETYPE" -DFT_DISABLE_BZIP2=ON -DFT_DISABLE_PNG=ON -DFT_DISABLE_HARFBUZZ=ON \
  -DFT_DISABLE_BROTLI=ON -DFT_DISABLE_ZLIB=ON

unpack "plutovg-$PLUTOVG.tar.gz" "plutovg-$PLUTOVG"
cmake_lib plutovg "plutovg-$PLUTOVG" -DPLUTOVG_BUILD_EXAMPLES=OFF

unpack "plutosvg-$PLUTOSVG.tar.gz" "plutosvg-$PLUTOSVG"
cmake_lib plutosvg "plutosvg-$PLUTOSVG" -DPLUTOSVG_ENABLE_FREETYPE=OFF -DPLUTOSVG_BUILD_EXAMPLES=OFF

unpack "rapidyaml-$RAPIDYAML-src.tgz" "rapidyaml-$RAPIDYAML-src"
cmake_lib rapidyaml "rapidyaml-$RAPIDYAML-src"

unpack "$SDL.tar.gz" "$SDL"
# No Android a cola JNI do SDL (SDL_android.c) depende do subsistema de vídeo: manter os padrões.
# Atenção (M0.2): o SDL define JNI_OnLoad e espera as classes Java org.libsdl.app no app.
cmake_lib sdl3 "$SDL" -DSDL_SHARED=OFF -DSDL_STATIC=ON -DSDL_TEST_LIBRARY=OFF -DSDL_EXAMPLES=OFF
# O JNI_OnLoad do SDL registra natives de classes Java (org.libsdl.app.*) que o app não tem; a
# falha deixa uma exceção pendente que o CheckJNI aborta. Renomeia para o nosso JNI_OnLoad valer.
if ! "$TC/bin/llvm-nm" "$PREFIX/lib/libSDL3.a" 2>/dev/null | grep -q " T SDL_JNI_OnLoad_unused"; then
  "$TC/bin/llvm-objcopy" --redefine-sym JNI_OnLoad=SDL_JNI_OnLoad_unused "$PREFIX/lib/libSDL3.a"
fi

# cURL sem TLS por enquanto (HTTPDownloader do PCSX2). Conquistas/HTTPS exigirão mbedTLS depois.
unpack "curl-$CURL.tar.xz" "curl-$CURL"
cmake_lib curl "curl-$CURL" -DBUILD_CURL_EXE=OFF -DBUILD_TESTING=OFF -DBUILD_LIBCURL_DOCS=OFF -DBUILD_MISC_DOCS=OFF \
  -DENABLE_CURL_MANUAL=OFF -DCURL_ENABLE_SSL=OFF -DCURL_USE_OPENSSL=OFF -DCURL_USE_LIBPSL=OFF -DCURL_USE_LIBSSH2=OFF \
  -DUSE_LIBIDN2=OFF -DUSE_NGHTTP2=OFF -DCURL_BROTLI=OFF -DCURL_ZSTD=OFF -DCURL_ZLIB=OFF

# libpcap: o DEV9 (rede do PS2) referencia; a v1 não usa rede, mas compilar evita patch no core.
unpack "libpcap-$LIBPCAP.tar.xz" "libpcap-$LIBPCAP"
cmake_lib libpcap "libpcap-$LIBPCAP" -DDISABLE_DBUS=ON -DDISABLE_RDMA=ON -DDISABLE_BLUETOOTH=ON -DDISABLE_NETMAP=ON \
  -DDISABLE_DPDK=ON -DBUILD_WITH_LIBNL=OFF -DENABLE_REMOTE=OFF -DPCAP_TYPE=linux

# shaderc: compilador GLSL -> SPIR-V do renderizador Vulkan. O PCSX2 só usa os headers no build e
# carrega libshaderc_shared.so em tempo de execução (vai para o APK via build-core.sh).
if [ ! -d "shaderc-$SHADERC" ]; then
  tar xf "shaderc-$SHADERC.tar.gz"
  (cd "shaderc-$SHADERC/third_party" &&
    tar xf "../../shaderc-glslang-$SHADERC_GLSLANG.tar.gz" && mv "glslang-$SHADERC_GLSLANG" glslang &&
    tar xf "../../shaderc-spirv-headers-$SHADERC_SPIRVHEADERS.tar.gz" && mv "SPIRV-Headers-$SHADERC_SPIRVHEADERS" spirv-headers &&
    tar xf "../../shaderc-spirv-tools-$SHADERC_SPIRVTOOLS.tar.gz" && mv "SPIRV-Tools-$SHADERC_SPIRVTOOLS" spirv-tools)
  (cd "shaderc-$SHADERC" && patch -p1 -s < "$ROOT/core/.github/workflows/scripts/common/shaderc-changes.patch")
fi
cmake_lib shaderc "shaderc-$SHADERC" -DSHADERC_SKIP_TESTS=ON -DSHADERC_SKIP_EXAMPLES=ON \
  -DSHADERC_SKIP_COPYRIGHT_CHECK=ON -DSPIRV_SKIP_EXECUTABLES=ON -DSPIRV_SKIP_TESTS=ON \
  -DENABLE_GLSLANG_BINARIES=OFF -DSKIP_GLSLANG_INSTALL=ON -DSKIP_SPIRV_TOOLS_INSTALL=ON

# FFmpeg: só headers (o PCSX2 carrega as libs dinamicamente quando USE_LINKED_FFMPEG=OFF).
if ! stamp ffmpeg-headers; then
  echo "== Instalando headers do FFmpeg"
  unpack "ffmpeg-$FFMPEG.tar.xz" "ffmpeg-$FFMPEG"
  (cd "ffmpeg-$FFMPEG" &&
    ./configure --prefix="$PREFIX" --enable-cross-compile --target-os=android --arch=aarch64 \
      --cc="$TC/bin/aarch64-linux-android$API-clang" --cxx="$TC/bin/aarch64-linux-android$API-clang++" \
      --ar="$TC/bin/llvm-ar" --nm="$TC/bin/llvm-nm" --ranlib="$TC/bin/llvm-ranlib" --strip="$TC/bin/llvm-strip" \
      --disable-everything --disable-programs --disable-doc --disable-autodetect --disable-asm \
      --enable-avcodec --enable-avformat --enable-avutil --enable-swresample --enable-swscale \
      > "$WORK/ffmpeg.configure.log" &&
    make install-headers > "$WORK/ffmpeg.install.log")
  done_ ffmpeg-headers
fi

echo "Dependências prontas em $PREFIX"
