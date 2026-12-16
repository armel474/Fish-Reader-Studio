"""Smoke test the two bundled models with the exact same French input."""
from pathlib import Path
import sherpa_onnx as so
import wave
import array
import math
import time

for name in ("siwis", "tom"):
    p = Path("android/build/speech") / name
    config = so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(
        vits=so.OfflineTtsVitsModelConfig(model=str(next(p.glob("*.onnx"))),
            tokens=str(p/"tokens.txt"),data_dir=str(p/"espeak-ng-data")),num_threads=2))
    engine = so.OfflineTts(config)
    start = time.monotonic()
    audio = engine.generate("Le jour se lève sur le fleuve. Au loin, un bateau glisse doucement sur l’eau.", sid=0, speed=1.0)
    duration = len(audio.samples)/audio.sample_rate
    peak = max(abs(float(v)) for v in audio.samples)
    assert 2 < duration < 20 and 0.01 < peak < 5
    print(f"{name}: {duration:.2f}s, peak {peak:.2f}, generation {time.monotonic()-start:.2f}s")
    with wave.open(name+".wav", "wb") as out:
        out.setparams((1,2,audio.sample_rate,0,"NONE","NONE"))
        out.writeframes(array.array("h",(int(max(-1,min(1,v))*32767) for v in audio.samples)).tobytes())
    del engine
