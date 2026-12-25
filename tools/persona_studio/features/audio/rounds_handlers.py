"""Audio -> Rounds handlers (plan 111/1.40): manage, run, hear, compare, and measure named rounds."""
from __future__ import annotations

import html as html_lib
import json
import os
import shutil
import sys
import threading
import time
from pathlib import Path

from core import distill, voice
from features.audio import catalogue, handlers as ah, paths as ap, recipes, reference_handlers as rh, review_handlers as rvh, rounds, small_voice_handlers as svh
from features.distill import handlers as h
from studio.filelog import FileLog

FEATURE = "audio"

SHORT_LINE = "Good morning. Let us pick one clear thing to do next."
MEDIUM_LINE = (
    "Your morning has one fixed meeting and two open hours after lunch. "
    "I suggest protecting the first hour for deep work so the afternoon stays flexible "
    "for smaller replies and quick follow-ups."
)

_RUN_LOCK = threading.Lock()
_STOP_REQUESTED = False
_ACTIVE_THREAD: threading.Thread | None = None


def _read_json(path: Path) -> dict:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_name(path.name + ".part")
    part.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    os.replace(part, path)


def _reference_metrics() -> dict:
    return _read_json(ap.REFERENCE_METRICS_FILE).get("reference") or {}


def round_choices() -> list[str]:
    return rounds.list_rounds()


def default_compare_pair() -> tuple[str | None, str | None]:
    ids = rounds.list_rounds()
    if not ids:
        return None, None
    if len(ids) == 1:
        return ids[0], ids[0]
    return ids[-2], ids[-1]


def default_selected_round() -> str | None:
    ids = rounds.list_rounds()
    return ids[-1] if ids else None


def rounds_table_html() -> str:
    r = h.root()
    ref_m = _reference_metrics()
    header = (
        '<table style="width:100%;border-collapse:collapse;font-size:13px">'
        "<thead><tr>"
        '<th style="text-align:left;padding:6px;border-bottom:1px solid #8884">ID</th>'
        '<th style="text-align:left;padding:6px;border-bottom:1px solid #8884">Title</th>'
        '<th style="text-align:left;padding:6px;border-bottom:1px solid #8884">Size</th>'
        '<th style="text-align:left;padding:6px;border-bottom:1px solid #8884">Recipe</th>'
        '<th style="text-align:left;padding:6px;border-bottom:1px solid #8884">Status</th>'
        '<th style="text-align:left;padding:6px;border-bottom:1px solid #8884">Median pitch (Hz)</th>'
        '<th style="text-align:left;padding:6px;border-bottom:1px solid #8884">Words/s</th>'
        '<th style="text-align:left;padding:6px;border-bottom:1px solid #8884">Pause share (%)</th>'
        '<th style="text-align:left;padding:6px;border-bottom:1px solid #8884">Pitch range (st)</th>'
        "</tr></thead><tbody>"
    )
    body_rows: list[str] = []
    for rid in rounds.list_rounds():
        data = rounds.load_round(rid)
        if not data:
            continue
        st = rounds.round_status(data, r, is_training_fn=h.is_running)
        meas = rounds.load_round_measure(rid).get("metrics") or {}
        c_f0, c_rate, c_pause, c_rng = rounds.format_compare_cells(meas, ref_m)
        clarity_bits = _clarity_summary_bits(_resolve_clarity(data))
        hover_note = str(data.get("note") or "").strip()
        if clarity_bits:
            hover_note = (f"{hover_note} | " if hover_note else "") + "Clarity: " + ", ".join(clarity_bits)
        note_esc = html_lib.escape(hover_note)
        body_rows.append(
            f'<tr title="{note_esc}">'
            f'<td style="padding:6px;border-bottom:1px solid #8882"><code>{html_lib.escape(rid)}</code></td>'
            f'<td style="padding:6px;border-bottom:1px solid #8882">{html_lib.escape(str(data.get("title") or ""))}</td>'
            f'<td style="padding:6px;border-bottom:1px solid #8882">{html_lib.escape(str(data.get("size") or ""))}</td>'
            f'<td style="padding:6px;border-bottom:1px solid #8882">{html_lib.escape(str(data.get("recipe") or ""))}</td>'
            f'<td style="padding:6px;border-bottom:1px solid #8882">{html_lib.escape(st["label"])}</td>'
            f'<td style="padding:6px;border-bottom:1px solid #8882">{c_f0}</td>'
            f'<td style="padding:6px;border-bottom:1px solid #8882">{c_rate}</td>'
            f'<td style="padding:6px;border-bottom:1px solid #8882">{c_pause}</td>'
            f'<td style="padding:6px;border-bottom:1px solid #8882">{c_rng}</td>'
            "</tr>"
        )
    legend = (
        '<div style="margin-top:6px;font-size:12px;opacity:0.8">'
        'Green = within tolerance (pitch ±1 st, rate ±10%, pause share ±3 pts, pitch range ±2 st); '
        'red = outside tolerance. Hover a row to read its note.'
        "</div>"
    )
    return header + "".join(body_rows) + "</tbody></table>" + legend


