"""The contract of a feature: a folder features/<id>/ whose feature.py exports one FEATURE."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Callable

from studio.context import Context


@dataclass(frozen=True)
class Feature:
    id: str
    title: str  # the tab label
    order: int  # tabs are sorted by (order, id)
    build: Callable[[Context], None]  # called inside the feature's gr.Tab
    api: Callable[[], None] | None = None  # called inside the Blocks to register script endpoints (gr.api)
    group: str = "Other"  # the heading it sits under in the navigation (studio/layout.py)
    hint: str = ""  # one line under the page title
    beta: str = "hide"  # "show" or "hide" in the beta profile (plan 146/1.2)
