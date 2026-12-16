"""Smoke test the three bundled models with the exact same French input."""
from pathlib import Path
import sherpa_onnx as so
import wave
import numpy as np
import subprocess

for name in ("siwis", "tom", "miro"):
    p = Path("android/build/speech") / name
    command = ["java","-cp","/tmp/voice-preview","app.fishreadv2.VoicePreview",name]
    plan = subprocess.check_output(command,text=True).splitlines()
    for mode in (("before","new") if name=="siwis" else ("new",)):
        config = so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(
            vits=so.OfflineTtsVitsModelConfig(model=str(next(p.glob("*.onnx"))),
                tokens=str(p/"tokens.txt"),data_dir=str(p/"espeak-ng-data")),num_threads=3))
        if name=="tom" and mode=="new":
            config.model.vits.noise_scale_w = .48
            config.silence_scale = .55
        engine = so.OfflineTts(config)
        pieces = []
        for line in plan:
            current, speed, pause, text = line.split("|")
            if current != mode: continue
            audio = engine.generate(text, sid=0, speed=float(speed))
            pcm = np.asarray(audio.samples,dtype="<f4")
            hz = audio.sample_rate
            processed = subprocess.check_output(command+[mode,str(hz),text,pause], input=pcm.tobytes())
            pcm = np.frombuffer(processed,dtype="<f4")
            assert len(pcm)>0 and np.isfinite(pcm).all() and np.max(np.abs(pcm)) > .005
            pieces.append(pcm)
        full = np.concatenate(pieces)
        duration = len(full)/hz
        assert 2 < duration < 30
        print(f"{name} {mode} {duration:.2f}s, peak {np.max(np.abs(full)):.2f}")
        with wave.open(name+"-"+mode+".wav", "wb") as out:
            out.setparams((1,2,hz,0,"NONE","NONE"))
            out.writeframes((full.clip(-1,1)*32767).astype("<i2").tobytes())
        del engine
