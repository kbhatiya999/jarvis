"""Local AI upscale with Real-ESRGAN ncnn (plan 97/1.6). No network, general model only.

The binary comes from mise (github:xinntao/Real-ESRGAN-ncnn-vulkan). The release carries no models, so the
x4plus model files sit in the git-ignored work/realesrgan/models folder. Never use a face-restore model:
it rebuilds faces. The result is AI-derived: callers must record ai: true and the tool name.

Env overrides: JARVIS_REALESRGAN_BIN, JARVIS_REALESRGAN_MODELS.
"""
from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
from pathlib import Path

import numpy as np
from PIL import Image

HERE = Path(__file__).resolve().parents[1]
MODEL = "realesrgan-x4plus"  # general model only
DERIVED_BY_AI = "Real-ESRGAN x4plus (local) + local fit"
DEFAULT_BIN = Path.home() / ".local/share/mise/installs/github-xinntao-real-esrgan-ncnn-vulkan/0.2.0/realesrgan-ncnn-vulkan"
DEFAULT_MODELS = HERE / "work" / "realesrgan" / "models"
DEFAULT_STRENGTH = 0.7


class UpscaleError(RuntimeError):
    pass


def find_binary() -> Path | None:
    env = os.environ.get("JARVIS_REALESRGAN_BIN")
    for cand in ([Path(env)] if env else []) + [DEFAULT_BIN]:
        if cand.is_file() and os.access(cand, os.X_OK):
            return cand
    found = shutil.which("realesrgan-ncnn-vulkan")
    return Path(found) if found else None


def find_models() -> Path | None:
    env = os.environ.get("JARVIS_REALESRGAN_MODELS")
    d = Path(env) if env else DEFAULT_MODELS
    return d if (d / f"{MODEL}.param").is_file() and (d / f"{MODEL}.bin").is_file() else None


def availability() -> tuple[bool, str]:
    """(ok, note). The note says what is missing."""
    if find_binary() is None:
        return False, "realesrgan-ncnn-vulkan not found (mise install, or set JARVIS_REALESRGAN_BIN)"
    if find_models() is None:
        return False, f"{MODEL} model files not found (set JARVIS_REALESRGAN_MODELS or fill work/realesrgan/models)"
    return True, "ready"


def blend(ai: Image.Image, base: Image.Image, strength: float) -> Image.Image:
    """strength 1 = all AI, 0 = all Lanczos base (resized to the AI size). Keeps some film grain."""
    if not 0.0 <= strength <= 1.0:
        raise UpscaleError("strength must be between 0 and 1")
    ai = ai.convert("RGB")
    base = base.convert("RGB").resize(ai.size, Image.LANCZOS)
    if strength >= 1.0:
        return ai
    if strength <= 0.0:
        return base
    a = np.asarray(ai, np.float32)
    b = np.asarray(base, np.float32)
    return Image.fromarray(np.clip(strength * a + (1 - strength) * b + 0.5, 0, 255).astype(np.uint8))


def upscale(img: Image.Image, scale: int = 4, strength: float = DEFAULT_STRENGTH, timeout: int = 300) -> Image.Image:
    """Run a 2x or 4x pass. The model is 4x; 2x is the 4x result downscaled with Lanczos."""
    if scale not in (2, 4):
        raise UpscaleError("scale must be 2 or 4")
    ok, note = availability()
    if not ok:
        raise UpscaleError("AI upscale unavailable: " + note)
    binary, models = find_binary(), find_models()
    src = img.convert("RGB")
    with tempfile.TemporaryDirectory(prefix="resrgan_") as tmp:
        tin, tout = Path(tmp) / "in.png", Path(tmp) / "out.png"
        src.save(tin)
        cmd = [str(binary), "-i", str(tin), "-o", str(tout), "-n", MODEL, "-m", str(models), "-s", "4", "-f", "png"]
        try:
            res = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
        except subprocess.TimeoutExpired as exc:
            raise UpscaleError(f"Real-ESRGAN timed out after {timeout} s") from exc
        if res.returncode != 0 or not tout.is_file():
            raise UpscaleError("Real-ESRGAN failed: " + (res.stderr or res.stdout).strip()[-300:])
        with Image.open(tout) as o:
            ai = o.convert("RGB")
    if scale == 2:
        ai = ai.resize((src.width * 2, src.height * 2), Image.LANCZOS)
    return blend(ai, src, strength)
