from pathlib import Path

from features.sources import handlers
from studio import paths


def test_do_import_local_copies_into_work_and_adds_to_bench(tmp_path, monkeypatch):
    monkeypatch.setattr(paths, "WORK", tmp_path / "work")
    src = tmp_path / "me.png"
    src.write_bytes(b"img")
    bench, msg, upd = handlers.do_import_local([str(src)], "me", "local:me.png", [])
    assert (tmp_path / "work" / "local" / "me.png").is_file()
    assert len(bench) == 1 and bench[0]["license"] == "user-local"
    assert "Imported 1" in msg and upd["choices"]
