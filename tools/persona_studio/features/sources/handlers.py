"""Sources tab handlers: local file import into the workbench."""
from __future__ import annotations

import shutil
from dataclasses import asdict
from pathlib import Path

import gradio as gr

from core import sources
from studio import paths
from studio.filelog import FileLog


def do_import_local(files, credit: str, source_url: str, bench: list[dict]):
    added = []
    for f in files or []:
        path = f if isinstance(f, str) else f.name
        dest = paths.WORK / "local" / Path(path).name
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(path, dest)
        FileLog("sources")("create", dest, "imported into the workbench")
        added.append(asdict(sources.import_local(dest, credit, source_url)))
    bench = bench + added
    return bench, f"Imported {len(added)} local file(s) as user-local.", gr.update(choices=bench_choices(bench))


def bench_choices(bench: list[dict]) -> list[tuple[str, int]]:
    return [(f"{a['title']} [{a['license']}]", i) for i, a in enumerate(bench)]
