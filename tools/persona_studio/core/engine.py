"""The Engine lab's facts (plan 99/1.3): cached models and sizes, which mlx-audio models can clone from a reference,
their generate() settings read from the source (nothing imported), Hugging Face public metadata and the download command."""
from __future__ import annotations

import ast
import json
from collections.abc import Callable
from pathlib import Path

from core import voice

CANDIDATES = [
    ("mlx-community/chatterbox-fp16", "chatterbox"),
    ("mlx-community/Qwen3-TTS-12Hz-0.6B-Base-bf16", "qwen3_tts"),
]
Fetch = Callable[[str], dict]
FALLBACK_DEFAULTS = {"exaggeration": 0.1, "cfg_weight": 0.5, "temperature": 0.8, "speed": 1.0}


def human_size(n: float | None) -> str:
    if n is None:
        return "unknown"
    for unit in ("B", "KB", "MB", "GB"):
        if n < 1024 or unit == "GB":
            return f"{n:.0f} {unit}" if unit == "B" else f"{n:.2f} {unit}"
        n /= 1024
    return f"{n:.2f} GB"


def folder_size(path: Path) -> int:
    """Total bytes of the real files behind path. A Hugging Face cache links snapshot files to blobs (which may be links
    again), so each file is followed to its real target and counted once."""
    if not path.is_dir():
        return 0
    seen: dict[Path, int] = {}
    for p in path.rglob("*"):
        try:
            real = p.resolve()
            if real.is_file():
                seen[real] = real.stat().st_size
        except OSError:
            continue
    return sum(seen.values())


def scan_cache(hf_home: Path) -> list[dict]:
    """Each cached model under HF_HOME/hub: id, folder, size in bytes."""
    hub = hf_home / "hub"
    out = []
    if hub.is_dir():
        for d in sorted(hub.glob("models--*")):
            out.append({"id": d.name[len("models--"):].replace("--", "/", 1), "folder": str(d), "bytes": folder_size(d)})
    return out


def models_root(py: Path) -> Path | None:
    """mlx_audio/tts/models inside the voice environment that `py` belongs to."""
    for cand in sorted((py.parent.parent / "lib").glob("python*/site-packages/mlx_audio/tts/models")):
        return cand
    return None


def _default_of(node: ast.expr | None):
    try:
        return ast.literal_eval(node) if node is not None else None
    except ValueError:
        return None


def parse_generate(source: str) -> dict | None:
    """First `def generate(...)` in the source: {params: {name: default}, ref_audio, ref_text, multi_ref, kwargs}."""
    try:
        tree = ast.parse(source)
    except SyntaxError:
        return None
    for node in ast.walk(tree):
        if isinstance(node, ast.FunctionDef) and node.name == "generate":
            args = node.args
            names = [a.arg for a in args.args + args.kwonlyargs]
            defaults = [None] * (len(args.args) - len(args.defaults)) + list(args.defaults) + list(args.kw_defaults)
            ann = {a.arg: (ast.unparse(a.annotation) if a.annotation else "") for a in args.args + args.kwonlyargs}
            params = {n: _default_of(d) for n, d in zip(names, defaults) if n != "self"}
            ra = ann.get("ref_audio", "")
            return {"params": params, "ref_audio": "ref_audio" in names or "audio_prompt" in names,
                    "ref_text": "ref_text" in names, "multi_ref": "list" in ra.lower(), "kwargs": args.kwarg is not None}
    return None


def scan_models(root: Path | None) -> dict[str, dict]:
    """model type -> parse_generate() of its generate method, for every folder that has one. Nothing is imported."""
    found: dict[str, dict] = {}
    if root is None or not root.is_dir():
        return found
    for d in sorted(p for p in root.iterdir() if p.is_dir() and not p.name.startswith("_")):
        for f in sorted(d.glob("*.py")):
            info = parse_generate(f.read_text(encoding="utf-8", errors="replace"))
            if info:
                info["file"] = str(f)
                found[d.name] = info
                break
    return found


def settings_defaults(info: dict | None) -> dict[str, float]:
    """The model's own defaults for the settings the studio exposes (read from its generate signature)."""
    out = dict(FALLBACK_DEFAULTS)
    for key, value in ((info or {}).get("params") or {}).items():
        if key in out and isinstance(value, (int, float)):
            out[key] = float(value)
    return out


def http_fetch(url: str) -> dict:
    """HTTP GET of public metadata only (no token, no cookies)."""
    import httpx
    resp = httpx.get(url, timeout=20.0, follow_redirects=True)
    resp.raise_for_status()
    return resp.json()


def hf_metadata(repo: str, fetch: Fetch | None = None) -> dict:
    """Licence, file list and total size of a public model from the Hugging Face API (`?blobs=true` adds file sizes)."""
    data = (fetch or http_fetch)(f"https://huggingface.co/api/models/{repo}?blobs=true")
    files = [(s.get("rfilename", "?"), s.get("size")) for s in data.get("siblings", [])]
    card = data.get("cardData") or {}
    licence = card.get("license") or next((t.split(":", 1)[1] for t in data.get("tags", []) if t.startswith("license:")), "unknown")
    sizes = [s for _, s in files if isinstance(s, int)]
    return {"repo": repo, "license": licence, "files": files, "total_bytes": sum(sizes) if sizes else None,
            "gated": bool(data.get("gated")), "url": f"https://huggingface.co/api/models/{repo}?blobs=true"}


def describe_download(meta: dict) -> str:
    lines = [f"Model: {meta['repo']}", f"Licence: {meta['license']}" + ("  (gated: needs a login, the studio will not do that)" if meta["gated"] else ""),
             f"Total: {human_size(meta['total_bytes'])}", f"Files ({len(meta['files'])}):"]
    lines += [f"  {name}  {human_size(size) if isinstance(size, int) else '?'}" for name, size in meta["files"]]
    return "\n".join(lines)


DOWNLOAD_CODE = "import sys; from huggingface_hub import snapshot_download; print(snapshot_download(repo_id=sys.argv[1]))"


def download_command(repo: str) -> tuple[list[str], dict[str, str]]:
    return [str(voice.voice_python()), "-c", DOWNLOAD_CODE, repo], {"HF_HOME": str(voice.hf_home())}


def cache_folder(repo: str) -> Path:
    return voice.hf_home() / "hub" / ("models--" + repo.replace("/", "--"))


def model_type(repo: str) -> str | None:
    """The mlx-audio model type of a repo: from its cached config.json, else from its name."""
    for cfg in sorted(cache_folder(repo).glob("snapshots/*/config.json")):
        try:
            mt = json.loads(cfg.read_text(encoding="utf-8")).get("model_type")
        except ValueError:
            mt = None
        if mt:
            return str(mt).replace("-", "_")
    low = repo.lower()
    for needle, mt in (("chatterbox-turbo", "chatterbox_turbo"), ("chatterbox", "chatterbox"), ("qwen3-tts", "qwen3_tts")):
        if needle in low:
            return mt
    return None
