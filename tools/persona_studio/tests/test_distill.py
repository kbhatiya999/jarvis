"""Plan 101: Distill. Every runner is fake: nothing is installed, downloaded, loaded or trained."""
from __future__ import annotations

import hashlib
import json
from pathlib import Path
from types import SimpleNamespace

import gradio as gr
import pytest

from core import distill
from features.distill import handlers as h
from studio import paths


def done(code=0, out="", err=""):
    return SimpleNamespace(returncode=code, stdout=out, stderr=err)


@pytest.fixture(autouse=True)
def no_real_runners(monkeypatch):
    def boom(*a, **k):
        raise AssertionError("a real runner was reached")

    for name in ("RUN", "STREAM", "FETCH", "SPAWN", "KILL"):
        monkeypatch.setattr(h, name, boom)
    monkeypatch.setattr(h, "COMMAND_OF", lambda pid: "")


def installed(engine):
    py = distill.venv_python(h.root(), engine)
    py.parent.mkdir(parents=True, exist_ok=True)
    py.write_text("")
    distill.ready_marker(h.root(), engine).write_text("{}")


def base_files(monkeypatch):
    """Tiny stand-ins with matching pins."""
    for attr in ("RVC_FILES", "PIPER_FILES"):
        fakes = tuple(distill.Download(d.name, d.url, len(d.dest), d.dest, d.licence, sha256=hashlib.sha256(d.dest.encode()).hexdigest())
                      for d in getattr(distill, attr))
        monkeypatch.setattr(distill, attr, fakes)
        for d in fakes:
            (h.root() / d.dest).parent.mkdir(parents=True, exist_ok=True)
            (h.root() / d.dest).write_text(d.dest)


def ok_check(cmd, env, cwd):
    assert cmd[2] == "check"
    return done(out='{"ok": true, "version": "v2", "sample_rate": 40000, "f0": 1}\n')


@pytest.fixture
def source_file(tmp_path):
    p = tmp_path / "friend.pth"
    p.write_bytes(b"fake model")
    return p


@pytest.fixture
def model(monkeypatch, source_file):
    installed("rvc")
    monkeypatch.setattr(h, "RUN", ok_check)
    h.add_model("friend", None, str(source_file), None, "")
    return "friend"


@pytest.fixture
def dataset(make_wav):
    for i in range(1, 26):
        make_wav(paths.VOICE_DATASET / "wavs" / f"s{i:02}.wav", seconds=1.0)
    (paths.VOICE_DATASET / "metadata.csv").write_text("".join(f"s{i:02}|line {i}|line {i}\n" for i in range(1, 26)))
    return str(paths.VOICE_DATASET)


def converter(make_wav, fail_after=None):
    calls = []

    def stream(cmd, env, cwd):
        spec = json.loads(Path(cmd[-1]).read_text())
        calls.append(spec)
        for n, job in enumerate(spec["jobs"]):
            if fail_after is not None and n == fail_after:
                raise distill.DistillError("engine crashed")
            make_wav(Path(job["out"]), seconds=1.0)
            yield "STUDIO-DONE " + json.dumps({"out": job["out"]})

    stream.calls = calls
    return stream


# ---- setup and model import


def test_model_without_engine_or_not_a_pth_is_refused(source_file, tmp_path):
    with pytest.raises(gr.Error, match="not installed"):
        h.add_model("m", None, str(source_file), None, "")
    installed("rvc")
    archive = tmp_path / "a.zip"
    archive.write_bytes(b"x")
    with pytest.raises(gr.Error, match="Upload a zip in the zip box"):
        h.add_model("m", None, str(archive), None, "")


def test_unsafe_model_is_refused_and_the_copy_removed(monkeypatch, source_file, ledger_rows):
    installed("rvc")
    monkeypatch.setattr(h, "RUN", lambda *a: done(2, '{"ok": false, "error": "UnpicklingError: Weights only load failed"}'))
    with pytest.raises(gr.Error, match="weights_only=True.*Weights only load failed"):
        h.add_model("bad", None, str(source_file), None, "")
    assert not (h.root() / "models" / "bad").exists() and source_file.exists()
    assert {e["action"] for e in ledger_rows()} == {"create", "delete"}


def test_engine_scripts_force_weights_only():
    for script in (distill.RVC_SCRIPT, distill.PIPER_SCRIPT):
        text = script.read_text()
        assert 'kwargs["weights_only"] = True' in text and "weights_only=False)" not in text


