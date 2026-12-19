"""Plan 101/1.5: Train my voice. Every runner is fake: nothing is installed, downloaded, converted or trained."""
from __future__ import annotations

import hashlib
import json
import zipfile
from pathlib import Path
from types import SimpleNamespace

import gradio as gr
import pytest

from core import distill, myvoice, voice
from features.distill import handlers as h
from features.distill import myvoice as mine
from studio import paths


def done(code=0, out="", err=""):
    return SimpleNamespace(returncode=code, stdout=out, stderr=err)


@pytest.fixture(autouse=True)
def fakes(monkeypatch):
    def boom(*a, **k):
        raise AssertionError("a real runner was reached")

    for name in ("RUN", "STREAM", "FETCH", "SPAWN", "KILL"):
        monkeypatch.setattr(h, name, boom)
    monkeypatch.setattr(h, "COMMAND_OF", lambda pid: "")
    monkeypatch.setattr(voice, "_find_ffmpeg", lambda: "ffmpeg")


def installed(engine):
    py = distill.venv_python(h.root(), engine)
    py.parent.mkdir(parents=True, exist_ok=True)
    py.write_text("")
    distill.ready_marker(h.root(), engine).write_text("{}")


@pytest.fixture
def pins(monkeypatch):
    """Tiny stand-ins with matching pins for every downloaded file."""
    def tiny(d, content):
        return distill.Download(d.name, d.url, len(content), d.dest, d.licence, sha256=hashlib.sha256(content.encode()).hexdigest())

    monkeypatch.setattr(distill, "RVC_FILES", tuple(tiny(d, d.url) for d in distill.RVC_FILES))
    real = myvoice.pretrained
    monkeypatch.setattr(myvoice, "pretrained", lambda rate: tuple(tiny(d, d.url) for d in real(rate)))


@pytest.fixture
def trainer(pins):
    installed(myvoice.ENGINE)
    installed("rvc")
    script = myvoice.source_dir(h.root()) / "rvc" / "train" / "train.py"
    script.parent.mkdir(parents=True)
    script.write_text("")
    for d in myvoice.files(40000):
        (h.root() / d.dest).parent.mkdir(parents=True, exist_ok=True)
        (h.root() / d.dest).write_text(d.url)


def ffmpeg(make_wav, seconds=2.0):
    def run(cmd, env, cwd):
        make_wav(Path(cmd[-1]), seconds=seconds)
        return done()
    return run


@pytest.fixture
def voice_set(monkeypatch, make_wav):
    make_wav(paths.VOICE_RECORDINGS / "rec_0001.wav", seconds=1.0, seed=5)
    monkeypatch.setattr(h, "RUN", ffmpeg(make_wav))
    mine.collect("me", True, None)
    return h.root() / "myvoice" / "me"


# ---- refusals


def test_synthetic_dataset_clips_are_refused(make_wav, tmp_path):
    fake = make_wav(paths.VOICE_DATASET / "wavs" / "s1.wav", seconds=1.0)
    upload = tmp_path / "mine.wav"
    upload.write_bytes(fake.read_bytes())
    with pytest.raises(gr.Error, match="studio-made"):
        mine.collect("me", False, [str(upload)])
    assert not (h.root() / "myvoice" / "me").exists()


def test_no_audio_and_wrong_files_are_refused(tmp_path):
    with pytest.raises(gr.Error, match="No audio"):
        mine.collect("me", True, None)
    other = tmp_path / "a.txt"
    other.write_text("x")
    with pytest.raises(gr.Error, match="Not an audio file"):
        mine.collect("me", False, [str(other)])


# ---- collecting

def test_zip_upload_takes_only_audio_under_fixed_names(monkeypatch, make_wav, tmp_path, ledger_rows):
    archive = tmp_path / "voice.zip"
    with zipfile.ZipFile(archive, "w") as z:
        for n in ("../../evil.wav", "sub/b.m4a", "run.py", "__MACOSX/c.wav", ".hidden.wav"):
            z.writestr(n, b"audio" + n.encode())
    seen = []

    def run(cmd, env, cwd):
        seen.append(Path(cmd[cmd.index("-i") + 1]).name)
        make_wav(Path(cmd[-1]), seconds=200.0, rate=8000)
        return done()

    monkeypatch.setattr(h, "RUN", run)
    text, _ = mine.collect("me", False, [str(archive)])
    assert seen == ["zip_0001.wav", "zip_0002.m4a"] and not (tmp_path / "evil.wav").exists()
    assert "6.7 minutes" in text and "Usable" in text
    prov = json.loads((h.root() / "myvoice" / "me" / "provenance.json").read_text())
    assert prov["synthetic"] is False and prov["clips"] == 2
    assert any(e["path"].endswith("clip_0001.wav") for e in ledger_rows())


def test_a_failed_conversion_leaves_nothing(monkeypatch, make_wav):
    make_wav(paths.VOICE_RECORDINGS / "rec_0001.wav", seconds=1.0)
    monkeypatch.setattr(h, "RUN", lambda *a: done(1, err="bad data"))
    with pytest.raises(gr.Error, match="ffmpeg could not read"):
        mine.collect("me", True, None)
    assert not (h.root() / "myvoice" / "me").exists()


def test_verdict():
    assert "TOO LITTLE" in myvoice.verdict(299) and "Usable" in myvoice.verdict(300) and "Enough" in myvoice.verdict(600)


# ---- setup

