"""Audio Audition handlers (plan 111/1.13, 111/1.19, 111/1.20, 111/1.22, 111/1.23): compare Reference (static) against five generated voices."""
from __future__ import annotations

import json
import os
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
# 111/1.22 shared recipe written by Audition and read by Small voice (inside git-ignored reference/)
AUDITION_SETTINGS_FILE = REFERENCE_DIR / "audition_settings.json"
# 111/1.19, 111/1.23 Qwen3-TTS expressive voice invoked via subprocess (mlx-audio is not in the studio venv)
EXPRESSIVE_MODELS_ROOT = STUDIO_ROOT / "models" / "expressive-tts"
DEFAULT_EXPRESSIVE_MODEL = "qwen3-tts-1.7b-customvoice-8bit"
QWEN_MODEL_DIR = EXPRESSIVE_MODELS_ROOT / DEFAULT_EXPRESSIVE_MODEL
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

# Defaults for Audition tweaks (111/1.13, 111/1.19, 111/1.20, 111/1.22, 111/1.23)
MODEL_INDEX_RATE = 0.5
MODEL_F0_METHOD = "rmvpe"
DEFAULT_EXPRESSIVE_VOICE = "Aiden"
DEFAULT_EXPRESSIVE_STYLE = "Speak softly and warmly, at a slow, measured pace, with natural pauses and gentle emphasis."
DEFAULT_EXPRESSIVE_SPEED = 1.0
DEFAULT_SMALL_LENGTH_SCALE = 1.0
DEFAULT_SMALL_NOISE_SCALE = 0.667
FALLBACK_QWEN_SPEAKERS: tuple[str, ...] = ("Aiden", "Ryan")

PREFERRED_PLAIN_VOICES: tuple[str, ...] = ("Alex", "Daniel", "Fred", "Tom")


def root() -> Path:
    return h.root()


def expressive_model_choices() -> tuple[list[str], str]:
    """List subfolder names under models/expressive-tts/ (names only, never reads weights)."""
    names: list[str] = []
    if EXPRESSIVE_MODELS_ROOT.is_dir():
        try:
            with os.scandir(EXPRESSIVE_MODELS_ROOT) as it:
                for entry in it:
                    if not entry.name.startswith(".") and entry.is_dir(follow_symlinks=False):
                        names.append(entry.name)
        except OSError:
            names = []
    names.sort(key=str.lower)
    if DEFAULT_EXPRESSIVE_MODEL in names:
        return names, DEFAULT_EXPRESSIVE_MODEL
    return names, names[0] if names else ""


def _resolve_expressive_model_name(requested: str | None) -> str:
    raw = str(requested or "").strip()
    if raw:
        return raw
    _, default = expressive_model_choices()
    return default or DEFAULT_EXPRESSIVE_MODEL


def expressive_model_dir(requested: str | None = None) -> Path | None:
    """Resolve an expressive model folder name strictly inside models/expressive-tts/."""
    name = _resolve_expressive_model_name(requested)
    if not name or "/" in name or "\\" in name or name in (".", ".."):
        return None
    candidate = EXPRESSIVE_MODELS_ROOT / name
    return candidate if candidate.is_dir() else None


def load_qwen_speakers(expressive_model: str | None = None) -> list[str]:
    """Read built-in speaker names from the selected expressive model's config.json only (models/expressive-tts/)."""
    folder = expressive_model_dir(expressive_model) or QWEN_MODEL_DIR
    cfg = folder / "config.json"
    try:
        data = json.loads(cfg.read_text(encoding="utf-8"))
        spk_id = (data.get("talker_config") or {}).get("spk_id")
        if not isinstance(spk_id, dict) or not spk_id:
            return list(FALLBACK_QWEN_SPEAKERS)
        names = ["_".join(part.capitalize() for part in str(k).split("_")) for k in spk_id.keys() if str(k).strip()]
        if not names:
            return list(FALLBACK_QWEN_SPEAKERS)
        names.sort(key=lambda n: (0 if n == DEFAULT_EXPRESSIVE_VOICE else (1 if n == "Ryan" else 2), n.lower()))
        return names
    except (OSError, ValueError, TypeError):
        return list(FALLBACK_QWEN_SPEAKERS)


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


