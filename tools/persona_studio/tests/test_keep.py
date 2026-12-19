"""Plan 102/1.1 and 1.3: the pack flow keeps the owner's work, and pack writes are on the record."""
import json
import shutil

import pytest
from PIL import Image

import api
from studio import paths


@pytest.fixture()
def personas(tmp_path, monkeypatch):
    root = tmp_path / "personas"
    shutil.copytree(paths.HERE / "personas" / "mj", root / "mj")
    monkeypatch.setattr(paths, "PERSONAS", root)
    monkeypatch.setattr(paths, "WORK", tmp_path / "work")
    return root


def process(tmp_path, colour):
    src = tmp_path / "photo.png"
    Image.new("RGB", (900, 1600), colour).save(src)
    api.api_process("mj-local", json.dumps(api.api_import_local(str(src), "me")), "still", name="one")


def test_prepare_again_keeps_media_and_export_never_lowers_the_version(personas, tmp_path):
    api.api_prepare("mj", "mj-local")
    process(tmp_path, (200, 160, 40))
    assert api.api_export("mj-local", False, 7)["version"] == 7
    saved = (personas / "mj-local" / "persona.json").read_text()
    api.api_prepare("mj", "mj-local")
    assert (personas / "mj-local" / "persona.json").read_text() == saved
    assert (personas / "mj-local" / "assets" / "stills" / "one.webp").is_file()
    assert api.api_export("mj-local", False, 2)["version"] == 7


def test_a_replaced_asset_is_backed_up_and_every_write_is_recorded(personas, tmp_path, ledger_rows):
    api.api_prepare("mj", "mj-local")
    process(tmp_path, (200, 160, 40))
    still = personas / "mj-local" / "assets" / "stills" / "one.webp"
    first = still.read_bytes()
    process(tmp_path, (10, 20, 30))
    kept = list((paths.WORK_DIR / "backup" / "mj-local").glob("*-one.webp"))
    assert [k.read_bytes() for k in kept] == [first] and still.read_bytes() != first
    assert {e["feature"] for e in ledger_rows()} == {"media", "sources"}
    assert any(e["action"] == "create" and e["path"] == str(still.resolve()) for e in ledger_rows())
