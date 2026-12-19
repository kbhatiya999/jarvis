"""Engine lab handlers (plan 99/1.3): model id, cache, candidate models, downloads, settings, the exact command."""
from __future__ import annotations

import json
import os
from pathlib import Path

import gradio as gr

from core import engine, voice
from core import refs as refs_core
from features.voice import common
from studio import paths

FETCH = engine.http_fetch  # public Hugging Face metadata only; tests replace it
RUNNER = voice._default_runner  # (cmd, env) -> CompletedProcess; tests replace it so nothing downloads

SETTING_KEYS = ("exaggeration", "cfg_weight", "temperature", "speed")
IGNORED = {"chatterbox": ("speed",), "chatterbox_turbo": ("speed",)}  # in the signature, but the model's own docstring says ignored
RANGES = {"exaggeration": (0.0, 2.0, 0.05), "cfg_weight": (0.0, 1.0, 0.05), "temperature": (0.05, 2.0, 0.05), "speed": (0.5, 2.0, 0.05)}
MODEL_HEADERS = ["model", "mlx-audio type", "installed", "size on disk", "reference clip", "several clips", "uses transcript",
                 "licence", "download size"]
CACHE_HEADERS = ["cached model", "folder (full path)", "size"]
TYPE_HEADERS = ["mlx-audio model type", "reference clip", "several clips", "uses transcript", "settings in generate()", "source file"]


def model_choices() -> list[str]:
    seen = [m for m, _ in engine.CANDIDATES]
    for c in engine.scan_cache(paths.VOICE_HF):
        if c["id"] not in seen and "S3Tokenizer" not in c["id"]:
            seen.append(c["id"])
    cur = common.current_model()
    return seen if cur in seen else [cur, *seen]


def supported_settings(model: str) -> list[str]:
    facts = common.model_facts(model)
    mt = engine.model_type(model) or ""
    params = facts.get("params", {})
    return [k for k in SETTING_KEYS if k in params and k not in IGNORED.get(mt, ())]


def overview() -> tuple[str, list[list]]:
    cache = engine.scan_cache(paths.VOICE_HF)
    text = (f"Model in use: {common.current_model()}\nVoice python: {voice.voice_python()}\n"
            f"HF_HOME (model cache): {paths.VOICE_HF}\nSaved settings file: {paths.VOICE_ENGINE}"
            f" ({'exists' if paths.VOICE_ENGINE.is_file() else 'not saved yet: defaults apply'})")
    return text, [[c["id"], c["folder"], engine.human_size(c["bytes"])] for c in cache]


def models_table(online: bool = False) -> list[list]:
    cache = {c["id"]: c for c in engine.scan_cache(paths.VOICE_HF)}
    rows = []
    for repo in model_choices():
        mt = engine.model_type(repo)
        facts = common.model_facts(repo)
        licence = size = "(press Fetch)"
        if online:
            try:
                meta = engine.hf_metadata(repo, FETCH)
                licence, size = meta["license"], engine.human_size(meta["total_bytes"])
            except Exception as exc:  # network or API failure: say so in the cell
                licence = size = f"error: {str(exc)[:60]}"
        yn = lambda k: ("yes" if facts.get(k) else "no") if facts else "unknown"  # noqa: E731
        rows.append([repo, mt or "?", "yes" if repo in cache else "no", engine.human_size(cache[repo]["bytes"]) if repo in cache else "-",
                     yn("ref_audio"), yn("multi_ref"), yn("ref_text"), licence, size])
    return rows


def type_rows() -> list[list]:
    rows = []
    for mt, f in sorted(common.scan_models().items()):
        if f.get("ref_audio"):
            keys = ", ".join(k for k in SETTING_KEYS if k in f["params"])
            rows.append([mt, "yes", "yes" if f["multi_ref"] else "no", "yes" if f["ref_text"] else "no", keys, f["file"]])
    return rows


@common.guard
def inspect_download(repo: str):
    """Show the file list, total size and licence BEFORE anything downloads."""
    repo = (repo or "").strip()
    if "/" not in repo:
        raise gr.Error("Type a Hugging Face model id like owner/name.")
    meta = engine.hf_metadata(repo, FETCH)
    cmd, env = engine.download_command(repo)
    text = engine.describe_download(meta) + f"\n\nThe download would run exactly:\n{voice.format_command(cmd, env)}\n" \
        f"and create the folder:\n{engine.cache_folder(repo)}"
    return text


