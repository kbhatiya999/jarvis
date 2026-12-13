"""Persona pack validator (plan 77/1.2).

Usage: python validate.py pack.zip [--bundled|--saf]

Prints one line per problem as `CODE<TAB>entry<TAB>message` and exits 1 when any
problem is found, else prints `OK` and exits 0. The codes are a stable contract
with the Kotlin importer tests (see tests/fixtures/README.md).

Stage 1 (structure) runs on the zip itself. Stage 2 (manifest and assets) only
runs when stage 1 is clean, so each bad fixture yields exactly one code.
"""
from __future__ import annotations

import io
import json
import stat
import sys
import unicodedata
import zipfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath

from jsonschema import Draft202012Validator

SCHEMA_PATH = Path(__file__).parent / "schema" / "manifest.v2.json"
SCHEMA = json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))
LIMITS = SCHEMA["x-pack-limits"]

ENTRIES_MAX = LIMITS["entriesMax"]
ENTRY_MAX = LIMITS["entryUncompressedBytesMax"]
TOTAL_MAX = LIMITS["totalUncompressedBytesMax"]
RATIO_MAX = LIMITS["compressionRatioMax"]
EXTENSIONS = frozenset(LIMITS["allowedExtensions"])
ZIP_MAX = {"bundled": LIMITS["bundledZipBytesMax"], "saf": LIMITS["safImportZipBytesMax"]}

# per-asset caps in bytes (schema "bytes" maxima, enforced on the real entry size)
STILL_MAX, CLIP_MAX, AUDIO_MAX, FONT_MAX = 122880, LIMITS["clipBytesMax"], 81920, 153600
ASPECTS = {"9:16": 9 / 16, "4:5": 4 / 5}
ASPECT_TOLERANCE = 0.02
MANIFEST = "manifest.json"


@dataclass(frozen=True)
class Issue:
    code: str
    entry: str
    message: str

    def line(self) -> str:
        return f"{self.code}\t{self.entry}\t{self.message}"


def _name_issues(info: zipfile.ZipInfo) -> list[Issue]:
    name = info.filename
    out: list[Issue] = []
    parts = name.replace("\\", "/").split("/")
    if name.startswith("/") or "\\" in name or ".." in parts or (len(name) > 1 and name[1] == ":"):
        out.append(Issue("ZIP_SLIP", name, "path escapes the pack root (.., absolute or backslash)"))
        return out
    if not name.isascii() and not info.flag_bits & 0x800:
        out.append(Issue("BAD_NAME", name, "non-ASCII name without the UTF-8 flag"))
    elif unicodedata.normalize("NFC", name) != name:
        out.append(Issue("BAD_NAME", name, "name is not NFC-normalised"))
    if "\x00" in name or any(ord(c) < 32 for c in name):
        out.append(Issue("BAD_NAME", name, "control character in name"))
    return out


def _is_symlink(info: zipfile.ZipInfo) -> bool:
    return stat.S_ISLNK(info.external_attr >> 16)


def _entry_issues(info: zipfile.ZipInfo) -> list[Issue]:
    name = info.filename
    out = _name_issues(info)
    if _is_symlink(info):
        out.append(Issue("SYMLINK", name, "symlink entries are not allowed"))
    if name.endswith("/"):
        return out
    suffix = PurePosixPath(name).suffix.lower()
    if suffix not in EXTENSIONS:
        out.append(Issue("BAD_EXTENSION", name, f"extension not in {sorted(EXTENSIONS)}"))
    entry_max = CLIP_MAX if (suffix == ".mp4" or name.startswith("clips/")) else ENTRY_MAX
    if info.file_size > entry_max:
        out.append(Issue("TOO_LARGE", name, f"{info.file_size} bytes uncompressed, max {entry_max}"))
    if info.file_size > 0 and info.file_size / max(info.compress_size, 1) > RATIO_MAX:
        out.append(Issue("BOMB", name, f"compression ratio over {RATIO_MAX}:1"))
    return out


def structure_issues(zf: zipfile.ZipFile, zip_bytes: int, mode: str) -> list[Issue]:
    out: list[Issue] = []
    if zip_bytes > ZIP_MAX[mode]:
        out.append(Issue("ZIP_TOO_LARGE", "", f"zip is {zip_bytes} bytes, max {ZIP_MAX[mode]} for {mode}"))
    infos = zf.infolist()
    if len(infos) > ENTRIES_MAX:
        out.append(Issue("TOO_MANY_ENTRIES", "", f"{len(infos)} entries, max {ENTRIES_MAX}"))
    for info in infos:
        out.extend(_entry_issues(info))
    total = sum(i.file_size for i in infos)
    if total > TOTAL_MAX:
        out.append(Issue("BOMB", "", f"{total} bytes uncompressed in total, max {TOTAL_MAX}"))
    return out


