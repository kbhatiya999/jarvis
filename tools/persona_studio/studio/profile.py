"""Studio profile switch and output redaction (plans 146/1.2, 146/1.3).

STUDIO_PROFILE=beta runs the restricted beta profile (only features marked beta="show" are built);
anything else runs the default owner profile.
"""
from __future__ import annotations

import os
import re
from pathlib import Path

STUDIO_ROOT = Path(__file__).resolve().parents[1]
REPO_ROOT = STUDIO_ROOT.parents[1]

_WORK_MODELS_RE = re.compile(r"[^\s'\"`()\[\]{}<>,;:]*work/distill/models(?:/[^\s'\"`()\[\]{}<>,;:]*)?")
_MODELS_SEGMENT_RE = re.compile(r"(?<![A-Za-z0-9_])(models/)([^\s'\"`()\[\]{}<>,;:]+)")


def _path_candidates() -> list[tuple[str, str]]:
    """Absolute path replacements, ordered longest first so more specific prefixes match first."""
    pairs: list[tuple[str, str]] = []
    for path, token in ((STUDIO_ROOT, "<studio>"), (REPO_ROOT, "<repo>"), (Path.home(), "~")):
        for variant in (str(path.resolve()), str(path)):
            if variant and variant != "/" and (variant, token) not in pairs:
                pairs.append((variant, token))
    pairs.sort(key=lambda item: len(item[0]), reverse=True)
    return pairs


def profile() -> str:
    return "beta" if os.environ.get("STUDIO_PROFILE") == "beta" else "owner"


def is_beta() -> bool:
    return profile() == "beta"


def redact(text):
    """Replace local paths and model folder segments in a string; leave non-strings untouched (146/1.3)."""
    if not isinstance(text, str):
        return text
    out = _WORK_MODELS_RE.sub("<hidden>", text)
    for raw, token in _path_candidates():
        if raw in out:
            out = out.replace(raw, token)
    out = _MODELS_SEGMENT_RE.sub(r"\1<hidden>", out)
    return out


def redact_any(value):
    """Recursively redact strings inside dict, list, or tuple values; leave other types untouched (146/1.3)."""
    if isinstance(value, str):
        return redact(value)
    if isinstance(value, list):
        return [redact_any(v) for v in value]
    if isinstance(value, tuple):
        return tuple(redact_any(v) for v in value)
    if isinstance(value, dict):
        return {k: redact_any(v) for k, v in value.items()}
    return value
