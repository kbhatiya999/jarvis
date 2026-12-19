"""Panel: build or resume the synthetic LJSpeech dataset from the corpus."""
from __future__ import annotations

import gradio as gr

from core import voice
from features.voice import common
from features.voice.handlers import voice_build, voice_refresh_stats
from studio import paths
from studio.context import Context
from studio.ui_kit import result_box


def build(ctx: Context) -> None:
    gr.Markdown("### Voice dataset (synthetic clips)")
    with gr.Row():
        corpus = gr.Textbox(value=str(paths.VOICE_CORPUS), label="Corpus path")
        limit = gr.Number(value=20, precision=0, minimum=1, label="How many sentences")
    with gr.Row():
        build_btn = gr.Button("Build dataset", variant="primary")
        refresh_btn = gr.Button("Refresh stats")
    stats = gr.JSON(value=lambda: voice.dataset_stats(paths.VOICE_DATASET), label="Dataset stats")
    result = result_box()
    build_btn.click(voice_build, [corpus, limit], stats, api_name="ui_voice_build").then(
        common.last_result, None, result, api_name=False)
    refresh_btn.click(voice_refresh_stats, None, stats, api_name="ui_voice_stats")
