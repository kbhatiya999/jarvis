"""A per-action file log: the callback core functions call (`on_file(action, path, note)`) writes to the ledger and
remembers the entry, so a handler can end with a plain result line naming every file it touched (plan 99/1.1)."""
from __future__ import annotations

from pathlib import Path

from studio import ledger

VERBS = {"create": "created", "update": "updated", "delete": "deleted", "move": "moved", "copy": "copied"}


class FileLog:
    def __init__(self, feature: str) -> None:
        self.feature = feature
        self.entries: list[dict] = []

    def __call__(self, action: str, path: str | Path, note: str = "", dest: str | Path | None = None) -> None:
        self.entries.append(ledger.record(action, path, feature=self.feature, note=note, dest=dest))  # type: ignore[arg-type]

    def lines(self) -> list[str]:
        out = []
        for e in self.entries:
            size = f" ({e['bytes']} bytes)" if e.get("bytes") is not None else ""
            to = f" -> {e['dest']}" if e.get("dest") else ""
            out.append(f"{VERBS.get(e['action'], e['action'])}: {e['path']}{to}{size}")
        return out

    def result(self, headline: str) -> str:
        """The plain-language result line: what happened, then one line per file with its full absolute path."""
        return "\n".join([headline, *self.lines()]) if self.entries else headline + "\n(no files were changed)"