def _clamp_float(value: float | int | str | None, default: float, lo: float, hi: float) -> float:
    try:
        val = float(value) if value not in (None, "") else float(default)
    except (TypeError, ValueError):
        val = float(default)
    return max(lo, min(hi, val))


def _normalize_f0(method: str | None) -> str:
    val = str(method or "").strip()
    return val if val in distill.F0_METHODS else MODEL_F0_METHOD


def _normalize_speaker(voice_name: str | None, expressive_model: str | None = None) -> str:
    val = str(voice_name or "").strip()
    if not val:
        return DEFAULT_EXPRESSIVE_VOICE
    speakers = load_qwen_speakers(expressive_model)
    for name in speakers:
        if name.lower() == val.lower():
            return name
    return val


def _normalize_style(style: str | None) -> str:
    val = " ".join(str(style or "").splitlines()).strip()
    return val or DEFAULT_EXPRESSIVE_STYLE


def default_audition_settings(r: Path | None = None) -> dict:
    base = root() if r is None else r
    _, default_expr_model = expressive_model_choices()
    latest = newest_export(base)
    return {
        "model": newest_model(base) or "",
        "pitch": 0,
        "index_rate": MODEL_INDEX_RATE,
        "f0_method": MODEL_F0_METHOD,
        "expressive_voice": DEFAULT_EXPRESSIVE_VOICE,
        "expressive_style": DEFAULT_EXPRESSIVE_STYLE,
        "expressive_speed": DEFAULT_EXPRESSIVE_SPEED,
        "small_export": latest[0] if latest else "",
        "expressive_model": default_expr_model or DEFAULT_EXPRESSIVE_MODEL,
    }


def load_audition_settings(r: Path | None = None) -> dict:
    """Load the saved Audition recipe from reference/audition_settings.json, falling back to defaults."""
    base = root() if r is None else r
    defaults = default_audition_settings(base)
    if not AUDITION_SETTINGS_FILE.is_file():
        return defaults
    try:
        raw = json.loads(AUDITION_SETTINGS_FILE.read_text(encoding="utf-8"))
        if not isinstance(raw, dict):
            return defaults
    except (OSError, ValueError):
        return defaults
    model_val = str(raw.get("model") or "").strip() or defaults["model"]
    expr_model = str(raw.get("expressive_model") or "").strip() or defaults["expressive_model"]
    small_exp = str(raw.get("small_export") or "").strip() or defaults["small_export"]
    return {
        "model": model_val,
        "pitch": _normalize_pitch(raw.get("pitch")),
        "index_rate": round(_clamp_float(raw.get("index_rate"), MODEL_INDEX_RATE, 0.0, 1.0), 2),
        "f0_method": _normalize_f0(raw.get("f0_method")),
        "expressive_voice": _normalize_speaker(raw.get("expressive_voice"), expr_model),
        "expressive_style": _normalize_style(raw.get("expressive_style")),
        "expressive_speed": round(_clamp_float(raw.get("expressive_speed"), DEFAULT_EXPRESSIVE_SPEED, 0.7, 1.2), 2),
        "small_export": small_exp,
        "expressive_model": expr_model,
    }


