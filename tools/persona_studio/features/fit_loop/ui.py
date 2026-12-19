"""Fit and Loop tab layout and wiring."""
from __future__ import annotations

import gradio as gr

from core import upscale
from features.fit_loop.handlers import AI_NOTE, AI_OK, DERIVED_BY, LICENSES, fl_fit, fl_loop, fl_save
from studio.context import Context
from studio.personas import PURPOSES, local_persona_ids
from studio.ui_kit import phone_html


def build(ctx: Context) -> None:
    gr.Markdown("**Local, not AI-generated.** Keeps the real photo's pixels: crop, upscale, denoise, background extension from the "
                "photo's own edges, and a seamless breathing/shimmer loop. No generated faces, no blink, no mouth motion.\n\n"
                f"`derivedBy: {DERIVED_BY}`. Fan media (`user-local`) is saved only to `tools/persona_studio/work/` or a `*-local` persona.")
    fl_image = gr.Image(type="filepath", label="Still to fit")
    with gr.Row():
        fl_target = gr.Radio(["outer", "inner", "both"], value="both", label="Target (outer 9:16 1080x1920, inner 4:5 1080x1350)")
        fl_dest = gr.Dropdown(["work"] + local_persona_ids(), value="work", label="Save to (work/ or a *-local persona)")
        fl_stem = gr.Textbox(label="Output name (optional)")
    with gr.Row():
        fl_x0 = gr.Slider(0, 1, 0.35, step=0.01, label="Face box x0 (fraction of the picture)")
        fl_y0 = gr.Slider(0, 1, 0.12, step=0.01, label="Face box y0")
        fl_x1 = gr.Slider(0, 1, 0.70, step=0.01, label="Face box x1")
        fl_y1 = gr.Slider(0, 1, 0.32, step=0.01, label="Face box y1")
        fl_faceh = gr.Slider(0.12, 0.33, 0.27, step=0.01, label="Preferred face height (share of master)")
    with gr.Row():
        fl_credit = gr.Textbox(label="Credit (required)")
        fl_license = gr.Dropdown(LICENSES, value="user-local", label="License (required)")
        fl_url = gr.Textbox(label="Source URL (required)")
    with gr.Row():
        fl_ai = gr.Checkbox(value=False, interactive=AI_OK, label="AI upscale (Real-ESRGAN, local)",
                            info="General model, blended with the plain upscale; the result is marked ai: true." if AI_OK else "Unavailable: " + AI_NOTE)
        fl_ai_strength = gr.Slider(0, 1, upscale.DEFAULT_STRENGTH, step=0.05, interactive=AI_OK, label="AI strength (1 = all AI, lower keeps grain)")
    with gr.Row():
        fl_seconds = gr.Slider(2, 4, 3, step=0.5, label="Loop length (s, 12 fps)")
        fl_purpose = gr.Dropdown(PURPOSES, value="wake_greeting", label="Slot / purpose (loop and stills)")
    with gr.Row():
        fl_fit_btn = gr.Button("Fit", variant="primary")
        fl_loop_btn = gr.Button("Make loop")
        fl_save_btn = gr.Button("Copy into the *-local persona")
    fl_report = gr.Textbox(label="Size budget (KB), face box after fitting, seam", lines=7)
    with gr.Row():
        fl_outer = gr.HTML(phone_html(None, "outer", "outer 1080x2364"))
        fl_inner = gr.HTML(phone_html(None, "inner", "inner 2076x2152"))
        fl_loop_view = gr.HTML(phone_html(None, "outer", "loop"))
    fl_msg = gr.Markdown()
    fl_state = gr.State({})

    fl_face = [fl_x0, fl_y0, fl_x1, fl_y1]
    fl_prov = [fl_credit, fl_license, fl_url, fl_dest]
    fl_fit_btn.click(fl_fit, [fl_image, fl_target] + fl_face + [fl_faceh] + fl_prov + [fl_stem, fl_ai, fl_ai_strength],
                     [fl_outer, fl_inner, fl_report, fl_state], api_name="ui_fit")
    fl_loop_btn.click(fl_loop, [fl_image, fl_state] + fl_face + [fl_seconds] + fl_prov + [fl_purpose],
                      [fl_loop_view, fl_report, fl_state], api_name="ui_loop")
    fl_save_btn.click(fl_save, [fl_state, fl_dest, fl_purpose, fl_purpose], fl_msg, api_name="ui_fit_save")
