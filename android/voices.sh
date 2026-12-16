#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
base=https://github.com/k2-fsa/sherpa-onnx/releases/download
mkdir -p app/libs app/src/main/assets build/speech
fetch() {
    if [ ! -f "$3" ] || ! echo "$2  $3" | sha256sum -c --status 2>/dev/null; then
        curl -fLsS --retry 3 "$base/$1" -o "$3.tmp"
        echo "$2  $3.tmp" | sha256sum -c -
        mv "$3.tmp" "$3"
    fi
}
fetch v1.12.26/sherpa-onnx-1.12.26.aar 166b107c707771ceb9a97b9d02e07d47ddd116d1ae22e72aa7ffcbb1f735408f app/libs/sherpa.aar
pack() {
    local dir="vits-piper-fr_FR-$1-${3:-medium-int8}"
    fetch "tts-models/$dir.tar.bz2" "$2" "build/speech/$1.tar.bz2"
    mkdir -p "build/speech/$1"
    tar -xjf "build/speech/$1.tar.bz2" --strip-components=1 -C "build/speech/$1"
}
pack siwis 3909cff9b3cfd4820c66aa13bf554315c82e34899c161f0b446ece372bc4b5ec
pack tom b158f884eb4231b8dddd372c3dc506949630c992a8e48ca692a90323e8bb4e09
pack miro 343c3447b7a508d67f24a0c44cfc061a8667d4112b8377cd663ee1bf8ae84c16 high-fp16
python3 - <<'PY'
from pathlib import Path
from hashlib import sha256
from zipfile import ZipFile, ZIP_DEFLATED
with ZipFile("app/src/main/assets/piper.zip","w", ZIP_DEFLATED) as z:
    for name in ("siwis","tom","miro"):
        p = Path("build/speech")/name
        model, = p.glob("*.onnx")
        z.write(model, name+".onnx")
        z.write(p/"tokens.txt", name+".txt")
        assert (p/"espeak-ng-data"/"phontab").is_file()
        files = sorted(f for f in (p/"espeak-ng-data").rglob("*") if f.is_file())
        hashes = {str(f.relative_to(p)): sha256(f.read_bytes()).digest() for f in files}
        if name == "siwis":
            reference = hashes
        elif hashes == reference:
            z.writestr(name+".shared", "siwis")
            print("Shared phoneme data:", name)
            continue
        for f in files:
            z.write(f, name+"/"+str(f.relative_to(p)))
PY
