"""Runs INSIDE work/distill/piper-venv (plan 111/1.6), never in the studio's environment.

  prepare <voice.onnx> <voice.onnx.json> <out dir>   write model.onnx (with the metadata sherpa-onnx wants), tokens.txt and espeak-ng-data

The recipe is the one sherpa-onnx documents for Piper voices: metadata keys on the .onnx, a tokens.txt made from the config's phoneme_id_map, and the espeak-ng data."""
import json
import shutil
import sys
from pathlib import Path


def prepare(onnx_path, cfg_path, out_dir, espeak_dir):
    import onnx

    cfg = json.loads(Path(cfg_path).read_text(encoding="utf-8"))
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    model = onnx.load(onnx_path)
    meta = {
        "model_type": "vits", "comment": "piper", "language": "English", "voice": cfg["espeak"]["voice"], "has_espeak": "1",
        "n_speakers": str(cfg.get("num_speakers", 1)), "sample_rate": str(cfg["audio"]["sample_rate"]),
    }
    for p in list(model.metadata_props):
        if p.key in meta:
            model.metadata_props.remove(p)
    for k, v in meta.items():
        p = model.metadata_props.add()
        p.key, p.value = k, v
    onnx.save(model, str(out / "model.onnx"))
    with (out / "tokens.txt").open("w", encoding="utf-8") as fh:
        for symbol, ids in cfg["phoneme_id_map"].items():
            fh.write(f"{symbol} {ids[0]}\n")
    dest = out / "espeak-ng-data"
    if dest.exists():
        shutil.rmtree(dest)
    shutil.copytree(espeak_dir, dest)
    (out / "voice.json").write_text(json.dumps({
        "name": "Martin James", "synthetic": True, "label": "AI voice (a Piper voice trained on synthetic speech), not a real recording",
        "sample_rate": cfg["audio"]["sample_rate"], "length_scale": cfg.get("inference", {}).get("length_scale", 1.0),
        "noise_scale": cfg.get("inference", {}).get("noise_scale", 0.667), "noise_scale_w": cfg.get("inference", {}).get("noise_w", 0.8),
    }, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"ok": True, "out": str(out)}))


if __name__ == "__main__":
    prepare(sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5]) if sys.argv[1] == "prepare" else sys.exit(2)
