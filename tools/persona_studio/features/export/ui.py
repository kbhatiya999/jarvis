"""Export tab layout and wiring."""
from __future__ import annotations

import gradio as gr

from features.export.handlers import export_pack
from studio.context import Context


def build(ctx: Context) -> None:
    bundled = gr.Checkbox(value=True, label="Bundled pack (5 MB limit, refuses user-local; unchecked = imported pack 300 MB total, 40 MB/clip)")
    export_btn = gr.Button("Validate and build zip", variant="primary")
    report = gr.Textbox(label="Validation and size budget", lines=10)
    download = gr.File(label="Download zip")
    export_btn.click(export_pack, [ctx.persona, bundled], [report, download], api_name="ui_export")
