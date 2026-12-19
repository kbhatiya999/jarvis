"""Pure audio measurements and ffmpeg command builders for the Voice Lab (plan 99/1.2, 99/1.5).

Nothing here runs a process or imports gradio. Waveforms are float arrays in [-1, 1]; a wav read from disk is
mono (n,) or multi-channel (n, channels)."""
from __future__ import annotations

import shlex
from math import gcd
from pathlib import Path

import numpy as np
from scipy.io import wavfile
from scipy.signal import resample_poly

CLIP_LEVEL = 0.999
FRAME_SECONDS = 0.02
SILENT_FLOOR_DB = -120.0


def to_float(data: np.ndarray) -> np.ndarray:
    if data.dtype == np.int16:
        return data.astype(np.float32) / 32768.0
    if data.dtype == np.int32:
        return data.astype(np.float32) / 2147483648.0
    if data.dtype == np.uint8:
        return (data.astype(np.float32) - 128.0) / 128.0
    return data.astype(np.float32)


def read_wav(path: str | Path) -> tuple[int, np.ndarray]:
    rate, data = wavfile.read(str(path))
    return int(rate), to_float(np.asarray(data))


def to_mono(x: np.ndarray) -> np.ndarray:
    return x if x.ndim == 1 else x.mean(axis=1)


