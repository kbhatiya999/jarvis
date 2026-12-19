"""Fit a still to the folded phone (plan 97/1.1). Local and non-generative.

Keeps the real photo's pixels: denoise (mild), Lanczos upscale, unsharp, and an edge-colour
"outpaint" (reflect + blur + colour match) that only extends a plain background. No ML, no
generated faces. Masters: outer 9:16 1080x1920 and inner 4:5 1080x1350.

Stage geometry (PersonaLayer.kt): the picture is scaled to fill and cropped top-aligned, then the
stage zooms about 8 percent and drifts, so nothing important may sit within 12 percent of an edge
and the face must sit at y 12 to 45 percent (top bar above, thumb orb below).
"""
from __future__ import annotations

import io
from dataclasses import dataclass, field

import cv2
import numpy as np
from PIL import Image
from scipy import ndimage

MASTERS = {"9:16": (1080, 1920), "4:5": (1080, 1350)}
TARGETS = {"outer": ["9:16"], "inner": ["4:5"], "both": ["9:16", "4:5"]}
STILL_BUDGET = 110 * 1024  # schema max is 120 KB (122880 bytes)
LOCAL_DERIVED_BY = "local fit/loop (not AI-generated)"
AI_DERIVED_BY = "Real-ESRGAN x4plus (local) + local fit"
SAFE_EDGE = 0.12
FACE_Y_RANGE = (0.12, 0.45)

# Face box: (x0, y0, x1, y1) as fractions of the source picture. "Face" means the skin of the head;
# the hair above it may rise a little above the safe band.
FaceBox = tuple[float, float, float, float]


class FitError(RuntimeError):
    pass


@dataclass
class FitReport:
    aspect: str
    size: tuple[int, int]
    bytes: int
    quality: int
    budget: int
    scale: float
    face_box: FaceBox  # after fitting, fractions of the master
    outpainted: float  # share of the master that is filled, not photo
    safe: bool
    notes: list[str] = field(default_factory=list)
    ai: bool = False
    derived_by: str = LOCAL_DERIVED_BY

    @property
    def within_budget(self) -> bool:
        return self.bytes <= self.budget

    def line(self) -> str:
        fb = ", ".join(f"{v * 100:.0f}%" for v in self.face_box)
        return (f"{self.aspect} {self.size[0]}x{self.size[1]} {self.bytes / 1024:.1f} KB (q{self.quality}, budget {self.budget // 1024} KB), "
                f"face x0 y0 x1 y1 = {fb}, outpainted {self.outpainted * 100:.0f}%, safe={self.safe}")


def estimate_face_box(img: Image.Image) -> FaceBox | None:
    """OpenCV's bundled Haar cascade, only when the package ships it (opencv-python-headless 5 does not).

    Returns None when no cascade or no face: the caller then supplies the box (the Studio has sliders)."""
    import cv2
    import os
    path = os.path.join(getattr(getattr(cv2, "data", None), "haarcascades", "") or "", "haarcascade_frontalface_default.xml")
    if not os.path.isfile(path):
        return None
    gray = cv2.cvtColor(np.asarray(img.convert("RGB")), cv2.COLOR_RGB2GRAY)
    faces = cv2.CascadeClassifier(path).detectMultiScale(gray, 1.1, 5)
    if len(faces) == 0:
        return None
    x, y, w, h = max(faces, key=lambda f: f[2] * f[3])
    H, W = gray.shape
    return (x / W, y / H, (x + w) / W, (y + h) / H)


# ---------------------------------------------------------------- cleanup

def clean_source(rgb: np.ndarray, denoise: float = 3.0) -> np.ndarray:
    """Mild non-local-means denoise. Grey pictures use the single channel version."""
    if denoise <= 0:
        return rgb
    chroma = float(np.abs(rgb[..., 0].astype(int) - rgb[..., 2].astype(int)).mean())
    if chroma < 2.0:
        g = cv2.fastNlMeansDenoising(cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY), None, denoise, 5, 15)
        return cv2.cvtColor(g, cv2.COLOR_GRAY2RGB)
    return cv2.fastNlMeansDenoisingColored(rgb, None, denoise, denoise, 5, 15)


def unsharp(rgb: np.ndarray, amount: float = 0.5, sigma: float = 1.4) -> np.ndarray:
    blur = cv2.GaussianBlur(rgb, (0, 0), sigma)
    return cv2.addWeighted(rgb, 1 + amount, blur, -amount, 0)


# ---------------------------------------------------------------- outpaint (no generation)

