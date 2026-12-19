"""Panel: the dataset browser (plan 99/1.6)."""
from __future__ import annotations

import gradio as gr

from features.voice import common
from features.voice import handlers_dataset as h
from studio.context import Context
from studio.ui_kit import path_box, result_box


def build(ctx: Context) -> None:
    gr.Markdown("### Dataset browser\nLook at, listen to and clean the clips. Tick the `pick` box of the clips an action should use; "
                "click a row to play it.")
    with gr.Row():
        root = gr.Dropdown(h.roots(), value=h.roots()[0], label="Dataset folder (full path)", scale=4)
        load_btn = gr.Button("Load", scale=1)
    where = path_box("Files of this dataset", lines=3)
    totals = gr.JSON(label="Totals")
    table = gr.Dataframe(value=[], headers=h.HEADERS, datatype=h.DATATYPES, type="array", interactive=True, wrap=True,
                         max_chars=None, max_height=420, static_columns=list(range(1, len(h.HEADERS))))
    player = gr.Audio(label="Selected clip", type="filepath")
    playing = path_box("Playing", lines=2)
    with gr.Row():
        good_btn = gr.Button("Mark good")
        bad_btn = gr.Button("Mark bad")
        clear_btn = gr.Button("Clear mark")
        rebuild_btn = gr.Button("Rebuild metadata (drop rows with no wav)")
    with gr.Row():
        confirm = gr.Checkbox(value=False, label="I confirm: delete or replace the picked clips (exact paths are shown first)")
        delete_btn = gr.Button("Delete picked clips", variant="stop")
        regen_btn = gr.Button("Regenerate picked clips (synthetic dataset only)")
    result = result_box()
    outs = [result, table, totals, where]
    ctx.demo.load(h.scan, root, [table, totals, where], api_name=False)
    load_btn.click(h.scan, root, [table, totals, where], api_name="ui_voice_ds_load")
    root.change(h.scan, root, [table, totals, where], api_name=False)
    table.select(h.select_clip, table, [player, playing], api_name=False)
    good_btn.click(lambda r, t: h.mark(r, t, "good"), [root, table], outs, api_name="ui_voice_ds_good")
    bad_btn.click(lambda r, t: h.mark(r, t, "bad"), [root, table], outs, api_name="ui_voice_ds_bad")
    clear_btn.click(lambda r, t: h.mark(r, t, "clear"), [root, table], outs, api_name="ui_voice_ds_clear")
    rebuild_btn.click(h.rebuild, root, outs, api_name="ui_voice_ds_rebuild")
    delete_btn.click(h.delete, [root, table, confirm], outs, api_name="ui_voice_ds_delete")
    regen_btn.click(h.regenerate, [root, table, confirm], outs, api_name="ui_voice_ds_regenerate")
