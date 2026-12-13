"""Media pipeline (plan 77/1.3): stills, animated WebP clips, Opus audio bites.

Every encoder shrinks quality, size, fps or duration step by step until the asset
fits its cap, and raises MediaError when even the smallest step does not fit.
ffmpeg and ffprobe come from mise (PATH); /opt/homebrew/bin is the fallback.
"""
from __future__ import annotations

import io
import json
import re
import shutil
import subprocess
import tempfile
from dataclasses import dataclass
from pathlib import Path

from PIL import Image

ASPECTS = {"9:16": 9 / 16, "4:5": 4 / 5}
STILL_MAX = 120 * 1024
CLIP_MAX = 800 * 1024
MP4_CLIP_MAX = 40 * 1024 * 1024
AUDIO_MAX = 80 * 1024
CLIP_SIDE_MAX = 480
CLIP_FPS_MAX = 15
LUFS_TARGET = -16.0
TOLERANCE_LU = 1.0


class MediaError(RuntimeError):
    pass


def _bin(name: str) -> str:
    found = shutil.which(name) or (f"/opt/homebrew/bin/{name}" if Path(f"/opt/homebrew/bin/{name}").exists() else None)
    if not found:
        raise MediaError(f"{name} not found on PATH (run through mise)")
    return found


def _run(args: list[str]) -> subprocess.CompletedProcess:
    proc = subprocess.run(args, capture_output=True, text=True)
    if proc.returncode != 0:
        raise MediaError(f"{args[0]} failed: {proc.stderr[-400:]}")
    return proc


# ---------------------------------------------------------------- stills

def crop_box(w: int, h: int, aspect: str, focus: tuple[float, float] = (0.5, 0.5)) -> tuple[int, int, int, int]:
    """Largest crop of w x h with the target aspect, centred on focus (0..1 per axis)."""
    target = ASPECTS[aspect]
    if w / h > target:
        cw, ch = round(h * target), h
    else:
        cw, ch = w, round(w / target)
    left = min(max(round(focus[0] * w - cw / 2), 0), w - cw)
    top = min(max(round(focus[1] * h - ch / 2), 0), h - ch)
    return left, top, left + cw, top + ch


def crop_still(img: Image.Image, aspect: str, focus: tuple[float, float] = (0.5, 0.5)) -> Image.Image:
    return img.convert("RGB").crop(crop_box(img.width, img.height, aspect, focus))


def _webp_bytes(img: Image.Image, quality: int) -> bytes:
    buf = io.BytesIO()
    img.save(buf, "WEBP", quality=quality, method=6)
    return buf.getvalue()


def encode_still(img: Image.Image, aspect: str, focus: tuple[float, float] = (0.5, 0.5),
                 max_bytes: int = STILL_MAX, heights: tuple[int, ...] = (1280, 1024, 800, 640, 480)) -> bytes:
    """Crop to aspect and encode WebP <= max_bytes; adaptive quality, then smaller size."""
    cropped = crop_still(img, aspect, focus)
    for height in heights:
        scaled = cropped if cropped.height <= height else cropped.resize(
            (round(cropped.width * height / cropped.height), height), Image.LANCZOS)
        lo, hi, best = 20, 92, None
        while lo <= hi:  # binary search the highest quality that fits
            mid = (lo + hi) // 2
            data = _webp_bytes(scaled, mid)
            if len(data) <= max_bytes:
                best, lo = data, mid + 1
            else:
                hi = mid - 1
        if best:
            return best
    raise MediaError(f"still does not fit {max_bytes} bytes even at {heights[-1]} px")


def still_from_file(path: str | Path, aspect: str, focus: tuple[float, float] = (0.5, 0.5)) -> bytes:
    with Image.open(path) as im:
        return encode_still(im, aspect, focus)


# ---------------------------------------------------------------- clips

@dataclass
class ClipResult:
    data: bytes
    w: int
    h: int
    fps: float
    duration_ms: int


# (max side, fps, quality) steps tried in order, then the duration is shortened and the ladder retried
CLIP_LADDER = [(480, 15, 70), (480, 12, 55), (400, 12, 45), (360, 10, 40), (320, 10, 30), (240, 8, 25)]


def _encode_clip(src: str, out: Path, start: float, dur: float, side: int, fps: int, q: int) -> None:
    vf = f"fps={fps},scale='min({side},iw)':'min({side},ih)':force_original_aspect_ratio=decrease:flags=lanczos"
    _run([_bin("ffmpeg"), "-y", "-v", "error", "-ss", str(start), "-t", str(dur), "-i", src,
          "-vf", vf, "-an", "-c:v", "libwebp_anim", "-lossless", "0", "-quality", str(q),
          "-compression_level", "6", "-loop", "0", str(out)])


def _probe_webp(data: bytes, fps: int) -> tuple[int, int, int]:
    """Width, height and duration (ms, from frame count at the encoded fps) of an animated WebP."""
    with Image.open(io.BytesIO(data)) as im:
        return im.width, im.height, round(getattr(im, "n_frames", 1) * 1000 / fps)


def make_clip(src: str | Path, start: float = 0.0, duration: float = 3.0, max_bytes: int = CLIP_MAX) -> ClipResult:
    """ffmpeg trim + scale <= 480 px + <= 15 fps -> animated WebP <= max_bytes."""
    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp) / "clip.webp"
        dur = duration
        while dur >= 0.5:
            for side, fps, q in CLIP_LADDER:
                _encode_clip(str(src), out, start, dur, side, fps, q)
                if out.stat().st_size <= max_bytes:
                    data = out.read_bytes()
                    w, h, total = _probe_webp(data, fps)
                    return ClipResult(data, w, h, float(fps), total)
            dur = round(dur * 0.7, 2)
    raise MediaError(f"clip does not fit {max_bytes} bytes")


