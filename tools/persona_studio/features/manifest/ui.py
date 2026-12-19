"""Manifest tab layout and wiring."""
from __future__ import annotations

import gradio as gr

from features.manifest.handlers import MAX_LENSES, load_manifest_fields, save_manifest_fields
from studio.context import Context


def build(ctx: Context) -> None:
    m_name = gr.Textbox(label="Name")
    m_dark = gr.Checkbox(label="Dark theme")
    m_colors = gr.Code(language="json", label="tokens.colors (#RRGGBB or #RRGGBBAA)")
    with gr.Row():
        m_body = gr.Radio(["sans", "serif", "mono"], label="Body style")
        m_font = gr.Textbox(label="Display font file name (pack font)")
    m_shape = gr.Textbox(label="tokens.shape (JSON numbers)")
    m_style = gr.Textbox(label="coach.styleInstructions (2 to 3 sentences)", lines=3)
    m_lenses = gr.Textbox(label=f"coach.decisionLenses (one per line, max {MAX_LENSES})", lines=5)
    m_lines = gr.Code(language="json", label="coach.linesByPurpose")
    with gr.Row():
        m_load = gr.Button("Reload from disk")
        m_save = gr.Button("Save persona.json", variant="primary")
    m_msg = gr.Markdown()

    m_fields = [m_name, m_dark, m_colors, m_body, m_font, m_shape, m_style, m_lenses, m_lines]
    for trigger in (m_load.click, ctx.persona.change):
        trigger(load_manifest_fields, ctx.persona, m_fields, api_name=False)
    m_save.click(save_manifest_fields, [ctx.persona] + m_fields, m_msg, api_name="ui_save_manifest")
    if ctx.first_persona:
        ctx.demo.load(load_manifest_fields, ctx.persona, m_fields, api_name=False)
