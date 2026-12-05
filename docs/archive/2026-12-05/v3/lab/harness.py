"""Dry-run harness: a local disposable Neo4j, a clocked runner, soft assertions tagged by gap, fork counting.

Adapted from the earlier D'.1 regression harness (scripts/ontology-regression/harness.py on branch
claude/awesome-lamport-499cc6). It refuses to talk to anything but a local bolt:// address.
"""
from __future__ import annotations

import datetime as dt
import sys
import time
import urllib.parse
from contextlib import contextmanager

import neo4j
from neo4j import GraphDatabase

# Asia/Kolkata has no DST, so a fixed offset is exact (the driver dislikes zoneinfo objects).
TZ = dt.timezone(dt.timedelta(hours=5, minutes=30), "IST")


def D(text: str) -> dt.datetime:
    """'2026-12-04 18:00' -> aware datetime in kb's timezone."""
    return dt.datetime.strptime(text, "%Y-%m-%d %H:%M").replace(tzinfo=TZ)


def T(text: str) -> dt.time:
    return dt.datetime.strptime(text, "%H:%M").time()


def native(v):
    if isinstance(v, (neo4j.time.DateTime, neo4j.time.Date, neo4j.time.Time)):
        return v.to_native()
    if isinstance(v, list):
        return [native(x) for x in v]
    if isinstance(v, dict):
        return {k: native(x) for k, x in v.items()}
    if isinstance(v, (neo4j.graph.Node, neo4j.graph.Relationship)):
        return dict(v)
    return v


class Graph:
    def __init__(self, uri: str):
        host = urllib.parse.urlparse(uri).hostname
        if not uri.startswith("bolt://") or host not in ("127.0.0.1", "localhost", "::1"):
            sys.exit(f"Refusing to run against {uri}: the lab only talks to a local, disposable Neo4j")
        self.driver = GraphDatabase.driver(uri, auth=None, notifications_min_severity="OFF")

    def wait(self, seconds: int = 120):
        deadline = time.time() + seconds
        while True:
            try:
                self.driver.verify_connectivity()
                self.run("RETURN 1")
                return
            except Exception as e:  # noqa: BLE001 - still starting
                if time.time() > deadline:
                    raise SystemExit(f"Neo4j didn't come up: {e}")
                time.sleep(1)

    def run(self, cypher: str, params: dict | None = None, write: bool = True) -> list[dict]:
        def work(tx):
            return [{k: native(v) for k, v in r.items()} for r in tx.run(cypher, params or {})]
        with self.driver.session() as s:
            return s.execute_write(work) if write else s.execute_read(work)

    def apply(self, statements: list[str]):
        for stmt in statements:
            try:
                self.run(stmt)
            except neo4j.exceptions.ClientError as e:
                if "EquivalentSchemaRuleAlreadyExists" not in (e.code or ""):
                    raise
        self.run("CALL db.awaitIndexes(300)")

    def wipe(self):
        self.run("MATCH (n) DETACH DELETE n")
        for r in self.run("SHOW CONSTRAINTS YIELD name RETURN name", write=False):
            self.run(f"DROP CONSTRAINT {r['name']} IF EXISTS")
        for r in self.run("SHOW INDEXES YIELD name, type WHERE type <> 'LOOKUP' RETURN name", write=False):
            self.run(f"DROP INDEX {r['name']} IF EXISTS")


class Result(list):
    def col(self, name):
        return [r.get(name) for r in self]

    def first(self, name=None):
        if not self:
            return None
        return self[0] if name is None else self[0].get(name)


class Run:
    """One scenario: a clock, soft assertions (tagged with the gap they prove), and fork counts."""

    def __init__(self, g: Graph, scenario: str):
        self.g, self.scenario = g, scenario
        self.clock: dt.datetime | None = None
        self.step_label = ""
        self.passed = 0
        self.failures: list[str] = []
        self.gaps: dict[str, list[bool]] = {}
        self.filed = 0
        self.forks: list[str] = []

    # clock
    def at(self, when: str):
        if len(when) <= 5:
            h, m = map(int, when.split(":"))
            self.clock = self.clock.replace(hour=h, minute=m)
        else:
            self.clock = D(when)

    @property
    def now(self):
        return self.clock

    @property
    def today(self):
        return self.clock.date()

    @contextmanager
    def step(self, label: str, when: str):
        self.at(when)
        self.step_label = label
        print(f"  . {label} @ {self.clock:%a %d %b %H:%M}")
        yield

    def q(self, cypher: str, **params) -> Result:
        return Result(self.g.run(cypher, params, write=False))

    # filing burden: one call per item filed; a fork is an item with more than one defensible home or type
    def file(self, what: str, alternatives: list[str] | None = None):
        self.filed += 1
        if alternatives:
            self.forks.append(f"{self.scenario} {self.step_label}: {what} (or {', '.join(alternatives)})")

    # assertions (soft)
    def expect(self, cond: bool, what: str, gap: str | None = None):
        if gap:
            self.gaps.setdefault(gap, []).append(bool(cond))
        if cond:
            self.passed += 1
        else:
            self.failures.append(f"[{self.scenario} / {self.step_label}] {what}" + (f" ({gap})" if gap else ""))
            print(f"    x {what}")

    def eq(self, actual, expected, what: str, gap: str | None = None):
        self.expect(actual == expected, f"{what}: expected {expected!r}, got {actual!r}", gap)

    def has(self, items, expected, what: str, gap: str | None = None):
        missing = [x for x in expected if x not in items]
        self.expect(not missing, f"{what}: missing {missing!r} in {items!r}", gap)

    def lacks(self, items, unexpected, what: str, gap: str | None = None):
        present = [x for x in unexpected if x in items]
        self.expect(not present, f"{what}: should not contain {present!r}", gap)
