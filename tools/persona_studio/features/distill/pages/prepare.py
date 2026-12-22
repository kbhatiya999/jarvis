"""Page V1 Prepare (plan 111/1.12a): engines, base files, and the voice model."""
from __future__ import annotations

import gradio as gr

from features.distill import handlers as h
from studio.steps import status_prepare
from studio.ui_kit import path_box, result_box
from studio.wizard import WizardStep, wizard


def build_prepare(ctx, loads: list) -> None:
    """Build guided page V1 Prepare using the shared wizard helper."""
    events: list = []
    status_boxes: list[tuple] = []

    def step_engines() -> None:
        gr.Markdown("Install the two tools this Mac needs to convert and train speech. This only needs to happen once.")
        go = gr.Button("Set up both engines", variant="primary")
        progress = result_box("Progress", lines=4)
        status = path_box("What exists now", lines=8)
        status_boxes.append((h.engine_report, status))
        loads.append((h.engine_report, status))
        events.append(go.click(h.prepare_setup_both_engines, None, [progress, status], api_name=False))

    def step_base_files() -> None:
        gr.Markdown("Download the shared base files needed before converting or training.")
        go = gr.Button("Download the base files", variant="primary")
        out = result_box("What happened", lines=4)
        status = path_box("Base files present", lines=6)
        status_boxes.append((h.prepare_base_status, status))
        loads.append((h.prepare_base_status, status))
        events.append(go.click(h.prepare_download_base_files, None, [out, status], api_name=False))

    def step_model() -> None:
        gr.Markdown("Upload the zip file for your voice model and give it a short name. It stays on this Mac.")
        name = gr.Textbox(label="Name for this voice model (letters, digits, - and _)")
        zip_up = gr.File(label="Upload the .zip file", file_types=[".zip"], type="filepath")
        go = gr.Button("Add the model", variant="primary")
        out = result_box("What happened", lines=4)
        models = path_box("Models already added", lines=4)
        status_boxes.append((h.prepare_models_text, models))
        loads.append((h.prepare_models_text, models))
        events.append(go.click(h.prepare_add_model_zip, [name, zip_up], [out, models], api_name=False))

    wiz = wizard(
        ctx.demo,
        [
            WizardStep("Set up the engines", step_engines),
            WizardStep("Get the base files", step_base_files),
            WizardStep("Add your voice model", step_model),
        ],
        status_prepare,
        h.root,
    )
    for ev in events:
        wiz.after(ev)

    outs = [box for _, box in status_boxes]
    wiz.refresh_btn.click(
        lambda: tuple(fn() for fn, _ in status_boxes),
        None,
        outs,
        api_name=False,
        show_progress="hidden",
    )