def _resolve_clarity(data: dict, recipe_name: str | None = None) -> dict:
    """Resolve clarity levers: explicit recipe values win over round values, which win over defaults."""
    rname = str(recipe_name if recipe_name is not None else (data.get("recipe") or "")).strip()
    raw_recipe = recipes.load_recipe(rname) if rname else None
    vm_s = ((raw_recipe or {}).get("stages") or {}).get("voice_model", {}).get("settings") or {}

    def pick(key: str, default: float) -> float:
        if key in vm_s and vm_s[key] not in (None, ""):
            return float(vm_s[key])
        if key in data and data[key] not in (None, ""):
            return float(data[key])
        return default

    return {
        "protect": round(ah._clamp_float(pick("protect", 0.33), 0.33, 0.0, 0.5), 3),
        "treble_db": round(pick("treble_db", 0.0), 2),
        "tail_s": round(max(0.0, pick("tail_s", 0.0)), 3),
        "fade_ms": round(max(0.0, pick("fade_ms", 0.0)), 1),
    }


def _clarity_summary_bits(clarity: dict) -> list[str]:
    bits: list[str] = []
    if abs(clarity["protect"] - 0.33) >= 1e-4:
        bits.append(f"protect {clarity['protect']:.2f}")
    if abs(clarity["treble_db"]) >= 1e-4:
        bits.append(f"treble {clarity['treble_db']:+.1f} dB")
    if clarity["tail_s"] > 0.0:
        bits.append(f"tail {clarity['tail_s']:.2f} s")
    if clarity["fade_ms"] > 0.0:
        bits.append(f"fade {clarity['fade_ms']:.0f} ms")
    return bits


def selected_round_summary(round_id: str | None) -> str:
    data = rounds.load_round(round_id)
    if not data:
        return "Select a round above."
    st = rounds.round_status(data, h.root(), is_training_fn=h.is_running)
    note = str(data.get("note") or "").strip()
    lines_list = ", ".join(data.get("lines_files") or [])
    clarity_bits = _clarity_summary_bits(_resolve_clarity(data))
    clarity_line = f" · Clarity: `{', '.join(clarity_bits)}`" if clarity_bits else ""
    return (
        f"**{data['id']} — {data.get('title', '')}** · {st['label']}\n\n"
        f"Size: `{data.get('size', 'Small')}` · Recipe: `{data.get('recipe', '')}` · "
        f"Epochs: `{data.get('epochs', 100)}` · Pace: `{data.get('pace', 1.0)}` · "
        f"Variation: `{data.get('variation', 0.667)}` · Lines: `{lines_list}`{clarity_line}\n\n"
        f"{note}"
    )


def _round_metrics_caption(round_id: str | None) -> str:
    if not round_id:
        return "No round selected."
    data = rounds.load_round(round_id)
    title = f"{round_id} ({data.get('title', '')})" if data else round_id
    meas = rounds.load_round_measure(round_id).get("metrics") or {}
    if not meas:
        return f"**{title}** — not measured yet."
    ref_m = _reference_metrics()
    c_f0, c_rate, c_pause, c_rng = rounds.format_compare_cells(meas, ref_m)
    return (
        f"**{title}** · Pitch: {c_f0} · Rate: {c_rate} · Pause: {c_pause} · Range: {c_rng}"
    )


# ---- New round editor (save only on button)

