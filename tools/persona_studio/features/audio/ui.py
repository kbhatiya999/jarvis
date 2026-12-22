"""The Audio Audition page (plan 111/1.13, 111/1.19, 111/1.20, 111/1.22, 111/1.23): hear six voices side by side on the same words."""
from __future__ import annotations

import gradio as gr

from core import distill
from features.audio import handlers as ah
from features.distill import handlers as h

REFERENCE = ah.REFERENCE


def build(ctx) -> None:
    ref_audio_init, ref_result_init = ah._run_reference()
    mac_choices = h.mac_voices()
    mac_default = ah._pick_plain_voice(mac_choices)
    model_choices, model_default = ah.model_dropdown_choices()
    small_choices, small_default = ah.small_voice_choices()
    expr_choices, expr_default = ah.expressive_model_choices()
    speaker_choices = ah.load_qwen_speakers(expr_default)

    line = gr.Textbox(label="Line to say", value=ah.DEFAULT_LINE, lines=2)
    with gr.Row():
        for label, preset_text in ah.PRESETS:
            btn = gr.Button(label, size="sm")
            btn.click(lambda t=preset_text: t, None, line, api_name=False)
        full_ref = gr.Button("Use the full reference words", size="sm")
        full_ref.click(ah.full_reference_line, None, line, api_name=False)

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
    with gr.Row():
        small_voice_export = gr.Dropdown(
            choices=small_choices,
            value=small_default,
            label="Small voice",
            allow_custom_value=True,
            scale=3,
        )
        expressive_model = gr.Dropdown(
            choices=expr_choices,
            value=expr_default,
            label="Expressive model",
            allow_custom_value=True,
            scale=2,
        )
        refresh_lists_btn = gr.Button("Refresh lists", size="sm", scale=1)

    with gr.Accordion("Tweaks", open=False):
        with gr.Row():
            index_rate = gr.Slider(
                0.0, 1.0,
                value=ah.MODEL_INDEX_RATE,
                step=0.05,
                label="Voice model strength (index rate)",
            )
            f0_method = gr.Dropdown(
                choices=list(distill.F0_METHODS),
                value=ah.MODEL_F0_METHOD,
                label="Pitch tracker",
                allow_custom_value=True,
            )
        with gr.Row():
            expressive_voice = gr.Dropdown(
                choices=speaker_choices,
                value=ah.DEFAULT_EXPRESSIVE_VOICE if ah.DEFAULT_EXPRESSIVE_VOICE in speaker_choices else speaker_choices[0],
                label="Expressive speaker",
                allow_custom_value=True,
            )
            expressive_speed = gr.Slider(
                0.7, 1.2,
                value=ah.DEFAULT_EXPRESSIVE_SPEED,
                step=0.05,
                label="Expressive speed",
            )
        expressive_style = gr.Textbox(
            label="Expressive style",
            value=ah.DEFAULT_EXPRESSIVE_STYLE,
            lines=2,
        )
        with gr.Row():
            mac_voice = gr.Dropdown(
                choices=mac_choices,
                value=mac_default,
                label="Mac voice",
                allow_custom_value=True,
            )
            small_length_scale = gr.Slider(
                0.8, 1.4,
                value=ah.DEFAULT_SMALL_LENGTH_SCALE,
                step=0.05,
                label="Small voice pace (length scale, higher is slower)",
            )
            small_noise_scale = gr.Slider(
                0.3, 0.9,
                value=ah.DEFAULT_SMALL_NOISE_SCALE,
                step=0.01,
                label="Small voice variation (noise scale)",
            )
        with gr.Row():
            reset_btn = gr.Button("Reset tweaks", size="sm")
            use_recipe_btn = gr.Button("Use these for the Small voice", size="sm", variant="secondary")
        tweak_note = gr.Markdown("")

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
            small_caption = gr.Markdown(ah.small_voice_caption(small_default))
            small_audio = gr.Audio(label="Small voice", type="filepath", interactive=False)
            small_result = gr.Textbox(show_label=False, interactive=False, lines=2, max_lines=4)

    gr.Markdown("_Every Play saves the current recipe for Audio → Small voice._")

    small_voice_export.change(
        ah.small_voice_caption,
        small_voice_export,
        small_caption,
        api_name=False,
        show_progress="hidden",
    )
    refresh_lists_btn.click(
        ah.refresh_lists,
        None,
        [model, small_voice_export, small_caption, expressive_model, mac_voice],
        api_name=False,
        show_progress="hidden",
    )
    reset_btn.click(
        ah.reset_tweaks,
        None,
        [
            index_rate,
            f0_method,
            expressive_voice,
            expressive_style,
            expressive_speed,
            mac_voice,
            small_length_scale,
            small_noise_scale,
            tweak_note,
        ],
        api_name=False,
    )
    use_recipe_btn.click(
        ah.use_for_small_voice,
        [
            model,
            pitch,
            index_rate,
            f0_method,
            expressive_voice,
            expressive_style,
            expressive_speed,
            small_voice_export,
            expressive_model,
        ],
        tweak_note,
        api_name=False,
    )
    play.click(
        ah.audition,
        [
            line,
            model,
            pitch,
            index_rate,
            f0_method,
            expressive_voice,
            expressive_style,
            expressive_speed,
            mac_voice,
            small_length_scale,
            small_noise_scale,
            small_voice_export,
            expressive_model,
        ],
        [
            plain_audio, expressive_audio, model_expressive_audio, model_plain_audio, small_audio,
            plain_result, expressive_result, model_expressive_result, model_plain_result, small_result,
        ],
        api_name="ui_audio_audition",
    )
    ctx.demo.load(
        ah.load_page,
        None,
        [reference_audio, reference_result, small_caption, model, small_voice_export, expressive_model, mac_voice],
        api_name=False,
    )
