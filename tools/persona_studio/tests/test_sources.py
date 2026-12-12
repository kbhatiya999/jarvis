import httpx
import pytest

from core import sources as s

COMMONS = {"query": {"pages": {
    "1": {"index": 2, "title": "File:B.jpg", "imageinfo": [{"url": "https://u/B.jpg", "descriptionurl": "https://c/B", "mime": "image/jpeg",
          "extmetadata": {"Artist": {"value": "<a href='x'>Jane &amp; Co</a>"}, "LicenseShortName": {"value": "CC BY-SA 4.0"}}}]},
    "2": {"index": 1, "title": "File:A.jpg", "imageinfo": [{"url": "https://u/A.jpg", "descriptionurl": "https://c/A",
          "extmetadata": {"Credit": {"value": "Own work"}, "LicenseShortName": {"value": "CC BY 3.0"}}}]},
    "3": {"index": 3, "title": "File:NoInfo.jpg"},
}}}
ARCHIVE = {"response": {"docs": [
    {"identifier": "abc", "title": "T", "creator": ["X", "Y"], "licenseurl": "http://creativecommons.org/publicdomain/zero/1.0/"},
    {"identifier": "nc", "title": "N", "licenseurl": "https://creativecommons.org/licenses/by-nc/4.0/"},
    {"title": "no id"},
]}}


@pytest.mark.parametrize("text,out", [
    ("CC0", "CC0"), ("CC0 1.0", "CC0"), ("Public domain", "PD"), ("PD-US", "PD"), ("PD-old-70", "PD"),
    ("CC BY 4.0", "CC-BY-4.0"), ("CC BY-SA 4.0", "CC-BY-SA-4.0"), ("CC-BY-SA-4.0", "CC-BY-SA-4.0"),
    ("CC BY 3.0", ""), ("CC BY-NC 4.0", ""), ("GFDL", ""), ("", ""),
])
def test_commons_license_map(text, out):
    assert s.map_commons_license(text) == out


def test_parse_commons_orders_strips_and_maps():
    a = s.parse_commons(COMMONS)
    assert [x.title for x in a] == ["A.jpg", "B.jpg"]
    assert a[0].license == "" and a[0].credit == "Own work"
    assert a[1].credit == "Jane & Co" and a[1].license == "CC-BY-SA-4.0" and a[1].source_url == "https://c/B"


def test_search_commons_uses_client():
    seen = {}

    def handler(req: httpx.Request):
        seen["q"] = req.url.params["gsrsearch"]
        return httpx.Response(200, json=COMMONS)

    c = httpx.Client(transport=httpx.MockTransport(handler))
    assert len(s.search_commons("moonwalk", client=c)) == 2 and seen["q"] == "moonwalk"


def test_archive_search_and_files():
    def handler(req: httpx.Request):
        if "advancedsearch" in str(req.url):
            return httpx.Response(200, json=ARCHIVE)
        return httpx.Response(200, json={"files": [{"name": "a.ogg"}, {}]})

    c = httpx.Client(transport=httpx.MockTransport(handler))
    r = s.search_archive("dance", client=c)
    assert [x.license for x in r] == ["CC0", ""] and r[0].credit == "X, Y"
    assert r[0].source_url == "https://archive.org/details/abc"
    assert s.archive_files("abc", client=c) == ["https://archive.org/download/abc/a.ogg"]


def test_download(tmp_path):
    c = httpx.Client(transport=httpx.MockTransport(lambda r: httpx.Response(200, content=b"data")))
    a = s.download(s.Asset("t", url="https://u/x y.jpg"), tmp_path, c)
    assert open(a.path, "rb").read() == b"data"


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
