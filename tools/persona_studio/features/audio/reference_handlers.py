"""Audio -> Reference handlers (plan 111/1.27): per-step acoustic reference files and measured comparisons."""
from __future__ import annotations

import json
import math
import os
import shutil
import sys
import time
from pathlib import Path

from core import distill, voice
from features.audio import catalogue, handlers as ah, paths as ap, recipes, small_voice_handlers as svh
from features.distill import handlers as h
from studio.filelog import FileLog

FEATURE = "audio"
ANALYZE_SCRIPT = ap.STUDIO_ROOT / "voice" / "reference_analyze.py"
AUTOTUNE_SCRIPT = ap.STUDIO_ROOT / "voice" / "autotune_job.py"

HONESTY_LINE = (
    "These are measurements, not a score of 'how close': your ears decide; "
    "use the numbers to choose which way to move a setting."
)
MISSING_BUILD = "Build the reference files first."
MISSING_OUTPUT = "No output for this step yet: press Play this step on Audition."

BASIS = {
    "step2": {
        "title": "Step 2: Plain voice",
        "decides": "Only the words and a plain baseline reading.",
        "basis": (
            "The plain Mac voice is a baseline and fallback input only. "
            "It does not set the target melody or voice timbre. "
            "Check that the spoken words match the exact reference transcript."
        ),
    },
    "step3": {
        "title": "Step 3: Expressive voice",
        "decides": "How the line is said (pace, pauses, and pitch melody) before voice conversion.",
        "basis": (
            "The expressive voice shapes rhythm, pause share, and melody before your voice model changes the timbre. "
            "Use Expressive speed to move speaking rate closer to the reference, and Expressive style to adjust pauses. "
            "The delivery hum lets you hear melody and rhythm without the speaker's voice."
        ),
    },
    "step4": {
        "title": "Step 4: Voice model",
        "decides": "Timbre and pitch height of your voice model output.",
        "basis": (
            "Pitch: the voice model keeps the input's pitch contour, so set the pitch shift so the output median pitch "
            "matches the reference median pitch. The page computes it for you below. "
            "The timbre noise lets you compare spectral balance without words or melody."
        ),
    },
    "step5": {
        "title": "Step 5: Small voice",
        "decides": "Final speaking pace and pause tightness of the small on-device voice.",
        "basis": (
            "Compare the small voice against the tightened reference (pauses longer than 400 ms shortened to 400 ms). "
            "Adjust Pace (length scale, higher is slower) on Small voice -> Tune and hear to bring speaking rate closer."
        ),
    },
}


# ---- small JSON helpers

