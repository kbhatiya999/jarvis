"""Audio Audition handlers (plan 111/1.13): preview the plain voice, your voice model, and the small exported voice side by side."""
from __future__ import annotations

import re
import time
import wave
from pathlib import Path

import gradio as gr

from core import distill, voice
from features.distill import handlers as h
from studio.filelog import FileLog

FEATURE = "audio"

_WORDS = Path(__file__).resolve().parents[2] / "reference" / "reference_words.txt"
# 111/1.16 the words spoken in the owner's reference recording (local Whisper), so every voice says the same thing
REFERENCE_WORDS = _WORDS.read_text().strip() if _WORDS.is_file() else ""
DEFAULT_LINE = REFERENCE_WORDS or "Good morning. Let us pick one clear thing to do next."
PRESETS: tuple[tuple[str, str], ...] = (
    ("Alarm", "Time to wrap up. Stand up, take a breath, and start your next block."),
    ("Encouragement", "You are doing fine. One small step right now is enough."),
    ("Two-sentence reply", "Let us set the big list aside for a minute. Tell me the single thing weighing on you most."),
)

# Hidden defaults for "Your voice model" (111/1.13)
MODEL_PITCH = 0
MODEL_INDEX_RATE = 0.5
MODEL_F0_METHOD = "rmvpe"


def root() -> Path:
    return h.root()


def _pick_plain_voice(voices: list[str] | None = None) -> str | None:
    """Choose Samantha if installed, else the first English Mac voice."""
    found = h.mac_voices() if voices is None else voices
    if not found:
        return None
    for entry in found:
        if entry.split("  (")[0] == "Samantha":
            return entry
    for entry in found:
        if "  (" in entry and entry.split("  (", 1)[1].lower().startswith("en"):
            return entry
    return None


def _wav_duration(path: Path) -> float | None:
    try:
        with wave.open(str(path), "rb") as w:
            rate = w.getframerate()
            return w.getnframes() / rate if rate > 0 else None
    except (wave.Error, OSError, EOFError):
        return None


def _format_result(path: Path, elapsed: float) -> str:
    dur = _wav_duration(path)
    if dur is not None:
        return f"{dur:.1f} s of audio, made in {elapsed:.1f} s"
    return f"Audio made in {elapsed:.1f} s"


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


def newest_export(r: Path | None = None) -> tuple[str, float] | None:
    """Return (folder_name, mtime) for the newest export folder using stat only (no reading files inside)."""
    base = root() if r is None else r
    best: tuple[int, float, str] | None = None
    for name in distill.names(base, "export"):
        try:
            st = (base / "export" / name).stat()
        except OSError:
            continue
        key = (st.st_mtime_ns, st.st_mtime, name)
        if best is None or key > best:
            best = key
    if best is None:
        return None
    return best[2], best[1]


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


def _run_model(text: str, base: str | None) -> tuple[str | None, str]:
    r = root()
    models = distill.names(r, "models")
    if not models:
        return None, "No voice model is added yet. Add one on Distill -> V1 Prepare."
    if distill.engine_status(r, "rvc") != "installed":
        return None, "The conversion engine is not set up yet. Set it up on Distill -> V1 Prepare."
    if _missing_rvc_base_files(r):
        return None, "The conversion base files are missing. Download them on Distill -> V1 Prepare."
    if not base:
        return None, "No English plain voice was found on this Mac for your voice model to re-speak."
    model = models[0]
    try:
        t0 = time.monotonic()
        _, out, _ = h.say_in_voice(model, text, base, MODEL_PITCH, MODEL_INDEX_RATE, MODEL_F0_METHOD)
        elapsed = time.monotonic() - t0
        return out, _format_result(Path(out), elapsed)
    except (gr.Error, voice.VoiceError, OSError) as exc:
        return None, f"Could not make your voice model clip: {_sanitize(str(exc), model)}"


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


def audition(line: str):
    """Generate all three audition clips one after another, yielding after each finishes.

    Returns (plain_audio, model_audio, small_audio, plain_result, model_result, small_result).
    """
    text = " ".join((line or "").split())
    if not text:
        yield None, None, None, "Type a line to say first.", "", ""
        return

    yield None, None, None, "making...", "making...", "making..."

    base = _pick_plain_voice()
    plain_audio, plain_result = _run_plain(text, base)
    yield plain_audio, None, None, plain_result, "making...", "making..."

    model_audio, model_result = _run_model(text, base)
    yield plain_audio, model_audio, None, plain_result, model_result, "making..."

    small_audio, small_result = _run_small(text)
    yield plain_audio, model_audio, small_audio, plain_result, model_result, small_result
