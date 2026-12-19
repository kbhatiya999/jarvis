"""Plan 99/1.3: the engine lab (injected HF metadata and downloader, fake worker; no network, no model)."""
from __future__ import annotations

import json
import os
from pathlib import Path
from types import SimpleNamespace

import gradio as gr
import pytest

from core import engine, voice
from features.voice import common, handlers, handlers_engine as h
from studio import paths

CHATTERBOX_SRC = '''
class Model:
    def generate(self, text: str, exaggeration: float = 0.1, cfg_weight: float = 0.5, temperature: float = 0.8,
                 ref_audio=None, speed: float = 1.0, **kwargs):
        pass
'''
HF_JSON = {"siblings": [{"rfilename": "model.safetensors", "size": 2_000_000_000}, {"rfilename": "config.json", "size": 1000}],
           "cardData": {"license": "apache-2.0"}, "tags": ["license:apache-2.0"]}


@pytest.fixture
def fake_models(tmp_path, monkeypatch):
    models = tmp_path / "venv" / "lib" / "python3.12" / "site-packages" / "mlx_audio" / "tts" / "models"
    (models / "chatterbox").mkdir(parents=True)
    (models / "chatterbox" / "chatterbox.py").write_text(CHATTERBOX_SRC)
    monkeypatch.setattr(voice, "voice_python", lambda: tmp_path / "venv" / "bin" / "python")
    common._SCANS.clear()
    yield models


def test_parse_generate_reads_defaults_and_flags():
    info = engine.parse_generate(CHATTERBOX_SRC)
    assert info["params"]["exaggeration"] == 0.1 and info["params"]["cfg_weight"] == 0.5
    assert info["ref_audio"] and not info["ref_text"] and not info["multi_ref"] and info["kwargs"]
    multi = engine.parse_generate("def generate(self, t, ref_audio: Optional[Union[str, list[str]]] = None, ref_text=None): pass")
    assert multi["multi_ref"] and multi["ref_text"]
    assert engine.settings_defaults(info) == {"exaggeration": 0.1, "cfg_weight": 0.5, "temperature": 0.8, "speed": 1.0}


def test_hf_metadata_parses_licence_files_and_size():
    seen = []
    meta = engine.hf_metadata("mlx-community/x", lambda url: seen.append(url) or HF_JSON)
    assert seen == ["https://huggingface.co/api/models/mlx-community/x?blobs=true"]
    assert meta["license"] == "apache-2.0" and meta["total_bytes"] == 2_000_001_000 and len(meta["files"]) == 2
    text = engine.describe_download(meta)
    assert "Licence: apache-2.0" in text and "model.safetensors" in text and "1.86 GB" in text


def test_folder_size_follows_links_once(tmp_path):
    blobs = tmp_path / "m" / "blobs"
    blobs.mkdir(parents=True)
    (blobs / "real").write_bytes(b"x" * 1000)
    snap = tmp_path / "m" / "snapshots" / "abc"
    snap.mkdir(parents=True)
    os.symlink(blobs / "real", snap / "a.bin")
    os.symlink(blobs / "real", snap / "b.bin")
    assert engine.folder_size(tmp_path / "m") == 1000


def test_cache_scan_names_and_sizes(tmp_path):
    d = tmp_path / "hub" / "models--mlx-community--chatterbox-fp16" / "blobs"
    d.mkdir(parents=True)
    (d / "w").write_bytes(b"y" * 2048)
    found = engine.scan_cache(tmp_path)
    assert found == [{"id": "mlx-community/chatterbox-fp16", "folder": str(tmp_path / "hub" / "models--mlx-community--chatterbox-fp16"), "bytes": 2048}]


def test_models_table_offline_and_online(fake_models, monkeypatch):
    monkeypatch.setattr(h, "FETCH", lambda url: HF_JSON)
    offline = {r[0]: r for r in h.models_table(False)}
    chat = offline["mlx-community/chatterbox-fp16"]
    assert chat[1] == "chatterbox" and chat[4] == "yes" and chat[5] == "no" and chat[6] == "no" and chat[7] == "(press Fetch)"
    online = {r[0]: r for r in h.models_table(True)}
    assert online["mlx-community/chatterbox-fp16"][7] == "apache-2.0" and "GB" in online["mlx-community/chatterbox-fp16"][8]
    monkeypatch.setattr(h, "FETCH", lambda url: (_ for _ in ()).throw(OSError("offline")))
    assert h.models_table(True)[0][7].startswith("error")


