"""Panel: record your own voice from the corpus (plan 99/1.5)."""
from __future__ import annotations

import gradio as gr

from features.voice import common
from features.voice import handlers_record as h
from studio.context import Context
from studio.ui_kit import path_box, result_box


def build(ctx: Context) -> None:
    gr.Markdown("### Record your own voice\nThe route to a voice that sounds like you: read the sentences below into the microphone. "
                "Each take is saved as a mono 16-bit wav at the rate the browser captured (24 to 48 kHz) in `work/voice/recordings`, and the chosen take of each sentence goes "
                "into `metadata.csv` (LJSpeech: `id|text|text`).")
    gr.Markdown(f"*{h.CONSENT_LABEL}*")
    n_state = gr.State(1)
    with gr.Row(equal_height=False):
        with gr.Column(scale=3, min_width=300):  # left: what to read and the microphone
            big = gr.HTML()
            counter = gr.Markdown()
            with gr.Row():
                prev_btn = gr.Button("Previous")
                skip_btn = gr.Button("Skip to next not recorded")
                next_btn = gr.Button("Next")
            with gr.Row():
                jump = gr.Number(value=1, precision=0, minimum=1, label="Jump to sentence number", scale=2)
                jump_btn = gr.Button("Go", scale=1)
            mic = gr.Audio(sources=["microphone"], type="numpy", label="Record this sentence")
            with gr.Row():
                check_btn = gr.Button("Check quality (does not save)")
                save_btn = gr.Button("Save take", variant="primary")
            override = gr.Checkbox(value=False, label="Keep it anyway even if it clips")
        with gr.Column(scale=2, min_width=280):  # right: what happened, quality, takes
            result = result_box()
            qc = gr.Dataframe(value=[], headers=h.QC_HEADERS, interactive=False, wrap=True, max_chars=None, label="Quality check")
            files = path_box("Saved takes of this sentence (full paths)", lines=4)
            with gr.Row():
                take_dd = gr.Dropdown([], label="Chosen take", scale=3)
                choose_btn = gr.Button("Use this take", scale=1)
            gr.Markdown("**Unrecord** deletes every take of this sentence. The exact files are listed first.")
            preview = path_box("What unrecord would delete", lines=4)
            with gr.Row():
                confirm = gr.Checkbox(value=False, label="I confirm: delete these files")
                unrec_btn = gr.Button("Unrecord this sentence")
    export_btn = gr.Button("Export 22.05 kHz training copy of the chosen takes")
    export_result = result_box()
    with gr.Accordion("Record any text", open=False):
        free_text = gr.Textbox(label="Text you will read", lines=2)
        free_mic = gr.Audio(sources=["microphone"], type="numpy", label="Record it")
        free_override = gr.Checkbox(value=False, label="Keep it anyway even if it clips")
        free_btn = gr.Button("Save free-text recording")
        free_result = result_box()
        free_qc = gr.Dataframe(value=[], headers=h.QC_HEADERS, interactive=False, wrap=True, max_chars=None)

    view = [n_state, jump, big, counter, files, take_dd, preview]
    ctx.demo.load(h.rec_view, n_state, view, api_name=False)
    prev_btn.click(lambda n: h.rec_nav(n, -1), n_state, view, api_name="ui_voice_rec_prev")
    next_btn.click(lambda n: h.rec_nav(n, 1), n_state, view, api_name="ui_voice_rec_next")
    skip_btn.click(h.rec_skip, n_state, view, api_name="ui_voice_rec_skip")
    jump_btn.click(h.rec_jump, jump, view, api_name="ui_voice_rec_jump")
    check_btn.click(h.rec_check, [mic, n_state], [result, qc], api_name="ui_voice_rec_check")
    save_btn.click(h.rec_save, [mic, n_state, override], [result, qc, mic, *view], api_name="ui_voice_rec_save")
    choose_btn.click(h.rec_choose, [n_state, take_dd], [result, *view], api_name="ui_voice_rec_choose")
    unrec_btn.click(h.rec_unrecord, [n_state, confirm], [result, *view], api_name="ui_voice_rec_unrecord")
    export_btn.click(h.rec_export_training, None, export_result, api_name="ui_voice_rec_export_training")
    free_btn.click(h.rec_save_free, [free_mic, free_text, free_override], [free_result, free_qc, free_mic], api_name="ui_voice_rec_free")
