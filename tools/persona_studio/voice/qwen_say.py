"""111/1.19, 111/1.21 Speak text with Qwen3-TTS (built-in voice Aiden, no cloning).

Usage:
    qwen_say.py <text_file> <out_wav>              write one wav to out_wav and print "seconds: N"
    qwen_say.py --batch <lines_file> <out_dir>     load the model once and write 000001.wav ... into out_dir (skips existing)
    qwen_say.py                                    say the first three reference sentences to reference/qwen/
"""
from __future__ import annotations

import json
import os
import re
import shutil
import sys
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODEL = ROOT / "models" / "expressive-tts" / "qwen3-tts-1.7b-customvoice-8bit"
DEFAULT_OUT = ROOT / "reference" / "qwen"
VOICE = "Aiden"
LANG_CODE = "English"
INSTRUCT = "Speak softly and warmly, at a slow, measured pace, with natural pauses and gentle emphasis."


def _find_wav(folder: Path, prefix: str) -> Path | None:
    direct = folder / f"{prefix}.wav"
    if direct.is_file():
        return direct
    matches = sorted(folder.glob("*.wav"))
    return matches[0] if matches else None


def _run_default() -> int:
    from mlx_audio.tts.generate import generate_audio

    DEFAULT_OUT.mkdir(parents=True, exist_ok=True)
    words = (ROOT / "reference" / "reference_words.txt").read_text(encoding="utf-8").strip()
    text = " ".join(re.split(r"(?<=[.!?])\s+", words)[:3])
    t0 = time.time()
    generate_audio(
        text=text,
        model=str(MODEL),
        voice=VOICE,
        lang_code=LANG_CODE,
        instruct=INSTRUCT,
        output_path=str(DEFAULT_OUT),
        file_prefix="qwen_aiden",
        join_audio=True,
        save=True,
        verbose=False,
    )
    (DEFAULT_OUT / "qwen_aiden.txt").write_text(text + "\n", encoding="utf-8")
    print("seconds to make it:", round(time.time() - t0, 1))
    print("files:", sorted(p.name for p in DEFAULT_OUT.iterdir()))
    return 0


def _run_cli(text_file: Path, out_wav: Path) -> int:
    if not text_file.is_file():
        print(f"text file not found: {text_file}", file=sys.stderr)
        return 2
    text = " ".join(text_file.read_text(encoding="utf-8").split())
    if not text:
        print("text file is empty", file=sys.stderr)
        return 2
    if not MODEL.is_dir():
        print(f"model folder not found: {MODEL}", file=sys.stderr)
        return 2

    from mlx_audio.tts.generate import generate_audio

    out_wav.parent.mkdir(parents=True, exist_ok=True)
    t0 = time.time()
    with tempfile.TemporaryDirectory(prefix="qwen-say-") as tmp:
        tmp_dir = Path(tmp)
        generate_audio(
            text=text,
            model=str(MODEL),
            voice=VOICE,
            lang_code=LANG_CODE,
            instruct=INSTRUCT,
            output_path=str(tmp_dir),
            file_prefix="out",
            join_audio=True,
            save=True,
            verbose=False,
        )
        produced = _find_wav(tmp_dir, "out")
        if produced is None:
            print("generate_audio produced no wav file", file=sys.stderr)
            return 1
        shutil.move(str(produced), str(out_wav))
    print(f"seconds: {time.time() - t0:.1f}")
    return 0


def _run_batch(lines_file: Path, out_dir: Path) -> int:
    if not lines_file.is_file():
        print(f"lines file not found: {lines_file}", file=sys.stderr)
        return 2
    if not MODEL.is_dir():
        print(f"model folder not found: {MODEL}", file=sys.stderr)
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

    model = load_model(model_path=str(MODEL))
    for idx, text, out_wav in todo:
        t0 = time.time()
        with tempfile.TemporaryDirectory(prefix="qwen-batch-") as tmp:
            tmp_dir = Path(tmp)
            generate_audio(
                text=text,
                model=model,
                voice=VOICE,
                lang_code=LANG_CODE,
                instruct=INSTRUCT,
                output_path=str(tmp_dir),
                file_prefix="out",
                join_audio=True,
                save=True,
                verbose=False,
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
    if len(args) == 2:
        return _run_cli(Path(args[0]), Path(args[1]))
    if len(args) == 3 and args[0] == "--batch":
        return _run_batch(Path(args[1]), Path(args[2]))
    print("usage: qwen_say.py [<text_file> <out_wav> | --batch <lines_file> <out_dir>]", file=sys.stderr)
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
