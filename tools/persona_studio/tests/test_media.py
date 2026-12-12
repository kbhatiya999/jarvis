import io
import subprocess

import pytest
from PIL import Image

from core import media


def ffmpeg(*args):
    subprocess.run([media._bin("ffmpeg"), "-y", "-v", "error", *args], check=True)


@pytest.fixture(scope="module")
def video(tmp_path_factory):
    p = tmp_path_factory.mktemp("m") / "v.mp4"
    ffmpeg("-f", "lavfi", "-i", "testsrc2=size=640x360:rate=30:duration=2", "-pix_fmt", "yuv420p", str(p))
    return p


@pytest.fixture(scope="module")
def tone(tmp_path_factory):
    p = tmp_path_factory.mktemp("a") / "t.wav"
    ffmpeg("-f", "lavfi", "-i", "sine=frequency=440:duration=3", "-af", "volume=0.05", "-ac", "2", str(p))
    return p


def test_crop_box_aspects():
    assert media.crop_box(1000, 1000, "9:16") == (219, 0, 781, 1000)
    l, t, r, b = media.crop_box(1000, 2000, "4:5", focus=(0.5, 0.0))
    assert (r - l, b - t) == (1000, 1250) and t == 0
    l, t, r, b = media.crop_box(1000, 1000, "9:16", focus=(1.0, 0.5))
    assert r == 1000


@pytest.mark.parametrize("aspect", ["9:16", "4:5"])
def test_still_fits_and_has_aspect(aspect):
    noise = Image.effect_noise((1600, 1200), 80).convert("RGB")
    data = media.encode_still(noise, aspect)
    assert len(data) <= media.STILL_MAX
    with Image.open(io.BytesIO(data)) as im:
        assert im.format == "WEBP"
        assert abs(im.width / im.height - media.ASPECTS[aspect]) < 0.01


def test_still_error_when_impossible():
    noise = Image.effect_noise((600, 600), 80).convert("RGB")
    with pytest.raises(media.MediaError):
        media.encode_still(noise, "4:5", max_bytes=100, heights=(200,))


def test_clip_limits(video):
    r = media.make_clip(video, start=0.5, duration=2)
    assert len(r.data) <= media.CLIP_MAX
    assert max(r.w, r.h) <= 480 and r.fps <= 15 and 0 < r.duration_ms <= 2200
    with Image.open(io.BytesIO(r.data)) as im:
        assert im.n_frames > 1


def test_clip_shrinks_to_fit(video):
    r = media.make_clip(video, duration=2, max_bytes=120_000)
    assert len(r.data) <= 120_000


def test_audio_limits(tone):
    r = media.make_audio(tone, duration=3)
    assert len(r.data) <= media.AUDIO_MAX and r.data[:4] == b"OggS"
    assert abs(r.lufs - media.LUFS_TARGET) <= media.TOLERANCE_LU


def test_audio_shrinks_to_fit(tone):
    r = media.make_audio(tone, duration=3, max_bytes=6_000)
    assert len(r.data) <= 6_000
