"""Plan 77/1.7: the script endpoints."""
import json
import shutil

import gradio as gr
import pytest
from PIL import Image

import api
import app


@pytest.fixture()
def personas(tmp_path, monkeypatch):
    root = tmp_path / "personas"
    shutil.copytree(app.HERE / "personas" / "mj", root / "mj")
    monkeypatch.setattr(app, "PERSONAS", root)
    monkeypatch.setattr(app, "WORK", tmp_path / "work")
    return root


def test_prepare_process_export_leaves_the_base_persona_alone(personas, tmp_path):
    before = (personas / "mj" / "persona.json").read_text()
    src = tmp_path / "photo.png"
    Image.new("RGB", (900, 1600), (200, 160, 40)).save(src)
    assert api.api_prepare("mj", "mj-local") == "mj-local"
    asset = api.api_import_local(str(src), "me")
    api.api_process("mj-local", json.dumps(asset), "still", name="one")
    out = api.api_export("mj-local", False, 2)
    assert out["path"].endswith("mj.zip") and out["version"] == 2
    assert (personas / "mj" / "persona.json").read_text() == before


def test_ids_outside_the_personas_folder_and_non_local_targets_are_refused(personas):
    for call in (lambda: api.api_export("../mj"), lambda: api.api_prepare("mj", "mj2"), lambda: api.api_prepare("mj", "../x-local")):
        with pytest.raises(gr.Error):
            call()


def test_every_endpoint_has_a_stable_name():
    names = {d.get("api_name") for d in app.build_app().config["dependencies"]}
    assert {f.__name__ for f in api.ENDPOINTS} <= names


def test_a_rate_limited_download_waits_and_tries_again(tmp_path, monkeypatch):
    import httpx

    from core import sources

    waits, answers = [], [httpx.Response(429, headers={"retry-after": "7"}), httpx.Response(200, content=b"abc")]
    monkeypatch.setattr(sources.time, "sleep", waits.append)
    client = httpx.Client(transport=httpx.MockTransport(lambda request: answers.pop(0)))
    asset = sources.download(sources.Asset("a", url="https://upload.wikimedia.org/x/a.jpg?utm=1"), tmp_path, client)
    assert waits == [7] and asset.path.endswith("a.jpg")
    assert sources.download(asset, tmp_path, client).path == asset.path  # the second time the file is reused, no request
