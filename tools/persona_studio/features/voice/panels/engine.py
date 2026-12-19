"""Panel: the engine lab (plan 99/1.3)."""
from __future__ import annotations

import gradio as gr

from features.voice import common
from features.voice import handlers_engine as h
from studio.context import Context
from studio.ui_kit import path_box, result_box


def build(ctx: Context) -> None:
    gr.Markdown("### Engine lab\nThe model, where it lives, what it can do, and the exact command that runs.")
    overview_text, cache_rows = h.overview()
    info = path_box("Model, voice python, HF cache", value=overview_text, lines=4)
    cache = gr.Dataframe(value=lambda: h.overview()[1], headers=h.CACHE_HEADERS, interactive=False, wrap=True, max_chars=None)
    gr.Markdown("**Models.** `chatterbox-fp16` is installed. `Qwen3-TTS ... Base` is a candidate. Licence and download size come "
                "from the public Hugging Face API (press Fetch; nothing else is sent).")
    models = gr.Dataframe(value=lambda: h.models_table(False), headers=h.MODEL_HEADERS, interactive=False, wrap=True, max_chars=None)
    with gr.Row():
        fetch_btn = gr.Button("Fetch licence and size")
        types_btn = gr.Button("List every mlx-audio model type that can take a reference clip")
    types = gr.Dataframe(value=[], headers=h.TYPE_HEADERS, interactive=False, wrap=True, max_chars=None)

    with gr.Accordion("Download a model", open=False):
        repo = gr.Dropdown(h.model_choices(), value=h.engine.CANDIDATES[1][0], allow_custom_value=True, label="Hugging Face model id")
        inspect_btn = gr.Button("1. Show file list, size and licence")
        details = path_box("What would be downloaded", lines=10)
        dl_btn = gr.Button("2. Download", variant="primary")

    gr.Markdown("### Settings")
    model = gr.Dropdown(h.model_choices(), value=common.current_model(), allow_custom_value=True, label="Model for Say a line, Build dataset and Trials")
    note = gr.Markdown()
    with gr.Row():
        sliders = {k: gr.Slider(*h.RANGES[k][:2], step=h.RANGES[k][2], value=v, label=k)
                   for k, v in {"exaggeration": 0.1, "cfg_weight": 0.5, "temperature": 0.8, "speed": 1.0}.items()}
        seed = gr.Number(value=-1, precision=0, label="seed (-1 = random each time)")
    command = path_box("The exact command and environment that would run (copy it)", lines=8)
    with gr.Row():
        save_btn = gr.Button("Save as the studio's settings", variant="primary")
        reset_btn = gr.Button("Forget saved settings")
    result = result_box()

    inputs = [model, *sliders.values(), seed]
    model.change(h.on_model, model, [note, *sliders.values()], api_name=False).then(h.command_text, inputs, command, api_name=False)
    for s in sliders.values():
        s.release(h.command_text, inputs, command, api_name=False)
    seed.change(h.command_text, inputs, command, api_name=False)
    fetch_btn.click(lambda: h.models_table(True), None, models, api_name="ui_voice_engine_models")
    types_btn.click(h.type_rows, None, types, api_name="ui_voice_engine_types")
    inspect_btn.click(h.inspect_download, repo, details, api_name="ui_voice_engine_inspect")
    dl_btn.click(h.download, repo, [result, models], api_name="ui_voice_engine_download")
    save_btn.click(h.save_settings, inputs, result, api_name="ui_voice_engine_save").then(h.overview, None, [info, cache], api_name=False)
    reset_btn.click(h.reset_settings, None, result, api_name="ui_voice_engine_reset")
    ctx.demo.load(h.on_model, model, [note, *sliders.values()], api_name=False).then(h.command_text, inputs, command, api_name=False)
