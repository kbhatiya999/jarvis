"""Plan 99/1.6: the dataset browser (fake worker, fake ffmpeg)."""
from __future__ import annotations

import json
from pathlib import Path

import gradio as gr
import pytest
from conftest import tone

from core import audio
from core import datasets as ds
from features.voice import common, handlers_dataset as h
from studio import paths


@pytest.fixture
def dataset(make_wav):
    root = paths.VOICE_DATASET
    for i, text in enumerate(["First clip.", "Second clip.", "Third clip."], start=1):
        make_wav(root / "wavs" / f"clip_{i:04d}.wav", seconds=1.0 + i, lead=0.1, trail=0.1)
    make_wav(root / "wavs" / "clip_0004.wav", seconds=2.0, amp=3.0)  # clipped, not in the metadata
    (root / "metadata.csv").write_text("clip_0001|First clip.|First clip.\nclip_0002|Second clip.|Second clip.\n"
                                       "clip_0003|Third clip.|Third clip.\nclip_0009|Ghost.|Ghost.\n")
    return root


def pick(rows, *names):
    return [[r[1] in names, *r[1:]] for r in rows]


def test_scan_lists_name_path_seconds_text_loudness_flag(dataset):
    rows, totals, where = h.scan(str(dataset))
    by = {r[1]: r for r in rows}
    assert by["clip_0001.wav"][2] == str(dataset / "wavs" / "clip_0001.wav")
    assert by["clip_0002.wav"][3] == 3.0 and by["clip_0002.wav"][4] == "Second clip."
    assert by["clip_0004.wav"][4] == "(not in metadata)" and by["clip_0004.wav"][7] == "yes"  # clipping flags it
    assert by["clip_0001.wav"][7] == "no" and isinstance(by["clip_0001.wav"][5], float)
    assert totals["clips"] == 4 and totals["flagged"] == 1 and totals["minutes"] == pytest.approx((2 + 3 + 4 + 2) / 60, abs=0.01)
    assert str(dataset / "metadata.csv") in where


def test_marks_saved_beside_metadata_and_counted(dataset, ledger_rows):
    rows = h.scan(str(dataset))[0]
    msg, new_rows, totals, _ = h.mark(str(dataset), pick(rows, "clip_0001.wav", "clip_0002.wav"), "good")
    h.mark(str(dataset), pick(new_rows, "clip_0002.wav"), "bad")
    assert json.loads((dataset / "marks.json").read_text()) == {"clip_0001": "good", "clip_0002": "bad"}
    rows2, totals2, _ = h.scan(str(dataset))
    assert totals2["good"] == 1 and totals2["bad"] == 1 and {r[1]: r[7] for r in rows2}["clip_0002.wav"] == "yes"
    assert str(dataset / "marks.json") in msg and ledger_rows()[0]["path"].endswith("marks.json")
    with pytest.raises(gr.Error, match="Tick the 'pick'"):
        h.mark(str(dataset), pick(rows), "good")


def test_delete_refuses_without_confirm_and_shows_exact_paths(dataset):
    rows = h.scan(str(dataset))[0]
    chosen = pick(rows, "clip_0002.wav")
    with pytest.raises(gr.Error) as err:
        h.delete(str(dataset), chosen, False)
    text = str(err.value)
    assert str(dataset / "wavs" / "clip_0002.wav") in text and str(dataset / "metadata.csv") in text and "confirm" in text
    assert (dataset / "wavs" / "clip_0002.wav").is_file() and "Second clip." in (dataset / "metadata.csv").read_text()


def test_delete_removes_wav_and_metadata_and_marks_with_ledger(dataset, ledger_rows):
    rows = h.scan(str(dataset))[0]
    h.mark(str(dataset), pick(rows, "clip_0002.wav"), "bad")
    msg, *_ = h.delete(str(dataset), pick(rows, "clip_0002.wav"), True)
    assert not (dataset / "wavs" / "clip_0002.wav").exists()
    assert "clip_0002" not in (dataset / "metadata.csv").read_text() and "clip_0001" in (dataset / "metadata.csv").read_text()
    assert json.loads((dataset / "marks.json").read_text()) == {}
    done = [(e["action"], e["path"]) for e in ledger_rows()]
    assert ("delete", str((dataset / "wavs" / "clip_0002.wav").resolve())) in done
    assert ("update", str((dataset / "metadata.csv").resolve())) in done
    assert str(dataset / "wavs" / "clip_0002.wav") in msg


def test_rebuild_drops_rows_without_a_wav(dataset, ledger_rows):
    msg, *_ = h.rebuild(str(dataset))
    assert "clip_0009" not in (dataset / "metadata.csv").read_text() and "dropped 1" in msg
    assert ledger_rows()[0]["action"] == "update"


class FakeWorker:
    jobs: list[str] = []

    def __init__(self, config=None, **kw):
        pass

    def __enter__(self):
        return self

    def __exit__(self, *a):
        pass

    def render(self, text, out, **kw):
        FakeWorker.jobs.append(text)
        audio.write_wav(out, 24000, tone(1.0, rate=24000))
        return Path(out)


def test_regenerate_needs_confirm_and_only_the_synthetic_dataset(dataset, fake_ffmpeg, monkeypatch, ledger_rows):
    monkeypatch.setattr(common, "WORKER_FACTORY", FakeWorker)
    FakeWorker.jobs = []
    rows = h.scan(str(dataset))[0]
    chosen = pick(rows, "clip_0001.wav")
    with pytest.raises(gr.Error) as err:
        h.regenerate(str(dataset), chosen, False)
    assert str(dataset / "wavs" / "clip_0001.wav") in str(err.value) and not FakeWorker.jobs
    msg, *_ = h.regenerate(str(dataset), chosen, True)
    assert FakeWorker.jobs == ["First clip."]
    assert any(e["action"] == "update" and e["path"] == str((dataset / "wavs" / "clip_0001.wav").resolve()) for e in ledger_rows())
    assert str(dataset / "wavs" / "clip_0001.wav") in msg
    rec = paths.VOICE_RECORDINGS
    rec.mkdir(parents=True)
    with pytest.raises(gr.Error, match="never re-made"):
        h.regenerate(str(rec), chosen, True)


def test_recordings_folder_layout_is_browsable(tmp_path, make_wav):
    make_wav(paths.VOICE_RECORDINGS / "rec_0001.wav", seconds=2.0)
    (paths.VOICE_RECORDINGS / "metadata.csv").write_text("rec_0001|Hello.|Hello.\n")
    rows, totals, _ = h.scan(str(paths.VOICE_RECORDINGS))
    assert rows[0][1] == "rec_0001.wav" and rows[0][4] == "Hello." and totals["clips"] == 1


def test_select_returns_the_clicked_clips_full_path(dataset):
    rows = h.scan(str(dataset))[0]

    class Evt:
        index = [1, 2]
        row_value = None

    path, shown = h.select_clip(Evt(), rows)
    assert path == str(dataset / "wavs" / "clip_0002.wav") and path in shown
