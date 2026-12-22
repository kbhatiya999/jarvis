"""111/1.42 Take the room reverb out of the cleaned reference (local; nothing uploaded). Writes reference_clean_dereverb.wav beside reference_clean.wav; the original stays."""
import shutil
import subprocess
from pathlib import Path

from audio_separator.separator import Separator

STUDIO = Path(__file__).resolve().parents[1]
REF = STUDIO / "reference"
CACHE = REF / "_cache"
MODEL = "UVR-De-Reverb-aufr33-jarredou.pth"
SRC = STUDIO / "models" / "audio-cleanup" / MODEL
CACHE_DIR = CACHE / "separator-cache"
CACHE_DIR.mkdir(parents=True, exist_ok=True)
if not (CACHE_DIR / MODEL).exists():
    shutil.copy2(SRC, CACHE_DIR / MODEL)
out_dir = CACHE / "dereverb"
out_dir.mkdir(parents=True, exist_ok=True)
sep = Separator(model_file_dir=str(CACHE_DIR), output_dir=str(out_dir), output_format="WAV")
sep.load_model(MODEL)
outs = sep.separate(str(REF / "reference_clean.wav"))
print("stems:", outs)
# this model names its stems "(Dry)" (the voice without reverb) and "(No Dry)" (the reverb that was taken out)
dry = next((out_dir / Path(o).name for o in outs if "(dry)" in Path(o).name.lower()), None)
if dry is None:
    raise SystemExit(f"No '(Dry)' stem among {outs}")
subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", str(dry), "-ac", "1", "-ar", "44100",
                str(REF / "reference_clean_dereverb.wav")], check=True)
print("wrote", REF / "reference_clean_dereverb.wav")
