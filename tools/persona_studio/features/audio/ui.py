"""The Audio Audition page (plan 111/1.13, 111/1.19, 111/1.20): hear six voices side by side on the same words."""
from __future__ import annotations

import gradio as gr

from features.audio import handlers as ah

REFERENCE = ah.REFERENCE


def build(ctx) -> None:
    ref_audio_init, ref_result_init = ah._run_reference()

    line = gr.Textbox(label="Line to say", value=ah.DEFAULT_LINE, lines=2)
    with gr.Row():
        for label, preset_text in ah.PRESETS:
            btn = gr.Button(label, size="sm")
            btn.click(lambda t=preset_text: t, None, line, api_name=False)
        full_ref = gr.Button("Use the full reference words", size="sm")
        full_ref.click(ah.full_reference_line, None, line, api_name=False)

    model_choices, model_default = ah.model_dropdown_choices()
    with gr.Row():
        model = gr.Dropdown(
            choices=model_choices,
            value=model_default,
            label="Voice model",
            allow_custom_value=True,
        )
        pitch = gr.Number(
            value=0,
            minimum=-12,
            maximum=12,
            step=1,
            precision=0,
            label="Pitch (semitones)",
        )

    play = gr.Button("Play all five", variant="primary", size="lg")

    with gr.Row(equal_height=True):
        with gr.Column():
            gr.Markdown("### Reference")
            gr.Markdown("Your sample recording, played as it is. No model made it.")
            reference_audio = gr.Audio(value=ref_audio_init, label="Reference", type="filepath", interactive=False)
            reference_result = gr.Textbox(value=ref_result_init, show_label=False, interactive=False, lines=2, max_lines=4)

        with gr.Column():
            gr.Markdown("### Plain Mac voice")
            gr.Markdown("The Mac's own voice, what a normal voice sounds like.")
            plain_audio = gr.Audio(label="Plain Mac voice", type="filepath", interactive=False)
            plain_result = gr.Textbox(show_label=False, interactive=False, lines=2, max_lines=4)

        with gr.Column():
            gr.Markdown("### Expressive voice")
            gr.Markdown("Built-in AI speaker (Qwen3-TTS) made on this Mac, no cloning.")
            expressive_audio = gr.Audio(label="Expressive voice", type="filepath", interactive=False)
            expressive_result = gr.Textbox(show_label=False, interactive=False, lines=2, max_lines=4)

    with gr.Row(equal_height=True):
        with gr.Column():
            gr.Markdown("### Expressive voice through your voice model")
            gr.Markdown("The expressive voice re-spoken by your voice model (AI voice).")
            model_expressive_audio = gr.Audio(label="Expressive voice through your voice model", type="filepath", interactive=False)
            model_expressive_result = gr.Textbox(show_label=False, interactive=False, lines=2, max_lines=4)

        with gr.Column():
            gr.Markdown("### Mac voice through your voice model")
            gr.Markdown("The plain Mac voice re-spoken by your voice model (AI voice).")
            model_plain_audio = gr.Audio(label="Mac voice through your voice model", type="filepath", interactive=False)
            model_plain_result = gr.Textbox(show_label=False, interactive=False, lines=2, max_lines=4)

        with gr.Column():
            gr.Markdown("### Small voice")
            small_caption = gr.Markdown(ah.small_voice_caption())
            small_audio = gr.Audio(label="Small voice", type="filepath", interactive=False)
            small_result = gr.Textbox(show_label=False, interactive=False, lines=2, max_lines=4)

    gr.Markdown("_Like a version? Tell Claude which one to lock._")

    play.click(
        ah.audition,
        [line, model, pitch],
        [
            plain_audio, expressive_audio, model_expressive_audio, model_plain_audio, small_audio,
            plain_result, expressive_result, model_expressive_result, model_plain_result, small_result,
        ],
        api_name="ui_audio_audition",
    )
    ctx.demo.load(
        ah.load_page,
        None,
        [reference_audio, reference_result, small_caption, model],
        api_name=False,
    )
