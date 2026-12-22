"""111/1.19, 111/1.21, 111/1.22, 111/1.23 Speak text with Qwen3-TTS (built-in speaker, no cloning).

Usage:
    qwen_say.py <text_file> <out_wav> [--model DIR] [--voice V] [--instruct I] [--speed S]
    qwen_say.py --batch <lines_file> <out_dir> [--model DIR] [--voice V] [--instruct I] [--speed S]
    qwen_say.py
"""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import sys
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
EXPRESSIVE_ROOT = ROOT / "models" / "expressive-tts"
MODEL = EXPRESSIVE_ROOT / "qwen3-tts-1.7b-customvoice-8bit"
DEFAULT_OUT = ROOT / "reference" / "_cache" / "qwen"
VOICE = "Aiden"
LANG_CODE = "English"
INSTRUCT = "Speak softly and warmly, at a slow, measured pace, with natural pauses and gentle emphasis."


def _resolve_model_dir(model_arg: str | None) -> Path:
    raw = str(model_arg or "").strip()
    if not raw:
        return MODEL
    p = Path(raw)
    if p.is_absolute():
        return p
    return EXPRESSIVE_ROOT / raw


def _find_wav(folder: Path, prefix: str) -> Path | None:
    direct = folder / f"{prefix}.wav"
    if direct.is_file():
        return direct
    matches = sorted(folder.glob("*.wav"))
    return matches[0] if matches else None


def _gen_kwargs(voice: str | None, instruct: str | None, speed: float | None) -> dict:
    kwargs: dict = {
        "voice": (voice or "").strip() or VOICE,
        "lang_code": LANG_CODE,
        "instruct": instruct if instruct is not None and instruct.strip() else INSTRUCT,
        "join_audio": True,
        "save": True,
        "verbose": False,
    }
    if speed is not None and abs(float(speed) - 1.0) > 1e-6:
        kwargs["speed"] = float(speed)
    return kwargs


def _run_default() -> int:
    from mlx_audio.tts.generate import generate_audio

    DEFAULT_OUT.mkdir(parents=True, exist_ok=True)
    words = (ROOT / "reference" / "reference_words.txt").read_text(encoding="utf-8").strip()
    text = " ".join(re.split(r"(?<=[.!?])\s+", words)[:3])
    t0 = time.time()
    generate_audio(
        text=text,
        model=str(MODEL),
        output_path=str(DEFAULT_OUT),
        file_prefix="qwen_aiden",
        **_gen_kwargs(VOICE, INSTRUCT, None),
    )
    (DEFAULT_OUT / "qwen_aiden.txt").write_text(text + "\n", encoding="utf-8")
    print("seconds to make it:", round(time.time() - t0, 1))
    print("files:", sorted(p.name for p in DEFAULT_OUT.iterdir()))
    return 0


def _run_cli(
    text_file: Path,
    out_wav: Path,
    model_dir: Path,
    voice: str | None,
    instruct: str | None,
    speed: float | None,
) -> int:
    if not text_file.is_file():
        print(f"text file not found: {text_file}", file=sys.stderr)
        return 2
    text = " ".join(text_file.read_text(encoding="utf-8").split())
    if not text:
        print("text file is empty", file=sys.stderr)
        return 2
    if not model_dir.is_dir():
        print(f"model folder not found: {model_dir}", file=sys.stderr)
        return 2

    from mlx_audio.tts.generate import generate_audio

    out_wav.parent.mkdir(parents=True, exist_ok=True)
    t0 = time.time()
    try:
        with tempfile.TemporaryDirectory(prefix="qwen-say-") as tmp:
            tmp_dir = Path(tmp)
            generate_audio(
                text=text,
                model=str(model_dir),
                output_path=str(tmp_dir),
                file_prefix="out",
                **_gen_kwargs(voice, instruct, speed),
            )
            produced = _find_wav(tmp_dir, "out")
            if produced is None:
                print("generate_audio produced no wav file", file=sys.stderr)
                return 1
            shutil.move(str(produced), str(out_wav))
    except Exception as exc:  # noqa: BLE001
        print(f"could not load or run expressive model '{model_dir.name}': {exc}", file=sys.stderr, flush=True)
        return 1
    print(f"seconds: {time.time() - t0:.1f}")
    return 0


