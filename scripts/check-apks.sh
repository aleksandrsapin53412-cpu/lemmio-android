#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tools="${ANDROID_HOME:?point ANDROID_HOME to the Android SDK}/build-tools/36.0.0"
certificate=""
for flavor in standard offline; do
  apk="app/build/outputs/apk/$flavor/debug/app-$flavor-debug.apk"
  "$tools/zipalign" -c -P 16 4 "$apk"
  "$tools/apksigner" verify --verbose "$apk"
  digest=$("$tools/apksigner" verify --print-certs "$apk" | awk '/Signer #1 certificate SHA-256 digest/ {print $NF}')
  test -n "$digest"
  if [[ -n "$certificate" ]]; then test "$digest" = "$certificate"; fi
  certificate=$digest
  permissions=$("$tools/aapt2" dump permissions "$apk")
  if grep -q android.permission.INTERNET <<< "$permissions"; then
    echo "Unexpected internet permission" >&2
    exit 1
  fi
  python3 - "$flavor" "$apk" <<'PY'
import hashlib
import sys
import zipfile

flavor, apk = sys.argv[1:]
with zipfile.ZipFile(apk) as z:
    assert z.testzip() is None
    assert "lib/arm64-v8a/libvosk.so" in z.namelist()
    assert ("assets/ru.zip" in z.namelist()) == (flavor == "offline")
    if flavor == "offline":
        assert hashlib.sha256(z.read("assets/ru.zip")).hexdigest() == "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4"
PY
done