def extend_background(canvas: np.ndarray, covered: np.ndarray, keep_out: np.ndarray | None = None) -> np.ndarray:
    """Fill the uncovered part of canvas from the photo's own edge colours.

    near the seam: mirrored photo, lightly blurred; far from it: the nearest edge colour, smoothly
    blurred, so detail fades and nothing new is invented. keep_out (bool, canvas size) marks areas whose
    mirrored copy must not be used (the face)."""
    h, w = covered.shape
    if covered.all():
        return canvas
    dist, idx = ndimage.distance_transform_edt(~covered, return_indices=True)
    nearest = canvas[idx[0], idx[1]].astype(np.float32)

    # normalised blur of the nearest colour so the far field is a soft gradient, not stripes
    smooth = np.stack([cv2.GaussianBlur(nearest[..., c], (0, 0), 45) for c in range(3)], -1)

    # mirror: sample the photo reflected across the nearest covered edge point
    ey, ex = idx
    ry = np.clip(2 * ey - np.arange(h)[:, None], 0, h - 1)
    rx = np.clip(2 * ex - np.arange(w)[None, :], 0, w - 1)
    ok = covered[ry, rx]
    mirrored = canvas[np.where(ok, ry, ey), np.where(ok, rx, ex)].astype(np.float32)
    if keep_out is not None:
        bad = keep_out[np.where(ok, ry, ey), np.where(ok, rx, ex)]
        mirrored = np.where(bad[..., None], nearest, mirrored)
    mid = np.stack([cv2.GaussianBlur(mirrored[..., c], (0, 0), 7) for c in range(3)], -1)

    # blend by distance from the seam
    w_mid = np.exp(-dist / 70.0)[..., None]
    fill = w_mid * mid + (1 - w_mid) * smooth
    # soft transition at the seam itself
    seam = np.clip(1 - dist / 12.0, 0, 1)[..., None]
    fill = seam * (0.5 * fill + 0.5 * nearest) + (1 - seam) * fill

    # grain like the photo's own, so the fill does not look plastic
    hf = canvas.astype(np.float32) - cv2.GaussianBlur(canvas.astype(np.float32), (0, 0), 2)
    sigma = float(hf[covered].std()) if covered.any() else 0.0
    rng = np.random.default_rng(7)
    fill = fill + rng.normal(0, min(sigma, 3.0) * 0.6, fill.shape).astype(np.float32)

    out = canvas.astype(np.float32).copy()
    out[~covered] = fill[~covered]
    # feather the seam band from the covered side by blending a few pixels
    band = (covered & (ndimage.distance_transform_edt(covered) < 6))
    if band.any():
        soft = cv2.GaussianBlur(out, (0, 0), 3)
        a = (1 - ndimage.distance_transform_edt(covered) / 6.0).clip(0, 1)[..., None] * 0.6
        out = np.where(band[..., None], a * soft + (1 - a) * out, out)
    return np.clip(out, 0, 255).astype(np.uint8)


# ---------------------------------------------------------------- fit

def _encode(img: Image.Image, budget: int) -> tuple[bytes, int]:
    best = None
    for q in range(90, 19, -4):
        buf = io.BytesIO()
        img.save(buf, "WEBP", quality=q, method=6)
        best = (buf.getvalue(), q)
        if len(best[0]) <= budget:
            return best
    return best  # smallest tried; the report says it is over budget


