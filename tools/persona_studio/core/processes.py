"""The processes the Studio started (plan 102/1.7): find them, even orphaned, and stop them.

Every Studio puts PERSONA_STUDIO_OWNER=<its pid> in its environment, so whatever it starts inherits the mark,
and keeps it after the parent dies or after it moves to its own session.

    python -m core.processes     stop every Studio process of this checkout
"""
from __future__ import annotations

import os
import re
import signal
import subprocess
import sys
import time
from dataclasses import dataclass
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
MARK = "PERSONA_STUDIO_OWNER"
_MARKED = re.compile(rf"(?:^|\s){MARK}=(\d+)(?=\s|$)")


@dataclass(frozen=True)
class Proc:
    pid: int
    ppid: int
    cpu: float
    ram_mb: float
    age: str
    command: str
    state: str  # "studio" (this one), "child", "other studio", "orphan"


def _ps(*args: str) -> list[str]:
    return subprocess.run(["ps", *args], capture_output=True, text=True, check=True).stdout.splitlines()


def _rows() -> list[tuple[int, int, float, float, str, str]]:
    out = []
    for line in _ps("-axww", "-o", "pid=,ppid=,%cpu=,rss=,etime=,command="):
        parts = line.split(None, 5)
        if len(parts) == 6:
            out.append((int(parts[0]), int(parts[1]), float(parts[2]), int(parts[3]) / 1024, parts[4], parts[5]))
    return out


def _marks() -> dict[int, int]:
    """{pid: owner pid} for every process carrying the mark. Nothing else of any environment is kept."""
    out = {}
    for line in _ps("-axEww", "-o", "pid=,command="):
        head, _, rest = line.strip().partition(" ")
        found = _MARKED.search(rest)
        if found:
            out[int(head)] = int(found.group(1))
    return out


def _is_app(command: str) -> bool:
    """A Studio server of this checkout, marked or not (one started before the mark existed)."""
    return command.startswith(f"{HERE}/.venv/") and command.endswith(" app.py")


def scan(me: int | None = None, rows=None, marks=None) -> list[Proc]:
    """The Studio's processes, seen from the process `me` (None: from outside any Studio)."""
    rows = _rows() if rows is None else rows
    marks = _marks() if marks is None else marks
    alive = {r[0] for r in rows}
    owners = {r[0]: marks[r[0]] for r in rows if r[0] in marks}
    for pid, *_, command in rows:
        if _is_app(command):
            owners[pid] = pid
    if me is not None and me in alive:
        owners[me] = me
    grew = True
    while grew:  # descendants of a known process (macOS hides the environment of its own system binaries)
        grew = False
        for pid, ppid, *_ in rows:
            if pid not in owners and ppid in owners:
                owners[pid], grew = owners[ppid], True
    found = []
    for pid, ppid, cpu, ram, age, command in rows:
        if pid not in owners or pid == os.getpid() != me or command.startswith("ps -ax"):  # not the scan itself
            continue
        owner = owners[pid]
        if pid == me:
            state = "studio"
        elif owner == me:
            state = "child"
        elif owner in alive:
            state = "other studio"
        else:
            state = "orphan"
        found.append(Proc(pid, ppid, cpu, round(ram, 1), age, command, state))
    return sorted(found, key=lambda p: -p.ram_mb)


def stop(pids: list[int], me: int | None = None, wait: float = 5.0) -> list[int]:
    """End these, only if they are still Studio processes and never `me`: SIGTERM, then SIGKILL. Returns the ones signalled."""
    targets = [p.pid for p in scan(me) if p.pid in set(pids) and p.pid not in (me, os.getpid())]
    for sig in (signal.SIGTERM, signal.SIGKILL):
        left = []
        for pid in targets:
            try:
                os.waitpid(pid, os.WNOHANG)  # reap our own child so it does not count as alive
            except ChildProcessError:
                pass
            try:
                os.kill(pid, sig)
                left.append(pid)
            except ProcessLookupError:
                pass
        deadline = time.time() + wait
        while left and time.time() < deadline:
            time.sleep(0.2)
            alive = {p.pid for p in scan(me)}
            left = [pid for pid in left if pid in alive]
        if not left:
            break
    return targets


def gpu() -> str:
    """The whole machine's GPU load. macOS gives no per-process figure without root."""
    try:
        text = subprocess.run(["ioreg", "-r", "-d", "1", "-c", "IOAccelerator"], capture_output=True, text=True).stdout
    except OSError:
        return "GPU: not available"
    used = re.search(r'"Device Utilization %"=(\d+)', text)
    memory = re.search(r'"In use system memory"=(\d+)', text)
    if not used:
        return "GPU: not available"
    extra = f", {int(memory.group(1)) / 2**30:.1f} GB in use" if memory else ""
    return f"GPU (whole machine): {used.group(1)}%{extra}"


if __name__ == "__main__":
    ended = stop([p.pid for p in scan()])
    print(f"Stopped {len(ended)} Studio process(es)" + (": " + ", ".join(map(str, ended)) if ended else ""), file=sys.stderr)
