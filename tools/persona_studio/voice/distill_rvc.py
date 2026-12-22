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


def tighten(y, sr, thresh_db=-40.0, max_pause_s=0.3, lead_s=0.05, tail_s=0.0, fade_ms=0.0):
    """111/1.34 trim leading/trailing silence and cap every pause at max_pause_s, so training clips match the reference's tight pace
    (the reference spends about 10% of its time in pauses; the converted clips spent 23-31%).

    111/1.43 optional tail_s keeps natural decay after the last loud frame (with lead of max(lead_s, 0.1)),
    and optional fade_ms applies linear fade-in/out at clip ends and crossfades both seams of capped pauses.
    With defaults tail_s=0.0 and fade_ms=0.0, output matches the earlier behaviour."""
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
    tail_s = max(0.0, float(tail_s or 0.0))
    fade_ms = max(0.0, float(fade_ms or 0.0))
    if tail_s > 0.0:
        keep_lead = int(max(lead_s, 0.1) / 0.02)
        keep_tail = int(round(tail_s / 0.02))
    else:
        keep_lead = int(lead_s / 0.02)
        keep_tail = keep_lead
    max_frames = max(1, int(max_pause_s / 0.02))
    start_f = max(0, first - keep_lead)
    end_f = min(n, last + 1 + keep_tail)

    segments = []
    cur_start = None
    cur_end = None
    run = 0
    for i in range(start_f, end_f):
        keep = False
        if loud[i]:
            run = 0
            keep = True
        else:
            run += 1
            if run <= max_frames:
                keep = True
        if keep:
            if cur_start is None:
                cur_start = i
            elif i > cur_end:
                segments.append(y[cur_start * frame:cur_end * frame].copy())
                cur_start = i
            cur_end = i + 1
    if cur_start is not None:
        segments.append(y[cur_start * frame:cur_end * frame].copy())
    if not segments:
        return y
    if fade_ms <= 0.0:
        return np.concatenate(segments)

    fade_n = max(0, int(round(sr * fade_ms / 1000.0)))
    out = segments[0]
    for seg in segments[1:]:
        xf = min(fade_n, len(out) // 2, len(seg) // 2)
        if xf > 0:
            ramp = np.linspace(0.0, 1.0, xf, dtype=np.float32)
            overlap = out[-xf:] * (1.0 - ramp) + seg[:xf] * ramp
            out = np.concatenate([out[:-xf], overlap, seg[xf:]])
        else:
            out = np.concatenate([out, seg])
    edge_in = min(fade_n, len(out))
    edge_out = min(fade_n, len(out))
    if edge_in > 0:
        out[:edge_in] *= np.linspace(0.0, 1.0, edge_in, dtype=np.float32)
    if edge_out > 0:
        out[-edge_out:] *= np.linspace(1.0, 0.0, edge_out, dtype=np.float32)
    return out


def apply_treble_shelf(y, sr, treble_db):
    """111/1.43 Smooth FFT-domain high-shelf: +treble_db above 3 kHz and +treble_db/2 above 6 kHz,
    smoothed over 500 Hz, then peak-normalised to the original peak so loudness is unchanged."""
    import numpy as np

    db = float(treble_db or 0.0)
    if abs(db) < 1e-6 or len(y) < 16:
        return np.asarray(y, dtype=np.float32)
    x = np.asarray(y, dtype=np.float64)
    old_peak = float(np.max(np.abs(x)))
    if old_peak < 1e-8:
        return np.asarray(y, dtype=np.float32)
    freqs = np.fft.rfftfreq(len(x), d=1.0 / float(sr))
    w3 = 0.5 * (1.0 + np.tanh((freqs - 3000.0) / 500.0))
    w6 = 0.5 * (1.0 + np.tanh((freqs - 6000.0) / 500.0))
    gain_db = db * w3 + (db * 0.5) * w6
    gain = 10.0 ** (gain_db / 20.0)
    y_eq = np.fft.irfft(np.fft.rfft(x) * gain, n=len(x))
    new_peak = float(np.max(np.abs(y_eq)))
    if new_peak > 1e-8:
        y_eq = y_eq * (old_peak / new_peak)
    return y_eq.astype(np.float32)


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
    protect = max(0.0, min(0.5, float(spec.get("protect", 0.33))))
    treble_db = float(spec.get("treble_db", 0.0))
    tail_s = max(0.0, float(spec.get("tail_s", 0.0)))
    fade_ms = max(0.0, float(spec.get("fade_ms", 0.0)))
    for job in spec["jobs"]:
        audio, sr = librosa.load(job["src"], sr=16000, mono=True)
        out, out_sr = rvc.infer(audio_data=audio, sr=sr, pitch=spec["pitch"], f0_method=spec["f0_method"],
                                index_rate=spec["index_rate"], protect=protect)
        out = np.asarray(out)
        if not np.all(np.isfinite(out.astype(np.float64))):
            # seen 2026-12-22 on one clip: the converter returned NaN/inf; try once without the retrieval index, then zero what stays bad
            out, out_sr = rvc.infer(audio_data=audio, sr=sr, pitch=spec["pitch"], f0_method=spec["f0_method"],
                                    index_rate=0.0, protect=protect)
            out = np.nan_to_num(np.asarray(out).astype(np.float64), nan=0.0, posinf=0.0, neginf=0.0)
            print("STUDIO-NOTE a clip needed a retry without the index", flush=True)
        if np.issubdtype(out.dtype, np.integer):
            out = out.astype(np.float32) / 32768.0
        out = librosa.resample(out.astype(np.float32), orig_sr=out_sr, target_sr=spec["sample_rate"])
        if os.environ.get("STUDIO_TIGHTEN_CLIPS") == "1":
            out = tighten(out, spec["sample_rate"], tail_s=tail_s, fade_ms=fade_ms)
        if abs(treble_db) >= 1e-6:
            out = apply_treble_shelf(out, spec["sample_rate"], treble_db)
        part = job["out"] + ".part"
        sf.write(part, np.clip(out, -1.0, 1.0), spec["sample_rate"], subtype="PCM_16", format="WAV")
        os.replace(part, job["out"])
        print("STUDIO-DONE " + json.dumps({"out": job["out"]}), flush=True)


if __name__ == "__main__":
    {"check": check, "convert": convert}[sys.argv[1]](sys.argv[2])
