#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p app/libs app/src/main/assets/voices build/speech
assets=app/src/main/assets/voices
fetch() {
    if ! echo "$2  $3" | sha256sum -c --status 2>/dev/null; then
        curl --retry 4 -fLsS "$1" -o "$3.tmp"
        echo "$2  $3.tmp" | sha256sum -c -
        mv "$3.tmp" "$3"
    fi
}
base=https://github.com/k2-fsa/sherpa-onnx/releases/download
fetch "$base/v2.0.4/sherpa-onnx-2.0.4.aar" 1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc app/libs/sherpa.aar
fetch "$base/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2" 82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427 build/speech/super.tar.bz2
mkdir -p build/speech/super
tar xjf build/speech/super.tar.bz2 --strip-components=1 -C build/speech/super
cp build/speech/super/{*.onnx,*.bin,tts.json} "$assets/"
cp build/speech/super/LICENSE app/src/main/assets/supertone-code.txt
cp build/pocket/upstream/LICENSE app/src/main/assets/kyutai.txt
base=https://huggingface.co/kyutai/pocket-tts-without-voice-cloning/resolve/0fc18535ef60b43603130f82832a2b6dbbe6b04b/languages/french
fetch "$base/model.safetensors" 56366cfed6c25bfcd3bf4c61e66e06efaf52e78a5d06e1dcade1c588495bc699 "$assets/model.safetensors"
fetch "$base/tokenizer.json" 6211acffe9cb95172f71f0051f18e26ea305b2b32ea00b331ee976551c70887f "$assets/tokenizer.json"
fetch "$base/embeddings/estelle.safetensors" d9efd55657f74ba9483caec23f9fd1d155e121b058feef86af3760d54ea8aa15 "$assets/estelle.safetensors"
fetch "$base/embeddings/paul.safetensors" 85d2f623d5de93dbc33b56f7cbdb90bfaf100c1a7a0958848326223bc7cda5ed "$assets/paul.safetensors"
cp pocket/french.yaml "$assets/"
rm -f app/src/main/assets/piper.zip
