"""Openly licensed media sources (plan 77/1.1).

Wikimedia Commons (MediaWiki API), Internet Archive (advancedsearch) and local files.
Every asset carries credit, license (schema enum) and sourceUrl; `require_provenance`
refuses export when any is missing. HTTP goes through an injectable httpx.Client so
tests mock it.
"""
from __future__ import annotations

import html
import re
import time
from dataclasses import dataclass, field
from pathlib import Path
from urllib.parse import urlsplit

import httpx

COMMONS_API = "https://commons.wikimedia.org/w/api.php"
ARCHIVE_SEARCH = "https://archive.org/advancedsearch.php"
USER_AGENT = "JarvisPersonaStudio/0.1 (local persona pack tool)"
LICENSES = ("CC0", "PD", "CC-BY-4.0", "CC-BY-SA-4.0", "user-local")


class ProvenanceError(ValueError):
    """Raised when an asset lacks credit, license or sourceUrl."""


@dataclass
class Asset:
    title: str
    url: str = ""  # download url (remote) or empty
    path: str = ""  # local file once downloaded or imported
    credit: str = ""
    license: str = ""  # one of LICENSES, or "" when unknown or unsupported
    source_url: str = ""
    mime: str = ""
    extra: dict = field(default_factory=dict)

    def provenance(self) -> dict:
        return {"credit": self.credit, "license": self.license, "sourceUrl": self.source_url}


def map_commons_license(short_name: str) -> str:
    """Map a Commons LicenseShortName to the schema enum; "" when not bundle-eligible."""
    s = re.sub(r"[\s_]+", " ", (short_name or "").strip()).lower()
    if s in ("cc0", "cc0 1.0", "cc zero") or s.startswith("cc0"):
        return "CC0"
    if s.startswith("public domain") or s == "pd" or s.startswith("pd-") or s.startswith("pd "):
        return "PD"
    m = re.fullmatch(r"cc[- ]by(-sa)?[- ](\d\.\d)", s)
    if m and m.group(2) == "4.0":
        return "CC-BY-SA-4.0" if m.group(1) else "CC-BY-4.0"
    return ""


def map_archive_license(url: str) -> str:
    u = (url or "").lower().rstrip("/")
    if "creativecommons.org/publicdomain/zero/" in u:
        return "CC0"
    if "creativecommons.org/publicdomain/mark/" in u:
        return "PD"
    if "creativecommons.org/licenses/by-sa/4.0" in u:
        return "CC-BY-SA-4.0"
    if "creativecommons.org/licenses/by/4.0" in u:
        return "CC-BY-4.0"
    return ""


def _strip_html(text: str) -> str:
    return html.unescape(re.sub(r"<[^>]+>", "", text or "")).strip()


def _meta(extmeta: dict, key: str) -> str:
    return _strip_html((extmeta.get(key) or {}).get("value", ""))


def parse_commons(data: dict) -> list[Asset]:
    pages = (data.get("query") or {}).get("pages") or {}
    out = []
    for page in sorted(pages.values(), key=lambda p: p.get("index", 0)):
        infos = page.get("imageinfo") or []
        if not infos:
            continue
        info = infos[0]
        ext = info.get("extmetadata") or {}
        out.append(Asset(
            title=page.get("title", "").removeprefix("File:"),
            url=info.get("url", "").split("?utm_")[0],  # without the API's tracking query the file is served from cache
            credit=_meta(ext, "Artist") or _meta(ext, "Credit"),
            license=map_commons_license(_meta(ext, "LicenseShortName")),
            source_url=info.get("descriptionurl", ""),
            mime=info.get("mime", ""),
            extra={"width": info.get("width"), "height": info.get("height"),
                   "licenseShortName": _meta(ext, "LicenseShortName")},
        ))
    return out


def search_commons(query: str, limit: int = 20, client: httpx.Client | None = None) -> list[Asset]:
    params = {
        "action": "query", "format": "json", "generator": "search", "gsrnamespace": 6,
        "gsrsearch": query, "gsrlimit": limit, "prop": "imageinfo",
        "iiprop": "url|extmetadata|mime|size", "iiextmetadatafilter": "Artist|Credit|LicenseShortName",
    }
    return parse_commons(_get_json(COMMONS_API, params, client))


def commons_file(title: str, client: httpx.Client | None = None) -> Asset:
    """One Commons file by its exact title (with or without the "File:" prefix), with its licence and credit."""
    params = {
        "action": "query", "format": "json", "titles": "File:" + title.removeprefix("File:"), "prop": "imageinfo",
        "iiprop": "url|extmetadata|mime|size", "iiextmetadatafilter": "Artist|Credit|LicenseShortName",
    }
    found = parse_commons(_get_json(COMMONS_API, params, client))
    if not found:
        raise FileNotFoundError(f"no such file on Wikimedia Commons: {title}")
    return found[0]


def parse_archive(data: dict) -> list[Asset]:
    out = []
    for doc in (data.get("response") or {}).get("docs", []):
        ident = doc.get("identifier")
        if not ident:
            continue
        creator = doc.get("creator", "")
        if isinstance(creator, list):
            creator = ", ".join(creator)
        out.append(Asset(
            title=str(doc.get("title", ident)),
            credit=str(creator).strip(),
            license=map_archive_license(str(doc.get("licenseurl", ""))),
            source_url=f"https://archive.org/details/{ident}",
            extra={"identifier": ident, "mediatype": doc.get("mediatype", "")},
        ))
    return out


def search_archive(query: str, limit: int = 20, client: httpx.Client | None = None) -> list[Asset]:
    params = {
        "q": f"({query}) AND licenseurl:*", "fl[]": ["identifier", "title", "creator", "licenseurl", "mediatype"],
        "rows": limit, "output": "json",
    }
    return parse_archive(_get_json(ARCHIVE_SEARCH, params, client))


def archive_files(identifier: str, client: httpx.Client | None = None) -> list[str]:
    """Download URLs of the files in an Internet Archive item."""
    data = _get_json(f"https://archive.org/metadata/{identifier}", {}, client)
    return [f"https://archive.org/download/{identifier}/{f['name']}" for f in data.get("files", []) if "name" in f]


def _get_json(url: str, params: dict, client: httpx.Client | None) -> dict:
    own = client is None
    client = client or httpx.Client(timeout=20, headers={"User-Agent": USER_AGENT})
    try:
        resp = client.get(url, params=params)
        resp.raise_for_status()
        return resp.json()
    finally:
        if own:
            client.close()


def download(asset: Asset, dest_dir: Path, client: httpx.Client | None = None) -> Asset:
    """Fetch asset.url into dest_dir and set asset.path."""
    own = client is None
    client = client or httpx.Client(timeout=60, headers={"User-Agent": USER_AGENT}, follow_redirects=True)
    try:
        name = re.sub(r"[^A-Za-z0-9._-]+", "_", urlsplit(asset.url).path.rsplit("/", 1)[-1]) or "asset"
        dest = Path(dest_dir) / name
        if dest.is_file() and dest.stat().st_size > 0:  # already fetched: do not ask the host again
            asset.path = str(dest)
            return asset
        for attempt in range(4):
            resp = client.get(asset.url)
            if resp.status_code != 429 or attempt == 3:
                break
            wait = resp.headers.get("retry-after", "")
            time.sleep(min(int(wait) if wait.isdigit() else 10 * (attempt + 1), 60))  # polite: the host said slow down
        resp.raise_for_status()
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(resp.content)
        asset.path = str(dest)
        return asset
    finally:
        if own:
            client.close()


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
