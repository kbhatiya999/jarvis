"""Local media provenance helpers (plan 77/1.1).

Every asset carries credit, license (schema enum) and sourceUrl; `require_provenance`
refuses export when any is missing.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path

LICENSES = ("CC0", "PD", "CC-BY-4.0", "CC-BY-SA-4.0", "user-local")


class ProvenanceError(ValueError):
    """Raised when an asset lacks credit, license or sourceUrl."""


@dataclass
class Asset:
    title: str
    url: str = ""  # kept empty for local assets
    path: str = ""  # local file path once imported
    credit: str = ""
    license: str = ""  # one of LICENSES, or "" when unknown or unsupported
    source_url: str = ""
    mime: str = ""
    extra: dict = field(default_factory=dict)

    def provenance(self) -> dict:
        return {"credit": self.credit, "license": self.license, "sourceUrl": self.source_url}


def import_local(path: str | Path, credit: str = "", source_url: str = "") -> Asset:
    """Local file: license is always user-local; the packer refuses it for the bundled pack."""
    p = Path(path)
    if not p.is_file():
        raise FileNotFoundError(p)
    return Asset(title=p.name, path=str(p), credit=credit or "local file (user)",
                 license="user-local", source_url=source_url or f"local:{p.name}")


def provenance_problems(asset: Asset) -> list[str]:
    problems = []
    if not asset.credit.strip():
        problems.append("credit is missing")
    if asset.license not in LICENSES:
        problems.append(f"license {asset.license!r} is not one of {LICENSES}")
    if not asset.source_url.strip():
        problems.append("sourceUrl is missing")
    return problems


def require_provenance(assets: list[Asset]) -> None:
    """Refuse export when any asset lacks credit, license or sourceUrl."""
    errors = [f"{a.title}: {p}" for a in assets for p in provenance_problems(a)]
    if errors:
        raise ProvenanceError("; ".join(errors))
