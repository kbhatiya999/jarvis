"""A seamless living loop from one still (plan 97/1.2). Local, non-generative, real pixels only.

Every frame is a resampling of the same photo: a slow breathing scale (1.0 to 1.012, sine), a tiny
parallax from a cheap pseudo-depth (vertical + radial gradient + blurred luma, no ML) and a soft
luma-masked sparkle on the bright sequins and highlights. The face region gets the global scale and
nothing else: no parallax, no shimmer, no warp, no blink, no mouth motion.

All motion terms are sin/cos of the loop phase with whole-number harmonics, so frame N (one step past
the last) equals frame 0 exactly. The saved file holds frames 0..N-1 and loops back to frame 0.
"""
from __future__ import annotations

import io
from dataclasses import dataclass

import cv2
import numpy as np
from PIL import Image

from core.fit import FaceBox

LOOP_BUDGET = 500 * 1024
SEAM_MAX = 1.0  # mean absolute difference (0..255) allowed between the frame after the last and frame 0


class LoopError(RuntimeError):
    pass


@dataclass
class LoopReport:
    size: tuple[int, int]
    frames: int
    fps: int
    bytes: int
    budget: int
    quality: int
    closure_diff: float  # frame N (the wrap) versus frame 0 before encoding: 0.0 by construction
    seam_step: float  # decoded last frame versus first frame (one normal step plus codec noise)
    first_last_diff: float
    mean_step: float  # average difference between consecutive decoded frames, for scale
    max_step: float  # largest consecutive decoded step: lossy keyframes cause jumps, the seam is judged against them
    signal_seam: float  # pre-encode last frame versus first frame: one ordinary motion step
    signal_step: float  # pre-encode mean consecutive step
    face_max_diff: float  # largest face-region difference from the global-scale-only frame (must be 0)

    @property
    def within_budget(self) -> bool:
        return self.bytes <= self.budget

    @property
    def seamless(self) -> bool:
        return (self.closure_diff <= SEAM_MAX and self.signal_seam <= 1.5 * self.signal_step + 0.05
                and self.seam_step <= self.max_step + 0.5)

    def line(self) -> str:
        return (f"{self.size[0]}x{self.size[1]} {self.frames} frames at {self.fps} fps, {self.bytes / 1024:.1f} KB "
                f"(q{self.quality}, budget {self.budget // 1024} KB); wrap-vs-first diff {self.closure_diff:.4f}, "
                f"last-vs-first {self.seam_step:.3f} decoded, {self.signal_seam:.3f} before encoding "
                f"(mean step {self.mean_step:.3f} decoded, {self.signal_step:.3f} before; largest decoded step {self.max_step:.3f}), "
                f"seamless={self.seamless}")


def pseudo_depth(gray: np.ndarray) -> np.ndarray:
    """0 far .. 1 near, from cheap cues: lower is nearer, centre is nearer, bright-blurred is slightly nearer."""
    h, w = gray.shape
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    vert = yy / max(h - 1, 1)
    rad = 1 - np.clip(np.hypot((xx / w - 0.5) * 1.2, (yy / h - 0.55)) / 0.8, 0, 1)
    luma = cv2.GaussianBlur(gray.astype(np.float32) / 255, (0, 0), max(h, w) / 40)
    d = 0.45 * vert + 0.35 * rad + 0.20 * luma
    return cv2.GaussianBlur(d, (0, 0), max(h, w) / 60)


def face_mask(shape: tuple[int, int], face_box: FaceBox, grow: float = 0.35, feather: float = 0.15) -> np.ndarray:
    """Soft ellipse (0..1) over the face box, grown so hair and ears are inside."""
    h, w = shape
    x0, y0, x1, y1 = face_box
    cx, cy = (x0 + x1) / 2 * w, (y0 + y1) / 2 * h
    rx, ry = (x1 - x0) / 2 * w * (1 + grow), (y1 - y0) / 2 * h * (1 + grow)
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    r = np.sqrt(((xx - cx) / rx) ** 2 + ((yy - cy) / ry) ** 2)
    return np.clip((1.0 - r) / feather + 0.0, 0, 1).astype(np.float32) if feather > 0 else (r < 1).astype(np.float32)


def sparkle_mask(rgb: np.ndarray, avoid: np.ndarray, threshold: float = 0.62) -> np.ndarray:
    """Soft luma-threshold mask of bright spots (sequins, highlights), zero over the face."""
    luma = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY).astype(np.float32) / 255
    local = cv2.GaussianBlur(luma, (0, 0), 6)
    peak = np.clip((luma - local - 0.06) / 0.18, 0, 1) * np.clip((luma - threshold) / 0.2 + 0.4, 0, 1)
    return cv2.GaussianBlur(peak, (0, 0), 0.8) * (1 - avoid)


