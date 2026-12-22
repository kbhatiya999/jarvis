"""111/1.21 Background clip maker for the Small voice screen.

Runs as a detached subprocess started by features/audio/small_voice_handlers.py:
    python voice/small_voice_job.py <dataset_dir>/clip_spec.json

Phase 1: generate expressive clips (000001.wav ...) via voice/qwen_say.py --batch
         (offline-first `uv run --offline --with mlx-audio`, loading Qwen3-TTS once).
Phase 2: convert each expressive clip through your voice model via voice/distill_rvc.py
         (loading your voice model once), writing 22050 Hz mono wavs + metadata.csv.

Skips clips already on disk so it resumes cleanly if interrupted.
Never prints the voice model name or its path into logs or status files.
"""
from __future__ import annotations

import json
import os
import re
import signal
import subprocess
import sys
import time
from pathlib import Path

STUDIO_ROOT = Path(__file__).resolve().parents[1]
if str(STUDIO_ROOT) not in sys.path:
    sys.path.insert(0, str(STUDIO_ROOT))

from core import distill  # noqa: E402

_ACTIVE_PROC: subprocess.Popen | None = None
_STOPPING = False


def _sanitize_builder(secrets: list[str]):
    items = sorted({s for s in secrets if s}, key=len, reverse=True)
    patterns = [(re.compile(re.escape(s), re.IGNORECASE), "your voice model") for s in items]

    def clean(text: str) -> str:
        out = str(text or "")
        for pat, repl in patterns:
            out = pat.sub(repl, out)
        return out

    return clean


def _write_state(path: Path, state: dict) -> None:
    part = path.with_name(path.name + ".part")
    state = {**state, "updated_at": time.time()}
    part.write_text(json.dumps(state, indent=2) + "\n", encoding="utf-8")
    os.replace(part, path)


def _count_wavs(folder: Path, total: int) -> int:
    count = 0
    for i in range(1, total + 1):
        p = folder / f"{i:06d}.wav"
        if p.is_file() and p.stat().st_size > 0:
            count += 1
    return count


def _run_stream(cmd: list[str], cwd: Path, clean, on_line) -> tuple[int, list[str]]:
    global _ACTIVE_PROC
    tail: list[str] = []
    proc = subprocess.Popen(
        cmd,
        cwd=str(cwd),
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        bufsize=1,
    )
    _ACTIVE_PROC = proc
    try:
        assert proc.stdout is not None
        for raw in proc.stdout:
            line = clean(raw.rstrip())
            if line:
                print(line, flush=True)
                tail = [*tail[-15:], line]
                on_line(line)
            if _STOPPING and proc.poll() is None:
                proc.terminate()
        rc = proc.wait()
        return rc, tail
    finally:
        _ACTIVE_PROC = None
        if proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                proc.kill()


def _handle_stop(signum, frame) -> None:  # noqa: ARG001
    global _STOPPING
    _STOPPING = True
    proc = _ACTIVE_PROC
    if proc is not None and proc.poll() is None:
        proc.terminate()


def _update_avg(prev: float | None, sample: float) -> float:
    if prev is None:
        return round(sample, 2)
    return round(prev * 0.75 + sample * 0.25, 2)


