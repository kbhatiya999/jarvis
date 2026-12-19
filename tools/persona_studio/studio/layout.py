"""Navigation and split-pane layout for the studio (plan 100): grouped side navigation, one workspace at a time.

Tabs say "these are all the same kind of thing". The studio is not flat: features sit in groups (Assets, Pack, Voice Lab,
System) and a feature can have steps of its own. `Section` is one page; `sectioned` draws a navigation list of them, grouped
under headings, with the pages beside it. Pages stay mounted and are shown or hidden, so state in a page survives switching."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Callable

import gradio as gr


@dataclass(frozen=True)
class Section:
    id: str
    label: str
    group: str
    build: Callable[[], None]
    hint: str = ""  # one line under the page title: what this page is for


def grouped(sections: list[Section], group_order: list[str]) -> list[tuple[str, list[Section]]]:
    """Sections gathered under their group, groups in the given order (unknown groups last, in first-seen order)."""
    seen: dict[str, list[Section]] = {}
    for s in sections:
        seen.setdefault(s.group, []).append(s)
    order = [g for g in group_order if g in seen] + [g for g in seen if g not in group_order]
    return [(g, seen[g]) for g in order]


def sectioned(sections: list[Section], group_order: list[str], *, nav_width: int = 180, heading: bool = True) -> list[Section]:
    """Draw navigation (left) and pages (right) into the current context. Returns the sections in display order.

    Call inside a gr.Row or a gr.Sidebar-free column; the first section is shown, the rest hidden until chosen."""
    groups = grouped(sections, group_order)
    ordered = [s for _, items in groups for s in items]
    buttons: dict[str, gr.Button] = {}
    pages: dict[str, gr.Column] = {}
    with gr.Row(equal_height=False):
        with gr.Column(scale=0, min_width=nav_width):
            for group, items in groups:
                gr.Markdown(f"**{group.upper()}**", elem_classes=["studio-group"])
                for s in items:
                    buttons[s.id] = gr.Button(s.label, variant="primary" if s is ordered[0] else "secondary", size="sm")
        with gr.Column(scale=6, min_width=420):
            for s in ordered:
                with gr.Column(visible=s is ordered[0]) as page:
                    if heading:
                        gr.Markdown(f"## {s.label}" + (f"\n{s.hint}" if s.hint else ""))
                    s.build()
                pages[s.id] = page

    outputs = [pages[s.id] for s in ordered] + [buttons[s.id] for s in ordered]

    def show(chosen: str):
        return ([gr.update(visible=s.id == chosen) for s in ordered]
                + [gr.update(variant="primary" if s.id == chosen else "secondary") for s in ordered])

    for s in ordered:
        buttons[s.id].click(lambda chosen=s.id: show(chosen), None, outputs, api_name=False, show_progress="hidden")
    return ordered