def copy_round_to_editor(round_id: str | None):
    data = rounds.load_round(round_id) or rounds.ADOPTED_ROUNDS["round-2"]
    clarity = _resolve_clarity(data)
    return (
        f"{data.get('title', 'New round')} (copy)",
        str(data.get("note") or ""),
        str(data.get("size") or "Small"),
        str(data.get("recipe") or ""),
        list(data.get("lines_files") or rounds.DEFAULT_CORPORA),
        float(data.get("pace", 1.0)),
        float(data.get("variation", 0.667)),
        int(data.get("epochs", 100)),
        clarity["protect"],
        clarity["treble_db"],
        clarity["tail_s"],
        clarity["fade_ms"],
        f"Copied from `{data.get('id', 'round-2')}`. Edit fields and click **Save round**.",
    )


def save_new_round(
    title: str | None,
    note: str | None,
    size: str | None,
    recipe: str | None,
    lines_files: list[str] | None,
    pace: float | None,
    variation: float | None,
    epochs: float | int | None,
    protect: float | None = 0.33,
    treble_db: float | None = 0.0,
    tail_s: float | None = 0.0,
    fade_ms: float | None = 0.0,
):
    clean_title = str(title or "").strip()
    if not clean_title:
        return rounds_table_html(), *(_no_dd_updates()), "Enter a title for the new round first."
    rid, n = rounds.next_round_id()
    folder_name = f"small_voice_round_{n}"
    sz = svh.normalize_size(size or "Small")
    chosen_lines = list(lines_files or rounds.DEFAULT_CORPORA)
    try:
        ep = max(1, int(round(float(epochs))) if epochs not in (None, "") else int(svh.size_spec(sz)["epochs"]))
    except (TypeError, ValueError):
        ep = int(svh.size_spec(sz)["epochs"])
    try:
        treble_val = round(float(treble_db if treble_db not in (None, "") else 0.0), 2)
    except (TypeError, ValueError):
        treble_val = 0.0
    try:
        tail_val = round(max(0.0, float(tail_s if tail_s not in (None, "") else 0.0)), 3)
    except (TypeError, ValueError):
        tail_val = 0.0
    try:
        fade_val = round(max(0.0, float(fade_ms if fade_ms not in (None, "") else 0.0)), 1)
    except (TypeError, ValueError):
        fade_val = 0.0
    payload = {
        "id": rid,
        "title": clean_title,
        "note": str(note or "").strip(),
        "size": sz,
        "recipe": str(recipe or "").strip(),
        "lines_files": chosen_lines,
        "pace": round(ah._clamp_float(pace, 1.0, 0.8, 1.8), 2),
        "variation": round(ah._clamp_float(variation, 0.667, 0.3, 0.9), 3),
        "epochs": ep,
        "protect": round(ah._clamp_float(protect, 0.33, 0.0, 0.5), 3),
        "treble_db": treble_val,
        "tail_s": tail_val,
        "fade_ms": fade_val,
        "created_at": time.strftime("%Y-%m-%d %H:%M", time.localtime()),
        "dataset_name": folder_name,
        "run_name": folder_name,
        "export_name": folder_name,
        "adopted": False,
    }
    rounds.save_round(payload)
    ids = rounds.list_rounds()
    prev_id = ids[-2] if len(ids) >= 2 else ids[0]
    import gradio as gr
    return (
        rounds_table_html(),
        gr.update(choices=ids, value=rid),
        gr.update(choices=ids, value=prev_id),
        gr.update(choices=ids, value=rid),
        f"Saved `{rid}` (`{folder_name}`).",
    )


def _no_dd_updates():
    import gradio as gr
    return gr.update(), gr.update(), gr.update()


# ---- Listen & Compare (reuses h.say with the round's export folder)

def play_round(round_id: str | None, line: str | None) -> tuple[str | None, str]:
    data = rounds.load_round(round_id)
    if not data:
        return None, "Pick a round first."
    text = " ".join((line or "").split()) or ah.DEFAULT_LINE
    r = h.root()
    export_name = str(data.get("export_name") or data.get("run_name") or "")
    exp_dir = r / "export" / export_name
    if not (exp_dir / f"{export_name}.onnx").is_file():
        return None, f"Round `{data['id']}` has no export yet (`{export_name}`)."
    pace = ah._clamp_float(data.get("pace"), 1.0, 0.8, 1.8)
    variation = ah._clamp_float(data.get("variation"), 0.667, 0.3, 0.9)
    speed = 1.0 / max(0.5, min(2.0, pace))
    noise = None if abs(variation - ah.DEFAULT_SMALL_NOISE_SCALE) < 1e-4 else variation
    try:
        t0 = time.monotonic()
        wav, _ = h.say(export_name, text, speed, noise, None, 0.0)
        elapsed = time.monotonic() - t0
        return wav, f"`{data['id']}` · {ah._format_result(Path(wav), elapsed)}"
    except Exception as exc:  # noqa: BLE001
        return None, f"Could not play `{data['id']}`: {ah._sanitize(str(exc))}"


