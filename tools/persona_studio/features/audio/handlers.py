"""Audio Audition handlers (plan 111/1.13, 111/1.19, 111/1.20): compare Reference (static) against five generated voices."""
from __future__ import annotations

import re
import shutil
import time
import wave
from pathlib import Path

import gradio as gr

from core import distill, voice
from features.distill import handlers as h
from studio.filelog import FileLog

FEATURE = "audio"

STUDIO_ROOT = Path(__file__).resolve().parents[2]
REFERENCE_DIR = STUDIO_ROOT / "reference"
# 111/1.14 the owner's own reference recording (audio of a sample video), git-ignored, played as it is
REFERENCE = REFERENCE_DIR / ("reference_clean.wav" if (REFERENCE_DIR / "reference_clean.wav").is_file() else "reference_speech.wav")
_WORDS = REFERENCE_DIR / "reference_words.txt"
# 111/1.16 the words spoken in the owner's reference recording (local Whisper), so every voice says the same thing
REFERENCE_WORDS = _WORDS.read_text(encoding="utf-8").strip() if _WORDS.is_file() else ""
# 111/1.19 Qwen3-TTS expressive voice invoked via subprocess (mlx-audio is not in the studio venv)
QWEN_MODEL_DIR = STUDIO_ROOT / "models" / "expressive-tts" / "qwen3-tts-1.7b-customvoice-8bit"
QWEN_SCRIPT = "voice/qwen_say.py"
EXPRESSIVE_MISSING = "Not downloaded: see Audio > Models"
FALLBACK_LINE = "Good morning. Let us pick one clear thing to do next."


def first_sentences(text: str, count: int = 3) -> str:
    cleaned = " ".join((text or "").split())
    if not cleaned:
        return ""
    return " ".join(re.split(r"(?<=[.!?])\s+", cleaned)[:count])


REFERENCE_FIRST_THREE = first_sentences(REFERENCE_WORDS, 3)
DEFAULT_LINE = REFERENCE_FIRST_THREE or FALLBACK_LINE


def full_reference_line() -> str:
    return REFERENCE_WORDS or FALLBACK_LINE


PRESETS: tuple[tuple[str, str], ...] = (
    ("Alarm", "Time to wrap up. Stand up, take a breath, and start your next block."),
    ("Encouragement", "You are doing fine. One small step right now is enough."),
    ("Two-sentence reply", "Let us set the big list aside for a minute. Tell me the single thing weighing on you most."),
)

# Hidden defaults for "Your voice model" (111/1.13, 111/1.19, 111/1.20); pitch is chosen on the page
MODEL_INDEX_RATE = 0.5
MODEL_F0_METHOD = "rmvpe"

PREFERRED_PLAIN_VOICES: tuple[str, ...] = ("Alex", "Daniel", "Fred", "Tom")


def root() -> Path:
    return h.root()


def _pick_plain_voice(voices: list[str] | None = None) -> str | None:
    """Choose a preferred male English Mac voice if installed, else the first English Mac voice."""
    found = h.mac_voices() if voices is None else voices
    if not found:
        return None
    for preferred in PREFERRED_PLAIN_VOICES:
        for entry in found:
            if entry.split("  (")[0] == preferred:
                return entry
    for entry in found:
        if "  (" in entry and entry.split("  (", 1)[1].lower().startswith("en"):
            return entry
    return None


def _normalize_pitch(pitch: float | int | str | None) -> int:
    """Convert UI/API pitch input to an integer semitone shift in [-12, 12]."""
    try:
        val = int(round(float(pitch))) if pitch not in (None, "") else 0
    except (TypeError, ValueError):
        val = 0
    return max(-12, min(12, val))


def _wav_duration(path: Path) -> float | None:
    try:
        with wave.open(str(path), "rb") as w:
            rate = w.getframerate()
            return w.getnframes() / rate if rate > 0 else None
    except (wave.Error, OSError, EOFError):
        return None


def _format_duration(path: Path) -> str | None:
    dur = _wav_duration(path)
    return f"{dur:.1f} s of audio" if dur is not None else None


def _format_result(path: Path, elapsed: float) -> str:
    dur = _format_duration(path)
    if dur is not None:
        return f"{dur}, made in {elapsed:.1f} s"
    return f"Audio made in {elapsed:.1f} s"


def _run_reference() -> tuple[str | None, str]:
    if not REFERENCE.is_file():
        return None, "No reference found. Put the sample's audio at `tools/persona_studio/reference/reference_speech.wav`."
    return str(REFERENCE), _format_duration(REFERENCE) or "Reference audio found."


def load_page():
    ref_audio, ref_result = _run_reference()
    choices, default = model_dropdown_choices()
    return ref_audio, ref_result, small_voice_caption(), gr.update(choices=choices, value=default)


def _sanitize(text: str, model_name: str | None = None) -> str:
    msg = str(text or "").strip()
    if model_name:
        msg = re.sub(re.escape(model_name), "your voice model", msg, flags=re.IGNORECASE)
    return msg


