"""Trials (plan 99/1.4): recipes, the trial.json record and the table of past trials. Pure file logic."""
from __future__ import annotations

import json
from dataclasses import asdict, dataclass, field
from datetime import datetime, timezone
from pathlib import Path

from core.voice import FileCallback, VoiceError, notify as _notify

MAX_RECIPES = 4
MAX_LINES = 3
DEFAULT_LINES = [
    "Good morning. Let us pick one clear thing to do next.",
    "You have two things due today. Start with the smallest.",
    "Nice. That one is done. Take a breath before the next.",
]


@dataclass
class Recipe:
    """reference x model x settings: one way of rendering the same lines."""
    id: str
    model: str
    ref_audio: str
    ref_text: str
    gen: dict[str, float] = field(default_factory=dict)
    seed: int | None = None

    def label(self) -> str:
        g = " ".join(f"{k}={v:g}" for k, v in sorted(self.gen.items()))
        return f"{self.id}: {self.model.split('/')[-1]} + {Path(self.ref_audio).name} [{g}] seed={self.seed}"


def trial_id(now: datetime | None = None) -> str:
    return (now or datetime.now(timezone.utc)).strftime("%Y%m%d_%H%M%S")


def read_trial(folder: Path) -> dict:
    p = folder / "trial.json"
    if not p.is_file():
        raise VoiceError(f"No trial.json in {folder}")
    return json.loads(p.read_text(encoding="utf-8"))


def write_trial(folder: Path, data: dict, on_file: FileCallback | None = None, note: str = "") -> Path:
    p = folder / "trial.json"
    existed = p.exists()
    folder.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    _notify(on_file, "update" if existed else "create", p, note or "trial record: lines, recipes, files, settings, ratings")
    return p


def rate(folder: Path, recipe_id: str, rating: int, note: str, on_file: FileCallback | None = None) -> dict:
    if not 1 <= int(rating) <= 5:
        raise VoiceError("A rating is 1 to 5.")
    data = read_trial(folder)
    if recipe_id not in {r["id"] for r in data["recipes"]}:
        raise VoiceError(f"This trial has no recipe {recipe_id}.")
    data.setdefault("ratings", {})[recipe_id] = {"rating": int(rating), "note": note or ""}
    write_trial(folder, data, on_file, f"'sounds like me' rating {rating} for {recipe_id}")
    return data


def list_trials(trials_dir: Path) -> list[Path]:
    if not trials_dir.is_dir():
        return []
    return sorted((p for p in trials_dir.iterdir() if (p / "trial.json").is_file()), reverse=True)


def table_rows(trials_dir: Path) -> list[list]:
    """One row per recipe per trial, best-rated first: so the owner sees which recipe wins."""
    rows = []
    for folder in list_trials(trials_dir):
        data = read_trial(folder)
        for r in data["recipes"]:
            rt = data.get("ratings", {}).get(r["id"], {})
            rows.append([rt.get("rating"), data["id"], r["id"], r["model"], r["ref_audio"],
                         json.dumps(r.get("gen", {})), r.get("seed"), " / ".join(data["lines"])[:200],
                         rt.get("note", ""), str(folder)])
    rows.sort(key=lambda x: (-(x[0] or 0), x[1]))
    return rows


TABLE_HEADERS = ["rating (1-5)", "trial", "recipe", "model", "reference", "settings", "seed", "lines", "note", "folder"]
