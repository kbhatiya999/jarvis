"""Curated Audio pipeline catalogue (plan 111/1.25): plain data, one place to edit.

Every stage has a list of options with:
  - id: stable identifier
  - label: plain label shown in the dropdown
  - kind: "model" | "technique" | "none"
  - source: Hugging Face repo id / URL, or None
  - download_bytes: int or None (when known from research)
  - size_note: human size string ("3.08 GB", "about 389 MB", or "unknown")
  - licence: short licence note (marked "per its model card" for downloadable models)
  - folder: path relative to tools/persona_studio/ (or None)
  - settings: tuple of setting ids that belong ONLY to this option

Nothing here runs downloads or touches tools/persona_studio/work/.
"""
from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path

STUDIO_ROOT = Path(__file__).resolve().parents[2]
EXPRESSIVE_MODELS_ROOT = STUDIO_ROOT / "models" / "expressive-tts"

DEFAULT_EXPRESSIVE_MODEL = "qwen3-tts-1.7b-customvoice-8bit"
KOKORO_ID = "kokoro-82m-bf16"


@dataclass(frozen=True)
class Option:
    id: str
    label: str
    kind: str  # "model" | "technique" | "none"
    source: str | None = None
    download_bytes: int | None = None
    size_note: str = "unknown"
    licence: str = "unknown"
    folder: str | None = None
    settings: tuple[str, ...] = ()


@dataclass(frozen=True)
class Stage:
    number: int
    id: str
    name: str
    what: str
    options: tuple[Option, ...] = ()


NONE_OPTION = Option(
    id="none",
    label="None",
    kind="none",
    size_note="",
    licence="",
    folder=None,
    settings=(),
)

PLAIN_OPTIONS: tuple[Option, ...] = (
    NONE_OPTION,
    Option(
        id="mac_say",
        label="Mac voice",
        kind="technique",
        source=None,
        download_bytes=None,
        size_note="built in",
        licence="macOS system voice",
        folder=None,
        settings=("mac_voice",),
    ),
)

EXPRESSIVE_OPTIONS: tuple[Option, ...] = (
    NONE_OPTION,
    Option(
        id=DEFAULT_EXPRESSIVE_MODEL,
        label="Qwen3-TTS 1.7B CustomVoice 8-bit",
        kind="model",
        source="mlx-community/Qwen3-TTS-12Hz-1.7B-CustomVoice-8bit",
        download_bytes=3_080_141_538,
        size_note="3.08 GB",
        licence="Apache-2.0 (per its model card)",
        folder=f"models/expressive-tts/{DEFAULT_EXPRESSIVE_MODEL}",
        settings=("expressive_voice", "expressive_style", "expressive_speed"),
    ),
    Option(
        id=KOKORO_ID,
        label="Kokoro-82M (bf16, MLX)",
        kind="model",
        source="mlx-community/Kokoro-82M-bf16",
        download_bytes=389_000_000,
        size_note="about 389 MB",
        licence="Apache-2.0 (per its model card)",
        folder=f"models/expressive-tts/{KOKORO_ID}",
        settings=(),
    ),
)

VOICE_MODEL_OPTIONS: tuple[Option, ...] = (
    NONE_OPTION,
    Option(
        id="rvc",
        label="Your voice model",
        kind="model",
        source=None,
        download_bytes=None,
        size_note="unknown",
        licence="your local model",
        folder=None,
        settings=("model", "pitch", "index_rate", "f0_method"),
    ),
)

STAGES: tuple[Stage, ...] = (
    Stage(
        number=1,
        id="reference",
        name="Reference",
        what="Your sample recording, played as it is. No model made it.",
        options=(),
    ),
    Stage(
        number=2,
        id="plain",
        name="Plain voice",
        what="A simple voice from this Mac as a baseline or fallback input.",
        options=PLAIN_OPTIONS,
    ),
    Stage(
        number=3,
        id="expressive",
        name="Expressive voice",
        what="Makes expressive speech on this Mac (no cloning) to hear or convert.",
        options=EXPRESSIVE_OPTIONS,
    ),
    Stage(
        number=4,
        id="voice_model",
        name="Voice model",
        what="Converts the previous stage's audio through your voice model (RVC v2).",
        options=VOICE_MODEL_OPTIONS,
    ),
    Stage(
        number=5,
        id="small_voice",
        name="Small voice",
        what="An exported Piper voice that runs small and fast on the phone.",
        options=(NONE_OPTION,),
    ),
)

STAGE_BY_ID: dict[str, Stage] = {s.id: s for s in STAGES}


def expressive_options(studio_root: Path = STUDIO_ROOT) -> list[Option]:
    """Curated expressive options plus any extra folders found in models/expressive-tts/."""
    known = {opt.id for opt in EXPRESSIVE_OPTIONS}
    extras: list[Option] = []
    root = studio_root / "models" / "expressive-tts"
    if root.is_dir():
        try:
            with os.scandir(root) as it:
                for entry in it:
                    if entry.name.startswith(".") or entry.name in known:
                        continue
                    if entry.is_dir(follow_symlinks=False):
                        extras.append(
                            Option(
                                id=entry.name,
                                label=f"other: {entry.name}",
                                kind="model",
                                source=None,
                                download_bytes=None,
                                size_note="unknown",
                                licence="check its model card",
                                folder=f"models/expressive-tts/{entry.name}",
                                settings=(),
                            )
                        )
        except OSError:
            extras = []
    extras.sort(key=lambda o: o.id.lower())
    return [*EXPRESSIVE_OPTIONS, *extras]


def option_by_id(stage_id: str, opt_id: str | None, studio_root: Path = STUDIO_ROOT) -> Option | None:
    target = str(opt_id or "").strip()
    if not target:
        return None
    opts = expressive_options(studio_root) if stage_id == "expressive" else list(STAGE_BY_ID[stage_id].options)
    for opt in opts:
        if opt.id == target:
            return opt
    return None


def is_option_installed(opt: Option | None, studio_root: Path = STUDIO_ROOT) -> bool:
    if opt is None or opt.kind == "none":
        return True
    if not opt.folder:
        return True
    folder = studio_root / opt.folder
    if not folder.is_dir():
        return False
    try:
        return any(folder.iterdir())
    except OSError:
        return False


def downloadable_options() -> dict[str, Option]:
    out: dict[str, Option] = {}
    for stage in STAGES:
        for opt in stage.options:
            if opt.source and opt.folder:
                out[opt.id] = opt
    return out
