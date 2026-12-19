"""Script endpoint of the Export feature (plan 77/1.7): api_export."""
from __future__ import annotations

import gradio as gr

from core import pack
from studio import paths
from studio.filelog import FileLog
from studio.personas import persona_dir


def api_export(persona_id: str, bundled: bool = False, version: int = 0) -> dict:
    """Raise the version (0 keeps it; it is never lowered), validate and build <pack id>.zip."""
    root = persona_dir(persona_id)
    persona = pack.load_persona(root)
    log = FileLog("export")
    if version > persona.get("version", 0):
        persona["version"] = int(version)
        pack.save_persona(root, persona)
        log("update", root / "persona.json", f"version {version}")
    out = paths.WORK / "export" / f"{persona['id']}.zip"
    result = pack.build_pack(root, out, bundled=bundled)
    if not result.ok:
        raise gr.Error("Validation failed: " + "; ".join(i.line() for i in result.issues))
    log("create", result.path, "pack zip")
    return {"path": str(result.path), "bytes": result.zip_bytes, "version": persona["version"], "report": result.budget}


ENDPOINTS = (api_export,)


def register() -> None:
    """Call inside the Blocks context."""
    for fn in ENDPOINTS:
        gr.api(fn, api_name=fn.__name__)
