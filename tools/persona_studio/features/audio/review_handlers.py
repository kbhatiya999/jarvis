"""Pure handlers for the Audio -> Review page (plan 111/1.47).

Reads sample clips and writes owner ratings/approvals under tools/persona_studio/work/ratings/<round_id>/
using atomic writes (.part then os.replace). No Gradio imports. Never mentions voice-converter model files.
"""
from __future__ import annotations

import json
import os
import re
import threading
import time
from pathlib import Path

from features.audio import paths as ap

VERDICT_USABLE = "usable"
VERDICT_GARBAGE = "garbage"
VERDICT_LABELS: dict[str, str] = {VERDICT_USABLE: "Usable", VERDICT_GARBAGE: "Garbage"}
VERDICT_CHOICES: list[str] = ["Usable", "Garbage"]
REASON_CHOICES: list[str] = ["buzz", "unclear word", "choppy", "too fast", "clipped", "other"]
TYPE_ORDER: list[str] = ["short", "question", "names_times", "long"]
GARBAGE_WARN_SHARE = 0.25
DEFAULT_CLARITY = 5
_SAFE_ROUND_ID = re.compile(r"^[a-z0-9][a-z0-9_-]{0,60}$")
RATER_PATTERN = re.compile(r"^[a-z0-9]{2,20}$")
_LISTENER_FILE_RE = re.compile(r"^ratings_([a-z0-9]{2,20})\.jsonl$")
_LOCKS_GUARD = threading.Lock()
_FILE_LOCKS: dict[Path, threading.Lock] = {}


def _path_lock(path: Path) -> threading.Lock:
    """Per-path lock guarding read-append-replace updates to ratings files (146/1.3)."""
    key = path.resolve()
    with _LOCKS_GUARD:
        lock = _FILE_LOCKS.get(key)
        if lock is None:
            lock = threading.Lock()
            _FILE_LOCKS[key] = lock
        return lock


def normalize_rater(name: str | None) -> str | None:
    """Lowercase and validate a beta listener name against ^[a-z0-9]{2,20}$ (146/1.3)."""
    clean = str(name or "").strip().lower()
    return clean if RATER_PATTERN.fullmatch(clean) else None


def ratings_file(round_id: str | None, rater: str | None = None, base: Path | None = None) -> Path | None:
    """Return ratings.jsonl for owner (rater=None) or ratings_<name>.jsonl for a validated listener."""
    d = _round_dir(round_id, base)
    if d is None:
        return None
    if rater is None:
        return d / "ratings.jsonl"
    norm = normalize_rater(rater)
    if norm is None:
        return None
    return d / f"ratings_{norm}.jsonl"


def ratings_root(base: Path | None = None) -> Path:
    return base if base is not None else ap.RATINGS_DIR


def _round_dir(round_id: str | None, base: Path | None = None) -> Path | None:
    rid = str(round_id or "").strip().lower()
    return (ratings_root(base) / rid) if _SAFE_ROUND_ID.fullmatch(rid) else None


