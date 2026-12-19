"""Plan 97: fit, loop and the Fit and Loop tab. Synthetic pictures only (no fan media in the repo)."""
import io
import shutil

import gradio as gr
import numpy as np
import pytest
from PIL import Image, ImageDraw

from core import fit, loop, pack
from features.fit_loop import handlers
from studio import paths
from studio.shell import build_app

FACE = (0.35, 0.12, 0.70, 0.32)


@pytest.fixture(scope="module")
def portrait() -> Image.Image:
    """A 400x711 dark picture with a bright 'face' ellipse, a gold sash and noisy sequins."""
    rng = np.random.default_rng(1)
    arr = np.full((711, 400, 3), 18, np.uint8)
    im = Image.fromarray(arr)
    d = ImageDraw.Draw(im)
    d.ellipse((140, 85, 280, 225), fill=(205, 150, 120))
    d.polygon([(60, 711), (150, 260), (330, 260), (390, 711)], fill=(20, 40, 90))
    d.line([(100, 300), (330, 700)], fill=(200, 160, 40), width=28)
    a = np.asarray(im).astype(np.int16) + rng.normal(0, 4, (711, 400, 1))
    a[rng.random((711, 400)) > 0.995] = 250  # sparkles
    return Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))


def test_fit_sizes_budget_and_safe_zone(portrait):
    for target, aspects in fit.TARGETS.items():
        res = fit.fit_targets(portrait, target, FACE)
        assert list(res) == aspects
        for aspect, (img, data, rep) in res.items():
            assert img.size == fit.MASTERS[aspect] == rep.size
            assert Image.open(io.BytesIO(data)).size == img.size
            assert len(data) <= fit.STILL_BUDGET and rep.within_budget
            fx0, fy0, fx1, fy1 = rep.face_box
            assert rep.safe
            assert fx0 >= 0.12 and fx1 <= 0.88 and 0.12 <= fy0 and fy1 <= 0.45


def test_fit_rejects_bad_input(portrait):
    with pytest.raises(fit.FitError):
        fit.fit_still(portrait, "16:9", FACE)
    with pytest.raises(fit.FitError):
        fit.fit_still(portrait, "9:16", (0.7, 0.1, 0.3, 0.3))
    with pytest.raises(fit.FitError):
        fit.fit_targets(portrait, "side", FACE)


def test_outpaint_keeps_photo_pixels_and_fills_the_rest():
    canvas = np.zeros((200, 200, 3), np.uint8)
    canvas[:, 60:140] = (90, 120, 150)
    covered = np.zeros((200, 200), bool)
    covered[:, 60:140] = True
    out = fit.extend_background(canvas, covered)
    assert np.abs(out[:, 70:130].astype(int) - 90).max() <= 150  # shape sanity
    inner = out[20:180, 75:125].astype(int) - np.array([90, 120, 150])
    assert np.abs(inner).mean() < 8  # photo area barely touched (seam feather only)
    assert out[100, 5].astype(int).tolist() != [0, 0, 0] and abs(int(out[100, 5, 2]) - 150) < 40  # edge colour carried out


def test_loop_is_seamless_small_and_face_untouched(portrait):
    data, rep = loop.make_loop(portrait, FACE)
    assert rep.frames == 36 and rep.fps == 12
    assert rep.closure_diff == 0.0  # frame N is frame 0
    assert rep.signal_seam <= 1.5 * rep.signal_step + 0.05
    assert rep.seamless
    assert rep.bytes == len(data) <= loop.LOOP_BUDGET
    assert rep.face_max_diff == 0.0
    im = Image.open(io.BytesIO(data))
    assert im.n_frames == 36 and im.info.get("loop") == 0


def test_breathing_range_is_one_to_1_012():
    m = loop.LoopMaker(np.zeros((64, 48, 3), np.uint8), FACE)
    n = 36
    scales = [1 + m.breath * 0.5 * (1 - np.cos(2 * np.pi * k / n)) for k in range(n + 1)]
    assert min(scales) == 1.0 and abs(max(scales) - 1.012) < 1e-9 and scales[0] == scales[-1]
    assert np.array_equal(m.frame(0, n), m.frame(n, n))


# ---------------------------------------------------------------- the tab

@pytest.fixture
def studio(tmp_path, monkeypatch):
    personas = tmp_path / "personas"
    shutil.copytree(paths.HERE / "personas" / "mj", personas / "mj")
    shutil.copytree(paths.HERE / "personas" / "mj", personas / "mj-local")
    monkeypatch.setattr(paths, "PERSONAS", personas)
    monkeypatch.setattr(paths, "FIT_WORK", tmp_path / "fit")
    return personas


@pytest.fixture
def picture(tmp_path, portrait):
    p = tmp_path / "in.png"
    portrait.save(p)
    return str(p)


def test_tab_exists():
    assert isinstance(build_app(), gr.Blocks)


def test_fit_refuses_missing_provenance(studio, picture):
    for credit, lic, url in (("", "user-local", "local:x"), ("me", "user-local", ""), ("me", "", "local:x")):
        with pytest.raises(gr.Error, match="provenance"):
            handlers.fl_fit(picture, "both", *FACE, 0.27, credit, lic, url, "work", "")
    with pytest.raises(gr.Error, match="provenance"):
        handlers.fl_loop(picture, {}, *FACE, 3, "", "user-local", "x", "work", "wake_greeting")


def test_fit_refuses_bundled_persona_destination(studio, picture):
    with pytest.raises(gr.Error, match="never to a bundled persona"):
        handlers.fl_fit(picture, "both", *FACE, 0.27, "me", "user-local", "local:x", "mj", "")


def test_fit_loop_save_roundtrip(studio, picture, tmp_path):
    outer, inner, report, state = handlers.fl_fit(picture, "both", *FACE, 0.27, "me", "user-local", "local:x", "mj-local", "demo")
    assert "KB" in report and "not AI-generated" in report
    assert (tmp_path / "fit" / "demo" / "provenance.json").is_file()
    view, text, state = handlers.fl_loop(picture, state, *FACE, 3, "me", "user-local", "local:x", "mj-local", "wake_greeting")
    assert "seamless=True" in text and "loop" in state["files"]
    msg = handlers.fl_save(state, "mj-local", "wake_greeting", "wake_greeting")
    assert "Added" in msg
    persona = pack.load_persona(studio / "mj-local")
    rec = [r for r in persona["stills"] if r["file"].startswith("stills/demo_")][0]
    assert rec["license"] == "user-local" and rec["derivedBy"].startswith("local fit/loop") and rec["ai"] is False
    with pytest.raises(gr.Error, match="never to a bundled persona"):
        handlers.fl_save(state, "mj", "wake_greeting", "wake_greeting")
