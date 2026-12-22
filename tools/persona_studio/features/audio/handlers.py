"""Audio Audition handlers (plan 111/1.25): labelled pipeline stages, curated catalogue, named recipes, in-place downloads."""
from __future__ import annotations

import json
import os
import re
import shutil
import threading
import time
import wave
from pathlib import Path

import gradio as gr

from core import distill, voice
from features.audio import catalogue, paths as ap, recipes
from features.distill import handlers as h
from studio.filelog import FileLog

FEATURE = "audio"

STUDIO_ROOT = ap.STUDIO_ROOT
REFERENCE_DIR = ap.REFERENCE_DIR
# 111/1.14 the owner's own reference recording (audio of a sample video), git-ignored, played as it is
REFERENCE = REFERENCE_DIR / ("reference_clean.wav" if (REFERENCE_DIR / "reference_clean.wav").is_file() else "reference_speech.wav")
_WORDS = REFERENCE_DIR / "reference_words.txt"
# 111/1.16 the words spoken in the owner's reference recording (local Whisper), so every voice says the same thing
REFERENCE_WORDS = _WORDS.read_text(encoding="utf-8").strip() if _WORDS.is_file() else ""
# 111/1.25 file layout paths (nothing here touches tools/persona_studio/work/)
EXPRESSIVE_MODELS_ROOT = ap.EXPRESSIVE_MODELS_ROOT
DEFAULT_EXPRESSIVE_MODEL = catalogue.DEFAULT_EXPRESSIVE_MODEL
QWEN_MODEL_DIR = EXPRESSIVE_MODELS_ROOT / DEFAULT_EXPRESSIVE_MODEL
QWEN_SCRIPT = "voice/qwen_say.py"
FETCH_MODEL_SCRIPT = "voice/fetch_model.py"
SMALL_VOICE_TUNE_FILE = ap.SMALL_VOICE_TUNE_FILE
EXPRESSIVE_MISSING = "Not downloaded: click Download in Step 3."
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

# Defaults for recipe settings & small-voice tune
MODEL_INDEX_RATE = 0.5
MODEL_F0_METHOD = "rmvpe"
DEFAULT_EXPRESSIVE_VOICE = "Aiden"
DEFAULT_EXPRESSIVE_STYLE = "Speak softly and warmly, at a slow, measured pace, with natural pauses and gentle emphasis."
DEFAULT_EXPRESSIVE_SPEED = 1.0
DEFAULT_SMALL_LENGTH_SCALE = 1.0
DEFAULT_SMALL_NOISE_SCALE = 0.667
FALLBACK_QWEN_SPEAKERS: tuple[str, ...] = ("Aiden", "Ryan")

PREFERRED_PLAIN_VOICES: tuple[str, ...] = ("Alex", "Daniel", "Fred", "Tom")

_DOWNLOAD_LOCK = threading.Lock()
_ACTIVE_DOWNLOADS: set[str] = set()


def root() -> Path:
    return h.root()


def run_startup_migrations() -> None:
    """Idempotent one-time migrations: move reference caches into _cache/ and legacy settings into recipes/first.json."""
    ap.migrate_reference_caches()
    recipes.migrate_legacy_settings()


# ---- catalogue / dropdown choices

def plain_stage_choices() -> list[tuple[str, str]]:
    return [(opt.label, opt.id) for opt in catalogue.PLAIN_OPTIONS]


def expressive_stage_choices() -> tuple[list[tuple[str, str]], str]:
    opts = catalogue.expressive_options(STUDIO_ROOT)
    choices = [(opt.label, opt.id) for opt in opts]
    default = DEFAULT_EXPRESSIVE_MODEL if any(o.id == DEFAULT_EXPRESSIVE_MODEL for o in opts) else "none"
    return choices, default


def voice_model_stage_choices() -> list[tuple[str, str]]:
    return [(opt.label, opt.id) for opt in catalogue.VOICE_MODEL_OPTIONS]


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
    if not name or name == "none" or "/" in name or "\\" in name or name in (".", ".."):
        return None
    candidate = EXPRESSIVE_MODELS_ROOT / name
    return candidate if candidate.is_dir() else None


def _normalize_stage_option(stage_id: str, requested: str | None, default: str) -> str:
    raw = str(requested or "").strip()
    if not raw:
        return default
    if raw.lower() == "none":
        return "none"
    opts = catalogue.expressive_options(STUDIO_ROOT) if stage_id == "expressive" else list(catalogue.STAGE_BY_ID[stage_id].options)
    for opt in opts:
        if raw == opt.id or raw.lower() == opt.label.lower():
            return opt.id
    return raw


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


# ---- shared small-voice tune file (owned by Small voice, read by Audition)

def load_small_voice_tune() -> dict:
    defaults = {
        "length_scale": DEFAULT_SMALL_LENGTH_SCALE,
        "noise_scale": DEFAULT_SMALL_NOISE_SCALE,
    }
    if not SMALL_VOICE_TUNE_FILE.is_file():
        return defaults
    try:
        raw = json.loads(SMALL_VOICE_TUNE_FILE.read_text(encoding="utf-8"))
        if not isinstance(raw, dict):
            return defaults
    except (OSError, ValueError):
        return defaults
    return {
        "length_scale": round(_clamp_float(raw.get("length_scale"), DEFAULT_SMALL_LENGTH_SCALE, 0.8, 1.8), 2),
        "noise_scale": round(_clamp_float(raw.get("noise_scale"), DEFAULT_SMALL_NOISE_SCALE, 0.3, 0.9), 3),
    }


