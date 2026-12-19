"""Pack contents (plan 102/1.6): a persona folder as a tree, next to what the phone's pack holds."""
from __future__ import annotations

import zipfile
from pathlib import Path

from core import pack
from studio import paths

PHONE_ASSETS = paths.HERE.parents[1] / "app" / "src" / "main" / "assets" / "personas"


def files(persona_id: str) -> list[str]:
    """Every file in the persona folder, relative to it."""
    root = paths.PERSONAS / persona_id
    return sorted(str(p.relative_to(root)) for p in root.rglob("*") if p.is_file() and not p.name.startswith("."))


def render(entries: dict[str, str], top: str) -> str:
    """{relative path: note} as an indented tree under `top`."""
    nested: dict = {}
    for rel, note in entries.items():
        *dirs, name = rel.split("/")
        node = nested
        for d in dirs:
            node = node.setdefault(d, {})
        node[name] = note

    def walk(node: dict, prefix: str) -> list[str]:
        out, items = [], sorted(node.items(), key=lambda kv: (isinstance(kv[1], dict), kv[0]))
        for i, (name, value) in enumerate(items):
            last = i == len(items) - 1
            is_dir = isinstance(value, dict)
            line = prefix + ("└── " if last else "├── ") + name + ("/" if is_dir else "")
            out.append(line if is_dir or not value else f"{line}   {value}")
            if is_dir:
                out += walk(value, prefix + ("    " if last else "│   "))
        return out

    return "\n".join([top + "/", *walk(nested, "")])


def records(persona: dict) -> dict[str, dict]:
    """{path under the folder: its record in persona.json}."""
    return {f"assets/{rec['file']}": {**rec, "kind": kind} for kind, rec in pack.iter_assets(persona)}


def describe(rec: dict) -> str:
    parts = [rec["kind"].rstrip("s"), rec.get("purpose") or rec.get("aspect"), rec.get("license"), "AI-made" if rec.get("ai") else None]
    return " · ".join(p for p in parts if p)


def folder_tree(persona_id: str) -> str:
    root = paths.PERSONAS / persona_id
    listed = records(pack.load_persona(root))
    entries = {}
    for rel in files(persona_id):
        note = f"{(root / rel).stat().st_size / 1024:.0f} KB"
        if rel in listed:
            note += " · " + describe(listed[rel])
        elif rel.startswith("assets/"):
            note += " · not in persona.json, so not in the pack"
        entries[rel] = note
    for rel, rec in listed.items():
        if rel not in entries:
            entries[rel] = "MISSING (persona.json names it) · " + describe(rec)
    return render(entries, f"personas/{persona_id}")


def phone_zip(persona_id: str) -> Path | None:
    if persona_id.endswith("-local"):
        path = PHONE_ASSETS / "local" / f"{persona_id}.zip"
    else:
        path = PHONE_ASSETS / persona_id / f"{persona_id}.zip"
    return path if path.is_file() else None


def phone_tree(persona_id: str) -> str:
    """The files inside the app's copy of this pack, each compared by size with the folder."""
    path = phone_zip(persona_id)
    if path is None:
        return "The app has no pack for this persona."
    root = paths.PERSONAS / persona_id / "assets"
    entries = {}
    with zipfile.ZipFile(path) as zf:
        for info in zf.infolist():
            if info.is_dir():
                continue
            note = f"{info.file_size / 1024:.0f} KB"
            if info.filename != "manifest.json":
                here = root / info.filename
                if not here.is_file():
                    note += " · only on the phone"
                elif here.stat().st_size != info.file_size:
                    note += " · DIFFERS from the folder"
                else:
                    note += " · same size as the folder"
            entries[info.filename] = note
    return render(entries, path.name)
