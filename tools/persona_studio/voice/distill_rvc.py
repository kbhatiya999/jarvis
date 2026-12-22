"""Runs INSIDE work/distill/rvc-venv (plan 101), never in the studio's environment.

  check <model.pth>   open the file with torch.load(weights_only=True) and say whether it is an RVC v2 model
  convert <jobs.json> convert each job's src wav into its out wav (22050 Hz mono 16-bit)

torch.load is forced to weights_only=True for the whole process, and every download path is blocked."""
import json
import os
import sys


def force_safe_torch():
    import torch

    original = torch.load

    def load(*args, **kwargs):
        kwargs["weights_only"] = True
        return original(*args, **kwargs)

    torch.load = load
    return torch


def check(path):
    torch = force_safe_torch()
    try:
        cpt = torch.load(path, map_location="cpu")
        version = cpt.get("version", "v1")
        if "config" not in cpt or "emb_g.weight" not in cpt.get("weight", {}):
            raise ValueError("not an RVC voice model (no config or weight)")
        if version != "v2":
            raise ValueError(f"this is RVC {version}; only v2 is supported")
        print(json.dumps({"ok": True, "version": version, "sample_rate": int(cpt["config"][-1]), "f0": int(cpt.get("f0", 1))}))
    except Exception as exc:  # the studio shows this text
        print(json.dumps({"ok": False, "error": f"{type(exc).__name__}: {str(exc)[:600]}"}))
        sys.exit(2)


def tighten(y, sr, thresh_db=-40.0, max_pause_s=0.3, lead_s=0.05):
    """111/1.34 trim leading/trailing silence and cap every pause at max_pause_s, so training clips match the reference's tight pace
    (the reference spends about 10% of its time in pauses; the converted clips spent 23-31%)."""
    import numpy as np

    y = np.asarray(y, dtype=np.float32)
    frame = max(1, int(sr * 0.02))
    n = len(y) // frame
    if n < 4:
        return y
    rms = np.sqrt(np.mean(y[: n * frame].reshape(n, frame) ** 2, axis=1) + 1e-12)
    loud = 20 * np.log10(rms / (rms.max() + 1e-12)) > thresh_db
    idx = np.flatnonzero(loud)
    if idx.size == 0:
        return y
    first, last = int(idx[0]), int(idx[-1])
    keep_lead = int(lead_s / 0.02)
    parts, run = [], 0
    max_frames = max(1, int(max_pause_s / 0.02))
    for i in range(max(0, first - keep_lead), min(n, last + 1 + keep_lead)):
        if loud[i]:
            run = 0
            parts.append(y[i * frame:(i + 1) * frame])
        else:
            run += 1
            if run <= max_frames:
                parts.append(y[i * frame:(i + 1) * frame])
    return np.concatenate(parts) if parts else y


def convert(jobs_file):
    # KMP_DUPLICATE_LIB_OK and one thread: torch and faiss each bring an OpenMP runtime, and on this Mac the cpu path segfaults (exit 139) without them
    os.environ.update(HF_HUB_OFFLINE="1", TRANSFORMERS_OFFLINE="1", PYTORCH_ENABLE_MPS_FALLBACK="1", KMP_DUPLICATE_LIB_OK="TRUE", OMP_NUM_THREADS="1")
    with open(jobs_file, encoding="utf-8") as fh:
        spec = json.load(fh)
    force_safe_torch()
    import wget

    def refuse(url, *args, **kwargs):
        raise RuntimeError(f"Refusing to download {url}: run the setup on step 1.")

    wget.download = refuse

    import librosa
    import numpy as np
    import soundfile as sf
    from fast_rvc import RVCInference

    if spec["index"]:
        import faiss

        faiss.read_index(spec["index"])  # the library would otherwise carry on silently without it
    # cpu by default: on mps the library's half-precision path stops with "trunc_divide not supported for float16" (seen 2026-12-22)
    rvc = RVCInference(models_dir=spec["engine_dir"], device=spec.get("device") or os.environ.get("STUDIO_RVC_DEVICE", "cpu"))
    rvc.load_model(spec["model"], spec["index"] or None)
    for job in spec["jobs"]:
        audio, sr = librosa.load(job["src"], sr=16000, mono=True)
        out, out_sr = rvc.infer(audio_data=audio, sr=sr, pitch=spec["pitch"], f0_method=spec["f0_method"],
                                index_rate=spec["index_rate"])
        out = np.asarray(out)
        if not np.all(np.isfinite(out.astype(np.float64))):
            # seen 2026-12-22 on one clip: the converter returned NaN/inf; try once without the retrieval index, then zero what stays bad
            out, out_sr = rvc.infer(audio_data=audio, sr=sr, pitch=spec["pitch"], f0_method=spec["f0_method"], index_rate=0.0)
            out = np.nan_to_num(np.asarray(out).astype(np.float64), nan=0.0, posinf=0.0, neginf=0.0)
            print("STUDIO-NOTE a clip needed a retry without the index", flush=True)
        if np.issubdtype(out.dtype, np.integer):
            out = out.astype(np.float32) / 32768.0
        out = librosa.resample(out.astype(np.float32), orig_sr=out_sr, target_sr=spec["sample_rate"])
        if os.environ.get("STUDIO_TIGHTEN_CLIPS") == "1":
            out = tighten(out, spec["sample_rate"])
        part = job["out"] + ".part"
        sf.write(part, np.clip(out, -1.0, 1.0), spec["sample_rate"], subtype="PCM_16", format="WAV")
        os.replace(part, job["out"])
        print("STUDIO-DONE " + json.dumps({"out": job["out"]}), flush=True)


if __name__ == "__main__":
    {"check": check, "convert": convert}[sys.argv[1]](sys.argv[2])
