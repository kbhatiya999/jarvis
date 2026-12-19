"""Plan 99/1.5: recording your own voice (synthetic waveforms, no microphone)."""
from __future__ import annotations

import wave

import gradio as gr
import numpy as np
import pytest
from conftest import tone

from core import audio
from core import recordings as rec
from features.voice import handlers_record as h
from studio import paths

RATE = 44100


@pytest.fixture
def corpus5(tmp_path, monkeypatch):
    f = tmp_path / "corpus.txt"
    f.write_text("Let us pick one clear move.\nYou have two things due today.\nStart with the smallest open loop.\n"
                 "Take a breath first.\nThat is done now.\n")
    monkeypatch.setattr(paths, "VOICE_CORPUS", f)


def clip(**kw):
    """What the gradio microphone gives: (rate, int16 samples)."""
    x = tone(rate=RATE, **kw)
    return RATE, (np.clip(x, -1, 1) * 32767).astype(np.int16)


GOOD = dict(seconds=3.0, amp=0.4, lead=0.4, trail=0.4)
TEXT = "Let us pick one clear move."  # 6 words


def verdicts(report):
    return {c["name"]: c["verdict"] for c in report["checks"]}


def test_qc_good_take_passes():
    r = audio.qc_recording(tone(rate=RATE, **GOOD), RATE, TEXT)
    assert not r["blocking"] and r["summary"] == "good take"
    assert set(verdicts(r).values()) == {"ok"}


def test_qc_clipping_blocks():
    r = audio.qc_recording(tone(rate=RATE, seconds=3.0, amp=2.0, lead=0.4, trail=0.4), RATE, TEXT)
    assert r["blocking"] and verdicts(r)["clipping"] == "bad" and "clipping" in r["summary"]


def test_qc_noise_floor_quiet_peak_and_silences():
    noisy = audio.qc_recording(tone(rate=RATE, seconds=3.0, amp=0.5, noise=0.05, lead=0.4, trail=0.4), RATE, TEXT)
    assert verdicts(noisy)["noise floor"] in ("warn", "bad") and not noisy["blocking"]
    quiet = audio.qc_recording(tone(rate=RATE, seconds=3.0, amp=0.02, noise=0.0002, lead=0.4, trail=0.4), RATE, TEXT)
    assert verdicts(quiet)["peak"] == "warn"
    abrupt = audio.qc_recording(tone(rate=RATE, seconds=3.0, amp=0.4, lead=0.0, trail=0.0), RATE, TEXT)
    assert verdicts(abrupt)["leading silence"] == "warn" and verdicts(abrupt)["trailing silence"] == "warn"
    gaps = audio.qc_recording(tone(rate=RATE, seconds=8.0, amp=0.4, lead=2.5, trail=2.5), RATE, TEXT)
    assert "long gap before" in {c["name"]: c["detail"] for c in gaps["checks"]}["leading silence"]


def test_qc_duration_versus_words():
    r = audio.qc_recording(tone(rate=RATE, seconds=2.0, amp=0.4, lead=0.3, trail=0.3), RATE, " ".join(["word"] * 40))
    assert verdicts(r)["duration vs words"] == "warn"
    slow = audio.qc_recording(tone(rate=RATE, seconds=9.0, amp=0.4, lead=0.3, trail=0.3), RATE, "Hi there")
    assert verdicts(slow)["duration vs words"] == "warn"


def test_save_writes_mono_master_16bit_and_metadata_and_ledger(corpus5, ledger_rows):
    out = h.rec_save(clip(**GOOD), 1, False)
    msg, qc = out[0], out[1]
    wav = paths.VOICE_RECORDINGS / "rec_0001.wav"
    with wave.open(str(wav)) as w:
        assert (w.getnchannels(), w.getframerate(), w.getsampwidth()) == (1, RATE, 2)
        assert abs(w.getnframes() / RATE - 3.0) < 0.05
    assert str(wav) in msg and "rec_0001.wav" in msg and "own voice" in msg and out[2] is None
    assert (paths.VOICE_RECORDINGS / "metadata.csv").read_text() == f"rec_0001|{TEXT}|{TEXT}\n"
    assert {r[0] for r in qc} >= {"clipping", "noise floor"}
    actions = [(e["action"], e["path"]) for e in ledger_rows()]
    assert ("create", str(wav.resolve())) in actions and ("create", str((paths.VOICE_RECORDINGS / "metadata.csv").resolve())) in actions
    assert out[3] == 1 and "Recorded 1 of 5" in out[6]  # the view after saving


