import shutil

import pytest
from PIL import Image

from core import media, pack
from features.export import handlers
from studio import paths


@pytest.fixture
def studio(tmp_path, monkeypatch):
    personas = tmp_path / "personas"
    shutil.copytree(paths.HERE / "personas" / "mj", personas / "mj")
    monkeypatch.setattr(paths, "PERSONAS", personas)
    monkeypatch.setattr(paths, "WORK", tmp_path / "work")
    return personas


def _add_still(root, tmp_path, license_, source_url):
    img = tmp_path / "me.png"
    Image.new("RGB", (400, 300), (9, 9, 9)).save(img)
    rec = {"credit": "Me", "license": license_, "sourceUrl": source_url, "aspect": "4:5", "purpose": "wake_greeting"}
    pack.add_asset(root, "stills", "me.webp", media.still_from_file(str(img), "4:5", (0.5, 0.5)), rec)


def test_export_builds_a_valid_pack(studio, tmp_path):
    _add_still(studio / "mj", tmp_path, "CC0", "https://x")
    status, zip_path = handlers.export_pack("mj", True)
    assert zip_path and status.startswith("Valid pack")


def test_export_refuses_user_local_bundled(studio, tmp_path):
    _add_still(studio / "mj", tmp_path, "user-local", "local:me.png")
    status, zip_path = handlers.export_pack("mj", True)
    assert zip_path is None and "user-local" in status
    assert handlers.export_pack("mj", False)[1]