def test_setup_runs_shown_commands_links_shared_files_and_verifies(monkeypatch, pins):
    for d in distill.RVC_FILES:
        (h.root() / d.dest).parent.mkdir(parents=True, exist_ok=True)
        (h.root() / d.dest).write_text(d.url)
    ran, fetched = [], []

    def stream(cmd, env, cwd):
        ran.append(cmd)
        if cmd[:2] == ["uv", "venv"]:
            installed(myvoice.ENGINE)
        yield "ok"

    monkeypatch.setattr(h, "STREAM", stream)
    monkeypatch.setattr(h, "FETCH", lambda url, dest: (fetched.append(url), dest.write_text(url)))
    steps = [s.cmd for s in myvoice.setup_steps(h.root())]
    list(mine.setup_trainer(40000))
    assert ran == steps and myvoice.APPLIO_REV in ran[1]
    assert [u.rsplit("/", 1)[1] for u in fetched] == ["f0G40k.pth", "f0D40k.pth"]
    assert distill.engine_status(h.root(), myvoice.ENGINE) == "installed"
    assert all(distill.file_ok(h.root() / d.dest, d) for d in myvoice.files(40000))


def test_stages_refuse_when_a_file_is_missing_so_applio_cannot_download(trainer, voice_set):
    (h.root() / myvoice.pretrained(40000)[0].dest).unlink()
    with pytest.raises(gr.Error, match="missing"):
        list(mine.preprocess("me", 40000))


# ---- prepare, train, build

def prepare(monkeypatch, run):
    def stream(cmd, env, cwd):
        assert env["TORCH_FORCE_WEIGHTS_ONLY_LOAD"] == "1" and env["APPLIO_LOGS_DIR"] == str(run)
        if cmd[1].endswith("preprocess.py"):
            (run / "exp" / "sliced_audios").mkdir(parents=True)
            (run / "exp" / "sliced_audios" / "0_0_0.wav").write_text("x")
        else:
            (run / "exp" / "filelist.txt").write_text("x")
        yield "ok"

    monkeypatch.setattr(h, "STREAM", stream)
    list(mine.preprocess("me", 40000))
    list(mine.extract("me", 40000, "mps"))


def test_train_needs_preparation_first(trainer, voice_set):
    with pytest.raises(gr.Error, match="Slice and extract"):
        mine.start_training("me", 40000, 20, 4, 10, "mps")


def checkpoint(path):
    with zipfile.ZipFile(path, "w") as z:
        z.writestr("data.pkl", b"x")


def test_train_stop_resume_build_and_delete(monkeypatch, trainer, voice_set, ledger_rows):
    run = voice_set
    prepare(monkeypatch, run)
    with pytest.raises(gr.Error, match="sliced at 40000"):
        for d in myvoice.files(48000):
            (h.root() / d.dest).parent.mkdir(parents=True, exist_ok=True)
            (h.root() / d.dest).write_text(d.url)
        list(mine.preprocess("me", 48000))
    alive, killed = {}, []
    monkeypatch.setattr(h, "SPAWN", lambda cmd, env, cwd, log: alive.setdefault(77, " ".join(cmd)) and 77)
    monkeypatch.setattr(h, "COMMAND_OF", lambda pid: alive.get(pid, ""))
    monkeypatch.setattr(h, "KILL", lambda pid: (killed.append(pid), alive.pop(pid)))
    assert "started, process id 77" in mine.start_training("me", 40000, 20, 4, 10, "mps")
    assert str(run) in alive[77] and "f0G40k.pth" in alive[77] and mine.train_status("me")[0].startswith("RUNNING")
    with pytest.raises(gr.Error, match="Stop it first"):
        mine.start_training("me", 40000, 20, 4, 10, "mps")
    with pytest.raises(distill.DistillError, match="already running"):  # one training of either kind at a time
        h.require_no_training()
    with pytest.raises(gr.Error, match="Stop that training"):
        h.delete("myvoice", "me", True)
    assert "Sent stop" in mine.stop_training("me") and killed == [77]
    assert "Nothing to stop" in mine.stop_training("me") and killed == [77]

    (run / "exp" / "G_2333333.pth").write_bytes(b"half")
    with pytest.raises(gr.Error, match="incomplete or damaged"):
        mine.start_training("me", 40000, 20, 4, 10, "mps")
    checkpoint(run / "exp" / "G_2333333.pth")
    checkpoint(run / "exp" / "D_2333333.pth")
    assert "resumed" in mine.start_training("me", 40000, 20, 4, 10, "cpu")
    alive.clear()

    with pytest.raises(gr.Error, match="No trained model"):
        mine.build_model("me")
    (run / "exp" / "exp_10e_30s.pth").write_bytes(b"old")
    (run / "exp" / "exp_20e_60s.pth").write_bytes(b"new")

    def tool(cmd, env, cwd):
        if cmd[1].endswith("extract_index.py"):
            (run / "exp" / "exp.index").write_bytes(b"index")
            return done()
        assert cmd[2] == "check"
        return done(out='{"ok": true, "version": "v2"}')

    monkeypatch.setattr(h, "RUN", tool)
    mine.build_model("me")
    pth, idx, prov = distill.model_files(h.root(), "me")  # the same gate "Try 10 clips" uses
    assert pth.read_bytes() == b"new" and idx.name == "model.index" and prov["synthetic"] is True
    assert str(pth) in [e["path"] for e in ledger_rows()]

    with pytest.raises(gr.Error, match="Refused"):
        h.delete("myvoice", "me", False)
    h.delete("myvoice", "me", True)
    assert not run.exists() and pth.is_file()


def test_the_wrapper_reports_the_trainers_result(tmp_path):
    import subprocess
    import sys
    script = tmp_path / "t.py"
    script.write_text("import sys; sys.exit(int(sys.argv[1]))")
    for code, word in ((0, "ok"), (3, "failed")):
        p = subprocess.run([sys.executable, str(myvoice.TRAIN_SCRIPT), "run", str(tmp_path), str(script), str(code)],
                           capture_output=True, text=True)
        assert p.returncode == code and f"STUDIO-FINISHED train {word}" in p.stdout
