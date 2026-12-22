"""The Audio -> Rounds page (plan 111/1.40): name, run, hear, compare, and measure small-voice rounds."""
from __future__ import annotations

import gradio as gr

from features.audio import handlers as ah, rounds, rounds_handlers as rdh, small_voice_handlers as svh
from features.audio.ui import STAGE_CSS


def build(ctx) -> None:
    ids = rdh.round_choices()
    default_id = rdh.default_selected_round()
    def_a, def_b = rdh.default_compare_pair()
    ref_audio_init, _ = ah._run_reference()
    rec_choices = ah.recipe_choices()
    corpora = rounds.corpus_choices()

    gr.HTML(STAGE_CSS)

    # Sticky top bar: Line to hear + quick picks + primary Play this round (111/1.39 rule)
    with gr.Group(elem_classes=["sticky-play-bar"]):
        with gr.Row():
            line = gr.Textbox(label="Line to hear", value=ah.DEFAULT_LINE, lines=2, scale=5)
            play_round_btn = gr.Button("Play this round", variant="primary", size="lg", scale=1)
        with gr.Row():
            short_btn = gr.Button("Short", size="sm")
            medium_btn = gr.Button("Medium", size="sm")
            long_btn = gr.Button("Long", size="sm")
            short_btn.click(lambda: rdh.SHORT_LINE, None, line, api_name=False)
            medium_btn.click(lambda: rdh.MEDIUM_LINE, None, line, api_name=False)
            long_btn.click(ah.full_reference_line, None, line, api_name=False)

    # 1. Rounds table
    with gr.Group():
        with gr.Row():
            gr.Markdown("### 1. Rounds", scale=4)
            refresh_btn = gr.Button("Refresh", size="sm", scale=1)
        table_html = gr.HTML(rdh.rounds_table_html())
        selected_round = gr.Dropdown(
            choices=ids,
            value=default_id,
            label="Selected round",
            allow_custom_value=True,
        )
        selected_summary = gr.Markdown(rdh.selected_round_summary(default_id))

    # 2. Run & measure the selected round
    with gr.Group():
        with gr.Row():
            gr.Markdown("### 2. Run and measure selected round", scale=3)
            run_btn = gr.Button("Run this round", variant="primary", size="sm", scale=1)
            stop_btn = gr.Button("Stop", variant="stop", size="sm", scale=1)
            measure_btn = gr.Button("Measure", size="sm", scale=1)
        progress = gr.Textbox(
            label="Progress",
            value=rdh.round_job_progress(),
            interactive=False,
            lines=2,
            max_lines=4,
        )
        single_audio = gr.Audio(label="Selected round sample", type="filepath", interactive=False)
        single_result = gr.Textbox(show_label=False, interactive=False, lines=1, max_lines=3)

    # 3. Compare A vs B
    with gr.Group():
        with gr.Row():
            gr.Markdown("### 3. Compare A and B", scale=4)
            compare_btn = gr.Button("Play A, then B", variant="primary", size="sm", scale=1)
        with gr.Row():
            round_a = gr.Dropdown(choices=ids, value=def_a, label="Round A", allow_custom_value=True)
            round_b = gr.Dropdown(choices=ids, value=def_b, label="Round B", allow_custom_value=True)
        with gr.Row(equal_height=True):
            with gr.Column():
                ref_audio = gr.Audio(value=ref_audio_init, label="Reference (clean)", type="filepath", interactive=False)
                gr.Markdown("_Original reference recording you are aiming at._")
            with gr.Column():
                audio_a = gr.Audio(label="Round A", type="filepath", interactive=False)
                info_a = gr.Markdown("")
            with gr.Column():
                audio_b = gr.Audio(label="Round B", type="filepath", interactive=False)
                info_b = gr.Markdown("")

    # 4. New round (copies selected round as starting point; saves only on button)
    with gr.Group():
        with gr.Row():
            gr.Markdown("### 4. New round", scale=4)
            copy_btn = gr.Button("Copy selected round", size="sm", scale=1)
        with gr.Row():
            ed_title = gr.Textbox(label="Title", placeholder="Pitch +5 with medium coach lines", scale=2)
            ed_size = gr.Radio(choices=svh.SIZE_CHOICES, value="Small", label="Size", scale=2)
        ed_note = gr.Textbox(label="Note (what changed and why)", lines=2)
        with gr.Row():
            ed_recipe = gr.Dropdown(choices=rec_choices, value=rec_choices[0] if rec_choices else None, label="Recipe", allow_custom_value=True)
            ed_epochs = gr.Number(value=100, minimum=1, precision=0, label="Epochs")
            ed_pace = gr.Slider(0.8, 1.8, value=1.0, step=0.05, label="Pace")
            ed_var = gr.Slider(0.3, 0.9, value=0.667, step=0.01, label="Variation")
        ed_lines = gr.CheckboxGroup(choices=corpora, value=rounds.DEFAULT_CORPORA, label="Lines files")
        with gr.Accordion("Advanced (clarity)", open=False):
            gr.Markdown(
                "_Optional clip-conversion settings. Defaults match earlier rounds; explicit values saved in the chosen recipe override these._"
            )
            with gr.Row():
                ed_protect = gr.Number(value=0.33, minimum=0.0, maximum=0.5, step=0.01, label="Protect (0-0.5)")
                ed_treble = gr.Number(value=0.0, step=0.5, label="Treble boost (dB)")
                ed_tail = gr.Number(value=0.0, minimum=0.0, step=0.05, label="Tail decay (s)")
                ed_fade = gr.Number(value=0.0, minimum=0.0, step=5, label="Fade (ms)")
        with gr.Row():
            save_round_btn = gr.Button("Save round", variant="primary", size="sm")
            save_status = gr.Markdown("")

    # Wiring
    selected_round.change(
        rdh.selected_round_summary,
        selected_round,
        selected_summary,
        api_name=False,
        show_progress="hidden",
    )
    play_round_btn.click(
        rdh.play_round,
        [selected_round, line],
        [single_audio, single_result],
        api_name=False,
    )
    run_btn.click(
        rdh.start_round,
        selected_round,
        progress,
        api_name=False,
    )
    stop_btn.click(
        rdh.stop_round,
        None,
        progress,
        api_name=False,
    )
    measure_btn.click(
        rdh.measure_round,
        selected_round,
        [table_html, single_result],
        api_name=False,
    )
    compare_btn.click(
        rdh.compare_rounds,
        [round_a, round_b, line],
        [ref_audio, audio_a, audio_b, info_a, info_b],
        api_name=False,
    )
    copy_btn.click(
        rdh.copy_round_to_editor,
        selected_round,
        [ed_title, ed_note, ed_size, ed_recipe, ed_lines, ed_pace, ed_var, ed_epochs, ed_protect, ed_treble, ed_tail, ed_fade, save_status],
        api_name=False,
    )
    save_round_btn.click(
        rdh.save_new_round,
        [ed_title, ed_note, ed_size, ed_recipe, ed_lines, ed_pace, ed_var, ed_epochs, ed_protect, ed_treble, ed_tail, ed_fade],
        [table_html, selected_round, round_a, round_b, save_status],
        api_name=False,
    )

    refresh_outputs = [table_html, selected_summary, progress, ref_audio]
    refresh_btn.click(rdh.refresh_all, selected_round, refresh_outputs, api_name=False, show_progress="hidden")
    gr.Timer(3).tick(rdh.refresh_all, selected_round, refresh_outputs, api_name=False, show_progress="hidden")
    ctx.demo.load(rdh.refresh_all, selected_round, refresh_outputs, api_name=False, show_progress="hidden")
