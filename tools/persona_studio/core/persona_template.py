"""Fill the persona prompt template (plan 77/1.8).

templates/persona_prompt.json holds the persona text, the app's custom-persona JSON and one clip prompt per purpose, with
{field} placeholders. templates/<id>.values.json fills them (mj.values.json is the worked example). `write_persona` puts the
result in personas/<id>-flow-local/, which is git-ignored; media already there is kept.
"""
from __future__ import annotations

import json
import re
from pathlib import Path

from core import pack

HERE = Path(__file__).resolve().parent.parent
TEMPLATE = HERE / "templates" / "persona_prompt.json"
PLACEHOLDER = re.compile(r"\{([a-z0-9_]+)\}")
ID = re.compile(r"[a-z0-9_-]{2,26}")  # the manifest allows 2 to 32


class TemplateError(ValueError):
    pass


def values_path(name: str) -> Path:
    if not ID.fullmatch(name):
        raise TemplateError(f"Bad persona id {name!r}.")
    return HERE / "templates" / f"{name}.values.json"


def render(name: str) -> dict:
    """Return {"persona", "app_persona", "clip_prompts", "still_prompts"} filled from templates/<name>.values.json."""
    path = values_path(name)
    if not path.is_file():
        raise TemplateError(f"No values file: {path}. Copy templates/mj.values.json and fill in its fields.")
    values = json.loads(path.read_text(encoding="utf-8"))
    missing: set[str] = set()

    def get(key: str):
        if values.get(key) in (None, ""):
            missing.add(key)
            return ""
        return values[key]

    def fill(node):
        if isinstance(node, dict):
            return {k: fill(v) for k, v in node.items()}
        if isinstance(node, list):
            return [fill(v) for v in node]
        if not isinstance(node, str):
            return node
        whole = PLACEHOLDER.fullmatch(node)
        if whole:
            return get(whole.group(1))
        return PLACEHOLDER.sub(lambda m: str(get(m.group(1))), node)

    template = json.loads(TEMPLATE.read_text(encoding="utf-8"))
    out = {k: fill(v) for k, v in template.items() if not k.startswith("_")}
    if missing:
        raise TemplateError(f"{path.name} lacks: {', '.join(sorted(missing))}")
    if out["persona"]["id"] != name:
        raise TemplateError(f'{path.name} has id {out["persona"]["id"]!r}, expected {name!r}.')
    return out


def write_persona(name: str, personas_dir: Path) -> tuple[Path, dict]:
    """Write persona.json, app_persona.json and clip_prompts.json into personas/<name>-flow-local/."""
    out = render(name)
    root = Path(personas_dir) / f"{name}-flow-local"  # not <name>-local: api_prepare wipes that one
    (root / "assets").mkdir(parents=True, exist_ok=True)
    persona = out["persona"]
    if (root / "persona.json").is_file():
        old = pack.load_persona(root)
        for key in ("version", "stills", "clips", "audio", "font"):
            if key in old:
                persona[key] = old[key]
    pack.save_persona(root, persona)
    for key in ("app_persona", "clip_prompts", "still_prompts"):
        if key in out:
            (root / f"{key}.json").write_text(json.dumps(out[key], indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return root, out
