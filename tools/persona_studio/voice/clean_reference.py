"""111/1.17 Take the music out of the owner's reference recording and start where the voice starts (local, nothing uploaded)."""
import subprocess
from pathlib import Path

from audio_separator.separator import Separator

REF = Path(__file__).resolve().parents[1] / "reference"
CACHE = REF / "_cache"
MODEL = "UVR-MDX-NET-Voc_FT.onnx"
sep = Separator(model_file_dir=str(CACHE / "separator-cache"), output_dir=str(CACHE / "separated"),
                output_single_stem="Vocals", output_format="WAV")
sep.load_model(MODEL)
out = sep.separate(str(REF / "reference_speech.wav"))
vocals = CACHE / "separated" / Path(out[0]).name
print("vocals:", vocals)
# trim to where speech begins (first 150 ms window above -40 dB), keep 0.1 s lead-in, fade in
subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", str(vocals), "-af",
                "silenceremove=start_periods=1:start_threshold=-40dB:start_silence=0.1,afade=t=in:d=0.05",
                "-ac", "1", "-ar", "44100", str(REF / "reference_clean.wav")], check=True)
print("wrote", REF / "reference_clean.wav")