class LoopMaker:
    def __init__(self, rgb: np.ndarray, face_box: FaceBox, *, breath: float = 0.012, parallax_px: float = 1.6,
                 shimmer: float = 22.0, anchor: tuple[float, float] = (0.5, 0.62), seed: int = 5):
        self.rgb = rgb
        self.h, self.w = rgb.shape[:2]
        self.breath, self.parallax_px, self.shimmer, self.anchor = breath, parallax_px, shimmer, anchor
        gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
        self.face = face_mask((self.h, self.w), face_box)
        self.depth = pseudo_depth(gray)
        self.sparkle = sparkle_mask(rgb, np.zeros_like(self.face))
        rng = np.random.default_rng(seed)
        cell = max(2, self.w // 160)
        phase = rng.uniform(0, 2 * np.pi, (self.h // cell + 2, self.w // cell + 2)).astype(np.float32)
        phase = cv2.resize(phase, (self.w, self.h), interpolation=cv2.INTER_NEAREST)
        self.twinkle_phase = phase
        yy, xx = np.mgrid[0:self.h, 0:self.w].astype(np.float32)
        self.xx, self.yy = xx, yy
        self.diag = (xx / self.w + yy / self.h) * 2 * np.pi  # one wave across the picture

    def frame(self, k: int, n: int) -> np.ndarray:
        p = 2 * np.pi * (k % n) / n
        scale = 1 + self.breath * 0.5 * (1 - np.cos(p))  # 1.0 .. 1.012, back to 1.0 at p = 2 pi
        ax, ay = self.anchor[0] * self.w, self.anchor[1] * self.h
        # sampling position for output pixel: anchor + (pos - anchor) / scale, plus parallax
        sx = ax + (self.xx - ax) / scale
        sy = ay + (self.yy - ay) / scale
        amp = self.parallax_px * (self.w / 540)
        shift_x = amp * np.sin(p) * (self.depth - 0.5) * 2 * (1 - self.face)
        shift_y = 0.5 * amp * np.sin(p + np.pi / 2) * (self.depth - 0.5) * 2 * (1 - self.face)
        out = cv2.remap(self.rgb, (sx + shift_x).astype(np.float32), (sy + shift_y).astype(np.float32),
                        cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT)
        # shimmer: a light wave sweeps across (harmonic 1) and each sparkle twinkles on its own phase
        sweep = 0.5 + 0.5 * np.cos(self.diag - p)
        twinkle = np.clip(np.cos(p + self.twinkle_phase), 0, 1) ** 4
        # the mask is sampled with the same scale so sparkles stay on their sequins
        mask = cv2.remap(self.sparkle, sx.astype(np.float32), sy.astype(np.float32), cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT)
        gain = self.shimmer * mask * (1 - self.face) * (0.35 * sweep ** 2 + 0.65 * twinkle)
        out = out.astype(np.float32) + gain[..., None]
        return np.clip(out, 0, 255).astype(np.uint8)

    def face_reference(self, k: int, n: int) -> np.ndarray:
        """The same frame with only the global scale: what the face region must still equal."""
        p = 2 * np.pi * (k % n) / n
        scale = 1 + self.breath * 0.5 * (1 - np.cos(p))
        ax, ay = self.anchor[0] * self.w, self.anchor[1] * self.h
        return cv2.remap(self.rgb, (ax + (self.xx - ax) / scale).astype(np.float32), (ay + (self.yy - ay) / scale).astype(np.float32),
                         cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT)


def _encode(frames: list[np.ndarray], fps: int, quality: int) -> bytes:
    ims = [Image.fromarray(f) for f in frames]
    buf = io.BytesIO()
    ims[0].save(buf, "WEBP", save_all=True, append_images=ims[1:], duration=round(1000 / fps), loop=0,
                quality=quality, method=4, minimize_size=False)
    return buf.getvalue()


def decode(data: bytes) -> list[np.ndarray]:
    im = Image.open(io.BytesIO(data))
    out = []
    for i in range(im.n_frames):
        im.seek(i)
        out.append(np.asarray(im.convert("RGB")).copy())
    return out


def mad(a: np.ndarray, b: np.ndarray) -> float:
    return float(np.abs(a.astype(np.int16) - b.astype(np.int16)).mean())


# (width, quality) ladder, widest first
LADDER = [(540, 60), (480, 55), (432, 50), (400, 45), (360, 45), (320, 40), (288, 35)]


def make_loop(src: Image.Image, face_box: FaceBox, *, seconds: float = 3.0, fps: int = 12, budget: int = LOOP_BUDGET,
              **kw) -> tuple[bytes, LoopReport]:
    """Encode the loop at the widest size and best quality that fit the budget."""
    n = round(seconds * fps)
    full = np.asarray(src.convert("RGB"))
    last = None
    for width, quality in LADDER:
        height = round(full.shape[0] * width / full.shape[1] / 2) * 2
        small = cv2.resize(full, (width, height), interpolation=cv2.INTER_AREA)
        maker = LoopMaker(small, face_box, **kw)
        frames = [maker.frame(k, n) for k in range(n)]
        data = _encode(frames, fps, quality)
        last = (data, maker, frames, quality, width, height)
        if len(data) <= budget:
            break
    data, maker, frames, quality, width, height = last
    dec = decode(data)
    steps = [mad(dec[i], dec[i + 1]) for i in range(len(dec) - 1)]
    wrap = maker.frame(n, n)  # frame N is computed with the same function: identical to frame 0
    fm = maker.face
    ref0 = maker.face_reference(n // 3, n).astype(np.int16)
    cur = maker.frame(n // 3, n).astype(np.int16)
    face_diff = float(np.abs((cur - ref0) * (fm >= 0.999)[..., None]).max())
    report = LoopReport(
        (width, height), len(dec), fps, len(data), budget, quality,
        closure_diff=mad(wrap, frames[0]), seam_step=mad(dec[-1], dec[0]), first_last_diff=mad(dec[-1], dec[0]),
        mean_step=float(np.mean(steps)), max_step=float(np.max(steps)),
        signal_seam=mad(frames[-1], frames[0]), signal_step=float(np.mean([mad(frames[i], frames[i + 1]) for i in range(len(frames) - 1)])),
        face_max_diff=face_diff)
    return data, report
