"""Persona helpers used by more than one feature (and by the script endpoints)."""
from __future__ import annotations

import re
from pathlib import Path

import gradio as gr

from studio import paths

PURPOSES = [
    "wake_greeting",
    "back_to_work",
    "listening",
    "celebration_done",
    "peek",
    "delayed",
    "calm_recovery",
    "urgency_nudge",
    "focus_rehearsal",
    "special_move",
    "random_stage",
]


def persona_ids() -> list[str]:
    root = paths.PERSONAS
    return sorted(p.name for p in root.iterdir() if (p / "persona.json").is_file()) if root.is_dir() else []


def local_persona_ids() -> list[str]:
    """Only personas whose folder ends in -local may receive fit/loop results (git-ignored)."""
    return [i for i in persona_ids() if i.endswith("-local")]


def safe_name(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "_", text.lower()).strip("_") or "asset"


def persona_dir(persona_id: str) -> Path:
    """The folder of a known persona; any other id (including path tricks) is refused."""
    if persona_id not in persona_ids():
        raise gr.Error(f"Unknown persona {persona_id!r}.")
    return paths.PERSONAS / persona_id
