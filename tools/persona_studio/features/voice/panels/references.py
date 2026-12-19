"""Panel: the reference lab (plan 99/1.2)."""
from __future__ import annotations

import gradio as gr

from features.voice import common
from features.voice import handlers_refs as h
from studio.context import Context
from studio.ui_kit import path_box, result_box


def build(ctx: Context) -> None:
    gr.Markdown("### Reference lab\nThe clips the voice is cloned from, in `work/voice/ref`. Every edit makes a NEW file; "
                "no source is ever overwritten.")
    table = gr.Dataframe(value=h.refs_table, headers=h.REF_HEADERS, interactive=False, wrap=True, max_chars=None, max_height=300)
    choices = common.ref_choices()
    with gr.Row():
        source = gr.Dropdown(choices, label="Reference to edit (full path)", scale=3, allow_custom_value=False)
        reload_btn = gr.Button("Refresh table", scale=1)
    note = gr.Markdown(h.refs_multi_note)
    result = result_box()
    command = path_box("The exact command that ran (copy it to repeat it)", lines=3)

    with gr.Accordion("Upload a new reference", open=False):
        up_file = gr.File(label="Audio file (wav is copied unchanged; other formats are converted with ffmpeg)", type="filepath")
        up_name = gr.Textbox(label="Save as (name only, becomes <name>.wav in work/voice/ref)")
        up_text = gr.Textbox(label="What is said in it (optional, saved next to it as <name>.txt)", lines=2)
        up_btn = gr.Button("Upload")
    with gr.Accordion("Trim into a new file", open=False):
        with gr.Row():
            t_start = gr.Number(value=0, label="Start (seconds)")
            t_end = gr.Number(value=0, label="End (seconds, 0 = to the end)")
            t_name = gr.Textbox(label="New file name")
        t_btn = gr.Button("Trim into a new file")
    with gr.Accordion("Normalise loudness into a new file", open=False):
        n_name = gr.Textbox(label="New file name")
        n_btn = gr.Button("Normalise into a new file")
    with gr.Accordion("Transcript of the selected reference", open=False):
        tr_text = gr.Textbox(label="Transcript (saved as <name>.txt next to the wav)", lines=3)
        tr_btn = gr.Button("Save transcript")
    with gr.Accordion("Active references and concatenation", open=True):
        active = gr.CheckboxGroup(common.ref_choices(), label="Active reference(s): Say a line, Build dataset and the Trials default use these",
                                  value=lambda: [p for p in common.ref_choices() if p in h.refs_core.read_active(h.paths.VOICE_ACTIVE)])
        with gr.Row():
            act_btn = gr.Button("Save the active list", variant="primary")
            cat_name = gr.Textbox(label="Concatenate the ticked clips into a new file named")
            cat_btn = gr.Button("Concatenate selected")

    edit_outs = [result, command, table, source, active]  # what each editing handler fills: the line, the command, then refresh()
    up_btn.click(h.refs_upload, [up_file, up_name, up_text], edit_outs, api_name="ui_voice_ref_upload")
    t_btn.click(h.refs_trim, [source, t_start, t_end, t_name], edit_outs, api_name="ui_voice_ref_trim")
    n_btn.click(h.refs_normalise, [source, n_name], edit_outs, api_name="ui_voice_ref_normalise")
    cat_btn.click(h.refs_concat, [active, cat_name], edit_outs, api_name="ui_voice_ref_concat")
    tr_btn.click(h.refs_save_transcript, [source, tr_text], [result, table], api_name="ui_voice_ref_transcript")
    act_btn.click(h.refs_set_active, [active], [result, table], api_name="ui_voice_ref_active").then(
        lambda: h.refs_multi_note(), None, note, api_name=False)
    source.change(h.refs_load_transcript, source, tr_text, api_name=False)
    reload_btn.click(h.refresh, None, [table, source, active], api_name="ui_voice_ref_list")
