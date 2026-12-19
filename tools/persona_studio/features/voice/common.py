"""Shared helpers for the Voice tab's panels: error conversion, the file log, the saved engine settings, a result box."""
from __future__ import annotations

import functools
import json
from pathlib import Path

import gradio as gr

from core import refs as refs_core
from core import voice
from studio import paths
from studio.context import Context
from studio.filelog import FileLog

FEATURE_ID = "voice"
WORKER_FACTORY = voice.VoiceWorker  # tests replace this so no model starts
LAST_RESULT = {"text": "Nothing has run yet."}  # what the last action did, shown by the result box under each panel


def new_log() -> FileLog:
    return FileLog(FEATURE_ID)


def guard(fn):
    """Turn a core VoiceError into the gr.Error the UI shows."""
    @functools.wraps(fn)
    def wrapper(*args, **kwargs):
        try:
            return fn(*args, **kwargs)
        except voice.VoiceError as exc:
            raise gr.Error(str(exc)) from exc
    return wrapper


def say(log: FileLog, headline: str) -> str:
    LAST_RESULT["text"] = log.result(headline)
    return LAST_RESULT["text"]


def last_result() -> str:
    return LAST_RESULT["text"]


def require_confirm(confirm: bool, what: str, paths_shown: list[Path | str]) -> None:
    """A destructive action shows its exact paths and refuses until the confirm box is ticked."""
    if not confirm:
        shown = "\n".join(str(p) for p in paths_shown)
        msg = f"Not done. {what}\nExact paths:\n{shown}\nTick 'I confirm' and press the button again."
        LAST_RESULT["text"] = msg
        raise gr.Error(msg)


def load_engine() -> voice.VoiceConfig | None:
    """The saved model and settings (work/voice/engine.json), or None when the owner never saved any."""
    if not paths.VOICE_ENGINE.is_file():
        return None
    try:
        return voice.VoiceConfig.from_json(json.loads(paths.VOICE_ENGINE.read_text(encoding="utf-8")))
    except (ValueError, TypeError):
        return None


def resolve_config() -> voice.VoiceConfig | None:
    """The config for Say a line and Build dataset: saved engine settings plus the first active reference.
    None means "no lab choice made": the old defaults apply, exactly as before plan 99."""
    cfg = load_engine()
    pairs = refs_core.active_pairs(paths.VOICE_ACTIVE)
    if cfg is None and not pairs:
        return None
    cfg = cfg or voice.VoiceConfig()
    if pairs and not cfg.refs:
        cfg.refs = [pairs[0]]  # chatterbox takes one reference; the panel offers a concatenated file for more
    return cfg


def ref_choices() -> list[str]:
    return [str(p) for p in refs_core.list_refs(paths.VOICE_REF)]


_SCANS: dict[str, dict] = {}


def scan_models() -> dict[str, dict]:
    """mlx-audio model type -> generate() facts, read once per voice environment from its source (nothing imported)."""
    from core import engine
    root = engine.models_root(voice.voice_python())
    key = str(root)
    if key not in _SCANS:
        _SCANS[key] = engine.scan_models(root)
    return _SCANS[key]


def current_model() -> str:
    cfg = load_engine()
    return (cfg.model if cfg and cfg.model else None) or voice.model_id()


def model_facts(model: str | None = None) -> dict:
    """The scanned generate() facts of a model repo id ({} when it cannot be found)."""
    from core import engine
    return scan_models().get(engine.model_type(model or current_model()) or "", {})


def multi_ref_note(model: str | None = None) -> tuple[bool, str]:
    """(supported, plain sentence): whether one render may take several reference clips."""
    model = model or current_model()
    facts = model_facts(model)
    if not facts:
        return False, f"Could not read the generate() code of {model}; assuming ONE reference clip only."
    if facts.get("multi_ref"):
        return True, f"{model}: generate() accepts a list of reference clips."
    txt = "" if facts.get("ref_text") else " Its transcript is NOT used (generate() has no ref_text)."
    return False, (f"{model}: generate() takes ONE reference clip, not a list.{txt} "
                   "Use 'Concatenate selected' to join clips into one longer reference file.")


def require_installed(model: str | None) -> None:
    """A model that is not in the cache would be downloaded silently by mlx-audio: refuse and point to the Engine panel download."""
    from core import engine
    if model and not engine.cache_folder(model).is_dir():
        raise gr.Error(f"Refused: {model} is not downloaded (expected {engine.cache_folder(model)}). "
                       "Use 'Download a model' in the Engine panel.")