def compare_rounds(round_a: str | None, round_b: str | None, line: str | None):
    ref_audio, _ = ah._run_reference()
    wav_a, res_a = play_round(round_a, line)
    wav_b, res_b = play_round(round_b, line)
    cap_a = _round_metrics_caption(round_a) + f"\n\n{res_a}"
    cap_b = _round_metrics_caption(round_b) + f"\n\n{res_b}"
    return ref_audio, wav_a, wav_b, cap_a, cap_b


# ---- Measure (reuses Reference page's _run_measure)

def _newest_export_try_wav(r: Path, export_name: str) -> Path | None:
    tries = r / "export" / export_name / "tries"
    if not tries.is_dir():
        return None
    try:
        wavs = sorted((p for p in tries.glob("*.wav") if p.is_file()), key=lambda p: p.stat().st_mtime_ns, reverse=True)
        return wavs[0] if wavs else None
    except OSError:
        return None


def measure_round(round_id: str | None):
    data = rounds.load_round(round_id)
    if not data:
        return rounds_table_html(), "Pick a round first."
    if not _reference_metrics():
        return rounds_table_html(), rh.MISSING_BUILD
    r = h.root()
    export_name = str(data.get("export_name") or data.get("run_name") or "")
    exp_dir = r / "export" / export_name
    if not (exp_dir / f"{export_name}.onnx").is_file():
        return rounds_table_html(), f"Round `{data['id']}` is not exported yet."

    wav = _newest_export_try_wav(r, export_name)
    words = 0
    if wav is not None:
        txt_file = wav.with_suffix(".txt")
        if txt_file.is_file():
            try:
                words = len(txt_file.read_text(encoding="utf-8").split())
            except OSError:
                words = 0
    if wav is None:
        rendered, res_msg = play_round(round_id, ah.DEFAULT_LINE)
        if not rendered:
            return rounds_table_html(), res_msg
        wav = Path(rendered)
        words = len(ah.DEFAULT_LINE.split())

    metrics, err = rh._run_measure(wav, words)
    if err or metrics is None:
        return rounds_table_html(), err or "Could not measure round sample."
    rounds.save_round_measure(data["id"], {"round_id": data["id"], "wav": str(wav), "words": words, "metrics": metrics})
    return rounds_table_html(), f"Measured `{data['id']}` using `{wav.name}`."


# ---- Run this round (background coordinator reusing small_voice_job.py, start_training, export)

def is_round_job_running() -> bool:
    with _RUN_LOCK:
        if _ACTIVE_THREAD is not None and _ACTIVE_THREAD.is_alive():
            return True
    state = _read_json(ap.ROUND_ACTIVE_FILE)
    return state.get("status") == "running" and state.get("pid") == os.getpid()


def round_job_progress() -> str:
    state = _read_json(ap.ROUND_ACTIVE_FILE)
    if not state:
        return "Idle."
    msg = str(state.get("message") or "Idle.")
    rid = state.get("round_id")
    return f"[{rid}] {msg}" if rid else msg


