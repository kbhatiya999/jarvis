"""Audio -> Small voice handlers (plan 111/1.21).

One screen to iterate on the small on-device Piper voice:
  1. Lines: saved line list under converted/<DATASET_NAME>/lines.txt
  2. Make the clips: detached background job (Qwen3-TTS batch + your voice model batch)
  3. Train the small voice: reuses distill start_training / stop_training / train_status
  4. Hear it: exports newest checkpoint (existing export), plays cached expressive input,
     small voice output, and Reference side by side, keeping the last 5 trials.

Supports three sizes (Quick / Small / Large) applying to blocks 2 to 4, reusing earlier
clips across sizes and training/exporting each size in its own run folder.

All statuses are computed from disk and live process checks, never stored in UI state.
Never prints the voice model name in user-facing logs or status messages.
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import sys
import time
from pathlib import Path

import gradio as gr

from core import distill, voice
from features.audio import catalogue, handlers as ah, paths as ap
from features.distill import handlers as h
from studio.filelog import FileLog

FEATURE = "audio"

# Dedicated dataset folder under the existing converted/ convention so earlier
# plain-Mac-voice datasets (e.g. coach_en) are never mixed with expressive clips.
DATASET_NAME = "small_voice"
RUN_NAME_PREFIX = "small_voice_run"

# Size presets (easy to change): each size trains and exports in its own folder.
# max_lines=None means use all saved lines.
SIZES: dict[str, dict] = {
    "Quick": {
        "max_lines": 30,
        "epochs": 30,
        "run_name": f"{RUN_NAME_PREFIX}_quick",
        "estimate": "about 10 minutes of clips (estimate, ~18 s per line measured) and a short train (training time unmeasured)",
    },
    "Small": {
        "max_lines": 150,
        "epochs": 100,
        "run_name": f"{RUN_NAME_PREFIX}_small",
        "estimate": "about an hour (estimate: ~18 s per line measured for clips; training time unmeasured)",
    },
    "Large": {
        "max_lines": None,
        "epochs": 200,
        "run_name": f"{RUN_NAME_PREFIX}_large",
        "estimate": "hours (estimate: ~18 s per line measured for clips; training time unmeasured)",
    },
}
SIZE_CHOICES: list[str] = list(SIZES.keys())
DEFAULT_SIZE = "Quick"

# Hidden training defaults (matches Distill -> 6 Train and bruno/voice-train/03_start.bru).
DEFAULT_EPOCHS = SIZES["Large"]["epochs"]
DEFAULT_BATCH = 16
DEFAULT_ACCELERATOR = "mps"

# Hidden fallback expression label (actual values come from reference/audition_settings.json).
JOB_SCRIPT = ah.STUDIO_ROOT / "voice" / "small_voice_job.py"
EST_EXPR_SEC = 10.0
EST_CONV_SEC = 8.0


def root() -> Path:
    return ah.root()


def normalize_size(size: str | None) -> str:
    val = str(size or "").strip()
    if val in SIZES:
        return val
    for name in SIZES:
        if name.lower() == val.lower():
            return name
    return DEFAULT_SIZE


def size_spec(size: str | None) -> dict:
    return SIZES[normalize_size(size)]


def size_run_name(size: str | None) -> str:
    return str(size_spec(size)["run_name"])


def dataset_dir(r: Path | None = None) -> Path:
    return (root() if r is None else r) / "converted" / DATASET_NAME


def run_dir(r: Path | None = None, size: str | None = None) -> Path:
    return (root() if r is None else r) / "train" / size_run_name(size)


def export_dir(r: Path | None = None, size: str | None = None) -> Path:
    return (root() if r is None else r) / "export" / size_run_name(size)


def _lines_file(r: Path | None = None) -> Path:
    return dataset_dir(r) / "lines.txt"


def _job_lines_file(r: Path | None = None) -> Path:
    return dataset_dir(r) / "job_lines.txt"


def _expr_dir(r: Path | None = None) -> Path:
    return dataset_dir(r) / "expressive"


def _expr_manifest(r: Path | None = None) -> Path:
    return _expr_dir(r) / "lines.json"


def _wav_dir(r: Path | None = None) -> Path:
    return dataset_dir(r) / "wavs"


def _job_state_file(r: Path | None = None) -> Path:
    return dataset_dir(r) / "clip_job.json"


def _job_spec_file(r: Path | None = None) -> Path:
    return dataset_dir(r) / "clip_spec.json"


def _job_log_file(r: Path | None = None) -> Path:
    return dataset_dir(r) / "clip_job.log"


def _trials_file(r: Path | None = None, size: str | None = None) -> Path:
    return export_dir(r, size) / "trials.json"


def _preview_cache_dir(r: Path | None = None) -> Path:  # noqa: ARG001
    return ap.SMALL_VOICE_PREVIEW_DIR


def recipe_choices() -> list[str]:
    return ah.recipe_choices()


def default_recipe_name() -> str | None:
    choices = recipe_choices()
    return choices[0] if choices else None


def corpus_choices() -> list[str]:
    from features.audio import rounds
    return rounds.corpus_choices()


def append_corpus_lines(current_text: str | None, corpus_name: str | None, size: str | None = DEFAULT_SIZE) -> tuple[str, str, str]:
    from features.audio import rounds
    if not corpus_name:
        return current_text or "", line_count_text(current_text), size_description(size, current_text)
    added = rounds.load_lines_for_corpora([corpus_name])
    if not added:
        return current_text or "", line_count_text(current_text), size_description(size, current_text)
    existing = parse_lines(current_text)
    merged = "\n".join(existing + added)
    return merged, line_count_text(merged), size_description(size, merged)


# ---- line and size helpers

def parse_lines(text: str | None) -> list[str]:
    rows = [" ".join(line.split()) for line in (text or "").splitlines()]
    return [line for line in rows if line]


def line_count_text(text: str | None) -> str:
    n = len(parse_lines(text))
    if n == 0:
        return f"0 lines. Paste at least {distill.MIN_CLIPS} lines to begin."
    if n < distill.MIN_CLIPS:
        return f"{n:,} {'line' if n == 1 else 'lines'}. Need at least {distill.MIN_CLIPS} to make clips."
    if n < 1000:
        return f"{n:,} lines. About 1,000 is better"
    return f"{n:,} lines. Good length for a small voice."


def saved_lines(r: Path | None = None) -> list[str]:
    p = _lines_file(r)
    if not p.is_file():
        return []
    try:
        return parse_lines(p.read_text(encoding="utf-8"))
    except OSError:
        return []


def size_lines(rows: list[str], size: str | None) -> list[str]:
    cap = size_spec(size)["max_lines"]
    return list(rows) if cap is None else list(rows[: int(cap)])


def size_description(size: str | None, lines_text: str | None = None, r: Path | None = None) -> str:
    label = normalize_size(size)
    spec = SIZES[label]
    cap = spec["max_lines"]
    epochs = int(spec["epochs"])
    available = len(parse_lines(lines_text)) if lines_text is not None else len(saved_lines(r))
    if cap is None:
        lines_part = f"all lines ({available:,} now)" if available > 0 else "all lines"
    elif available > 0 and available < int(cap):
        lines_part = f"first {int(cap):,} lines ({available:,} available now)"
    else:
        lines_part = f"first {int(cap):,} lines"
    return f"**{label}:** {lines_part}, {epochs} training epochs. Estimate: {spec['estimate']}."


def split_sentences(text: str | None) -> list[str]:
    cleaned = " ".join((text or "").split())
    if not cleaned:
        return []
    return [part.strip() for part in re.split(r"(?<=[.!?])\s+", cleaned) if part.strip()]


def reference_sentences() -> list[str]:
    return split_sentences(ah.REFERENCE_WORDS)


MORE_LINES_FILE = Path(__file__).resolve().parents[2] / "voice" / "corpus_coach_en_more.txt"


def default_lines() -> list[str]:
    """Reference words first, then the starter coach lines, then 200+ more original coach lines (111/1.29)."""
    more = parse_lines(MORE_LINES_FILE.read_text(encoding="utf-8")) if MORE_LINES_FILE.is_file() else []
    return reference_sentences() + parse_lines(h.starter_text()) + more


def reference_lines_note() -> str:
    n = len(reference_sentences())
    if n > 0:
        return f"The first {n} lines are the reference words, so you can compare the small voice with the original."
    return "No reference words found yet; using the starter coach lines."


def initial_lines_text(r: Path | None = None) -> str:
    existing = saved_lines(r)
    defaults = default_lines()
    if existing and not (len(existing) < len(defaults) and set(existing) <= set(defaults)):
        return "\n".join(existing)  # the owner's own list; a stale shorter copy of the defaults is replaced by the longer defaults
    return "\n".join(defaults)


def recipe_summary_text(recipe_name: str | None = None, r: Path | None = None) -> str:
    base = root() if r is None else r
    recipe = ah.load_recipe_for_small_voice(recipe_name)
    if not recipe.get("is_saved"):
        return f"**No recipe saved yet:** save one on Audition. (Using defaults: {ah.format_recipe_summary(recipe)})"
    name = recipe.get("name") or recipe_name or "unnamed"
    return f"**Recipe used for the clips: `{name}`** — {ah.format_recipe_summary(recipe)}"


def save_tune(pace: float | None, variation: float | None) -> str:
    try:
        tune = ah.save_small_voice_tune(pace, variation)
    except OSError as exc:
        return f"Could not save tune settings: {ah._sanitize(str(exc))}"
    return f"Saved tune: pace {tune['length_scale']:.2f} · variation {tune['noise_scale']:.3f}"


def _write_lines(r: Path, rows: list[str], log: FileLog) -> Path:
    d = dataset_dir(r)
    d.mkdir(parents=True, exist_ok=True)
    lf = _lines_file(r)
    existed = lf.exists()
    lf.write_text("\n".join(rows) + "\n", encoding="utf-8")
    log("update" if existed else "create", lf, "saved line list for the small voice")
    distill.write_json(d / "text.json", {"lines": rows}, log, "saved line list (json)")
    return lf


def _write_size_metadata(r: Path, rows: list[str], size: str | None) -> int:
    """Write metadata.csv containing exactly the first N lines whose converted wavs exist."""
    d = dataset_dir(r)
    ed = _expr_dir(r)
    d.mkdir(parents=True, exist_ok=True)
    subset = size_lines(rows, size)
    clips = [(f"{i:06d}", ed / f"{i:06d}.wav", text) for i, text in enumerate(subset, 1)]
    return distill.write_metadata(d, clips)


def save_lines(text: str | None, size: str | None = DEFAULT_SIZE) -> tuple[str, str, str, str]:
    """Save the line list to the dataset folder and return (status, count_text, size_desc, summary)."""
    r = root()
    sz = normalize_size(size)
    rows = parse_lines(text)
    if not rows:
        return (
            f"Waiting — paste at least {distill.MIN_CLIPS} lines first.",
            line_count_text(text),
            size_description(sz, text, r),
            summary_line(sz, r),
        )
    if is_clip_job_running(r):
        return (
            "Waiting — stop the running clip job before changing the lines.",
            line_count_text(text),
            size_description(sz, text, r),
            summary_line(sz, r),
        )
    log = FileLog(FEATURE)
    _write_lines(r, rows, log)
    joined = "\n".join(rows)
    return lines_status(r), line_count_text(joined), size_description(sz, joined, r), summary_line(sz, r)


# ---- disk inspection helpers (never store status)

def _read_json(path: Path) -> dict:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _read_json_list(path: Path) -> list:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, list) else []
    except (OSError, ValueError):
        return []


def _count_matching_wavs(folder: Path, total: int | None = None) -> int:
    if not folder.is_dir():
        return 0
    if total is not None:
        count = 0
        for i in range(1, total + 1):
            p = folder / f"{i:06d}.wav"
            try:
                if p.is_file() and p.stat().st_size > 0:
                    count += 1
            except OSError:
                continue
        return count
    count = 0
    try:
        with os.scandir(folder) as it:
            for entry in it:
                try:
                    if entry.name.endswith(".wav") and entry.is_file() and entry.stat().st_size > 0:
                        count += 1
                except OSError:
                    continue
    except OSError:
        return 0
    return count


def _metadata_ready(r: Path) -> bool:
    meta = dataset_dir(r) / "metadata.csv"
    try:
        return meta.is_file() and meta.stat().st_size > 0
    except OSError:
        return False


def _job_state(r: Path | None = None) -> dict:
    return _read_json(_job_state_file(r))


def is_clip_job_running(r: Path | None = None) -> bool:
    base = root() if r is None else r
    pid = _job_state(base).get("pid")
    if not pid:
        return False
    try:
        cmd = h.COMMAND_OF(int(pid))
    except (TypeError, ValueError, OSError):
        return False
    return bool(cmd) and str(dataset_dir(base)) in cmd


def _other_training_running(r: Path, size: str | None = None) -> bool:
    current = run_dir(r, size)
    for kind in ("train", "myvoice"):
        for other in distill.names(r, kind):
            target = r / kind / other
            if target == current:
                continue
            if h.is_running(target):
                return True
    return False


def _epoch_from_checkpoints(r: Path, size: str | None = None) -> int | None:
    rd = run_dir(r, size)
    if not rd.is_dir():
        return None
    best: int | None = None
    for ckpt in distill.checkpoints(rd):
        m = re.search(r"epoch=(\d+)", ckpt.name)
        if m:
            val = int(m.group(1))
            if best is None or val > best:
                best = val
    return best


def _epoch_from_log(r: Path, size: str | None = None) -> int | None:
    logfile = run_dir(r, size) / "train.log"
    if not logfile.is_file():
        return None
    try:
        with logfile.open("rb") as fh:
            fh.seek(max(0, logfile.stat().st_size - 8000))
            tail = fh.read().decode("utf-8", "replace").replace("\r", "\n")
    except OSError:
        return None
    matches = re.findall(r"\bEpoch\s+(\d+)\b", tail)
    return int(matches[-1]) if matches else None


def latest_epoch(r: Path | None = None, size: str | None = None) -> int | None:
    base = root() if r is None else r
    ep = _epoch_from_checkpoints(base, size)
    return ep if ep is not None else _epoch_from_log(base, size)


def _format_eta(seconds: float) -> str:
    if seconds < 60:
        return "less than a minute left"
    mins = max(1, round(seconds / 60))
    if mins < 120:
        return f"about {mins} min left"
    hours = mins // 60
    rem = mins % 60
    if rem == 0:
        return f"about {hours} h left"
    return f"about {hours} h {rem} min left"


def _load_trials_for_size(r: Path, size: str) -> list[dict]:
    items = _read_json_list(_trials_file(r, size))
    out: list[dict] = []
    for x in items:
        if isinstance(x, dict):
            out.append({**x, "size": str(x.get("size") or size)})
    return out


def _all_trials_newest_first(r: Path | None = None) -> list[dict]:
    base = root() if r is None else r
    combined: list[tuple[str, int, dict]] = []
    for sz in SIZE_CHOICES:
        for idx, item in enumerate(_load_trials_for_size(base, sz)):
            when = str(item.get("when") or "")
            combined.append((when, idx, item))
    combined.sort(key=lambda entry: (entry[0], entry[1]), reverse=True)
    return [item for _, _, item in combined]


def trial_rows(r: Path | None = None) -> list[list[str]]:
    """Every export trial across all sizes, newest first, showing Size and Recipe columns."""
    out: list[list[str]] = []
    for item in _all_trials_newest_first(r):
        trial_num = item.get("trial", "?")
        sz_label = str(item.get("size") or "—")
        epoch = item.get("epoch", "—")
        rec = str(item.get("recipe") or "—")
        when = str(item.get("when") or "—")
        ep_label = f"epoch {epoch}" if str(epoch).isdigit() else str(epoch)
        out.append([f"trial {trial_num}", sz_label, ep_label, rec, when])
    return out


def play_selected_trial(evt: gr.SelectData) -> tuple[str | None, str]:
    """Load the wav for the clicked row in the trials table."""
    idx = evt.index[0] if isinstance(evt.index, (tuple, list)) else evt.index
    trials = _all_trials_newest_first(root())
    if not isinstance(idx, int) or idx < 0 or idx >= len(trials):
        return None, "Could not find that trial."
    item = trials[idx]
    trial_num = item.get("trial", "?")
    sz_label = str(item.get("size") or "—")
    epoch = item.get("epoch", "—")
    ep_label = f"epoch {epoch}" if str(epoch).isdigit() else str(epoch)
    when = str(item.get("when") or "—")
    wav = str(item.get("wav") or "")
    if not wav or not Path(wav).is_file():
        return None, f"trial {trial_num} · {sz_label} · {ep_label} · {when} — audio file is missing."
    return wav, f"Playing trial {trial_num} · {sz_label} · {ep_label} · {when}"


def _last_export_when(r: Path, size: str) -> str:
    trials = _load_trials_for_size(r, size)
    if trials:
        when = str(trials[-1].get("when") or "").strip()
        if when:
            return when
    ed = export_dir(r, size)
    if ed.is_dir():
        try:
            return time.strftime("%Y-%m-%d %H:%M", time.localtime(ed.stat().st_mtime))
        except OSError:
            return "not yet"
    return "not yet"


def summary_line(size: str | None = DEFAULT_SIZE, r: Path | None = None) -> str:
    base = root() if r is None else r
    sz = normalize_size(size)
    all_rows = saved_lines(base)
    target_rows = size_lines(all_rows, sz)
    target_n = len(target_rows)
    clips_m = _count_matching_wavs(_wav_dir(base), target_n) if target_n > 0 else 0
    ep = latest_epoch(base, sz)
    trained = f"epoch {ep}" if ep is not None else "not yet"
    last_exp = _last_export_when(base, sz)
    if target_n != len(all_rows):
        lines_label = f"{target_n:,} (of {len(all_rows):,})"
    else:
        lines_label = f"{target_n:,}"
    return f"Size: {sz} · Lines: {lines_label} · Clips: {clips_m:,}/{target_n:,} · Trained: {trained} · Last export: {last_exp}"


# ---- per-block status lines

def lines_status(r: Path | None = None) -> str:
    base = root() if r is None else r
    rows = saved_lines(base)
    n = len(rows)
    if n >= distill.MIN_CLIPS:
        return f"Done — {n:,} lines saved."
    if n > 0:
        return f"Waiting — {n:,} lines saved (need at least {distill.MIN_CLIPS})."
    return "Ready — starter lines are filled in. Edit or paste lines, then save."


def clip_progress_text(r: Path | None = None, size: str | None = DEFAULT_SIZE) -> str:
    base = root() if r is None else r
    sz = normalize_size(size)
    state = _job_state(base)
    all_rows = saved_lines(base)
    target_rows = size_lines(all_rows, sz)
    running = is_clip_job_running(base)

    if running:
        total = int(state.get("total") or len(target_rows))
        job_sz = str(state.get("size") or sz)
        conv_done = _count_matching_wavs(_wav_dir(base), total if total > 0 else None)
        expr_done = _count_matching_wavs(_expr_dir(base), total if total > 0 else None)
        stage = state.get("stage", "starting")
        avg_expr = state.get("avg_expr_sec")
        avg_conv = state.get("avg_conv_sec")
        expr_rate = float(avg_expr) if isinstance(avg_expr, (int, float)) and avg_expr > 0 else EST_EXPR_SEC
        conv_rate = float(avg_conv) if isinstance(avg_conv, (int, float)) and avg_conv > 0 else EST_CONV_SEC
        rem_expr = max(0, total - expr_done)
        rem_conv = max(0, total - conv_done)
        prefix = f"[{job_sz}] "
        if stage == "expressive" or (stage == "starting" and expr_done < total):
            eta = rem_expr * expr_rate + rem_conv * conv_rate
            return f"{prefix}{conv_done:,} of {total:,} clips (making expressive voice: {expr_done:,} of {total:,}), {_format_eta(eta)}"
        if stage == "converting":
            eta = rem_conv * conv_rate
            return f"{prefix}{conv_done:,} of {total:,} clips, {_format_eta(eta)}"
        return f"{prefix}Starting… {conv_done:,} of {total:,} clips"

    total = len(target_rows)
    conv_done = _count_matching_wavs(_wav_dir(base), total) if total > 0 else 0
    if total > 0 and conv_done >= total:
        return f"{conv_done:,} of {total:,} clips done for {sz}."
    status = state.get("status")
    if status == "failed" and str(state.get("size") or sz) == sz:
        err = ah._sanitize(str(state.get("error") or "Unknown error."))
        return f"Stopped with an error ({conv_done:,} of {total:,} clips done): {err}"
    if status == "stopped" and str(state.get("size") or sz) == sz:
        return f"Stopped at {conv_done:,} of {total:,} clips for {sz}. Click Make the clips to resume."
    if conv_done > 0:
        return f"{conv_done:,} of {total:,} clips done for {sz}. Click Make the clips to make the rest."
    return f"No clips made yet for {sz}."


def _clip_prereq_problem(r: Path, recipe_name: str | None = None) -> str | None:
    recipe = ah.load_recipe_for_small_voice(recipe_name)
    expr_opt = str(recipe.get("expressive_option") or "none")
    if expr_opt == "none":
        return "Selected recipe sets Expressive voice to None. Pick an expressive model on Audition."
    opt = catalogue.option_by_id("expressive", expr_opt, ah.STUDIO_ROOT)
    if opt is not None and not catalogue.is_option_installed(opt, ah.STUDIO_ROOT):
        if opt.source:
            return f"Not downloaded: {opt.label}. Click Download on Audition Step 3."
        return f"Expressive model `{expr_opt}` was not found under `models/expressive-tts/`."
    if opt is None and ah.expressive_model_dir(expr_opt) is None:
        return f"Expressive model `{expr_opt}` was not found under `models/expressive-tts/`."
    if not shutil.which("uv"):
        return "Could not find `uv` to run the expressive voice."
    if str(recipe.get("voice_model_option") or "none") == "none":
        return "Selected recipe sets Voice model to None. Turn it on in Audition Step 4."
    _, err, _ = ah._check_rvc(r, recipe.get("model"))
    return err


def clips_status(r: Path | None = None, size: str | None = DEFAULT_SIZE, recipe_name: str | None = None) -> str:
    base = root() if r is None else r
    sz = normalize_size(size)
    if is_clip_job_running(base):
        return f"Running — {clip_progress_text(base, sz)}"
    all_rows = saved_lines(base)
    target_n = len(size_lines(all_rows, sz))
    if target_n < distill.MIN_CLIPS:
        return f"Waiting — save at least {distill.MIN_CLIPS} lines in step 1."
    done = _count_matching_wavs(_wav_dir(base), target_n)
    if done >= target_n:
        return f"Done — {done:,} of {target_n:,} clips ready for {sz}."
    if _other_training_running(base, sz) or h.is_running(run_dir(base, sz)):
        return "Waiting — stop the running training before making clips."
    problem = _clip_prereq_problem(base, recipe_name)
    if problem:
        return f"Waiting — {problem}"
    if done > 0:
        return f"Ready — {done:,} of {target_n:,} clips done for {sz} (click to resume)."
    return f"Ready — {target_n:,} lines ready for {sz}."


def _last_nonempty_line(text: str) -> str:
    lines = [line.strip() for line in (text or "").splitlines() if line.strip()]
    return lines[-1] if lines else ""


def train_block_info(r: Path | None = None, size: str | None = DEFAULT_SIZE) -> tuple[str, str, str, str]:
    """Return (block_status, epoch_text, plain_state, last_log_line) for the chosen size."""
    base = root() if r is None else r
    sz = normalize_size(size)
    rname = size_run_name(sz)
    rd = run_dir(base, sz)
    head_text, tail = h.train_status(rname)
    ep = latest_epoch(base, sz)
    ep_text = f"epoch {ep}" if ep is not None else "not yet"
    running = h.is_running(rd)
    logfile = rd / "train.log"
    last = _last_nonempty_line(tail)
    target_epochs = int(size_spec(sz)["epochs"])

    if running:
        return f"Running ({sz}, target {target_epochs} epochs) — {ep_text}", ep_text, f"{sz} training is running on this Mac.", last

    if is_clip_job_running(base):
        return "Waiting — clips are still being made in step 2.", ep_text, "Blocked until step 2 finishes (or stops).", last

    if _other_training_running(base, sz):
        return "Waiting — another training is running.", ep_text, "Stop the other training before starting this one.", ""

    all_rows = saved_lines(base)
    target_n = len(size_lines(all_rows, sz))
    clips_m = _count_matching_wavs(_wav_dir(base), target_n) if target_n > 0 else 0

    if logfile.is_file():
        first_line = (head_text or "").splitlines()[0].strip() if head_text else ""
        if first_line == "FINISHED":
            return f"Done ({sz}) — trained to {ep_text}.", ep_text, f"{sz} finished. Click Train to train further.", last
        if clips_m >= distill.MIN_CLIPS:
            return f"Ready ({sz}) — {ep_text} saved (click Train to resume to {target_epochs} epochs).", ep_text, "Stopped or interrupted. Click Train to resume.", last
        return f"Waiting — make clips for {sz} in step 2 first.", ep_text, "Stopped.", last

    if clips_m < distill.MIN_CLIPS:
        return f"Waiting — make at least {distill.MIN_CLIPS} clips for {sz} in step 2.", ep_text, "Not started.", ""
    if distill.engine_status(base, "piper") != "installed":
        return "Waiting — speech engine not set up (Distill -> V1 Prepare).", ep_text, "Not started.", ""
    base_ckpt = base / distill.BASE_CKPT
    if not base_ckpt.is_file() or base_ckpt.stat().st_size != distill.PIPER_FILES[0].size:
        return "Waiting — base checkpoint not downloaded (Distill -> 6 Train).", ep_text, "Not started.", ""
    return f"Ready ({sz}) — {clips_m:,} clips ready, {target_epochs} epochs.", ep_text, "Not started.", ""


def hear_status(r: Path | None = None, size: str | None = DEFAULT_SIZE) -> str:
    base = root() if r is None else r
    sz = normalize_size(size)
    rd = run_dir(base, sz)
    if h.is_running(rd):
        return f"Waiting — stop {sz} training in step 3 before exporting."
    ckpts = distill.checkpoints(rd) if rd.is_dir() else []
    if not ckpts:
        return f"Waiting — train the {sz} voice in step 3 first."
    trials = _load_trials_for_size(base, sz)
    if trials:
        last = trials[-1]
        ep = last.get("epoch", "—")
        ep_label = f"epoch {ep}" if str(ep).isdigit() else str(ep)
        when = last.get("when") or "unknown time"
        return f"Done ({sz}) — last export: {when} ({ep_label})."
    return f"Ready ({sz}) — click Hear the small voice now to export and listen."


# ---- Block 2 actions: Make the clips / Stop

def _prepare_resumable_folders(
    r: Path,
    all_rows: list[str],
    target_rows: list[str],
    size: str,
    model: str,
    prov: dict,
    recipe: dict,
    log: FileLog,
) -> tuple[dict, bool, bool]:
    """Compare full saved lines and Audition recipe against disk; never delete clips outside a smaller size prefix."""
    d = dataset_dir(r)
    ed = _expr_dir(r)
    wd = _wav_dir(r)
    ed.mkdir(parents=True, exist_ok=True)
    wd.mkdir(parents=True, exist_ok=True)

    # Clear only indices whose line text changed or fell past the full saved line list.
    old_expr_lines = _read_json_list(_expr_manifest(r))
    for i in range(1, max(len(old_expr_lines), len(all_rows)) + 1):
        unchanged = (
            i <= len(all_rows)
            and i <= len(old_expr_lines)
            and all_rows[i - 1] == old_expr_lines[i - 1]
        )
        if not unchanged:
            (ed / f"{i:06d}.wav").unlink(missing_ok=True)
            (wd / f"{i:06d}.wav").unlink(missing_ok=True)

    cfg = {
        **distill.settings(
            r / "models" / model,
            model,
            prov,
            int(recipe["pitch"]),
            float(recipe["index_rate"]),
            str(recipe["f0_method"]),
        ),
        "source": "expressive lines",
        "recipe": str(recipe.get("name") or ""),
        "expressive_model": str(recipe.get("expressive_model") or ah.DEFAULT_EXPRESSIVE_MODEL),
        "expressive_voice": str(recipe["expressive_voice"]),
        "expressive_style": str(recipe["expressive_style"]),
        "expressive_speed": float(recipe["expressive_speed"]),
        "protect": float(recipe.get("protect", 0.33)),
        "treble_db": float(recipe.get("treble_db", 0.0)),
        "tail_s": float(recipe.get("tail_s", 0.0)),
        "fade_ms": float(recipe.get("fade_ms", 0.0)),
    }
    record = d / "convert.json"
    old_cfg = _read_json(record)
    expr_changed = bool(old_cfg) and (
        old_cfg.get("expressive_model", ah.DEFAULT_EXPRESSIVE_MODEL) != cfg["expressive_model"]
        or old_cfg.get("expressive_voice") != cfg["expressive_voice"]
        or old_cfg.get("expressive_style", ah.DEFAULT_EXPRESSIVE_STYLE) != cfg["expressive_style"]
        or float(old_cfg.get("expressive_speed", ah.DEFAULT_EXPRESSIVE_SPEED)) != cfg["expressive_speed"]
    )
    conv_changed = bool(old_cfg) and (
        old_cfg.get("model") != cfg["model"]
        or old_cfg.get("model_sha256") != cfg["model_sha256"]
        or old_cfg.get("pitch") != cfg["pitch"]
        or old_cfg.get("index_rate") != cfg["index_rate"]
        or old_cfg.get("f0_method") != cfg["f0_method"]
        or float(old_cfg.get("protect", 0.33)) != cfg["protect"]
        or float(old_cfg.get("treble_db", 0.0)) != cfg["treble_db"]
        or float(old_cfg.get("tail_s", 0.0)) != cfg["tail_s"]
        or float(old_cfg.get("fade_ms", 0.0)) != cfg["fade_ms"]
    )
    if expr_changed:
        for p in ed.glob("*.wav"):
            p.unlink(missing_ok=True)
    if expr_changed or conv_changed:
        for p in wd.glob("*.wav"):
            p.unlink(missing_ok=True)
        (d / "metadata.csv").unlink(missing_ok=True)

    _write_lines(r, all_rows, log)
    _expr_manifest(r).write_text(json.dumps(all_rows, indent=2) + "\n", encoding="utf-8")
    _job_lines_file(r).write_text("\n".join(target_rows) + "\n", encoding="utf-8")
    distill.write_json(record, cfg, log, "settings of the small voice dataset")
    distill.write_json(d / "provenance.json", prov, log, "copy of the provenance record")
    _write_size_metadata(r, all_rows, size)
    return cfg, conv_changed, expr_changed


def start_clips(lines_text: str | None, size: str | None, recipe_name: str | None = None):
    """Save lines and start (or resume) the background clip-maker job using the chosen saved recipe."""
    r = root()
    sz = normalize_size(size)
    recipe_md = recipe_summary_text(recipe_name, r)
    if is_clip_job_running(r):
        return (
            lines_status(r),
            line_count_text(lines_text),
            size_description(sz, lines_text, r),
            recipe_md,
            clips_status(r, sz, recipe_name),
            clip_progress_text(r, sz),
            summary_line(sz, r),
        )
    try:
        h.require_no_training()
    except distill.DistillError as exc:
        msg = ah._sanitize(str(exc))
        return lines_status(r), line_count_text(lines_text), size_description(sz, lines_text, r), recipe_md, f"Waiting — {msg}", msg, summary_line(sz, r)

    all_rows = parse_lines(lines_text)
    target_rows = size_lines(all_rows, sz)
    if len(target_rows) < distill.MIN_CLIPS:
        msg = f"Save at least {distill.MIN_CLIPS} lines in step 1 first."
        return lines_status(r), line_count_text(lines_text), size_description(sz, lines_text, r), recipe_md, f"Waiting — {msg}", msg, summary_line(sz, r)

    problem = _clip_prereq_problem(r, recipe_name)
    if problem:
        return (
            lines_status(r),
            line_count_text(lines_text),
            size_description(sz, lines_text, r),
            recipe_md,
            f"Waiting — {problem}",
            problem,
            summary_line(sz, r),
        )
    uv = shutil.which("uv")
    assert uv is not None
    recipe = ah.load_recipe_for_small_voice(recipe_name)
    model, err, _ = ah._check_rvc(r, recipe.get("model"))
    if err or not model:
        msg = err or "No voice model is added yet. Add one on Distill -> V1 Prepare."
        return lines_status(r), line_count_text(lines_text), size_description(sz, lines_text, r), recipe_md, f"Waiting — {msg}", msg, summary_line(sz, r)

    try:
        pth, idx, prov = distill.model_files(r, model)
    except (voice.VoiceError, OSError) as exc:
        msg = ah._sanitize(str(exc), model)
        return lines_status(r), line_count_text(lines_text), size_description(sz, lines_text, r), recipe_md, f"Waiting — {msg}", msg, summary_line(sz, r)

    log = FileLog(FEATURE)
    cfg, conv_changed, expr_changed = _prepare_resumable_folders(r, all_rows, target_rows, sz, model, prov, recipe, log)

    spec = {
        "root": str(r),
        "dataset_dir": str(dataset_dir(r)),
        "lines_file": str(_job_lines_file(r)),
        "lines": target_rows,
        "size": sz,
        "recipe": cfg.get("recipe", ""),
        "model": model,
        "model_pth": str(pth),
        "model_idx": str(idx) if idx else "",
        "cfg": cfg,
        "uv": uv,
        "qwen_script": ah.QWEN_SCRIPT,
        "expressive_model": cfg["expressive_model"],
        "expressive_voice": cfg["expressive_voice"],
        "expressive_style": cfg["expressive_style"],
        "expressive_speed": cfg["expressive_speed"],
        "protect": cfg["protect"],
        "treble_db": cfg["treble_db"],
        "tail_s": cfg["tail_s"],
        "fade_ms": cfg["fade_ms"],
    }
    spec_path = _job_spec_file(r)
    spec_path.write_text(json.dumps(spec, indent=2) + "\n", encoding="utf-8")

    logfile = _job_log_file(r)
    log("update" if logfile.exists() else "create", logfile, "clip maker background log")
    cmd = [sys.executable, str(JOB_SCRIPT), str(spec_path)]
    pid = h.SPAWN(cmd, distill.TRAIN_ENV, str(ah.STUDIO_ROOT), logfile)

    state = {
        "pid": pid,
        "size": sz,
        "status": "running",
        "stage": "starting",
        "total": len(target_rows),
        "expressive_done": _count_matching_wavs(_expr_dir(r), len(target_rows)),
        "converted_done": _count_matching_wavs(_wav_dir(r), len(target_rows)),
        "avg_expr_sec": None,
        "avg_conv_sec": None,
        "started_at": time.time(),
        "updated_at": time.time(),
        "error": "",
    }
    _job_state_file(r).write_text(json.dumps(state, indent=2) + "\n", encoding="utf-8")
    if expr_changed:
        note = " (expressive recipe changed, regenerating clips)"
    elif conv_changed:
        note = " (recipe changed, keeping expressive voice and re-converting)"
    else:
        note = ""
    progress = f"[{sz}] Starting… {state['converted_done']:,} of {len(target_rows):,} clips{note}"
    joined = "\n".join(all_rows)
    return (
        lines_status(r),
        line_count_text(joined),
        size_description(sz, joined, r),
        recipe_md,
        f"Running — {progress}",
        progress,
        summary_line(sz, r),
    )


def stop_clips(size: str | None = DEFAULT_SIZE):
    """Stop the background clip-maker job (keeps every finished clip for resume)."""
    r = root()
    sz = normalize_size(size)
    state = _job_state(r)
    pid = state.get("pid")
    if not is_clip_job_running(r) or not pid:
        return clips_status(r, size=sz), clip_progress_text(r, sz), summary_line(sz, r)
    try:
        h.KILL(int(pid))
    except OSError as exc:
        msg = f"Could not stop the clip job: {ah._sanitize(str(exc))}"
        return clips_status(r, size=sz), msg, summary_line(sz, r)
    total = int(state.get("total") or len(size_lines(saved_lines(r), sz)))
    done = _count_matching_wavs(_wav_dir(r), total if total > 0 else None)
    msg = f"Stopping at {done:,} of {total:,} clips. Finished clips are kept."
    return f"Waiting — {msg}", msg, summary_line(sz, r)


# ---- Block 3 actions: Train / Stop

def start_small_training(size: str | None = DEFAULT_SIZE, recipe_name: str | None = None):
    """Start or resume Piper training for the chosen size in its own run folder."""
    r = root()
    sz = normalize_size(size)
    rname = size_run_name(sz)
    base_epochs = int(size_spec(sz)["epochs"])

    if is_clip_job_running(r):
        msg = "Wait until the clips in step 2 finish being made (or click Stop) before training."
        _, ep_text, _, last = train_block_info(r, sz)
        return f"Waiting — {msg}", ep_text, msg, last, summary_line(sz, r)

    all_rows = saved_lines(r)
    written = _write_size_metadata(r, all_rows, sz) if all_rows else 0
    if written < distill.MIN_CLIPS:
        msg = f"Make at least {distill.MIN_CLIPS} clips for {sz} in step 2 before training (found {written:,})."
        _, ep_text, _, last = train_block_info(r, sz)
        return f"Waiting — {msg}", ep_text, msg, last, summary_line(sz, r)

    cur_epoch = latest_epoch(r, sz)
    if cur_epoch is None or cur_epoch < base_epochs:
        target_epochs = base_epochs
    else:
        target_epochs = cur_epoch + base_epochs

    try:
        h.start_training(DATASET_NAME, rname, target_epochs, DEFAULT_BATCH, DEFAULT_ACCELERATOR)
        used_recipe = str(_read_json(dataset_dir(r) / "convert.json").get("recipe") or recipe_name or "").strip()
        rd = run_dir(r, sz)
        if rd.is_dir() and used_recipe:
            (rd / "recipe.json").write_text(json.dumps({"recipe": used_recipe}, indent=2) + "\n", encoding="utf-8")
    except (gr.Error, voice.VoiceError, OSError) as exc:
        msg = ah._sanitize(str(exc))
        _, ep_text, _, last = train_block_info(r, sz)
        return f"Waiting — {msg}", ep_text, msg, last, summary_line(sz, r)

    status, ep_text, state_line, last = train_block_info(r, sz)
    return status, ep_text, state_line, last, summary_line(sz, r)


def stop_small_training(size: str | None = DEFAULT_SIZE):
    r = root()
    sz = normalize_size(size)
    try:
        msg = h.stop_training(size_run_name(sz))
    except (gr.Error, voice.VoiceError, OSError) as exc:
        msg = ah._sanitize(str(exc))
    status, ep_text, _, last = train_block_info(r, sz)
    return status, ep_text, msg, last, summary_line(sz, r)


# ---- Block 4 actions: Hear it (cached Qwen3-TTS + export newest checkpoint + say + trial history)

def _expressive_preview_cached(text: str, r: Path, recipe_name: str | None = None) -> tuple[str | None, str]:
    recipe = ah.load_recipe_for_small_voice(recipe_name)
    expr_model = str(recipe.get("expressive_model") or ah.DEFAULT_EXPRESSIVE_MODEL)
    expr_voice = str(recipe["expressive_voice"])
    expr_style = str(recipe["expressive_style"])
    expr_speed = float(recipe["expressive_speed"])
    cache_dir = _preview_cache_dir(r)
    raw_key = f"{expr_model}|{expr_voice}|{expr_speed:.2f}|{expr_style}|{text}"
    key = hashlib.sha256(raw_key.encode("utf-8")).hexdigest()[:16]
    cached_wav = cache_dir / f"{key}.wav"
    if cached_wav.is_file() and cached_wav.stat().st_size > 0:
        dur = ah._format_duration(cached_wav)
        return str(cached_wav), f"{dur} (cached)" if dur else "Ready (cached)"

    if ah.expressive_model_dir(expr_model) is None:
        available, _ = ah.expressive_model_choices()
        if not available:
            return None, ah.EXPRESSIVE_MISSING
        return None, f"Expressive model `{expr_model}` was not found under `models/expressive-tts/`."
    uv = shutil.which("uv")
    if not uv:
        return None, "Could not find `uv` to run the expressive voice."

    cache_dir.mkdir(parents=True, exist_ok=True)
    txt = cache_dir / f"{key}.txt"
    part = cache_dir / f"{key}.part.wav"
    try:
        txt.write_text(text + "\n", encoding="utf-8")
        log = FileLog(FEATURE)
        log("create", txt, "line for cached expressive preview")
        extra = ah._qwen_extra_args(expr_voice, expr_style, expr_speed, expr_model)
        base_cmd = [uv, "run", "{net}", "--with", "mlx-audio", "python", ah.QWEN_SCRIPT, str(txt.resolve()), str(part.resolve()), *extra]
        t0 = time.monotonic()
        proc = h.RUN([a for a in base_cmd if a != "{net}"][:2] + ["--offline"] + base_cmd[3:], {}, str(ah.STUDIO_ROOT))
        if getattr(proc, "returncode", 1) != 0 or not part.is_file():
            proc = h.RUN([a for a in base_cmd if a != "{net}"], {}, str(ah.STUDIO_ROOT))
        elapsed = time.monotonic() - t0
        rc = getattr(proc, "returncode", 1)
        if rc != 0 or not part.is_file():
            part.unlink(missing_ok=True)
            tail = ah._sanitize(voice._text_tail(getattr(proc, "stderr", "") or getattr(proc, "stdout", "")))
            msg = f"Could not make the expressive voice (exit {rc})."
            return None, f"{msg} {tail}" if tail else msg
        os.replace(part, cached_wav)
        log("create", cached_wav, "cached expressive input preview")
        return str(cached_wav), ah._format_result(cached_wav, elapsed)
    except (voice.VoiceError, OSError) as exc:
        part.unlink(missing_ok=True)
        return None, f"Could not make the expressive voice: {ah._sanitize(str(exc))}"


def hear_small_voice(
    line: str | None,
    size: str | None = DEFAULT_SIZE,
    pace: float | None = ah.DEFAULT_SMALL_LENGTH_SCALE,
    variation: float | None = ah.DEFAULT_SMALL_NOISE_SCALE,
    recipe_name: str | None = None,
):
    """Save pace/variation, export the chosen size's newest checkpoint, synthesize the line, and compare side by side."""
    r = root()
    sz = normalize_size(size)
    rname = size_run_name(sz)
    ref_audio, _ = ah._run_reference()
    try:
        tune = ah.save_small_voice_tune(pace, variation)
    except OSError:
        tune = ah.load_small_voice_tune()
    length_scale = float(tune["length_scale"])
    noise_scale = float(tune["noise_scale"])
    speed = 1.0 / max(0.5, min(2.0, length_scale))
    noise = None if abs(noise_scale - ah.DEFAULT_SMALL_NOISE_SCALE) < 1e-4 else noise_scale

    text = " ".join((line or "").split())
    if not text:
        return hear_status(r, sz), None, None, ref_audio, "Type a line to hear first.", trial_rows(r), summary_line(sz, r)

    rd = run_dir(r, sz)
    if h.is_running(rd):
        msg = f"Stop {sz} training in step 3 before exporting."
        return f"Waiting — {msg}", None, None, ref_audio, msg, trial_rows(r), summary_line(sz, r)

    ckpts = distill.checkpoints(rd) if rd.is_dir() else []
    if not ckpts:
        msg = f"No {sz} training checkpoint yet. Train the {sz} voice in step 3 first."
        return f"Waiting — {msg}", None, None, ref_audio, msg, trial_rows(r), summary_line(sz, r)

    before_wav, before_note = _expressive_preview_cached(text, r, recipe_name)

    newest_ckpt = ckpts[0]
    ep_match = re.search(r"epoch=(\d+)", newest_ckpt.name)
    cur_ep = latest_epoch(r, sz)
    epoch_val = int(ep_match.group(1)) if ep_match else (cur_ep if cur_ep is not None else "—")
    ep_label = f"epoch {epoch_val}" if isinstance(epoch_val, int) else str(epoch_val)

    try:
        t0 = time.monotonic()
        h.export(rname, str(newest_ckpt))
        after_wav, _ = h.say(rname, text, speed, noise, None, 0.0)
        elapsed = time.monotonic() - t0
    except (gr.Error, voice.VoiceError, OSError) as exc:
        msg = ah._sanitize(str(exc))
        return hear_status(r, sz), before_wav, None, ref_audio, f"Could not export or speak the {sz} voice: {msg}", trial_rows(r), summary_line(sz, r)

    when = time.strftime("%Y-%m-%d %H:%M", time.localtime())
    used_recipe = (
        str(_read_json(rd / "recipe.json").get("recipe") or "")
        or str(_read_json(dataset_dir(r) / "convert.json").get("recipe") or "")
        or str(recipe_name or "")
    )
    trials = _load_trials_for_size(r, sz)
    trial_num = len(trials) + 1
    trials.append({
        "trial": trial_num,
        "size": sz,
        "epoch": epoch_val,
        "recipe": used_recipe,
        "when": when,
        "checkpoint": str(newest_ckpt),
        "wav": str(after_wav),
        "length_scale": length_scale,
        "noise_scale": noise_scale,
    })
    tf = _trials_file(r, sz)
    tf.parent.mkdir(parents=True, exist_ok=True)
    tf.write_text(json.dumps(trials, indent=2) + "\n", encoding="utf-8")

    result = f"trial {trial_num} · {sz} · {ep_label} · {when} (pace {length_scale:.2f}, variation {noise_scale:.3f}, made in {elapsed:.1f} s)"
    if before_wav is None and before_note:
        result = f"{result} — before clip unavailable: {before_note}"
    return hear_status(r, sz), before_wav, after_wav, ref_audio, result, trial_rows(r), summary_line(sz, r)


