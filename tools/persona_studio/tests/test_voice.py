"""Tests for core/voice.py and the Voice feature (no real model or ffmpeg required)."""
from __future__ import annotations

import json
import shutil
import wave
from pathlib import Path
from types import SimpleNamespace

import gradio as gr
import pytest

from core import voice
from features.voice import handlers
from studio import paths
from studio.shell import build_app


def _write_wav(path: Path, seconds: float = 0.5, rate: int = 22050) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    nframes = max(1, int(round(seconds * rate)))
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(rate)
        wf.writeframes(b"\x00\x00" * nframes)


def _fake_tts(calls: list[tuple[list[str], dict[str, str]]], fail_texts: set[str] | None = None):
    def run(cmd: list[str], env: dict[str, str]):
        calls.append((cmd, env))
        text = cmd[cmd.index("--text") + 1]
        if fail_texts and text in fail_texts:
            return SimpleNamespace(returncode=1, stderr=f"tts boom on {text}", stdout="")
        out_dir = Path(cmd[cmd.index("--output_path") + 1])
        prefix = cmd[cmd.index("--file_prefix") + 1]
        _write_wav(out_dir / f"{prefix}_000.wav", seconds=1.0)
        return SimpleNamespace(returncode=0, stderr="", stdout="")

    return run


def _fake_ffmpeg(calls: list[list[str]] | None = None, seconds: float = 0.8):
    def run(cmd: list[str]):
        if calls is not None:
            calls.append(cmd)
        _write_wav(Path(cmd[-1]), seconds=seconds)
        return SimpleNamespace(returncode=0, stderr="", stdout="")

    return run


@pytest.fixture
def voice_work(tmp_path, monkeypatch) -> Path:
    work = tmp_path / "work"
    work.mkdir()
    monkeypatch.setattr(voice, "WORK_ROOT", work)
    return work


def test_available_and_env_overrides(tmp_path, monkeypatch):
    py = tmp_path / "venv" / "bin" / "python"
    py.parent.mkdir(parents=True)
    py.write_text("#!/bin/sh\n", encoding="utf-8")
    py.chmod(0o755)
    ref = tmp_path / "ref.wav"
    _write_wav(ref, seconds=0.2)

    monkeypatch.setenv("JARVIS_VOICE_PY", str(py))
    monkeypatch.setenv("JARVIS_VOICE_REF", str(ref))
    monkeypatch.setenv("JARVIS_VOICE_REF_TEXT", "Custom reference line.")
    monkeypatch.setenv("JARVIS_VOICE_MODEL", "custom/model")

    assert voice.voice_python() == py
    assert voice.ref_wav() == ref
    assert voice.ref_text() == "Custom reference line."
    assert voice.model_id() == "custom/model"
    ok, reason = voice.available()
    assert ok is True and "custom/model" in reason

    monkeypatch.setenv("JARVIS_VOICE_REF", str(tmp_path / "missing.wav"))
    ok2, reason2 = voice.available()
    assert ok2 is False and "reference audio" in reason2

    monkeypatch.setenv("JARVIS_VOICE_PY", str(tmp_path / "no_py"))
    ok3, reason3 = voice.available()
    assert ok3 is False and "voice python" in reason3


def test_read_corpus_strips_drops_empties_and_dedupes_in_order(tmp_path):
    corpus = tmp_path / "corpus.txt"
    corpus.write_text(
        "\n  First line.  \n\nSecond line.\nFirst line.\n   \nThird line.\nSecond line.\n",
        encoding="utf-8",
    )
    assert voice.read_corpus(corpus) == ["First line.", "Second line.", "Third line."]


def test_refuses_output_outside_work(voice_work, tmp_path):
    outside_dir = tmp_path / "outside"
    sibling_work = tmp_path / "work_evil"
    raw = voice_work / "in.wav"
    _write_wav(raw, seconds=0.2)

    for bad_target in (outside_dir / "x.wav", sibling_work / "x.wav", voice.HERE / "personas" / "mj" / "x.wav"):
        with pytest.raises(voice.VoiceError, match="outside work/"):
            voice.render_line("Hello", bad_target, runner=_fake_tts([]))
        with pytest.raises(voice.VoiceError, match="outside work/"):
            voice.postprocess(raw, bad_target, runner=_fake_ffmpeg())
    for bad_dir in (outside_dir, sibling_work):
        with pytest.raises(voice.VoiceError, match="outside work/"):
            voice.build_dataset(["Hello"], bad_dir, runner=_fake_tts([]), postprocess_runner=_fake_ffmpeg())
        with pytest.raises(voice.VoiceError, match="outside work/"):
            voice.write_provenance(bad_dir)


