"""The Audio -> Small voice page (plan 111/1.21): one screen to iterate on the small on-device voice."""
from __future__ import annotations

import gradio as gr

from features.audio import handlers as ah
from features.audio import small_voice_handlers as svh


def build(ctx) -> None:
    initial_lines = svh.initial_lines_text()
    initial_size = svh.DEFAULT_SIZE
    model_choices, model_default = ah.model_dropdown_choices()
    ref_audio_init, _ = ah._run_reference()
    t_status_init, t_epoch_init, t_state_init, t_last_init = svh.train_block_info(size=initial_size)

    # Top summary bar (current state always visible at the top)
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

    # 1. Lines
    with gr.Group():
        gr.Markdown("### 1. Lines")
        lines_status = gr.Markdown(svh.lines_status())
        lines_box = gr.Textbox(
            label="Lines (one sentence per line)",
            value=initial_lines,
            lines=10,
            max_lines=20,
        )
        lines_count = gr.Markdown(svh.line_count_text(initial_lines))
        save_lines_btn = gr.Button("Save lines", size="sm")

    # 2. Make the clips
    with gr.Group():
        gr.Markdown("### 2. Make the clips")
        size = gr.Radio(
            choices=svh.SIZE_CHOICES,
            value=initial_size,
            label="Size (applies to steps 2 to 4)",
        )
        size_desc = gr.Markdown(svh.size_description(initial_size, initial_lines))
        clips_status = gr.Markdown(svh.clips_status(model_name=model_default, size=initial_size))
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

    # 4. Hear it
    with gr.Group():
        gr.Markdown("### 4. Hear it")
        hear_status = gr.Markdown(svh.hear_status(size=initial_size))
        hear_line = gr.Textbox(
            label="Line to hear",
            value=ah.DEFAULT_LINE,
            lines=2,
        )
        hear_btn = gr.Button("Hear the small voice now", variant="primary")
        hear_result = gr.Textbox(
            label="Result",
            interactive=False,
            lines=1,
            max_lines=3,
        )
        with gr.Row(equal_height=True):
            with gr.Column():
                before_audio = gr.Audio(label="Expressive input (before)", type="filepath", interactive=False)
            with gr.Column():
                after_audio = gr.Audio(label="Small voice (after)", type="filepath", interactive=False)
            with gr.Column():
                ref_audio = gr.Audio(value=ref_audio_init, label="Reference", type="filepath", interactive=False)
        gr.Markdown("**Last 5 exports**")
        history = gr.Dataframe(
            value=svh.trial_rows(),
            headers=["Trial", "Size", "Epoch", "When"],
            interactive=False,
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
    save_lines_btn.click(
        svh.save_lines,
        [lines_box, size],
        [lines_status, lines_count, size_desc, summary],
        api_name=False,
    )

    size.change(
        svh.on_size_change,
        [size, lines_box, model],
        [
            summary,
            size_desc,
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
        [lines_box, size, model, pitch],
        [lines_status, lines_count, size_desc, clips_status, clips_progress, summary],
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
        size,
        [train_status, train_epoch, train_state, train_last_log, summary],
        api_name=False,
    )
    stop_train_btn.click(
        svh.stop_small_training,
        size,
        [train_status, train_epoch, train_state, train_last_log, summary],
        api_name=False,
    )

    hear_btn.click(
        svh.hear_small_voice,
        [hear_line, size],
        [hear_status, before_audio, after_audio, ref_audio, hear_result, history, summary],
        api_name=False,
    )

    detail_outputs = [
        lines_status,
        size_desc,
        clips_status,
        clips_progress,
        model,
        train_status,
        train_epoch,
        train_state,
        train_last_log,
        hear_status,
        ref_audio,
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
        [size, lines_box],
        detail_outputs,
        api_name=False,
        show_progress="hidden",
    )

    gr.Timer(3).tick(
        svh.poll_progress,
        [size, model],
        [summary, clips_status, clips_progress, train_status, train_epoch, train_state, train_last_log, hear_status],
        api_name=False,
        show_progress="hidden",
    )

    ctx.demo.load(
        svh.load_page,
        [size, lines_box],
        [summary, *detail_outputs],
        api_name=False,
        show_progress="hidden",
    )
