"""Jarvis Persona Studio (plan 77/1.4): Gradio 6 UI over core/sources, core/media, core/pack.

Run: uv run python app.py (scripts/studio.sh serve sets GRADIO_SERVER_NAME/PORT).
The handler functions below are plain functions so tests call them without a browser.
"""
from __future__ import annotations

import json
import os
import re
import shutil
import tempfile
from dataclasses import asdict
from pathlib import Path

import gradio as gr

import api
from core import media, pack, sources
from core.sources import Asset

HERE = Path(__file__).parent
PERSONAS = HERE / "personas"
WORK = Path(tempfile.gettempdir()) / "persona_studio_work"
PURPOSES = [
    "wake_greeting",
    "back_to_work",
    "listening",
    "celebration_done",
    "peek",
    "delayed",
    "calm_recovery",
    "urgency_nudge",
    "focus_rehearsal",
    "special_move",
    "random_stage",
]
LICENSES = ["CC0", "PD", "CC-BY-4.0", "CC-BY-SA-4.0", "user-local"]
KINDS = ["still", "clip", "audio", "font"]
CLIP_FORMATS = ["webp", "mp4"]
MAX_LENSES = 5


def persona_ids() -> list[str]:
    return sorted(p.name for p in PERSONAS.iterdir() if (p / "persona.json").is_file()) if PERSONAS.is_dir() else []


# ---------------------------------------------------------------- sources tab

def do_search(source: str, query: str, bench: list[dict]):
    if not query.strip():
        return [], [], bench, "Enter a search term."
    try:
        found = sources.search_commons(query) if source == "Wikimedia Commons" else sources.search_archive(query)
    except Exception as exc:  # network or API error is shown, not raised
        return [], [], bench, f"Search failed: {exc}"
    ok = [a for a in found if a.license]  # unsupported licences (NC, CC BY 3.0, unknown) are hidden
    rows = [[a.title, a.license, a.credit, a.source_url] for a in ok]
    return rows, [asdict(a) for a in ok], bench, f"{len(found)} results, {len(ok)} shown (supported licences only)."


def do_fetch(index, results: list[dict], bench: list[dict]):
    if index is None or not results or not (0 <= int(index) < len(results)):
        return bench, "Pick a result number first.", gr.update()
    asset = Asset(**results[int(index)])
    if not asset.url:
        return bench, "This result has no direct file URL (Internet Archive: open the source page and import the file locally).", gr.update()
    try:
        sources.download(asset, WORK / "downloads")
    except Exception as exc:
        return bench, f"Download failed: {exc}", gr.update()
    bench = bench + [asdict(asset)]
    return bench, f"Added {asset.title} to the workbench.", gr.update(choices=bench_choices(bench))


def do_import_local(files, credit: str, source_url: str, bench: list[dict]):
    added = []
    for f in files or []:
        path = f if isinstance(f, str) else f.name
        dest = WORK / "local" / Path(path).name
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(path, dest)
        added.append(asdict(sources.import_local(dest, credit, source_url)))
    bench = bench + added
    return bench, f"Imported {len(added)} local file(s) as user-local.", gr.update(choices=bench_choices(bench))


def bench_choices(bench: list[dict]) -> list[tuple[str, int]]:
    return [(f"{a['title']} [{a['license']}]", i) for i, a in enumerate(bench)]


# ---------------------------------------------------------------- media tab

def safe_name(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "_", text.lower()).strip("_") or "asset"