def test_render_line_command_env_and_failure_stderr(voice_work):
    calls: list[tuple[list[str], dict[str, str]]] = []
    out_wav = voice_work / "voice" / "out" / "greeting.wav"
    result = voice.render_line("Take one breath.", out_wav, runner=_fake_tts(calls))
    assert result == out_wav.resolve()
    assert out_wav.is_file() and out_wav.stat().st_size > 0
    cmd, env = calls[0]
    assert "-m" in cmd and "mlx_audio.tts.generate" in cmd
    assert cmd[cmd.index("--model") + 1] == voice.model_id()
    assert cmd[cmd.index("--text") + 1] == "Take one breath."
    assert cmd[cmd.index("--audio_format") + 1] == "wav"
    assert env["HF_HOME"] == str(voice.hf_home())

    with pytest.raises(voice.VoiceError, match="tts boom on Fail"):
        voice.render_line("Fail", out_wav, runner=_fake_tts(calls, fail_texts={"Fail"}))


def test_postprocess_builds_expected_ffmpeg_flags(voice_work):
    raw = voice_work / "raw.wav"
    out = voice_work / "clean.wav"
    _write_wav(raw, seconds=0.5)
    ff_calls: list[list[str]] = []
    voice.postprocess(raw, out, runner=_fake_ffmpeg(ff_calls, seconds=0.4))
    assert out.is_file()
    cmd = ff_calls[0]
    af = cmd[cmd.index("-af") + 1]
    assert "highpass=f=70" in af
    assert "loudnorm=I=-23:TP=-2:LRA=7" in af
    assert "silenceremove=" in af and "0.15" in af
    assert cmd[cmd.index("-ac") + 1] == "1"
    assert cmd[cmd.index("-ar") + 1] == "22050"
    assert cmd[cmd.index("-c:a") + 1] == "pcm_s16le"


@pytest.mark.skipif(shutil.which("ffmpeg") is None and not Path("/opt/homebrew/bin/ffmpeg").exists(), reason="ffmpeg missing")
def test_postprocess_real_ffmpeg(voice_work):
    raw = voice_work / "raw_real.wav"
    out = voice_work / "clean_real.wav"
    _write_wav(raw, seconds=0.6, rate=44100)
    voice.postprocess(raw, out)
    with wave.open(str(out), "rb") as wf:
        assert wf.getnchannels() == 1
        assert wf.getframerate() == 22050
        assert wf.getsampwidth() == 2


def test_build_dataset_resumes_and_rebuilds_metadata(voice_work):
    out_dir = voice_work / "voice" / "dataset"
    sentences = ["One.", "Two.", "Three."]
    tts_calls: list[tuple[list[str], dict[str, str]]] = []
    seen_progress: list[tuple[int, int, str]] = []
    tts = _fake_tts(tts_calls)
    ff = _fake_ffmpeg(seconds=0.8)

    events1 = list(
        voice.build_dataset(
            sentences,
            out_dir,
            limit=2,
            runner=tts,
            postprocess_runner=ff,
            progress=lambda i, t, s: seen_progress.append((i, t, s)),
        )
    )
    assert len(events1) == 2 and len(seen_progress) == 2
    assert len(tts_calls) == 2
    assert (out_dir / "wavs" / "clip_0001.wav").is_file()
    assert (out_dir / "wavs" / "clip_0002.wav").is_file()

    # Pollute metadata.csv with a duplicate and a missing-wav entry before resuming.
    meta_path = out_dir / "metadata.csv"
    meta_path.write_text(
        meta_path.read_text(encoding="utf-8") + "clip_0001|One.|One.\nclip_0099|Ghost.|Ghost.\n",
        encoding="utf-8",
    )

    events2 = list(
        voice.build_dataset(
            sentences,
            out_dir,
            limit=3,
            runner=tts,
            postprocess_runner=ff,
        )
    )
    assert len(events2) == 3
    # Clips 1 and 2 were skipped; only clip 3 ran.
    assert len(tts_calls) == 3
    assert "skipped" in events2[0][2] and "skipped" in events2[1][2] and "rendered" in events2[2][2]
    lines = meta_path.read_text(encoding="utf-8").splitlines()
    assert lines == [
        "clip_0001|One.|One.",
        "clip_0002|Two.|Two.",
        "clip_0003|Three.|Three.",
    ]


