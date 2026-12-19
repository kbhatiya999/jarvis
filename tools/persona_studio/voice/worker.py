"""A long-lived voice renderer (plan 97/1.9). Run it with the voice environment's Python, not the studio's:

    work/voice/.venv/bin/python voice/worker.py --model M --ref-audio ref.wav --ref-text "..."

It loads the model once, prints {"ready": true}, then reads one JSON job per line on stdin
({"id": 1, "text": "...", "out": "/abs/path/clip.wav"}) and answers one JSON line per job on stdout
({"id": 1, "ok": true, "seconds": 3.2} or {"id": 1, "ok": false, "error": "..."}). It exits when stdin closes.
A job may also carry (plan 99/1.3, all optional, old jobs still work): "refs" [{"audio", "text"}] to use other reference
clips than the command line, "gen" {exaggeration, cfg_weight, temperature, speed, repetition_penalty, top_p, min_p}
and "seed" (int). A different model needs a different worker process.
Everything the libraries print goes to stderr, so stdout carries only the protocol.
"""
import argparse
import json
import sys
import time
from pathlib import Path

GEN_KEYS = ("exaggeration", "cfg_weight", "temperature", "speed", "repetition_penalty", "top_p", "min_p")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--ref-audio", required=True)
    ap.add_argument("--ref-text", required=True)
    args = ap.parse_args()

    proto = sys.stdout
    sys.stdout = sys.stderr  # library prints must not corrupt the protocol

    def send(obj: dict) -> None:
        proto.write(json.dumps(obj) + "\n")
        proto.flush()

    from mlx_audio.tts.generate import generate_audio
    from mlx_audio.tts.utils import load_model

    model = load_model(model_path=args.model)
    send({"ready": True})
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        job = json.loads(line)
        try:
            out = Path(job["out"])
            out.parent.mkdir(parents=True, exist_ok=True)
            ref_audio, ref_text = args.ref_audio, args.ref_text
            refs = job.get("refs")
            if refs:
                ref_audio = [r["audio"] for r in refs] if len(refs) > 1 else refs[0]["audio"]
                ref_text = [r["text"] for r in refs] if len(refs) > 1 else refs[0]["text"]
            gen = {k: v for k, v in (job.get("gen") or {}).items() if k in GEN_KEYS}
            if job.get("seed") is not None:
                import mlx.core as mx
                mx.random.seed(int(job["seed"]))
            started = time.time()
            generate_audio(
                text=job["text"], model=model, ref_audio=ref_audio, ref_text=ref_text,
                output_path=str(out.parent), file_prefix=out.stem, audio_format="wav", verbose=False, stt_model=None,
                **gen,
            )
            produced = out.parent / f"{out.stem}_000.wav"
            if not produced.is_file() or produced.stat().st_size == 0:
                raise RuntimeError(f"no audio produced for job {job.get('id')}")
            produced.replace(out)
            send({"id": job.get("id"), "ok": True, "seconds": round(time.time() - started, 2)})
        except Exception as exc:  # one bad sentence must not stop the run
            send({"id": job.get("id"), "ok": False, "error": str(exc)[-400:]})
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
