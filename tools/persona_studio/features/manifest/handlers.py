"""Manifest tab handlers: load and save persona.json fields."""
from __future__ import annotations

import json

import gradio as gr

from core import pack
from studio import paths
from studio.filelog import FileLog
from studio.personas import PURPOSES

MAX_LENSES = 5


def load_manifest_fields(persona_id: str):
    p = pack.load_persona(paths.PERSONAS / persona_id)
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
    p = pack.load_persona(paths.PERSONAS / persona_id)
    typography = {"bodyStyle": body, **({"displayFont": display_font} if display_font.strip() else {})}
    p.update(name=name, tokens={"dark": bool(dark), "colors": colors_d, "typography": typography, "shape": shape_d},
             coach={"styleInstructions": style, "decisionLenses": lens_list, "linesByPurpose": lines_d})
    pack.save_persona(paths.PERSONAS / persona_id, p)
    FileLog("manifest")("update", paths.PERSONAS / persona_id / "persona.json", "words and look saved")
    return "Saved persona.json."
