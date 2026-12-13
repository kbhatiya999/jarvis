"""Stateless API endpoints of the Persona Studio (plan 77/1.7), for scripts (the Bruno flow in bruno/).

Each call carries everything it needs: the UI's handlers keep their workbench in session state, which a script cannot rely on.
The server listens on 127.0.0.1 only. Persona ids are checked against the personas folder, and only Wikimedia and Internet
Archive URLs are downloaded.
"""
from __future__ import annotations

import json
import re
import shutil
from dataclasses import asdict
from pathlib import Path
from urllib.parse import urlsplit

import gradio as gr

from core import flow, media, pack, persona_template, sources
from core.sources import Asset

ALLOWED_HOSTS = ("upload.wikimedia.org", "archive.org")


def _app():
    import app  # late: app imports this module to register the endpoints
    return app


def _persona(persona_id: str) -> Path:
    if persona_id not in _app().persona_ids():
        raise gr.Error(f"Unknown persona {persona_id!r}.")
    return _app().PERSONAS / persona_id


def api_search(query: str, source: str = "Wikimedia Commons") -> list:
    """Search results with a supported licence."""
    found = sources.search_commons(query) if source == "Wikimedia Commons" else sources.search_archive(query)
    return [asdict(a) for a in found if a.license]


def api_fetch_commons(title: str) -> dict:
    """Download one Commons file by title. Returns the workbench asset (credit, license, sourceUrl, path)."""
    asset = sources.commons_file(title)
    problems = sources.provenance_problems(asset)
    if problems:
        raise gr.Error(f"{title}: " + "; ".join(problems))
    if urlsplit(asset.url).hostname not in ALLOWED_HOSTS:
        raise gr.Error(f"Refusing to download from {asset.url}")
    sources.download(asset, _app().WORK / "downloads")
    return asdict(asset)


def api_import_local(path: str, credit: str = "", source_url: str = "") -> dict:
    """Take a local file as user-local."""
    src = Path(path).expanduser()
    if not src.is_file():
        raise gr.Error(f"No such file: {path}")
    dest = _app().WORK / "local" / src.name
    dest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(src, dest)
    return asdict(sources.import_local(dest, credit, source_url))


def api_process(persona_id: str, asset_json: str, kind: str = "still", aspect: str = "9:16", focus_x: float = 0.5, focus_y: float = 0.5,
                start: float = 0.0, duration: float = 3.0, purpose: str = "wake_greeting", name: str = "", clip_format: str = "webp") -> str:
    """Crop, trim or normalise one asset and add it to the persona."""
    _persona(persona_id)
    message, _ = _app().process_asset(persona_id, json.loads(asset_json), kind, aspect, focus_x, focus_y, start, duration, purpose, name, clip_format)
    return message


def api_prepare(base_id: str, target_id: str) -> str:
    """A fresh working copy of a persona (without media) under personas/<target_id>, so curated media never touches tracked files."""
    base = _persona(base_id)
    if not re.fullmatch(r"[a-z0-9_-]+-local", target_id):
        raise gr.Error("A working copy's id ends in -local (it is git-ignored).")
    target = _app().PERSONAS / target_id
    shutil.rmtree(target, ignore_errors=True)
    (target / "assets").mkdir(parents=True)
    shutil.copyfile(base / "persona.json", target / "persona.json")
    return target_id


def api_export(persona_id: str, bundled: bool = False, version: int = 0) -> dict:
    """Set the version (0 keeps it), validate and build <pack id>.zip."""
    root = _persona(persona_id)
    persona = pack.load_persona(root)
    if version > 0:
        persona["version"] = int(version)
        pack.save_persona(root, persona)
    out = _app().WORK / "export" / f"{persona['id']}.zip"
    result = pack.build_pack(root, out, bundled=bundled)
    if not result.ok:
        raise gr.Error("Validation failed: " + "; ".join(i.line() for i in result.issues))
    return {"path": str(result.path), "bytes": result.zip_bytes, "version": persona["version"], "report": result.budget}


def _clip_prompts(persona: str, purposes: str) -> tuple[Path, dict[str, str]]:
    try:
        root, out = persona_template.write_persona(persona, _app().PERSONAS)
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
        _app().process_asset(root.name, asdict(asset), "clip", "9:16", 0.5, 0.5, 0.0, 8.0, purpose, f"flow_{purpose}", clip_format)

    try:
        done = flow.generate_clips(prompts, root / "flow", int(port), add)
    except (flow.FlowStop, media.MediaError) as exc:
        raise gr.Error(str(exc), print_exception=False) from exc
    return {"dry_run": False, "persona": root.name, "clips": list(done)}


ENDPOINTS = (api_search, api_fetch_commons, api_import_local, api_process, api_prepare, api_export, api_flow_clips)


def register() -> None:
    """Call inside the Blocks context."""
    for fn in ENDPOINTS:
        gr.api(fn, api_name=fn.__name__)
