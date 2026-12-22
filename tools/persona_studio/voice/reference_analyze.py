"""111/1.27 Per-step acoustic reference builder and measurer.

Runs INSIDE work/distill/rvc-venv (already has librosa, numpy, soundfile), never in the studio venv.

Usage:
    reference_analyze.py build [--ref WAV] [--words FILE] [--out DIR]
    reference_analyze.py measure <wav> [--words N]

Both modes print one JSON line prefixed with "STUDIO-RESULT ".
Measurements are factual acoustic numbers only (no invented closeness score).
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import time
from pathlib import Path

os.environ.setdefault("KMP_DUPLICATE_LIB_OK", "TRUE")
os.environ.setdefault("OMP_NUM_THREADS", "1")

STUDIO_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_REF_DIR = STUDIO_ROOT / "reference"
DEFAULT_WORDS = DEFAULT_REF_DIR / "reference_words.txt"
DEFAULT_OUT = DEFAULT_REF_DIR / "steps"
SR = 24000
HOP = 240  # 10 ms at 24 kHz
FRAME = 480  # 20 ms at 24 kHz
PAUSE_MIN_FRAMES = 6  # 60 ms minimum gap to count as a pause
MAX_TIGHT_PAUSE_S = 0.40  # Step 5: cap pauses at 400 ms

BASIS_TEXT = {
    "step2_plain": (
        "What this step decides: Only the words and a plain baseline reading.\n\n"
        "Basis: The plain Mac voice is a baseline and fallback input only. "
        "It does not set the target melody or voice timbre. "
        "Check that the spoken words match the exact reference transcript."
    ),
    "step3_delivery": (
        "What this step decides: How the line is said (pace, pauses, and pitch melody) before voice conversion.\n\n"
        "Basis: The expressive voice shapes rhythm, pause share, and melody before your voice model changes the timbre. "
        "Use Expressive speed to move speaking rate closer to the reference, and Expressive style to adjust pauses. "
        "The delivery hum lets you hear melody and rhythm without the speaker's voice."
    ),
    "step4_timbre": (
        "What this step decides: Timbre and pitch height of your voice model output.\n\n"
        "Basis: Pitch: the voice model keeps the input's pitch contour, so set the pitch shift so the output median pitch "
        "matches the reference median pitch. The page computes it for you below. "
        "The timbre noise lets you compare spectral balance without words or melody."
    ),
    "step5_pace": (
        "What this step decides: Final speaking pace and pause tightness of the small on-device voice.\n\n"
        "Basis: Compare the small voice against the tightened reference (pauses longer than 400 ms shortened to 400 ms). "
        "Adjust Pace (length scale, higher is slower) on Small voice -> Tune and hear to bring speaking rate closer."
    ),
}


def _default_ref_wav() -> Path:
    clean = DEFAULT_REF_DIR / "reference_clean.wav"
    if clean.is_file():
        return clean
    return DEFAULT_REF_DIR / "reference_speech.wav"


def _pause_runs(is_pause, min_frames: int = PAUSE_MIN_FRAMES) -> list[tuple[int, int]]:
    runs: list[tuple[int, int]] = []
    start: int | None = None
    for idx, flag in enumerate(is_pause):
        if flag and start is None:
            start = idx
        elif not flag and start is not None:
            if idx - start >= min_frames:
                runs.append((start, idx))
            start = None
    if start is not None and len(is_pause) - start >= min_frames:
        runs.append((start, len(is_pause)))
    return runs


def _analyze_array(y, sr: int, word_count: int | None = None) -> tuple[dict, dict]:
    import librosa
    import numpy as np

    y = np.asarray(y, dtype=np.float32)
    if y.size == 0:
        raise ValueError("Audio file is empty.")

    y_speech, _ = librosa.effects.trim(y, top_db=35)
    if y_speech.size == 0:
        y_speech = y

    speech_dur = float(y_speech.size) / float(sr)
    rms = float(np.sqrt(np.mean(np.square(y_speech)) + 1e-12))
    rms_dbfs = float(20.0 * np.log10(max(rms, 1e-12)))

    # Frame energy & pause stats across the trimmed speech span
    frame_rms = librosa.feature.rms(y=y_speech, frame_length=FRAME, hop_length=HOP, center=True)[0]
    frame_db = librosa.amplitude_to_db(frame_rms, ref=np.max(frame_rms) if frame_rms.size else 1.0)
    is_pause = frame_db < -30.0
    runs = _pause_runs(is_pause, PAUSE_MIN_FRAMES)
    pause_frames = sum(end - start for start, end in runs)
    pause_share = float(pause_frames) / float(len(is_pause)) if len(is_pause) else 0.0
    mean_pause_s = (float(pause_frames) * HOP / float(sr) / len(runs)) if runs else 0.0

    # Pitch contour via librosa.pyin (60-500 Hz)
    f0, voiced_flag, _ = librosa.pyin(y_speech, fmin=60, fmax=500, sr=sr, frame_length=2048, hop_length=HOP)
    voiced_mask = np.isfinite(f0) & (f0 > 0)
    if voiced_flag is not None:
        voiced_mask = voiced_mask & np.asarray(voiced_flag, dtype=bool)
    voiced_f0 = f0[voiced_mask]
    if voiced_f0.size > 0:
        median_f0 = float(np.median(voiced_f0))
        semi = 12.0 * np.log2(voiced_f0 / median_f0)
        f0_range_st = float(np.percentile(semi, 90) - np.percentile(semi, 10))
        f0_std_st = float(np.std(semi))
    else:
        median_f0 = None
        f0_range_st = None
        f0_std_st = None

    # Long-term average spectrum (5 bands as % of total energy)
    n_fft = 2048
    stft_mag = np.abs(librosa.stft(y_speech, n_fft=n_fft, hop_length=HOP))
    power = np.mean(np.square(stft_mag), axis=1)
    freqs = librosa.fft_frequencies(sr=sr, n_fft=n_fft)
    total_pow = float(np.sum(power)) + 1e-12
    bands = {
        "<300 Hz": round(100.0 * float(np.sum(power[freqs < 300])) / total_pow, 1),
        "300-1k Hz": round(100.0 * float(np.sum(power[(freqs >= 300) & (freqs < 1000)])) / total_pow, 1),
        "1k-3k Hz": round(100.0 * float(np.sum(power[(freqs >= 1000) & (freqs < 3000)])) / total_pow, 1),
        "3k-6k Hz": round(100.0 * float(np.sum(power[(freqs >= 3000) & (freqs < 6000)])) / total_pow, 1),
        ">6k Hz": round(100.0 * float(np.sum(power[freqs >= 6000])) / total_pow, 1),
    }

    words_per_sec = round(float(word_count) / speech_dur, 2) if (word_count and speech_dur > 0) else None

    metrics = {
        "speech_duration_s": round(speech_dur, 2),
        "median_f0_hz": round(median_f0, 1) if median_f0 is not None else None,
        "f0_range_st": round(f0_range_st, 2) if f0_range_st is not None else None,
        "f0_std_st": round(f0_std_st, 2) if f0_std_st is not None else None,
        "words_per_sec": words_per_sec,
        "word_count": int(word_count) if word_count else None,
        "pause_share": round(pause_share, 3),
        "mean_pause_s": round(mean_pause_s, 2),
        "ltas_bands": bands,
        "rms_dbfs": round(rms_dbfs, 1),
    }
    extras = {
        "y_speech": y_speech,
        "frame_rms": frame_rms,
        "f0": f0,
        "voiced_mask": voiced_mask,
        "pause_runs": runs,
        "power": power,
        "freqs": freqs,
    }
    return metrics, extras


def _synthesize_delivery_hum(y_speech, frame_rms, f0, voiced_mask, sr: int):
    import numpy as np

    n_samples = y_speech.size
    t_frames = np.arange(f0.size, dtype=np.float64) * HOP
    t_samples = np.arange(n_samples, dtype=np.float64)

    f0_clean = np.where(voiced_mask, f0, 0.0)
    f0_s = np.interp(t_samples, t_frames, f0_clean)
    voiced_s = np.interp(t_samples, t_frames, voiced_mask.astype(np.float64)) > 0.5

    env_frames = np.interp(t_samples, np.arange(frame_rms.size, dtype=np.float64) * HOP, frame_rms)
    # Softly smooth envelope to avoid clicks at voiced/unvoiced edges
    phase = 2.0 * np.pi * np.cumsum(np.where(voiced_s, f0_s, 0.0)) / float(sr)
    hum = (np.sin(phase) + 0.35 * np.sin(2.0 * phase) + 0.15 * np.sin(3.0 * phase)) * voiced_s.astype(np.float64)
    out = hum * env_frames
    rms = float(np.sqrt(np.mean(np.square(out)) + 1e-12))
    target_rms = 10.0 ** (-18.0 / 20.0)
    out = out * (target_rms / rms) if rms > 1e-8 else out
    return np.clip(out, -0.95, 0.95).astype(np.float32)


def _synthesize_timbre_noise(power, freqs, sr: int, duration_s: float = 10.0):
    import numpy as np

    n_samples = int(sr * duration_s)
    rng = np.random.default_rng(42)
    noise = rng.standard_normal(n_samples).astype(np.float64)

    # Smooth the LTAS magnitude so individual pitch harmonics vanish
    mag = np.sqrt(np.maximum(power, 0.0))
    kernel_size = 25
    kernel = np.ones(kernel_size, dtype=np.float64) / kernel_size
    smooth_mag = np.convolve(mag, kernel, mode="same")

    spec = np.fft.rfft(noise)
    out_freqs = np.fft.rfftfreq(n_samples, d=1.0 / sr)
    filt = np.interp(out_freqs, freqs, smooth_mag)
    shaped = np.fft.irfft(spec * filt, n=n_samples)

    rms = float(np.sqrt(np.mean(np.square(shaped)) + 1e-12))
    target_rms = 10.0 ** (-20.0 / 20.0)
    shaped = shaped * (target_rms / rms) if rms > 1e-8 else shaped
    return np.clip(shaped, -0.95, 0.95).astype(np.float32)


def _tighten_pauses(y_speech, runs: list[tuple[int, int]], sr: int, max_pause_s: float = MAX_TIGHT_PAUSE_S):
    import numpy as np

    max_samples = int(sr * max_pause_s)
    fade = min(int(sr * 0.01), max_samples // 4)
    chunks = []
    cursor = 0
    for start_f, end_f in runs:
        s_idx = max(cursor, start_f * HOP)
        e_idx = min(y_speech.size, end_f * HOP)
        if e_idx - s_idx > max_samples:
            keep = max_samples // 2
            left = y_speech[cursor : s_idx + keep].copy()
            right_start = e_idx - keep
            if fade > 0 and left.size >= fade and y_speech.size - right_start >= fade:
                left[-fade:] *= np.linspace(1.0, 0.0, fade, dtype=np.float32)
            chunks.append(left)
            cursor = right_start
    chunks.append(y_speech[cursor:])
    out = np.concatenate(chunks) if chunks else y_speech
    return np.clip(out, -0.99, 0.99).astype(np.float32)


def _write_wav_atomic(path: Path, data, sr: int) -> None:
    import soundfile as sf

    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_name(path.name + ".part")
    sf.write(str(part), data, sr, subtype="PCM_16", format="WAV")
    os.replace(part, path)


def _write_json_atomic(path: Path, obj: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_name(path.name + ".part")
    part.write_text(json.dumps(obj, indent=2) + "\n", encoding="utf-8")
    os.replace(part, path)


def cmd_build(ref_wav: Path, words_file: Path, out_dir: Path) -> int:
    import librosa

    if not ref_wav.is_file():
        print(f"Reference audio not found: {ref_wav}", file=sys.stderr)
        return 2
    words_text = words_file.read_text(encoding="utf-8").strip() if words_file.is_file() else ""
    word_count = len(words_text.split()) if words_text else None

    y, _ = librosa.load(str(ref_wav), sr=SR, mono=True)
    metrics, extras = _analyze_array(y, SR, word_count)

    # Step 2: Plain voice words only
    s2 = out_dir / "step2_plain"
    s2.mkdir(parents=True, exist_ok=True)
    (s2 / "words.txt").write_text((words_text + "\n") if words_text else "", encoding="utf-8")
    (s2 / "basis.txt").write_text(BASIS_TEXT["step2_plain"] + "\n", encoding="utf-8")

    # Step 3: Delivery hum (melody + rhythm, no voice)
    s3 = out_dir / "step3_delivery"
    hum = _synthesize_delivery_hum(extras["y_speech"], extras["frame_rms"], extras["f0"], extras["voiced_mask"], SR)
    _write_wav_atomic(s3 / "delivery.wav", hum, SR)
    _write_json_atomic(s3 / "delivery.json", {
        "words_per_sec": metrics["words_per_sec"],
        "pause_share": metrics["pause_share"],
        "mean_pause_s": metrics["mean_pause_s"],
        "f0_range_st": metrics["f0_range_st"],
        "f0_std_st": metrics["f0_std_st"],
        "speech_duration_s": metrics["speech_duration_s"],
        "word_count": metrics["word_count"],
    })
    (s3 / "basis.txt").write_text(BASIS_TEXT["step3_delivery"] + "\n", encoding="utf-8")

    # Step 4: Timbre shaped noise + pitch target
    s4 = out_dir / "step4_timbre"
    timbre = _synthesize_timbre_noise(extras["power"], extras["freqs"], SR, duration_s=10.0)
    _write_wav_atomic(s4 / "timbre.wav", timbre, SR)
    _write_json_atomic(s4 / "pitch_target.json", {
        "median_f0_hz": metrics["median_f0_hz"],
        "f0_range_st": metrics["f0_range_st"],
        "f0_std_st": metrics["f0_std_st"],
        "ltas_bands": metrics["ltas_bands"],
        "rms_dbfs": metrics["rms_dbfs"],
    })
    (s4 / "basis.txt").write_text(BASIS_TEXT["step4_timbre"] + "\n", encoding="utf-8")

    # Step 5: Tightened pace (pauses capped at 400 ms)
    s5 = out_dir / "step5_pace"
    pace_wav = _tighten_pauses(extras["y_speech"], extras["pause_runs"], SR, MAX_TIGHT_PAUSE_S)
    _write_wav_atomic(s5 / "pace.wav", pace_wav, SR)
    pace_metrics, _ = _analyze_array(pace_wav, SR, word_count)
    _write_json_atomic(s5 / "pace.json", {
        "words_per_sec": pace_metrics["words_per_sec"],
        "mean_pause_s": pace_metrics["mean_pause_s"],
        "pause_share": pace_metrics["pause_share"],
        "speech_duration_s": pace_metrics["speech_duration_s"],
        "word_count": pace_metrics["word_count"],
        "original_words_per_sec": metrics["words_per_sec"],
        "original_mean_pause_s": metrics["mean_pause_s"],
    })
    (s5 / "basis.txt").write_text(BASIS_TEXT["step5_pace"] + "\n", encoding="utf-8")

    summary = {
        "built_at": time.strftime("%Y-%m-%d %H:%M", time.localtime()),
        "source_wav": ref_wav.name,
        "sample_rate": SR,
        "reference": metrics,
        "pace_reference": pace_metrics,
    }
    _write_json_atomic(out_dir / "reference_metrics.json", summary)
    print("STUDIO-RESULT " + json.dumps(summary), flush=True)
    return 0


def cmd_measure(wav_path: Path, words: int | None) -> int:
    import librosa

    if not wav_path.is_file():
        print(f"Audio file not found: {wav_path}", file=sys.stderr)
        return 2
    y, _ = librosa.load(str(wav_path), sr=SR, mono=True)
    metrics, _ = _analyze_array(y, SR, words if (words and words > 0) else None)
    print("STUDIO-RESULT " + json.dumps({"wav": str(wav_path), "metrics": metrics}), flush=True)
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_build = sub.add_parser("build")
    p_build.add_argument("--ref", type=Path, default=_default_ref_wav())
    p_build.add_argument("--words", type=Path, default=DEFAULT_WORDS)
    p_build.add_argument("--out", type=Path, default=DEFAULT_OUT)

    p_meas = sub.add_parser("measure")
    p_meas.add_argument("wav", type=Path)
    p_meas.add_argument("--words", type=int, default=0)

    ns = parser.parse_args(argv)
    if ns.cmd == "build":
        return cmd_build(ns.ref, ns.words, ns.out)
    return cmd_measure(ns.wav, ns.words)


if __name__ == "__main__":
    raise SystemExit(main())
