"""Fit and Loop tab handlers (plan 97/1.3): fit a still to the phone masters, make a seamless loop, save into a *-local persona."""
from __future__ import annotations

import json
from dataclasses import asdict
from pathlib import Path

import gradio as gr

from core import fit, loop, sources, upscale
from core.sources import Asset
from studio import packlog, paths
from studio.filelog import FileLog
from studio.personas import local_persona_ids, safe_name
from studio.ui_kit import phone_html

LICENSES = ["CC0", "PD", "CC-BY-4.0", "CC-BY-SA-4.0", "user-local"]
DERIVED_BY = fit.LOCAL_DERIVED_BY
AI_OK, AI_NOTE = upscale.availability()


def check_fit_inputs(image_path, credit: str, license_: str, source_url: str, dest: str) -> Asset:
    """Provenance and destination rules shared by Fit, Loop and Save. Raises gr.Error."""
    if not image_path:
        raise gr.Error("Upload a still first.")
    asset = Asset(title=Path(image_path).name, path=str(image_path), credit=credit or "", license=license_ or "",
                  source_url=source_url or "")
    try:
        sources.require_provenance([asset])
    except sources.ProvenanceError as exc:
        raise gr.Error("Refused, provenance incomplete: " + str(exc)) from exc
    if dest != "work" and dest not in local_persona_ids():
        raise gr.Error("Results are saved to work/ or to a *-local persona only, never to a bundled persona.")
    return asset


def fit_record(asset: Asset, aspect: str, rep) -> dict:
    return {"credit": asset.credit, "license": asset.license, "sourceUrl": asset.source_url, "aspect": aspect,
            "derivedBy": getattr(rep, "derived_by", DERIVED_BY), "ai": bool(getattr(rep, "ai", False))}


def fl_fit(image_path, target, x0, y0, x1, y1, face_h, credit, license_, source_url, dest, stem, ai_on=False, ai_strength=0.7):
    """Fit the uploaded still to the chosen masters. Returns (outer html, inner html, report text, state)."""
    asset = check_fit_inputs(image_path, credit, license_, source_url, dest)
    from PIL import Image
    name = safe_name(stem or Path(image_path).stem)
    out_dir = paths.FIT_WORK / name
    out_dir.mkdir(parents=True, exist_ok=True)
    state, lines, html_parts = {"name": name, "files": {}}, [], {"outer": phone_html(None, "outer", "outer: not made"),
                                                                 "inner": phone_html(None, "inner", "inner: not made")}
    face = (float(x0), float(y0), float(x1), float(y1))
    use_ai = float(ai_strength) if ai_on else False
    try:
        with Image.open(image_path) as src:
            src.load()
            results = fit.fit_targets(src, target, face, face_h=float(face_h) if face_h else None, ai_upscale=use_ai)
    except (fit.FitError, upscale.UpscaleError) as exc:
        raise gr.Error(str(exc)) from exc
    for aspect, (img, data, rep) in results.items():
        path = out_dir / f"{name}_{aspect.replace(':', 'x')}.webp"
        path.write_bytes(data)
        kind = "outer" if aspect == "9:16" else "inner"
        state["files"][aspect] = str(path)
        state.setdefault("reports", {})[aspect] = rep.face_box
        state.setdefault("records", {})[aspect] = {**fit_record(asset, aspect, rep), "bytes": len(data)}
        html_parts[kind] = phone_html(str(path), kind, f"{kind} {aspect}: {len(data) / 1024:.1f} of {rep.budget // 1024} KB")
        flag = "" if rep.within_budget else "  OVER BUDGET"
        lines.append(rep.line() + flag + ("".join("\n  note: " + n for n in rep.notes)))
    derived = fit.AI_DERIVED_BY if use_ai else DERIVED_BY
    (out_dir / "provenance.json").write_text(json.dumps({"source": asset.provenance(), "derivedBy": derived, "ai": bool(use_ai),
                                                          "outputs": state["records"] if "records" in state else {}}, indent=1))
    state["asset"] = asdict(asset)
    state["face"] = face
    return html_parts["outer"], html_parts["inner"], "\n".join(lines) + f"\nderivedBy: {derived}", state


def fl_loop(image_path, state, x0, y0, x1, y1, seconds, credit, license_, source_url, dest, purpose):
    """Make a seamless loop from the fitted outer master if there is one, else from the upload."""
    asset = check_fit_inputs(image_path, credit, license_, source_url, dest)
    from PIL import Image
    state = dict(state or {})
    base = (state.get("files") or {}).get("9:16") or image_path
    name = state.get("name") or safe_name(Path(image_path).stem)
    out_dir = paths.FIT_WORK / name
    out_dir.mkdir(parents=True, exist_ok=True)
    face = (float(x0), float(y0), float(x1), float(y1))
    if base != image_path:  # the fitted master has the face where fit put it
        face = tuple((state.get("reports") or {}).get("9:16", face))
    try:
        with Image.open(base) as src:
            src.load()
            data, rep = loop.make_loop(src, face, seconds=float(seconds))
    except (loop.LoopError, ValueError) as exc:
        raise gr.Error(str(exc)) from exc
    base_rec = (state.get("records") or {}).get("9:16") or {}  # a loop of an AI-upscaled master is AI-derived too
    loop_ai = bool(base_rec.get("ai"))
    loop_by = base_rec.get("derivedBy", DERIVED_BY) if loop_ai else DERIVED_BY
    path = out_dir / f"{name}_loop.webp"
    path.write_bytes(data)
    state.setdefault("files", {})["loop"] = str(path)
    state.setdefault("records", {})["loop"] = {
        "credit": asset.credit, "license": asset.license, "sourceUrl": asset.source_url, "purpose": purpose,
        "w": rep.size[0], "h": rep.size[1], "fps": rep.fps, "durationMs": round(rep.frames * 1000 / rep.fps),
        "derivedBy": loop_by, "ai": loop_ai, "bytes": len(data)}
    flag = "" if rep.within_budget else "  OVER BUDGET"
    text = rep.line() + flag + f"\nface region max difference from global scale: {rep.face_max_diff:.0f}\nderivedBy: {loop_by}"
    return phone_html(str(path), "outer", f"loop: {len(data) / 1024:.1f} of {rep.budget // 1024} KB"), text, state


def fl_save(state, dest, purpose, aspect_purpose):
    """Copy results into a *-local persona and register them (provenance included). Work-folder results need no save."""
    if dest == "work":
        return f"Results are already in {paths.FIT_WORK / (state or {}).get('name', '')} (git-ignored)."
    if dest not in local_persona_ids():
        raise gr.Error("Results are saved to work/ or to a *-local persona only, never to a bundled persona.")
    if not state or not state.get("files"):
        raise gr.Error("Make a fit or a loop first.")
    root = paths.PERSONAS / dest
    added = []
    log = FileLog("fit_loop")
    for key, path in state["files"].items():
        rec = dict(state["records"][key])
        data = Path(path).read_bytes()
        if key == "loop":
            out = packlog.add_asset(log, root, "clips", f"{state['name']}_loop.webp", data, rec)
        else:
            if aspect_purpose:
                rec["purpose"] = aspect_purpose
            out = packlog.add_asset(log, root, "stills", f"{state['name']}_{key.replace(':', 'x')}.webp", data, rec)
        added.append(out["file"])
    ai = any(state["records"][k].get("ai") for k in state["files"] if k != "loop")
    return "Added " + ", ".join(added) + f" to {dest} (derivedBy: {fit.AI_DERIVED_BY if ai else DERIVED_BY}{', ai: true' if ai else ''})."
