"""Build a persona pack zip from a persona folder (plan 77/1.2, 1.4).

Persona folder layout:
  persona.json   the manifest minus `schema` and the computed `bytes`
  assets/        stills/ clips/ audio/ font/ ; persona.json "file" values are paths under assets/

build_pack writes manifest.json, refuses assets missing credit, license or sourceUrl,
refuses `user-local` when bundled=True, runs validate.validate_zip, and returns a size budget.
"""
from __future__ import annotations

import json
import tempfile
import zipfile
from dataclasses import dataclass, field
from pathlib import Path

import validate
from core.sources import Asset, provenance_problems

DATE = (2026, 12, 12, 0, 0, 0)
BUNDLED_TARGETS = {"stills": 12, "clips": 3, "audio": 12}
KINDS = ("stills", "clips", "audio")


class PackError(RuntimeError):
    pass


@dataclass
class BuildResult:
    path: Path | None
    zip_bytes: int
    issues: list[validate.Issue] = field(default_factory=list)
    budget: str = ""

    @property
    def ok(self) -> bool:
        return self.path is not None and not self.issues


def load_persona(persona_dir: str | Path) -> dict:
    return json.loads((Path(persona_dir) / "persona.json").read_text(encoding="utf-8"))


def save_persona(persona_dir: str | Path, persona: dict) -> None:
    (Path(persona_dir) / "persona.json").write_text(json.dumps(persona, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def iter_assets(persona: dict):
    """Yield (kind, record) for stills, clips, audio and the optional font."""
    for kind in KINDS:
        for rec in persona.get(kind, []):
            yield kind, rec
    if persona.get("font"):
        yield "font", persona["font"]


def add_asset(persona_dir: str | Path, kind: str, filename: str, data: bytes, record: dict) -> dict:
    """Write data to assets/<kind>/<filename> and register it in persona.json."""
    root = Path(persona_dir)
    rel = f"{'font' if kind == 'font' else kind}/{filename}"
    target = root / "assets" / rel
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(data)
    persona = load_persona(root)
    rec = {**record, "file": rel, "bytes": len(data)}
    if kind == "font":
        persona["font"] = rec
    else:
        persona[kind] = [r for r in persona.get(kind, []) if r["file"] != rel] + [rec]
    save_persona(root, persona)
    return rec


def provenance_errors(persona: dict, bundled: bool) -> list[str]:
    errors = []
    for _, rec in iter_assets(persona):
        problems = provenance_problems(Asset(rec.get("file", "?"), credit=rec.get("credit", ""),
                                             license=rec.get("license", ""), source_url=rec.get("sourceUrl", "")))
        errors += [f"{rec.get('file')}: {p}" for p in problems]
        if bundled and rec.get("license") == "user-local":
            errors.append(f"{rec.get('file')}: user-local license is refused for a bundled pack")
    return errors


def build_manifest(persona: dict, persona_dir: str | Path) -> dict:
    root = Path(persona_dir) / "assets"

    def fill(rec: dict) -> dict:
        path = root / rec["file"]
        return {**rec, "bytes": path.stat().st_size} if path.is_file() else dict(rec)

    manifest = {"schema": 2, **{k: v for k, v in persona.items() if k not in ("schema", *KINDS, "font")}}
    for kind in KINDS:
        if persona.get(kind):
            manifest[kind] = [fill(r) for r in persona[kind]]
        elif kind == "stills":
            manifest["stills"] = []
    if persona.get("font"):
        manifest["font"] = fill(persona["font"])
    return manifest


def budget_report(manifest: dict, zip_bytes: int, bundled: bool) -> str:
    limit = validate.ZIP_MAX["bundled" if bundled else "saf"]
    clip_cap = validate.ZIP_MAX["bundled"] if bundled else validate.CLIP_MAX
    lines = []
    for kind in KINDS:
        recs = manifest.get(kind, [])
        size = sum(r.get("bytes", 0) for r in recs)
        target = f" (target ~{BUNDLED_TARGETS[kind]})" if bundled else ""
        lines.append(f"{kind}: {len(recs)}{target}, {size / 1024:.0f} KB")
    font = manifest.get("font")
    lines.append(f"font: {'1, %.0f KB' % (font.get('bytes', 0) / 1024) if font else 'none (optional)'}")
    lines.append(f"zip: {zip_bytes / 1024:.0f} KB of {limit / 1024:.0f} KB ({100 * zip_bytes / limit:.0f}%)")
    if not bundled:
        lines.append(f"caps: {limit // (1024 * 1024)} MB total, {clip_cap // (1024 * 1024)} MB per clip")
    return "\n".join(lines)


def _pre_pack_issues(manifest: dict, persona_dir: str | Path, bundled: bool) -> tuple[list[validate.Issue], int]:
    """Enforce per-clip and total asset caps before building a large temporary zip."""
    root = Path(persona_dir) / "assets"
    clip_cap = validate.ZIP_MAX["bundled"] if bundled else validate.CLIP_MAX
    issues: list[validate.Issue] = []
    total = 0
    for kind, rec in iter_assets(manifest):
        path = root / rec["file"]
        if not path.is_file():
            continue
        size = path.stat().st_size
        total += size
        if kind == "clips" and size > clip_cap:
            issues.append(validate.Issue("ASSET_TOO_BIG", rec["file"], f"{size} bytes, clips max {clip_cap}"))
    if total > validate.TOTAL_MAX:
        issues.append(validate.Issue("ZIP_TOO_LARGE", "", f"{total} bytes of assets, max {validate.TOTAL_MAX}"))
    return issues, total


def write_zip(manifest: dict, persona_dir: str | Path, out: Path) -> None:
    root = Path(persona_dir) / "assets"
    files = sorted({r["file"] for _, r in iter_assets(manifest)})
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for name, data in [("manifest.json", (json.dumps(manifest, indent=2, ensure_ascii=False) + "\n").encode("utf-8"))] + [
                (f, (root / f).read_bytes()) for f in files if (root / f).is_file()]:
            zi = zipfile.ZipInfo(name, DATE)
            zi.external_attr = 0o100644 << 16
            zi.compress_type = zipfile.ZIP_DEFLATED
            zf.writestr(zi, data, compresslevel=9)


def build_pack(persona_dir: str | Path, out_zip: str | Path, bundled: bool = False) -> BuildResult:
    """Build and validate. On any problem nothing is left at out_zip and issues/PackError say why."""
    persona = load_persona(persona_dir)
    errors = provenance_errors(persona, bundled)
    if errors:
        raise PackError("export refused: " + "; ".join(errors))
    manifest = build_manifest(persona, persona_dir)
    pre_issues, total_assets = _pre_pack_issues(manifest, persona_dir, bundled)
    if pre_issues:
        return BuildResult(None, total_assets, pre_issues, budget_report(manifest, total_assets, bundled))
    out = Path(out_zip)
    out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        tmp_zip = Path(tmp) / "pack.zip"
        write_zip(manifest, persona_dir, tmp_zip)
        issues = validate.validate_zip(tmp_zip, "bundled" if bundled else "saf")
        size = tmp_zip.stat().st_size
        budget = budget_report(manifest, size, bundled)
        if issues:
            return BuildResult(None, size, issues, budget)
        out.write_bytes(tmp_zip.read_bytes())
    return BuildResult(out, size, [], budget)
