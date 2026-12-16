#!/usr/bin/env bash
# Downloads what "My voice" (your own Piper .onnx voice) needs. The GitHub workflow runs this for you.
# Locally: run it once from the project folder before opening the project in Android Studio.
#   - sherpa-onnx native libraries (arm64) + its Kotlin API file  -> app/src/main
#   - espeak-ng-data (turns text into phonemes)                  -> app/src/main/assets
# Change the version with:  SHERPA_VERSION=1.13.2 bash tools/fetch-sherpa.sh
set -euo pipefail
VER="${SHERPA_VERSION:-1.13.2}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APP="$ROOT/app/src/main"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
AUTH=()
[ -n "${GITHUB_TOKEN:-}" ] && AUTH=(-H "Authorization: Bearer $GITHUB_TOKEN")
get() { curl -fL --retry 3 --retry-delay 2 -sS "$@"; }

echo "== sherpa-onnx v$VER =="
if [ ! -f "$APP/jniLibs/arm64-v8a/libsherpa-onnx-jni.so" ]; then
  URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v$VER/sherpa-onnx-v$VER-android.tar.bz2"
  if ! get -o "$TMP/android.tar.bz2" "$URL"; then
    echo "Guessed asset name failed, asking the GitHub API for the real one..."
    URL="$(get "${AUTH[@]}" "https://api.github.com/repos/k2-fsa/sherpa-onnx/releases/tags/v$VER" \
      | grep -o 'https://[^"]*android\.tar\.bz2' | grep -v -i -E 'rknn|qnn|ohos|harmony' | head -1)"
    [ -n "$URL" ] || { echo "ERROR: no android release asset found for v$VER"; exit 1; }
    get -o "$TMP/android.tar.bz2" "$URL"
  fi
  mkdir -p "$TMP/android" "$APP/jniLibs/arm64-v8a"
  tar -xjf "$TMP/android.tar.bz2" -C "$TMP/android"
  find "$TMP/android" -path '*arm64-v8a*' \( -name 'libsherpa-onnx-jni.so' -o -name 'libonnxruntime.so' \) -exec cp {} "$APP/jniLibs/arm64-v8a/" \;
  [ -f "$APP/jniLibs/arm64-v8a/libsherpa-onnx-jni.so" ] || { echo "ERROR: libsherpa-onnx-jni.so not found in the release"; exit 1; }
fi

D="$APP/java/com/k2fsa/sherpa/onnx"
mkdir -p "$D"
if [ ! -f "$D/Tts.kt" ]; then
  get -o "$D/Tts.kt" "https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v$VER/kotlin-api/Tts.kt" \
   || get -o "$D/Tts.kt" "https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v$VER/sherpa-onnx/kotlin-api/Tts.kt"
fi

echo "== espeak-ng-data =="
if [ ! -d "$APP/assets/espeak-ng-data" ]; then
  mkdir -p "$TMP/esp" "$APP/assets"
  if get -o "$TMP/esp.tar.bz2" "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/espeak-ng-data.tar.bz2" 2>/dev/null; then
    tar -xjf "$TMP/esp.tar.bz2" -C "$TMP/esp"
  else
    echo "Small package not found, taking the data from a Piper voice package instead..."
    get -o "$TMP/esp.tar.bz2" "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-amy-low.tar.bz2"
    tar -xjf "$TMP/esp.tar.bz2" -C "$TMP/esp"
  fi
  SRC="$(find "$TMP/esp" -type d -name espeak-ng-data | head -1)"
  [ -n "$SRC" ] || { echo "ERROR: espeak-ng-data not found"; exit 1; }
  cp -r "$SRC" "$APP/assets/espeak-ng-data"
fi
echo "Done."
ls -la "$APP/jniLibs/arm64-v8a" | tail -3
