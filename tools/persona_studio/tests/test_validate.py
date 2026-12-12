import json
import re
import zipfile
from pathlib import Path

import pytest

import validate
from validate import validate_zip

FIX = Path(__file__).parent / "fixtures"
EXPECTED = {
    "bad_zip_slip": "ZIP_SLIP", "bad_oversize": "TOO_LARGE", "bad_bomb": "BOMB",
    "bad_no_manifest": "NO_MANIFEST", "bad_aspect": "BAD_ASPECT", "bad_symlink": "SYMLINK",
    "bad_extension": "BAD_EXTENSION", "bad_name": "BAD_NAME",
}


@pytest.mark.parametrize("name,code", EXPECTED.items())
def test_bad_fixture_yields_exactly_its_code(name, code):
    assert {i.code for i in validate_zip(FIX / f"{name}.zip")} == {code}


def test_good_fixture_valid_in_both_modes():
    assert validate_zip(FIX / "good_minimal.zip") == []
    assert validate_zip(FIX / "good_minimal.zip", "bundled") == []


def test_readme_lists_every_code():
    text = (FIX / "README.md").read_text()
    for name, code in EXPECTED.items():
        assert re.search(rf"`{name}.zip`.*`{code}`", text)


def test_schema_is_valid():
    from jsonschema import Draft202012Validator
    Draft202012Validator.check_schema(validate.SCHEMA)


def _rewrite(tmp_path, mutate):
    out = tmp_path / "p.zip"
    with zipfile.ZipFile(FIX / "good_minimal.zip") as src, zipfile.ZipFile(out, "w") as dst:
        for i in src.infolist():
            data = src.read(i.filename)
            if i.filename == "manifest.json":
                m = json.loads(data)
                mutate(m)
                data = json.dumps(m).encode()
            dst.writestr(i, data)
    return out


def test_user_local_refused_only_when_bundled(tmp_path):
    p = _rewrite(tmp_path, lambda m: m["stills"][0].update(license="user-local"))
    assert validate_zip(p, "saf") == []
    assert [i.code for i in validate_zip(p, "bundled")] == ["USER_LOCAL_BUNDLED"]


def test_missing_credit_is_bad_manifest(tmp_path):
    p = _rewrite(tmp_path, lambda m: m["stills"][0].pop("credit"))
    assert {i.code for i in validate_zip(p)} == {"BAD_MANIFEST"}


def test_missing_asset_file(tmp_path):
    p = _rewrite(tmp_path, lambda m: m["stills"][0].update(file="stills/nope.png"))
    assert [i.code for i in validate_zip(p)] == ["MISSING_FILE"]


def test_not_a_zip(tmp_path):
    p = tmp_path / "x.zip"
    p.write_bytes(b"nope")
    assert [i.code for i in validate_zip(p)] == ["NOT_ZIP"]


def test_zip_size_limit_by_mode(monkeypatch):
    monkeypatch.setitem(validate.ZIP_MAX, "bundled", 100)
    assert [i.code for i in validate_zip(FIX / "good_minimal.zip", "bundled")] == ["ZIP_TOO_LARGE"]


def test_cli_exit_codes(capsys):
    assert validate.main([str(FIX / "good_minimal.zip"), "--bundled"]) == 0
    assert validate.main([str(FIX / "bad_symlink.zip")]) == 1
    assert "SYMLINK" in capsys.readouterr().out
    assert validate.main([]) == 2
