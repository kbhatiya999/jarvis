"""Panel: say one line in the cloned voice."""
from __future__ import annotations

import gradio as gr

from features.voice import common
from features.voice.handlers import VOICE_CUES, voice_render
from studio.context import Context
from studio.ui_kit import result_box


def build(ctx: Context) -> None:
    gr.Markdown("### Say a line")
    with gr.Row():
        text = gr.Textbox(label="Text to speak", lines=2)
        cue = gr.Dropdown(VOICE_CUES, value="greeting", label="Cue")
    btn = gr.Button("Render", variant="primary")
    audio = gr.Audio(label="Rendered line", type="filepath")
    label = gr.Markdown()
    result = result_box()
    btn.click(voice_render, [text, cue], [audio, label], api_name="ui_voice_render").then(
        common.last_result, None, result, api_name=False)
