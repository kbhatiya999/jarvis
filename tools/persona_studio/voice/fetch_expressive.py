"""111/1.19 Download the expressive voice model into the studio's models folder (approved: 3,080,141,538 bytes)."""
from pathlib import Path

from huggingface_hub import snapshot_download

DEST = Path(__file__).resolve().parents[1] / "models" / "expressive-tts" / "qwen3-tts-1.7b-customvoice-8bit"
path = snapshot_download("mlx-community/Qwen3-TTS-12Hz-1.7B-CustomVoice-8bit", local_dir=str(DEST))
total = sum(f.stat().st_size for f in DEST.rglob("*") if f.is_file())
print("downloaded to", path, "bytes", total)