def process_asset(persona_id: str, bench_item: dict, kind: str, aspect: str, fx: float, fy: float,
                  start: float, duration: float, purpose: str, name: str, clip_format: str = "webp"):
    """Encode one workbench asset and register it in the persona. Returns (message, preview path)."""
    asset = Asset(**bench_item)
    problems = sources.provenance_problems(asset)
    if problems:
        raise gr.Error("Refused, provenance incomplete: " + "; ".join(problems))
    root = PERSONAS / persona_id
    stem = safe_name(name or Path(asset.title).stem)
    rec = {"credit": asset.credit, "license": asset.license, "sourceUrl": asset.source_url}
    if kind == "still":
        data = media.still_from_file(asset.path, aspect, (fx, fy))
        rec["aspect"] = aspect
        if purpose:
            rec["purpose"] = purpose
        out = pack.add_asset(root, "stills", f"{stem}.webp", data, rec)
    elif kind == "clip":
        if clip_format == "mp4":
            r = media.make_mp4_clip(asset.path, start, duration if duration > 0 else None)
            rec.update(purpose=purpose, w=r.w, h=r.h, fps=r.fps, durationMs=r.duration_ms)
            out = pack.add_asset(root, "clips", f"{stem}.mp4", r.data, rec)
        else:
            r = media.make_clip(asset.path, start, duration)
            rec.update(purpose=purpose, w=r.w, h=r.h, fps=r.fps, durationMs=r.duration_ms)
            out = pack.add_asset(root, "clips", f"{stem}.webp", r.data, rec)
    elif kind == "audio":
        r = media.make_audio(asset.path, start, duration)
        rec.update(purpose=purpose, durationMs=r.duration_ms, lufs=round(r.lufs, 1))
        out = pack.add_asset(root, "audio", f"{stem}.ogg", r.data, rec)
    else:
        data = Path(asset.path).read_bytes()
        if len(data) > 150 * 1024:
            raise gr.Error(f"Font is {len(data)} bytes, max 153600.")
        out = pack.add_asset(root, "font", f"{stem}.ttf", data, rec)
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


# ---------------------------------------------------------------- manifest tab

def load_manifest_fields(persona_id: str):
    p = pack.load_persona(PERSONAS / persona_id)
    t, c = p["tokens"], p["coach"]
    return (p["name"], t["dark"], json.dumps(t["colors"], indent=1), t["typography"]["bodyStyle"],
            t["typography"].get("displayFont", ""), json.dumps(t["shape"]), c["styleInstructions"],
            "\n".join(c["decisionLenses"]), json.dumps(c["linesByPurpose"], indent=1, ensure_ascii=False))


def save_manifest_fields(persona_id, name, dark, colors, body, display_font, shape, style, lenses, lines):
    try:
        colors_d, shape_d, lines_d = json.loads(colors), json.loads(shape), json.loads(lines)
    except json.JSONDecodeError as exc:
        raise gr.Error(f"Invalid JSON: {exc}") from exc
    lens_list = [x.strip() for x in lenses.splitlines() if x.strip()]
    if len(lens_list) > MAX_LENSES:
        raise gr.Error(f"At most {MAX_LENSES} decision lenses, got {len(lens_list)}.")
    bad = [k for k in lines_d if k not in PURPOSES]
    if bad:
        raise gr.Error(f"Unknown purposes in linesByPurpose: {bad}")
    p = pack.load_persona(PERSONAS / persona_id)
    typography = {"bodyStyle": body, **({"displayFont": display_font} if display_font.strip() else {})}
    p.update(name=name, tokens={"dark": bool(dark), "colors": colors_d, "typography": typography, "shape": shape_d},
             coach={"styleInstructions": style, "decisionLenses": lens_list, "linesByPurpose": lines_d})
    pack.save_persona(PERSONAS / persona_id, p)
    return "Saved persona.json."


# ---------------------------------------------------------------- export tab

def export_pack(persona_id: str, bundled: bool):
    """Returns (status text, zip path or None)."""
    if not persona_id:
        return "Pick a persona.", None
    out = WORK / "export" / f"{persona_id}.zip"
    try:
        res = pack.build_pack(PERSONAS / persona_id, out, bundled=bundled)
    except pack.PackError as exc:
        return str(exc), None
    if not res.ok:
        return "Validation failed:\n" + "\n".join(i.line() for i in res.issues) + "\n\n" + res.budget, None
    return "Valid pack.\n\n" + res.budget, str(res.path)


# ---------------------------------------------------------------- layout

