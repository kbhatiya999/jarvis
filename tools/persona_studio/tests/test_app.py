import json
import shutil
import subprocess

import gradio as gr
import pytest
from PIL import Image

import app
from core import pack


@pytest.fixture
def studio(tmp_path, monkeypatch):
    personas = tmp_path / "personas"
    shutil.copytree(app.HERE / "personas" / "mj", personas / "mj")
    monkeypatch.setattr(app, "PERSONAS", personas)
    monkeypatch.setattr(app, "WORK", tmp_path / "work")
    return personas


def test_build_app_does_not_launch():
    demo = app.build_app()
    assert isinstance(demo, gr.Blocks)


def test_manifest_roundtrip_and_lens_limit(studio):
    fields = list(app.load_manifest_fields("mj"))
    assert fields[0] == "Michael Jackson"
    assert app.save_manifest_fields("mj", *fields) == "Saved persona.json."
    fields[7] = "\n".join(f"lens {i}" for i in range(6))
    with pytest.raises(gr.Error, match="At most 5"):
        app.save_manifest_fields("mj", *fields)
    fields[7], fields[8] = "ok", json.dumps({"nope": ["x"]})
    with pytest.raises(gr.Error, match="Unknown purposes"):
        app.save_manifest_fields("mj", *fields)


def test_process_still_and_export(studio, tmp_path):
    img = tmp_path / "me.png"
    Image.new("RGB", (400, 300), (9, 9, 9)).save(img)
    item = {"title": "me.png", "path": str(img), "credit": "Me", "license": "CC0", "source_url": "https://x"}
    msg, path = app.process_asset("mj", item, "still", "4:5", 0.5, 0.5, 0, 3, "wake_greeting", "")
    assert path.endswith("me.webp") and "Added" in msg
    status, zip_path = app.export_pack("mj", True)
    assert zip_path and status.startswith("Valid pack")


def test_process_refuses_missing_provenance(studio, tmp_path):
    item = {"title": "t", "path": "x", "credit": "", "license": "CC0", "source_url": "u"}
    with pytest.raises(gr.Error, match="provenance"):
        app.process_asset("mj", item, "still", "9:16", 0.5, 0.5, 0, 3, "wake_greeting", "")


def test_export_refuses_user_local_bundled(studio, tmp_path):
    img = tmp_path / "me.png"
    Image.new("RGB", (400, 300)).save(img)
    item = {"title": "me.png", "path": str(img), "credit": "Me", "license": "user-local", "source_url": "local:me.png"}
    app.process_asset("mj", item, "still", "9:16", 0.5, 0.5, 0, 3, "wake_greeting", "")
    status, zip_path = app.export_pack("mj", True)
    assert zip_path is None and "user-local" in status
    assert app.export_pack("mj", False)[1]


def test_search_handles_network_error(monkeypatch):
    def boom(*a, **k):
        raise RuntimeError("offline")
    monkeypatch.setattr(app.sources, "search_commons", boom)
    rows, results, bench, msg = app.do_search("Wikimedia Commons", "x", [])
    assert rows == [] and "offline" in msg
