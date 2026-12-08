#!/usr/bin/env bash
# Harness diferencial do VU1 (interpretador × microVU ARM64), no PC via qemu-aarch64.
# Pré-requisitos: scripts/android/build-core.sh já rodado (usa as bibliotecas estáticas do core) e
# o qemu de modo usuário instalado (Arch/Manjaro: sudo pacman -S qemu-user-static).
# Uso: scripts/android/vu-harness.sh [modo] [programas] [semente] [tolerância-ULP]
#      modos: self | int | float | mix | efu | cop2 | fpu   (sem argumentos: suíte de aceite)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SDK="${ANDROID_SDK:-$HOME/Android/Sdk}"
BUILD="$ROOT/build-android/core"
OUT="$ROOT/build-android/vu-harness"
NINJA="$SDK/cmake/3.22.1/bin/ninja"
mkdir -p "$OUT"

# Mesmas flags de um arquivo do core, sem o cabeçalho pré-compilado e sem as saídas.
mapfile -t CMD < <("$NINJA" -C "$BUILD" -t commands pcsx2/CMakeFiles/PCSX2.dir/VUmicroMem.cpp.o | tail -1 | tr ' ' '\n' | grep -v '^$')
CXX="${CMD[0]}"
FLAGS=()
skip=0
for a in "${CMD[@]:1}"; do
  if [ $skip -gt 0 ]; then skip=$((skip-1)); continue; fi
  case "$a" in
    -Xclang) skip=1 ;;                 # -Xclang -include(-pch) -Xclang <arquivo>
    -MD|-c|-Winvalid-pch) ;;
    -MT|-MF|-o) skip=1 ;;
    *VUmicroMem.cpp) ;;
    *) FLAGS+=("$a") ;;
  esac
done

SRC="$ROOT/tests/arm64/vu_diff_harness.cpp"
BIN="$OUT/vu_diff_harness"
if [ ! -x "$BIN" ] || [ "$SRC" -nt "$BIN" ] || [ "$BUILD/pcsx2/libpcsx2.a" -nt "$BIN" ]; then
  echo "Compilando o harness..."
  nice -n 19 "$CXX" "${FLAGS[@]}" -include "$ROOT/core/pcsx2/PrecompiledHeader.h" -c "$SRC" -o "$OUT/vu_diff_harness.o"
  LIBS=("$BUILD/pcsx2/libpcsx2.a" "$BUILD/common/libcommon.a")
  for l in "$BUILD"/3rdparty/*/*.a "$ROOT"/deps-android/lib/*.a; do LIBS+=("$l"); done
  # Estático (roda no qemu sem o linker do Android). Símbolos de plataforma que o harness nunca
  # chama (JNI, AAudio, GLES...) ficam sem resolver de propósito.
  nice -n 19 "$CXX" --target=aarch64-none-linux-android29 -static -fuse-ld=lld -o "$BIN" "$OUT/vu_diff_harness.o" \
    -Wl,--start-group "${LIBS[@]}" -Wl,--end-group \
    -Wl,--unresolved-symbols=ignore-all -lm -ldl -latomic
fi

QEMU="$(command -v qemu-aarch64-static || command -v qemu-aarch64 || true)"
[ "${BUILD_ONLY:-0}" = 1 ] && exit 0
if [ -z "$QEMU" ]; then
  echo "qemu-aarch64 não encontrado (Arch/Manjaro: sudo pacman -S qemu-user-static)" >&2
  exit 2
fi

run() { echo "== VU${VU_HARNESS_VU:-1} $*"; "$QEMU" "$BIN" "$@"; }
if [ $# -gt 0 ]; then
  run "$@"
  exit $?
fi

# Suíte de aceite (sem argumentos). Reprovam: self, int (exato) e div (até 2 ULP) nos dois VUs,
# cop2 (COP2 macro pelo JIT do EE) e fpu (COP1 pelo JIT do EE).
# Só informam: FMAC por operação (o ARMSX2 modela o multiplicador do console; MADD/MSUB com
# cancelamento chegam a ~9 ULP; NaN/overflow têm semântica diferente) e EFU contra o modelo.
st=0
for vu in 1 0; do
  export VU_HARNESS_VU=$vu
  run self 200 1 || st=1
  run int 600 21 || st=1
  VU_HARNESS_OPS=div run float 300 5 2 || st=1
  VU_HARNESS_LEN=2 VU_HARNESS_OPS=fmac run float 600 11 16 || true
done
VU_HARNESS_VU=1 run efu 200 5 || true
# COP2 em modo macro (JIT do EE + iCOP2 × interpretador do EE): até 1% de programas divergentes,
# todos de arredondamento acumulado nas cadeias de FMAC.
VU_HARNESS_MAX_FAIL=4 run cop2 400 8 16 || st=1
# FPU (COP1) pelo JIT do EE (iFPU do ARMSX2) × interpretador do EE: até ~1% de programas divergentes,
# todos de arredondamento (o JIT emula os guard bits do ADD/SUB como o JIT x86; cancelamentos em
# SUB/MSUBA ampliam essa diferença de 1 ULP).
VU_HARNESS_MAX_FAIL=10 run fpu 1000 1 2 || st=1
echo "Suíte de aceite: $([ $st = 0 ] && echo PASSOU || echo FALHOU)"
exit $st
