"""Named small-voice training rounds (plan 111/1.40): tools/persona_studio/rounds/<id>.json.

A round is a saved bundle describing everything that shapes one small voice:
  id, title, note, size, recipe, lines_files, pace, variation, epochs, created_at,
  plus its dataset_name, run_name, and export_name under work/distill/ (READ-ONLY for adopted rounds).

Adopted existing runs (no files moved under tools/persona_studio/work/):
  - round-1 -> export folder small_voice_run_small_v1 (and its tries)
  - round-2 -> run folder small_voice_run_small (currently training; recipe tuned2, pitch +5, tightened clips)

New rounds get their own folder name `small_voice_round_<n>`.
Pure stdlib (no Gradio imports). Never logs or prints a voice model folder name.
"""
from __future__ import annotations

import html as html_lib
import json
import math
import os
import re
import time
from pathlib import Path

from core import distill
from features.audio import paths as ap

VOICE_DIR = ap.STUDIO_ROOT / "voice"

# Available line corpora (reference_words comes from reference/reference_words.txt)
CORPORA: dict[str, Path] = {
    "reference_words": ap.REFERENCE_DIR / "reference_words.txt",
    "corpus_coach_en": VOICE_DIR / "corpus_coach_en.txt",
    "corpus_coach_en_medium": VOICE_DIR / "corpus_coach_en_medium.txt",
}
DEFAULT_CORPORA: list[str] = ["reference_words", "corpus_coach_en"]

# Tolerances for green/red table cells
TOL_PITCH_ST = 1.0
TOL_RATE_PCT = 10.0
TOL_PAUSE_PTS = 3.0
TOL_RANGE_ST = 2.0

# Adopted existing runs (no files moved)
ADOPTED_ROUNDS: dict[str, dict] = {
    "round-1": {
        "id": "round-1",
        "title": "First small voice (v1)",
        "note": "Baseline adopted from existing export folder small_voice_run_small_v1 without moving any files.",
        "size": "Small",
        "recipe": "first",
        "lines_files": ["reference_words", "corpus_coach_en"],
        "pace": 1.0,
        "variation": 0.667,
        "epochs": 100,
        "created_at": "2026-12-22",
        "dataset_name": "small_voice",
        "run_name": "small_voice_run_small_v1",
        "export_name": "small_voice_run_small_v1",
        "adopted": True,
    },
    "round-2": {
        "id": "round-2",
        "title": "Tuned2 (pitch +5, tightened clips)",
        "note": (
            "Adopted from the active training run small_voice_run_small (currently training): "
            "uses recipe tuned2, pitch +5, and tightened clips. Files left in place."
        ),
        "size": "Small",
        "recipe": "tuned2",
        "lines_files": ["reference_words", "corpus_coach_en"],
        "pace": 1.0,
        "variation": 0.667,
        "epochs": 100,
        "created_at": "2026-12-22",
        "dataset_name": "small_voice",
        "run_name": "small_voice_run_small",
        "export_name": "small_voice_run_small",
        "adopted": True,
    },
}


def corpus_choices() -> list[str]:
    return [name for name, path in CORPORA.items() if path.is_file() or name in DEFAULT_CORPORA]


def _split_sentences(text: str) -> list[str]:
    cleaned = " ".join((text or "").split())
    if not cleaned:
        return []
    return [part.strip() for part in re.split(r"(?<=[.!?])\s+", cleaned) if part.strip()]


def load_lines_for_corpora(names: list[str] | None) -> list[str]:
    selected = list(names or DEFAULT_CORPORA)
    rows: list[str] = []
    for name in selected:
        p = CORPORA.get(name)
        if p is None or not p.is_file():
            continue
        try:
            raw = p.read_text(encoding="utf-8")
        except OSError:
            continue
        if name == "reference_words":
            rows.extend(_split_sentences(raw))
        else:
            for line in raw.splitlines():
                cleaned = " ".join(line.split())
                if cleaned:
                    rows.append(cleaned)
    return rows


def ensure_adopted_rounds(rounds_dir: Path = ap.ROUNDS_DIR) -> None:
    """Seed round-1.json and round-2.json once if missing (never overwrites user edits)."""
    rounds_dir.mkdir(parents=True, exist_ok=True)
    for rid, data in ADOPTED_ROUNDS.items():
        target = rounds_dir / f"{rid}.json"
        if not target.is_file():
            save_round(data, rounds_dir)


