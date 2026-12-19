"""Dataset browser handlers (plan 99/1.6): list, play, mark, regenerate, delete, rebuild metadata, totals."""
from __future__ import annotations

import tempfile
from pathlib import Path

import gradio as gr

from core import datasets as ds
from core import voice
from features.voice import common
from studio import paths

HEADERS = ds.HEADERS
DATATYPES = ["bool", "str", "str", "number", "str", "number", "str", "str"]


def roots() -> list[str]:
    return [str(paths.VOICE_DATASET), str(paths.VOICE_RECORDINGS)]


def _root(root: str) -> Path:
    if not root:
        raise gr.Error("Pick a dataset folder.")
    return voice.require_work_path(root)


def _picked(rows) -> list[list]:
    picked = [r for r in (rows or []) if r and r[0] in (True, "True", "true")]
    if not picked:
        raise gr.Error("Tick the 'pick' box of at least one clip first.")
    return picked


def _stems(picked: list[list]) -> list[str]:
    return [Path(r[2]).stem for r in picked]


def scan(root: str):
    r = _root(root)
    rows = ds.scan(r)
    t = ds.totals(rows)
    where = (f"metadata: {r / 'metadata.csv'} ({'exists' if (r / 'metadata.csv').is_file() else 'missing'})\n"
             f"marks: {r / 'marks.json'} ({'exists' if (r / 'marks.json').is_file() else 'none yet'})\n"
             f"clips folder: {ds.wav_dir(r)}")
    return rows, t, where


def select_clip(evt: gr.SelectData, rows):
    """The clip of the row that was clicked (its full path), to play it."""
    row = getattr(evt, "row_value", None)
    if not row:
        idx = evt.index[0] if isinstance(evt.index, (list, tuple)) else evt.index
        row = rows[idx]
    path = str(row[2])
    return path if Path(path).is_file() else None, f"Playing {path}"


@common.guard
def mark(root: str, rows, how: str):
    r = _root(root)
    picked = _picked(rows)
    marks = ds.read_marks(r)
    for stem in _stems(picked):
        if how == "clear":
            marks.pop(stem, None)
        else:
            marks[stem] = how
    log = common.new_log()
    ds.write_marks(r, marks, log)
    msg = common.say(log, f"Marked {len(picked)} clip(s) as '{how}'. Marks live beside the metadata, the clips themselves are untouched.")
    return (msg, *scan(root))


@common.guard
def delete(root: str, rows, confirm: bool):
    r = _root(root)
    picked = _picked(rows)
    shown = [Path(x[2]) for x in picked] + [r / "metadata.csv"]
    common.require_confirm(confirm, f"This deletes {len(picked)} wav file(s) and their metadata and mark rows (cannot be undone).", shown)
    log = common.new_log()
    removed = ds.delete_clips(r, _stems(picked), log)
    msg = common.say(log, f"Deleted {len(removed)} clip(s) and their metadata rows.")
    return (msg, *scan(root))


@common.guard
def regenerate(root: str, rows, confirm: bool):
    r = _root(root)
    if r != paths.VOICE_DATASET.resolve():
        raise gr.Error("Only the synthetic dataset can be regenerated: recordings are your own voice and are never re-made by the model.")
    picked = _picked(rows)
    text = ds.read_metadata(r)
    stems = _stems(picked)
    missing = [s for s in stems if not text.get(s)]
    if missing:
        raise gr.Error(f"No text in the metadata for: {', '.join(missing)}. Rebuild the metadata or pick other clips.")
    common.require_confirm(confirm, f"This re-renders {len(stems)} clip(s) and REPLACES the existing wav files.", [x[2] for x in picked])
    cfg = common.resolve_config()
    if cfg is not None:
        common.require_installed(cfg.model)
    log, wavs = common.new_log(), ds.wav_dir(r)
    with common.WORKER_FACTORY(config=cfg) as worker:
        for stem in stems:
            with tempfile.TemporaryDirectory(prefix="voice_regen_", dir=wavs) as tmp:  # temp files are deleted in this step
                raw = Path(tmp) / f"{stem}_raw.wav"
                voice.render_line(text[stem], raw, worker=worker)
                voice.postprocess(raw, wavs / f"{stem}.wav", on_file=log)
    voice.write_provenance(r, on_file=log)
    msg = common.say(log, f"Re-rendered {len(stems)} clip(s) with the same text; the old audio was replaced.")
    return (msg, *scan(root))


@common.guard
def rebuild(root: str):
    r = _root(root)
    log = common.new_log()
    meta, dropped = ds.rebuild_metadata(r, log)
    msg = common.say(log, f"Rebuilt {meta}: dropped {dropped} row(s) whose wav no longer exists. No wav was touched.")
    return (msg, *scan(root))
