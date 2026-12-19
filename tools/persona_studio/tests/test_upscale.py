"""Plan 97/1.6: local Real-ESRGAN upscale. Real-run tests skip when the binary or models are missing."""
import numpy as np
import pytest
from PIL import Image

from core import fit, upscale
from features.fit_loop import handlers
from studio import paths

needs_ai = pytest.mark.skipif(not upscale.availability()[0], reason="Real-ESRGAN binary or models missing")
FACE = (0.35, 0.12, 0.70, 0.32)


def test_blend_math():
    ai = Image.new("RGB", (8, 8), (200, 100, 0))
    base = Image.new("RGB", (4, 4), (100, 100, 100))
    assert np.asarray(upscale.blend(ai, base, 1.0))[0, 0].tolist() == [200, 100, 0]
    assert np.asarray(upscale.blend(ai, base, 0.0))[0, 0].tolist() == [100, 100, 100]
    out = upscale.blend(ai, base, 0.7)
    assert out.size == (8, 8) and np.asarray(out)[3, 3].tolist() == [170, 100, 30]
    with pytest.raises(upscale.UpscaleError):
        upscale.blend(ai, base, 1.5)


def test_missing_binary_is_a_clear_error(monkeypatch, tmp_path):
    monkeypatch.setattr(upscale, "DEFAULT_BIN", tmp_path / "none")
    monkeypatch.setenv("JARVIS_REALESRGAN_BIN", str(tmp_path / "none"))
    monkeypatch.setattr(upscale.shutil, "which", lambda _n: None)
    ok, note = upscale.availability()
    assert not ok and "not found" in note
    with pytest.raises(upscale.UpscaleError, match="unavailable"):
        upscale.upscale(Image.new("RGB", (16, 16)))


def test_missing_models_is_a_clear_error(monkeypatch, tmp_path):
    monkeypatch.setenv("JARVIS_REALESRGAN_MODELS", str(tmp_path))
    ok, note = upscale.availability()
    assert not ok and "model" in note


def test_bad_scale():
    with pytest.raises(upscale.UpscaleError, match="2 or 4"):
        upscale.upscale(Image.new("RGB", (16, 16)), scale=3)


def test_fit_report_flags_with_fake_upscale(monkeypatch):
    monkeypatch.setattr(upscale, "upscale", lambda im, scale=4, strength=0.7, timeout=300: im.resize((im.width * 4, im.height * 4)))
    src = Image.new("RGB", (120, 214), (30, 30, 40))
    _, _, rep = fit.fit_still(src, "9:16", FACE, ai_upscale=True)
    assert rep.ai is True and rep.derived_by == "Real-ESRGAN x4plus (local) + local fit"
    _, _, rep0 = fit.fit_still(src, "9:16", FACE)
    assert rep0.ai is False and rep0.derived_by.startswith("local fit/loop")


def test_manifest_record_carries_ai_flag(monkeypatch, tmp_path):
    monkeypatch.setattr(upscale, "upscale", lambda im, scale=4, strength=0.7, timeout=300: im.resize((im.width * 4, im.height * 4)))
    monkeypatch.setattr(paths, "FIT_WORK", tmp_path / "fit")
    p = tmp_path / "in.png"
    Image.new("RGB", (120, 214), (30, 30, 40)).save(p)
    _, _, report, state = handlers.fl_fit(str(p), "outer", *FACE, 0.27, "me", "user-local", "local:x", "work", "t", True, 0.7)
    rec = state["records"]["9:16"]
    assert rec["ai"] is True and rec["derivedBy"] == "Real-ESRGAN x4plus (local) + local fit"
    assert "Real-ESRGAN" in report


@needs_ai
def test_real_upscale_4x_and_2x():
    img = Image.effect_noise((48, 64), 30).convert("RGB")
    assert upscale.upscale(img, 4, 1.0).size == (192, 256)
    assert upscale.upscale(img, 2, 0.7).size == (96, 128)