def _round_sort_key(rid: str) -> tuple[int, int, str]:
    m = re.fullmatch(r"round-(\d+)", rid)
    if m:
        return (0, int(m.group(1)), rid)
    return (1, 0, rid)


def list_rounds(rounds_dir: Path = ap.ROUNDS_DIR) -> list[str]:
    ensure_adopted_rounds(rounds_dir)
    ids: list[str] = []
    try:
        for p in rounds_dir.glob("*.json"):
            if p.is_file() and not p.name.startswith("."):
                ids.append(p.stem)
    except OSError:
        return list(ADOPTED_ROUNDS.keys())
    return sorted(set(ids), key=_round_sort_key)


def next_round_id(rounds_dir: Path = ap.ROUNDS_DIR) -> tuple[str, int]:
    max_n = 0
    for rid in list_rounds(rounds_dir):
        m = re.fullmatch(r"round-(\d+)", rid)
        if m:
            max_n = max(max_n, int(m.group(1)))
    n = max_n + 1
    return f"round-{n}", n


def round_path(round_id: str, rounds_dir: Path = ap.ROUNDS_DIR) -> Path | None:
    rid = str(round_id or "").strip().lower()
    if not re.fullmatch(r"[a-z0-9][a-z0-9_-]{0,60}", rid):
        return None
    return rounds_dir / f"{rid}.json"


