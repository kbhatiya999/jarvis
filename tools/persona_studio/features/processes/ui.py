"""Processes tab layout and wiring."""
from __future__ import annotations

import gradio as gr

from features.processes.handlers import HEADERS, kill_leftovers, kill_selected, view
from studio.context import Context


def build(ctx: Context) -> None:
    summary = gr.Markdown()
    bars = gr.HTML()
    pick = gr.CheckboxGroup([], label="Tick to stop")
    with gr.Row():
        kill = gr.Button("Stop ticked", variant="stop")
        sweep = gr.Button("Stop all leftovers")
        refresh = gr.Button("Refresh")
    message = gr.Markdown()
    table = gr.Dataframe(headers=HEADERS, interactive=False, wrap=True, max_height=420)

    def update(selected):
        head, drawing, rows, choices, keep = view(selected)
        return head, drawing, rows, gr.update(choices=choices, value=keep)

    outs = [summary, bars, table, pick]
    ctx.demo.load(update, pick, outs, api_name=False)
    refresh.click(update, pick, outs, api_name=False)
    gr.Timer(5).tick(update, pick, outs, api_name=False, show_progress="hidden")
    kill.click(kill_selected, pick, message, api_name=False).then(update, pick, outs, api_name=False)
    sweep.click(kill_leftovers, None, message, api_name=False).then(update, pick, outs, api_name=False)
