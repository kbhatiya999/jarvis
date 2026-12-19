"""Media tab handlers: encode one workbench asset and register it in a persona."""
from __future__ import annotations

from pathlib import Path

import gradio as gr

from core import media, sources
from core.sources import Asset
from studio import packlog, paths
from studio.filelog import FileLog
from studio.personas import safe_name

KINDS = ["still", "clip", "audio", "font"]
CLIP_FORMATS = ["webp", "mp4"]


def process_asset(persona_id: str, bench_item: dict, kind: str, aspect: str, fx: float, fy: float,
                  start: float, duration: float, purpose: str, name: str, clip_format: str = "webp"):
    """Encode one workbench asset and register it in the persona. Returns (message, preview path)."""
    asset = Asset(**bench_item)
    problems = sources.provenance_problems(asset)
    if problems:
        raise gr.Error("Refused, provenance incomplete: " + "; ".join(problems))
    root = paths.PERSONAS / persona_id
    stem = safe_name(name or Path(asset.title).stem)
    rec = {"credit": asset.credit, "license": asset.license, "sourceUrl": asset.source_url}
    log = FileLog("media")
    if kind == "still":
        data = media.still_from_file(asset.path, aspect, (fx, fy))
        rec["aspect"] = aspect
        if purpose:
            rec["purpose"] = purpose
        out = packlog.add_asset(log, root, "stills", f"{stem}.webp", data, rec)
    elif kind == "clip":
        if clip_format == "mp4":
            r = media.make_mp4_clip(asset.path, start, duration if duration > 0 else None)
            rec.update(purpose=purpose, w=r.w, h=r.h, fps=r.fps, durationMs=r.duration_ms)
            out = packlog.add_asset(log, root, "clips", f"{stem}.mp4", r.data, rec)
        else:
            r = media.make_clip(asset.path, start, duration)
            rec.update(purpose=purpose, w=r.w, h=r.h, fps=r.fps, durationMs=r.duration_ms)
            out = packlog.add_asset(log, root, "clips", f"{stem}.webp", r.data, rec)
    elif kind == "audio":
        r = media.make_audio(asset.path, start, duration)
        rec.update(purpose=purpose, durationMs=r.duration_ms, lufs=round(r.lufs, 1))
        out = packlog.add_asset(log, root, "audio", f"{stem}.ogg", r.data, rec)
    else:
        data = Path(asset.path).read_bytes()
        if len(data) > 150 * 1024:
            raise gr.Error(f"Font is {len(data)} bytes, max 153600.")
        out = packlog.add_asset(log, root, "font", f"{stem}.ttf", data, rec)
    return f"Added {out['file']} ({out['bytes']} bytes).", str(root / "assets" / out["file"])


def do_process(persona_id, index, kind, aspect, fx, fy, start, duration, purpose, name, bench, clip_format="webp"):
    if index is None or not bench or not persona_id:
        raise gr.Error("Pick a persona and a workbench asset first.")
    try:
        msg, path = process_asset(persona_id, bench[int(index)], kind, aspect, fx, fy, start, duration, purpose, name, clip_format)
    except media.MediaError as exc:
        raise gr.Error(str(exc)) from exc
    preview = path if (kind == "still" or (kind == "clip" and clip_format != "mp4")) else None
    video_prev = path if (kind == "clip" and clip_format == "mp4") else None
    audio = path if kind == "audio" else None
    return msg, preview, video_prev, audio
