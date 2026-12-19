import pytest

from core import sources as s


def test_import_local_is_user_local(tmp_path):
    f = tmp_path / "me.png"
    f.write_bytes(b"x")
    a = s.import_local(f)
    assert (a.license, a.source_url) == ("user-local", "local:me.png") and a.credit
    with pytest.raises(FileNotFoundError):
        s.import_local(tmp_path / "none.png")


def test_provenance_enforced():
    good = s.Asset("g", credit="c", license="CC0", source_url="u")
    s.require_provenance([good])
    for bad in (s.Asset("b", credit="", license="CC0", source_url="u"),
                s.Asset("b", credit="c", license="", source_url="u"),
                s.Asset("b", credit="c", license="CC0", source_url=" ")):
        with pytest.raises(s.ProvenanceError):
            s.require_provenance([good, bad])
