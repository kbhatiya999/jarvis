"""Plan 102/1.6: the pack tree names every file, what it is, and what is missing or unlisted."""
import json

from features.contents import handlers, ui
from studio import paths


def make(tmp_path, monkeypatch):
    root = tmp_path / "personas" / "x-local"
    (root / "assets" / "stills").mkdir(parents=True)
    (root / "assets" / "stills" / "a.webp").write_bytes(b"x" * 2048)
    (root / "assets" / "stills" / "stray.webp").write_bytes(b"x")
    (root / "persona.json").write_text(json.dumps({"stills": [{"file": "stills/a.webp", "license": "PD", "ai": True}],
                                                   "clips": [{"file": "clips/gone.mp4", "license": "PD"}]}))
    monkeypatch.setattr(paths, "PERSONAS", tmp_path / "personas")
    monkeypatch.setattr(handlers, "PHONE_ASSETS", tmp_path / "app")


def test_tree_marks_listed_unlisted_and_missing_files(tmp_path, monkeypatch):
    make(tmp_path, monkeypatch)
    tree = handlers.folder_tree("x-local")
    assert "a.webp   2 KB · still · PD · AI-made" in tree
    assert "stray.webp   0 KB · not in persona.json" in tree
    assert "gone.mp4   MISSING" in tree
    assert handlers.phone_tree("x-local") == "The app has no pack for this persona."


def test_only_the_matching_preview_is_shown(tmp_path, monkeypatch):
    make(tmp_path, monkeypatch)
    picture, video, audio, text = ui.show("x-local", "assets/stills/a.webp")
    assert picture["visible"] and not (video["visible"] or audio["visible"] or text["visible"])
    assert ui.show("x-local", "persona.json")[3]["visible"]