def test_retake_never_overwrites_and_marks_the_chosen_take(corpus5):
    h.rec_save(clip(**GOOD), 1, False)
    first = (paths.VOICE_RECORDINGS / "rec_0001.wav").read_bytes()
    out = h.rec_save(clip(**{**GOOD, "seed": 7}), 1, False)
    assert "RETAKE" in out[0] and (paths.VOICE_RECORDINGS / "rec_0001_take2.wav").is_file()
    assert (paths.VOICE_RECORDINGS / "rec_0001.wav").read_bytes() == first  # still there, unchanged
    assert (paths.VOICE_RECORDINGS / "metadata.csv").read_text() == f"rec_0001_take2|{TEXT}|{TEXT}\n"  # one row, the chosen take
    h.rec_save(clip(**GOOD), 1, False)
    assert (paths.VOICE_RECORDINGS / "rec_0001_take3.wav").is_file()
    h.rec_choose(1, "rec_0001")
    assert (paths.VOICE_RECORDINGS / "metadata.csv").read_text().startswith("rec_0001|")
    with pytest.raises(voice_error()):
        h._save_wav(paths.VOICE_RECORDINGS, paths.VOICE_RECORDINGS / "rec_0001.wav", tone(), 22050, lambda *a, **k: None, "x")


def voice_error():
    from core import voice
    return voice.VoiceError


def test_clipping_is_refused_unless_overridden(corpus5):
    bad = clip(seconds=3.0, amp=3.0, lead=0.4, trail=0.4)
    out = h.rec_save(bad, 1, False)
    assert out[0].startswith("REFUSED") and not (paths.VOICE_RECORDINGS / "rec_0001.wav").exists()
    out = h.rec_save(bad, 1, True)
    assert (paths.VOICE_RECORDINGS / "rec_0001.wav").is_file() and "REFUSED" not in out[0]


def test_empty_recording_and_no_recording_are_errors(corpus5):
    with pytest.raises(gr.Error, match="Record a take"):
        h.rec_save(None, 1, False)
    with pytest.raises(gr.Error, match="almost empty"):
        h.rec_save((RATE, np.zeros(100, dtype=np.int16)), 1, False)


def test_progress_navigation_skip_and_jump(corpus5):
    h.rec_save(clip(**GOOD), 1, False)
    h.rec_save(clip(**GOOD), 2, False)
    prog = rec.progress(paths.VOICE_RECORDINGS, 5)
    assert prog["recorded"] == 2 and prog["total"] == 5 and prog["minutes"] == pytest.approx(0.1, abs=0.01)
    assert h.rec_skip(1)[0] == 3 and h.rec_skip(5)[0] == 3  # next sentence not recorded, wraps around
    assert h.rec_jump(4)[0] == 4 and h.rec_jump(99)[0] == 5 and h.rec_jump(0)[0] == 1
    assert h.rec_nav(5, 1)[0] == 5 and h.rec_nav(1, -1)[0] == 1
    big = h.rec_view(4)[2]
    assert "Take a breath first." in big and "font-size" in big


def test_unrecord_shows_paths_and_needs_the_confirm_tick(corpus5, ledger_rows):
    h.rec_save(clip(**GOOD), 1, False)
    h.rec_save(clip(**GOOD), 1, False)
    take1, take2 = paths.VOICE_RECORDINGS / "rec_0001.wav", paths.VOICE_RECORDINGS / "rec_0001_take2.wav"
    preview = h.rec_view(1)[6]
    assert str(take1) in preview and str(take2) in preview
    with pytest.raises(gr.Error) as err:
        h.rec_unrecord(1, False)
    assert str(take1) in str(err.value) and "confirm" in str(err.value)
    assert take1.is_file() and take2.is_file()  # refused: nothing deleted
    out = h.rec_unrecord(1, True)
    assert not take1.exists() and not take2.exists()
    assert str(take1) in out[0] and (paths.VOICE_RECORDINGS / "metadata.csv").read_text() == ""
    deletes = [e["path"] for e in ledger_rows() if e["action"] == "delete"]
    assert set(deletes) == {str(take1.resolve()), str(take2.resolve())}


def test_free_text_recording(corpus5):
    out = h.rec_save_free(clip(**GOOD), "Any words at all.", False)
    assert (paths.VOICE_RECORDINGS / "free_0001.wav").is_file() and "free_0001.wav" in out[0]
    assert (paths.VOICE_RECORDINGS / "metadata.csv").read_text() == "free_0001|Any words at all.|Any words at all.\n"
    with pytest.raises(gr.Error, match="Type the text"):
        h.rec_save_free(clip(**GOOD), "  ", False)
    assert rec.progress(paths.VOICE_RECORDINGS, 5)["recorded"] == 0  # free text does not count toward the 700


def test_master_keeps_the_captured_rate_and_training_copy_is_22050(corpus5):
    from core import recordings as rec_core
    assert rec_core.master_rate(48000) == 48000 and rec_core.master_rate(16000) == 24000 and rec_core.master_rate(96000) == 48000
    h.rec_save(clip(**GOOD), 1, False)
    master = (paths.VOICE_RECORDINGS / "rec_0001.wav").read_bytes()
    msg = h.rec_export_training()
    out = paths.VOICE_DIR / "recordings_22k"
    with wave.open(str(out / "wavs" / "rec_0001.wav")) as w:
        assert (w.getnchannels(), w.getframerate(), w.getsampwidth()) == (1, 22050, 2)
    assert (out / "metadata.csv").is_file() and str(out.resolve()) in msg
    assert (paths.VOICE_RECORDINGS / "rec_0001.wav").read_bytes() == master  # master untouched
