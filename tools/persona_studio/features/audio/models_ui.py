"""The Audio -> Models page (plan 111/1.18): classify audio model types and open local drop folders in Finder."""
from __future__ import annotations

import os
import subprocess
from pathlib import Path

import gradio as gr

from features.audio.models_catalog import PURPOSES, Purpose

MODELS_ROOT = Path(__file__).resolve().parents[2] / "models"


def ensure_folders(root: Path | None = None) -> list[Path]:
    """Create the top-level models folder and one subfolder per purpose (mkdir only)."""
    base = MODELS_ROOT if root is None else root
    base.mkdir(parents=True, exist_ok=True)
    folders: list[Path] = []
    for purpose in PURPOSES:
        folder = base / purpose.slug
        folder.mkdir(parents=True, exist_ok=True)
        folders.append(folder)
    return folders


def _human_size(num_bytes: int) -> str:
    size = float(num_bytes)
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if size < 1024 or unit == "TB":
            return f"{size:.0f} B" if unit == "B" else f"{size:.1f} {unit}"
        size /= 1024
    return f"{num_bytes} B"


def list_folder_files(folder: Path) -> str:
    """List regular file names and sizes directly inside one purpose folder (never reads file contents)."""
    if not folder.is_dir():
        return "_Folder does not exist yet._"
    entries: list[tuple[str, int]] = []
    try:
        with os.scandir(folder) as it:
            for entry in it:
                try:
                    if entry.is_file(follow_symlinks=False):
                        entries.append((entry.name, entry.stat(follow_symlinks=False).st_size))
                except OSError:
                    continue
    except OSError as exc:
        return f"_Could not read folder: {exc}_"
    if not entries:
        return "_No files yet — drop downloaded model files into this folder._"
    entries.sort(key=lambda item: item[0].lower())
    return "\n".join(f"- `{name}` ({_human_size(size)})" for name, size in entries)


def open_in_finder(folder: Path) -> str:
    """Ensure the folder exists and open it in macOS Finder."""
    try:
        folder.mkdir(parents=True, exist_ok=True)
        proc = subprocess.run(["open", str(folder)], check=False, capture_output=True, text=True)
    except OSError as exc:
        return f"_Could not open Finder: {exc}_"
    if proc.returncode != 0:
        detail = (proc.stderr or "").strip() or f"exit {proc.returncode}"
        return f"_Could not open Finder ({detail})._"
    return ""


def _esc(text: str) -> str:
    return text.replace("|", "\\|").replace("\n", " ")


def _options_table(purpose: Purpose) -> str:
    lines = [
        "| Name | Architecture family | Rough size | Runs where | Licence note | Search for |",
        "| --- | --- | --- | --- | --- | --- |",
    ]
    for opt in purpose.options:
        lines.append(
            f"| {_esc(opt.name)} | {_esc(opt.architecture)} | {_esc(opt.rough_size)} "
            f"| {_esc(opt.runs_where)} | {_esc(opt.licence)} | {_esc(opt.search_for)} |"
        )
    return "\n".join(lines)


def build(ctx) -> None:
    gr.Markdown(
        "This page groups audio models by purpose so you can compare options and pick the right ones to try for this project. "
        "Nothing downloads from this page; curated models on **Audio → Audition** can be downloaded in place when you click **Download**. "
        "Files live under `models/<purpose>/<option-id>/`, named recipes under `recipes/`, reference helper caches under `reference/_cache/`, and generated Audition/Small voice outputs under `generated/`. "
        "Facts marked `known` were lightly checked on 2026-12-22, and anything marked `unverified` should be confirmed on the model card before use."
    )

    with gr.Row():
        open_root_btn = gr.Button("Open the models folder", variant="primary", size="sm")
        root_status = gr.Markdown("")
    open_root_btn.click(
        lambda: open_in_finder(MODELS_ROOT),
        None,
        root_status,
        api_name=False,
        show_progress="hidden",
    )

    file_list_outputs: list[gr.Markdown] = []
    for purpose in PURPOSES:
        folder = MODELS_ROOT / purpose.slug
        with gr.Group():
            gr.Markdown(
                f"### {purpose.title} (`{purpose.slug}`)\n\n"
                f"**What it does:** {purpose.what_it_does}\n\n"
                f"**Use it for:** {purpose.use_it_for}\n\n"
                f"{_options_table(purpose)}\n\n"
                f"**Where to search:** {purpose.search_hint}\n\n"
                f"**Tell a good one by ear:** {purpose.ear_check}"
            )
            gr.Textbox(label="Folder", value=str(folder), interactive=False)
            with gr.Row():
                open_btn = gr.Button("Open folder in Finder", size="sm")
                refresh_btn = gr.Button("Refresh", size="sm")
                status_md = gr.Markdown("")
            files_md = gr.Markdown("_Loading folder contents…_")
            file_list_outputs.append(files_md)

            open_btn.click(
                lambda f=folder: open_in_finder(f),
                None,
                status_md,
                api_name=False,
                show_progress="hidden",
            )
            refresh_btn.click(
                lambda f=folder: list_folder_files(f),
                None,
                files_md,
                api_name=False,
                show_progress="hidden",
            )

    with gr.Group():
        gr.Markdown(
            "### How to choose\n\n"
            "1. **Pre-rendered fixed lines vs free text on the phone?** Fixed lines can use a heavy expressive model on the Mac once; free text needs something tiny and fast enough on Android.\n"
            "2. **Licence:** Is commercial use allowed, and is training or converting on the output allowed? Check the weights licence separately from the repo code licence.\n"
            "3. **Speed on this Mac:** Can it run on Mac CPU/MPS in reasonable time without needing a cloud GPU?\n\n"
            "**Tell Claude which one to try and it will wire it into the Audition page.**"
        )

    def _on_load() -> list[str]:
        ensure_folders()
        return [list_folder_files(MODELS_ROOT / p.slug) for p in PURPOSES]

    ctx.demo.load(_on_load, None, file_list_outputs, api_name=False, show_progress="hidden")