# ---- timer, size change & page refresh

def on_recipe_change(recipe_name: str | None, size: str | None):
    r = root()
    sz = normalize_size(size)
    return recipe_summary_text(recipe_name, r), clips_status(r, sz, recipe_name)


def on_size_change(size: str | None, lines_text: str | None, recipe_name: str | None = None):
    r = root()
    sz = normalize_size(size)
    t_status, ep_text, t_state, t_last = train_block_info(r, sz)
    return (
        summary_line(sz, r),
        size_description(sz, lines_text, r),
        recipe_summary_text(recipe_name, r),
        clips_status(r, sz, recipe_name),
        clip_progress_text(r, sz),
        t_status,
        ep_text,
        t_state,
        t_last,
        hear_status(r, sz),
        trial_rows(r),
    )


def poll_progress(size: str | None = DEFAULT_SIZE, recipe_name: str | None = None):
    """Called every 3 s by gr.Timer to refresh clip progress, recipe summary, and training status."""
    r = root()
    sz = normalize_size(size)
    c_status = clips_status(r, sz, recipe_name)
    c_prog = clip_progress_text(r, sz)
    t_status, ep_text, t_state, t_last = train_block_info(r, sz)
    return summary_line(sz, r), recipe_summary_text(recipe_name, r), c_status, c_prog, t_status, ep_text, t_state, t_last, hear_status(r, sz)


