"""Sources tab layout and wiring."""
from __future__ import annotations

import gradio as gr

from features.sources.handlers import do_import_local
from studio.context import Context


def build(ctx: Context) -> None:
    files = gr.File(file_count="multiple", label="Import local files (user-local)")
    with gr.Row():
        l_credit = gr.Textbox(label="Credit for local files")
        l_url = gr.Textbox(label="Source URL (optional)")
        import_btn = gr.Button("Import local", variant="primary")
    src_msg = gr.Markdown()

    bench = ctx.bench
    import_btn.click(do_import_local, [files, l_credit, l_url, bench], [bench, src_msg, ctx.bench_item], api_name="ui_import_local")