def _read(zf: zipfile.ZipFile, name: str) -> bytes:
    with zf.open(name) as fh:
        data = fh.read(ENTRY_MAX + 1)
    return data


def _schema_issues(manifest: object) -> list[Issue]:
    validator = Draft202012Validator(SCHEMA)
    errors = sorted(validator.iter_errors(manifest), key=lambda e: list(map(str, e.path)))
    return [Issue("BAD_MANIFEST", "/".join(map(str, e.path)) or MANIFEST, e.message[:200]) for e in errors]


def image_size(data: bytes) -> tuple[int, int] | None:
    from PIL import Image

    try:
        with Image.open(io.BytesIO(data)) as im:
            return im.size
    except Exception:
        return None


def aspect_ok(width: int, height: int, aspect: str) -> bool:
    if height == 0:
        return False
    return abs(width / height - ASPECTS[aspect]) / ASPECTS[aspect] <= ASPECT_TOLERANCE


def _asset_issues(zf: zipfile.ZipFile, manifest: dict, mode: str) -> list[Issue]:
    names = {i.filename: i for i in zf.infolist()}
    out: list[Issue] = []
    clip_cap = ZIP_MAX["bundled"] if mode == "bundled" else CLIP_MAX
    groups = [("stills", STILL_MAX), ("clips", clip_cap), ("audio", AUDIO_MAX)]
    items = [(kind, cap, a) for kind, cap in groups for a in manifest.get(kind, [])]
    if "font" in manifest:
        items.append(("font", FONT_MAX, manifest["font"]))
    for kind, cap, asset in items:
        f = asset["file"]
        if f not in names:
            out.append(Issue("MISSING_FILE", f, f"{kind} entry not in the zip"))
            continue
        if names[f].file_size > cap:
            out.append(Issue("ASSET_TOO_BIG", f, f"{names[f].file_size} bytes, {kind} max {cap}"))
        if mode == "bundled" and asset.get("license") == "user-local":
            out.append(Issue("USER_LOCAL_BUNDLED", f, "user-local license is not allowed in a bundled pack"))
        if kind == "stills":
            size = image_size(_read(zf, f))
            if size is None or not aspect_ok(size[0], size[1], asset["aspect"]):
                out.append(Issue("BAD_ASPECT", f, f"image {size} is not {asset['aspect']}"))
    return out


def manifest_issues(zf: zipfile.ZipFile, mode: str) -> list[Issue]:
    if MANIFEST not in zf.namelist():
        return [Issue("NO_MANIFEST", MANIFEST, "manifest.json is missing at the pack root")]
    try:
        manifest = json.loads(_read(zf, MANIFEST).decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        return [Issue("BAD_MANIFEST", MANIFEST, f"not valid UTF-8 JSON: {exc}")]
    issues = _schema_issues(manifest)
    if issues:
        return issues
    return _asset_issues(zf, manifest, mode)


def validate_zip(path: str | Path, mode: str = "saf") -> list[Issue]:
    """Return all issues for the pack at `path`; an empty list means valid."""
    if mode not in ZIP_MAX:
        raise ValueError(f"mode must be 'bundled' or 'saf', got {mode!r}")
    path = Path(path)
    try:
        zf = zipfile.ZipFile(path)
    except (zipfile.BadZipFile, OSError) as exc:
        return [Issue("NOT_ZIP", path.name, str(exc))]
    with zf:
        issues = structure_issues(zf, path.stat().st_size, mode)
        if issues:
            return issues
        return manifest_issues(zf, mode)


def main(argv: list[str]) -> int:
    args = [a for a in argv if not a.startswith("--")]
    flags = {a for a in argv if a.startswith("--")}
    if len(args) != 1 or not flags <= {"--bundled", "--saf"} or len(flags) > 1:
        print("usage: python validate.py pack.zip [--bundled|--saf]", file=sys.stderr)
        return 2
    issues = validate_zip(args[0], "bundled" if "--bundled" in flags else "saf")
    for issue in issues:
        print(issue.line())
    if not issues:
        print("OK")
    return 1 if issues else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
