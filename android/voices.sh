#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p app/libs app/src/main/assets
assets=app/src/main/assets
fetch() {
    if ! echo "$2  $3" | sha256sum -c --status 2>/dev/null; then
        curl --retry 4 -fLsS "$1" -o "$3.tmp"
        echo "$2  $3.tmp" | sha256sum -c -
        mv "$3.tmp" "$3"
    fi
}
base=https://github.com/k2-fsa/sherpa-onnx/releases/download
fetch "$base/v2.0.4/sherpa-onnx-2.0.4.aar" 1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc app/libs/sherpa.aar
cp build/pocket/upstream/LICENSE "$assets/kyutai.txt"
cp pocket/french.yaml "$assets/"
rm -f "$assets/piper.zip" "$assets/voices/"{*.onnx,*.bin,*.safetensors,*.json,french.yaml}
