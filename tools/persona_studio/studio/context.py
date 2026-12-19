"""What the shell hands to every feature: the Blocks-level pieces more than one tab uses."""
from __future__ import annotations

from dataclasses import dataclass

import gradio as gr


@dataclass
class Context:
    demo: gr.Blocks
    persona: gr.Dropdown  # the persona picker above the tabs (Media, Manifest, Export read it)
    first_persona: str | None  # its initial value
    bench: gr.State  # the workbench list: Sources fills it, Media reads it
    bench_item: gr.Dropdown  # the workbench picker: Media renders it in its tab, Sources updates its choices