def test_build_dataset_logs_failures_and_continues(voice_work):
    out_dir = voice_work / "voice" / "dataset"
    sentences = ["Alpha.", "Fail me.", "Omega."]
    tts_calls: list[tuple[list[str], dict[str, str]]] = []
    tts = _fake_tts(tts_calls, fail_texts={"Fail me."})
    ff = _fake_ffmpeg(seconds=1.5)

    events = list(voice.build_dataset(sentences, out_dir, runner=tts, postprocess_runner=ff))
    assert len(events) == 3
    assert (out_dir / "wavs" / "clip_0001.wav").is_file()
    assert not (out_dir / "wavs" / "clip_0002.wav").exists()
    assert (out_dir / "wavs" / "clip_0003.wav").is_file()

    failures_text = (out_dir / "failures.txt").read_text(encoding="utf-8")
    assert "clip_0002" in failures_text and "tts boom on Fail me." in failures_text

    meta_lines = (out_dir / "metadata.csv").read_text(encoding="utf-8").splitlines()
    assert meta_lines == [
        "clip_0001|Alpha.|Alpha.",
        "clip_0003|Omega.|Omega.",
    ]


def test_dataset_stats_math(voice_work):
    out_dir = voice_work / "voice" / "dataset"
    assert voice.dataset_stats(out_dir) == {
        "clips": 0,
        "total_minutes": 0.0,
        "shortest_seconds": 0.0,
        "longest_seconds": 0.0,
        "failures": 0,
    }
    _write_wav(out_dir / "wavs" / "clip_0001.wav", seconds=1.0)
    _write_wav(out_dir / "wavs" / "clip_0002.wav", seconds=2.5)
    _write_wav(out_dir / "wavs" / "clip_0003.wav", seconds=2.5)
    (out_dir / "failures.txt").write_text("clip_0004\tBad\terr\n", encoding="utf-8")

    stats = voice.dataset_stats(out_dir)
    assert stats["clips"] == 3
    assert stats["total_minutes"] == pytest.approx(6.0 / 60.0, abs=1e-3)
    assert stats["shortest_seconds"] == pytest.approx(1.0, abs=1e-3)
    assert stats["longest_seconds"] == pytest.approx(2.5, abs=1e-3)
    assert stats["failures"] == 1


def test_write_provenance_fields(voice_work):
    out_dir = voice_work / "voice" / "dataset"
    p_true = voice.write_provenance(
        out_dir,
        model="mlx-community/chatterbox-fp16",
        reference_file="/some/private/path/me_norm.wav",
        created_at="2026-12-16T10:00:00+00:00",
    )
    data = json.loads(p_true.read_text(encoding="utf-8"))
    assert data == {
        "model": "mlx-community/chatterbox-fp16",
        "referenceFile": "me_norm.wav",
        "createdAt": "2026-12-16T10:00:00+00:00",
        "ai": True,
        "derivedBy": "mlx-audio chatterbox-fp16 (local)",
        "note": "owner own voice; synthetic; label as AI voice",
    }


