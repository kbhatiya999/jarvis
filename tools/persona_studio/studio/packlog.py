"""Writing into a persona pack, on the record (plan 102/1.1, 1.3). An asset about to be replaced with different bytes is
first copied to work/backup/<persona>/, and both the asset and persona.json go into the file ledger."""
from __future__ import annotations

import shutil
import time
from pathlib import Path

from core import pack
from studio import paths
from studio.filelog import FileLog


def add_asset(log: FileLog, root: Path, kind: str, filename: str, data: bytes, record: dict) -> dict:
    """pack.add_asset, keeping what it would overwrite and writing both files to the ledger."""
    target = root / "assets" / kind / filename
    existed = target.is_file()
    if existed and target.read_bytes() != data:
        keep = paths.WORK_DIR / "backup" / root.name / f"{time.strftime('%Y%m%d-%H%M%S')}-{time.time_ns() % 10**9:09d}-{filename}"
        keep.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(target, keep)
        log("copy", target, "kept before replacing", dest=keep)
    out = pack.add_asset(root, kind, filename, data, record)
    log("update" if existed else "create", target, f"pack {kind}")
    log("update", root / "persona.json", "asset registered")
    return out
