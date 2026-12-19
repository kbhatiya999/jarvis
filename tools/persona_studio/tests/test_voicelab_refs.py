"""Plan 99/1.2: the reference lab handlers (fake ffmpeg, no model)."""
from __future__ import annotations

import json
from pathlib import Path

import gradio as gr
import pytest

from conftest import tone
from core import audio, voice
from features.voice import common, handlers_refs as h
from studio import paths


def ref(make_wav, name="me", **kw) -> Path:
    return make_wav(paths.VOICE_REF / f"{name}.wav", **kw)


def test_table_measures_each_reference(make_wav):
    ref(make_wav, "good", seconds=8.0, lead=1.0, trail=1.0)
    ref(make_wav, "loud", seconds=8.0, amp=1.6)  # clipped
    rows = {r[0]: r for r in h.refs_table()}
    assert rows["good.wav"][1] == str(paths.VOICE_REF / "good.wav")
    assert rows["good.wav"][2] == 8.0 and rows["good.wav"][3] == 22050 and rows["good.wav"][4] == 1
    assert rows["good.wav"][8] == "no" and rows["good.wav"][9] == "looks usable"
    assert rows["loud.wav"][8] == "YES" and "clipped" in rows["loud.wav"][9]


def test_analyze_flags_short_quiet_and_noisy():
    a = audio.analyze(tone(2.0, amp=0.003, noise=0.01), 22050)
    assert "short" in a["verdict"] and "quiet" in a["verdict"] and "noisy" in a["verdict"]


def test_upload_copies_wav_names_it_and_logs(tmp_path, make_wav, ledger_rows):
    src = make_wav(tmp_path / "elsewhere" / "orig.wav")
    out = h.refs_upload(str(src), "Me New!", "hello there")
    dest = paths.VOICE_REF / "Me_New.wav"
    assert dest.is_file() and src.is_file()  # copy, the original stays
    assert (paths.VOICE_REF / "Me_New.txt").read_text().strip() == "hello there"
    assert str(dest) in out[0] and str(src) in out[0]
    entries = ledger_rows()
    assert {(e["action"], e["path"]) for e in entries} >= {("copy", str(src.resolve())), ("create", str((paths.VOICE_REF / "Me_New.txt").resolve()))}
    copy = next(e for e in entries if e["action"] == "copy")
    assert copy["dest"] == str(dest.resolve()) and copy["feature"] == "voice"


def test_upload_never_overwrites(tmp_path, make_wav):
    ref(make_wav, "me")
    src = make_wav(tmp_path / "o.wav")
    with pytest.raises(gr.Error, match="already exists"):
        h.refs_upload(str(src), "me", "")


def test_trim_makes_a_new_file_and_shows_the_command(make_wav, fake_ffmpeg, ledger_rows):
    src = ref(make_wav, "me", seconds=10.0)
    before = src.read_bytes()
    msg, cmd, *_ = h.refs_trim(str(src), 1.5, 6, "me_trim")
    assert (paths.VOICE_REF / "me_trim.wav").is_file() and src.read_bytes() == before
    assert "-ss 1.5" in cmd and "-to 6" in cmd and str(src) in cmd and "me_trim.wav" in cmd
    assert fake_ffmpeg[0][-1] == str(paths.VOICE_REF / "me_trim.wav")
    assert str(paths.VOICE_REF / "me_trim.wav") in msg
    assert ledger_rows()[0]["action"] == "create"
    with pytest.raises(gr.Error, match="End must be after Start"):
        h.refs_trim(str(src), 5, 2, "bad")
    with pytest.raises(gr.Error, match="already exists"):
        h.refs_trim(str(src), 0, 2, "me_trim")


def test_normalise_command_and_new_file(make_wav, fake_ffmpeg):
    src = ref(make_wav, "me")
    (paths.VOICE_REF / "me.txt").write_text("said this\n")
    msg, cmd, *_ = h.refs_normalise(str(src), "me_norm2")
    assert "loudnorm=I=-23:TP=-2:LRA=7" in cmd and "-ar 22050" in cmd
    assert (paths.VOICE_REF / "me_norm2.txt").read_text().strip() == "said this"  # the transcript follows a normalised copy