def save_audition_settings(
    model: str | None = None,
    pitch: float | int | str | None = 0,
    index_rate: float | int | str | None = MODEL_INDEX_RATE,
    f0_method: str | None = MODEL_F0_METHOD,
    expressive_voice: str | None = DEFAULT_EXPRESSIVE_VOICE,
    expressive_style: str | None = DEFAULT_EXPRESSIVE_STYLE,
    expressive_speed: float | int | str | None = DEFAULT_EXPRESSIVE_SPEED,
    small_export: str | None = None,
    expressive_model: str | None = None,
) -> dict:
    """Atomically write the shared recipe to reference/audition_settings.json (never logs the model name)."""
    r = root()
    models = distill.names(r, "models")
    picked = str(model or "").strip()
    if not picked or picked not in models:
        picked = newest_model(r) or ""
    expr_model = _resolve_expressive_model_name(expressive_model)
    resolved_export, _ = _resolve_export_name(r, small_export)
    recipe = {
        "model": picked,
        "pitch": _normalize_pitch(pitch),
        "index_rate": round(_clamp_float(index_rate, MODEL_INDEX_RATE, 0.0, 1.0), 2),
        "f0_method": _normalize_f0(f0_method),
        "expressive_voice": _normalize_speaker(expressive_voice, expr_model),
        "expressive_style": _normalize_style(expressive_style),
        "expressive_speed": round(_clamp_float(expressive_speed, DEFAULT_EXPRESSIVE_SPEED, 0.7, 1.2), 2),
        "small_export": resolved_export or "",
        "expressive_model": expr_model,
    }
    AUDITION_SETTINGS_FILE.parent.mkdir(parents=True, exist_ok=True)
    part = AUDITION_SETTINGS_FILE.with_name(AUDITION_SETTINGS_FILE.name + ".part")
    part.write_text(json.dumps(recipe, indent=2) + "\n", encoding="utf-8")
    os.replace(part, AUDITION_SETTINGS_FILE)
    return recipe


def format_recipe_summary(settings: dict) -> str:
    """Plain one-line recipe summary with no voice model folder name."""
    model_label = "your voice model" if settings.get("model") else "your voice model (not set)"
    expr_model = str(settings.get("expressive_model") or DEFAULT_EXPRESSIVE_MODEL)
    return (
        f"{model_label} · pitch {int(settings.get('pitch', 0)):+d} · "
        f"strength {float(settings.get('index_rate', MODEL_INDEX_RATE)):.2f} · "
        f"{settings.get('f0_method', MODEL_F0_METHOD)} · "
        f"{expr_model} · "
        f"{settings.get('expressive_voice', DEFAULT_EXPRESSIVE_VOICE)} · "
        f"speed {float(settings.get('expressive_speed', DEFAULT_EXPRESSIVE_SPEED)):.2f}"
    )


def reset_tweaks():
    """Restore default values for all Audition tweak controls."""
    return (
        MODEL_INDEX_RATE,
        MODEL_F0_METHOD,
        DEFAULT_EXPRESSIVE_VOICE,
        DEFAULT_EXPRESSIVE_STYLE,
        DEFAULT_EXPRESSIVE_SPEED,
        _pick_plain_voice(),
        DEFAULT_SMALL_LENGTH_SCALE,
        DEFAULT_SMALL_NOISE_SCALE,
        "Tweaks reset to defaults.",
    )


def use_for_small_voice(
    model: str | None,
    pitch: float | int | None,
    index_rate: float | None,
    f0_method: str | None,
    expressive_voice: str | None,
    expressive_style: str | None,
    expressive_speed: float | None,
    small_export: str | None = None,
    expressive_model: str | None = None,
) -> str:
    try:
        recipe = save_audition_settings(
            model,
            pitch,
            index_rate,
            f0_method,
            expressive_voice,
            expressive_style,
            expressive_speed,
            small_export=small_export,
            expressive_model=expressive_model,
        )
    except OSError as exc:
        return f"Could not save recipe: {_sanitize(str(exc), model)}"
    return f"Saved for the Small voice: {format_recipe_summary(recipe)}."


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


def _folders_newest_first(base: Path, kind: str) -> list[tuple[str, float]]:
    """Return [(folder_name, mtime), ...] sorted newest first using stat only."""
    items: list[tuple[int, float, str]] = []
    for name in distill.names(base, kind):
        try:
            st = (base / kind / name).stat()
        except OSError:
            continue
        items.append((st.st_mtime_ns, st.st_mtime, name))
    items.sort(reverse=True)
    return [(name, mtime) for _, mtime, name in items]


def _newest_folder(base: Path, kind: str) -> tuple[str, float] | None:
    """Return (folder_name, mtime) for the newest folder of kind using stat only (no reading files inside)."""
    found = _folders_newest_first(base, kind)
    return found[0] if found else None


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


def _export_size_label(name: str) -> str:
    lower = name.lower()
    if lower.endswith("_quick"):
        return "Quick"
    if lower.endswith("_small"):
        return "Small"
    if lower.endswith("_large"):
        return "Large"
    return ""


