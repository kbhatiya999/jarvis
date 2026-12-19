"""Export tab handler: validate and build the persona zip."""
from __future__ import annotations

from core import pack
from studio import paths
from studio.filelog import FileLog


def export_pack(persona_id: str, bundled: bool):
    """Returns (status text, zip path or None)."""
    if not persona_id:
        return "Pick a persona.", None
    out = paths.WORK / "export" / f"{persona_id}.zip"
    try:
        res = pack.build_pack(paths.PERSONAS / persona_id, out, bundled=bundled)
    except pack.PackError as exc:
        return str(exc), None
    if not res.ok:
        return "Validation failed:\n" + "\n".join(i.line() for i in res.issues) + "\n\n" + res.budget, None
    FileLog("export")("create", res.path, "pack zip")
    return "Valid pack.\n\n" + res.budget, str(res.path)
