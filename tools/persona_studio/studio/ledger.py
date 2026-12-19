"""The studio's file ledger (plan 99/1.1): every file the studio creates, updates, moves or deletes is written down here,
with the full path, so nothing the studio does to the disk is hidden. Features call `record` next to the file operation
and the UI shows `tail`. The ledger is a JSON-lines file under the git-ignored work folder."""
from __future__ import annotations

import html
import json
import time
from pathlib import Path
from typing import Literal

from studio import paths

Action = Literal["create", "update", "delete", "move", "copy"]
ACTIONS = ("create", "update", "delete", "move", "copy")


def ledger_path() -> Path:
    return paths.WORK_DIR / "ledger.jsonl"


def record(action: Action, path: str | Path, *, feature: str, note: str = "", dest: str | Path | None = None) -> dict:
    """Append one entry. `path` is the file acted on (absolute path is stored); `dest` is the target of a move or copy."""
    if action not in ACTIONS:
        raise ValueError(f"unknown ledger action {action!r}")
    p = Path(path).resolve()
    size = p.stat().st_size if p.is_file() else None
    entry = {"at": time.strftime("%Y-%m-%d %H:%M:%S"), "action": action, "path": str(p), "bytes": size,
             "feature": feature, "note": note}
    if dest is not None:
        entry["dest"] = str(Path(dest).resolve())
    lp = ledger_path()
    lp.parent.mkdir(parents=True, exist_ok=True)
    with lp.open("a", encoding="utf-8") as fh:
        fh.write(json.dumps(entry) + "\n")
    return entry


def tail(n: int = 200, *, feature: str | None = None) -> list[dict]:
    """The last n entries, newest first, optionally only one feature's."""
    lp = ledger_path()
    if not lp.is_file():
        return []
    out = []
    for line in lp.read_text(encoding="utf-8").splitlines():
        try:
            e = json.loads(line)
        except ValueError:
            continue
        if feature is None or e.get("feature") == feature:
            out.append(e)
    return list(reversed(out[-n:]))


def rows(n: int = 200, *, feature: str | None = None) -> list[list]:
    """The same entries as table rows for a Gradio dataframe."""
    return [[e["at"], e["action"], e["path"], e.get("bytes"), e["feature"], e.get("note", ""), e.get("dest", "")] for e in tail(n, feature=feature)]


HEADERS = ["when", "action", "path", "bytes", "feature", "why", "to"]


def recent_html(n: int = 12) -> str:
    """The narrow side pane: one short block per change, the file name first, its folder under it, the full path on hover."""
    home = str(Path.home())
    items = []
    for e in tail(n):
        path = Path(e["path"])
        folder = str(path.parent).replace(home, "~", 1)
        if len(folder) > 44:
            folder = "…" + folder[-43:]
        items.append(f'<div title="{html.escape(e["path"])}" style="padding:6px 0;border-bottom:1px solid #8883">'
                     f'<div style="font-size:13px;overflow-wrap:anywhere"><b>{html.escape(path.name)}</b></div>'
                     f'<div style="font-size:11px;opacity:.65;overflow-wrap:anywhere">{html.escape(e["at"][11:])} · {html.escape(e["action"])} · {html.escape(folder)}</div></div>')
    return "".join(items) or '<div style="opacity:.65">Nothing yet.</div>'