def _missing_rvc_base_files(r: Path) -> bool:
    for d in distill.RVC_FILES:
        p = r / d.dest
        if not p.is_file() or p.stat().st_size != d.size:
            return True
    return False


def _append_note(result: str, note: str | None) -> str:
    return f"{result} ({note})" if note else result


def _check_rvc(r: Path, requested: str | None = None) -> tuple[str | None, str | None, str | None]:
    models = distill.names(r, "models")
    if not models:
        return None, "No voice model is added yet. Add one on Distill -> V1 Prepare.", None
    if distill.engine_status(r, "rvc") != "installed":
        return None, "The conversion engine is not set up yet. Set it up on Distill -> V1 Prepare.", None
    if _missing_rvc_base_files(r):
        return None, "The conversion base files are missing. Download them on Distill -> V1 Prepare.", None
    picked = str(requested or "").strip()
    newest = newest_model(r) or models[0]
    if not picked:
        return newest, None, "No voice model was picked; used the newest one."
    if picked not in models:
        return newest, None, "Unknown voice model; used the newest one."
    return picked, None, None


def _newest_folder(base: Path, kind: str) -> tuple[str, float] | None:
    """Return (folder_name, mtime) for the newest folder of kind using stat only (no reading files inside)."""
    best: tuple[int, float, str] | None = None
    for name in distill.names(base, kind):
        try:
            st = (base / kind / name).stat()
        except OSError:
            continue
        key = (st.st_mtime_ns, st.st_mtime, name)
        if best is None or key > best:
            best = key
    if best is None:
        return None
    return best[2], best[1]


def newest_export(r: Path | None = None) -> tuple[str, float] | None:
    """Return (folder_name, mtime) for the newest export folder using stat only (no reading files inside)."""
    return _newest_folder(root() if r is None else r, "export")


def newest_model(r: Path | None = None) -> str | None:
    """Return the folder name for the newest voice model using stat only (no reading files inside)."""
    latest = _newest_folder(root() if r is None else r, "models")
    return latest[0] if latest is not None else None


def model_dropdown_choices(r: Path | None = None) -> tuple[list[str], str | None]:
    """Return (model_names, newest_model_name) using stat only for the default."""
    base = root() if r is None else r
    return distill.names(base, "models"), newest_model(base)


def small_voice_caption() -> str:
    """Caption for the exported Piper voice using the folder's modification time (stat only)."""
    latest = newest_export()
    if latest is None:
        return "Early version of the small on-device voice (no exported voice yet)."
    name, mtime = latest
    when = time.strftime("%Y-%m-%d %H:%M", time.localtime(mtime))
    return f"Early version exported from training run `{name}` on {when}."


def _run_plain(text: str, base: str | None) -> tuple[str | None, str]:
    if not base:
        return None, "No English plain voice was found on this Mac (`say`)."
    folder = root() / "tries" / h.stamp()
    txt, plain = folder / "line.txt", folder / "plain.wav"
    try:
        folder.mkdir(parents=True, exist_ok=True)
        txt.write_text(text + "\n", encoding="utf-8")
        log = FileLog(FEATURE)
        log("create", txt, "the typed line (audition)")
        say_cmd = [
            "say", "-v", base.split("  (")[0],
            "-o", str(plain),
            "--file-format=WAVE", "--data-format=LEI16@22050",
            "-f", str(txt),
        ]
        t0 = time.monotonic()
        proc = h.RUN(say_cmd, {}, str(folder))
        elapsed = time.monotonic() - t0
        if getattr(proc, "returncode", 1) != 0 or not plain.is_file():
            return None, f"Could not make the plain voice on this Mac (exit {getattr(proc, 'returncode', 1)})."
        log("create", plain, "the line read by the plain voice (audition)")
        return str(plain), _format_result(plain, elapsed)
    except (voice.VoiceError, OSError) as exc:
        return None, f"Could not make the plain voice on this Mac: {_sanitize(str(exc))}"


def _run_expressive(text: str) -> tuple[str | None, str]:
    if not QWEN_MODEL_DIR.is_dir():
        return None, EXPRESSIVE_MISSING
    uv = shutil.which("uv")
    if not uv:
        return None, "Could not find `uv` to run the expressive voice."
    folder = root() / "tries" / h.stamp()
    txt, out = folder / "line.txt", folder / "expressive.wav"
    try:
        folder.mkdir(parents=True, exist_ok=True)
        txt.write_text(text + "\n", encoding="utf-8")
        log = FileLog(FEATURE)
        log("create", txt, "the typed line for the expressive voice (audition)")
        # the packages are already cached: try offline first so no internet is needed, then online as a fallback
        base = [uv, "run", "{net}", "--with", "mlx-audio", "python", QWEN_SCRIPT, str(txt.resolve()), str(out.resolve())]
        t0 = time.monotonic()
        proc = h.RUN([a for a in base if a != "{net}"][:2] + ["--offline"] + base[3:], {}, str(STUDIO_ROOT))
        if getattr(proc, "returncode", 1) != 0 or not out.is_file():
            proc = h.RUN([a for a in base if a != "{net}"], {}, str(STUDIO_ROOT))
        elapsed = time.monotonic() - t0
        rc = getattr(proc, "returncode", 1)
        if rc != 0 or not out.is_file():
            tail = _sanitize(voice._text_tail(getattr(proc, "stderr", "") or getattr(proc, "stdout", "")))
            msg = f"Could not make the expressive voice (exit {rc})."
            return None, f"{msg} {tail}" if tail else msg
        log("create", out, "the line read by the expressive voice (audition)")
        return str(out), _format_result(out, elapsed)
    except (voice.VoiceError, OSError) as exc:
        return None, f"Could not make the expressive voice: {_sanitize(str(exc))}"


