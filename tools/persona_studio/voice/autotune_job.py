"""111/1.28 Background auto-tuner: decide Step 3 speed/pause phrase and Step 4 pitch from reference measurements.

Runs as a detached subprocess spawned by features/audio/reference_handlers.py:
    python voice/autotune_job.py <job_dir>/spec.json

Each round:
  (a) Generate Step 3 expressive wav (voice/qwen_say.py) and measure it (voice/reference_analyze.py).
      If pause share differs from the reference by > 5 points (once only), append a short pause phrase
      to the style text, regenerate, and re-measure.
  (b) Adjust speed = speed / (out_rate / ref_rate) clamped 0.6..1.4 when rate differs by > 5%.
  (c) Convert through your voice model (voice/distill_rvc.py) and measure median f0.
      Adjust pitch = pitch + round(12 * log2(ref_median_f0 / out_median_f0)) clamped -12..12
      when error > 0.5 semitone.
  (d) Stop early when rate is within 5% and median f0 is within 0.5 st.

Keeps the best round (smallest combined relative error), saves it via features/audio/recipes.py,
and writes report.json. Never prints the voice model name or its path in logs, state, or report.
"""
from __future__ import annotations

import json
import math
import os
import re
import subprocess
import sys
import time
from pathlib import Path

STUDIO_ROOT = Path(__file__).resolve().parents[1]
if str(STUDIO_ROOT) not in sys.path:
    sys.path.insert(0, str(STUDIO_ROOT))

from core import distill  # noqa: E402
from features.audio import recipes  # noqa: E402

RATE_TOLERANCE = 0.05
PITCH_TOLERANCE_ST = 0.5
PAUSE_TOLERANCE = 0.05
MIN_SPEED = 0.6
MAX_SPEED = 1.4
MIN_PITCH = -12
MAX_PITCH = 12


def _sanitize_builder(secrets: list[str]):
    items = sorted({s for s in secrets if s}, key=len, reverse=True)
    patterns = [(re.compile(re.escape(s), re.IGNORECASE), "your voice model") for s in items]

    def clean(text: str) -> str:
        out = str(text or "")
        for pat, repl in patterns:
            out = pat.sub(repl, out)
        return out

    return clean


def _write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_name(path.name + ".part")
    part.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    os.replace(part, path)


def _run_cmd(cmd: list[str], cwd: Path, clean, env_extra: dict | None = None) -> tuple[int, str]:
    env = {**os.environ, **(env_extra or {})}
    proc = subprocess.run(cmd, cwd=str(cwd), env=env, capture_output=True, text=True)
    combined = (proc.stdout or "") + "\n" + (proc.stderr or "")
    for line in combined.splitlines():
        if line.strip():
            print(clean(line), flush=True)
    return proc.returncode, clean(combined)


def _parse_result(output: str) -> dict | None:
    for line in reversed((output or "").splitlines()):
        if line.startswith("STUDIO-RESULT "):
            try:
                data = json.loads(line[len("STUDIO-RESULT "):])
                return data if isinstance(data, dict) else None
            except ValueError:
                return None
    return None


def _append_pause_phrase(style: str, phrase: str) -> str:
    base = " ".join((style or "").splitlines()).strip().rstrip(".")
    if not base:
        return phrase.capitalize() + "."
    return f"{base}, {phrase}."


def _round_error(rate_ratio: float | None, f0_error_st: float | None) -> float:
    r_err = abs(rate_ratio - 1.0) if rate_ratio is not None else 9.0
    p_err = (abs(f0_error_st) / 12.0) if f0_error_st is not None else 9.0
    return r_err + p_err


