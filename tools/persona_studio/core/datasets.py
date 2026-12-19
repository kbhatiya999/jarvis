"""Voice datasets on disk (plan 99/1.6): clips, LJSpeech metadata, good/bad marks. Pure file logic.

Two layouts: the synthetic dataset keeps its wavs in <root>/wavs, the recordings keep them in <root>."""
from __future__ import annotations

import json
from pathlib import Path

from core import audio
from core.voice import FileCallback, VoiceError, notify as _notify

HEADERS = ["pick", "file name", "full path", "seconds", "text", "loudness dB", "mark", "flagged"]


def wav_dir(root: Path) -> Path:
    return root / "wavs" if (root / "wavs").is_dir() else root


def read_metadata(root: Path) -> dict[str, str]:
    meta, out = root / "metadata.csv", {}
    if meta.is_file():
        for raw in meta.read_text(encoding="utf-8").splitlines():
            if "|" in raw:
                stem, rest = raw.split("|", 1)
                out[stem.strip()] = rest.split("|", 1)[0].strip()
    return out


def read_marks(root: Path) -> dict[str, str]:
    p = root / "marks.json"
    if not p.is_file():
        return {}
    try:
        return {str(k): str(v) for k, v in json.loads(p.read_text(encoding="utf-8")).items()}
    except ValueError:
        return {}


def write_marks(root: Path, marks: dict[str, str], on_file: FileCallback | None = None) -> Path:
    p = root / "marks.json"
    existed = p.exists()
    p.write_text(json.dumps(dict(sorted(marks.items())), indent=2) + "\n", encoding="utf-8")
    _notify(on_file, "update" if existed else "create", p, "good/bad marks")
    return p


def scan(root: Path) -> list[list]:
    """One table row per wav: [False, name, path, seconds, text, loudness, mark, flagged]."""
    text, marks, rows = read_metadata(root), read_marks(root), []
    for wav in sorted(wav_dir(root).glob("*.wav")):
        try:
            rate, x = audio.read_wav(wav)
            mono = audio.to_mono(x)
            secs = round(len(mono) / rate, 2)
            level = round(audio.db(float(((mono ** 2).mean() ** 0.5)) if len(mono) else 0.0), 1)
            clipped = audio.clipped_samples(mono) >= 3
        except (ValueError, OSError):
            secs, level, clipped = 0.0, -120.0, True
        mark = marks.get(wav.stem, "")
        flagged = mark == "bad" or clipped
        rows.append([False, wav.name, str(wav), secs, text.get(wav.stem, "(not in metadata)"), level, mark, "yes" if flagged else "no"])
    return rows


def totals(rows: list[list]) -> dict:
    return {"clips": len(rows), "minutes": round(sum(r[3] for r in rows) / 60.0, 2),
            "good": sum(1 for r in rows if r[6] == "good"), "bad": sum(1 for r in rows if r[6] == "bad"),
            "flagged": sum(1 for r in rows if r[7] == "yes")}


def rebuild_metadata(root: Path, on_file: FileCallback | None = None) -> tuple[Path, int]:
    """Keep only metadata rows whose wav exists, in their old order. Returns (metadata path, rows dropped)."""
    meta = root / "metadata.csv"
    existed = meta.exists()
    text = read_metadata(root)
    wavs = wav_dir(root)
    keep = {s: t for s, t in text.items() if (wavs / f"{s}.wav").is_file()}
    meta.write_text("".join(f"{s}|{t}|{t}\n" for s, t in keep.items()), encoding="utf-8")
    _notify(on_file, "update" if existed else "create", meta, f"metadata rebuilt: {len(keep)} rows kept, {len(text) - len(keep)} dropped")
    return meta, len(text) - len(keep)


def delete_clips(root: Path, stems: list[str], on_file: FileCallback | None = None) -> list[Path]:
    """Remove the wavs and their metadata and mark rows. The caller has already shown the paths and got a confirm."""
    wavs, removed = wav_dir(root), []
    for stem in stems:
        p = wavs / f"{stem}.wav"
        if not p.is_file():
            raise VoiceError(f"No such clip: {p}")
        p.unlink()
        removed.append(p)
        _notify(on_file, "delete", p, "deleted from the dataset browser")
    text, marks = read_metadata(root), read_marks(root)
    if text:
        meta = root / "metadata.csv"
        meta.write_text("".join(f"{s}|{t}|{t}\n" for s, t in text.items() if s not in stems), encoding="utf-8")
        _notify(on_file, "update", meta, f"{len(stems)} metadata row(s) removed")
    if marks and any(s in marks for s in stems):
        write_marks(root, {k: v for k, v in marks.items() if k not in stems}, on_file)
    return removed
