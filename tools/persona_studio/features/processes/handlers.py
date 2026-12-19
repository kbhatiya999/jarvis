"""Processes tab (plan 102/1.7): totals, bars, table and stopping."""
from __future__ import annotations

import html
import os

from core import processes

HEADERS = ["PID", "Parent", "What", "CPU %", "RAM MB", "Running for", "Command"]


def _bar(value: float, top: float, colour: str) -> str:
    width = 0 if top <= 0 else min(100, 100 * value / top)
    return (f'<div style="background:#8883;border-radius:4px;height:8px;width:140px">'
            f'<div style="background:{colour};height:8px;border-radius:4px;width:{width:.0f}%"></div></div>')


def chart(found: list[processes.Proc]) -> str:
    top_ram = max((p.ram_mb for p in found), default=0)
    rows = "".join(
        f"<tr><td>{p.pid}</td><td>{html.escape(p.state)}</td><td>{_bar(p.ram_mb, top_ram, '#4c8bf5')}</td><td>{p.ram_mb:.0f} MB</td>"
        f"<td>{_bar(p.cpu, 100, '#f5a14c')}</td><td>{p.cpu:.0f}% CPU</td></tr>" for p in found)
    return f'<table style="font:12px sans-serif;border-spacing:8px 2px">{rows}</table>'


def label(p: processes.Proc) -> str:
    return f"{p.pid} · {p.state} · {p.ram_mb:.0f} MB · {p.command[-70:]}"


def view(selected: list[int] | None):
    """(summary, bars, table rows, choices, still selected)."""
    me = os.getpid()
    found = processes.scan(me)
    left = [p for p in found if p.state in ("orphan", "other studio")]
    summary = (f"**{len(found)}** processes · **{sum(p.ram_mb for p in found):.0f} MB** RAM · "
               f"**{sum(p.cpu for p in found):.0f}%** CPU · **{len(left)}** left over · {processes.gpu()}")
    table = [[p.pid, p.ppid, p.state, p.cpu, p.ram_mb, p.age, p.command] for p in found]
    choices = [(label(p), p.pid) for p in found if p.pid != me]
    keep = [pid for pid in selected or [] if pid in {c[1] for c in choices}]
    return summary, chart(found), table, choices, keep


def kill_selected(selected: list[int] | None) -> str:
    if not selected:
        return "Nothing is ticked."
    ended = processes.stop(selected, os.getpid())
    return f"Stopped: {', '.join(map(str, ended))}" if ended else "Those processes had already ended."


def kill_leftovers() -> str:
    me = os.getpid()
    left = [p.pid for p in processes.scan(me) if p.state in ("orphan", "other studio")]
    return kill_selected(left) if left else "There are no leftovers."