def main(argv: list[str] | None = None) -> int:
    args = sys.argv[1:] if argv is None else argv
    if len(args) != 1:
        print("usage: autotune_job.py <spec.json>", file=sys.stderr)
        return 2

    spec = json.loads(Path(args[0]).read_text(encoding="utf-8"))
    job_dir = Path(spec["job_dir"])
    state_file = job_dir / "state.json"
    report_file = job_dir / "report.json"

    root = Path(spec["root"])
    recipe_name = str(spec["recipe_name"])
    line = str(spec["line"])
    word_count = max(1, len(line.split()))
    max_rounds = max(1, min(8, int(spec.get("max_rounds", 4))))

    uv = str(spec["uv"])
    qwen_script = str(spec["qwen_script"])
    analyze_script = str(spec["analyze_script"])
    rvc_python = str(spec["rvc_python"])
    expr_model = str(spec["expressive_model"])
    speaker = str(spec["expressive_voice"])
    style = str(spec["expressive_style"])
    speed = float(spec.get("expressive_speed", 1.0))

    model_name = str(spec["model"])
    model_pth = Path(spec["model_pth"])
    model_idx = Path(spec["model_idx"]) if spec.get("model_idx") else None
    pitch = int(spec.get("pitch", 0))
    index_rate = float(spec.get("index_rate", 0.5))
    f0_method = str(spec.get("f0_method", "rmvpe"))
    mac_voice = str(spec.get("mac_voice", ""))
    small_export = str(spec.get("small_voice_option", "none"))

    ref_metrics: dict = spec["reference_metrics"]
    ref_rate = ref_metrics.get("words_per_sec")
    ref_f0 = ref_metrics.get("median_f0_hz")
    ref_pause = ref_metrics.get("pause_share")

    clean = _sanitize_builder([
        model_name,
        str(model_pth),
        str(model_pth.parent),
        str(model_idx) if model_idx else "",
    ])

    state = {
        "pid": os.getpid(),
        "status": "running",
        "recipe_name": recipe_name,
        "round": 0,
        "max_rounds": max_rounds,
        "message": "Starting auto-tune…",
        "error": "",
        "updated_at": time.time(),
    }
    _write_json(state_file, state)

    rounds: list[dict] = []
    pause_adjusted = False
    analyze_env = {"KMP_DUPLICATE_LIB_OK": "TRUE", "OMP_NUM_THREADS": "1"}

    def gen_and_measure_expr(tag: str, cur_speed: float, cur_style: str) -> tuple[Path, dict]:
        r_dir = job_dir / tag
        r_dir.mkdir(parents=True, exist_ok=True)
        txt = r_dir / "line.txt"
        out_wav = r_dir / "expressive.wav"
        txt.write_text(line + "\n", encoding="utf-8")
        extra = ["--model", expr_model, "--voice", speaker, "--instruct", cur_style]
        if abs(cur_speed - 1.0) > 1e-6:
            extra += ["--speed", f"{cur_speed:.2f}"]
        cmd_off = [uv, "run", "--offline", "--with", "mlx-audio", "python", qwen_script, str(txt.resolve()), str(out_wav.resolve()), *extra]
        rc, out = _run_cmd(cmd_off, STUDIO_ROOT, clean)
        if rc != 0 or not out_wav.is_file():
            cmd_on = [uv, "run", "--with", "mlx-audio", "python", qwen_script, str(txt.resolve()), str(out_wav.resolve()), *extra]
            rc, out = _run_cmd(cmd_on, STUDIO_ROOT, clean)
        if rc != 0 or not out_wav.is_file():
            raise RuntimeError(f"Could not make expressive voice (exit {rc}).")
        m_cmd = [rvc_python, analyze_script, "measure", str(out_wav), "--words", str(word_count)]
        m_rc, m_out = _run_cmd(m_cmd, STUDIO_ROOT, clean, analyze_env)
        parsed = _parse_result(m_out) if m_rc == 0 else None
        if not parsed or not isinstance(parsed.get("metrics"), dict):
            raise RuntimeError("Could not measure expressive voice.")
        return out_wav, parsed["metrics"]

    def convert_and_measure(tag: str, src_wav: Path, cur_pitch: int) -> tuple[Path, dict]:
        r_dir = job_dir / tag
        r_dir.mkdir(parents=True, exist_ok=True)
        out_wav = r_dir / "converted.wav"
        cfg = distill.settings(root / "models" / model_name, model_name, {"model_sha256": spec.get("model_sha256", "")}, cur_pitch, index_rate, f0_method)
        jobs_file = r_dir / "jobs.json"
        payload = distill.jobs_payload(root, model_pth, model_idx, cfg, [(src_wav, out_wav)])
        _write_json(jobs_file, payload)
        rc, _ = _run_cmd(distill.convert_command(root, jobs_file), root, clean)
        if rc != 0 or not out_wav.is_file():
            raise RuntimeError(f"Could not convert with your voice model (exit {rc}).")
        m_cmd = [rvc_python, analyze_script, "measure", str(out_wav), "--words", str(word_count)]
        m_rc, m_out = _run_cmd(m_cmd, STUDIO_ROOT, clean, analyze_env)
        parsed = _parse_result(m_out) if m_rc == 0 else None
        if not parsed or not isinstance(parsed.get("metrics"), dict):
            raise RuntimeError("Could not measure converted audio.")
        return out_wav, parsed["metrics"]

    try:
        for r_idx in range(1, max_rounds + 1):
            state.update(
                round=r_idx,
                message=f"Round {r_idx} of {max_rounds}: making expressive voice (speed {speed:.2f})…",
                updated_at=time.time(),
            )
            _write_json(state_file, state)

            expr_wav, expr_m = gen_and_measure_expr(f"round_{r_idx}", speed, style)

            # One-time pause-share style adjustment when differing by > 5 percentage points
            style_note = ""
            expr_pause = expr_m.get("pause_share")
            if (not pause_adjusted) and ref_pause is not None and expr_pause is not None:
                diff = float(expr_pause) - float(ref_pause)
                if abs(diff) > PAUSE_TOLERANCE:
                    pause_adjusted = True
                    if diff < 0:
                        phrase = "with slightly longer natural pauses"
                    else:
                        phrase = "with short natural pauses"
                    style = _append_pause_phrase(style, phrase)
                    style_note = phrase
                    state.update(
                        message=f"Round {r_idx} of {max_rounds}: adjusting pauses ({phrase}) and re-measuring…",
                        updated_at=time.time(),
                    )
                    _write_json(state_file, state)
                    expr_wav, expr_m = gen_and_measure_expr(f"round_{r_idx}_pause", speed, style)

            out_rate = expr_m.get("words_per_sec")
            rate_ratio = (float(out_rate) / float(ref_rate)) if (ref_rate and out_rate and ref_rate > 0) else None

            state.update(
                message=f"Round {r_idx} of {max_rounds}: converting through your voice model (pitch {pitch:+d})…",
                updated_at=time.time(),
            )
            _write_json(state_file, state)

            _, vm_m = convert_and_measure(f"round_{r_idx}", expr_wav, pitch)
            vm_f0 = vm_m.get("median_f0_hz")
            f0_error_st = (12.0 * math.log2(float(ref_f0) / float(vm_f0))) if (ref_f0 and vm_f0 and ref_f0 > 0 and vm_f0 > 0) else None

            entry = {
                "round": r_idx,
                "speed": round(speed, 2),
                "pitch": int(pitch),
                "style": style,
                "style_note": style_note,
                "rate_ratio": round(rate_ratio, 3) if rate_ratio is not None else None,
                "f0_error_st": round(f0_error_st, 2) if f0_error_st is not None else None,
                "pause_share": expr_m.get("pause_share"),
                "expressive_metrics": expr_m,
                "voice_model_metrics": vm_m,
                "error_rank": round(_round_error(rate_ratio, f0_error_st), 4),
                "chosen": False,
            }
            rounds.append(entry)

            # Decide next settings
            rate_ok = rate_ratio is not None and abs(rate_ratio - 1.0) <= RATE_TOLERANCE
            pitch_ok = f0_error_st is not None and abs(f0_error_st) <= PITCH_TOLERANCE_ST
            if rate_ok and pitch_ok:
                print(f"Stopping early after round {r_idx}: rate and median pitch within tolerance.", flush=True)
                break

            if rate_ratio is not None and not rate_ok:
                speed = max(MIN_SPEED, min(MAX_SPEED, round(speed / rate_ratio, 2)))
            if f0_error_st is not None and not pitch_ok:
                pitch = max(MIN_PITCH, min(MAX_PITCH, int(pitch + round(f0_error_st))))

        best = min(rounds, key=lambda item: item["error_rank"])
        best["chosen"] = True

        recipe_dict = recipes.build_recipe_dict(
            name=recipe_name,
            plain_option="mac_say",
            mac_voice=mac_voice,
            expressive_option=expr_model,
            expressive_voice=speaker,
            expressive_style=best["style"],
            expressive_speed=best["speed"],
            voice_model_option="rvc",
            model=model_name,
            pitch=best["pitch"],
            index_rate=index_rate,
            f0_method=f0_method,
            small_voice_option=small_export,
        )
        saved_slug = recipes.save_recipe(recipe_name, recipe_dict)

        report = {
            "finished_at": time.strftime("%Y-%m-%d %H:%M", time.localtime()),
            "recipe_name": saved_slug,
            "chosen_round": best["round"],
            "tolerances": {"rate_pct": 5.0, "pitch_st": PITCH_TOLERANCE_ST, "pause_pts": 5.0},
            "rounds": rounds,
            "decision": {
                "expressive_speed": best["speed"],
                "pitch": best["pitch"],
                "style": best["style"],
                "style_note": best.get("style_note", ""),
                "rate_ratio": best["rate_ratio"],
                "f0_error_st": best["f0_error_st"],
                "pause_share": best["pause_share"],
            },
        }
        _write_json(report_file, report)
        state.update(
            status="done",
            message=f"Done. Saved recipe `{saved_slug}` (round {best['round']}: speed {best['speed']:.2f}, pitch {best['pitch']:+d}).",
            saved_recipe=saved_slug,
            updated_at=time.time(),
        )
        _write_json(state_file, state)
        print("STUDIO-FINISHED autotune ok", flush=True)
        return 0
    except Exception as exc:  # noqa: BLE001
        err_msg = clean(f"{type(exc).__name__}: {exc}")
        state.update(status="failed", message=f"Auto-tune failed: {err_msg}", error=err_msg, updated_at=time.time())
        _write_json(state_file, state)
        print("STUDIO-FINISHED autotune failed", flush=True)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
