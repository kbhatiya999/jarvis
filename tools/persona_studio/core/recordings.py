"""The owner's own recordings (plan 99/1.5): file names, takes, LJSpeech metadata, progress. Pure file logic."""
from __future__ import annotations

import re
import wave
from pathlib import Path

from core.voice import FileCallback, VoiceError, notify as _notify

REC_RATE = 24000  # the lowest master rate: Chatterbox and Qwen3-TTS are 24 kHz models
REC_MAX_RATE = 48000  # browsers capture at 48 kHz; keep that, never more
TRAIN_RATE = 22050  # the Piper / LJSpeech training copy, derived on export only


def master_rate(incoming: int) -> int:
    """A take keeps the browser's own rate when it is 24 to 48 kHz, so the master is never worse than what was captured."""
    return max(REC_RATE, min(int(incoming), REC_MAX_RATE))
TOTAL_TARGET = 700
_STEM = re.compile(r"^rec_(\d{4})(?:_take(\d+))?$")


def sentence_stem(n: int) -> str:
    return f"rec_{n:04d}"


def take_paths(root: Path, n: int) -> list[Path]:
    """Every saved take of sentence n, oldest first (rec_0001.wav, rec_0001_take2.wav, ...)."""
    if not root.is_dir():
        return []
    found = []
    for p in root.glob(f"rec_{n:04d}*.wav"):
        m = _STEM.match(p.stem)
        if m and int(m.group(1)) == n:
            found.append((int(m.group(2) or 1), p))
    return [p for _, p in sorted(found)]


def next_take_path(root: Path, n: int) -> Path:
    """The first free name: rec_0001.wav, then rec_0001_take2.wav, ... Never an existing file."""
    first = root / f"{sentence_stem(n)}.wav"
    if not first.exists():
        return first
    k = 2
    while (root / f"{sentence_stem(n)}_take{k}.wav").exists():
        k += 1
    return root / f"{sentence_stem(n)}_take{k}.wav"


def free_text_path(root: Path) -> Path:
    k = 1
    while (root / f"free_{k:04d}.wav").exists():
        k += 1
    return root / f"free_{k:04d}.wav"


def read_metadata(root: Path) -> list[tuple[str, str]]:
    """(stem, text) rows of metadata.csv in file order."""
    meta = root / "metadata.csv"
    rows = []
    if meta.is_file():
        for raw in meta.read_text(encoding="utf-8").splitlines():
            if "|" in raw:
                stem, rest = raw.split("|", 1)
                rows.append((stem.strip(), rest.split("|", 1)[0].strip()))
    return rows


def write_metadata(root: Path, rows: list[tuple[str, str]], on_file: FileCallback | None = None, note: str = "") -> Path:
    meta = root / "metadata.csv"
    existed = meta.exists()
    root.mkdir(parents=True, exist_ok=True)
    clean = [(s, t.replace("|", " ").replace("\n", " ").strip()) for s, t in rows]
    meta.write_text("".join(f"{s}|{t}|{t}\n" for s, t in clean), encoding="utf-8")
    _notify(on_file, "update" if existed else "create", meta, note or "LJSpeech metadata: the chosen take of each sentence")
    return meta


def sentence_of(stem: str) -> int | None:
    m = _STEM.match(stem)
    return int(m.group(1)) if m else None


def chosen_stem(root: Path, n: int) -> str | None:
    for stem, _ in read_metadata(root):
        if sentence_of(stem) == n:
            return stem
    return None


def choose_take(root: Path, n: int, stem: str, text: str, on_file: FileCallback | None = None) -> Path:
    """Mark `stem` as the chosen take of sentence n: replaces that sentence's metadata row (the other takes stay on disk)."""
    if sentence_of(stem) != n or not (root / f"{stem}.wav").is_file():
        raise VoiceError(f"Take {stem} does not exist for sentence {n}.")
    rows = [(s, t) for s, t in read_metadata(root) if sentence_of(s) != n] + [(stem, text)]
    rows.sort(key=lambda r: (r[0].split("_")[0] != "rec", r[0]))
    return write_metadata(root, rows, on_file, f"chosen take for sentence {n} is {stem}")


def remove_sentence_rows(root: Path, n: int, on_file: FileCallback | None = None) -> Path:
    rows = [(s, t) for s, t in read_metadata(root) if sentence_of(s) != n]
    return write_metadata(root, rows, on_file, f"sentence {n} removed from the metadata")


def wav_seconds(path: Path) -> float:
    try:
        with wave.open(str(path), "rb") as wf:
            return wf.getnframes() / wf.getframerate()
    except (wave.Error, EOFError, OSError):
        return 0.0


def export_training_copy(root: Path, out_dir: Path, on_file: FileCallback | None = None) -> int:
    """Write the chosen takes as mono 22050 Hz 16-bit LJSpeech data under out_dir. The masters are never touched."""
    from core import audio  # local import keeps this module's top free of numpy for plain file logic

    out_wavs = out_dir / "wavs"
    out_wavs.mkdir(parents=True, exist_ok=True)
    rows = []
    for stem, text in read_metadata(root):
        src = root / f"{stem}.wav"
        if not src.is_file():
            continue
        rate, x = audio.read_wav(src)
        dst = out_wavs / f"{stem}.wav"
        existed = dst.exists()
        audio.write_wav(dst, TRAIN_RATE, audio.resample(x, rate, TRAIN_RATE))
        _notify(on_file, "update" if existed else "create", dst, f"training copy of {stem}: {TRAIN_RATE} Hz, derived from the master")
        rows.append((stem, text))
    write_metadata(out_dir, rows, on_file, "LJSpeech metadata for the training copy")
    return len(rows)


def progress(root: Path, total: int = TOTAL_TARGET) -> dict:
    """Recorded x of total sentences (chosen takes of corpus sentences) and the minutes of those clips."""
    done, seconds = set(), 0.0
    for stem, _ in read_metadata(root):
        n = sentence_of(stem)
        if n is not None and (root / f"{stem}.wav").is_file():
            done.add(n)
            seconds += wav_seconds(root / f"{stem}.wav")
    return {"recorded": len(done), "total": total, "minutes": round(seconds / 60.0, 2), "done": sorted(done)}


def next_unrecorded(done: list[int], after: int, total: int) -> int:
    have = set(done)
    for n in list(range(after + 1, total + 1)) + list(range(1, after + 1)):
        if n not in have:
            return n
    return after