def _round_worker(data: dict) -> None:
    global _STOP_REQUESTED
    rid = data["id"]
    r = h.root()
    dataset_name = str(data["dataset_name"])
    run_name = str(data["run_name"])
    sz = svh.normalize_size(data.get("size") or "Small")
    epochs = int(data.get("epochs") or svh.size_spec(sz)["epochs"])
    recipe_name = str(data.get("recipe") or "")

    def set_state(status: str, message: str, child_pid: int | None = None, stage: str = "") -> None:
        _write_json(ap.ROUND_ACTIVE_FILE, {
            "pid": os.getpid(),
            "child_pid": child_pid,
            "round_id": rid,
            "status": status,
            "stage": stage,
            "message": message,
            "updated_at": time.time(),
        })

    try:
        # 1. Clips (reuses voice/small_voice_job.py)
        all_rows = rounds.load_lines_for_corpora(data.get("lines_files"))
        target_rows = svh.size_lines(all_rows, sz)
        if len(target_rows) < distill.MIN_CLIPS:
            set_state("failed", f"Need at least {distill.MIN_CLIPS} lines (found {len(target_rows)}).")
            return

        recipe = ah.load_recipe_for_small_voice(recipe_name)
        expr_opt = str(recipe.get("expressive_option") or "none")
        opt = catalogue.option_by_id("expressive", expr_opt, ah.STUDIO_ROOT)
        if expr_opt == "none" or (opt is not None and not catalogue.is_option_installed(opt, ah.STUDIO_ROOT)):
            set_state("failed", f"Recipe `{recipe_name}` expressive model is not ready (never auto-downloaded).")
            return
        if str(recipe.get("voice_model_option") or "none") == "none":
            set_state("failed", f"Recipe `{recipe_name}` sets Voice model to None.")
            return
        uv = shutil.which("uv")
        if not uv:
            set_state("failed", "Could not find `uv` to run the expressive voice.")
            return
        model, err, _ = ah._check_rvc(r, recipe.get("model"))
        if err or not model:
            set_state("failed", err or "No voice model is ready.")
            return
        pth, idx, prov = distill.model_files(r, model)

        ds_dir = r / "converted" / dataset_name
        (ds_dir / "expressive").mkdir(parents=True, exist_ok=True)
        (ds_dir / "wavs").mkdir(parents=True, exist_ok=True)
        job_lines = ds_dir / "job_lines.txt"
        (ds_dir / "lines.txt").write_text("\n".join(all_rows) + "\n", encoding="utf-8")
        job_lines.write_text("\n".join(target_rows) + "\n", encoding="utf-8")

        clarity = _resolve_clarity(data, recipe_name)
        cfg = {
            **distill.settings(r / "models" / model, model, prov, int(recipe["pitch"]), float(recipe["index_rate"]), str(recipe["f0_method"])),
            "source": "expressive lines",
            "recipe": str(recipe.get("name") or recipe_name),
            "expressive_model": str(recipe.get("expressive_model") or ah.DEFAULT_EXPRESSIVE_MODEL),
            "expressive_voice": str(recipe["expressive_voice"]),
            "expressive_style": str(recipe["expressive_style"]),
            "expressive_speed": float(recipe["expressive_speed"]),
            "protect": clarity["protect"],
            "treble_db": clarity["treble_db"],
            "tail_s": clarity["tail_s"],
            "fade_ms": clarity["fade_ms"],
        }
        _write_json(ds_dir / "convert.json", cfg)
        _write_json(ds_dir / "provenance.json", prov)

        spec_path = ds_dir / "clip_spec.json"
        _write_json(spec_path, {
            "root": str(r),
            "dataset_dir": str(ds_dir),
            "lines_file": str(job_lines),
            "lines": target_rows,
            "size": sz,
            "recipe": cfg["recipe"],
            "model": model,
            "model_pth": str(pth),
            "model_idx": str(idx) if idx else "",
            "cfg": cfg,
            "uv": uv,
            "qwen_script": ah.QWEN_SCRIPT,
            "expressive_model": cfg["expressive_model"],
            "expressive_voice": cfg["expressive_voice"],
            "expressive_style": cfg["expressive_style"],
            "expressive_speed": cfg["expressive_speed"],
            "protect": cfg["protect"],
            "treble_db": cfg["treble_db"],
            "tail_s": cfg["tail_s"],
            "fade_ms": cfg["fade_ms"],
        })

        clip_log = ds_dir / "clip_job.log"
        clip_pid = h.SPAWN([sys.executable, str(svh.JOB_SCRIPT), str(spec_path)], distill.TRAIN_ENV, str(ah.STUDIO_ROOT), clip_log)
        set_state("running", "Making clips…", child_pid=clip_pid, stage="clips")

        while True:
            if _STOP_REQUESTED:
                try:
                    h.KILL(clip_pid)
                except OSError:
                    pass
                set_state("stopped", "Stopped during clip generation.")
                return
            cmd_line = h.COMMAND_OF(clip_pid)
            if not cmd_line or str(ds_dir) not in cmd_line:
                break
            c_state = _read_json(ds_dir / "clip_job.json")
            done = c_state.get("converted_done", 0)
            total = c_state.get("total", len(target_rows))
            set_state("running", f"Making clips ({done}/{total})…", child_pid=clip_pid, stage="clips")
            time.sleep(3)

        c_final = _read_json(ds_dir / "clip_job.json")
        if c_final.get("status") != "done":
            set_state("failed", f"Clip step ended with status `{c_final.get('status', 'unknown')}`.")
            return

        if _STOP_REQUESTED:
            set_state("stopped", "Stopped before training.")
            return

        # 2. Train (reuses h.start_training)
        set_state("running", f"Starting training ({epochs} epochs)…", stage="train")
        h.start_training(dataset_name, run_name, epochs, svh.DEFAULT_BATCH, svh.DEFAULT_ACCELERATOR)
        run_dir = r / "train" / run_name
        if run_dir.is_dir():
            _write_json(run_dir / "recipe.json", {
                "recipe": cfg["recipe"],
                "round_id": rid,
                "protect": cfg["protect"],
                "treble_db": cfg["treble_db"],
                "tail_s": cfg["tail_s"],
                "fade_ms": cfg["fade_ms"],
            })

        while True:
            if _STOP_REQUESTED:
                try:
                    h.stop_training(run_name)
                except Exception:  # noqa: BLE001
                    pass
                set_state("stopped", "Stopped during training.")
                return
            if not h.is_running(run_dir):
                break
            ep = rounds._epoch_from_run(run_dir)
            set_state("running", f"Training (epoch {ep if ep is not None else '?'}/{epochs})…", stage="train")
            time.sleep(5)

        if not distill.checkpoints(run_dir):
            set_state("failed", "Training ended with no checkpoint.")
            return

        # 3. Export (reuses h.export)
        set_state("running", "Exporting newest checkpoint…", stage="export")
        h.export(run_name, None)
        set_state("done", f"Finished `{rid}`: clips, training, and export complete.")
    except Exception as exc:  # noqa: BLE001
        set_state("failed", ah._sanitize(f"{type(exc).__name__}: {exc}"))