def main(argv: list[str] | None = None) -> int:
    os.environ["STUDIO_TIGHTEN_CLIPS"] = "1"  # 111/1.34 training clips are tightened (pauses capped at 0.3 s, ends trimmed)
    args = sys.argv[1:] if argv is None else argv
    if len(args) != 1:
        print("usage: small_voice_job.py <clip_spec.json>", file=sys.stderr)
        return 2

    spec_path = Path(args[0])
    spec = json.loads(spec_path.read_text(encoding="utf-8"))

    root = Path(spec["root"])
    dataset_dir = Path(spec["dataset_dir"])
    lines_file = Path(spec.get("lines_file") or (dataset_dir / "lines.txt"))
    expr_dir = dataset_dir / "expressive"
    wav_dir = dataset_dir / "wavs"
    state_file = dataset_dir / "clip_job.json"
    rows: list[str] = spec["lines"]
    total = len(rows)

    model_name = str(spec.get("model") or "")
    model_pth = Path(spec["model_pth"])
    model_idx = Path(spec["model_idx"]) if spec.get("model_idx") else None
    cfg: dict = spec["cfg"]
    uv = str(spec["uv"])
    qwen_script = str(spec["qwen_script"])
    expr_model = str(spec.get("expressive_model") or "").strip()
    expr_voice = str(spec.get("expressive_voice") or "").strip()
    expr_style = str(spec.get("expressive_style") or "").strip()
    expr_speed = spec.get("expressive_speed")

    qwen_extra: list[str] = []
    if expr_model:
        qwen_extra += ["--model", expr_model]
    if expr_voice:
        qwen_extra += ["--voice", expr_voice]
    if expr_style:
        qwen_extra += ["--instruct", expr_style]
    if isinstance(expr_speed, (int, float)) and abs(float(expr_speed) - 1.0) > 1e-6:
        qwen_extra += ["--speed", f"{float(expr_speed):.2f}"]

    clean = _sanitize_builder([
        model_name,
        str(model_pth),
        str(model_pth.parent),
        str(model_idx) if model_idx else "",
    ])

    signal.signal(signal.SIGTERM, _handle_stop)
    signal.signal(signal.SIGINT, _handle_stop)

    expr_dir.mkdir(parents=True, exist_ok=True)
    wav_dir.mkdir(parents=True, exist_ok=True)
    clips = [(f"{i:06d}", expr_dir / f"{i:06d}.wav", text) for i, text in enumerate(rows, 1)]

    started_at = time.time()
    expr_done = _count_wavs(expr_dir, total)
    conv_done = _count_wavs(wav_dir, total)
    avg_expr_sec: float | None = None
    avg_conv_sec: float | None = None

    state = {
        "pid": os.getpid(),
        "status": "running",
        "stage": "starting",
        "total": total,
        "expressive_done": expr_done,
        "converted_done": conv_done,
        "avg_expr_sec": avg_expr_sec,
        "avg_conv_sec": avg_conv_sec,
        "started_at": started_at,
        "error": "",
    }
    _write_state(state_file, state)

    def finalize(status: str, error: str = "", rc: int = 0) -> int:
        distill.write_metadata(dataset_dir, clips)
        state.update(
            status=status,
            stage=status,
            expressive_done=_count_wavs(expr_dir, total),
            converted_done=_count_wavs(wav_dir, total),
            avg_expr_sec=avg_expr_sec,
            avg_conv_sec=avg_conv_sec,
            error=clean(error),
        )
        _write_state(state_file, state)
        marker = "ok" if status == "done" else status
        print(f"STUDIO-FINISHED clips {marker}", flush=True)
        return rc

    try:
        # Phase 1: Qwen3-TTS expressive input (offline-first, then online fallback)
        if expr_done < total:
            state["stage"] = "expressive"
            _write_state(state_file, state)
            print(f"Phase 1: making expressive voice clips ({expr_done} of {total} already done).", flush=True)

            def on_expr_line(line: str) -> None:
                nonlocal expr_done, avg_expr_sec
                if not line.startswith("STUDIO-DONE "):
                    return
                try:
                    info = json.loads(line[len("STUDIO-DONE "):])
                except ValueError:
                    return
                sec = info.get("seconds")
                if isinstance(sec, (int, float)) and sec > 0:
                    avg_expr_sec = _update_avg(avg_expr_sec, float(sec))
                expr_done = _count_wavs(expr_dir, total)
                state.update(expressive_done=expr_done, avg_expr_sec=avg_expr_sec)
                _write_state(state_file, state)

            base_cmd = [uv, "run", "--offline", "--with", "mlx-audio", "python", qwen_script, "--batch", str(lines_file.resolve()), str(expr_dir.resolve()), *qwen_extra]
            rc, tail = _run_stream(base_cmd, STUDIO_ROOT, clean, on_expr_line)
            if _STOPPING:
                return finalize("stopped", rc=0)
            expr_done = _count_wavs(expr_dir, total)
            if rc != 0 or expr_done < total:
                print("Offline expressive voice run incomplete; retrying without --offline.", flush=True)
                online_cmd = [uv, "run", "--with", "mlx-audio", "python", qwen_script, "--batch", str(lines_file.resolve()), str(expr_dir.resolve()), *qwen_extra]
                rc, tail = _run_stream(online_cmd, STUDIO_ROOT, clean, on_expr_line)
                if _STOPPING:
                    return finalize("stopped", rc=0)
                expr_done = _count_wavs(expr_dir, total)
            if rc != 0 or expr_done < total:
                detail = " ".join(tail[-3:]).strip()
                msg = f"Could not finish making the expressive clips ({expr_done} of {total} done, exit {rc})."
                if detail:
                    msg = f"{msg} {detail}"
                return finalize("failed", error=msg, rc=1)

        if _STOPPING:
            return finalize("stopped", rc=0)

        # Phase 2: convert missing clips through your voice model (loaded once)
        todo = [
            (src, wav_dir / f"{stem}.wav")
            for stem, src, _ in clips
            if src.is_file() and not ((wav_dir / f"{stem}.wav").is_file() and (wav_dir / f"{stem}.wav").stat().st_size > 0)
        ]
        conv_done = _count_wavs(wav_dir, total)
        if todo:
            state.update(stage="converting", expressive_done=expr_done, converted_done=conv_done)
            _write_state(state_file, state)
            print(f"Phase 2: converting clips through your voice model ({conv_done} of {total} already done).", flush=True)
            jobs_file = dataset_dir / "jobs.json"
            job_cfg = dict(cfg)
            for key in ("protect", "treble_db", "tail_s", "fade_ms"):
                if key not in job_cfg and key in spec and spec[key] is not None:
                    job_cfg[key] = float(spec[key])
            payload = distill.jobs_payload(root, model_pth, model_idx, job_cfg, todo)
            jobs_file.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

            last_conv_t = time.monotonic()

            def on_conv_line(line: str) -> None:
                nonlocal conv_done, avg_conv_sec, last_conv_t
                if not line.startswith("STUDIO-DONE "):
                    return
                now = time.monotonic()
                dt = now - last_conv_t
                last_conv_t = now
                if dt > 0:
                    avg_conv_sec = _update_avg(avg_conv_sec, dt)
                distill.write_metadata(dataset_dir, clips)
                conv_done = _count_wavs(wav_dir, total)
                state.update(converted_done=conv_done, avg_conv_sec=avg_conv_sec)
                _write_state(state_file, state)

            rc, tail = _run_stream(distill.convert_command(root, jobs_file), root, clean, on_conv_line)
            if _STOPPING:
                return finalize("stopped", rc=0)
            conv_done = _count_wavs(wav_dir, total)
            if rc != 0 or conv_done < total:
                detail = " ".join(tail[-3:]).strip()
                msg = f"Could not finish converting the clips ({conv_done} of {total} done, exit {rc})."
                if detail:
                    msg = f"{msg} {detail}"
                return finalize("failed", error=msg, rc=1)

        return finalize("done", rc=0)
    except Exception as exc:  # noqa: BLE001
        if _STOPPING:
            return finalize("stopped", rc=0)
        return finalize("failed", error=f"{type(exc).__name__}: {exc}", rc=1)


if __name__ == "__main__":
    raise SystemExit(main())