@common.guard
def download(repo: str):
    repo = (repo or "").strip()
    if "/" not in repo:
        raise gr.Error("Type a Hugging Face model id like owner/name.")
    cmd, env = engine.download_command(repo)
    paths.VOICE_HF.mkdir(parents=True, exist_ok=True)
    proc = RUNNER(cmd, {**os.environ, **env})
    if proc.returncode != 0:
        raise gr.Error(f"Download failed (exit {proc.returncode}): {voice._text_tail(getattr(proc, 'stderr', None))}")
    snapshot = Path((proc.stdout or "").strip().splitlines()[-1]) if (proc.stdout or "").strip() else None
    log = common.new_log()
    folder = engine.cache_folder(repo)
    size = engine.human_size(engine.folder_size(folder))
    log("create", folder, f"model download {repo}: {size} (snapshot_download, HF_HOME={paths.VOICE_HF})")
    if snapshot and snapshot.exists():
        log("create", snapshot, f"snapshot folder of {repo}")
    msg = common.say(log, f"Downloaded {repo} ({size}) with: {voice.format_command(cmd, env)}")
    return msg, models_table(False)


def on_model(model: str):
    """The settings the model supports, at the model's own defaults, and a note about what it ignores."""
    facts = common.model_facts(model)
    mt = engine.model_type(model) or ""
    defaults = engine.settings_defaults(facts)
    keep = supported_settings(model)
    notes = []
    if not facts:
        notes.append("Could not read this model's generate() code: no settings shown.")
    if IGNORED.get(mt):
        notes.append(f"Ignored by this model (its own code says so): {', '.join(IGNORED[mt])}.")
    if facts and not facts.get("ref_text"):
        notes.append("This model does not use the reference transcript.")
    if mt == "chatterbox":
        notes.append("Chatterbox conditions on at most the first 6 s (text model) and 10 s (voice decoder) of the reference.")
    updates = []
    for k in SETTING_KEYS:
        lo, hi, step = RANGES[k]
        updates.append(gr.update(visible=k in keep, value=defaults[k], minimum=lo, maximum=hi, step=step))
    return (" ".join(notes), *updates)


def build_config(model: str, exaggeration, cfg_weight, temperature, speed, seed) -> voice.VoiceConfig:
    chosen = {"exaggeration": exaggeration, "cfg_weight": cfg_weight, "temperature": temperature, "speed": speed}
    keep = supported_settings(model)
    gen = {k: float(v) for k, v in chosen.items() if k in keep and v is not None}
    sd = int(seed) if seed is not None and int(seed) >= 0 else None
    return voice.VoiceConfig(model=model, gen=gen, seed=sd)


def command_text(model, exaggeration, cfg_weight, temperature, speed, seed) -> str:
    """The exact worker command and environment, and the first job line it would receive."""
    cfg = build_config(model, exaggeration, cfg_weight, temperature, speed, seed)
    cfg.refs = refs_core.active_pairs(paths.VOICE_ACTIVE)[:1]  # chatterbox takes one reference: the first active one
    cmd, env = voice.worker_command(cfg)
    job = voice.job_for("<the line to say>", paths.VOICE_OUT / "<file>.wav", gen=cfg.clean_gen(), seed=cfg.seed)
    return (voice.format_command(cmd, env) + "\n\nthen, one line per job on its standard input:\n" + json.dumps(job)
            + "\n\nThe worker loads the model once, then answers one JSON line per job.")


@common.guard
def save_settings(model, exaggeration, cfg_weight, temperature, speed, seed):
    cfg = build_config(model, exaggeration, cfg_weight, temperature, speed, seed)
    log = common.new_log()
    existed = paths.VOICE_ENGINE.exists()
    paths.VOICE_ENGINE.parent.mkdir(parents=True, exist_ok=True)
    paths.VOICE_ENGINE.write_text(json.dumps(cfg.to_json(), indent=2) + "\n", encoding="utf-8")
    log("update" if existed else "create", paths.VOICE_ENGINE, "saved model and generation settings")
    msg = common.say(log, f"Saved the model and settings. Say a line, Build dataset and the Trials defaults now use: {json.dumps(cfg.to_json())}")
    return msg


@common.guard
def reset_settings():
    log = common.new_log()
    if not paths.VOICE_ENGINE.is_file():
        return common.say(log, "No saved settings: the defaults already apply.")
    p = paths.VOICE_ENGINE
    p.unlink()
    log("delete", p, "saved settings removed: the old defaults apply again")
    return common.say(log, "Removed the saved settings; the studio defaults apply again.")
