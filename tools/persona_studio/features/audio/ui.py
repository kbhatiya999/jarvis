"""The Audio Audition page (plan 111/1.25): five self-contained pipeline stages, curated catalogue, named recipes, in-place downloads."""
from __future__ import annotations

import gradio as gr

from core import distill
from features.audio import catalogue, handlers as ah
from features.distill import handlers as h

REFERENCE = ah.REFERENCE

STAGE_CSS = """
<style>
.sticky-play-bar {
  position: sticky !important;
  top: 0 !important;
  z-index: 40 !important;
  background: var(--body-background-fill, #ffffff) !important;
  border-bottom: 1px solid var(--border-color-primary, #d1d5db) !important;
  padding: 10px 8px 8px 8px !important;
  box-shadow: 0 2px 6px rgba(0, 0, 0, 0.08) !important;
}
.stage-block {
  border-left: 4px solid #6b7280 !important;
  padding-left: 12px !important;
  margin-top: 10px !important;
}
</style>
"""


def build(ctx) -> None:
    ah.run_startup_migrations()
    ref_audio_init, ref_result_init = ah._run_reference()
    mac_choices = h.mac_voices()
    mac_default = ah._pick_plain_voice(mac_choices)
    model_choices, model_default = ah.model_dropdown_choices()
    plain_choices = ah.plain_stage_choices()
    expr_choices, expr_default = ah.expressive_stage_choices()
    vm_choices = ah.voice_model_stage_choices()
    small_choices, small_default = ah.small_voice_choices()
    speaker_choices = ah.load_qwen_speakers(expr_default)
    speaker_default = ah.DEFAULT_EXPRESSIVE_VOICE if ah.DEFAULT_EXPRESSIVE_VOICE in speaker_choices else speaker_choices[0]
    rec_choices = ah.recipe_choices()
    dl_vis_init, dl_msg_init, dl_btn_init = ah.download_box_state(expr_default)
    s2_ref_init, s3_ref_init, s4_ref_init, s5_ref_init = ah.step_references_ui()

    gr.HTML(STAGE_CSS)
    loaded_recipe = gr.State("")
    last_plain_audio = gr.State(None)
    last_expr_audio = gr.State(None)
    last_vm_audio = gr.State(None)
    last_small_audio = gr.State(None)

    # Sticky input line and Play all steps bar (pinned to top of viewport)
    with gr.Group(elem_classes=["sticky-play-bar"]):
        with gr.Row():
            line = gr.Textbox(label="Line to say", value=ah.DEFAULT_LINE, lines=2, scale=5)
            play = gr.Button("Play all steps", variant="primary", size="lg", scale=1)
        with gr.Row():
            for label, preset_text in ah.PRESETS:
                btn = gr.Button(label, size="sm")
                btn.click(lambda t=preset_text: t, None, line, api_name=False)
            full_ref = gr.Button("Use the full reference words", size="sm")
            full_ref.click(ah.full_reference_line, None, line, api_name=False)

    # Recipe bar
    with gr.Group():
        gr.Markdown("### Recipe")
        with gr.Row():
            recipe_dd = gr.Dropdown(
                choices=rec_choices,
                value=rec_choices[0] if rec_choices else None,
                label="Saved recipes",
                allow_custom_value=True,
                scale=3,
            )
            load_recipe_btn = gr.Button("Load", size="sm", scale=1)
            recipe_name = gr.Textbox(
                label="Save as name",
                placeholder="warm-slow",
                lines=1,
                scale=2,
            )
            save_recipe_btn = gr.Button("Save as", variant="secondary", size="sm", scale=1)
        with gr.Row():
            confirm_delete = gr.Checkbox(value=False, label="Confirm delete", scale=1)
            delete_recipe_btn = gr.Button("Delete", variant="stop", size="sm", scale=1)
            recipe_status = gr.Markdown("", scale=3)
            unsaved_note = gr.Markdown("Not saved yet", scale=2)

    # Step 1: Reference
    s1 = catalogue.STAGE_BY_ID["reference"]
    with gr.Group(elem_classes=["stage-block"]):
        gr.Markdown(f"### Step {s1.number}: {s1.name}\n{s1.what}")
        reference_audio = gr.Audio(value=ref_audio_init, label="Reference", type="filepath", interactive=False)
        reference_result = gr.Textbox(value=ref_result_init, show_label=False, interactive=False, lines=1, max_lines=3)

    # Step 2: Plain voice
    s2 = catalogue.STAGE_BY_ID["plain"]
    with gr.Group(elem_classes=["stage-block"]):
        with gr.Row():
            gr.Markdown(f"### Step {s2.number}: {s2.name}\n{s2.what}", scale=4)
            play_plain_btn = gr.Button("Play step 2", size="sm", variant="secondary", scale=1)
        plain_option = gr.Dropdown(
            choices=plain_choices,
            value="mac_say",
            label="Option",
            allow_custom_value=True,
        )
        with gr.Column(visible=True) as plain_settings_col:
            mac_voice = gr.Dropdown(
                choices=mac_choices,
                value=mac_default,
                label="Mac voice",
                allow_custom_value=True,
            )
        step2_ref = gr.Textbox(
            label="Reference for this step (exact words)",
            value=s2_ref_init["value"],
            visible=s2_ref_init["visible"],
            interactive=False,
            lines=2,
            max_lines=4,
        )
        plain_audio = gr.Audio(label="Plain voice", type="filepath", interactive=False)
        plain_result = gr.Textbox(show_label=False, interactive=False, lines=1, max_lines=3)

    # Step 3: Expressive voice
    s3 = catalogue.STAGE_BY_ID["expressive"]
    with gr.Group(elem_classes=["stage-block"]):
        with gr.Row():
            gr.Markdown(f"### Step {s3.number}: {s3.name}\n{s3.what}", scale=4)
            play_expr_btn = gr.Button("Play step 3", size="sm", variant="secondary", scale=1)
        expressive_option = gr.Dropdown(
            choices=expr_choices,
            value=expr_default,
            label="Option",
            allow_custom_value=True,
        )
        with gr.Group(visible=dl_vis_init["visible"]) as download_box:
            download_msg = gr.Markdown(dl_msg_init)
            download_btn = gr.Button("Download", variant="primary", size="sm", interactive=dl_btn_init["interactive"])
        with gr.Column(visible=(expr_default == ah.DEFAULT_EXPRESSIVE_MODEL)) as expressive_settings_col:
            with gr.Row():
                expressive_voice = gr.Dropdown(
                    choices=speaker_choices,
                    value=speaker_default,
                    label="Expressive speaker",
                    allow_custom_value=True,
                    scale=1,
                )
                expressive_speed = gr.Slider(
                    0.6, 1.4,
                    value=ah.DEFAULT_EXPRESSIVE_SPEED,
                    step=0.05,
                    label="Expressive speed",
                    scale=1,
                )
            expressive_style = gr.Textbox(
                label="Expressive style",
                value=ah.DEFAULT_EXPRESSIVE_STYLE,
                lines=2,
            )
        step3_ref = gr.Audio(
            label="Reference for this step (melody & rhythm hum, no voice)",
            value=s3_ref_init["value"],
            visible=s3_ref_init["visible"],
            type="filepath",
            interactive=False,
        )
        expressive_audio = gr.Audio(label="Expressive voice", type="filepath", interactive=False)
        expressive_result = gr.Textbox(show_label=False, interactive=False, lines=1, max_lines=3)

    # Step 4: Voice model
    s4 = catalogue.STAGE_BY_ID["voice_model"]
    with gr.Group(elem_classes=["stage-block"]):
        with gr.Row():
            gr.Markdown(f"### Step {s4.number}: {s4.name}\n{s4.what}", scale=4)
            play_vm_btn = gr.Button("Play step 4", size="sm", variant="secondary", scale=1)
        voice_model_option = gr.Dropdown(
            choices=vm_choices,
            value="rvc",
            label="Option",
            allow_custom_value=True,
        )
        with gr.Column(visible=True) as voice_model_settings_col:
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
            gr.Markdown("_algorithm for finding the voice pitch; rmvpe is the default_")
        step4_ref = gr.Audio(
            label="Reference for this step (timbre noise, no words or melody)",
            value=s4_ref_init["value"],
            visible=s4_ref_init["visible"],
            type="filepath",
            interactive=False,
        )
        model_expressive_audio = gr.Audio(label="Voice model output", type="filepath", interactive=False)
        model_expressive_result = gr.Textbox(show_label=False, interactive=False, lines=1, max_lines=3)

    # Step 5: Small voice
    s5 = catalogue.STAGE_BY_ID["small_voice"]
    with gr.Group(elem_classes=["stage-block"]):
        with gr.Row():
            gr.Markdown(f"### Step {s5.number}: {s5.name}\n{s5.what}", scale=4)
            play_small_btn = gr.Button("Play step 5", size="sm", variant="secondary", scale=1)
        with gr.Row():
            small_voice_option = gr.Dropdown(
                choices=small_choices,
                value=small_default,
                label="Option (None or an exported small voice)",
                allow_custom_value=True,
                scale=4,
            )
            refresh_lists_btn = gr.Button("Refresh lists", size="sm", scale=1)
        small_caption = gr.Markdown(ah.small_voice_caption(small_default))
        step5_ref = gr.Audio(
            label="Reference for this step (tightened speech, pauses <= 400 ms)",
            value=s5_ref_init["value"],
            visible=s5_ref_init["visible"],
            type="filepath",
            interactive=False,
        )
        small_audio = gr.Audio(label="Small voice", type="filepath", interactive=False)
        small_result = gr.Textbox(show_label=False, interactive=False, lines=1, max_lines=3)

    # Wiring
    stage_inputs = [
        plain_option,
        mac_voice,
        expressive_option,
        expressive_voice,
        expressive_style,
        expressive_speed,
        voice_model_option,
        model,
        pitch,
        index_rate,
        f0_method,
        small_voice_option,
    ]

    plain_option.change(ah.plain_stage_ui, plain_option, plain_settings_col, api_name=False, show_progress="hidden")
    expressive_option.change(
        ah.expressive_stage_ui,
        expressive_option,
        [expressive_settings_col, download_box, download_msg, download_btn],
        api_name=False,
        show_progress="hidden",
    )
    voice_model_option.change(ah.voice_model_stage_ui, voice_model_option, voice_model_settings_col, api_name=False, show_progress="hidden")
    small_voice_option.change(ah.small_voice_caption, small_voice_option, small_caption, api_name=False, show_progress="hidden")

    download_btn.click(
        ah.start_download,
        expressive_option,
        [download_box, download_msg, download_btn],
        api_name=False,
    )
    gr.Timer(3).tick(
        ah.download_box_state,
        expressive_option,
        [download_box, download_msg, download_btn],
        api_name=False,
        show_progress="hidden",
    )

    for ctrl in stage_inputs:
        ctrl.change(
            ah.recipe_unsaved_note,
            [loaded_recipe, *stage_inputs],
            unsaved_note,
            api_name=False,
            show_progress="hidden",
        )

    save_recipe_btn.click(
        ah.save_recipe_as,
        [recipe_name, *stage_inputs],
        [recipe_dd, loaded_recipe, recipe_status, unsaved_note],
        api_name=False,
    )
    load_recipe_btn.click(
        ah.load_recipe_action,
        recipe_dd,
        [
            plain_option,
            mac_voice,
            plain_settings_col,
            expressive_option,
            expressive_voice,
            expressive_style,
            expressive_speed,
            expressive_settings_col,
            download_box,
            download_msg,
            download_btn,
            voice_model_option,
            model,
            pitch,
            index_rate,
            f0_method,
            voice_model_settings_col,
            small_voice_option,
            small_caption,
            loaded_recipe,
            recipe_name,
            recipe_status,
            unsaved_note,
        ],
        api_name=False,
    )
    delete_recipe_btn.click(
        ah.delete_recipe_action,
        [recipe_dd, confirm_delete],
        [recipe_dd, confirm_delete, loaded_recipe, recipe_status, unsaved_note],
        api_name=False,
    )

    refresh_lists_btn.click(
        ah.refresh_lists,
        None,
        [recipe_dd, mac_voice, expressive_option, model, small_voice_option, small_caption, step2_ref, step3_ref, step4_ref, step5_ref],
        api_name=False,
        show_progress="hidden",
    )
    play_plain_btn.click(
        ah.play_plain_step,
        [line, plain_option, mac_voice],
        [plain_audio, plain_result, last_plain_audio],
        api_name=False,
    )
    play_expr_btn.click(
        ah.play_expressive_step,
        [line, expressive_option, expressive_voice, expressive_style, expressive_speed],
        [expressive_audio, expressive_result, last_expr_audio],
        api_name=False,
    )
    play_vm_btn.click(
        ah.play_voice_model_step,
        [
            line,
            voice_model_option,
            model,
            pitch,
            index_rate,
            f0_method,
            plain_option,
            mac_voice,
            expressive_option,
            expressive_voice,
            expressive_style,
            expressive_speed,
            last_plain_audio,
            last_expr_audio,
        ],
        [model_expressive_audio, model_expressive_result, last_vm_audio, last_plain_audio, last_expr_audio],
        api_name=False,
    )
    play_small_btn.click(
        ah.play_small_voice_step,
        [line, small_voice_option],
        [small_audio, small_result, last_small_audio],
        api_name=False,
    )

    play_ev = play.click(
        ah.audition,
        [line, *stage_inputs],
        [
            plain_audio, expressive_audio, model_expressive_audio, small_audio,
            plain_result, expressive_result, model_expressive_result, small_result,
        ],
        api_name="ui_audio_audition",
    )
    play_ev.then(
        lambda p, e, v, s: (p, e, v, s),
        [plain_audio, expressive_audio, model_expressive_audio, small_audio],
        [last_plain_audio, last_expr_audio, last_vm_audio, last_small_audio],
        api_name=False,
        show_progress="hidden",
    )
    ctx.demo.load(
        ah.load_page,
        None,
        [reference_audio, reference_result, recipe_dd, mac_voice, expressive_option, model, small_voice_option, small_caption, step2_ref, step3_ref, step4_ref, step5_ref],
        api_name=False,
    )
