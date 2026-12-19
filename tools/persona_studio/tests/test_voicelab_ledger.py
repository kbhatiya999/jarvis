"""Plan 99/1.1: the ledger is written for every file the voice feature touches; the Activity tab and the panel exist."""
from __future__ import annotations


from pathlib import Path

from core import voice
from features.voice import common
from features.activity import handlers as activity
from features.voice import handlers
from studio import ledger, paths
from studio.filelog import FileLog
from studio.shell import build_app
from test_voice import _fake_ffmpeg, _fake_tts


def test_core_functions_report_every_file_through_on_file():
    seen = []
    out = paths.VOICE_DATASET
    list(voice.build_dataset(["a b", "c d"], out, runner=_fake_tts([]), postprocess_runner=_fake_ffmpeg(),
                             on_file=lambda action, path, note="", **kw: seen.append((action, str(path), note))))
    voice.write_provenance(out, on_file=lambda a, p, n="", **k: seen.append((a, str(p), n)))
    names = [(a, p.rsplit("/", 1)[-1]) for a, p, _ in seen]
    assert ("create", "clip_0001.wav") in names and ("create", "clip_0002.wav") in names
    assert ("create", "metadata.csv") in names and ("create", "failures.txt") in names and ("create", "provenance.json") in names
    assert all(note for _, _, note in seen)  # each entry says why


def test_filelog_writes_ledger_and_the_result_names_full_paths(tmp_path):
    f = tmp_path / "x.txt"
    f.write_text("hi")
    log = FileLog("voice")
    log("create", f, "a test file")
    log("delete", tmp_path / "gone.wav", "removed")
    assert [e["action"] for e in ledger.tail(10)] == ["delete", "create"]  # newest first
    text = log.result("Did things.")
    assert f"created: {f.resolve()} (2 bytes)" in text and f"deleted: {(tmp_path / 'gone.wav').resolve()}" in text
    assert "(no files were changed)" in FileLog("voice").result("Nothing.")


def test_voice_render_and_build_write_ledger_entries(tmp_path, monkeypatch, ledger_rows):
    monkeypatch.setattr(voice, "available", lambda: (True, "ready"))
    monkeypatch.setattr(voice, "_find_ffmpeg", lambda: "ffmpeg")
    monkeypatch.setenv("JARVIS_VOICE_WORKER", "0")
    monkeypatch.setattr(voice, "_default_runner", _fake_tts([]))
    monkeypatch.setattr(voice, "_default_ffmpeg_runner", _fake_ffmpeg())
    wav, _ = handlers.voice_render("Hello world", "greeting")
    corpus = tmp_path / "c.txt"
    corpus.write_text("One.\nTwo.\n")
    handlers.voice_build(str(corpus), 2, progress=None)
    logged = {(e["action"], e["path"]) for e in ledger_rows()}
    assert ("create", str(Path(wav).resolve())) in logged
    assert ("create", str((paths.VOICE_DATASET / "wavs" / "clip_0001.wav").resolve())) in logged
    assert ("create", str((paths.VOICE_DATASET / "provenance.json").resolve())) in logged
    assert all(e["feature"] == "voice" and e["at"] for e in ledger_rows())
    assert "Built the dataset" in common.last_result()


def test_ledger_rows_have_full_absolute_paths_newest_first():
    ledger.record("create", paths.WORK_DIR / "a" / "one.txt", feature="voice", note="n1")
    ledger.record("update", paths.WORK_DIR / "a" / "two.txt", feature="activity", note="n2", dest=paths.WORK_DIR / "b.txt")
    rows = ledger.rows()
    assert [r[1] for r in rows] == ["update", "create"] and rows[0][2] == str((paths.WORK_DIR / "a" / "two.txt").resolve())
    assert rows[0][6] == str((paths.WORK_DIR / "b.txt").resolve())
    assert [r[4] for r in ledger.rows(feature="voice")] == ["voice"]


def test_where_things_live_counts_files_and_sizes(tmp_path):
    paths.VOICE_REF.mkdir(parents=True)
    (paths.VOICE_REF / "a.wav").write_bytes(b"x" * 2048)
    (paths.VOICE_REF / "a.txt").write_text("t")
    rows = {r[0]: r for r in activity.where_things_live()}
    ref = rows["voice: references"]
    assert ref[1] == str(paths.VOICE_REF) and ref[2] == "yes" and ref[3] == 2 and ref[4].endswith("KB")
    assert rows["voice: trials"][2] == "no" and rows["voice: trials"][3] == 0
    assert rows["voice: saved engine settings"][1] == str(paths.VOICE_ENGINE)


def test_tabs_panels_and_api_names_exist():
    demo = build_app()
    buttons = [c["props"]["value"] for c in demo.config["components"] if c["type"] == "button"]
    assert "Voice" in buttons and "Activity" in buttons  # navigation entries (plan 100)
    assert {"References", "Engine and settings", "Record your voice", "Trials", "Review clips"} <= set(buttons)  # Voice Lab steps
    names = {d.get("api_name") for d in demo.config["dependencies"]}
    needed = {"ui_voice_render", "ui_voice_build", "ui_voice_stats", "ui_activity_places", "ui_voice_ref_upload", "ui_voice_ref_trim",
              "ui_voice_ref_normalise", "ui_voice_ref_concat", "ui_voice_ref_active", "ui_voice_engine_save", "ui_voice_engine_download",
              "ui_voice_trials_render", "ui_voice_rec_save", "ui_voice_rec_unrecord", "ui_voice_ds_delete", "ui_voice_ds_regenerate"}
    assert needed <= names
    titles = [c["props"].get("label") for c in demo.config["components"] if c["type"] == "dataframe"]
    assert titles.count(None) >= 1  # the ledger tables are there (one in Voice, one in Activity)
    assert sum(1 for c in demo.config["components"] if c["type"] == "dataframe" and c["props"].get("headers") == ledger.HEADERS) == 3  # Voice audit, Distill (plan 101) and Activity (the side pane uses the compact headers)
