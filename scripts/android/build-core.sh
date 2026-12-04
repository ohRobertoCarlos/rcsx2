#!/usr/bin/env bash
# Compila o core do PCSX2 (submódulo core/) para Android arm64 e gera build-android/core/bin/libcore.so.
# Interpretadores + Vulkan (todo renderizador do PCSX2, até o de software, apresenta por um
# dispositivo gráfico). Sem OpenGL, sem Qt, sem JIT x86.
# Requer scripts/android/build-deps.sh antes.
#
# Uso: scripts/android/build-core.sh [alvo]     (padrão: ps2core)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ANDROID_SDK="${ANDROID_SDK:-$HOME/Android/Sdk}"
ANDROID_NDK="${ANDROID_NDK:-$ANDROID_SDK/ndk/27.1.12297006}"
CMAKE_BIN="${CMAKE_BIN:-$ANDROID_SDK/cmake/3.22.1/bin}"
JOBS="${JOBS:-2}"
PREFIX="${PREFIX:-$ROOT/deps-android}"
BUILD="${BUILD:-$ROOT/build-android/core}"
TARGET="${1:-ps2core}"
export PATH="$CMAKE_BIN:$PATH"

[ -f "$PREFIX/lib/libzstd.a" ] || { echo "Rode scripts/android/build-deps.sh primeiro." >&2; exit 1; }

# Sempre reconfigura (segundos): garante que opções novas cheguem ao cache do CMake.
{
  cmake -S "$ROOT/core" -B "$BUILD" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-29 \
    -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_PREFIX_PATH="$PREFIX" \
    -DCMAKE_FIND_ROOT_PATH="$PREFIX" \
    -DENABLE_QT_UI=OFF \
    -DENABLE_TESTS=OFF \
    -DUSE_VULKAN=ON \
    -DUSE_OPENGL=OFF \
    -DX11_API=OFF \
    -DWAYLAND_API=OFF \
    -DUSE_BACKTRACE=OFF \
    -DBUNDLE_EMOJI_FONT=OFF \
    -DPCSX2_EXTERNAL_FRONTEND_DIR="$ROOT/app/src/main/cpp/pcsx2-host" > "$BUILD.configure.log"
}

nice -n 19 cmake --build "$BUILD" --target "$TARGET" --parallel "$JOBS"
# Empacota no APK: o Gradle inclui app/src/main/jniLibs junto com as libs do CMake do app.
if [ "$TARGET" = ps2core ]; then
  JNI="$ROOT/app/src/main/jniLibs/arm64-v8a"
  mkdir -p "$JNI"
  STRIP="$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
  "$STRIP" -o "$JNI/libcore.so" "$BUILD/bin/libcore.so"
  # Carregado pelo PCSX2 em tempo de execução (dlopen "libshaderc_shared.so").
  "$STRIP" -o "$JNI/libshaderc_shared.so" "$(readlink -f "$PREFIX/lib/libshaderc_shared.so")"
  ls -la "$BUILD/bin/libcore.so" "$JNI"/*.so
fi
