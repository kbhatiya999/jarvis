"""Script endpoints of the Sources feature (plan 77/1.7): api_import_local."""
from __future__ import annotations

import shutil
from dataclasses import asdict
from pathlib import Path

import gradio as gr

from core import sources
from studio import paths
from studio.filelog import FileLog


def api_import_local(path: str, credit: str = "", source_url: str = "") -> dict:
    """Take a local file as user-local."""
    src = Path(path).expanduser()
    if not src.is_file():
        raise gr.Error(f"No such file: {path}")
    dest = paths.WORK / "local" / src.name
    dest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(src, dest)
    FileLog("sources")("create", dest, "imported into the workbench")
    return asdict(sources.import_local(dest, credit, source_url))


ENDPOINTS = (api_import_local,)


def register() -> None:
    """Call inside the Blocks context."""
    for fn in ENDPOINTS:
        gr.api(fn, api_name=fn.__name__)
