import json
import shutil

import gradio as gr
import pytest

from features.manifest import handlers
from studio import paths


@pytest.fixture
def studio(tmp_path, monkeypatch):
    personas = tmp_path / "personas"
    shutil.copytree(paths.HERE / "personas" / "mj", personas / "mj")
    monkeypatch.setattr(paths, "PERSONAS", personas)
    return personas


def test_manifest_roundtrip_and_lens_limit(studio):
    fields = list(handlers.load_manifest_fields("mj"))
    assert fields[0] == "Martin James"
    assert handlers.save_manifest_fields("mj", *fields) == "Saved persona.json."
    fields[7] = "\n".join(f"lens {i}" for i in range(6))
    with pytest.raises(gr.Error, match="At most 5"):
        handlers.save_manifest_fields("mj", *fields)
    fields[7], fields[8] = "ok", json.dumps({"nope": ["x"]})
    with pytest.raises(gr.Error, match="Unknown purposes"):
        handlers.save_manifest_fields("mj", *fields)