def test_inspect_shows_files_size_licence_and_command_before_any_download(fake_models, monkeypatch):
    monkeypatch.setattr(h, "FETCH", lambda url: HF_JSON)
    ran = []
    monkeypatch.setattr(h, "RUNNER", lambda cmd, env: ran.append(cmd))
    text = h.inspect_download("mlx-community/Qwen3-TTS-12Hz-0.6B-Base-bf16")
    assert "apache-2.0" in text and "model.safetensors" in text and "snapshot_download" in text and "HF_HOME=" in text
    assert str(paths.VOICE_HF) in text and not ran
    with pytest.raises(gr.Error, match="owner/name"):
        h.inspect_download("nonsense")


def test_download_logs_create_per_folder(fake_models, monkeypatch, ledger_rows):
    calls = []
    repo = "mlx-community/Qwen3-TTS-12Hz-0.6B-Base-bf16"
    snap = engine.cache_folder(repo) / "snapshots" / "abc"

    def runner(cmd, env):
        calls.append((cmd, env))
        snap.mkdir(parents=True)
        (snap / "w.bin").write_bytes(b"z" * 10)
        return SimpleNamespace(returncode=0, stdout=str(snap) + "\n", stderr="")

    monkeypatch.setattr(h, "RUNNER", runner)
    msg, _ = h.download(repo)
    cmd, env = calls[0]
    assert cmd[1:3] == ["-c", engine.DOWNLOAD_CODE] and cmd[3] == repo and env["HF_HOME"] == str(paths.VOICE_HF)
    creates = [e for e in ledger_rows() if e["action"] == "create"]
    assert {e["path"] for e in creates} == {str(engine.cache_folder(repo).resolve()), str(snap.resolve())}
    assert str(paths.VOICE_HF) in msg


def test_settings_follow_the_model_signature(fake_models):
    note, *ups = h.on_model("mlx-community/chatterbox-fp16")
    vis = dict(zip(h.SETTING_KEYS, (u["visible"] for u in ups)))
    assert vis == {"exaggeration": True, "cfg_weight": True, "temperature": True, "speed": False}  # chatterbox ignores speed
    assert ups[0]["value"] == 0.1 and "Ignored" in note and "6 s" in note
    cfg = h.build_config("mlx-community/chatterbox-fp16", 0.9, 0.3, 0.7, 1.5, 42)
    assert cfg.gen == {"exaggeration": 0.9, "cfg_weight": 0.3, "temperature": 0.7} and cfg.seed == 42  # speed dropped
    assert h.build_config("m/chatterbox", 0.1, 0.5, 0.8, 1.0, -1).seed is None


def test_save_settings_writes_engine_json_and_logs(fake_models, ledger_rows):
    msg = h.save_settings("mlx-community/chatterbox-fp16", 0.2, 0.4, 0.9, 1.0, 7)
    data = json.loads(paths.VOICE_ENGINE.read_text())
    assert data["model"] == "mlx-community/chatterbox-fp16" and data["gen"]["exaggeration"] == 0.2 and data["seed"] == 7
    assert str(paths.VOICE_ENGINE) in msg and ledger_rows()[0]["action"] == "create"
    assert common.load_engine().seed == 7
    h.reset_settings()
    assert not paths.VOICE_ENGINE.exists() and ledger_rows()[0]["action"] == "delete"


def test_command_text_is_what_the_worker_runs(fake_models, make_wav):
    ref = make_wav(paths.VOICE_REF / "me.wav")
    from core import refs as refs_core
    refs_core.write_active(paths.VOICE_ACTIVE, [ref])
    text = h.command_text("mlx-community/chatterbox-fp16", 0.2, 0.5, 0.8, 1.0, 5)
    cmd, env = voice.worker_command(voice.VoiceConfig(model="mlx-community/chatterbox-fp16", refs=[(str(ref.resolve()), "")]))
    assert voice.format_command(cmd, env) in text
    assert f"HF_HOME={paths.VOICE_HF}" in text or "HF_HOME=" in text
    assert '"seed": 5' in text and '"exaggeration": 0.2' in text


