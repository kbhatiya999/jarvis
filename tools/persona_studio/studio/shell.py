"""The shell (plan 100): a left navigation grouped by purpose, one workspace, and a right pane that shows what the studio just did."""
from __future__ import annotations

import gradio as gr

from studio import ledger
from studio.context import Context
from studio.layout import Section, sectioned
from studio.personas import persona_ids
from studio.profile import is_beta
from studio.registry import discover

GROUP_ORDER = ["Audio", "Assets", "Pack", "Voice Lab", "System"]
CSS = """
.studio-group { margin: 14px 0 2px 2px; opacity: .65; letter-spacing: .08em; font-size: 12px; }
.studio-group p { margin: 0; }
"""


def build_app() -> gr.Blocks:
    beta = is_beta()  # plan 146/1.2: beta omits the persona picker, Recent panel, and hidden features
    ids = [] if beta else persona_ids()
    first = "mj" if "mj" in ids else (ids[0] if ids else None)
    all_features = discover()
    with gr.Blocks(title="Jarvis Persona Studio") as demo:
        bench = gr.State([])
        if beta:
            persona = gr.Dropdown([], value=None, label="Working on", render=False)
        else:
            with gr.Sidebar(label="Context", position="right", open=True, width=320):
                gr.Markdown("### Persona")
                persona = gr.Dropdown(ids, value=first, label="Working on")
                gr.Markdown("### What the studio just did\nNewest first. Hover for the full path.")
                recent = gr.HTML(value=lambda: ledger.recent_html(12), max_height=520)
                gr.Timer(5).tick(lambda: ledger.recent_html(12), None, recent, api_name=False, show_progress="hidden")
        gr.Markdown("# Jarvis voice workshop\nHelp train a small voice by listening." if is_beta() else "# Jarvis Persona Studio\nOpenly licensed media only; credit, licence and source URL are required for every asset.")  # 146/1.3
        bench_item = gr.Dropdown([], type="index", label="Workbench asset", render=False)
        ctx = Context(demo=demo, persona=persona, first_persona=first, bench=bench, bench_item=bench_item)
        sections = [Section(f.id, f.title, f.group, (lambda f=f: f.build(ctx)), f.hint) for f in all_features]
        sectioned(sections, GROUP_ORDER)
        for feature in all_features:
            if feature.api:
                feature.api()
    return demo
