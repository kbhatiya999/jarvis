import json
import zipfile
from pathlib import Path

import pytest

import validate
from core import pack

ROOT = Path(__file__).parent.parent


def png(w, h):
    import io
    from PIL import Image
    b = io.BytesIO()
    Image.new("RGB", (w, h), (1, 2, 3)).save(b, "WEBP")
    return b.getvalue()


@pytest.fixture
def persona(tmp_path):
    d = tmp_path / "p"
    d.mkdir()
    base = json.loads((ROOT / "personas/_template/persona.json").read_text())
    base["id"] = "tp"
    (d / "persona.json").write_text(json.dumps(base))
    return d


REC = {"aspect": "9:16", "credit": "A", "license": "CC0", "sourceUrl": "https://x"}


def test_build_valid_pack(persona, tmp_path):
    pack.add_asset(persona, "stills", "a.webp", png(90, 160), REC)
    res = pack.build_pack(persona, tmp_path / "o" / "p.zip", bundled=True)
    assert res.ok and validate.validate_zip(res.path, "bundled") == []
    with zipfile.ZipFile(res.path) as zf:
        m = json.loads(zf.read("manifest.json"))
    assert m["schema"] == 2 and m["stills"][0]["bytes"] > 0
    assert "stills: 1 (target ~12)" in res.budget and "zip:" in res.budget


def test_build_is_deterministic(persona, tmp_path):
    pack.add_asset(persona, "stills", "a.webp", png(90, 160), REC)
    a = pack.build_pack(persona, tmp_path / "a.zip").path.read_bytes()
    b = pack.build_pack(persona, tmp_path / "b.zip").path.read_bytes()
    assert a == b


def test_user_local_refused_when_bundled(persona, tmp_path):
    pack.add_asset(persona, "stills", "a.webp", png(90, 160), {**REC, "license": "user-local"})
    with pytest.raises(pack.PackError, match="user-local"):
        pack.build_pack(persona, tmp_path / "x.zip", bundled=True)
    assert pack.build_pack(persona, tmp_path / "x.zip", bundled=False).ok


@pytest.mark.parametrize("missing", ["credit", "license", "sourceUrl"])
def test_missing_provenance_refused(persona, tmp_path, missing):
    pack.add_asset(persona, "stills", "a.webp", png(90, 160), {**REC, missing: ""})
    with pytest.raises(pack.PackError):
        pack.build_pack(persona, tmp_path / "x.zip")
    assert not (tmp_path / "x.zip").exists()


def test_validation_failure_leaves_no_zip(persona, tmp_path):
    pack.add_asset(persona, "stills", "a.webp", png(100, 100), REC)
    res = pack.build_pack(persona, tmp_path / "x.zip")
    assert not res.ok and [i.code for i in res.issues] == ["BAD_ASPECT"] and not (tmp_path / "x.zip").exists()


@pytest.mark.parametrize("name", ["_template", "mj"])
def test_shipped_personas_build(name, tmp_path):
    res = pack.build_pack(ROOT / "personas" / name, tmp_path / "o.zip", bundled=True)
    assert res.ok


def test_mj_has_no_media_and_valid_lenses():
    p = pack.load_persona(ROOT / "personas/mj")
    assert p["id"] == "mj" and len(p["coach"]["decisionLenses"]) <= 5
    assert not [f for f in (ROOT / "personas/mj/assets").rglob("*") if f.is_file() and f.name != ".gitkeep"]
