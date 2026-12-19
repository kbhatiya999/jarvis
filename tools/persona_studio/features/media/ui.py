"""Media tab layout and wiring."""
from __future__ import annotations

import gradio as gr

from features.media.handlers import CLIP_FORMATS, KINDS, do_process
from studio.context import Context
from studio.personas import PURPOSES


def build(ctx: Context) -> None:
    ctx.bench_item.render()
    with gr.Row():
        kind = gr.Radio(KINDS, value="still", label="Kind")
        aspect = gr.Radio(["9:16", "4:5"], value="9:16", label="Still aspect")
        clip_format = gr.Radio(CLIP_FORMATS, value="webp", label="Clip format")
        purpose = gr.Dropdown(PURPOSES, value="wake_greeting", label="Slot / purpose (still, clip, audio)")
    with gr.Row():
        fx = gr.Slider(0, 1, 0.5, label="Crop focus x")
        fy = gr.Slider(0, 1, 0.5, label="Crop focus y")
        start = gr.Slider(0, 600, 0, label="Trim start (s)")
        duration = gr.Slider(0.5, 10, 3, label="Trim duration (s)")
    name = gr.Textbox(label="File name stem (optional)")
    process_btn = gr.Button("Process and add to persona", variant="primary")
    media_msg = gr.Markdown()
    preview = gr.Image(label="Preview (still, webp clip)", type="filepath")
    video_prev = gr.Video(label="Preview (mp4 clip)")
    audio_prev = gr.Audio(label="Preview (audio)", type="filepath")

    process_btn.click(do_process, [ctx.persona, ctx.bench_item, kind, aspect, fx, fy, start, duration, purpose, name, ctx.bench, clip_format],
                      [media_msg, preview, video_prev, audio_prev], api_name="ui_process")
