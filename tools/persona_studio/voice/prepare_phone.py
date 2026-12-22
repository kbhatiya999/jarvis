"""Runs INSIDE work/distill/piper-venv (plan 111/1.6, 111/1.30), never in the studio's environment.

  prepare <voice.onnx> <voice.onnx.json> <out dir> <espeak dir> [--int8]

Writes model.onnx (with the metadata sherpa-onnx wants), tokens.txt, espeak-ng-data, and voice.json.
With --int8, also writes model_int8.onnx using onnxruntime dynamic quantization (MatMul/Gemm only;
Conv stays in fp32 to avoid accuracy loss) and re-attaches the same metadata keys (quantization drops them)."""
import json
import os
import shutil
import sys
from pathlib import Path


def _apply_metadata(model, meta: dict) -> None:
    for p in list(model.metadata_props):
        if p.key in meta:
            model.metadata_props.remove(p)
    for k, v in meta.items():
        p = model.metadata_props.add()
        p.key, p.value = k, v


def prepare(onnx_path, cfg_path, out_dir, espeak_dir, *, int8: bool = False):
    import onnx

    cfg = json.loads(Path(cfg_path).read_text(encoding="utf-8"))
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    meta = {
        "model_type": "vits",
        "comment": "piper",
        "language": "English",
        "voice": cfg["espeak"]["voice"],
        "has_espeak": "1",
        "n_speakers": str(cfg.get("num_speakers", 1)),
        "sample_rate": str(cfg["audio"]["sample_rate"]),
    }

    fp32_out = out / "model.onnx"
    model = onnx.load(onnx_path)
    _apply_metadata(model, meta)
    onnx.save(model, str(fp32_out))
    fp32_bytes = fp32_out.stat().st_size

    int8_bytes = None
    variant = "fp32"
    if int8:
        from onnxruntime.quantization import QuantType, quantize_dynamic

        part = out / "model_int8.part.onnx"
        int8_out = out / "model_int8.onnx"
        quantize_dynamic(
            str(fp32_out),
            str(part),
            weight_type=QuantType.QInt8,
            op_types_to_quantize=["MatMul", "Gemm"],
        )
        q_model = onnx.load(str(part))
        _apply_metadata(q_model, meta)
        onnx.save(q_model, str(int8_out))
        part.unlink(missing_ok=True)
        int8_bytes = int8_out.stat().st_size
        variant = "fp32+int8"

    with (out / "tokens.txt").open("w", encoding="utf-8") as fh:
        for symbol, ids in cfg["phoneme_id_map"].items():
            if len(symbol) != 1:
                # 111/1.35 sherpa-onnx (ReadPiperTokens) rejects multi-character symbols such as "aɪ": the first phone test stopped with
                # "Error when reading tokens at Line aɪ 161" and produced no audio. espeak output is mapped one character at a time, so these are never used.
                continue
            fh.write(f"{symbol} {ids[0]}\n")
    dest = out / "espeak-ng-data"
    if dest.exists():
        shutil.rmtree(dest)
    shutil.copytree(espeak_dir, dest)

    voice_meta = {
        "name": "Martin James",
        "synthetic": True,
        "label": "AI voice (a Piper voice trained on synthetic speech), not a real recording",
        "sample_rate": cfg["audio"]["sample_rate"],
        "length_scale": cfg.get("inference", {}).get("length_scale", 1.0),
        "noise_scale": cfg.get("inference", {}).get("noise_scale", 0.667),
        "noise_scale_w": cfg.get("inference", {}).get("noise_w", 0.8),
        "variant": variant,
        "fp32_bytes": fp32_bytes,
    }
    if int8_bytes is not None:
        voice_meta["int8_bytes"] = int8_bytes
    voice_json = out / "voice.json"
    part_json = out / "voice.json.part"
    part_json.write_text(json.dumps(voice_meta, indent=2) + "\n", encoding="utf-8")
    os.replace(part_json, voice_json)

    print(json.dumps({"ok": True, "out": str(out), "variant": variant, "fp32_bytes": fp32_bytes, "int8_bytes": int8_bytes}))


if __name__ == "__main__":
    args = sys.argv[1:]
    if not args or args[0] != "prepare":
        sys.exit(2)
    want_int8 = "--int8" in args[1:]
    positional = [a for a in args[1:] if a != "--int8"]
    if len(positional) != 4:
        sys.exit(2)
    prepare(positional[0], positional[1], positional[2], positional[3], int8=want_int8)
