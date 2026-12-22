"""111/1.16 Write the words of the owner's reference recording to a text file (local Whisper, no network after the first model download)."""
import wave
from pathlib import Path

import numpy as np

from faster_whisper import WhisperModel

REF = Path(__file__).resolve().parents[1] / "reference"
CACHE = REF / "_cache"
CACHE.mkdir(parents=True, exist_ok=True)
src = REF / "reference_clean.wav"
model = WhisperModel("base.en", device="cpu", compute_type="int8", download_root=str(CACHE / "whisper-cache"))
with wave.open(str(src)) as w:  # mono 16-bit wav; resample to 16 kHz by index (avoids PyAV's file decoder)
    rate, raw = w.getframerate(), w.readframes(w.getnframes())
audio = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
audio = np.interp(np.arange(0, len(audio), rate / 16000), np.arange(len(audio)), audio).astype(np.float32)
segments, _ = model.transcribe(audio, language="en", vad_filter=True)
text = " ".join(s.text.strip() for s in segments).strip()
(REF / "reference_words.txt").write_text(text + "\n")
print("words:", text)