def save_small_voice_tune(length_scale: float | int | None, noise_scale: float | int | None) -> dict:
    tune = {
        "length_scale": round(_clamp_float(length_scale, DEFAULT_SMALL_LENGTH_SCALE, 0.8, 1.8), 2),
        "noise_scale": round(_clamp_float(noise_scale, DEFAULT_SMALL_NOISE_SCALE, 0.3, 0.9), 3),
    }
    SMALL_VOICE_TUNE_FILE.parent.mkdir(parents=True, exist_ok=True)
    part = SMALL_VOICE_TUNE_FILE.with_name(SMALL_VOICE_TUNE_FILE.name + ".part")
    part.write_text(json.dumps(tune, indent=2) + "\n", encoding="utf-8")
    os.replace(part, SMALL_VOICE_TUNE_FILE)
    return tune


# ---- in-place downloads (click = owner's approval; Play NEVER downloads silently)

def _download_state_file(opt_id: str) -> Path:
    return ap.DOWNLOAD_STATE_DIR / f"{opt_id}.json"


def _read_download_state(opt_id: str) -> dict:
    p = _download_state_file(opt_id)
    if not p.is_file():
        return {}
    try:
        data = json.loads(p.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _write_download_state(opt_id: str, state: dict) -> None:
    ap.DOWNLOAD_STATE_DIR.mkdir(parents=True, exist_ok=True)
    p = _download_state_file(opt_id)
    part = p.with_name(p.name + ".part")
    payload = {**state, "updated_at": time.time()}
    part.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    os.replace(part, p)


def _folder_bytes(folder: Path) -> int:
    if not folder.is_dir():
        return 0
    return sum(f.stat().st_size for f in folder.rglob("*") if f.is_file())


def _human_bytes(n: int) -> str:
    if n >= 1_000_000_000:
        return f"{n / 1e9:.2f} GB"
    if n >= 1_000_000:
        return f"{n / 1e6:.1f} MB"
    return f"{n:,} bytes"


def _download_worker(opt: catalogue.Option) -> None:
    dest = STUDIO_ROOT / str(opt.folder)
    try:
        dest.mkdir(parents=True, exist_ok=True)
        try:
            from huggingface_hub import snapshot_download  # type: ignore[import-not-found]
        except ImportError:
            snapshot_download = None

        if snapshot_download is not None:
            snapshot_download(opt.source, local_dir=str(dest))
            total = _folder_bytes(dest)
        else:
            uv = shutil.which("uv")
            if not uv:
                raise RuntimeError("Could not find `uv` or `huggingface_hub` to download this model.")
            base_cmd = [uv, "run", "{net}", "--with", "huggingface_hub", "--with", "mlx-audio", "python", FETCH_MODEL_SCRIPT, opt.id]
            proc = h.RUN([a for a in base_cmd if a != "{net}"][:2] + ["--offline"] + base_cmd[3:], {}, str(STUDIO_ROOT))
            if getattr(proc, "returncode", 1) != 0:
                proc = h.RUN([a for a in base_cmd if a != "{net}"], {}, str(STUDIO_ROOT))
            if getattr(proc, "returncode", 1) != 0:
                tail = _sanitize(voice._text_tail(getattr(proc, "stderr", "") or getattr(proc, "stdout", "")))
                raise RuntimeError(tail or f"download exited with {getattr(proc, 'returncode', 1)}")
            total = _folder_bytes(dest)

        expected = opt.download_bytes
        if expected is not None and total != expected:
            _write_download_state(opt.id, {
                "status": "mismatch",
                "bytes": total,
                "expected_bytes": expected,
                "message": f"Downloaded {opt.label}, size mismatch: got {_human_bytes(total)}, expected {_human_bytes(expected)} (nothing deleted).",
            })
        else:
            _write_download_state(opt.id, {
                "status": "done",
                "bytes": total,
                "expected_bytes": expected,
                "message": f"Downloaded {opt.label} ({_human_bytes(total)}).",
            })
    except Exception as exc:  # noqa: BLE001
        _write_download_state(opt.id, {
            "status": "failed",
            "message": f"Download failed for {opt.label}: {_sanitize(str(exc))}",
        })
    finally:
        with _DOWNLOAD_LOCK:
            _ACTIVE_DOWNLOADS.discard(opt.id)


def start_download(expressive_opt: str | None):
    opt = catalogue.option_by_id("expressive", expressive_opt, STUDIO_ROOT)
    if opt is None or not opt.source or not opt.folder:
        return download_box_state(expressive_opt)
    if catalogue.is_option_installed(opt, STUDIO_ROOT):
        return download_box_state(expressive_opt)
    with _DOWNLOAD_LOCK:
        if opt.id in _ACTIVE_DOWNLOADS:
            return download_box_state(expressive_opt)
        _ACTIVE_DOWNLOADS.add(opt.id)
    _write_download_state(opt.id, {"status": "downloading", "message": f"Downloading {opt.label} from `{opt.source}`..."})
    t = threading.Thread(target=_download_worker, args=(opt,), name=f"fetch-{opt.id}", daemon=True)
    t.start()
    return gr.update(visible=True), f"Downloading **{opt.label}** from `{opt.source}`…", gr.update(interactive=False)


def download_box_state(expressive_opt: str | None):
    """Return (group_visible, message_md, button_interactive) for Stage 3's selected option."""
    opt = catalogue.option_by_id("expressive", expressive_opt, STUDIO_ROOT)
    if opt is None or opt.kind == "none":
        return gr.update(visible=False), "", gr.update(interactive=False)

    with _DOWNLOAD_LOCK:
        active = opt.id in _ACTIVE_DOWNLOADS
    state = _read_download_state(opt.id)
    status = state.get("status")

    if active or status == "downloading":
        return gr.update(visible=True), state.get("message") or f"Downloading **{opt.label}**…", gr.update(interactive=False)
    if status == "mismatch":
        return gr.update(visible=True), state.get("message") or "Size mismatch (nothing deleted).", gr.update(interactive=False)
    if status == "failed" and not catalogue.is_option_installed(opt, STUDIO_ROOT):
        return gr.update(visible=True), state.get("message") or "Download failed.", gr.update(interactive=True)
    if opt.source and not catalogue.is_option_installed(opt, STUDIO_ROOT):
        msg = f"Not downloaded: **{opt.label}**, {opt.size_note}, from `{opt.source}`. ({opt.licence})"
        return gr.update(visible=True), msg, gr.update(interactive=True)
    return gr.update(visible=False), "", gr.update(interactive=False)


# ---- stage visibility & named recipes

def plain_stage_ui(plain_opt: str | None):
    return gr.update(visible=(_normalize_stage_option("plain", plain_opt, "mac_say") == "mac_say"))


def expressive_stage_ui(expr_opt: str | None):
    opt_id = _normalize_stage_option("expressive", expr_opt, DEFAULT_EXPRESSIVE_MODEL)
    show_qwen = opt_id == DEFAULT_EXPRESSIVE_MODEL
    dl_vis, dl_msg, dl_btn = download_box_state(opt_id)
    return gr.update(visible=show_qwen), dl_vis, dl_msg, dl_btn


def voice_model_stage_ui(vm_opt: str | None):
    return gr.update(visible=(_normalize_stage_option("voice_model", vm_opt, "rvc") == "rvc"))


def recipe_choices() -> list[str]:
    run_startup_migrations()
    return recipes.list_recipes()


def _current_recipe_payload(
    name: str,
    plain_option: str | None,
    mac_voice: str | None,
    expressive_option: str | None,
    expressive_voice: str | None,
    expressive_style: str | None,
    expressive_speed: float | None,
    voice_model_option: str | None,
    model: str | None,
    pitch: float | int | None,
    index_rate: float | None,
    f0_method: str | None,
    small_voice_option: str | None,
) -> dict:
    p_opt = _normalize_stage_option("plain", plain_option, "mac_say")
    e_opt = _normalize_stage_option("expressive", expressive_option, DEFAULT_EXPRESSIVE_MODEL)
    v_opt = _normalize_stage_option("voice_model", voice_model_option, "rvc")
    s_opt = str(small_voice_option or "none").strip() or "none"
    if s_opt != "none":
        resolved_exp, _ = _resolve_export_name(root(), s_opt)
        s_opt = resolved_exp or "none"
    picked_model = str(model or "").strip()
    return recipes.build_recipe_dict(
        name=name,
        plain_option=p_opt,
        mac_voice=str(mac_voice or "").strip(),
        expressive_option=e_opt,
        expressive_voice=_normalize_speaker(expressive_voice, e_opt),
        expressive_style=_normalize_style(expressive_style),
        expressive_speed=_clamp_float(expressive_speed, DEFAULT_EXPRESSIVE_SPEED, 0.6, 1.4),
        voice_model_option=v_opt,
        model=picked_model,
        pitch=_normalize_pitch(pitch),
        index_rate=_clamp_float(index_rate, MODEL_INDEX_RATE, 0.0, 1.0),
        f0_method=_normalize_f0(f0_method),
        small_voice_option=s_opt,
    )


def recipe_unsaved_note(
    loaded_name: str | None,
    plain_option: str | None,
    mac_voice: str | None,
    expressive_option: str | None,
    expressive_voice: str | None,
    expressive_style: str | None,
    expressive_speed: float | None,
    voice_model_option: str | None,
    model: str | None,
    pitch: float | int | None,
    index_rate: float | None,
    f0_method: str | None,
    small_voice_option: str | None,
) -> str:
    saved = recipes.load_recipe(loaded_name)
    if saved is None:
        return "Not saved yet"
    current = _current_recipe_payload(
        loaded_name or "",
        plain_option, mac_voice,
        expressive_option, expressive_voice, expressive_style, expressive_speed,
        voice_model_option, model, pitch, index_rate, f0_method,
        small_voice_option,
    )
    return "Not saved yet" if recipes.recipes_differ(current, saved) else ""


def format_recipe_summary(settings: dict) -> str:
    """Plain one-line recipe summary with NO voice model folder name."""
    expr_opt = str(settings.get("expressive_option") or settings.get("expressive_model") or "none")
    vm_opt = str(settings.get("voice_model_option") or ("rvc" if settings.get("model") else "none"))
    parts: list[str] = []
    if expr_opt == "none":
        parts.append("Expressive: None")
    elif expr_opt == DEFAULT_EXPRESSIVE_MODEL:
        parts.append(
            f"Expressive: Qwen3-TTS ({settings.get('expressive_voice', DEFAULT_EXPRESSIVE_VOICE)}, "
            f"speed {float(settings.get('expressive_speed', DEFAULT_EXPRESSIVE_SPEED)):.2f})"
        )
    else:
        parts.append(f"Expressive: {expr_opt}")
    if vm_opt == "none":
        parts.append("Voice model: None")
    else:
        model_label = "your voice model" if settings.get("model") else "your voice model (not set)"
        vm_bits = [
            f"pitch {int(settings.get('pitch', 0)):+d}",
            f"strength {float(settings.get('index_rate', MODEL_INDEX_RATE)):.2f}",
            f"{settings.get('f0_method', MODEL_F0_METHOD)}",
        ]
        protect = float(settings.get("protect", 0.33))
        treble_db = float(settings.get("treble_db", 0.0))
        tail_s = float(settings.get("tail_s", 0.0))
        fade_ms = float(settings.get("fade_ms", 0.0))
        if abs(protect - 0.33) >= 1e-4:
            vm_bits.append(f"protect {protect:.2f}")
        if abs(treble_db) >= 1e-4:
            vm_bits.append(f"treble {treble_db:+.1f} dB")
        if tail_s > 0.0:
            vm_bits.append(f"tail {tail_s:.2f} s")
        if fade_ms > 0.0:
            vm_bits.append(f"fade {fade_ms:.0f} ms")
        parts.append(f"{model_label} ({', '.join(vm_bits)})")
    return " · ".join(parts)


def load_recipe_for_small_voice(recipe_name: str | None) -> dict:
    """Return flattened stage 3+4 recipe settings for the Small voice screen (never leaks model name in summary)."""
    run_startup_migrations()
    r = root()
    available = recipes.list_recipes()
    picked = str(recipe_name or "").strip()
    data = recipes.load_recipe(picked) if picked else None
    if data is None and available:
        picked = available[0]
        data = recipes.load_recipe(picked)
    if data is None:
        return {
            "name": "",
            "is_saved": False,
            "expressive_option": DEFAULT_EXPRESSIVE_MODEL,
            "expressive_model": DEFAULT_EXPRESSIVE_MODEL,
            "expressive_voice": DEFAULT_EXPRESSIVE_VOICE,
            "expressive_style": DEFAULT_EXPRESSIVE_STYLE,
            "expressive_speed": DEFAULT_EXPRESSIVE_SPEED,
            "voice_model_option": "rvc",
            "model": newest_model(r) or "",
            "pitch": 0,
            "index_rate": MODEL_INDEX_RATE,
            "f0_method": MODEL_F0_METHOD,
            "protect": 0.33,
            "treble_db": 0.0,
            "tail_s": 0.0,
            "fade_ms": 0.0,
        }
    stages = data.get("stages") or {}
    expr = stages.get("expressive") or {}
    expr_s = expr.get("settings") or {}
    expr_opt = str(expr.get("option") or "none")
    vm = stages.get("voice_model") or {}
    vm_s = vm.get("settings") or {}
    vm_opt = str(vm.get("option") or "none")
    return {
        "name": str(data.get("name") or picked),
        "is_saved": True,
        "expressive_option": expr_opt,
        "expressive_model": "" if expr_opt == "none" else expr_opt,
        "expressive_voice": _normalize_speaker(expr_s.get("expressive_voice"), expr_opt),
        "expressive_style": _normalize_style(expr_s.get("expressive_style")),
        "expressive_speed": round(_clamp_float(expr_s.get("expressive_speed"), DEFAULT_EXPRESSIVE_SPEED, 0.6, 1.4), 2),
        "voice_model_option": vm_opt,
        "model": str(vm_s.get("model") or "").strip() or (newest_model(r) or ""),
        "pitch": _normalize_pitch(vm_s.get("pitch")),
        "index_rate": round(_clamp_float(vm_s.get("index_rate"), MODEL_INDEX_RATE, 0.0, 1.0), 2),
        "f0_method": _normalize_f0(vm_s.get("f0_method")),
        "protect": round(_clamp_float(vm_s.get("protect"), 0.33, 0.0, 0.5), 3),
        "treble_db": round(float(vm_s.get("treble_db") if vm_s.get("treble_db") not in (None, "") else 0.0), 2),
        "tail_s": round(max(0.0, float(vm_s.get("tail_s") if vm_s.get("tail_s") not in (None, "") else 0.0)), 3),
        "fade_ms": round(max(0.0, float(vm_s.get("fade_ms") if vm_s.get("fade_ms") not in (None, "") else 0.0)), 1),
    }


def save_recipe_as(
    name: str | None,
    plain_option: str | None,
    mac_voice: str | None,
    expressive_option: str | None,
    expressive_voice: str | None,
    expressive_style: str | None,
    expressive_speed: float | None,
    voice_model_option: str | None,
    model: str | None,
    pitch: float | int | None,
    index_rate: float | None,
    f0_method: str | None,
    small_voice_option: str | None,
):
    payload = _current_recipe_payload(
        name or "",
        plain_option, mac_voice,
        expressive_option, expressive_voice, expressive_style, expressive_speed,
        voice_model_option, model, pitch, index_rate, f0_method,
        small_voice_option,
    )
    try:
        slug = recipes.save_recipe(name or "", payload)
    except (OSError, ValueError) as exc:
        all_names = recipes.list_recipes()
        return gr.update(choices=all_names), gr.update(), f"Could not save recipe: {_sanitize(str(exc), model)}", "Not saved yet"
    all_names = recipes.list_recipes()
    return gr.update(choices=all_names, value=slug), slug, f"Saved recipe `{slug}`.", ""


def load_recipe_action(name: str | None):
    data = recipes.load_recipe(name)
    if data is None:
        return (
            gr.update(), gr.update(), gr.update(),
            gr.update(), gr.update(), gr.update(), gr.update(),
            gr.update(), gr.update(), gr.update(), gr.update(), gr.update(),
            gr.update(), gr.update(), gr.update(),
            gr.update(), gr.update(), gr.update(), gr.update(),
            gr.update(), gr.update(),
            "Pick a saved recipe first.", "Not saved yet",
        )
    stages = data.get("stages") or {}
    plain = stages.get("plain") or {}
    plain_opt = str(plain.get("option") or "mac_say")
    plain_s = plain.get("settings") or {}
    expr = stages.get("expressive") or {}
    expr_opt = str(expr.get("option") or DEFAULT_EXPRESSIVE_MODEL)
    expr_s = expr.get("settings") or {}
    vm = stages.get("voice_model") or {}
    vm_opt = str(vm.get("option") or "rvc")
    vm_s = vm.get("settings") or {}
    small = stages.get("small_voice") or {}
    small_opt = str(small.get("option") or "none")
    slug = str(data.get("name") or name)
    expr_vis, dl_vis, dl_msg, dl_btn = expressive_stage_ui(expr_opt)
    return (
        plain_opt,
        str(plain_s.get("mac_voice") or _pick_plain_voice() or ""),
        plain_stage_ui(plain_opt),
        expr_opt,
        str(expr_s.get("expressive_voice") or DEFAULT_EXPRESSIVE_VOICE),
        str(expr_s.get("expressive_style") or DEFAULT_EXPRESSIVE_STYLE),
        float(expr_s.get("expressive_speed", DEFAULT_EXPRESSIVE_SPEED)),
        expr_vis, dl_vis, dl_msg, dl_btn,
        vm_opt,
        str(vm_s.get("model") or newest_model() or ""),
        int(vm_s.get("pitch", 0)),
        float(vm_s.get("index_rate", MODEL_INDEX_RATE)),
        str(vm_s.get("f0_method") or MODEL_F0_METHOD),
        voice_model_stage_ui(vm_opt),
        small_opt,
        small_voice_caption(small_opt),
        slug,
        slug,
        f"Loaded recipe `{slug}`.",
        "",
    )


def delete_recipe_action(name: str | None, confirm: bool):
    if not confirm:
        return gr.update(), False, "", "Tick the confirm box to delete the selected recipe.", "Not saved yet"
    removed = recipes.delete_recipe(name)
    all_names = recipes.list_recipes()
    new_val = all_names[0] if all_names else None
    msg = f"Deleted recipe `{name}`." if removed else "No recipe deleted."
    return gr.update(choices=all_names, value=new_val), False, "", msg, "Not saved yet"


# ---- audio helpers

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
    found = _folders_newest_first(base, kind)
    return found[0] if found else None


def newest_export(r: Path | None = None) -> tuple[str, float] | None:
    return _newest_folder(root() if r is None else r, "export")


def newest_model(r: Path | None = None) -> str | None:
    latest = _newest_folder(root() if r is None else r, "models")
    return latest[0] if latest is not None else None


def model_dropdown_choices(r: Path | None = None) -> tuple[list[str], str | None]:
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


def small_voice_choices(r: Path | None = None) -> tuple[list[tuple[str, str]], str]:
    """Return ([(label, id), ...], default_id) with None first and exports newest first (stat only)."""
    base = root() if r is None else r
    found = _folders_newest_first(base, "export")
    choices: list[tuple[str, str]] = [("None", "none")]
    choices.extend((_format_export_label(name, mtime), name) for name, mtime in found)
    default = found[0][0] if found else "none"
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
    if str(selected or "").strip().lower() == "none":
        return "Skipped (None selected)."
    r = root()
    name, note = _resolve_export_name(r, selected)
    if name is None:
        return "No exported small voice yet."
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


def step_references_ui():
    """Return compact per-step reference widget updates (shown only when built)."""
    s2_txt = ap.STEP2_WORDS_FILE.read_text(encoding="utf-8").strip() if ap.STEP2_WORDS_FILE.is_file() else ""
    s3_wav = str(ap.STEP3_DELIVERY_WAV) if ap.STEP3_DELIVERY_WAV.is_file() else None
    s4_wav = str(ap.STEP4_TIMBRE_WAV) if ap.STEP4_TIMBRE_WAV.is_file() else None
    s5_wav = str(ap.STEP5_PACE_WAV) if ap.STEP5_PACE_WAV.is_file() else None
    return (
        gr.update(value=s2_txt, visible=bool(s2_txt)),
        gr.update(value=s3_wav, visible=bool(s3_wav)),
        gr.update(value=s4_wav, visible=bool(s4_wav)),
        gr.update(value=s5_wav, visible=bool(s5_wav)),
    )


def _record_latest_step(step_key: str, wav_path: str | None, line_text: str) -> None:
    if not wav_path:
        return
    p = Path(str(wav_path))
    if not p.is_file():
        return
    ap.AUDITION_GENERATED_DIR.mkdir(parents=True, exist_ok=True)
    current: dict = {}
    if ap.AUDITION_LATEST_FILE.is_file():
        try:
            loaded = json.loads(ap.AUDITION_LATEST_FILE.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                current = loaded
        except (OSError, ValueError):
            current = {}
    current[step_key] = {
        "wav": str(p),
        "words": len((line_text or "").split()),
        "when": time.strftime("%Y-%m-%d %H:%M", time.localtime()),
    }
    part = ap.AUDITION_LATEST_FILE.with_name(ap.AUDITION_LATEST_FILE.name + ".part")
    part.write_text(json.dumps(current, indent=2) + "\n", encoding="utf-8")
    os.replace(part, ap.AUDITION_LATEST_FILE)


def refresh_lists():
    run_startup_migrations()
    model_choices, model_default = model_dropdown_choices()
    small_choices, small_default = small_voice_choices()
    expr_choices, expr_default = expressive_stage_choices()
    voices = h.mac_voices()
    mac_default = _pick_plain_voice(voices)
    rec_choices = recipes.list_recipes()
    return (
        gr.update(choices=rec_choices),
        gr.update(choices=voices, value=mac_default),
        gr.update(choices=expr_choices, value=expr_default),
        gr.update(choices=model_choices, value=model_default),
        gr.update(choices=small_choices, value=small_default),
        small_voice_caption(small_default),
        *step_references_ui(),
    )


def load_page():
    run_startup_migrations()
    ref_audio, ref_result = _run_reference()
    rec_upd, mac_upd, expr_upd, model_upd, small_upd, caption, s2_ref, s3_ref, s4_ref, s5_ref = refresh_lists()
    return ref_audio, ref_result, rec_upd, mac_upd, expr_upd, model_upd, small_upd, caption, s2_ref, s3_ref, s4_ref, s5_ref


# ---- stage runners

def _audition_folder() -> Path:
    folder = ap.AUDITION_GENERATED_DIR / h.stamp()
    folder.mkdir(parents=True, exist_ok=True)
    return folder


def _run_plain(text: str, base: str | None) -> tuple[str | None, str]:
    if not base:
        return None, "No English plain voice was found on this Mac (`say`)."
    folder = _audition_folder()
    txt, plain = folder / "line.txt", folder / "plain.wav"
    try:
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
    expressive_option: str,
    expressive_voice: str = DEFAULT_EXPRESSIVE_VOICE,
    expressive_style: str = DEFAULT_EXPRESSIVE_STYLE,
    expressive_speed: float = DEFAULT_EXPRESSIVE_SPEED,
) -> tuple[str | None, str]:
    opt = catalogue.option_by_id("expressive", expressive_option, STUDIO_ROOT)
    if opt is not None and not catalogue.is_option_installed(opt, STUDIO_ROOT):
        if opt.source:
            return None, f"Not downloaded: {opt.label}. Click Download in Step 3 first (Play never downloads)."
        return None, f"Expressive model `{expressive_option}` was not found under `models/expressive-tts/`."
    if opt is None and expressive_model_dir(expressive_option) is None:
        return None, f"Expressive model `{expressive_option}` was not found under `models/expressive-tts/`."
    uv = shutil.which("uv")
    if not uv:
        return None, "Could not find `uv` to run the expressive voice."
    folder = _audition_folder()
    txt, out = folder / "line.txt", folder / "expressive.wav"
    try:
        txt.write_text(text + "\n", encoding="utf-8")
        log = FileLog(FEATURE)
        log("create", txt, "the typed line for the expressive voice (audition)")
        extra = _qwen_extra_args(expressive_voice, expressive_style, expressive_speed, expressive_option)
        base = [uv, "run", "{net}", "--with", "mlx-audio", "python", QWEN_SCRIPT, str(txt.resolve()), str(out.resolve()), *extra]
        t0 = time.monotonic()
        proc = h.RUN([a for a in base if a != "{net}"][:2] + ["--offline"] + base[3:], {}, str(STUDIO_ROOT))
        if getattr(proc, "returncode", 1) != 0 or not out.is_file():
            proc = h.RUN([a for a in base if a != "{net}"], {}, str(STUDIO_ROOT))
        elapsed = time.monotonic() - t0
        rc = getattr(proc, "returncode", 1)
        if rc != 0 or not out.is_file():
            tail = _sanitize(voice._text_tail(getattr(proc, "stderr", "") or getattr(proc, "stdout", "")))
            msg = f"Could not run expressive model `{expressive_option}` (exit {rc})."
            return None, f"{msg} {tail}" if tail else msg
        log("create", out, "the line read by the expressive voice (audition)")
        return str(out), _format_result(out, elapsed)
    except (voice.VoiceError, OSError) as exc:
        return None, f"Could not run expressive model `{expressive_option}`: {_sanitize(str(exc))}"


def _run_model_on_wav(
    wav_path: Path | None,
    requested_model: str | None = None,
    pitch: int = 0,
    index_rate: float = MODEL_INDEX_RATE,
    f0_method: str = MODEL_F0_METHOD,
    source_label: str = "previous stage",
) -> tuple[str | None, str]:
    if wav_path is None or not wav_path.is_file():
        return None, f"Skipped because {source_label} produced no audio."
    model, err, note = _check_rvc(root(), requested_model)
    if err:
        return None, err
    try:
        t0 = time.monotonic()
        out, _ = h.convert_wav(model, wav_path, pitch, index_rate, f0_method)
        elapsed = time.monotonic() - t0
        return out, _append_note(_format_result(Path(out), elapsed), note)
    except (gr.Error, voice.VoiceError, OSError) as exc:
        return None, _append_note(f"Could not convert with your voice model: {_sanitize(str(exc), model)}", note)


def _run_small(text: str, small_voice_option: str | None = None) -> tuple[str | None, str]:
    r = root()
    export_name, note = _resolve_export_name(r, small_voice_option)
    if export_name is None:
        return None, "No exported small voice exists yet. Export one in Audio -> Small voice."
    if distill.engine_status(r, "piper") != "installed":
        return None, "The speech engine is not set up yet. Set it up on Distill -> V1 Prepare."
    tune = load_small_voice_tune()
    length_scale = float(tune["length_scale"])
    noise_scale = float(tune["noise_scale"])
    speed = 1.0 / max(0.5, min(2.0, length_scale))
    noise = None if abs(noise_scale - DEFAULT_SMALL_NOISE_SCALE) < 1e-4 else noise_scale
    try:
        t0 = time.monotonic()
        wav, _ = h.say(export_name, text, speed, noise, None, 0.0)
        elapsed = time.monotonic() - t0
        return wav, _append_note(_format_result(Path(wav), elapsed), note)
    except (gr.Error, voice.VoiceError, OSError) as exc:
        return None, _append_note(f"Could not make the small voice clip: {_sanitize(str(exc))}", note)


def audition(
    line: str,
    plain_option: str | None = "mac_say",
    mac_voice: str | None = None,
    expressive_option: str | None = DEFAULT_EXPRESSIVE_MODEL,
    expressive_voice: str | None = DEFAULT_EXPRESSIVE_VOICE,
    expressive_style: str | None = DEFAULT_EXPRESSIVE_STYLE,
    expressive_speed: float | None = DEFAULT_EXPRESSIVE_SPEED,
    voice_model_option: str | None = "rvc",
    model: str | None = None,
    pitch: float | int | None = 0,
    index_rate: float | None = MODEL_INDEX_RATE,
    f0_method: str | None = MODEL_F0_METHOD,
    small_voice_option: str | None = None,
):
    """Run stages 2..5 in order. Never downloads and never saves a recipe.

    A stage set to None yields (None, "skipped (None)").
    Stage 4 converts Stage 3's audio; if Stage 3 is None it converts Stage 2's audio.
    """
    text = " ".join((line or "").split())
    if not text:
        yield None, None, None, None, "Type a line to say first.", "", "", ""
        return

    p_opt = _normalize_stage_option("plain", plain_option, "mac_say")
    e_opt = _normalize_stage_option("expressive", expressive_option, DEFAULT_EXPRESSIVE_MODEL)
    v_opt = _normalize_stage_option("voice_model", voice_model_option, "rvc")
    s_raw = str(small_voice_option or "").strip()
    s_is_none = s_raw.lower() == "none"

    shift = _normalize_pitch(pitch)
    rate = round(_clamp_float(index_rate, MODEL_INDEX_RATE, 0.0, 1.0), 2)
    f0 = _normalize_f0(f0_method)
    speaker = _normalize_speaker(expressive_voice, e_opt)
    style = _normalize_style(expressive_style)
    expr_speed = round(_clamp_float(expressive_speed, DEFAULT_EXPRESSIVE_SPEED, 0.6, 1.4), 2)

    yield None, None, None, None, "making...", "making...", "making...", "making..."

    # Stage 2: Plain voice
    if p_opt == "none":
        plain_audio, plain_result = None, "skipped (None)"
    else:
        available_mac = h.mac_voices()
        picked_mac = str(mac_voice or "").strip()
        base = picked_mac if picked_mac in available_mac else _pick_plain_voice(available_mac)
        plain_audio, plain_result = _run_plain(text, base)
        _record_latest_step("step2", plain_audio, text)
    yield plain_audio, None, None, None, plain_result, "making...", "making...", "making..."

    # Stage 3: Expressive voice
    if e_opt == "none":
        expr_audio, expr_result = None, "skipped (None)"
    else:
        expr_audio, expr_result = _run_expressive(text, e_opt, speaker, style, expr_speed)
        _record_latest_step("step3", expr_audio, text)
    yield plain_audio, expr_audio, None, None, plain_result, expr_result, "making...", "making..."

    # Stage 4: Voice model (converts Stage 3 if enabled, else Stage 2)
    if v_opt == "none":
        vm_audio, vm_result = None, "skipped (None)"
    elif e_opt != "none":
        vm_audio, vm_result = _run_model_on_wav(
            Path(expr_audio) if expr_audio else None, model, shift, rate, f0, "Step 3 (Expressive voice)"
        )
        _record_latest_step("step4", vm_audio, text)
    elif p_opt != "none":
        vm_audio, vm_result = _run_model_on_wav(
            Path(plain_audio) if plain_audio else None, model, shift, rate, f0, "Step 2 (Plain voice)"
        )
        _record_latest_step("step4", vm_audio, text)
    else:
        vm_audio, vm_result = None, "Skipped: turn on Step 2 (Plain voice) or Step 3 (Expressive voice) first."
    yield plain_audio, expr_audio, vm_audio, None, plain_result, expr_result, vm_result, "making..."

    # Stage 5: Small voice
    if s_is_none:
        small_audio, small_result = None, "skipped (None)"
    else:
        small_audio, small_result = _run_small(text, s_raw)
        _record_latest_step("step5", small_audio, text)
    yield plain_audio, expr_audio, vm_audio, small_audio, plain_result, expr_result, vm_result, small_result


# ---- per-stage Play buttons (111/1.26, reusing the same _run_* helpers; never download or save recipes)

def _existing_wav(path_val: str | None) -> Path | None:
    if not path_val:
        return None
    p = Path(str(path_val))
    return p if p.is_file() else None


def play_plain_step(line: str, plain_option: str | None = "mac_say", mac_voice: str | None = None):
    text = " ".join((line or "").split())
    if not text:
        return None, "Type a line to say first.", None
    p_opt = _normalize_stage_option("plain", plain_option, "mac_say")
    if p_opt == "none":
        return None, "skipped (None)", None
    available_mac = h.mac_voices()
    picked_mac = str(mac_voice or "").strip()
    base = picked_mac if picked_mac in available_mac else _pick_plain_voice(available_mac)
    wav, res = _run_plain(text, base)
    _record_latest_step("step2", wav, text)
    return wav, res, wav


def play_expressive_step(
    line: str,
    expressive_option: str | None = DEFAULT_EXPRESSIVE_MODEL,
    expressive_voice: str | None = DEFAULT_EXPRESSIVE_VOICE,
    expressive_style: str | None = DEFAULT_EXPRESSIVE_STYLE,
    expressive_speed: float | None = DEFAULT_EXPRESSIVE_SPEED,
):
    text = " ".join((line or "").split())
    if not text:
        return None, "Type a line to say first.", None
    e_opt = _normalize_stage_option("expressive", expressive_option, DEFAULT_EXPRESSIVE_MODEL)
    if e_opt == "none":
        return None, "skipped (None)", None
    speaker = _normalize_speaker(expressive_voice, e_opt)
    style = _normalize_style(expressive_style)
    expr_speed = round(_clamp_float(expressive_speed, DEFAULT_EXPRESSIVE_SPEED, 0.6, 1.4), 2)
    wav, res = _run_expressive(text, e_opt, speaker, style, expr_speed)
    _record_latest_step("step3", wav, text)
    return wav, res, wav


def play_voice_model_step(
    line: str,
    voice_model_option: str | None = "rvc",
    model: str | None = None,
    pitch: float | int | None = 0,
    index_rate: float | None = MODEL_INDEX_RATE,
    f0_method: str | None = MODEL_F0_METHOD,
    plain_option: str | None = "mac_say",
    mac_voice: str | None = None,
    expressive_option: str | None = DEFAULT_EXPRESSIVE_MODEL,
    expressive_voice: str | None = DEFAULT_EXPRESSIVE_VOICE,
    expressive_style: str | None = DEFAULT_EXPRESSIVE_STYLE,
    expressive_speed: float | None = DEFAULT_EXPRESSIVE_SPEED,
    prev_plain_audio: str | None = None,
    prev_expr_audio: str | None = None,
):
    text = " ".join((line or "").split())
    if not text:
        return None, "Type a line to say first.", None, prev_plain_audio, prev_expr_audio
    v_opt = _normalize_stage_option("voice_model", voice_model_option, "rvc")
    if v_opt == "none":
        return None, "skipped (None)", None, prev_plain_audio, prev_expr_audio

    p_opt = _normalize_stage_option("plain", plain_option, "mac_say")
    e_opt = _normalize_stage_option("expressive", expressive_option, DEFAULT_EXPRESSIVE_MODEL)
    shift = _normalize_pitch(pitch)
    rate = round(_clamp_float(index_rate, MODEL_INDEX_RATE, 0.0, 1.0), 2)
    f0 = _normalize_f0(f0_method)

    next_plain = prev_plain_audio
    next_expr = prev_expr_audio
    input_note: str | None = None

    expr_path = _existing_wav(prev_expr_audio)
    plain_path = _existing_wav(prev_plain_audio)
    if expr_path is not None:
        src_path = expr_path
        src_label = "Step 3 (Expressive voice)"
    elif plain_path is not None:
        src_path = plain_path
        src_label = "Step 2 (Plain voice)"
    elif e_opt != "none":
        speaker = _normalize_speaker(expressive_voice, e_opt)
        style = _normalize_style(expressive_style)
        expr_speed = round(_clamp_float(expressive_speed, DEFAULT_EXPRESSIVE_SPEED, 0.6, 1.4), 2)
        fresh_expr, fresh_res = _run_expressive(text, e_opt, speaker, style, expr_speed)
        if not fresh_expr:
            return None, f"Could not make Step 3 input for conversion: {fresh_res}", None, next_plain, None
        next_expr = fresh_expr
        src_path = Path(fresh_expr)
        src_label = "Step 3 (Expressive voice)"
        input_note = "used a fresh Expressive voice as input"
    elif p_opt != "none":
        available_mac = h.mac_voices()
        picked_mac = str(mac_voice or "").strip()
        base = picked_mac if picked_mac in available_mac else _pick_plain_voice(available_mac)
        fresh_plain, fresh_res = _run_plain(text, base)
        if not fresh_plain:
            return None, f"Could not make Step 2 input for conversion: {fresh_res}", None, None, next_expr
        next_plain = fresh_plain
        src_path = Path(fresh_plain)
        src_label = "Step 2 (Plain voice)"
        input_note = "used a fresh Plain voice as input"
    else:
        return None, "Nothing to convert: set Step 2 or Step 3.", None, next_plain, next_expr

    wav, res = _run_model_on_wav(src_path, model, shift, rate, f0, src_label)
    _record_latest_step("step4", wav, text)
    return wav, _append_note(res, input_note), wav, next_plain, next_expr


def play_small_voice_step(line: str, small_voice_option: str | None = None):
    text = " ".join((line or "").split())
    if not text:
        return None, "Type a line to say first.", None
    s_raw = str(small_voice_option or "").strip()
    if s_raw.lower() == "none":
        return None, "skipped (None)", None
    wav, res = _run_small(text, s_raw)
    _record_latest_step("step5", wav, text)
    return wav, res, wav