def build_app() -> gr.Blocks:
    ids = persona_ids()
    first = "mj" if "mj" in ids else (ids[0] if ids else None)
    with gr.Blocks(title="Jarvis Persona Studio") as demo:
        gr.Markdown("# Jarvis Persona Studio\nOpenly licensed media only; credit, licence and source URL are required for every asset.")
        bench = gr.State([])
        results = gr.State([])
        persona = gr.Dropdown(ids, value=first, label="Persona")

        with gr.Tab("Sources"):
            with gr.Row():
                source = gr.Radio(["Wikimedia Commons", "Internet Archive"], value="Wikimedia Commons", label="Source")
                query = gr.Textbox(label="Search")
                search_btn = gr.Button("Search", variant="primary")
            table = gr.Dataframe(headers=["title", "license", "credit", "sourceUrl"], interactive=False, label="Results (row numbers start at 0)")
            with gr.Row():
                index = gr.Number(label="Result number", precision=0)
                fetch_btn = gr.Button("Download to workbench")
            files = gr.File(file_count="multiple", label="Import local files (user-local)")
            with gr.Row():
                l_credit = gr.Textbox(label="Credit for local files")
                l_url = gr.Textbox(label="Source URL (optional)")
                import_btn = gr.Button("Import local")
            src_msg = gr.Markdown()

        with gr.Tab("Media"):
            item = gr.Dropdown([], type="index", label="Workbench asset")
            with gr.Row():
                kind = gr.Radio(KINDS, value="still", label="Kind")
                aspect = gr.Radio(["9:16", "4:5"], value="9:16", label="Still aspect")
                clip_format = gr.Radio(CLIP_FORMATS, value="webp", label="Clip format")
                purpose = gr.Dropdown(PURPOSES, value="wake_greeting", label="Slot / purpose (still, clip, audio)")
            with gr.Row():
                fx = gr.Slider(0, 1, 0.5, label="Crop focus x")
                fy = gr.Slider(0, 1, 0.5, label="Crop focus y")
                start = gr.Slider(0, 600, 0, label="Trim start (s)")
                duration = gr.Slider(0.5, 10, 3, label="Trim duration (s)")
            name = gr.Textbox(label="File name stem (optional)")
            process_btn = gr.Button("Process and add to persona", variant="primary")
            media_msg = gr.Markdown()
            preview = gr.Image(label="Preview (still, webp clip)", type="filepath")
            video_prev = gr.Video(label="Preview (mp4 clip)")
            audio_prev = gr.Audio(label="Preview (audio)", type="filepath")

        with gr.Tab("Manifest"):
            m_name = gr.Textbox(label="Name")
            m_dark = gr.Checkbox(label="Dark theme")
            m_colors = gr.Code(language="json", label="tokens.colors (#RRGGBB or #RRGGBBAA)")
            with gr.Row():
                m_body = gr.Radio(["sans", "serif", "mono"], label="Body style")
                m_font = gr.Textbox(label="Display font file name (pack font)")
            m_shape = gr.Textbox(label="tokens.shape (JSON numbers)")
            m_style = gr.Textbox(label="coach.styleInstructions (2 to 3 sentences)", lines=3)
            m_lenses = gr.Textbox(label=f"coach.decisionLenses (one per line, max {MAX_LENSES})", lines=5)
            m_lines = gr.Code(language="json", label="coach.linesByPurpose")
            with gr.Row():
                m_load = gr.Button("Reload from disk")
                m_save = gr.Button("Save persona.json", variant="primary")
            m_msg = gr.Markdown()

        with gr.Tab("Export"):
            bundled = gr.Checkbox(value=True, label="Bundled pack (5 MB limit, refuses user-local; unchecked = imported pack 300 MB total, 40 MB/clip)")
            export_btn = gr.Button("Validate and build zip", variant="primary")
            report = gr.Textbox(label="Validation and size budget", lines=10)
            download = gr.File(label="Download zip")

        search_btn.click(do_search, [source, query, bench], [table, results, bench, src_msg], api_name="ui_search")
        fetch_btn.click(do_fetch, [index, results, bench], [bench, src_msg, item], api_name="ui_fetch")
        import_btn.click(do_import_local, [files, l_credit, l_url, bench], [bench, src_msg, item], api_name="ui_import_local")
        process_btn.click(do_process, [persona, item, kind, aspect, fx, fy, start, duration, purpose, name, bench, clip_format],
                          [media_msg, preview, video_prev, audio_prev], api_name="ui_process")
        m_fields = [m_name, m_dark, m_colors, m_body, m_font, m_shape, m_style, m_lenses, m_lines]
        for trigger in (m_load.click, persona.change):
            trigger(load_manifest_fields, persona, m_fields, api_name=False)
        m_save.click(save_manifest_fields, [persona] + m_fields, m_msg, api_name="ui_save_manifest")
        export_btn.click(export_pack, [persona, bundled], [report, download], api_name="ui_export")
        if first:
            demo.load(load_manifest_fields, persona, m_fields, api_name=False)
        api.register()
    return demo


if __name__ == "__main__":
    build_app().launch(
        server_name=os.environ.get("GRADIO_SERVER_NAME", "127.0.0.1"),
        server_port=int(os.environ.get("GRADIO_SERVER_PORT", "7860")),
    )