def test_app_voice_tab_and_handlers(voice_work, tmp_path, monkeypatch):
    demo = build_app()
    assert isinstance(demo, gr.Blocks)
    api_names = {d.get("api_name") for d in demo.config["dependencies"]}
    assert {"ui_voice_render", "ui_voice_build", "ui_voice_stats"} <= api_names

    monkeypatch.setattr(paths, "VOICE_OUT", voice_work / "voice" / "out")
    monkeypatch.setattr(paths, "VOICE_DATASET", voice_work / "voice" / "dataset")
    monkeypatch.setattr(voice, "available", lambda: (True, "ready"))
    monkeypatch.setattr(voice, "_find_ffmpeg", lambda: "ffmpeg")
    monkeypatch.setenv("JARVIS_VOICE_WORKER", "0")  # the tab test must not start the real model
    monkeypatch.setattr(voice, "_default_runner", _fake_tts([]))
    monkeypatch.setattr(voice, "_default_ffmpeg_runner", _fake_ffmpeg(seconds=1.2))

    corpus = tmp_path / "corpus.txt"
    corpus.write_text("First.\nSecond.\nThird.\n", encoding="utf-8")

    wav_path, label = handlers.voice_render("Hello world", "greeting")
    assert Path(wav_path).is_file() and Path(wav_path).name.startswith("greeting_")
    assert label == "AI voice (owner's own voice), not a quote"
    assert (paths.VOICE_OUT / "provenance.json").is_file()

    stats = handlers.voice_build(str(corpus), 2, progress=None)
    assert stats["clips"] == 2 and stats["failures"] == 0
    assert (paths.VOICE_DATASET / "provenance.json").is_file()
    assert handlers.voice_refresh_stats() == stats


# ---------------------------------------------------------------- 97/1.9 the long-lived worker

class _FakePipe:
    def __init__(self, lines=None):
        self.lines, self.written, self.closed = list(lines or []), [], False

    def write(self, s):
        self.written.append(s)

    def flush(self):
        pass

    def close(self):
        self.closed = True

    def readline(self):
        return self.lines.pop(0) if self.lines else ""


class _FakeProc:
    """Plays the worker protocol: ready first, then one answer per job, writing the output file."""

    def __init__(self, fail_on=None):
        self.stdin = _FakePipe()
        self.fail_on = fail_on or set()
        self.stdout = self
        self.jobs = []
        self.killed = False
        self._pending = ['{"ready": true}\n']

    def readline(self):
        if self._pending:
            return self._pending.pop(0)
        job = json.loads(self.stdin.written[-1])
        self.jobs.append(job)
        if job["text"] in self.fail_on:
            return json.dumps({"id": job["id"], "ok": False, "error": "boom"}) + "\n"
        Path(job["out"]).write_bytes(b"RIFFfake")
        return json.dumps({"id": job["id"], "ok": True}) + "\n"

    def wait(self, timeout=None):
        return 0

    def kill(self):
        self.killed = True


def test_worker_loads_once_and_renders_many(tmp_path, monkeypatch):
    monkeypatch.setattr(voice, "WORK_ROOT", tmp_path)
    proc = _FakeProc()
    with voice.VoiceWorker(popen=lambda *a, **k: proc) as w:
        a = w.render("one", tmp_path / "a.wav")
        b = w.render("two", tmp_path / "b.wav")
    assert a.is_file() and b.is_file()
    assert [j["text"] for j in proc.jobs] == ["one", "two"]
    assert proc.stdin.closed


def test_worker_failure_is_a_voice_error(tmp_path, monkeypatch):
    monkeypatch.setattr(voice, "WORK_ROOT", tmp_path)
    proc = _FakeProc(fail_on={"bad"})
    with voice.VoiceWorker(popen=lambda *a, **k: proc) as w:
        with pytest.raises(voice.VoiceError, match="boom"):
            w.render("bad", tmp_path / "x.wav")
        assert w.render("good", tmp_path / "y.wav").is_file()  # the worker keeps going


def test_worker_refuses_paths_outside_work(tmp_path, monkeypatch):
    monkeypatch.setattr(voice, "WORK_ROOT", tmp_path / "work")
    proc = _FakeProc()
    with voice.VoiceWorker(popen=lambda *a, **k: proc) as w:
        with pytest.raises(voice.VoiceError, match="outside work"):
            w.render("x", tmp_path / "elsewhere.wav")


def test_build_dataset_uses_one_worker_for_every_clip(tmp_path, monkeypatch):
    monkeypatch.setattr(voice, "WORK_ROOT", tmp_path)
    proc = _FakeProc()
    ffmpeg = _fake_ffmpeg()
    w = voice.VoiceWorker(popen=lambda *a, **k: proc).start()
    out = tmp_path / "voice" / "dataset"
    list(voice.build_dataset(["a b", "c d", "e f"], out, worker=w, postprocess_runner=ffmpeg))
    w.close()
    assert [j["text"] for j in proc.jobs] == ["a b", "c d", "e f"]
    assert len((out / "metadata.csv").read_text().strip().splitlines()) == 3
