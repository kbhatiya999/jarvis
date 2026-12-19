"""Every test runs with the studio's folders (and so the file ledger) redirected into a temp dir, so no test writes
into the real git-ignored work/ folder."""
from __future__ import annotations

import pytest

from core import voice
from studio import paths


@pytest.fixture(autouse=True)
def studio_sandbox(tmp_path, monkeypatch):
    work = tmp_path / "studio_work"  # not created here: tests that need it make it
    monkeypatch.setattr(paths, "WORK_DIR", work)
    monkeypatch.setattr(paths, "VOICE_DIR", work / "voice")
    for name, rel in (("VOICE_OUT", "voice/out"), ("VOICE_DATASET", "voice/dataset"), ("VOICE_REF", "voice/ref"),
                      ("VOICE_ACTIVE", "voice/active.json"), ("VOICE_ENGINE", "voice/engine.json"),
                      ("VOICE_HF", "voice/hf"), ("VOICE_RECORDINGS", "voice/recordings"), ("VOICE_TRIALS", "voice/trials")):
        monkeypatch.setattr(paths, name, work / rel)
    monkeypatch.setattr(paths, "FIT_WORK", work / "fit")
    monkeypatch.setattr(voice, "WORK_ROOT", work)
    yield


# ---- helpers for the Voice Lab tests (plan 99): synthetic waveforms and a fake ffmpeg, no model, no network

import numpy as np  # noqa: E402

from core import audio  # noqa: E402


def tone(seconds: float = 2.0, rate: int = 22050, amp: float = 0.3, noise: float = 0.001, lead: float = 0.3, trail: float = 0.3,
         seed: int = 1) -> np.ndarray:
    """A 220 Hz tone with silence before and after and a little noise: a stand-in for a spoken sentence."""
    rng = np.random.default_rng(seed)
    n = int(seconds * rate)
    t = np.arange(n) / rate
    x = amp * np.sin(2 * np.pi * 220 * t) * (1 + 0.5 * np.sin(2 * np.pi * 3 * t)) / 1.5
    x[: int(lead * rate)] = 0
    x[n - int(trail * rate):] = 0
    return (x + rng.normal(0, noise, n)).astype(np.float32)


@pytest.fixture
def make_wav():
    def make(path, **kw):
        rate = kw.pop("rate", 22050)
        path.parent.mkdir(parents=True, exist_ok=True)
        audio.write_wav(path, rate, tone(rate=rate, **kw))
        return path
    return make


@pytest.fixture
def fake_ffmpeg(monkeypatch):
    """Replaces ffmpeg: records each command and writes a short wav to the command's last argument."""
    calls: list[list[str]] = []

    class Done:
        returncode, stderr, stdout = 0, "", ""

    def runner(cmd):
        calls.append(list(cmd))
        audio.write_wav(cmd[-1], 22050, tone(1.0))
        return Done()

    monkeypatch.setattr(voice, "_find_ffmpeg", lambda: "ffmpeg")
    monkeypatch.setattr(voice, "_default_ffmpeg_runner", runner)
    return calls


@pytest.fixture
def ledger_rows():
    from studio import ledger
    return lambda: ledger.tail(1000)
