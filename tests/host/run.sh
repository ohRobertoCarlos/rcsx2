#!/usr/bin/env bash
# Compila e roda os testes do core no PC (leve: ~1 núcleo, poucos segundos).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CPP="$ROOT/app/src/main/cpp"
OUT="${TEST_TMPDIR:-$(mktemp -d)}"
export TEST_TMPDIR="$OUT"

g++ -std=c++20 -O1 -g -Wall -Wextra -fsanitize=address,undefined -I"$CPP" \
  "$ROOT/tests/host/host_tests.cpp" "$CPP"/core/*.cpp \
  -lz -pthread -o "$OUT/host_tests"
"$OUT/host_tests"
