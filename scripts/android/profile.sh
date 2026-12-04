#!/usr/bin/env bash
# Perfil de CPU do app no aparelho (simpleperf do NDK), com símbolos do core do PCSX2.
# Uso: deixe o jogo rodando no trecho lento e rode:  scripts/android/profile.sh [segundos]
# Saída: build-android/profile/report.txt (tempo por thread e por função).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ANDROID_SDK="${ANDROID_SDK:-$HOME/Android/Sdk}"
SP="$ANDROID_SDK/ndk/27.1.12297006/simpleperf"
OUT="$ROOT/build-android/profile"
SECONDS_TO_RECORD="${1:-15}"
# Só o build de debug é perfilável sem root (app.id de gradle.properties + ".debug").
APP_ID="${APP_ID:-app.rcsx2.debug}"
export PATH="$ANDROID_SDK/platform-tools:$PATH"

mkdir -p "$OUT"
cd "$OUT"

echo "Gravando ${SECONDS_TO_RECORD}s do $APP_ID — deixe o jogo rodando no trecho lento..."
# task-clock:u: único evento permitido sem root em muitos aparelhos (cpu-clock é recusado).
# -lib: diretório com a libcore.so não-strippada do MESMO build instalado (nomes de função).
python3 "$SP/app_profiler.py" -p "$APP_ID" -lib "$ROOT/build-android/core/bin" \
  -r "-e task-clock:u -f 2000 --duration ${SECONDS_TO_RECORD}"

HOST_SP="$SP/bin/linux/x86_64/simpleperf"
{
  echo "=== Tempo por thread ==="
  "$HOST_SP" report -i perf.data --symfs binary_cache --sort comm --percent-limit 1
  echo
  echo "=== Funções mais caras (todas as threads) ==="
  "$HOST_SP" report -i perf.data --symfs binary_cache --sort comm,dso,symbol --percent-limit 0.4
} > report.txt 2>/dev/null

echo
echo "Relatório: $OUT/report.txt"
head -60 report.txt
