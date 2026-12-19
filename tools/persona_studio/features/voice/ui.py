"""The Voice tab: it only composes panels. Each panel is features/voice/panels/<name>.py and exposes build(ctx, ...)."""
from __future__ import annotations

import gradio as gr

from core import voice
from features.voice.handlers import VOICE_NOTE, VOICE_OK
from features.voice.panels import build as build_panel
from features.voice.panels import dataset, engine, record, references, say, trials
from studio.context import Context
from studio.layout import Section, sectioned
from studio.ui_kit import ledger_panel


def build(ctx: Context) -> None:
    gr.Markdown(
        "**Owner's own voice only (local AI synthesis).** Clones the owner's reference voice locally with "
        f"`{voice.DERIVED_BY}`. Every output is synthetic and must be labelled as an AI voice, never a real quote. "
        "Outputs are written only under `tools/persona_studio/work/`."
    )
    gr.Markdown(f"Status: {'ready' if VOICE_OK else 'unavailable'} — {VOICE_NOTE}")
    steps = [
        Section("references", "References", "1 · Prepare", lambda: references.build(ctx)),
        Section("engine", "Engine and settings", "1 · Prepare", lambda: engine.build(ctx)),
        Section("record", "Record your voice", "2 · Record", lambda: record.build(ctx)),
        Section("say", "Say a line", "3 · Try", lambda: say.build(ctx)),
        Section("trials", "Trials", "3 · Try", lambda: trials.build(ctx)),
        Section("build", "Build a dataset", "4 · Build", lambda: build_panel.build(ctx)),
        Section("dataset", "Review clips", "4 · Build", lambda: dataset.build(ctx)),
        Section("ledger", "Files this feature touched", "5 · Audit", lambda: ledger_panel("voice")),
    ]
    sectioned(steps, ["1 · Prepare", "2 · Record", "3 · Try", "4 · Build", "5 · Audit"], nav_width=170, heading=False)
