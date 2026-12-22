"""The Audio -> Small voice page (plan 111/1.21, 111/1.22, 111/1.24, 111/1.25, 111/1.39): one screen to iterate on the small on-device voice."""
from __future__ import annotations

import gradio as gr

from features.audio import handlers as ah, phone_handlers as ph
from features.audio import small_voice_handlers as svh
from features.audio.ui import STAGE_CSS


def build(ctx) -> None:
    ah.run_startup_migrations()
    initial_lines = svh.initial_lines_text()
    initial_size = svh.DEFAULT_SIZE
    initial_tune = ah.load_small_voice_tune()
    rec_choices = svh.recipe_choices()
    initial_recipe = rec_choices[0] if rec_choices else None
    ref_audio_init, _ = ah._run_reference()
    t_status_init, t_epoch_init, t_state_init, t_last_init = svh.train_block_info(size=initial_size)

    gr.HTML(STAGE_CSS)

    # Sticky top bar: current summary + Line to hear + primary Play button
    with gr.Group(elem_classes=["sticky-play-bar"]):
        with gr.Row():
            summary = gr.Textbox(
                value=svh.summary_line(initial_size),
                show_label=False,
                interactive=False,
                lines=1,
                max_lines=1,
                scale=5,
            )
            refresh_btn = gr.Button("Refresh", scale=1)
        with gr.Row():
            hear_line = gr.Textbox(
                label="Line to hear",
                value=ah.DEFAULT_LINE,
                lines=2,
                scale=5,
            )
            hear_btn = gr.Button("Play the small voice", variant="primary", size="lg", scale=1)

    # Players directly beneath the sticky play bar so audio appears right after pressing Play
    with gr.Group():
        hear_result = gr.Textbox(
            label="Result",
            interactive=False,
            lines=1,
            max_lines=3,
        )
        with gr.Row(equal_height=True):
            with gr.Column():
                ref_audio = gr.Audio(value=ref_audio_init, label="Reference", type="filepath", interactive=False)
            with gr.Column():
                before_audio = gr.Audio(label="Expressive input (before)", type="filepath", interactive=False)
            with gr.Column():
                after_audio = gr.Audio(label="Small voice (after)", type="filepath", interactive=False)

    # 1. Lines
    with gr.Group():
        gr.Markdown("### 1. Lines")
        lines_status = gr.Markdown(svh.lines_status())
        gr.Markdown(svh.reference_lines_note())
        gr.Markdown(
            "_Note: training on only the reference sentences makes the small voice good at those exact sentences (overfitting). "
            "To speak new text well it needs many more lines. Quick, Small, and Large cover the first N lines, so keep the reference sentences first._"
        )
        lines_box = gr.Textbox(
            label="Lines (one sentence per line)",
            value=initial_lines,
            lines=10,
            max_lines=20,
        )
        lines_count = gr.Markdown(svh.line_count_text(initial_lines))
        with gr.Row():
            corpus_dd = gr.Dropdown(
                choices=svh.corpus_choices(),
                value="corpus_coach_en_medium" if "corpus_coach_en_medium" in svh.corpus_choices() else None,
                label="Add lines from corpus (optional)",
                scale=3,
            )
            add_corpus_btn = gr.Button("Append corpus", size="sm", scale=1)
            save_lines_btn = gr.Button("Save lines", size="sm", scale=1)

    # 2. Make the clips
    with gr.Group():
        gr.Markdown("### 2. Make the clips")
        size = gr.Radio(
            choices=svh.SIZE_CHOICES,
            value=initial_size,
            label="Size (applies to steps 2 to 4)",
        )
        size_desc = gr.Markdown(svh.size_description(initial_size, initial_lines))
        recipe_dd = gr.Dropdown(
            choices=rec_choices,
            value=initial_recipe,
            label="Recipe",
            allow_custom_value=True,
        )
        recipe_summary = gr.Markdown(svh.recipe_summary_text(initial_recipe))
        clips_status = gr.Markdown(svh.clips_status(size=initial_size, recipe_name=initial_recipe))
        with gr.Row():
            make_clips_btn = gr.Button("Make the clips", variant="primary")
            stop_clips_btn = gr.Button("Stop", variant="stop")
        clips_progress = gr.Textbox(
            label="Progress",
            value=svh.clip_progress_text(size=initial_size),
            interactive=False,
            lines=2,
            max_lines=4,
        )

    # 3. Train the small voice
    with gr.Group():
        gr.Markdown("### 3. Train the small voice")
        train_status = gr.Markdown(t_status_init)
        with gr.Row():
            train_epoch = gr.Textbox(
                label="Current epoch",
                value=t_epoch_init,
                interactive=False,
                lines=1,
                scale=1,
            )
            train_state = gr.Textbox(
                label="Status",
                value=t_state_init,
                interactive=False,
                lines=1,
                scale=3,
            )
        train_last_log = gr.Textbox(
            label="Last log line",
            value=t_last_init,
            interactive=False,
            lines=1,
            max_lines=2,
        )
        with gr.Row():
            train_btn = gr.Button("Train", variant="primary")
            stop_train_btn = gr.Button("Stop", variant="stop")

    # 4. Tune and hear
    with gr.Group():
        gr.Markdown("### 4. Tune and hear")
        hear_status = gr.Markdown(svh.hear_status(size=initial_size))
        with gr.Row():
            pace = gr.Slider(
                0.8, 1.8,
                value=initial_tune["length_scale"],
                step=0.05,
                label="Pace (length scale, higher is slower)",
            )
            variation = gr.Slider(
                0.3, 0.9,
                value=initial_tune["noise_scale"],
                step=0.01,
                label="Variation (noise scale)",
            )
        tune_note = gr.Markdown("")
        gr.Markdown("**Trials** (click a row to play that trial)")
        history = gr.Dataframe(
            value=svh.trial_rows(),
            headers=["Trial", "Size", "Epoch", "Recipe", "When"],
            interactive=False,
        )
        with gr.Row():
            prepare_phone_btn = gr.Button("Prepare for the phone", size="sm")
        prepare_phone_status = gr.Textbox(
            label="Phone package status",
            interactive=False,
            lines=4,
            max_lines=8,
        )

    # Wiring
    def _lines_changed(text: str | None, selected_size: str | None):
        return svh.line_count_text(text), svh.size_description(selected_size, text)

    lines_box.change(
        _lines_changed,
        [lines_box, size],
        [lines_count, size_desc],
        api_name=False,
        show_progress="hidden",
    )
    add_corpus_btn.click(
        svh.append_corpus_lines,
        [lines_box, corpus_dd, size],
        [lines_box, lines_count, size_desc],
        api_name=False,
    )
    save_lines_btn.click(
        svh.save_lines,
        [lines_box, size],
        [lines_status, lines_count, size_desc, summary],
        api_name=False,
    )

    recipe_dd.change(
        svh.on_recipe_change,
        [recipe_dd, size],
        [recipe_summary, clips_status],
        api_name=False,
        show_progress="hidden",
    )

    size.change(
        svh.on_size_change,
        [size, lines_box, recipe_dd],
        [
            summary,
            size_desc,
            recipe_summary,
            clips_status,
            clips_progress,
            train_status,
            train_epoch,
            train_state,
            train_last_log,
            hear_status,
            history,
        ],
        api_name=False,
        show_progress="hidden",
    )

    make_clips_btn.click(
        svh.start_clips,
        [lines_box, size, recipe_dd],
        [lines_status, lines_count, size_desc, recipe_summary, clips_status, clips_progress, summary],
        api_name=False,
    )
    stop_clips_btn.click(
        svh.stop_clips,
        size,
        [clips_status, clips_progress, summary],
        api_name=False,
    )

    train_btn.click(
        svh.start_small_training,
        [size, recipe_dd],
        [train_status, train_epoch, train_state, train_last_log, summary],
        api_name=False,
    )
    stop_train_btn.click(
        svh.stop_small_training,
        size,
        [train_status, train_epoch, train_state, train_last_log, summary],
        api_name=False,
    )

    for tune_ctrl in (pace, variation):
        tune_ctrl.change(
            svh.save_tune,
            [pace, variation],
            tune_note,
            api_name=False,
            show_progress="hidden",
        )

    hear_btn.click(
        svh.hear_small_voice,
        [hear_line, size, pace, variation, recipe_dd],
        [hear_status, before_audio, after_audio, ref_audio, hear_result, history, summary],
        api_name=False,
    )
    history.select(
        svh.play_selected_trial,
        None,
        [after_audio, hear_result],
        api_name=False,
        show_progress="hidden",
    )
    prepare_phone_btn.click(
        ph.prepare_phone_small,
        size,
        prepare_phone_status,
        api_name="ui_audio_prepare_phone",
    )

    detail_outputs = [
        lines_status,
        size_desc,
        recipe_dd,
        recipe_summary,
        clips_status,
        clips_progress,
        train_status,
        train_epoch,
        train_state,
        train_last_log,
        hear_status,
        ref_audio,
        pace,
        variation,
        history,
    ]
    refresh_ev = refresh_btn.click(
        svh.summary_line,
        size,
        summary,
        api_name="ui_audio_small_status",
    )
    refresh_ev.then(
        svh.refresh_details,
        [size, lines_box, recipe_dd],
        detail_outputs,
        api_name=False,
        show_progress="hidden",
    )

    gr.Timer(3).tick(
        svh.poll_progress,
        [size, recipe_dd],
        [summary, recipe_summary, clips_status, clips_progress, train_status, train_epoch, train_state, train_last_log, hear_status],
        api_name=False,
        show_progress="hidden",
    )

    ctx.demo.load(
        svh.load_page,
        [size, lines_box, recipe_dd],
        [summary, *detail_outputs],
        api_name=False,
        show_progress="hidden",
    )
