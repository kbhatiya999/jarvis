"""Panel: trials, side-by-side recipes with ratings (plan 99/1.4)."""
from __future__ import annotations

import gradio as gr

from core import trials as trials_core
from features.voice import common
from features.voice import handlers_trials as h
from features.voice.handlers_engine import model_choices
from studio.context import Context
from studio.ui_kit import path_box, result_box


def build(ctx: Context) -> None:
    gr.Markdown("### Trials\nSay the same lines with up to 4 recipes (reference x model x settings) and compare. "
                "Files go to `work/voice/trials/<timestamp>/`.")
    lines = gr.Textbox(value=h.default_lines(), lines=3, label=f"Lines to say (one per row, at most {trials_core.MAX_LINES})")
    refs = common.ref_choices()
    active = next(iter(h.refs_core.read_active(h.paths.VOICE_ACTIVE)), None)
    first_ref = active if active in refs else (refs[0] if refs else None)
    models = model_choices()
    slots, inputs = [], [lines]
    go = gr.Button("Render the recipes", variant="primary")
    result = result_box()
    folder = gr.State("")
    outs, rate_widgets = [result, folder], []
    with gr.Row(equal_height=False):  # one column per recipe: its settings on top, its result right under it, so the columns compare
        for i in range(h.SLOTS):
            with gr.Column(min_width=260):
                gr.Markdown(f"**Recipe r{i + 1}**")
                en = gr.Checkbox(value=i == 0, label="use this recipe")
                ref = gr.Dropdown(refs, value=first_ref, label="reference clip", allow_custom_value=False)
                model = gr.Dropdown(models, value=common.current_model(), allow_custom_value=True, label="model")
                with gr.Accordion("settings", open=False):
                    ex = gr.Slider(0, 2, step=0.05, value=0.1, label="exaggeration")
                    cfg = gr.Slider(0, 1, step=0.05, value=0.5, label="cfg_weight")
                    temp = gr.Slider(0.05, 2, step=0.05, value=0.8, label="temperature")
                    seed = gr.Number(value=-1, precision=0, label="seed (-1 random)")
                slots.append((en, ref, model, ex, cfg, temp, seed))
                inputs += [en, ref, model, ex, cfg, temp, seed]
                gr.Markdown(f"**Result r{i + 1}**")
                players = [gr.Audio(label=f"r{i + 1} line {j + 1}", type="filepath") for j in range(trials_core.MAX_LINES)]
                info = path_box(f"r{i + 1}: files, settings, render time, command", lines=6)
                stars = gr.Radio([1, 2, 3, 4, 5], label="sounds like me (1 = not at all, 5 = exactly)")
                note = gr.Textbox(label="note")
                save = gr.Button("Save rating")
                outs += [*players, info]
                rate_widgets.append((stars, note, save))
    gr.Markdown("**Past trials**, best rated first: which recipe wins.")
    table = gr.Dataframe(value=h.trials_table, headers=trials_core.TABLE_HEADERS, interactive=False, wrap=True, max_chars=None, max_height=360)
    outs.append(table)
    go.click(h.trials_render, inputs, outs, api_name="ui_voice_trials_render")
    for i, (stars, note, save) in enumerate(rate_widgets):
        save.click(lambda f, r, n, slot=i + 1: h.trials_rate(f, slot, r, n), [folder, stars, note], [result, table],
                   api_name=f"ui_voice_trials_rate_{i + 1}")
    gr.Button("Refresh the table").click(h.trials_table, None, table, api_name="ui_voice_trials_table")