def start_round(round_id: str | None) -> str:
    global _ACTIVE_THREAD, _STOP_REQUESTED
    data = rounds.load_round(round_id)
    if not data:
        return "Pick a round first."
    if data.get("adopted"):
        return f"Round `{data['id']}` is an adopted existing run (read-only). Copy it into a new round to run it."
    # 111/1.47: gate rounds marked review_required on Review page approval.
    if data.get("review_required") is True and not rvh.is_approved(data["id"]):
        return "Blocked: rate this round's clips on the Review page and approve them first."
    with _RUN_LOCK:
        if _ACTIVE_THREAD is not None and _ACTIVE_THREAD.is_alive():
            return "Another round is already running. Wait for it or click Stop."
    try:
        h.require_no_training()
    except distill.DistillError as exc:
        return f"Blocked: {ah._sanitize(str(exc))}"
    if svh.is_clip_job_running():
        return "Blocked: the Small voice clip job is currently running."

    _STOP_REQUESTED = False
    _write_json(ap.ROUND_ACTIVE_FILE, {
        "pid": os.getpid(),
        "round_id": data["id"],
        "status": "running",
        "stage": "starting",
        "message": f"Starting `{data['id']}`…",
        "updated_at": time.time(),
    })
    t = threading.Thread(target=_round_worker, args=(data,), name=f"round-{data['id']}", daemon=True)
    with _RUN_LOCK:
        _ACTIVE_THREAD = t
    t.start()
    return f"Started `{data['id']}` in the background."


def stop_round() -> str:
    global _STOP_REQUESTED
    if not is_round_job_running():
        return "No round is currently running."
    _STOP_REQUESTED = True
    state = _read_json(ap.ROUND_ACTIVE_FILE)
    child_pid = state.get("child_pid")
    if child_pid:
        try:
            h.KILL(int(child_pid))
        except OSError:
            pass
    return "Stop requested. Finished clips and checkpoints are kept."


def refresh_all(selected_id: str | None = None):
    ids = rounds.list_rounds()
    picked = selected_id if selected_id in ids else default_selected_round()
    ref_audio, _ = ah._run_reference()
    return (
        rounds_table_html(),
        selected_round_summary(picked),
        round_job_progress(),
        ref_audio,
    )