def _export_epoch(base: Path, name: str) -> int | None:
    prov = base / "export" / name / "provenance.json"
    try:
        data = json.loads(prov.read_text(encoding="utf-8"))
        ckpt = str(data.get("checkpoint") or "")
    except (OSError, ValueError, TypeError):
        return None
    m = re.search(r"epoch=(\d+)", ckpt)
    return int(m.group(1)) if m else None


def _format_export_label(name: str, mtime: float) -> str:
    when = time.strftime("%Y-%m-%d %H:%M", time.localtime(mtime))
    size_label = _export_size_label(name)
    if size_label:
        return f"{name} · {size_label} · exported {when}"
    return f"{name} · exported {when}"


def small_voice_choices(r: Path | None = None) -> tuple[list[tuple[str, str]], str | None]:
    """Return ([(label, run_name), ...], newest_run_name) sorted newest first (stat only)."""
    base = root() if r is None else r
    found = _folders_newest_first(base, "export")
    choices = [(_format_export_label(name, mtime), name) for name, mtime in found]
    default = found[0][0] if found else None
    return choices, default


def _resolve_export_name(r: Path, requested: str | None) -> tuple[str | None, str | None]:
    available = distill.names(r, "export")
    if not available:
        return None, None
    latest = newest_export(r)
    newest_name = latest[0] if latest else available[0]
    raw = str(requested or "").strip()
    if not raw:
        return newest_name, None
    head = raw.split(" · ", 1)[0].strip()
    if head in available:
        return head, None
    return newest_name, "Unknown small voice export; used the newest one."


def small_voice_caption(selected: str | None = None) -> str:
    """Caption for the chosen (or newest) exported Piper voice."""
    r = root()
    name, note = _resolve_export_name(r, selected)
    if name is None:
        return "Early version of the small on-device voice (no exported voice yet)."
    try:
        mtime = (r / "export" / name).stat().st_mtime
        when = time.strftime("%Y-%m-%d %H:%M", time.localtime(mtime))
    except OSError:
        when = "unknown time"
    size_label = _export_size_label(name)
    size_part = f" · {size_label}" if size_label else ""
    ep = _export_epoch(r, name)
    status_part = f"epoch {ep}" if ep is not None else "early version"
    caption = f"Training run `{name}`{size_part} · exported {when} ({status_part})."
    return _append_note(caption, note)


def refresh_lists():
    """Refresh all main dropdowns (Voice model, Small voice export, Expressive model, Mac voice) and caption."""
    model_choices, model_default = model_dropdown_choices()
    small_choices, small_default = small_voice_choices()
    expr_choices, expr_default = expressive_model_choices()
    voices = h.mac_voices()
    mac_default = _pick_plain_voice(voices)
    return (
        gr.update(choices=model_choices, value=model_default),
        gr.update(choices=small_choices, value=small_default),
        small_voice_caption(small_default),
        gr.update(choices=expr_choices, value=expr_default),
        gr.update(choices=voices, value=mac_default),
    )


def load_page():
    ref_audio, ref_result = _run_reference()
    model_upd, small_upd, caption, expr_upd, mac_upd = refresh_lists()
    return ref_audio, ref_result, caption, model_upd, small_upd, expr_upd, mac_upd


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


def _qwen_extra_args(
    expressive_voice: str,
    expressive_style: str,
    expressive_speed: float,
    expressive_model: str | None = None,
) -> list[str]:
    extra: list[str] = []
    model_name = _resolve_expressive_model_name(expressive_model)
    if model_name:
        extra += ["--model", model_name]
    extra += ["--voice", expressive_voice, "--instruct", expressive_style]
    if abs(expressive_speed - 1.0) > 1e-6:
        extra += ["--speed", f"{expressive_speed:.2f}"]
    return extra