def test_good_model_is_recorded_and_a_swapped_file_is_refused(model, ledger_rows):
    folder = h.root() / "models" / "friend"
    prov = json.loads((folder / "provenance.json").read_text())
    assert prov["synthetic"] is True and prov["model_sha256"]
    assert str(folder / "model.pth") in [e["path"] for e in ledger_rows()]
    (folder / "model.pth").write_bytes(b"swapped")
    with pytest.raises(distill.DistillError, match="has changed"):
        distill.model_files(h.root(), "friend")


# ---- setup and downloads

def test_setup_runs_the_shown_commands_and_verifies_files(monkeypatch):
    base_files(monkeypatch)
    for d in distill.RVC_FILES:
        (h.root() / d.dest).unlink()
    ran = []

    def stream(cmd, env, cwd):
        ran.append(cmd)
        if cmd[:2] == ["uv", "venv"]:
            installed("rvc")
        yield "ok"

    monkeypatch.setattr(h, "STREAM", stream)
    monkeypatch.setattr(h, "FETCH", lambda url, dest: dest.write_text(next(d.dest for d in distill.RVC_FILES if d.url == url)))
    list(h.setup_engine("rvc"))
    assert ran == [s.cmd for s in distill.setup_steps(h.root(), "rvc")]
    assert distill.engine_status(h.root(), "rvc") == "installed"
    assert all(distill.file_ok(h.root() / d.dest, d) for d in distill.RVC_FILES)


def test_a_wrong_download_is_not_kept(monkeypatch):
    with pytest.raises(gr.Error, match="does not match"):
        monkeypatch.setattr(h, "FETCH", lambda url, dest: dest.write_bytes(b"not it"))
        h.download_base()
    assert not list((h.root() / "engine" / "piper-base").iterdir())


# ---- conversion

def test_try_ten_converts_ten_and_keeps_the_source(monkeypatch, model, dataset, make_wav, ledger_rows):
    base_files(monkeypatch)
    before = {p: p.read_bytes() for p in paths.VOICE_DATASET.rglob("*") if p.is_file()}
    fake = converter(make_wav)
    monkeypatch.setattr(h, "STREAM", fake)
    out = list(h.try_ten(model, dataset, 2, 0.5, "rmvpe"))[-1]
    assert len(fake.calls[0]["jobs"]) == 10 and "Converted 10 clips" in out[0] and len(out) == 21
    folder = next((h.root() / "tries").iterdir())
    assert (folder / "provenance.json").is_file()
    assert before == {p: p.read_bytes() for p in paths.VOICE_DATASET.rglob("*") if p.is_file()}
    assert sum(e["note"] == "converted clip" for e in ledger_rows()) == 10


def test_convert_all_resumes_and_refuses_other_settings(monkeypatch, model, dataset, make_wav):
    base_files(monkeypatch)
    monkeypatch.setattr(h, "STREAM", converter(make_wav, fail_after=7))
    with pytest.raises(gr.Error, match="engine crashed"):
        list(h.convert_all("d1", model, dataset, 0, 0.5, "rmvpe"))
    folder = h.root() / "converted" / "d1"
    assert len((folder / "metadata.csv").read_text().splitlines()) == 7
    second = converter(make_wav)
    monkeypatch.setattr(h, "STREAM", second)
    out = list(h.convert_all("d1", model, dataset, 0, 0.5, "rmvpe"))
    assert len(second.calls[0]["jobs"]) == 18 and "25 of 25" in out[-1][0]
    with pytest.raises(gr.Error, match="different settings"):
        list(h.convert_all("d1", model, dataset, 3, 0.5, "rmvpe"))


def test_conversion_needs_a_chosen_model_and_a_listed_source(model, dataset, tmp_path):
    with pytest.raises(gr.Error, match="None is preselected"):
        list(h.try_ten(None, dataset, 0, 0.5, "rmvpe"))
    with pytest.raises(gr.Error, match="listed voice folders"):
        list(h.try_ten(model, str(tmp_path), 0, 0.5, "rmvpe"))


# ---- training, export, delete

@pytest.fixture
def converted(monkeypatch, model, dataset, make_wav):
    base_files(monkeypatch)
    monkeypatch.setattr(h, "STREAM", converter(make_wav))
    list(h.convert_all("d1", model, dataset, 0, 0.5, "rmvpe"))
    installed("piper")
    return "d1"


def test_a_dataset_without_provenance_cannot_be_trained(converted):
    (h.root() / "converted" / "d1" / "provenance.json").unlink()
    with pytest.raises(gr.Error, match="Refused"):
        h.start_training("d1", "run1", 5, 4, "mps")