def load_round(round_id: str | None, rounds_dir: Path = ap.ROUNDS_DIR) -> dict | None:
    ensure_adopted_rounds(rounds_dir)
    if not round_id:
        return None
    p = round_path(round_id, rounds_dir)
    if p is None or not p.is_file():
        return None
    try:
        data = json.loads(p.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else None
    except (OSError, ValueError):
        return None


def save_round(data: dict, rounds_dir: Path = ap.ROUNDS_DIR) -> str:
    rid = str(data.get("id") or "").strip().lower()
    p = round_path(rid, rounds_dir)
    if p is None:
        raise ValueError("Invalid round id.")
    rounds_dir.mkdir(parents=True, exist_ok=True)
    payload = {**data, "id": rid}
    part = p.with_name(p.name + ".part")
    part.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    os.replace(part, p)
    return rid


def measure_file(round_id: str) -> Path:
    return ap.ROUND_MEASURE_DIR / f"{round_id}.json"


def load_round_measure(round_id: str) -> dict:
    p = measure_file(round_id)
    if not p.is_file():
        return {}
    try:
        data = json.loads(p.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def save_round_measure(round_id: str, obj: dict) -> Path:
    ap.ROUND_MEASURE_DIR.mkdir(parents=True, exist_ok=True)
    p = measure_file(round_id)
    part = p.with_name(p.name + ".part")
    part.write_text(json.dumps({**obj, "measured_at": time.strftime("%Y-%m-%d %H:%M", time.localtime())}, indent=2) + "\n", encoding="utf-8")
    os.replace(part, p)
    return p


def _epoch_from_run(run_dir: Path) -> int | None:
    if not run_dir.is_dir():
        return None
    best: int | None = None
    for ckpt in distill.checkpoints(run_dir):
        m = re.search(r"epoch=(\d+)", ckpt.name)
        if m:
            val = int(m.group(1))
            if best is None or val > best:
                best = val
    if best is not None:
        return best
    logfile = run_dir / "train.log"
    if logfile.is_file():
        try:
            with logfile.open("rb") as fh:
                fh.seek(max(0, logfile.stat().st_size - 8000))
                tail = fh.read().decode("utf-8", "replace").replace("\r", "\n")
            found = re.findall(r"\bEpoch\s+(\d+)\b", tail)
            if found:
                return int(found[-1])
        except OSError:
            pass
    return None


def _count_wavs(folder: Path, limit: int | None = None) -> int:
    if not folder.is_dir():
        return 0
    if limit is not None:
        n = 0
        for i in range(1, limit + 1):
            p = folder / f"{i:06d}.wav"
            try:
                if p.is_file() and p.stat().st_size > 0:
                    n += 1
            except OSError:
                continue
        return n
    try:
        return sum(1 for e in os.scandir(folder) if e.name.endswith(".wav") and e.is_file())
    except OSError:
        return 0


def target_line_count(data: dict) -> int:
    rows = load_lines_for_corpora(data.get("lines_files"))
    sz = str(data.get("size") or "Small").strip().lower()
    if sz == "quick":
        return min(len(rows), 30)
    if sz == "small":
        return min(len(rows), 150)
    return len(rows)


def round_status(data: dict, distill_root: Path, is_training_fn=None) -> dict:
    """Compute round status strictly from disk (READ-ONLY on work/)."""
    rid = str(data.get("id") or "")
    dataset_name = str(data.get("dataset_name") or "small_voice")
    run_name = str(data.get("run_name") or "")
    export_name = str(data.get("export_name") or run_name)

    total = target_line_count(data)
    wavs_dir = distill_root / "converted" / dataset_name / "wavs"
    clips_done = _count_wavs(wavs_dir, total if total > 0 else None)

    run_dir = distill_root / "train" / run_name if run_name else None
    epoch = _epoch_from_run(run_dir) if run_dir is not None else None
    training = bool(is_training_fn(run_dir)) if (is_training_fn and run_dir and run_dir.is_dir()) else False

    export_dir = distill_root / "export" / export_name if export_name else None
    exported = bool(export_dir and (export_dir / f"{export_name}.onnx").is_file())

    meas = load_round_measure(rid)
    measured = bool(meas.get("metrics"))

    parts: list[str] = [f"clips {clips_done}/{total}"]
    if training:
        parts.append(f"training (epoch {epoch})" if epoch is not None else "training")
    elif epoch is not None:
        parts.append(f"epoch {epoch}")
    parts.append("exported" if exported else "not exported")
    if measured:
        parts.append("measured")
    return {
        "clips_done": clips_done,
        "clips_total": total,
        "epoch": epoch,
        "training": training,
        "exported": exported,
        "measured": measured,
        "label": " · ".join(parts),
    }


def _colored_cell(text: str, ok: bool | None) -> str:
    esc = html_lib.escape(text)
    if ok is None:
        return esc
    color = "#16a34a" if ok else "#dc2626"
    return f'<span style="color:{color};font-weight:600">{esc}</span>'


def format_compare_cells(metrics: dict, ref_metrics: dict) -> tuple[str, str, str, str]:
    """Return HTML cells: (median_f0, words_per_sec, pause_share, f0_range) with green/red tolerances."""
    if not metrics:
        return "—", "—", "—", "—"

    # Median pitch (tolerance: 1 st)
    out_f0 = metrics.get("median_f0_hz")
    ref_f0 = ref_metrics.get("median_f0_hz")
    if out_f0 is not None and ref_f0 and out_f0 > 0 and ref_f0 > 0:
        diff_st = 12.0 * math.log2(float(out_f0) / float(ref_f0))
        c_f0 = _colored_cell(f"{float(out_f0):.1f} Hz ({diff_st:+.1f} st)", abs(diff_st) <= TOL_PITCH_ST)
    elif out_f0 is not None:
        c_f0 = html_lib.escape(f"{float(out_f0):.1f} Hz")
    else:
        c_f0 = "—"

    # Speaking rate (tolerance: 10%)
    out_r = metrics.get("words_per_sec")
    ref_r = ref_metrics.get("words_per_sec")
    if out_r is not None and ref_r and ref_r > 0:
        pct = (float(out_r) - float(ref_r)) / float(ref_r) * 100.0
        c_rate = _colored_cell(f"{float(out_r):.2f} ({pct:+.0f}%)", abs(pct) <= TOL_RATE_PCT)
    elif out_r is not None:
        c_rate = html_lib.escape(f"{float(out_r):.2f}")
    else:
        c_rate = "—"

    # Pause share (tolerance: 3 points)
    out_p = metrics.get("pause_share")
    ref_p = ref_metrics.get("pause_share")
    if out_p is not None and ref_p is not None:
        diff_pts = (float(out_p) - float(ref_p)) * 100.0
        c_pause = _colored_cell(f"{float(out_p) * 100:.1f}% ({diff_pts:+.1f} pts)", abs(diff_pts) <= TOL_PAUSE_PTS)
    elif out_p is not None:
        c_pause = html_lib.escape(f"{float(out_p) * 100:.1f}%")
    else:
        c_pause = "—"

    # Pitch range (tolerance: 2 st)
    out_rng = metrics.get("f0_range_st")
    ref_rng = ref_metrics.get("f0_range_st")
    if out_rng is not None and ref_rng is not None:
        diff_rng = float(out_rng) - float(ref_rng)
        c_rng = _colored_cell(f"{float(out_rng):.1f} st ({diff_rng:+.1f} st)", abs(diff_rng) <= TOL_RANGE_ST)
    elif out_rng is not None:
        c_rng = html_lib.escape(f"{float(out_rng):.1f} st")
    else:
        c_rng = "—"

    return c_f0, c_rate, c_pause, c_rng
