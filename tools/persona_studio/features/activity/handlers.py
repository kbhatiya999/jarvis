"""Activity tab handlers: where the studio keeps things (plan 99/1.1)."""
from __future__ import annotations

import os
from pathlib import Path

from core.engine import human_size
from studio import paths

PLACES_HEADERS = ["what", "full path", "exists", "files", "total size"]


def folder_row(what: str, path: Path, skip: tuple[str, ...] = ()) -> list:
    """[what, path, exists, files, size]. Links are followed to their real file and counted once; folders named in
    `skip` are left out (they have their own row)."""
    if path.is_dir():
        real: dict[Path, int] = {}
        for here, dirs, names in os.walk(path):
            dirs[:] = [d for d in dirs if d not in skip]
            for n in names:
                try:
                    r = (Path(here) / n).resolve()
                    if r.is_file():
                        real[r] = r.stat().st_size
                except OSError:
                    continue
        return [what, str(path), "yes", len(real), human_size(sum(real.values()))]
    if path.is_file():
        return [what, str(path), "yes", 1, human_size(path.stat().st_size)]
    return [what, str(path), "no", 0, human_size(0)]


def where_things_live() -> list[list]:
    """Every folder the studio reads or writes, read from studio.paths at call time."""
    places = [("personas (bundled and local packs)", paths.PERSONAS), ("work: everything the studio produces (without the voice environment and model cache, listed below)", paths.WORK_DIR),
              ("fit and loop results", paths.FIT_WORK), ("scratch for Sources and Media (system temp)", paths.WORK),
              ("voice lab (without the voice environment and model cache)", paths.VOICE_DIR),
              ("voice: the python environment (.venv)", paths.VOICE_DIR / ".venv"), ("voice: references", paths.VOICE_REF),
              ("voice: active references list", paths.VOICE_ACTIVE), ("voice: saved engine settings", paths.VOICE_ENGINE),
              ("voice: model cache (HF_HOME)", paths.VOICE_HF), ("voice: rendered lines", paths.VOICE_OUT),
              ("voice: synthetic dataset", paths.VOICE_DATASET), ("voice: your recordings", paths.VOICE_RECORDINGS),
              ("voice: trials", paths.VOICE_TRIALS), ("voice: the corpus (in the repo)", paths.VOICE_CORPUS)]
    skip = (".venv", "hf")
    return [folder_row(what, p, skip if p in (paths.WORK_DIR, paths.VOICE_DIR) else ()) for what, p in places]