def test_refs_refused_outside_work(tmp_path, make_wav, fake_ffmpeg):
    outside = make_wav(tmp_path / "outside.wav")
    with pytest.raises(gr.Error, match="outside work"):
        h.refs_trim(str(outside), 0, 1, "x")


def test_transcript_sidecar_create_then_update(make_wav, ledger_rows):
    src = ref(make_wav, "me")
    h.refs_save_transcript(str(src), "first")
    h.refs_save_transcript(str(src), "second")
    assert (paths.VOICE_REF / "me.txt").read_text().strip() == "second"
    assert [e["action"] for e in ledger_rows()[:2]] == ["update", "create"]
    assert h.refs_load_transcript(str(src)) == "second"


def test_active_list_json_and_single_reference_warning(make_wav, monkeypatch):
    a, b = ref(make_wav, "a"), ref(make_wav, "b")
    monkeypatch.setattr(common, "multi_ref_note", lambda model=None: (False, "ONE reference clip only"))
    msg, _ = h.refs_set_active([str(a), str(b)])
    data = json.loads(paths.VOICE_ACTIVE.read_text())
    assert data == {"active": [str(a.resolve()), str(b.resolve())]}
    assert "Only the first is used" in msg and str(a) in msg
    (paths.VOICE_REF / "a.txt").write_text("alpha\n")
    cfg = common.resolve_config()
    assert cfg.refs == [(str(a.resolve()), "alpha")]


def test_concat_joins_in_order_and_writes_a_joined_transcript(make_wav, fake_ffmpeg):
    a, b = ref(make_wav, "a"), ref(make_wav, "b")
    (paths.VOICE_REF / "a.txt").write_text("one\n")
    (paths.VOICE_REF / "b.txt").write_text("two\n")
    msg, cmd, *_ = h.refs_concat([str(a), str(b)], "joined")
    assert cmd.index(str(a)) < cmd.index(str(b)) and "concat=n=2:v=0:a=1" in cmd
    assert (paths.VOICE_REF / "joined.txt").read_text().strip() == "one two"
    with pytest.raises(gr.Error, match="at least two"):
        h.refs_concat([str(a)], "solo")


def test_multi_ref_note_reads_the_model_source(tmp_path, monkeypatch):
    models = tmp_path / "venv" / "lib" / "python3.12" / "site-packages" / "mlx_audio" / "tts" / "models"
    (models / "single").mkdir(parents=True)
    (models / "single" / "single.py").write_text("class M:\n    def generate(self, text, ref_audio: str = None, **kw): pass\n")
    (models / "multi").mkdir()
    (models / "multi" / "multi.py").write_text("class M:\n    def generate(self, text, ref_audio: list[str] = None, ref_text=None): pass\n")
    monkeypatch.setattr(voice, "voice_python", lambda: tmp_path / "venv" / "bin" / "python")
    common._SCANS.clear()
    from core import engine
    monkeypatch.setattr(engine, "model_type", lambda repo: "single" if "one" in repo else "multi")
    ok1, note1 = common.multi_ref_note("x/one")
    ok2, note2 = common.multi_ref_note("x/two")
    assert not ok1 and "ONE reference" in note1 and "NOT used" in note1
    assert ok2 and "list" in note2


def test_real_ffmpeg_trim(make_wav, monkeypatch):
    import shutil
    if not shutil.which("ffmpeg"):
        pytest.skip("no ffmpeg")
    src = ref(make_wav, "me", seconds=4.0)
    h.refs_trim(str(src), 1, 3, "cut", ffmpeg=shutil.which("ffmpeg"))
    rate, x = audio.read_wav(paths.VOICE_REF / "cut.wav")
    assert abs(len(x) / rate - 2.0) < 0.1
