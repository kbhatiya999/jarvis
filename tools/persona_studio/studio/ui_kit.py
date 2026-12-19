"""Gradio/HTML helpers shared by features."""
from __future__ import annotations

import base64
import html as html_lib
from pathlib import Path

import gradio as gr

from studio import ledger


def data_uri(path: str) -> str:
    mime = "image/webp" if path.endswith(".webp") else "image/png"
    return f"data:{mime};base64,{base64.b64encode(Path(path).read_bytes()).decode()}"


def phone_html(path: str | None, kind: str, caption: str) -> str:
    """The picture as the stage shows it: filled and cropped from the top, with the 12 percent edge guide.

    outer: 1080x2364 (tall column); inner: 2076x2152 (near square)."""
    ratio, width = ((1080 / 2364), 190) if kind == "outer" else ((2076 / 2152), 300)
    h = round(width / ratio)
    img = (f'<img src="{data_uri(path)}" style="width:100%;height:100%;object-fit:cover;object-position:top center">'
           if path else '<div style="color:#888;padding:12px;font:12px sans-serif">no result yet</div>')
    guide = ('<div style="position:absolute;inset:12%;border:1px dashed rgba(255,214,10,.8);pointer-events:none"></div>'
             '<div style="position:absolute;left:0;right:0;top:0;height:7%;background:rgba(0,0,0,.35);pointer-events:none"></div>'
             '<div style="position:absolute;left:0;right:0;bottom:0;height:14%;background:rgba(0,0,0,.35);pointer-events:none"></div>')
    return (f'<div style="display:inline-block;margin:6px;text-align:center;font:12px sans-serif">'
            f'<div style="position:relative;width:{width}px;height:{h}px;border:6px solid #222;border-radius:26px;'
            f'overflow:hidden;background:#111">{img}{guide if path else ""}</div>'
            f'<div style="margin-top:4px">{html_lib.escape(caption)}</div></div>')


def result_box(label: str = "What happened", lines: int = 4) -> gr.Textbox:
    """A read-only, copyable box for result lines: long absolute paths wrap and are never cut."""
    return gr.Textbox(label=label, lines=lines, max_lines=40, interactive=False, buttons=["copy"])


def path_box(label: str, value: str = "", lines: int = 2) -> gr.Textbox:
    """A read-only, copyable box for one or more full paths."""
    return gr.Textbox(value=value, label=label, lines=lines, max_lines=30, interactive=False, buttons=["copy"])


def ledger_panel(feature: str | None = None, n: int = 200) -> gr.Dataframe:
    """The file ledger as a table, newest first, full paths wrapped never truncated (plan 99/1.1).

    `feature` limits it to one feature's entries; with None every feature shows and a filter box appears."""
    with gr.Accordion("File ledger: every file created, updated, moved or deleted", open=feature is None):
        gr.Markdown(f"Reads `{ledger.ledger_path()}`." + (f" Showing only the `{feature}` feature." if feature else ""))
        filt = gr.Textbox(label="Only this feature (blank = all)", value="") if feature is None else None
        table = gr.Dataframe(value=lambda: ledger.rows(n, feature=feature), headers=ledger.HEADERS, interactive=False,
                             wrap=True, max_chars=None, max_height=420, column_widths=["9%", "6%", "40%", "6%", "8%", "20%", "11%"])
        refresh = gr.Button("Refresh ledger")

    def reload(name: str = ""):
        return ledger.rows(n, feature=feature or (name.strip() or None))

    if filt is not None:
        refresh.click(reload, filt, table, api_name=False)
        filt.submit(reload, filt, table, api_name=False)
    else:
        refresh.click(reload, None, table, api_name=False)
    return table