def fit_still(src: Image.Image, aspect: str, face_box: FaceBox, *, face_h: float | None = None,
              face_cx: float = 0.5, face_cy: float = 0.28, budget: int = STILL_BUDGET,
              denoise: float = 3.0, sharpen: float = 0.5,
              ai_upscale: bool | float = False) -> tuple[Image.Image, bytes, FitReport]:
    """Fit src into the aspect master. Returns (image, webp bytes, report).

    face_h: preferred face-box height as a share of the master height (default 0.27 for 9:16, 0.30 for 4:5);
    the photo is scaled up further when that lets it fill the master without outpainting and the face stays at most 33 percent tall.
    face_cx, face_cy: where the face-box centre should land (shifted when needed to keep photo, not fill, at the edges).
    """
    if aspect not in MASTERS:
        raise FitError(f"unknown aspect {aspect!r}")
    W, H = MASTERS[aspect]
    x0, y0, x1, y1 = face_box
    if not (0 <= x0 < x1 <= 1 and 0 <= y0 < y1 <= 1):
        raise FitError(f"face box {face_box} is not inside the picture")
    face_h = face_h or (0.27 if aspect == "9:16" else 0.30)

    ai_strength = 0.0
    if ai_upscale:  # True means the default strength; a number is the blend strength (0 to 1)
        from core import upscale as _up  # local import: the AI step is optional
        ai_strength = _up.DEFAULT_STRENGTH if ai_upscale is True else float(ai_upscale)
        if ai_strength > 0:
            src = _up.upscale(src, 4, ai_strength)  # grows the source 4x; the fit below scales back down
    rgb = np.asarray(src.convert("RGB"))
    sh, sw = rgb.shape[:2]
    rgb = clean_source(rgb, denoise if not ai_strength else min(denoise, 1.0))

    scale = face_h * H / ((y1 - y0) * sh)
    cover = max(W / sw, H / sh)  # smallest scale at which the photo alone fills the master
    notes = []
    if ai_strength > 0:
        notes.append(f"AI upscale (Real-ESRGAN x4plus, local) blended at strength {ai_strength:.2f}")
    if cover > scale and cover * (y1 - y0) * sh <= 0.33 * H:
        scale = cover  # the face still fits the band, so no filled background is needed
    nw, nh = round(sw * scale), round(sh * scale)
    up = cv2.resize(rgb, (nw, nh), interpolation=cv2.INTER_AREA if nw < sw else cv2.INTER_LANCZOS4)
    if sharpen > 0:
        up = unsharp(up, sharpen)

    # place: face centre to (face_cx, face_cy), then nudge so the photo covers the canvas where it can
    fcx, fcy = (x0 + x1) / 2 * nw, (y0 + y1) / 2 * nh
    ox, oy = round(face_cx * W - fcx), round(face_cy * H - fcy)
    if nw >= W:  # cover the canvas width with photo, unless that pushes the face out of the safe columns
        ox_cov = min(max(ox, W - nw), 0)
        lo_x, hi_x = (ox_cov + x0 * nw) / W, (ox_cov + x1 * nw) / W
        if SAFE_EDGE <= lo_x and hi_x <= 1 - SAFE_EDGE:
            ox = ox_cov
        else:  # shift only as far as the safe columns need; the gap at the side is filled
            need = max(hi_x - (1 - SAFE_EDGE), 0) - max(SAFE_EDGE - lo_x, 0)
            ox = ox_cov - round(need * W)
            notes.append("photo shifted so the face is in the safe columns: one side is filled background")
    if nh >= H:  # no gap at the bottom, if that moves the face by at most 6 percent
        oy_cov = min(max(oy, H - nh), 0)
        if abs(oy_cov - oy) <= 0.06 * H:
            oy = oy_cov
        else:
            notes.append("photo cannot cover the bottom without moving the face out of place: bottom is filled")

    canvas = np.zeros((H, W, 3), np.uint8)
    covered = np.zeros((H, W), bool)
    keep = np.zeros((H, W), bool)
    # paste with clipping
    cx0, cy0 = max(ox, 0), max(oy, 0)
    cx1, cy1 = min(ox + nw, W), min(oy + nh, H)
    if cx1 <= cx0 or cy1 <= cy0:
        raise FitError("the photo does not overlap the master")
    canvas[cy0:cy1, cx0:cx1] = up[cy0 - oy:cy1 - oy, cx0 - ox:cx1 - ox]
    covered[cy0:cy1, cx0:cx1] = True
    fx0, fx1 = int(ox + x0 * nw), int(ox + x1 * nw)
    fy0, fy1 = int(oy + y0 * nh), int(oy + y1 * nh)
    pad = int(0.08 * H)
    keep[max(fy0 - pad, 0):min(fy1 + pad, H), max(fx0 - pad, 0):min(fx1 + pad, W)] = True

    out = extend_background(canvas, covered, keep)
    outpainted = float(1 - covered.mean())
    img = Image.fromarray(out)
    data, q = _encode(img, budget)

    fb = (max(fx0, 0) / W, max(fy0, 0) / H, min(fx1, W) / W, min(fy1, H) / H)
    safe = (SAFE_EDGE <= fb[0] and fb[2] <= 1 - SAFE_EDGE and FACE_Y_RANGE[0] <= fb[1] and fb[3] <= FACE_Y_RANGE[1])
    if not safe:
        notes.append("face box is outside the safe band (x 12-88 percent, y 12-45 percent): adjust face_h / face_cy")
    if outpainted > 0.25:
        notes.append(f"{outpainted * 100:.0f}% of the master is filled background: check the edges by eye")
    if len(data) > budget:
        notes.append(f"over budget at q{q}: lower face_h or accept")
    report = FitReport(aspect, (W, H), len(data), q, budget, round(scale, 3), fb, outpainted, safe, notes,
                       ai=ai_strength > 0, derived_by=AI_DERIVED_BY if ai_strength > 0 else LOCAL_DERIVED_BY)
    return img, data, report


def fit_targets(src: Image.Image, target: str, face_box: FaceBox, **kw) -> dict[str, tuple[Image.Image, bytes, FitReport]]:
    if target not in TARGETS:
        raise FitError(f"target must be one of {list(TARGETS)}")
    return {a: fit_still(src, a, face_box, **kw) for a in TARGETS[target]}