def _read_json(path: Path) -> dict:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _write_json(path: Path, obj: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_name(path.name + ".part")
    part.write_text(json.dumps(obj, indent=2) + "\n", encoding="utf-8")
    os.replace(part, path)


def _engine_python() -> Path | None:
    r = h.root()
    if distill.engine_status(r, "rvc") == "installed":
        return distill.venv_python(r, "rvc")
    cand = distill.venv_python(r, "rvc")
    return cand if cand.exists() else None


def _parse_studio_result(stdout: str) -> dict | None:
    for line in reversed((stdout or "").splitlines()):
        if line.startswith("STUDIO-RESULT "):
            try:
                data = json.loads(line[len("STUDIO-RESULT "):])
                return data if isinstance(data, dict) else None
            except ValueError:
                return None
    return None


# ---- build job (background subprocess polled by gr.Timer)

def is_build_running() -> bool:
    state = _read_json(ap.REF_BUILD_STATE_FILE)
    pid = state.get("pid")
    if not pid:
        return False
    try:
        cmd = h.COMMAND_OF(int(pid))
    except (TypeError, ValueError, OSError):
        return False
    return bool(cmd) and str(ANALYZE_SCRIPT) in cmd


def build_status_text() -> str:
    if is_build_running():
        return "Building reference files in the background…"
    metrics = _read_json(ap.REFERENCE_METRICS_FILE)
    if metrics.get("built_at"):
        src = metrics.get("source_wav") or "reference audio"
        return f"Built on {metrics['built_at']} from `{src}`."
    state = _read_json(ap.REF_BUILD_STATE_FILE)
    if state.get("pid") and not is_build_running():
        log_tail = ""
        if ap.REF_BUILD_LOG_FILE.is_file():
            try:
                log_tail = ah._sanitize(voice._text_tail(ap.REF_BUILD_LOG_FILE.read_text(encoding="utf-8", errors="replace")))
            except OSError:
                log_tail = ""
        if log_tail:
            return f"Last build did not finish: {log_tail}"
    return "Not built yet. Click **Build the reference files**."


def start_build() -> str:
    """Spawn voice/reference_analyze.py build in the conversion engine venv (api_name=ui_audio_reference_build)."""
    if is_build_running():
        return "Reference files are already being built in the background."
    py = _engine_python()
    if py is None:
        return "The conversion engine environment is not set up yet. Set it up on Distill -> V1 Prepare."
    if not ah.REFERENCE.is_file():
        return "No reference audio found under `tools/persona_studio/reference/`."
    ap.REFERENCE_STEPS_DIR.mkdir(parents=True, exist_ok=True)
    log = FileLog(FEATURE)
    log("update" if ap.REF_BUILD_LOG_FILE.exists() else "create", ap.REF_BUILD_LOG_FILE, "reference build log")
    cmd = [str(py), str(ANALYZE_SCRIPT), "build", "--ref", str(ah.REFERENCE), "--out", str(ap.REFERENCE_STEPS_DIR)]
    env = {"KMP_DUPLICATE_LIB_OK": "TRUE", "OMP_NUM_THREADS": "1", "PYTHONUNBUFFERED": "1"}
    try:
        pid = h.SPAWN(cmd, env, str(ap.STUDIO_ROOT), ap.REF_BUILD_LOG_FILE)
    except (voice.VoiceError, OSError) as exc:
        return f"Could not start reference build: {ah._sanitize(str(exc))}"
    _write_json(ap.REF_BUILD_STATE_FILE, {"pid": pid, "started_at": time.time()})
    return f"Started building reference files (process id {pid})."


# ---- reading built reference files

def load_reference_files() -> dict:
    words_txt = ap.STEP2_WORDS_FILE.read_text(encoding="utf-8").strip() if ap.STEP2_WORDS_FILE.is_file() else ""
    delivery_json = _read_json(ap.STEP3_DELIVERY_JSON)
    pitch_json = _read_json(ap.STEP4_PITCH_JSON)
    pace_json = _read_json(ap.STEP5_PACE_JSON)
    metrics_json = _read_json(ap.REFERENCE_METRICS_FILE)
    return {
        "metrics": metrics_json,
        "step2_words": words_txt,
        "step3_wav": str(ap.STEP3_DELIVERY_WAV) if ap.STEP3_DELIVERY_WAV.is_file() else None,
        "step3_json": delivery_json,
        "step4_wav": str(ap.STEP4_TIMBRE_WAV) if ap.STEP4_TIMBRE_WAV.is_file() else None,
        "step4_json": pitch_json,
        "step5_wav": str(ap.STEP5_PACE_WAV) if ap.STEP5_PACE_WAV.is_file() else None,
        "step5_json": pace_json,
    }


def _fmt_num(val, suffix: str = "", digits: int = 2) -> str:
    if val is None:
        return "—"
    if isinstance(val, (int, float)):
        return f"{val:.{digits}f}{suffix}"
    return str(val)


def _fmt_pct(val) -> str:
    if val is None:
        return "—"
    return f"{float(val) * 100.0:.1f}%"


def _fmt_diff(ref_v, out_v, suffix: str = "", digits: int = 2, scale: float = 1.0) -> str:
    if ref_v is None or out_v is None:
        return "—"
    diff = (float(out_v) - float(ref_v)) * scale
    return f"{diff:+.{digits}f}{suffix}"


def reference_rows_step3(data: dict) -> list[list[str]]:
    if not data:
        return []
    return [
        ["Speech duration (measured)", _fmt_num(data.get("speech_duration_s"), " s")],
        ["Speaking rate (measured)", _fmt_num(data.get("words_per_sec"), " words/s")],
        ["Pause share (measured)", _fmt_pct(data.get("pause_share"))],
        ["Mean pause length (measured)", _fmt_num(data.get("mean_pause_s"), " s")],
        ["Pitch range 10th-90th (measured)", _fmt_num(data.get("f0_range_st"), " st")],
        ["Pitch variation std (measured)", _fmt_num(data.get("f0_std_st"), " st")],
    ]


def reference_rows_step4(data: dict) -> list[list[str]]:
    if not data:
        return []
    rows = [
        ["Median pitch f0 (measured)", _fmt_num(data.get("median_f0_hz"), " Hz", 1)],
        ["Pitch range 10th-90th (measured)", _fmt_num(data.get("f0_range_st"), " st")],
        ["Loudness RMS (measured)", _fmt_num(data.get("rms_dbfs"), " dBFS", 1)],
    ]
    for band, pct in (data.get("ltas_bands") or {}).items():
        rows.append([f"Spectrum {band} (measured)", _fmt_num(pct, "%", 1)])
    return rows


def reference_rows_step5(data: dict) -> list[list[str]]:
    if not data:
        return []
    return [
        ["Tightened speech duration (measured)", _fmt_num(data.get("speech_duration_s"), " s")],
        ["Tightened speaking rate (measured)", _fmt_num(data.get("words_per_sec"), " words/s")],
        ["Tightened pause share (measured)", _fmt_pct(data.get("pause_share"))],
        ["Tightened mean pause (measured)", _fmt_num(data.get("mean_pause_s"), " s")],
    ]


# ---- latest output lookup & measurement

def _find_latest_audition_wav(step_key: str, fallback_filename: str | None = None) -> tuple[Path | None, int]:
    latest = _read_json(ap.AUDITION_LATEST_FILE)
    entry = latest.get(step_key) if isinstance(latest.get(step_key), dict) else {}
    wav_str = str(entry.get("wav") or "").strip()
    if wav_str and Path(wav_str).is_file():
        return Path(wav_str), int(entry.get("words") or 0)
    if fallback_filename and ap.AUDITION_GENERATED_DIR.is_dir():
        try:
            dirs = sorted(
                (d for d in ap.AUDITION_GENERATED_DIR.iterdir() if d.is_dir() and d.name != "downloads"),
                key=lambda p: p.stat().st_mtime_ns,
                reverse=True,
            )
            for d in dirs:
                cand = d / fallback_filename
                if cand.is_file():
                    line_txt = d / "line.txt"
                    words = len(line_txt.read_text(encoding="utf-8").split()) if line_txt.is_file() else 0
                    return cand, words
        except OSError:
            pass
    if step_key == "step5":
        trials = svh._all_trials_newest_first()
        for t in trials:
            cand = Path(str(t.get("wav") or ""))
            if cand.is_file():
                words = len(ah.DEFAULT_LINE.split())
                return cand, words
    return None, 0


def _run_measure(wav_path: Path, words: int) -> tuple[dict | None, str | None]:
    py = _engine_python()
    if py is None:
        return None, "The conversion engine environment is not set up yet. Set it up on Distill -> V1 Prepare."
    cmd = [str(py), str(ANALYZE_SCRIPT), "measure", str(wav_path)]
    if words > 0:
        cmd += ["--words", str(words)]
    env = {"KMP_DUPLICATE_LIB_OK": "TRUE", "OMP_NUM_THREADS": "1"}
    try:
        proc = h.RUN(cmd, env, str(ap.STUDIO_ROOT))
    except (voice.VoiceError, OSError) as exc:
        return None, f"Could not measure audio: {ah._sanitize(str(exc))}"
    if getattr(proc, "returncode", 1) != 0:
        tail = ah._sanitize(voice._text_tail(getattr(proc, "stderr", "") or getattr(proc, "stdout", "")))
        return None, f"Could not measure audio (exit {getattr(proc, 'returncode', 1)}). {tail}".strip()
    parsed = _parse_studio_result(getattr(proc, "stdout", "") or "")
    if not parsed or not isinstance(parsed.get("metrics"), dict):
        return None, "The analysis script returned no readable measurement."
    return parsed["metrics"], None


def _comparison_rows(ref_m: dict, out_m: dict) -> list[list[str]]:
    rows = [
        ["Speech duration (measured)", _fmt_num(ref_m.get("speech_duration_s"), " s"), _fmt_num(out_m.get("speech_duration_s"), " s"), _fmt_diff(ref_m.get("speech_duration_s"), out_m.get("speech_duration_s"), " s")],
        ["Speaking rate (measured)", _fmt_num(ref_m.get("words_per_sec"), " words/s"), _fmt_num(out_m.get("words_per_sec"), " words/s"), _fmt_diff(ref_m.get("words_per_sec"), out_m.get("words_per_sec"), " words/s")],
        ["Pause share (measured)", _fmt_pct(ref_m.get("pause_share")), _fmt_pct(out_m.get("pause_share")), _fmt_diff(ref_m.get("pause_share"), out_m.get("pause_share"), " pts", 1, 100.0)],
        ["Mean pause (measured)", _fmt_num(ref_m.get("mean_pause_s"), " s"), _fmt_num(out_m.get("mean_pause_s"), " s"), _fmt_diff(ref_m.get("mean_pause_s"), out_m.get("mean_pause_s"), " s")],
        ["Median pitch f0 (measured)", _fmt_num(ref_m.get("median_f0_hz"), " Hz", 1), _fmt_num(out_m.get("median_f0_hz"), " Hz", 1), _fmt_diff(ref_m.get("median_f0_hz"), out_m.get("median_f0_hz"), " Hz", 1)],
        ["Pitch range 10th-90th (measured)", _fmt_num(ref_m.get("f0_range_st"), " st"), _fmt_num(out_m.get("f0_range_st"), " st"), _fmt_diff(ref_m.get("f0_range_st"), out_m.get("f0_range_st"), " st")],
        ["Pitch variation std (measured)", _fmt_num(ref_m.get("f0_std_st"), " st"), _fmt_num(out_m.get("f0_std_st"), " st"), _fmt_diff(ref_m.get("f0_std_st"), out_m.get("f0_std_st"), " st")],
        ["Loudness RMS (measured)", _fmt_num(ref_m.get("rms_dbfs"), " dBFS", 1), _fmt_num(out_m.get("rms_dbfs"), " dBFS", 1), _fmt_diff(ref_m.get("rms_dbfs"), out_m.get("rms_dbfs"), " dB", 1)],
    ]
    ref_bands = ref_m.get("ltas_bands") or {}
    out_bands = out_m.get("ltas_bands") or {}
    for band in ("<300 Hz", "300-1k Hz", "1k-3k Hz", "3k-6k Hz", ">6k Hz"):
        if band in ref_bands or band in out_bands:
            rows.append([
                f"Spectrum {band} (measured)",
                _fmt_num(ref_bands.get(band), "%", 1),
                _fmt_num(out_bands.get(band), "%", 1),
                _fmt_diff(ref_bands.get(band), out_bands.get(band), " pts", 1),
            ])
    return rows


def _active_recipe_info() -> tuple[str | None, dict]:
    names = recipes.list_recipes()
    if not names:
        return None, {}
    return names[0], ah.load_recipe_for_small_voice(names[0])


def measure_step(step_key: str) -> tuple[list[list[str]], str]:
    files = load_reference_files()
    ref_all = files["metrics"].get("reference")
    if not isinstance(ref_all, dict):
        return [], MISSING_BUILD

    if step_key == "step2":
        wav, words = _find_latest_audition_wav("step2", "plain.wav")
        ref_m = ref_all
    elif step_key == "step3":
        wav, words = _find_latest_audition_wav("step3", "expressive.wav")
        ref_m = ref_all
    elif step_key == "step4":
        wav, words = _find_latest_audition_wav("step4", None)
        ref_m = ref_all
    else:
        wav, words = _find_latest_audition_wav("step5", None)
        ref_m = files["metrics"].get("pace_reference") or ref_all

    if wav is None:
        return [], MISSING_OUTPUT

    out_m, err = _run_measure(wav, words)
    if err or out_m is None:
        return [], err or "Could not measure audio."

    rows = _comparison_rows(ref_m, out_m)
    rec_name, rec = _active_recipe_info()

    if step_key == "step2":
        suggestion = "Suggested change: plain voice only gives the words."
    elif step_key == "step3":
        notes: list[str] = []
        ref_rate = ref_m.get("words_per_sec")
        out_rate = out_m.get("words_per_sec")
        if ref_rate and out_rate and ref_rate > 0:
            ratio = float(out_rate) / float(ref_rate)
            cur_speed = float(rec.get("expressive_speed", ah.DEFAULT_EXPRESSIVE_SPEED)) if rec else ah.DEFAULT_EXPRESSIVE_SPEED
            suggested = max(0.6, min(1.4, round(cur_speed / ratio, 2)))
            notes.append(f"speed ratio out_rate/ref_rate = {ratio:.2f} (try Expressive speed = {suggested:.2f}; current = {cur_speed:.2f})")
        else:
            notes.append("pass a line with word count to compute speaking-rate ratio")
        ref_ps = ref_m.get("pause_share")
        out_ps = out_m.get("pause_share")
        if ref_ps is not None and out_ps is not None and abs(float(out_ps) - float(ref_ps)) > 0.05:
            if float(out_ps) < float(ref_ps):
                notes.append("pause share is more than 5 points below reference: ask for longer pauses in Expressive style")
            else:
                notes.append("pause share is more than 5 points above reference: ask for shorter pauses in Expressive style")
        suggestion = "Suggested change: " + "; ".join(notes) + "."
    elif step_key == "step4":
        ref_f0 = ref_m.get("median_f0_hz")
        out_f0 = out_m.get("median_f0_hz")
        if ref_f0 and out_f0 and ref_f0 > 0 and out_f0 > 0:
            shift = int(round(12.0 * math.log2(float(ref_f0) / float(out_f0))))
            if rec_name:
                cur_pitch = int(rec.get("pitch", 0))
                suggestion = (
                    f"Suggested change: pitch shift {shift:+d} semitones "
                    f"(currently {cur_pitch:+d} in recipe `{rec_name}`, so set it to {cur_pitch + shift:+d})."
                )
            else:
                suggestion = f"Suggested change: pitch shift {shift:+d} semitones."
        else:
            suggestion = "Suggested change: could not detect voiced pitch in both files."
    else:
        ref_rate = ref_m.get("words_per_sec")
        out_rate = out_m.get("words_per_sec")
        if ref_rate and out_rate and ref_rate > 0:
            ratio = float(out_rate) / float(ref_rate)
            cur_ls = float(ah.load_small_voice_tune()["length_scale"])
            suggested_ls = max(0.8, min(1.8, round(cur_ls * ratio, 2)))
            suggestion = (
                f"Suggested change: ratio out_rate/ref_rate = {ratio:.2f} "
                f"(currently Pace/length scale {cur_ls:.2f}; try {suggested_ls:.2f} on Small voice -> Tune and hear)."
            )
        else:
            suggestion = "Suggested change: could not compute speaking rate ratio."

    return rows, suggestion


# ---- auto-tune job (111/1.28)

def _active_autotune_dir() -> Path | None:
    active = _read_json(ap.AUTOTUNE_ACTIVE_FILE)
    slug = str(active.get("slug") or "").strip()
    if not slug:
        return None
    d = ap.AUTOTUNE_DIR / slug
    return d if d.is_dir() else None


def is_autotune_running() -> bool:
    job_dir = _active_autotune_dir()
    if job_dir is None:
        return False
    state = _read_json(job_dir / "state.json")
    pid = state.get("pid")
    if not pid:
        return False
    try:
        cmd = h.COMMAND_OF(int(pid))
    except (TypeError, ValueError, OSError):
        return False
    return bool(cmd) and str(job_dir) in cmd


def autotune_status_and_table() -> tuple[str, list[list[str]], str]:
    job_dir = _active_autotune_dir()
    if job_dir is None:
        return "Not run yet.", [], ""
    state = _read_json(job_dir / "state.json")
    report = _read_json(job_dir / "report.json")
    running = is_autotune_running()

    if running:
        status = str(state.get("message") or "Running auto-tune…")
    elif state.get("status") == "done":
        status = str(state.get("message") or "Auto-tune finished.")
    elif state.get("status") == "failed":
        status = str(state.get("message") or "Auto-tune failed.")
    else:
        status = str(state.get("message") or "Not running.")

    rows: list[list[str]] = []
    for item in report.get("rounds") or []:
        if not isinstance(item, dict):
            continue
        r_ratio = item.get("rate_ratio")
        f0_err = item.get("f0_error_st")
        ps = item.get("pause_share")
        rows.append([
            str(item.get("round", "?")),
            _fmt_num(item.get("speed"), "", 2),
            f"{int(item.get('pitch', 0)):+d}",
            _fmt_num(r_ratio, "", 3),
            _fmt_num(f0_err, " st", 2),
            _fmt_pct(ps),
            "✓" if item.get("chosen") else "",
        ])

    saved = str(report.get("recipe_name") or state.get("saved_recipe") or "")
    saved_md = f"**Saved recipe:** `{saved}`" if saved else ""
    return status, rows, saved_md


def start_autotune(
    recipe_name: str | None = "tuned",
    line: str | None = "",
    model: str | None = "",
    expressive_speaker: str | None = "",
    max_rounds: float | int | None = 4,
) -> str:
    """Spawn voice/autotune_job.py in the background (api_name=ui_audio_autotune)."""
    if is_autotune_running():
        return "Auto-tune is already running. Wait for it to finish."

    files = load_reference_files()
    ref_metrics = files["metrics"].get("reference")
    if not isinstance(ref_metrics, dict):
        return MISSING_BUILD

    slug = recipes.slugify(recipe_name or "tuned") or "tuned"
    text = " ".join((line or "").split()) or ah.DEFAULT_LINE
    if not text:
        return "No line available to tune with."

    try:
        rounds_n = max(1, min(8, int(round(float(max_rounds))) if max_rounds not in (None, "") else 4))
    except (TypeError, ValueError):
        rounds_n = 4

    expr_opt = ah.DEFAULT_EXPRESSIVE_MODEL
    opt = catalogue.option_by_id("expressive", expr_opt, ap.STUDIO_ROOT)
    if opt is None or not catalogue.is_option_installed(opt, ap.STUDIO_ROOT):
        return "The expressive voice model is not downloaded yet. Click Download on Audition Step 3."

    uv = shutil.which("uv")
    if not uv:
        return "Could not find `uv` to run the expressive voice."

    py = _engine_python()
    if py is None:
        return "The conversion engine environment is not set up yet. Set it up on Distill -> V1 Prepare."

    r = h.root()
    picked_model, err, _ = ah._check_rvc(r, model)
    if err or not picked_model:
        return err or "No voice model is added yet. Add one on Distill -> V1 Prepare."
    try:
        pth, idx, prov = distill.model_files(r, picked_model)
    except (voice.VoiceError, OSError) as exc:
        return f"Could not read your voice model: {ah._sanitize(str(exc), picked_model)}"

    existing = recipes.load_recipe(slug)
    existing_expr = ((existing or {}).get("stages") or {}).get("expressive", {}).get("settings", {})
    existing_plain = ((existing or {}).get("stages") or {}).get("plain", {}).get("settings", {})
    existing_small = ((existing or {}).get("stages") or {}).get("small_voice", {}).get("option", "none")

    speaker = ah._normalize_speaker(
        (expressive_speaker or "").strip() or existing_expr.get("expressive_voice") or ah.DEFAULT_EXPRESSIVE_VOICE,
        expr_opt,
    )
    style = ah._normalize_style(existing_expr.get("expressive_style") or ah.DEFAULT_EXPRESSIVE_STYLE)
    speed = float(ah.DEFAULT_EXPRESSIVE_SPEED)

    job_dir = ap.AUTOTUNE_DIR / slug
    job_dir.mkdir(parents=True, exist_ok=True)
    spec = {
        "job_dir": str(job_dir),
        "root": str(r),
        "recipe_name": slug,
        "line": text,
        "max_rounds": rounds_n,
        "uv": uv,
        "qwen_script": ah.QWEN_SCRIPT,
        "analyze_script": str(ANALYZE_SCRIPT),
        "rvc_python": str(py),
        "expressive_model": expr_opt,
        "expressive_voice": speaker,
        "expressive_style": style,
        "expressive_speed": speed,
        "model": picked_model,
        "model_pth": str(pth),
        "model_idx": str(idx) if idx else "",
        "model_sha256": str(prov.get("model_sha256") or ""),
        "pitch": 0,
        "index_rate": ah.MODEL_INDEX_RATE,
        "f0_method": ah.MODEL_F0_METHOD,
        "mac_voice": str(existing_plain.get("mac_voice") or ""),
        "small_voice_option": str(existing_small or "none"),
        "reference_metrics": ref_metrics,
    }
    spec_path = job_dir / "spec.json"
    _write_json(spec_path, spec)
    _write_json(ap.AUTOTUNE_ACTIVE_FILE, {"slug": slug, "started_at": time.time()})
    (job_dir / "report.json").unlink(missing_ok=True)

    logfile = job_dir / "autotune.log"
    log = FileLog(FEATURE)
    log("update" if logfile.exists() else "create", logfile, "auto-tune background log")
    cmd = [sys.executable, str(AUTOTUNE_SCRIPT), str(spec_path)]
    try:
        pid = h.SPAWN(cmd, distill.TRAIN_ENV, str(ap.STUDIO_ROOT), logfile)
    except (voice.VoiceError, OSError) as exc:
        return f"Could not start auto-tune: {ah._sanitize(str(exc), picked_model)}"

    _write_json(job_dir / "state.json", {
        "pid": pid,
        "status": "running",
        "recipe_name": slug,
        "round": 0,
        "max_rounds": rounds_n,
        "message": f"Started auto-tune for recipe `{slug}` (process id {pid}, up to {rounds_n} rounds).",
        "error": "",
        "updated_at": time.time(),
    })
    return f"Started auto-tune for recipe `{slug}` (process id {pid}, up to {rounds_n} rounds)."


def refresh_all():
    files = load_reference_files()
    at_status, at_rows, at_saved = autotune_status_and_table()
    return (
        at_status,
        at_rows,
        at_saved,
        build_status_text(),
        files["step2_words"] or MISSING_BUILD,
        files["step3_wav"],
        reference_rows_step3(files["step3_json"]),
        files["step4_wav"],
        reference_rows_step4(files["step4_json"]),
        files["step5_wav"],
        reference_rows_step5(files["step5_json"]),
    )


def poll_build():
    return refresh_all()
