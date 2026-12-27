#!/usr/bin/env bash
# Builds the app's Whisper bridge for this computer and writes out a sample recording with the
# smallest model, at the address and with the SHA-256 written in the app.
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
work=$(mktemp -d)
source="$root/app/src/main/kotlin/fr/tzimmer/indexnotes/data/whisper/Whisper.kt"
revision=$(grep -oE 'REVISION = "[0-9a-f]{40}"' "$source" | grep -oE '[0-9a-f]{40}')
sha=$(grep -oE 'TINY\(.*' "$source" | grep -oE '[0-9a-f]{64}')

curl -fL --retry 3 -o "$work/tiny.bin" "https://huggingface.co/ggerganov/whisper.cpp/resolve/$revision/ggml-tiny-q5_1.bin"
echo "$sha  $work/tiny.bin" | sha256sum -c

java_home=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
cmake -S "$root/app/src/main/cpp" -B "$work/build" -DCMAKE_BUILD_TYPE=Release -DHOST_JAVA_HOME="$java_home"
cmake --build "$work/build" --target whisperjni -j "$(nproc)"
sample=$(find "$work/build" -name jfk.wav | head -1)

javac -d "$work/classes" "$root/tools/whisper-check/fr/tzimmer/indexnotes/data/whisper/WhisperNative.java"
java -cp "$work/classes" fr.tzimmer.indexnotes.data.whisper.WhisperNative \
  "$(find "$work/build" -name libwhisperjni.so | head -1)" "$work/tiny.bin" "$sample"
