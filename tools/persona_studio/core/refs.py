"""Reference clips for voice cloning (plan 99/1.2): names, sidecar transcripts, the active list. Pure file logic."""
from __future__ import annotations

import json
import re
from pathlib import Path

from core.voice import FileCallback, VoiceError, notify as _notify


def safe_stem(name: str) -> str:
    stem = re.sub(r"[^A-Za-z0-9_-]+", "_", (name or "").strip()).strip("_")
    if not stem:
        raise VoiceError("Type a name for the new file (letters, digits, - and _).")
    return stem


def new_path(ref_dir: Path, name: str) -> Path:
    """ref_dir/<name>.wav, refused when it exists: a new file is always new, never an overwrite."""
    path = ref_dir / f"{safe_stem(name)}.wav"
    if path.exists():
        raise VoiceError(f"Refused: {path} already exists. Pick another name (nothing is overwritten).")
    return path


def list_refs(ref_dir: Path) -> list[Path]:
    return sorted(ref_dir.glob("*.wav")) if ref_dir.is_dir() else []


def transcript_path(wav: Path) -> Path:
    return wav.with_suffix(".txt")


def read_transcript(wav: Path) -> str:
    p = transcript_path(wav)
    return p.read_text(encoding="utf-8").strip() if p.is_file() else ""


def write_transcript(wav: Path, text: str, on_file: FileCallback | None = None) -> Path:
    p = transcript_path(wav)
    existed = p.exists()
    p.write_text((text or "").strip() + "\n", encoding="utf-8")
    _notify(on_file, "update" if existed else "create", p, f"transcript sidecar for {wav.name}")
    return p


def read_active(active_json: Path) -> list[str]:
    if not active_json.is_file():
        return []
    try:
        data = json.loads(active_json.read_text(encoding="utf-8"))
    except ValueError:
        return []
    return [str(p) for p in data.get("active", [])]


def write_active(active_json: Path, wavs: list[str | Path], on_file: FileCallback | None = None) -> Path:
    existed = active_json.exists()
    active_json.parent.mkdir(parents=True, exist_ok=True)
    active_json.write_text(json.dumps({"active": [str(Path(w).resolve()) for w in wavs]}, indent=2) + "\n", encoding="utf-8")
    _notify(on_file, "update" if existed else "create", active_json, "the active reference list")
    return active_json


def active_pairs(active_json: Path) -> list[tuple[str, str]]:
    """(audio path, transcript) for each active reference that still exists."""
    out = []
    for p in read_active(active_json):
        wav = Path(p)
        if wav.is_file():
            out.append((str(wav), read_transcript(wav)))
    return out