def refresh_details(size: str | None = DEFAULT_SIZE, lines_text: str | None = None, recipe_name: str | None = None):
    """Refresh all block statuses, recipes list, saved recipe summary, tune values, reference player, and trial history."""
    ah.run_startup_migrations()
    r = root()
    sz = normalize_size(size)
    rec_choices = recipe_choices()
    picked_rec = recipe_name if recipe_name in rec_choices else (rec_choices[0] if rec_choices else None)
    ref_audio, _ = ah._run_reference()
    t_status, ep_text, t_state, t_last = train_block_info(r, sz)
    tune = ah.load_small_voice_tune()
    return (
        lines_status(r),
        size_description(sz, lines_text, r),
        gr.update(choices=rec_choices, value=picked_rec),
        recipe_summary_text(picked_rec, r),
        clips_status(r, sz, picked_rec),
        clip_progress_text(r, sz),
        t_status,
        ep_text,
        t_state,
        t_last,
        hear_status(r, sz),
        ref_audio,
        tune["length_scale"],
        tune["noise_scale"],
        trial_rows(r),
    )


def load_page(size: str | None = DEFAULT_SIZE, lines_text: str | None = None, recipe_name: str | None = None):
    ah.run_startup_migrations()
    r = root()
    sz = normalize_size(size)
    return (summary_line(sz, r), *refresh_details(sz, lines_text, recipe_name))