def resample(x: np.ndarray, rate: int, new_rate: int) -> np.ndarray:
    if rate == new_rate:
        return x
    g = gcd(rate, new_rate)
    return resample_poly(x, new_rate // g, rate // g).astype(np.float32)


def write_wav(path: str | Path, rate: int, x: np.ndarray) -> Path:
    """Write mono 16-bit PCM. The caller picks a path that does not exist; this never checks."""
    pcm = (np.clip(x, -1.0, 1.0) * 32767.0).astype(np.int16)
    wavfile.write(str(path), int(rate), pcm)
    return Path(path)


def db(value: float) -> float:
    return float(20.0 * np.log10(max(float(value), 1e-6)))


def frame_levels(x: np.ndarray, rate: int) -> np.ndarray:
    """RMS level in dB of each 20 ms frame (mono)."""
    n = max(1, int(rate * FRAME_SECONDS))
    frames = len(x) // n
    if frames == 0:
        return np.array([db(np.sqrt(np.mean(np.square(x))) if len(x) else 0.0)])
    chunk = x[: frames * n].reshape(frames, n)
    rms = np.sqrt(np.mean(np.square(chunk), axis=1))
    return 20.0 * np.log10(np.maximum(rms, 1e-6))


def noise_floor_db(x: np.ndarray, rate: int) -> float:
    """Estimate: the level of the quietest tenth of the 20 ms frames."""
    return float(np.percentile(frame_levels(x, rate), 10))


def clipped_samples(x: np.ndarray) -> int:
    return int(np.sum(np.abs(x) >= CLIP_LEVEL))


def analyze(x: np.ndarray, rate: int, channels: int = 1) -> dict:
    """Numbers and a plain verdict for one reference clip."""
    mono = to_mono(x)
    seconds = len(mono) / rate if rate else 0.0
    peak = float(np.max(np.abs(mono))) if len(mono) else 0.0
    rms = float(np.sqrt(np.mean(np.square(mono)))) if len(mono) else 0.0
    clipped = clipped_samples(mono)
    out = {"seconds": round(seconds, 2), "rate": int(rate), "channels": int(channels),
           "peak_db": round(db(peak), 1), "mean_db": round(db(rms), 1),
           "noise_db": round(noise_floor_db(mono, rate), 1), "clipped_samples": clipped, "clipping": clipped >= 3}
    notes = []
    if out["clipping"]:
        notes.append(f"clipped ({clipped} samples at full scale): re-record quieter")
    if seconds < 6:
        notes.append("short: Chatterbox conditions on 6 to 10 s")
    if out["mean_db"] < -35:
        notes.append("very quiet: normalise or re-record closer to the microphone")
    if out["noise_db"] > -45:
        notes.append("noisy room: the noise floor is high")
    out["verdict"] = "; ".join(notes) if notes else "looks usable"
    return out


def qc_recording(x: np.ndarray, rate: int, text: str) -> dict:
    """Quality check for one recorded sentence. Only clipping blocks saving (the owner can override).

    Returns {checks: [{name, value, verdict (ok|warn|bad), detail}], blocking, summary}."""
    mono = to_mono(x)
    seconds = len(mono) / rate if rate else 0.0
    levels = frame_levels(mono, rate)
    floor = float(np.percentile(levels, 10))
    threshold = max(floor + 10.0, -60.0)
    voiced = np.where(levels > threshold)[0]
    lead = float(voiced[0] * FRAME_SECONDS) if len(voiced) else seconds
    trail = float((len(levels) - 1 - voiced[-1]) * FRAME_SECONDS) if len(voiced) else seconds
    speech = max(0.0, seconds - lead - trail)
    words = max(1, len((text or "").split()))
    per_word = speech / words
    peak = float(np.max(np.abs(mono))) if len(mono) else 0.0
    clipped = clipped_samples(mono)
    checks: list[dict] = []

    def add(name: str, value: str, verdict: str, detail: str) -> None:
        checks.append({"name": name, "value": value, "verdict": verdict, "detail": detail})

    add("clipping", f"{clipped} samples", "bad" if clipped >= 3 else "ok",
        "the waveform hits full scale: lower the input gain and retake" if clipped >= 3 else "no clipping")
    pk = db(peak)
    add("peak", f"{pk:.1f} dBFS", "warn" if pk < -24 else "ok", "quiet: move closer or raise the gain" if pk < -24 else "good level")
    add("noise floor", f"{floor:.1f} dBFS", "bad" if floor > -40 else "warn" if floor > -50 else "ok",
        "very noisy room" if floor > -40 else "some room noise" if floor > -50 else "quiet room")
    add("leading silence", f"{lead:.2f} s", "warn" if lead < 0.1 or lead > 1.5 else "ok",
        "speech starts too abruptly (may be cut)" if lead < 0.1 else "long gap before speech" if lead > 1.5 else "fine")
    add("trailing silence", f"{trail:.2f} s", "warn" if trail < 0.1 or trail > 1.5 else "ok",
        "ends too abruptly (may be cut)" if trail < 0.1 else "long gap after speech" if trail > 1.5 else "fine")
    add("duration vs words", f"{speech:.1f} s speech for {words} words ({per_word:.2f} s/word)",
        "ok" if 0.2 <= per_word <= 0.9 else "warn",
        "natural pace" if 0.2 <= per_word <= 0.9 else "too fast or too slow: did you read the whole sentence?")
    blocking = clipped >= 3
    bad = [c["name"] for c in checks if c["verdict"] == "bad"]
    warn = [c["name"] for c in checks if c["verdict"] == "warn"]
    summary = "refused: clipping (tick the override to keep it)" if blocking else \
        ("problems: " + ", ".join(bad) if bad else "") + (("; " if bad and warn else "") + "check: " + ", ".join(warn) if warn else "")
    return {"checks": checks, "blocking": blocking, "summary": summary or "good take", "seconds": round(seconds, 2)}


def shell_join(cmd: list[str]) -> str:
    return shlex.join([str(c) for c in cmd])


def trim_cmd(ffmpeg: str, src: str | Path, dst: str | Path, start: float, end: float | None) -> list[str]:
    cmd = [ffmpeg, "-y", "-v", "error", "-i", str(src), "-ss", f"{start:g}"]
    if end:
        cmd += ["-to", f"{end:g}"]
    return cmd + ["-c:a", "pcm_s16le", str(dst)]


def normalise_cmd(ffmpeg: str, src: str | Path, dst: str | Path, rate: int) -> list[str]:
    """loudnorm resamples to 192 kHz internally, so the rate is set back explicitly."""
    return [ffmpeg, "-y", "-v", "error", "-i", str(src), "-af", "loudnorm=I=-23:TP=-2:LRA=7",
            "-ar", str(rate), "-ac", "1", "-c:a", "pcm_s16le", str(dst)]


def concat_cmd(ffmpeg: str, srcs: list[str | Path], dst: str | Path, rate: int) -> list[str]:
    cmd = [ffmpeg, "-y", "-v", "error"]
    for s in srcs:
        cmd += ["-i", str(s)]
    prep = "".join(f"[{i}:a]aresample={rate},aformat=channel_layouts=mono[a{i}];" for i in range(len(srcs)))
    join = "".join(f"[a{i}]" for i in range(len(srcs))) + f"concat=n={len(srcs)}:v=0:a=1[out]"
    return cmd + ["-filter_complex", prep + join, "-map", "[out]", "-c:a", "pcm_s16le", str(dst)]
