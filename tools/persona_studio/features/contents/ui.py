"""Pack contents tab: the tree, the phone's copy beside it, and a preview of the chosen file."""
from __future__ import annotations

import gradio as gr

from features.contents.handlers import files, folder_tree, phone_tree
from studio import paths
from studio.context import Context
from studio.ui_kit import phone_html

PICTURES = (".webp", ".png", ".jpg", ".jpeg")
SOUNDS = (".ogg", ".wav", ".mp3", ".opus")
VIDEOS = (".mp4", ".webm")


def show(persona_id: str, rel: str | None):
    """(picture, video, audio, text) updates for one file; only the matching one is visible."""
    path = paths.PERSONAS / persona_id / rel if persona_id and rel else None
    ext = path.suffix.lower() if path and path.is_file() else ""
    picture = video = audio = text = None
    if ext in PICTURES:
        picture = phone_html(str(path), "outer", "folded") + phone_html(str(path), "inner", "unfolded")
    elif ext in VIDEOS:
        video = str(path)
    elif ext in SOUNDS:
        audio = str(path)
    elif ext in (".json", ".md", ".txt"):
        text = path.read_text(encoding="utf-8", errors="replace")[:20000]
    return tuple(gr.update(value=v, visible=v is not None) for v in (picture, video, audio, text))


def load(persona_id: str):
    if not persona_id:
        return "Pick a persona.", "", gr.update(choices=[], value=None)
    return folder_tree(persona_id), phone_tree(persona_id), gr.update(choices=files(persona_id), value=None)


def build(ctx: Context) -> None:
    with gr.Column():
        tree = gr.Code(label="Folder (the persona picked in Working on)", language=None, interactive=False, max_lines=40)
        phone = gr.Code(label="Inside the app's pack", language=None, interactive=False, max_lines=40)
    refresh = gr.Button("Refresh")
    pick = gr.Dropdown([], label="Show or play a file", interactive=True)
    picture = gr.HTML(visible=False)
    video = gr.Video(visible=False, autoplay=True, loop=True)
    audio = gr.Audio(visible=False, type="filepath")
    text = gr.Code(visible=False, language=None, max_lines=40, interactive=False)

    outs = [tree, phone, pick]
    for trigger in (refresh.click, ctx.persona.change):
        trigger(load, ctx.persona, outs, api_name=False)
    ctx.demo.load(load, ctx.persona, outs, api_name=False)
    pick.change(show, [ctx.persona, pick], [picture, video, audio, text], api_name=False)
