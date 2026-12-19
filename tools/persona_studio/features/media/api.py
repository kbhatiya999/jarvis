"""Script endpoints of the Media feature (plan 77/1.7): api_process, api_prepare, api_flow_clips."""
from __future__ import annotations

import json
import re
import shutil
from dataclasses import asdict
from pathlib import Path

import gradio as gr

from core import flow, media, persona_template, sources
from features.media.handlers import process_asset
from studio import paths
from studio.filelog import FileLog
from studio.personas import persona_dir


def api_process(persona_id: str, asset_json: str, kind: str = "still", aspect: str = "9:16", focus_x: float = 0.5, focus_y: float = 0.5,
                start: float = 0.0, duration: float = 3.0, purpose: str = "wake_greeting", name: str = "", clip_format: str = "webp") -> str:
    """Crop, trim or normalise one asset and add it to the persona."""
    persona_dir(persona_id)
    message, _ = process_asset(persona_id, json.loads(asset_json), kind, aspect, focus_x, focus_y, start, duration, purpose, name, clip_format)
    return message


def api_prepare(base_id: str, target_id: str) -> str:
    """A working copy of a persona (without media) under personas/<target_id>, so curated media never touches tracked files.

    A copy that already exists is kept as it is: its media and its edited words are the owner's work (102/1.1).
    """
    base = persona_dir(base_id)
    if not re.fullmatch(r"[a-z0-9_-]+-local", target_id):
        raise gr.Error("A working copy's id ends in -local (it is git-ignored).")
    target = paths.PERSONAS / target_id
    if (target / "persona.json").is_file():
        return target_id
    (target / "assets").mkdir(parents=True, exist_ok=True)
    shutil.copyfile(base / "persona.json", target / "persona.json")
    FileLog("media")("create", target / "persona.json", f"working copy of {base_id}")
    return target_id


def _clip_prompts(persona: str, purposes: str) -> tuple[Path, dict[str, str]]:
    try:
        root, out = persona_template.write_persona(persona, paths.PERSONAS)
    except persona_template.TemplateError as exc:
        raise gr.Error(str(exc)) from exc
    prompts = out["clip_prompts"]
    wanted = [p.strip() for p in purposes.split(",") if p.strip()] or list(prompts)
    unknown = [p for p in wanted if p not in prompts]
    if unknown:
        raise gr.Error(f"Unknown purposes: {unknown}")
    return root, {p: prompts[p] for p in wanted}


def api_flow_clips(persona: str, confirm: bool = False, purposes: str = "", port: int = flow.DEFAULT_PORT, clip_format: str = "mp4") -> dict:
    """Fill the template into personas/<persona>-flow-local and, only with confirm=true, make its 9:16 clips in Google Flow.

    Without confirm it is a dry run: it returns the prompts and touches no browser. Generations cost credits.
    purposes is a comma-separated subset ("" for all 11 clip slots). Clips are recorded as user-local.
    """
    root, prompts = _clip_prompts(persona, purposes)
    if confirm is not True:
        return {"dry_run": True, "persona": root.name, "prompts": prompts}

    def add(purpose: str, path: Path) -> None:
        asset = sources.import_local(path, "Generated with Google Flow by the user", f"local:flow/{path.name}")
        process_asset(root.name, asdict(asset), "clip", "9:16", 0.5, 0.5, 0.0, 8.0, purpose, f"flow_{purpose}", clip_format)

    try:
        done = flow.generate_clips(prompts, root / "flow", int(port), add)
    except (flow.FlowStop, media.MediaError) as exc:
        raise gr.Error(str(exc), print_exception=False) from exc
    return {"dry_run": False, "persona": root.name, "clips": list(done)}


ENDPOINTS = (api_process, api_prepare, api_flow_clips)


def register() -> None:
    """Call inside the Blocks context."""
    for fn in ENDPOINTS:
        gr.api(fn, api_name=fn.__name__)
