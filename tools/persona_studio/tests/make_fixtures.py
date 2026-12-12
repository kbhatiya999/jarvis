"""Generate tests/fixtures/*.zip deterministically (plan 77/1.5).

Run: uv run python tests/make_fixtures.py
Each bad zip breaks exactly one rule; see tests/fixtures/README.md for the codes.
"""
from __future__ import annotations

import io
import json
import random
import stat
import unicodedata
import zipfile
from pathlib import Path

from PIL import Image

OUT = Path(__file__).parent / "fixtures"
DATE = (2026, 12, 12, 0, 0, 0)


def png(w: int, h: int) -> bytes:
    buf = io.BytesIO()
    Image.new("RGB", (w, h), (40, 20, 60)).save(buf, "PNG")
    return buf.getvalue()


def manifest(still_file: str = "stills/a.png") -> dict:
    return {
        "schema": 2, "id": "fixture", "name": "Fixture", "version": 1, "aspects": ["9:16"],
        "stills": [{"file": still_file, "aspect": "9:16", "credit": "Test", "license": "CC0", "sourceUrl": "https://example.org/a"}],
        "tokens": {"dark": True, "colors": {"primary": "#112233"}, "typography": {"bodyStyle": "sans"}, "shape": {"cornerRadius": 12}},
        "coach": {"styleInstructions": "Be brief.", "decisionLenses": ["one"], "linesByPurpose": {"wake_greeting": ["Hi"]}},
    }


def info(name: str, attr: int = 0o100644, flags: int | None = None) -> zipfile.ZipInfo:
    zi = zipfile.ZipInfo(name, DATE)
    zi.external_attr = attr << 16
    zi.compress_type = zipfile.ZIP_DEFLATED
    if flags is not None:
        zi.flag_bits = flags
    return zi


def write(name: str, entries: list[tuple[zipfile.ZipInfo | str, bytes]]) -> None:
    with zipfile.ZipFile(OUT / name, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for key, data in entries:
            zf.writestr(info(key) if isinstance(key, str) else key, data)


def mj(m: dict | None = None) -> bytes:
    return json.dumps(m or manifest(), indent=1).encode()


def sparse(size: int, every: int = 256) -> bytes:
    """Mostly zeros with a random byte every `every` bytes: compresses well below 100:1."""
    rng = random.Random(7)
    data = bytearray(size)
    for i in range(0, size, every):
        data[i] = rng.randrange(1, 256)
    return bytes(data)


def main() -> None:
    OUT.mkdir(exist_ok=True)
    good = [("manifest.json", mj()), ("stills/a.png", png(90, 160))]
    write("good_minimal.zip", good)
    write("bad_zip_slip.zip", good + [("../evil.json", b"{}")])
    write("bad_oversize.zip", good + [("stills/big.png", sparse(2 * 1024 * 1024 + 1))])
    write("bad_bomb.zip", [(f"stills/z{i}.png", bytes(2 * 1024 * 1024)) for i in range(21)])
    write("bad_no_manifest.zip", [("stills/a.png", png(90, 160))])
    write("bad_aspect.zip", [("manifest.json", mj()), ("stills/a.png", png(100, 100))])
    link = info("stills/link.json", stat.S_IFLNK | 0o777)
    write("bad_symlink.zip", good + [(link, b"manifest.json")])
    write("bad_extension.zip", good + [("tools/payload.exe", b"MZ")])
    nfd = unicodedata.normalize("NFD", "stills/café.png")
    write("bad_name.zip", good + [(info(nfd, flags=0x800), png(90, 160))])


if __name__ == "__main__":
    main()