def _parse_fps(rate: str) -> float:
    if "/" in rate:
        num, den = rate.split("/", 1)
        if float(den) != 0:
            return round(float(num) / float(den), 3)
    return round(float(rate), 3) if rate else 30.0


def probe_video(path: str | Path) -> tuple[int, int, float, int]:
    """Return (width, height, fps, duration_ms) of a video file via ffprobe."""
    proc = _run([
        _bin("ffprobe"), "-v", "error", "-select_streams", "v:0",
        "-show_entries", "stream=width,height,r_frame_rate,avg_frame_rate,duration",
        "-show_entries", "format=duration", "-of", "json", str(path),
    ])
    info = json.loads(proc.stdout or "{}")
    streams = info.get("streams") or []
    if not streams:
        raise MediaError(f"no video stream found in {path}")
    s = streams[0]
    w, h = int(s["width"]), int(s["height"])
    fps = _parse_fps(s.get("avg_frame_rate") or s.get("r_frame_rate") or "30/1")
    if fps <= 0:
        fps = _parse_fps(s.get("r_frame_rate") or "30/1")
    dur_s = float(s.get("duration") or (info.get("format") or {}).get("duration") or 1.0)
    return w, h, fps, max(1, round(dur_s * 1000))


def make_mp4_clip(src: str | Path, start: float = 0.0, duration: float | None = None,
                  max_bytes: int = MP4_CLIP_MAX) -> ClipResult:
    """Keep a valid <= max_bytes MP4 clip as-is when untrimmed, or trim/transcode muted H.264 MP4 <= max_bytes."""
    src_path = Path(src)
    if src_path.suffix.lower() == ".mp4" and start <= 0.0 and src_path.is_file() and src_path.stat().st_size <= max_bytes:
        w, h, fps, duration_ms = probe_video(src_path)
        if duration is None or duration <= 0.0 or duration_ms <= round(duration * 1000) + 100:
            return ClipResult(src_path.read_bytes(), w, h, fps, duration_ms)

    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp) / "clip.mp4"
        for side, crf in ((1080, 23), (1080, 28), (720, 28), (720, 34)):
            vf = f"scale='min({side},iw)':'min({side},ih)':force_original_aspect_ratio=decrease"
            cmd = [_bin("ffmpeg"), "-y", "-v", "error"]
            if start > 0.0:
                cmd += ["-ss", str(start)]
            if duration is not None and duration > 0.0:
                cmd += ["-t", str(duration)]
            cmd += ["-i", str(src_path), "-vf", vf, "-an", "-c:v", "libx264", "-crf", str(crf),
                    "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(out)]
            _run(cmd)
            if out.stat().st_size <= max_bytes:
                w, h, fps, duration_ms = probe_video(out)
                return ClipResult(out.read_bytes(), w, h, fps, duration_ms)
    raise MediaError(f"mp4 clip does not fit {max_bytes} bytes")


# ---------------------------------------------------------------- audio

@dataclass
class AudioResult:
    data: bytes
    duration_ms: int
    lufs: float


def _json_tail(stderr: str) -> dict:
    matches = re.findall(r"\{[^{}]*\}", stderr, re.S)
    if not matches:
        raise MediaError("no loudnorm statistics in ffmpeg output")
    return json.loads(matches[-1])


def measure_lufs(path: str | Path) -> float:
    proc = _run([_bin("ffmpeg"), "-hide_banner", "-nostats", "-i", str(path), "-af",
                 f"loudnorm=I={LUFS_TARGET}:TP=-1.5:LRA=11:print_format=json", "-f", "null", "-"])
    return float(_json_tail(proc.stderr)["input_i"])


def make_audio(src: str | Path, start: float = 0.0, duration: float = 6.0, max_bytes: int = AUDIO_MAX) -> AudioResult:
    """Trim, two-pass loudnorm to -16 LUFS, mono Opus in .ogg <= max_bytes."""
    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp) / "bite.ogg"
        dur = duration
        while dur >= 0.5:
            trim = [_bin("ffmpeg"), "-hide_banner", "-nostats", "-y", "-ss", str(start), "-t", str(dur), "-i", str(src), "-ac", "1"]
            base = f"loudnorm=I={LUFS_TARGET}:TP=-1.5:LRA=11"
            stats = _json_tail(_run(trim + ["-af", base + ":print_format=json", "-f", "null", "-"]).stderr)
            af = (f"{base}:measured_I={stats['input_i']}:measured_TP={stats['input_tp']}:measured_LRA={stats['input_lra']}"
                  f":measured_thresh={stats['input_thresh']}:offset={stats['target_offset']}:linear=true")
            for kbps in (32, 24, 16, 12):
                _run(trim + ["-af", af, "-ar", "48000", "-c:a", "libopus", "-b:a", f"{kbps}k", "-application", "voip", str(out)])
                if out.stat().st_size <= max_bytes:
                    return AudioResult(out.read_bytes(), round(dur * 1000), measure_lufs(out))
            dur = round(dur * 0.7, 2)
    raise MediaError(f"audio does not fit {max_bytes} bytes")
