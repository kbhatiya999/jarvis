import shutil

import gradio as gr
import pytest
from PIL import Image

from core import pack
from features.media import handlers
from studio import paths


@pytest.fixture
def studio(tmp_path, monkeypatch):
    personas = tmp_path / "personas"
    shutil.copytree(paths.HERE / "personas" / "mj", personas / "mj")
    monkeypatch.setattr(paths, "PERSONAS", personas)
    monkeypatch.setattr(paths, "WORK", tmp_path / "work")
    return personas


def test_process_still_registers_it_in_the_persona(studio, tmp_path):
    img = tmp_path / "me.png"
    Image.new("RGB", (400, 300), (9, 9, 9)).save(img)
    item = {"title": "me.png", "path": str(img), "credit": "Me", "license": "CC0", "source_url": "https://x"}
    msg, path = handlers.process_asset("mj", item, "still", "4:5", 0.5, 0.5, 0, 3, "wake_greeting", "")
    assert path.endswith("me.webp") and "Added" in msg
    assert any(r["file"].endswith("me.webp") for r in pack.load_persona(studio / "mj")["stills"])


def test_process_refuses_missing_provenance(studio, tmp_path):
    item = {"title": "t", "path": "x", "credit": "", "license": "CC0", "source_url": "u"}
    with pytest.raises(gr.Error, match="provenance"):
        handlers.process_asset("mj", item, "still", "9:16", 0.5, 0.5, 0, 3, "wake_greeting", "")