def _run_model_on_wav(wav_path: Path | None, requested_model: str | None = None, pitch: int = 0) -> tuple[str | None, str]:
    if not QWEN_MODEL_DIR.is_dir():
        return None, EXPRESSIVE_MISSING
    if wav_path is None or not wav_path.is_file():
        return None, "Skipped because the expressive voice was not made."
    model, err, note = _check_rvc(root(), requested_model)
    if err:
        return None, err
    try:
        t0 = time.monotonic()
        out, _ = h.convert_wav(model, wav_path, pitch, MODEL_INDEX_RATE, MODEL_F0_METHOD)
        elapsed = time.monotonic() - t0
        return out, _append_note(_format_result(Path(out), elapsed), note)
    except (gr.Error, voice.VoiceError, OSError) as exc:
        return None, _append_note(f"Could not make your voice model clip on the expressive voice: {_sanitize(str(exc), model)}", note)


def _run_model(text: str, base: str | None, requested_model: str | None = None, pitch: int = 0) -> tuple[str | None, str]:
    model, err, note = _check_rvc(root(), requested_model)
    if err:
        return None, err
    if not base:
        return None, "No English plain voice was found on this Mac for your voice model to re-speak."
    try:
        t0 = time.monotonic()
        _, out, _ = h.say_in_voice(model, text, base, pitch, MODEL_INDEX_RATE, MODEL_F0_METHOD)
        elapsed = time.monotonic() - t0
        return out, _append_note(_format_result(Path(out), elapsed), note)
    except (gr.Error, voice.VoiceError, OSError) as exc:
        return None, _append_note(f"Could not make your voice model clip: {_sanitize(str(exc), model)}", note)


def _run_small(text: str) -> tuple[str | None, str]:
    r = root()
    latest = newest_export(r)
    if latest is None:
        return None, "No exported small voice exists yet. Export one on Distill -> 7 Test and export."
    if distill.engine_status(r, "piper") != "installed":
        return None, "The speech engine is not set up yet. Set it up on Distill -> V1 Prepare."
    export_name, _ = latest
    try:
        t0 = time.monotonic()
        wav, _ = h.say(export_name, text, 1.0, None, None, 0.0)
        elapsed = time.monotonic() - t0
        return wav, _format_result(Path(wav), elapsed)
    except (gr.Error, voice.VoiceError, OSError) as exc:
        return None, f"Could not make the small voice clip: {_sanitize(str(exc))}"


def audition(line: str, model: str | None = None, pitch: float | int | None = 0):
    """Run all five audition sources one after another, yielding after each finishes.

    Returns (plain_audio, expressive_audio, model_expressive_audio, model_plain_audio, small_audio,
             plain_result, expressive_result, model_expressive_result, model_plain_result, small_result).
    """
    text = " ".join((line or "").split())
    if not text:
        yield None, None, None, None, None, "Type a line to say first.", "", "", "", ""
        return

    shift = _normalize_pitch(pitch)
    yield None, None, None, None, None, "making...", "making...", "making...", "making...", "making..."

    base = _pick_plain_voice()
    plain_audio, plain_result = _run_plain(text, base)
    yield plain_audio, None, None, None, None, plain_result, "making...", "making...", "making...", "making..."

    expr_audio, expr_result = _run_expressive(text)
    yield plain_audio, expr_audio, None, None, None, plain_result, expr_result, "making...", "making...", "making..."

    model_expr_audio, model_expr_result = _run_model_on_wav(Path(expr_audio) if expr_audio else None, model, shift)
    yield plain_audio, expr_audio, model_expr_audio, None, None, plain_result, expr_result, model_expr_result, "making...", "making..."

    model_plain_audio, model_plain_result = _run_model(text, base, model, shift)
    yield plain_audio, expr_audio, model_expr_audio, model_plain_audio, None, plain_result, expr_result, model_expr_result, model_plain_result, "making..."

    small_audio, small_result = _run_small(text)
    yield plain_audio, expr_audio, model_expr_audio, model_plain_audio, small_audio, plain_result, expr_result, model_expr_result, model_plain_result, small_result