def _run_batch(
    lines_file: Path,
    out_dir: Path,
    model_dir: Path,
    voice: str | None,
    instruct: str | None,
    speed: float | None,
) -> int:
    if not lines_file.is_file():
        print(f"lines file not found: {lines_file}", file=sys.stderr)
        return 2
    if not model_dir.is_dir():
        print(f"model folder not found: {model_dir}", file=sys.stderr)
        return 2

    rows = [" ".join(line.split()) for line in lines_file.read_text(encoding="utf-8").splitlines()]
    rows = [line for line in rows if line]
    if not rows:
        print("lines file is empty", file=sys.stderr)
        return 2

    out_dir.mkdir(parents=True, exist_ok=True)
    todo: list[tuple[int, str, Path]] = []
    for idx, text in enumerate(rows, 1):
        out_wav = out_dir / f"{idx:06d}.wav"
        if out_wav.is_file() and out_wav.stat().st_size > 0:
            continue
        todo.append((idx, text, out_wav))

    if not todo:
        print(f"STUDIO-BATCH-COMPLETE {json.dumps({'done': len(rows), 'total': len(rows)})}", flush=True)
        return 0

    from mlx_audio.tts.generate import generate_audio
    from mlx_audio.tts.utils import load_model

    try:
        model = load_model(model_path=str(model_dir))
    except Exception as exc:  # noqa: BLE001
        print(f"could not load expressive model '{model_dir.name}': {exc}", file=sys.stderr, flush=True)
        return 1

    kwargs = _gen_kwargs(voice, instruct, speed)
    for idx, text, out_wav in todo:
        t0 = time.time()
        with tempfile.TemporaryDirectory(prefix="qwen-batch-") as tmp:
            tmp_dir = Path(tmp)
            generate_audio(
                text=text,
                model=model,
                output_path=str(tmp_dir),
                file_prefix="out",
                **kwargs,
            )
            produced = _find_wav(tmp_dir, "out")
            if produced is None:
                print(f"generate_audio produced no wav file for line {idx}", file=sys.stderr, flush=True)
                return 1
            part = out_wav.with_name(out_wav.name + ".part")
            shutil.move(str(produced), str(part))
            os.replace(part, out_wav)
        elapsed = round(time.time() - t0, 2)
        print("STUDIO-DONE " + json.dumps({"index": idx, "out": str(out_wav), "seconds": elapsed}), flush=True)

    print(f"STUDIO-BATCH-COMPLETE {json.dumps({'done': len(rows), 'total': len(rows)})}", flush=True)
    return 0


def main(argv: list[str] | None = None) -> int:
    args = sys.argv[1:] if argv is None else argv
    if len(args) == 0:
        return _run_default()

    parser = argparse.ArgumentParser(add_help=True)
    parser.add_argument("--batch", nargs=2, metavar=("LINES_FILE", "OUT_DIR"))
    parser.add_argument("--model", default=None)
    parser.add_argument("--voice", default=None)
    parser.add_argument("--instruct", default=None)
    parser.add_argument("--speed", type=float, default=None)
    parser.add_argument("positional", nargs="*")
    ns = parser.parse_args(args)
    model_dir = _resolve_model_dir(ns.model)

    if ns.batch:
        if ns.positional:
            print("usage: qwen_say.py --batch <lines_file> <out_dir> [--model DIR] [--voice V] [--instruct I] [--speed S]", file=sys.stderr)
            return 2
        return _run_batch(Path(ns.batch[0]), Path(ns.batch[1]), model_dir, ns.voice, ns.instruct, ns.speed)

    if len(ns.positional) == 2:
        return _run_cli(Path(ns.positional[0]), Path(ns.positional[1]), model_dir, ns.voice, ns.instruct, ns.speed)

    print("usage: qwen_say.py [<text_file> <out_wav> | --batch <lines_file> <out_dir>] [--model DIR] [--voice V] [--instruct I] [--speed S]", file=sys.stderr)
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