def _atomic_write_text(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_name(path.name + ".part")
    part.write_text(text, encoding="utf-8")
    os.replace(part, path)


def _atomic_write_json(path: Path, payload: dict) -> None:
    _atomic_write_text(path, json.dumps(payload, indent=2) + "\n")


def _read_json(path: Path) -> object | None:
    if not path.is_file():
        return None
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None


def _round_sort_key(rid: str) -> tuple[int, int, str]:
    m = re.fullmatch(r"round-(\d+)", rid)
    return (0, -int(m.group(1)), rid) if m else (1, 0, rid)


def _now_iso() -> str:
    return time.strftime("%Y-%m-%d %H:%M:%S", time.localtime())


def normalize_verdict(verdict: str | None) -> str:
    return VERDICT_GARBAGE if str(verdict or "").strip().lower() == VERDICT_GARBAGE else VERDICT_USABLE


def verdict_label(verdict: str | None) -> str:
    return VERDICT_LABELS[normalize_verdict(verdict)]


def normalize_clarity(clarity: int | float | str | None) -> int:
    try:
        val = int(round(float(clarity))) if clarity not in (None, "") else DEFAULT_CLARITY
    except (TypeError, ValueError):
        val = DEFAULT_CLARITY
    return max(0, min(10, val))


def normalize_reasons(reasons: list[str] | tuple[str, ...] | None) -> list[str]:
    allowed = set(REASON_CHOICES)
    out: list[str] = []
    for item in reasons or ():
        clean = str(item or "").strip().lower()
        if clean in allowed and clean not in out:
            out.append(clean)
    return out


def list_review_rounds(base: Path | None = None) -> list[str]:
    """Every round id that has work/ratings/<id>/clips.json, newest first."""
    root = ratings_root(base)
    if not root.is_dir():
        return []
    found: list[str] = []
    try:
        for entry in root.iterdir():
            if entry.is_dir() and _SAFE_ROUND_ID.fullmatch(entry.name.lower()) and (entry / "clips.json").is_file():
                found.append(entry.name)
    except OSError:
        return []
    return sorted(found, key=lambda name: _round_sort_key(name.lower()))


def default_review_round(base: Path | None = None) -> str | None:
    rounds = list_review_rounds(base)
    return rounds[0] if rounds else None


def load_clips(round_id: str | None, base: Path | None = None) -> list[dict]:
    d = _round_dir(round_id, base)
    raw = _read_json(d / "clips.json") if d is not None else None
    if not isinstance(raw, list):
        return []
    clips: list[dict] = []
    for item in raw:
        if not isinstance(item, dict):
            continue
        cid, filename = str(item.get("id") or "").strip(), str(item.get("file") or "").strip()
        if cid and filename:
            clips.append({
                "id": cid,
                "file": filename,
                "type": str(item.get("type") or "other").strip() or "other",
                "text": str(item.get("text") or ""),
            })
    return clips


def clip_audio_path(round_id: str | None, clip: dict | None, base: Path | None = None) -> str | None:
    d = _round_dir(round_id, base) if clip else None
    filename = str(clip.get("file") or "").strip() if clip else ""
    if d is None or not filename:
        return None
    clips_dir = (d / "clips").resolve()
    target = (clips_dir / filename).resolve()
    try:
        target.relative_to(clips_dir)
    except ValueError:
        return None
    return str(target) if target.is_file() else None


def _read_ratings_path(p: Path | None) -> dict[str, dict]:
    """Read a JSONL ratings file; the last row per clip id wins."""
    if p is None or not p.is_file():
        return {}
    try:
        text = p.read_text(encoding="utf-8")
    except OSError:
        return {}
    ratings: dict[str, dict] = {}
    for line in text.splitlines():
        line = line.strip()
        if not line:
            continue
        try:
            row = json.loads(line)
        except ValueError:
            continue
        if not isinstance(row, dict):
            continue
        cid = str(row.get("id") or "").strip()
        if cid:
            entry = {
                "id": cid,
                "clarity": normalize_clarity(row.get("clarity")),
                "verdict": normalize_verdict(row.get("verdict")),
                "reasons": normalize_reasons(row.get("reasons")),
                "note": " ".join(str(row.get("note") or "").split()),
                "saved_at": str(row.get("saved_at") or ""),
            }
            if row.get("rater"):
                entry["rater"] = str(row["rater"])
            ratings[cid] = entry
    return ratings


def load_ratings(round_id: str | None, base: Path | None = None, rater: str | None = None) -> dict[str, dict]:
    """Read ratings.jsonl (owner) or ratings_<rater>.jsonl (beta listener); last row per clip id wins."""
    return _read_ratings_path(ratings_file(round_id, rater=rater, base=base))


def save_rating(
    round_id: str | None,
    clip_id: str,
    clarity: int | float | str | None,
    verdict: str | None,
    reasons: list[str] | tuple[str, ...] | None,
    note: str | None,
    base: Path | None = None,
    rater: str | None = None,
) -> dict:
    """Append one rating row atomically (.part then os.replace) under a per-path lock (146/1.3)."""
    p = ratings_file(round_id, rater=rater, base=base)
    cid = str(clip_id or "").strip()
    if p is None:
        raise ValueError("Invalid round id or listener name.")
    if not cid:
        raise ValueError("Missing clip id.")
    row: dict = {
        "id": cid,
        "clarity": normalize_clarity(clarity),
        "verdict": normalize_verdict(verdict),
        "reasons": normalize_reasons(reasons),
        "note": " ".join(str(note or "").split()),
        "saved_at": _now_iso(),
    }
    if rater is not None:
        row["rater"] = normalize_rater(rater)
    line = json.dumps(row, ensure_ascii=True) + "\n"
    with _path_lock(p):
        try:
            existing = p.read_text(encoding="utf-8") if p.is_file() else ""
        except OSError:
            existing = ""
        if existing and not existing.endswith("\n"):
            existing += "\n"
        _atomic_write_text(p, existing + line)
    return row


def load_listener_summaries(round_id: str | None, base: Path | None = None) -> list[dict]:
    """Read all ratings_<name>.jsonl files for a round (owner view, 146/1.3)."""
    d = _round_dir(round_id, base)
    if d is None or not d.is_dir():
        return []
    out: list[dict] = []
    try:
        entries = sorted(d.iterdir(), key=lambda item: item.name)
    except OSError:
        return []
    for entry in entries:
        if not entry.is_file():
            continue
        m = _LISTENER_FILE_RE.fullmatch(entry.name)
        if not m:
            continue
        name = m.group(1)
        data = _read_ratings_path(entry)
        garbage = sum(1 for r in data.values() if r.get("verdict") == VERDICT_GARBAGE)
        out.append({"name": name, "rated": len(data), "garbage": garbage})
    return out


def listeners_markdown(round_id: str | None, base: Path | None = None) -> str:
    """Small owner-only table showing each listener's rated and garbage counts (146/1.3)."""
    items = load_listener_summaries(round_id, base)
    lines = ["#### Listeners", ""]
    if not items:
        lines.append("No listener ratings yet.")
        return "\n".join(lines)
    lines.extend([
        "| Listener | Rated | Garbage |",
        "| --- | ---: | ---: |",
    ])
    for item in items:
        lines.append(f"| {item['name']} | {item['rated']} | {item['garbage']} |")
    return "\n".join(lines)


def format_earlier_rating(rating: dict | None) -> str:
    if not rating:
        return "Not rated yet."
    parts = [f"Earlier rating: **{rating['clarity']}/10**", verdict_label(rating.get("verdict"))]
    if rating.get("reasons"):
        parts.append(", ".join(rating["reasons"]))
    if rating.get("note"):
        parts.append(f"Note: {rating['note']}")
    if rating.get("saved_at"):
        parts.append(f"({rating['saved_at']})")
    return " - ".join(parts)


def compute_summary(clips: list[dict], ratings: dict[str, dict]) -> dict:
    buckets: dict[str, list[dict]] = {}
    unrated_ids: list[str] = []
    garbage_ids: list[str] = []
    for clip in clips:
        buckets.setdefault(clip.get("type") or "other", []).append(clip)
        cid = clip["id"]
        r = ratings.get(cid)
        if r is None:
            unrated_ids.append(cid)
        elif r.get("verdict") == VERDICT_GARBAGE:
            garbage_ids.append(cid)
    ordered_types = [t for t in TYPE_ORDER if t in buckets] + [t for t in buckets if t not in TYPE_ORDER]
    rows: list[dict] = []
    for t in ordered_types:
        group = buckets[t]
        rated_rows = [ratings[c["id"]] for c in group if c["id"] in ratings]
        usable = sum(1 for r in rated_rows if r["verdict"] == VERDICT_USABLE)
        garbage = sum(1 for r in rated_rows if r["verdict"] == VERDICT_GARBAGE)
        n_rated = len(rated_rows)
        share = (garbage / n_rated) if n_rated else 0.0
        rows.append({
            "type": t,
            "clips": len(group),
            "rated": n_rated,
            "usable": usable,
            "garbage": garbage,
            "mean_clarity": (sum(r["clarity"] for r in rated_rows) / n_rated) if n_rated else None,
            "garbage_share": share,
            "warn": n_rated > 0 and share > GARBAGE_WARN_SHARE,
        })
    return {
        "rows": rows,
        "total_clips": len(clips),
        "total_rated": len(clips) - len(unrated_ids),
        "unrated_ids": unrated_ids,
        "garbage_ids": garbage_ids,
    }


def summary_markdown(
    round_id: str | None,
    clips: list[dict] | None = None,
    ratings: dict[str, dict] | None = None,
    base: Path | None = None,
    *,
    include_listeners: bool = False,
) -> str:
    if not round_id:
        return "No review rounds found yet."
    clip_list = load_clips(round_id, base) if clips is None else clips
    if not clip_list:
        return f"No clips found for `{round_id}`."
    s = compute_summary(clip_list, load_ratings(round_id, base) if ratings is None else ratings)
    lines = [
        "| Type | Clips | Rated | Usable | Garbage | Mean clarity | Garbage share |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: |",
    ]
    warnings: list[str] = []
    for row in s["rows"]:
        mean_txt = f"{row['mean_clarity']:.1f}" if row["mean_clarity"] is not None else "-"
        pct = row["garbage_share"] * 100.0
        share_txt = f"{pct:.0f}%" if row["rated"] else "-"
        lines.append(
            f"| {row['type']} | {row['clips']} | {row['rated']} | {row['usable']} "
            f"| {row['garbage']} | {mean_txt} | {share_txt} |"
        )
        if row["warn"]:
            warnings.append(f"Warning ({row['type']}): This type may not be ready ({pct:.0f}% garbage).")
    if warnings:
        lines.extend(["", *warnings])
    lines.append("")
    lines.append(
        ("Unrated clips: " + ", ".join(s["unrated_ids"]))
        if s["unrated_ids"]
        else f"All {s['total_clips']} clips rated."
    )
    if include_listeners:
        lines.extend(["", listeners_markdown(round_id, base)])
    return "\n".join(lines)


def load_approval(round_id: str | None, base: Path | None = None) -> dict | None:
    d = _round_dir(round_id, base)
    data = _read_json(d / "approved.json") if d is not None else None
    return data if isinstance(data, dict) else None


def is_approved(round_id: str | None, base: Path | None = None) -> bool:
    d = _round_dir(round_id, base)
    return d is not None and (d / "approved.json").is_file()


def approval_status_text(round_id: str | None, base: Path | None = None) -> str:
    if not round_id:
        return "Not approved (no round selected)."
    info = load_approval(round_id, base)
    if info is None:
        return "Not approved."
    drops = info.get("garbage_ids") or []
    when = str(info.get("approved_at") or "").strip()
    drop_txt = f"dropped: {', '.join(str(x) for x in drops)}" if drops else "dropped: none"
    return f"Approved ({when}) - {drop_txt}." if when else f"Approved - {drop_txt}."


def approve_round(round_id: str | None, base: Path | None = None) -> tuple[bool, str]:
    d = _round_dir(round_id, base)
    if d is None:
        return False, "Select a round first."
    clips = load_clips(round_id, base)
    if not clips:
        return False, f"No clips found for `{round_id}`."
    s = compute_summary(clips, load_ratings(round_id, base))
    if s["unrated_ids"]:
        return False, f"Rate every clip first. Unrated: {', '.join(s['unrated_ids'])}."
    garbage_ids = s["garbage_ids"]
    _atomic_write_json(d / "approved.json", {"approved_at": _now_iso(), "garbage_ids": garbage_ids})
    _atomic_write_text(d / "drops.txt", ("\n".join(garbage_ids) + "\n") if garbage_ids else "")
    if garbage_ids:
        return True, f"Approved `{round_id}`. Dropped {len(garbage_ids)} clip(s): {', '.join(garbage_ids)}."
    return True, f"Approved `{round_id}`. No clips dropped."


def withdraw_approval(round_id: str | None, base: Path | None = None) -> tuple[bool, str]:
    d = _round_dir(round_id, base)
    if d is None:
        return False, "Select a round first."
    p = d / "approved.json"
    if not p.is_file():
        return False, f"`{round_id}` is already not approved."
    try:
        p.unlink()
    except OSError as exc:
        return False, f"Could not remove approval: {exc}"
    return True, f"Approval withdrawn for `{round_id}`."