def test_train_stop_resume_export_synthesize_delete(monkeypatch, converted, ledger_rows):
    run = h.root() / "train" / "run1"
    alive, killed = {}, []
    monkeypatch.setattr(h, "SPAWN", lambda cmd, env, cwd, log: alive.setdefault(4242, " ".join(cmd)) and 4242)
    monkeypatch.setattr(h, "COMMAND_OF", lambda pid: alive.get(pid, ""))
    monkeypatch.setattr(h, "KILL", lambda pid: (killed.append(pid), alive.pop(pid)))
    assert "4242" in h.start_training("d1", "run1", 5, 4, "mps")
    assert "--model.warmstart_ckpt" in alive[4242] and h.train_status("run1")[0].startswith("RUNNING")
    with pytest.raises(gr.Error, match="already running"):
        h.start_training("d1", "run2", 5, 4, "mps")
    with pytest.raises(gr.Error, match="Stop that training"):
        h.delete("train", "run1", True)
    ck = run / "lightning_logs" / "version_0" / "checkpoints" / "last.ckpt"
    ck.parent.mkdir(parents=True)
    ck.write_text("x")
    (run / "config.json").write_text("{}")
    h.train_status("run1")
    assert str(ck) in [e["path"] for e in ledger_rows()]
    h.stop_training("run1")
    assert killed == [4242] and "Nothing to stop" in h.stop_training("run1") and killed == [4242]
    assert f"--ckpt_path {ck}" in h.show_train("d1", "run1", 9, 4, "mps")

    def run_tool(cmd, env, cwd):
        out = Path(cmd[-1])
        out.write_bytes(b"data")
        return done()

    monkeypatch.setattr(h, "RUN", run_tool)
    h.export("run1", str(ck))
    out = h.root() / "export" / "run1"
    assert {p.name for p in out.iterdir()} == {"run1.onnx", "run1.onnx.json", "provenance.json"}
    wav, said = h.synthesize("run1", "hello there")
    assert Path(wav).is_file() and str(out / "run1.onnx") in said

    listing, _ = h.delete_preview("export", "run1")
    assert str(out / "run1.onnx") in listing
    with pytest.raises(gr.Error, match="Refused"):
        h.delete("export", "run1", False)
    assert out.exists()
    h.delete("export", "run1", True)
    assert not out.exists()
    assert str(out / "run1.onnx") in [e["path"] for e in ledger_rows() if e["action"] == "delete"]


def test_a_process_id_reused_by_another_program_is_never_killed(monkeypatch, converted):
    run = h.root() / "train" / "run1"
    run.mkdir(parents=True)
    (run / "train.json").write_text(json.dumps({"pid": 4242}))
    monkeypatch.setattr(h, "COMMAND_OF", lambda pid: "/usr/bin/something else")
    assert "Nothing to stop" in h.stop_training("run1")


def test_stop_conversion_touches_only_converter_processes(monkeypatch):
    stopped = []

    class Proc:
        def __init__(self, pid):
            self.pid = pid

        def poll(self):
            return None

        def terminate(self):
            stopped.append(self.pid)

    monkeypatch.setattr(h, "_STREAMING", {Proc(1): ["py", str(distill.RVC_SCRIPT), "convert"], Proc(2): ["uv", "pip"]})
    assert "process id 1" in h.stop_conversion() and stopped == [1]


def _zip(path, *names):
    import zipfile
    with zipfile.ZipFile(path, "w") as z:
        for n in names:
            z.writestr(n, b"data-" + n.encode())
    return path


def test_model_zip_takes_only_the_pth_and_index_under_fixed_names(tmp_path):
    archive = _zip(tmp_path / "m.zip", "../../evil/voice.pth", "sub/voice.index", "run.py", "__MACOSX/x.pth")
    pth, idx = distill.unpack_model_zip(archive, tmp_path / "out")
    assert (pth, idx) == (tmp_path / "out" / "model.pth", tmp_path / "out" / "model.index")
    assert sorted(p.name for p in (tmp_path / "out").iterdir()) == ["model.index", "model.pth"]
    assert not (tmp_path / "evil").exists()


def test_model_zip_refuses_wrong_contents(tmp_path):
    for names in (("a.pth", "b.pth"), ("only.index",), ("a.pth", "a.index", "b.index")):
        with pytest.raises(distill.DistillError, match="exactly one"):
            distill.unpack_model_zip(_zip(tmp_path / "bad.zip", *names), tmp_path / "o")


def test_add_model_from_zip_saves_model_and_index(tmp_path, monkeypatch):
    archive = _zip(tmp_path / "m.zip", "v.pth", "v.index")
    installed("rvc")
    monkeypatch.setattr(h, "RUN", lambda *a: done(0, '{"ok": true}'))
    out = h.add_model("z", None, "", None, "", str(archive))
    assert "Model saved" in out[0] and (h.root() / "models" / "z" / "model.index").is_file()
