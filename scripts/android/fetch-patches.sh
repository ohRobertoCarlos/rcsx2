#!/usr/bin/env bash
# Baixa o patches.zip do PCSX2 (patches de texto .pnach: widescreen, sem entrelaçamento e correções
# por jogo; repositório público PCSX2/pcsx2_patches) para build-android/patches/. O build do APK o
# inclui nos recursos do PCSX2 (app/build.gradle.kts). Rodar de novo atualiza.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/build-android/patches"
URL="${PATCHES_URL:-https://github.com/PCSX2/pcsx2_patches/releases/latest/download/patches.zip}"
mkdir -p "$OUT"
curl -fL --retry 3 -o "$OUT/patches.zip.tmp" "$URL"
# Confere que é um zip de verdade antes de trocar o arquivo.
python3 -I -c "import sys, zipfile; z = zipfile.ZipFile(sys.argv[1]); n = [i for i in z.namelist() if i.endswith('.pnach')]; assert n, 'sem .pnach'; print(len(n), 'patches')" "$OUT/patches.zip.tmp"
mv "$OUT/patches.zip.tmp" "$OUT/patches.zip"
ls -la "$OUT/patches.zip"
