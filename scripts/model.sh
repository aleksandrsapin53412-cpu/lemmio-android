#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dir=app/src/offline/assets
mkdir -p "$dir"
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
curl -fL --retry 3 https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip -o "$tmp"
echo "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4  $tmp" | sha256sum -c -
mv "$tmp" "$dir/ru.zip"