def _run_expressive(
    text: str,
    expressive_voice: str = DEFAULT_EXPRESSIVE_VOICE,
    expressive_style: str = DEFAULT_EXPRESSIVE_STYLE,
    expressive_speed: float = DEFAULT_EXPRESSIVE_SPEED,
    expressive_model: str | None = None,
) -> tuple[str | None, str]:
    model_name = _resolve_expressive_model_name(expressive_model)
    folder_model = expressive_model_dir(model_name)
    if folder_model is None:
        available, _ = expressive_model_choices()
        if not available:
            return None, EXPRESSIVE_MISSING
        return None, f"Expressive model `{model_name}` was not found under `models/expressive-tts/`."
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
        extra = _qwen_extra_args(expressive_voice, expressive_style, expressive_speed, model_name)
        # the packages are already cached: try offline first so no internet is needed, then online as a fallback
        base = [uv, "run", "{net}", "--with", "mlx-audio", "python", QWEN_SCRIPT, str(txt.resolve()), str(out.resolve()), *extra]
        t0 = time.monotonic()
        proc = h.RUN([a for a in base if a != "{net}"][:2] + ["--offline"] + base[3:], {}, str(STUDIO_ROOT))
        if getattr(proc, "returncode", 1) != 0 or not out.is_file():
            proc = h.RUN([a for a in base if a != "{net}"], {}, str(STUDIO_ROOT))
        elapsed = time.monotonic() - t0
        rc = getattr(proc, "returncode", 1)
        if rc != 0 or not out.is_file():
            tail = _sanitize(voice._text_tail(getattr(proc, "stderr", "") or getattr(proc, "stdout", "")))
            msg = f"Could not run expressive model `{model_name}` (exit {rc})."
            return None, f"{msg} {tail}" if tail else msg
        log("create", out, "the line read by the expressive voice (audition)")
        return str(out), _format_result(out, elapsed)
    except (voice.VoiceError, OSError) as exc:
        return None, f"Could not run expressive model `{model_name}`: {_sanitize(str(exc))}"


def _run_model_on_wav(
    wav_path: Path | None,
    requested_model: str | None = None,
    pitch: int = 0,
    index_rate: float = MODEL_INDEX_RATE,
    f0_method: str = MODEL_F0_METHOD,
    expressive_model: str | None = None,
) -> tuple[str | None, str]:
    if expressive_model_dir(expressive_model) is None:
        return None, "Skipped because the expressive model is not available."
    if wav_path is None or not wav_path.is_file():
        return None, "Skipped because the expressive voice was not made."
    model, err, note = _check_rvc(root(), requested_model)
    if err:
        return None, err
    try:
        t0 = time.monotonic()
        out, _ = h.convert_wav(model, wav_path, pitch, index_rate, f0_method)
        elapsed = time.monotonic() - t0
        return out, _append_note(_format_result(Path(out), elapsed), note)
    except (gr.Error, voice.VoiceError, OSError) as exc:
        return None, _append_note(f"Could not make your voice model clip on the expressive voice: {_sanitize(str(exc), model)}", note)


def _run_model(
    text: str,
    base: str | None,
    requested_model: str | None = None,
    pitch: int = 0,
    index_rate: float = MODEL_INDEX_RATE,
    f0_method: str = MODEL_F0_METHOD,
) -> tuple[str | None, str]:
    model, err, note = _check_rvc(root(), requested_model)
    if err:
        return None, err
    if not base:
        return None, "No English plain voice was found on this Mac for your voice model to re-speak."
    try:
        t0 = time.monotonic()
        _, out, _ = h.say_in_voice(model, text, base, pitch, index_rate, f0_method)
        elapsed = time.monotonic() - t0
        return out, _append_note(_format_result(Path(out), elapsed), note)
    except (gr.Error, voice.VoiceError, OSError) as exc:
        return None, _append_note(f"Could not make your voice model clip: {_sanitize(str(exc), model)}", note)


def _run_small(
    text: str,
    small_length_scale: float = DEFAULT_SMALL_LENGTH_SCALE,
    small_noise_scale: float = DEFAULT_SMALL_NOISE_SCALE,
    small_voice_export: str | None = None,
) -> tuple[str | None, str]:
    r = root()
    export_name, note = _resolve_export_name(r, small_voice_export)
    if export_name is None:
        return None, "No exported small voice exists yet. Export one on Distill -> 7 Test and export."
    if distill.engine_status(r, "piper") != "installed":
        return None, "The speech engine is not set up yet. Set it up on Distill -> V1 Prepare."
    speed = 1.0 / max(0.5, min(2.0, small_length_scale))
    noise = None if abs(small_noise_scale - DEFAULT_SMALL_NOISE_SCALE) < 1e-4 else small_noise_scale
    try:
        t0 = time.monotonic()
        wav, _ = h.say(export_name, text, speed, noise, None, 0.0)
        elapsed = time.monotonic() - t0
        return wav, _append_note(_format_result(Path(wav), elapsed), note)
    except (gr.Error, voice.VoiceError, OSError) as exc:
        return None, _append_note(f"Could not make the small voice clip: {_sanitize(str(exc))}", note)