# ------------------------------------------------------------ the worker protocol stays compatible

class _Proc:
    def __init__(self):
        self.jobs = []
        self.stdin = SimpleNamespace(write=lambda s: self.jobs.append(json.loads(s)), flush=lambda: None, close=lambda: None)
        self.stdout = self
        self._ready = True

    def readline(self):
        if self._ready:
            self._ready = False
            return '{"ready": true}\n'
        job = self.jobs[-1]
        Path(job["out"]).write_bytes(b"RIFFfake")
        return json.dumps({"id": job["id"], "ok": True, "seconds": 1.5}) + "\n"

    def wait(self, timeout=None):
        return 0


def test_old_style_job_has_no_new_fields_and_new_style_carries_settings(tmp_path):
    proc, popen_args = _Proc(), []
    cfg = voice.VoiceConfig(model="other/model", refs=[("/r/a.wav", "t")], gen={"exaggeration": 0.3, "bogus": 9}, seed=3)
    with voice.VoiceWorker(popen=lambda cmd, **kw: popen_args.append((cmd, kw)) or proc, config=cfg) as w:
        w.render("hi", voice.WORK_ROOT / "a.wav")
        first = proc.jobs[-1]
        w.render("hi2", voice.WORK_ROOT / "b.wav", gen={}, seed=None)
    cmd, kw = popen_args[0]
    assert cmd[cmd.index("--model") + 1] == "other/model" and cmd[cmd.index("--ref-audio") + 1] == "/r/a.wav"
    assert kw["env"]["HF_HOME"] == str(voice.hf_home())
    assert first["gen"] == {"exaggeration": 0.3} and first["seed"] == 3 and "refs" not in first  # one ref rides on the command line
    assert w.last_seconds == 1.5
    plain = voice.job_for("t", "/o.wav")
    assert plain == {"id": 1, "text": "t", "out": "/o.wav"}  # exactly the old protocol


def test_multi_ref_jobs_carry_a_list(tmp_path):
    proc = _Proc()
    cfg = voice.VoiceConfig(refs=[("/a.wav", "one"), ("/b.wav", "two")])
    with voice.VoiceWorker(popen=lambda *a, **k: proc, config=cfg) as w:
        w.render("hi", voice.WORK_ROOT / "a.wav")
    assert proc.jobs[0]["refs"] == [{"audio": "/a.wav", "text": "one"}, {"audio": "/b.wav", "text": "two"}]


def test_say_a_line_uses_the_saved_lab_settings(fake_models, make_wav, fake_ffmpeg, monkeypatch, ledger_rows):
    ref = make_wav(paths.VOICE_REF / "me.wav")
    from core import refs as refs_core
    refs_core.write_active(paths.VOICE_ACTIVE, [ref])
    h.save_settings("mlx-community/chatterbox-fp16", 0.4, 0.5, 0.8, 1.0, 11)
    with pytest.raises(gr.Error, match="not downloaded"):  # never a silent download
        handlers.voice_render("Hello there", "greeting")
    engine.cache_folder("mlx-community/chatterbox-fp16").mkdir(parents=True)
    proc, launched = _Proc(), []
    monkeypatch.setattr(common, "WORKER_FACTORY", lambda **kw: voice.VoiceWorker(popen=lambda cmd, **k: launched.append(cmd) or proc, **kw))
    monkeypatch.setattr(voice, "available", lambda: (True, "ready"))
    out, label = handlers.voice_render("Hello there", "greeting")
    assert Path(out).is_file()
    assert launched[0][launched[0].index("--ref-audio") + 1] == str(ref.resolve())
    assert proc.jobs[0]["seed"] == 11 and proc.jobs[0]["gen"]["exaggeration"] == 0.4
    assert any(e["path"] == str(Path(out).resolve()) and e["action"] == "create" for e in ledger_rows())
    assert "lab settings" in common.last_result()
