"""The Audio Audition page (plan 111/1.13): hear three voices side by side on one line."""
from __future__ import annotations

import gradio as gr

from pathlib import Path

from features.audio import handlers as ah

# 111/1.14 the owner's own reference recording (audio of a sample video), git-ignored, played as it is
REFERENCE = Path(__file__).resolve().parents[2] / "reference" / ("reference_clean.wav" if (Path(__file__).resolve().parents[2] / "reference" / "reference_clean.wav").is_file() else "reference_speech.wav")


def build(ctx) -> None:
    line = gr.Textbox(label="Line to say", value=ah.DEFAULT_LINE, lines=2)
    with gr.Row():
        for label, preset_text in ah.PRESETS:
            btn = gr.Button(label, size="sm")
            btn.click(lambda t=preset_text: t, None, line, api_name=False)

    play = gr.Button("Play the three voices", variant="primary", size="lg")

    with gr.Row(equal_height=True):
        with gr.Column():
            gr.Markdown("### Reference")
            gr.Markdown("Your sample recording, played as it is. No model made it. This is the feel to aim for.")
            if REFERENCE.is_file():
                gr.Audio(value=str(REFERENCE), label="Reference (your sample)", type="filepath", interactive=False)
            else:
                gr.Markdown("_No reference found. Put the sample's audio at `tools/persona_studio/reference/reference_speech.wav`._")

        with gr.Column():
            gr.Markdown("### Plain voice")
            gr.Markdown("The Mac's own voice, what a normal voice sounds like.")
            plain_audio = gr.Audio(label="Plain voice", type="filepath", interactive=False)
            plain_result = gr.Textbox(show_label=False, interactive=False, lines=2, max_lines=4)

        with gr.Column():
            gr.Markdown("### Your voice model")
            gr.Markdown("The plain voice re-spoken by your voice model (AI voice).")
            model_audio = gr.Audio(label="Your voice model", type="filepath", interactive=False)
            model_result = gr.Textbox(show_label=False, interactive=False, lines=2, max_lines=4)

        with gr.Column():
            gr.Markdown("### The small voice that will be made")
            small_caption = gr.Markdown(ah.small_voice_caption())
            small_audio = gr.Audio(label="The small voice that will be made", type="filepath", interactive=False)
            small_result = gr.Textbox(show_label=False, interactive=False, lines=2, max_lines=4)

    gr.Markdown("_Like a version? Tell Claude which one to lock._")

    play.click(
        ah.audition,
        [line],
        [plain_audio, model_audio, small_audio, plain_result, model_result, small_result],
        api_name="ui_audio_audition",
    )
    ctx.demo.load(ah.small_voice_caption, None, small_caption, api_name=False)
