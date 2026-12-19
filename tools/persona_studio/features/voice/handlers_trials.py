"""Trials handlers (plan 99/1.4): render 1 to 4 recipes side by side, rate them, list past trials."""
from __future__ import annotations

import json
import time
from pathlib import Path

import gradio as gr

from core import audio, voice
from core import refs as refs_core
from core import trials as trials_core
from features.voice import common
from features.voice.handlers_engine import supported_settings
from studio import paths

SLOTS = trials_core.MAX_RECIPES
FIELDS = 7  # per slot: enabled, reference, model, exaggeration, cfg_weight, temperature, seed


def default_lines() -> str:
    return "\n".join(trials_core.DEFAULT_LINES)


def parse_recipes(values: tuple) -> list[trials_core.Recipe]:
    recipes = []
    for i in range(SLOTS):
        enabled, ref, model, ex, cfg, temp, seed = values[i * FIELDS:(i + 1) * FIELDS]
        if not enabled:
            continue
        if not ref:
            raise gr.Error(f"Recipe r{i + 1}: pick a reference clip first (References panel).")
        if not model:
            raise gr.Error(f"Recipe r{i + 1}: pick a model.")
        keep = supported_settings(model)
        gen = {k: float(v) for k, v in {"exaggeration": ex, "cfg_weight": cfg, "temperature": temp}.items()
               if k in keep and v is not None}
        recipes.append(trials_core.Recipe(id=f"r{i + 1}", model=model, ref_audio=str(voice.require_work_path(ref)),
                                          ref_text=refs_core.read_transcript(Path(ref)), gen=gen,
                                          seed=int(seed) if seed is not None and int(seed) >= 0 else None))
    if not recipes:
        raise gr.Error("Tick at least one recipe to render.")
    return recipes


def _new_folder() -> Path:
    base = paths.VOICE_TRIALS / trials_core.trial_id()
    folder, k = base, 1
    while folder.exists():
        k += 1
        folder = Path(f"{base}_{k}")
    return folder


def _slot_text(recipe: trials_core.Recipe, results: list[dict], cmd: str) -> str:
    lines = [f"Recipe {recipe.id}", f"model: {recipe.model}", f"reference: {recipe.ref_audio}",
             f"settings: {json.dumps(recipe.gen)}  seed: {recipe.seed if recipe.seed is not None else 'random'}"]
    for r in results:
        lines.append(f"line {r['line_index'] + 1}: {r['path']}  (file name {Path(r['path']).name}) "
                     f"audio {r['seconds']} s, rendered in {r['render_seconds']} s")
    lines.append("command:\n" + cmd)
    return "\n".join(lines)


def _tick(progress, done: int, total: int, desc: str) -> None:
    """Per-line progress for the UI; a missing progress object (tests, API calls) is fine."""
    if progress is not None and hasattr(progress, "__call__"):
        try:
            progress((done, total), desc=desc)
        except Exception:
            pass


@common.guard
def trials_render(lines_text: str, *values, progress=gr.Progress()):
    lines = [ln.strip() for ln in (lines_text or "").splitlines() if ln.strip()][:trials_core.MAX_LINES]
    if not lines:
        raise gr.Error("Type at least one line to say.")
    recipes = parse_recipes(values)
    for model in {r.model for r in recipes}:
        common.require_installed(model)
    folder = _new_folder()
    log = common.new_log()
    (folder / "raw").mkdir(parents=True, exist_ok=True)
    results: list[dict] = []
    commands: dict[str, str] = {}
    total, done = len(recipes) * len(lines), 0
    _tick(progress, 0, total, "starting the voice worker (the model loads once per model)")
    for model in dict.fromkeys(r.model for r in recipes):  # one worker per model: the model loads once
        mine = [r for r in recipes if r.model == model]
        first = mine[0]
        cfg = voice.VoiceConfig(model=model, refs=[(first.ref_audio, first.ref_text)])
        with common.WORKER_FACTORY(config=cfg) as worker:
            for r in mine:
                cmd, env = voice.worker_command(voice.VoiceConfig(model=model, refs=[(r.ref_audio, r.ref_text)]))
                commands[r.id] = voice.format_command(cmd, env)
                for li, text in enumerate(lines):
                    raw, final = folder / "raw" / f"{r.id}_line{li + 1}.wav", folder / f"{r.id}_line{li + 1}.wav"
                    t0 = time.perf_counter()
                    worker.render(text, raw, refs=[(r.ref_audio, r.ref_text)], gen=r.gen, seed=r.seed)
                    took = round(time.perf_counter() - t0, 2)
                    log("create", raw, f"{r.id} line {li + 1}: raw model output")
                    done += 1
                    _tick(progress, done, total, f"{r.id} line {li + 1} done in {took} s -> {raw.name}")
                    voice.postprocess(raw, final, on_file=log)
                    rate, x = audio.read_wav(final)
                    results.append({"recipe": r.id, "line_index": li, "text": text, "path": str(final.resolve()),
                                    "raw_path": str(raw.resolve()), "seconds": round(len(x) / rate, 2), "render_seconds": took,
                                    "settings": {"model": r.model, "reference": r.ref_audio, "gen": r.gen, "seed": r.seed}})
    data = {"id": folder.name, "created_at": time.strftime("%Y-%m-%d %H:%M:%S"), "folder": str(folder.resolve()),
            "lines": lines, "recipes": [vars(r) for r in recipes], "commands": commands,
            "postprocess_filter": voice.POSTPROCESS_FILTER, "results": results, "ratings": {}, "label": voice.VOICE_LABEL}
    trials_core.write_trial(folder, data, log)
    voice.write_provenance(folder, on_file=log)
    msg = common.say(log, f"Trial {folder.name}: {len(recipes)} recipe(s) x {len(lines)} line(s), saved in {folder.resolve()}")
    out: list = [msg, str(folder)]
    for i in range(SLOTS):
        mine = [x for x in results if x["recipe"] == f"r{i + 1}"]
        rec = next((r for r in recipes if r.id == f"r{i + 1}"), None)
        for li in range(trials_core.MAX_LINES):
            out.append(next((x["path"] for x in mine if x["line_index"] == li), None))
        out.append(_slot_text(rec, mine, commands[rec.id]) if rec else "")
    out.append(trials_table())
    return out


@common.guard
def trials_rate(folder: str, slot: int, rating, note: str):
    if not folder:
        raise gr.Error("Render a trial first (or pick one from the table).")
    if not rating:
        raise gr.Error("Pick a rating from 1 to 5.")
    log = common.new_log()
    trials_core.rate(voice.require_work_path(folder), f"r{slot}", int(rating), note, log)
    msg = common.say(log, f"Saved the rating {rating}/5 for recipe r{slot} of trial {Path(folder).name}.")
    return msg, trials_table()


def trials_table() -> list[list]:
    return trials_core.table_rows(paths.VOICE_TRIALS)