def audition(
    line: str,
    model: str | None = None,
    pitch: float | int | None = 0,
    index_rate: float | None = MODEL_INDEX_RATE,
    f0_method: str | None = MODEL_F0_METHOD,
    expressive_voice: str | None = DEFAULT_EXPRESSIVE_VOICE,
    expressive_style: str | None = DEFAULT_EXPRESSIVE_STYLE,
    expressive_speed: float | None = DEFAULT_EXPRESSIVE_SPEED,
    mac_voice: str | None = None,
    small_length_scale: float | None = DEFAULT_SMALL_LENGTH_SCALE,
    small_noise_scale: float | None = DEFAULT_SMALL_NOISE_SCALE,
    small_voice_export: str | None = None,
    expressive_model: str | None = None,
):
    """Run all five audition sources one after another, yielding after each finishes.

    Returns (plain_audio, expressive_audio, model_expressive_audio, model_plain_audio, small_audio,
             plain_result, expressive_result, model_expressive_result, model_plain_result, small_result).
    """
    text = " ".join((line or "").split())
    if not text:
        yield None, None, None, None, None, "Type a line to say first.", "", "", "", ""
        return

    shift = _normalize_pitch(pitch)
    rate = round(_clamp_float(index_rate, MODEL_INDEX_RATE, 0.0, 1.0), 2)
    f0 = _normalize_f0(f0_method)
    expr_model = _resolve_expressive_model_name(expressive_model)
    speaker = _normalize_speaker(expressive_voice, expr_model)
    style = _normalize_style(expressive_style)
    expr_speed = round(_clamp_float(expressive_speed, DEFAULT_EXPRESSIVE_SPEED, 0.7, 1.2), 2)
    length_scale = _clamp_float(small_length_scale, DEFAULT_SMALL_LENGTH_SCALE, 0.8, 1.4)
    noise_scale = _clamp_float(small_noise_scale, DEFAULT_SMALL_NOISE_SCALE, 0.3, 0.9)

    try:
        save_audition_settings(
            model,
            shift,
            rate,
            f0,
            speaker,
            style,
            expr_speed,
            small_export=small_voice_export,
            expressive_model=expr_model,
        )
    except OSError:
        pass

    yield None, None, None, None, None, "making...", "making...", "making...", "making...", "making..."

    available_mac = h.mac_voices()
    picked_mac = str(mac_voice or "").strip()
    base = picked_mac if picked_mac in available_mac else _pick_plain_voice(available_mac)

    plain_audio, plain_result = _run_plain(text, base)
    yield plain_audio, None, None, None, None, plain_result, "making...", "making...", "making...", "making..."

    expr_audio, expr_result = _run_expressive(text, speaker, style, expr_speed, expr_model)
    yield plain_audio, expr_audio, None, None, None, plain_result, expr_result, "making...", "making...", "making..."

    model_expr_audio, model_expr_result = _run_model_on_wav(Path(expr_audio) if expr_audio else None, model, shift, rate, f0, expr_model)
    yield plain_audio, expr_audio, model_expr_audio, None, None, plain_result, expr_result, model_expr_result, "making...", "making..."

    model_plain_audio, model_plain_result = _run_model(text, base, model, shift, rate, f0)
    yield plain_audio, expr_audio, model_expr_audio, model_plain_audio, None, plain_result, expr_result, model_expr_result, model_plain_result, "making..."

    small_audio, small_result = _run_small(text, length_scale, noise_scale, small_voice_export)
    yield plain_audio, expr_audio, model_expr_audio, model_plain_audio, small_audio, plain_result, expr_result, model_expr_result, model_plain_result, small_result
