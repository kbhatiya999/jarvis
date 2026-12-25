"""Named Audio recipes (plan 111/1.25): tools/persona_studio/recipes/<slug>.json.

Each recipe stores every stage's selected option and ONLY that option's settings.
Pure stdlib (no Gradio imports). Never logs or prints a voice model folder name.
"""
from __future__ import annotations

import json
import os
import re
from pathlib import Path

from features.audio import paths as ap


def slugify(name: str | None) -> str:
    raw = str(name or "").strip().lower()
    raw = re.sub(r"[^a-z0-9_-]+", "-", raw).strip("-_")
    return raw[:60]


def list_recipes(recipes_dir: Path = ap.RECIPES_DIR) -> list[str]:
    if not recipes_dir.is_dir():
        return []
    out: list[str] = []
    try:
        for p in sorted(recipes_dir.glob("*.json")):
            if p.is_file() and not p.name.startswith("."):
                out.append(p.stem)
    except OSError:
        return []
    return out


def recipe_path(name: str, recipes_dir: Path = ap.RECIPES_DIR) -> Path | None:
    slug = slugify(name)
    if not slug:
        return None
    return recipes_dir / f"{slug}.json"


def load_recipe(name: str | None, recipes_dir: Path = ap.RECIPES_DIR) -> dict | None:
    if not name:
        return None
    path = recipe_path(name, recipes_dir)
    if path is None or not path.is_file():
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else None
    except (OSError, ValueError):
        return None


def save_recipe(name: str, data: dict, recipes_dir: Path = ap.RECIPES_DIR) -> str:
    slug = slugify(name)
    if not slug:
        raise ValueError("Type a recipe name (letters, digits, - or _).")
    recipes_dir.mkdir(parents=True, exist_ok=True)
    target = recipes_dir / f"{slug}.json"
    part = target.with_name(target.name + ".part")
    payload = {**data, "name": slug}
    part.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    os.replace(part, target)
    return slug


def delete_recipe(name: str | None, recipes_dir: Path = ap.RECIPES_DIR) -> bool:
    if not name:
        return False
    path = recipe_path(name, recipes_dir)
    if path is None or not path.is_file():
        return False
    path.unlink()
    return True


def build_recipe_dict(
    *,
    name: str,
    plain_option: str,
    mac_voice: str,
    expressive_option: str,
    expressive_voice: str,
    expressive_style: str,
    expressive_speed: float,
    voice_model_option: str,
    model: str,
    pitch: int,
    index_rate: float,
    f0_method: str,
    small_voice_option: str,
    protect: float = 0.33,
    treble_db: float = 0.0,
    tail_s: float = 0.0,
    fade_ms: float = 0.0,
) -> dict:
    """Build a canonical recipe dictionary keeping only the settings belonging to each selected option."""
    plain_settings = {"mac_voice": mac_voice} if plain_option == "mac_say" else {}
    if expressive_option == "qwen3-tts-1.7b-customvoice-8bit":
        expr_settings = {
            "expressive_voice": expressive_voice,
            "expressive_style": expressive_style,
            "expressive_speed": round(float(expressive_speed), 2),
        }
    else:
        expr_settings = {}
    if voice_model_option == "rvc":
        vm_settings = {
            "model": model,
            "pitch": int(pitch),
            "index_rate": round(float(index_rate), 2),
            "f0_method": f0_method,
            "protect": round(max(0.0, min(0.5, float(protect))), 3),
            "treble_db": round(float(treble_db), 2),
            "tail_s": round(max(0.0, float(tail_s)), 3),
            "fade_ms": round(max(0.0, float(fade_ms)), 1),
        }
    else:
        vm_settings = {}
    return {
        "name": slugify(name),
        "stages": {
            "plain": {"option": plain_option, "settings": plain_settings},
            "expressive": {"option": expressive_option, "settings": expr_settings},
            "voice_model": {"option": voice_model_option, "settings": vm_settings},
            "small_voice": {"option": small_voice_option, "settings": {}},
        },
    }


_CLARITY_DEFAULTS = {
    "protect": 0.33,
    "treble_db": 0.0,
    "tail_s": 0.0,
    "fade_ms": 0.0,
}


def _normalize_stages_for_diff(stages: dict) -> dict:
    out = dict(stages or {})
    vm = out.get("voice_model")
    if isinstance(vm, dict) and vm.get("option") == "rvc":
        s = dict(vm.get("settings") or {})
        for k, default in _CLARITY_DEFAULTS.items():
            if k not in s or s[k] is None:
                s[k] = default
        out["voice_model"] = {**vm, "settings": s}
    return out


def recipes_differ(current: dict, saved: dict | None) -> bool:
    if not saved:
        return True
    return _normalize_stages_for_diff(current.get("stages") or {}) != _normalize_stages_for_diff(saved.get("stages") or {})
