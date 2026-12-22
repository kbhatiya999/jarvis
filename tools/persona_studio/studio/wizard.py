"""Reusable step-by-step wizard for guided Persona Studio pages (plan 111/1.12).

Draws a header listing every step on one line (tick = done, filled dot = current,
lock = blocked with a one-line reason), a "Step N of M" title, one `gr.Column` per
step so only the current step's content is visible, Back / Refresh / Next buttons
(Next stays disabled until the current step's status says done), and a `gr.State`
holding only the selected 1-based step number.

Doneness is never stored. `refresh` recomputes `status_fn(root_fn())` and returns
updates for the step state, header, title, step columns, and Back / Next buttons.
It is wired to `demo.load`, Refresh, Back, and Next inside `wizard()`, and callers
wire it after each page action via `wiz.after(event)`.
"""
from __future__ import annotations

import html as html_lib
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

import gradio as gr

from studio.steps import StepState


@dataclass(frozen=True)
class WizardStep:
    title: str
    build: Callable[[], None]


@dataclass(frozen=True)
class Wizard:
    step: gr.State
    outputs: list
    refresh: Callable[[int | None], list]
    refresh_btn: gr.Button

    def after(self, event) -> None:
        """Recompute wizard status and navigation after an action event completes."""
        event.then(self.refresh, self.step, self.outputs, api_name=False, show_progress="hidden")


def _header_html(steps: list[WizardStep], states: list[StepState], current: int) -> str:
    rows = []
    for idx, (step, state) in enumerate(zip(steps, states), start=1):
        title = html_lib.escape(step.title)
        if idx == current:
            icon, weight = "●", "font-weight:600;"
            note = "done" if state.done else state.reason
        elif state.done:
            icon, weight = "✓", "opacity:.8;"
            note = ""
        else:
            icon, weight = "🔒", "opacity:.65;"
            note = state.reason
        suffix = f' <span style="opacity:.7">— {html_lib.escape(note)}</span>' if note else ""
        rows.append(
            f'<div style="padding:3px 0;font-size:14px;{weight}">'
            f'<span style="display:inline-block;width:22px">{icon}</span>'
            f"Step {idx}: {title}{suffix}</div>"
        )
    return (
        '<div style="border:1px solid #8883;border-radius:8px;padding:10px 14px;margin-bottom:8px">'
        + "".join(rows)
        + "</div>"
    )


def wizard(
    demo: gr.Blocks,
    steps: list[WizardStep],
    status_fn: Callable[[Path], list[StepState]],
    root_fn: Callable[[], Path],
) -> Wizard:
    """Build a guided multi-step wizard in the current Gradio context.

    Does not use `gr.Walkthrough`. Call inside the target page's layout container.
    """
    if not steps:
        raise ValueError("wizard() requires at least one step.")
    total = len(steps)
    step_state = gr.State(1)
    header = gr.HTML(value=_header_html(steps, [StepState(False, "Checking…") for _ in steps], 1))
    title = gr.Markdown(f"### Step 1 of {total}: {steps[0].title}")

    columns: list[gr.Column] = []
    for idx, step in enumerate(steps, start=1):
        with gr.Column(visible=(idx == 1)) as col:
            step.build()
        columns.append(col)

    with gr.Row():
        back_btn = gr.Button("Back", interactive=False)
        refresh_btn = gr.Button("Refresh")
        next_btn = gr.Button("Next", variant="primary", interactive=False)

    outputs = [step_state, header, title, *columns, back_btn, next_btn]

    def render(current: int | None, *, advance: int = 0) -> list:
        states = status_fn(root_fn())
        if len(states) != total:
            raise ValueError(f"status_fn returned {len(states)} states for {total} steps.")
        n = max(1, min(total, int(current or 1)))
        if advance == -1 and n > 1:
            n -= 1
        elif advance == 1 and n < total and states[n - 1].done:
            n += 1
        head = _header_html(steps, states, n)
        heading = f"### Step {n} of {total}: {steps[n - 1].title}"
        col_updates = [gr.update(visible=(i == n)) for i in range(1, total + 1)]
        back_upd = gr.update(interactive=(n > 1))
        next_upd = gr.update(interactive=(n < total and states[n - 1].done))
        return [n, head, heading, *col_updates, back_upd, next_upd]

    def refresh(current: int | None) -> list:
        return render(current)

    def go_back(current: int | None) -> list:
        return render(current, advance=-1)

    def go_next(current: int | None) -> list:
        return render(current, advance=1)

    demo.load(refresh, step_state, outputs, api_name=False, show_progress="hidden")
    refresh_btn.click(refresh, step_state, outputs, api_name=False, show_progress="hidden")
    back_btn.click(go_back, step_state, outputs, api_name=False, show_progress="hidden")
    next_btn.click(go_next, step_state, outputs, api_name=False, show_progress="hidden")

    return Wizard(step=step_state, outputs=outputs, refresh=refresh, refresh_btn=refresh_btn)
