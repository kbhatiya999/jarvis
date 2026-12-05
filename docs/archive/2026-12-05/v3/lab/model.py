"""PARA-close memory schema: DDL, write operations, integrity checks. Iteration v1 (see 05-para-schema-iterations.md).

Reads live in reads.py. Everything is Cypher issued through Para; Python only builds parameters, so what runs here is what
the real skill would send. Dates are passed in ($now), never computed in Cypher (kb's clock comes from the caller).
"""
from __future__ import annotations

import datetime as dt
import json

from harness import Graph, TZ

CONTAINERS = ["Area", "Project", "Resource"]
KINDS = ["Task", "Routine", "Appointment", "Obstacle", "Protocol", "Principle", "Dynamic", "Lesson", "Goal", "Note"]
ENTITIES = ["Person", "Thing", "Quote", "Transaction"]
LOG = ["Event", "State", "Move", "AskWindow"]
ALL_LABELS = CONTAINERS + KINDS + ENTITIES + LOG + ["Archive"]
WANTS = ["Project", "Task", "Routine", "Appointment"]  # also carry the shared label :Want
RELS = ["IN", "SERVES", "PART_OF", "ADVANCES", "BLOCKS", "RESOLVES", "GUIDES", "DEPENDS_ON", "GOVERNS", "USES", "INVOLVES",
        "ABOUT", "FROM", "SUPERSEDES"]
HOMED = KINDS + ["Transaction"]  # content that has a home; each also carries the base label :Note (the PARA unit)
SLOT_MINUTES = {"activity": 60, "location": 90, "energy": 180, "focus": 30, "company": 60}

SCHEMA = (
    [f"CREATE CONSTRAINT FOR (n:{l}) REQUIRE n.id IS UNIQUE" for l in ALL_LABELS]
    + ["CREATE CONSTRAINT FOR (n:Area) REQUIRE n.slug IS UNIQUE",
       "CREATE CONSTRAINT FOR (n:Note) REQUIRE n.id IS UNIQUE",
       "CREATE CONSTRAINT FOR (n:Event) REQUIRE n.key IS UNIQUE",
       "CREATE CONSTRAINT FOR (n:State) REQUIRE n.slot IS UNIQUE",
       "CREATE INDEX FOR (n:Want) ON (n.status, n.due_at)",
       "CREATE INDEX FOR (n:Want) ON (n.next_nudge_at)",
       "CREATE INDEX FOR (n:Event) ON (n.at)",
       "CREATE INDEX FOR (n:Event) ON (n.type)",
       "CREATE INDEX FOR (n:Move) ON (n.at)",
       "CREATE INDEX FOR (n:Thing) ON (n.category)",
       "CREATE INDEX FOR (n:Want) ON (n.horizon)",
       "CREATE INDEX FOR (n:Want) ON (n.status, n.wake_at)",
       "CREATE INDEX FOR (n:Goal) ON (n.status, n.horizon)",
       "CREATE INDEX FOR (n:AskWindow) ON (n.status)",
       "CREATE FULLTEXT INDEX content_text FOR (n:Project|Area|Resource|Goal|Task|Routine|Appointment|Obstacle|Protocol|"
       "Principle|Dynamic|Lesson|Note|Person|Thing) ON EACH [n.title, n.body]"]
)

RANK = "{normal: 0, private: 1, vault: 2}"
# "active" = not moved to the Archive. "operational" reads are kb's own loops; "recall" reads are search and history.
ACT = "NOT (n)-[:IN]->(:Archive)"
OP = "n.visibility IN ['normal', 'private']"
RC = "n.visibility = 'normal'"


def prefix_match(a: str, scope: str) -> str:
    """Slash-guarded category match: 'gym' matches 'gym' and 'gym/x', never 'gymnastics'."""
    return f"({a} = {scope} OR {a} STARTS WITH {scope} + '/')"


class Para:
    def __init__(self, g: Graph):
        self.g = g
        self.run_ = None  # the scenario Run (clock)
        self._n = 0
        self.ablate: set[str] = set()  # e.g. {"rel:BLOCKS", "label:Dynamic"}: switched off to see what breaks

    # ---------------------------------------------------------------- plumbing
    @property
    def now(self) -> dt.datetime:
        return self.run_.now

    def w(self, cypher: str, **p) -> list[dict]:
        p.setdefault("now", self.now)
        return self.g.run(cypher, p)

    def r(self, cypher: str, **p) -> list[dict]:
        p.setdefault("now", self.now)
        return self.g.run(cypher, p, write=False)

    def nid(self, id: str | None) -> str:
        self._n += 1
        return id or f"n{self._n:04d}"

    def schema(self):
        self.g.apply(SCHEMA)

    # ---------------------------------------------------------------- containers
    def archive_node(self):
        self.w("MERGE (a:Archive {id: 'archive'}) SET a.title = 'Archive'")

    def area(self, id, title, standard, charter, parent=None, vis="normal", trust=0.35):
        self.w("""CREATE (a:Area {id: $id, slug: $id, title: $title, standard: $standard, charter: $charter, trust: $trust,
                  review_every_days: 7, default_visibility: $vis, visibility: 'normal', created_at: $now, updated_at: $now})
                  WITH a OPTIONAL MATCH (p:Area {id: $parent})
                  FOREACH (_ IN CASE WHEN p IS NULL THEN [] ELSE [1] END | CREATE (a)-[:PART_OF]->(p))""",
               id=id, title=title, standard=standard, charter=charter, parent=parent, vis=vis, trust=trust)
        return id

    def project(self, id, title, outcome, serves=None, event=None, **want):
        """A Project: a container with a goal and an end. Shares the :Want behaviour. Copies its Area's default visibility."""
        id = self.nid(id)
        props = {"status": "active", **want}
        self.w("""CREATE (p:Project:Want {id: $id, title: $title, outcome: $outcome, created_at: $now, updated_at: $now})
                  SET p += $props
                  WITH p OPTIONAL MATCH (a:Area {id: $serves})
                  FOREACH (_ IN CASE WHEN a IS NULL THEN [] ELSE [1] END | CREATE (p)-[:SERVES]->(a))
                  SET p.default_visibility = coalesce($vis, a.default_visibility, 'normal'),
                      p.visibility = coalesce($vis, a.default_visibility, 'normal')""",
               id=id, title=title, outcome=outcome, props=props, serves=serves, vis=want.get("visibility"))
        if event:
            self.from_event(id, event)
        return id

    def resource(self, id, title, topic):
        if "label:Resource" in self.ablate:
            return id
        self.w("""CREATE (r:Resource {id: $id, title: $title, topic: $topic, status: 'active', created_at: $now,
                  updated_at: $now, last_used_at: $now, default_visibility: 'normal', visibility: 'normal'})""",
               id=id, title=title, topic=topic)
        return id

    # ---------------------------------------------------------------- homed notes (the PARA unit) and entities
    def make(self, labels: str, id, title, home=None, event=None, **props):
        """Create a node with the given primary label(s). `home` is its one container (None = inbox)."""
        id = self.nid(id)
        parts = labels.split(":")
        for l in parts:
            assert l in ALL_LABELS + ["Want"], l
        if any(f"label:{l}" in self.ablate for l in parts):
            return id
        if parts[0] in HOMED and "Note" not in parts:
            labels += ":Note"
        vis = props.pop("visibility", None)
        if "feature:visibility" in self.ablate:
            vis = "normal"
        self.w(f"""CREATE (n:{labels} {{id: $id, title: $title, created_at: $now, updated_at: $now}}) SET n += $props
                   WITH n OPTIONAL MATCH (c) WHERE c.id = $home AND (c:Area OR c:Project OR c:Resource OR c:Archive)
                   FOREACH (_ IN CASE WHEN c IS NULL THEN [] ELSE [1] END | CREATE (n)-[:IN]->(c))
                   SET n.visibility = coalesce($vis, c.default_visibility, 'normal')""",
               id=id, title=title, props=props, home=home, vis=vis)
        if event:
            self.from_event(id, event)
        return id

    def task(self, id, title, home=None, event=None, **p):
        return self.make("Task:Want", id, title, home, event, **{"status": "active", **p})

    def routine(self, id, title, home=None, event=None, **p):
        return self.make("Routine:Want", id, title, home, event, **{"status": "active", **p})

    def appointment(self, id, title, home=None, event=None, **p):
        return self.make("Appointment:Want", id, title, home, event, **{"status": "active", **p})

    def obstacle(self, id, title, home=None, blocks=(), event=None, **p):
        id = self.make("Obstacle", id, title, home, event, **{"status": "open", "severity": 1, **p})
        for b in blocks:
            self.link(id, "BLOCKS", b)
        return id

    def protocol(self, id, title, steps, home=None, event=None, **p):
        return self.make("Protocol", id, title, home, event, **{"status": "idea", "version": 1, "steps": steps, **p})

    def principle(self, id, title, home=None, event=None, kind="value", **p):
        return self.make("Principle", id, title, home, event, **{"kind": kind, "strength": 0.6, **p})

    def dynamic(self, id, title, home=None, event=None, **p):
        return self.make("Dynamic", id, title, home, event, **p)

    def lesson(self, id, title, home=None, event=None, **p):
        return self.make("Lesson", id, title, home, event, **p)

    def note(self, id, title, home=None, event=None, **p):
        return self.make("Note", id, title, home, event, **{"confidence": 0.8, **p})

    def person(self, id, title, **p):
        return self.make("Person", id, title, None, None, **p)

    def thing(self, id, title, kind, **p):
        return self.make("Thing", id, title, None, None, **{"kind": kind, **p})

    def quote(self, id, item, place, price=None, qty=1, unit="pc", base_unit="1pc", qty_in_base=1, available=True, **p):
        """A price seen (or an outage: available False, no price) for an item at a place."""
        id = self.make("Quote", id, f"quote {item}@{place}", None, None, price=price, qty=qty, unit=unit, base_unit=base_unit,
                       qty_in_base=qty_in_base, at=self.now, available=available,
                       unit_price=(price / qty_in_base if price is not None else None), **p)
        self.link(id, "USES", item, role="item")
        self.link(id, "USES", place, role="place")
        return id

    # ---------------------------------------------------------------- the capture log
    def event(self, type, text, id=None, visibility="normal", **p):
        id = self.nid(id)
        if "feature:visibility" in self.ablate:
            visibility = "normal"
        if "label:Event" in self.ablate:
            return id
        self.w("""CREATE (e:Event {id: $id, type: $type, title: $text, at: $now, created_at: $now, visibility: $vis}) SET e += $p""",
               id=id, type=type, text=text, vis=visibility, p=p)
        return id

    def from_event(self, node, event):
        """Provenance, and the rule that the source Event is at least as private as what was derived from it."""
        if "rel:FROM" in self.ablate:
            return
        if "feature:visibility" in self.ablate:
            self.w("MATCH (n {id: $n}), (e:Event {id: $e}) MERGE (n)-[:FROM]->(e)", n=node, e=event)
            return
        self.w(f"""MATCH (n {{id: $n}}), (e:Event {{id: $e}}) MERGE (n)-[:FROM]->(e)
                   WITH n, e, {RANK} AS rank
                   FOREACH (_ IN CASE WHEN rank[coalesce(n.visibility, 'normal')] > rank[coalesce(e.visibility, 'normal')]
                                      THEN [1] ELSE [] END | SET e.visibility = n.visibility)""", n=node, e=event)

    def link(self, a, rel, b, **props):
        assert rel in RELS, rel
        if f"rel:{rel}" in self.ablate:
            return
        self.w(f"MATCH (a {{id: $a}}), (b {{id: $b}}) MERGE (a)-[r:{rel}]->(b) SET r += $p", a=a, b=b, p=props)

    def set(self, id, event=None, **props):
        """Update in place. With `event`, the capture Event of this turn is tightened to match (G25)."""
        self.w("MATCH (n {id: $id}) SET n += $p, n.updated_at = $now", id=id, p=props)
        if event:
            self.from_event(id, event)

    # ---------------------------------------------------------------- state (the moment), with expiry
    def state(self, slot, value, expires=None, note=None, **focus):
        if "label:State" in self.ablate:
            return
        if value is not None and expires is None:
            if slot == "day_mode":
                expires = self.now.replace(hour=23, minute=59)
            else:
                expires = self.now + dt.timedelta(minutes=SLOT_MINUTES[slot])
        self.w("""MATCH (s:State {slot: $slot})
                  FOREACH (_ IN CASE WHEN s.value IS NOT NULL THEN [1] ELSE [] END |
                    CREATE (o:Event {id: randomUUID(), type: 'observation', slot: $slot, value: s.value,
                       title: $slot + '=' + s.value, at: s.updated_at, expires_at: s.expires_at, created_at: $now,
                       visibility: 'normal',
                       ended_at: CASE WHEN s.expires_at IS NOT NULL AND s.expires_at < $now THEN s.expires_at ELSE $now END,
                       protocol_id: s.protocol_id, routine_id: s.routine_id, step: s.step}))
                  SET s.value = $value, s.note = $note, s.updated_at = $now, s.expires_at = $expires,
                      s.protocol_id = $protocol_id, s.routine_id = $routine_id, s.step = $step""",
               slot=slot, value=value, note=note, expires=expires if value is not None else None,
               protocol_id=focus.get("protocol_id"), routine_id=focus.get("routine_id"), step=focus.get("step"))

    # ---------------------------------------------------------------- results, steps, moves
    def attempt(self, want, outcome, note=None, event=None):
        """A result kb reported (done / partial / missed / skipped / unsure). Only done closes a Task or Project."""
        key = f"{want}|{self.today}"
        if "label:Event" in self.ablate:
            self.w("MATCH (w:Want {id: $w}) FOREACH (_ IN CASE WHEN $o = 'done' AND NOT w:Routine THEN [1] ELSE [] END | SET w.status = 'done', w.done_at = $now)", w=want, o=outcome)
            return
        self.w("""MATCH (w:Want {id: $w})
                  MERGE (e:Event {key: $key})
                    ON CREATE SET e.id = randomUUID(), e.created_at = $now, e.at = $now
                  SET e.type = $outcome, e.title = coalesce($note, $outcome + ': ' + w.title), e.visibility = coalesce(w.visibility, 'normal'),
                      e.want_id = w.id
                  MERGE (e)-[:ABOUT]->(w)
                  SET w.updated_at = $now
                  FOREACH (_ IN CASE WHEN $outcome = 'done' AND NOT w:Routine THEN [1] ELSE [] END |
                    SET w.status = 'done', w.done_at = $now)""", w=want, key=key, outcome=outcome, note=note)
    @property
    def today(self):
        return self.now.date()

    def move(self, target, action, origin, reason, outcome="pending", due_at=None, snapshot=None, id=None):
        id = self.nid(id)
        if "label:Move" in self.ablate:
            return id
        self.w("""MATCH (t {id: $t})
                  CREATE (m:Move {id: $id, action: $action, origin: $origin, reason: $reason, outcome: $outcome, at: $now,
                                  due_at: $due, snapshot_slots: $snap, created_at: $now, visibility: coalesce(t.visibility, 'normal')})
                  CREATE (m)-[:ABOUT]->(t)""", t=target, id=id, action=action, origin=origin, reason=reason,
               outcome=outcome, due=due_at, snap=snapshot or [])
        return id

    def move_outcome(self, move, outcome):
        """How a Move landed. A probe of a waiting item that was acted on stamps last_probed_at."""
        self.w("""MATCH (m:Move {id: $m})-[:ABOUT]->(t)
                  SET m.outcome = $o
                  FOREACH (_ IN CASE WHEN t.status = 'waiting' AND $o = 'acted' THEN [1] ELSE [] END | SET t.last_probed_at = $now)""",
               m=move, o=outcome)

    def step(self, want, text, at):
        """Plan the next step (A1): the nudge time plus a pending Move that says what and when."""
        self.w("MATCH (w:Want {id: $w}) SET w.next_nudge_at = $at, w.updated_at = $now", w=want, at=at)
        return self.move(want, "coach-toward", "prompted", text, due_at=at)

    def wait(self, want, waiting_on, wake_at, probe_every_days=None, person=None):
        self.w("""MATCH (w:Want {id: $w})
                  SET w.status = 'waiting', w.waiting_on = $on, w.wake_at = $wake, w.updated_at = $now,
                      w.probe_every_days = coalesce($probe, w.probe_every_days)""",
               w=want, on=waiting_on, wake=wake_at, probe=probe_every_days)
        if person:
            self.link(want, "INVOLVES", person, role="waiting_on")

    def reopen(self, want):
        self.w("MATCH (w:Want {id: $w}) SET w.status = 'active', w.done_at = null, w.updated_at = $now", w=want)

    def obstacle_status(self, obstacle, status):
        self.w("MATCH (o:Obstacle {id: $o}) SET o.status = $s, o.updated_at = $now, o.resolved_at = CASE WHEN $s = 'resolved' THEN $now ELSE null END",
               o=obstacle, s=status)

    # ---------------------------------------------------------------- lifecycle: moving is the only lifecycle
    def rehome(self, id, container, reason, event=None):
        self.w("""MATCH (n {id: $id}) MATCH (c) WHERE c.id = $c AND (c:Area OR c:Project OR c:Resource OR c:Archive) OPTIONAL MATCH (n)-[r:IN]->(old)
                  FOREACH (_ IN CASE WHEN r IS NULL THEN [] ELSE [1] END | DELETE r)
                  CREATE (n)-[:IN]->(c)
                  CREATE (e:Event {id: randomUUID(), type: 'refiled', title: $reason, at: $now, created_at: $now, visibility: 'normal',
                                   from_id: old.id, to_id: c.id})
                  CREATE (e)-[:ABOUT]->(n)""", id=id, c=container, reason=reason)

    def archive(self, id, cascade_in=True, cascade_serves=False):
        """Move to the Archive (keeping where it came from). A container takes what is IN it along."""
        ids = [id]
        if cascade_in:
            ids += [r["id"] for r in self.r("MATCH (n)-[:IN]->(c {id: $id}) WHERE NOT c:Archive RETURN n.id AS id", id=id)]
        if cascade_serves:
            ids += [r["id"] for r in self.r("MATCH (n)-[:SERVES]->({id: $id}) WHERE NOT (n)-[:IN]->(:Archive) RETURN n.id AS id", id=id)]
        for i in ids:
            self.w("""MATCH (n {id: $id}), (ar:Archive {id: 'archive'}) OPTIONAL MATCH (n)-[r:IN]->(c)
                      WITH n, ar, r, c WHERE c IS NULL OR NOT c:Archive
                      FOREACH (_ IN CASE WHEN r IS NULL THEN [] ELSE [1] END | DELETE r)
                      CREATE (n)-[:IN {at: $now, from: c.id}]->(ar)""", id=i)
        return ids

    def restore(self, id):
        """Move back out of the Archive to where it came from (or just out, if it had no home)."""
        self.w("""MATCH (n {id: $id})-[r:IN]->(:Archive)
                  OPTIONAL MATCH (c) WHERE c.id = r.from AND (c:Area OR c:Project OR c:Resource)
                  DELETE r
                  WITH n, c FOREACH (_ IN CASE WHEN c IS NULL THEN [] ELSE [1] END | CREATE (n)-[:IN]->(c))""", id=id)

    def supersede(self, new, old):
        self.link(new, "SUPERSEDES", old)
        self.archive(old, cascade_in=False)

    def decline(self, want, reason, event):
        """'Stop X': the item is declined, a boundary Principle keeps it (and its topic) off the table, pending reminders are
        cancelled (G20)."""
        w = self.r("MATCH (w:Want {id: $w}) OPTIONAL MATCH (w)-[:IN]->(c) RETURN w.title AS t, w.category AS cat, c.id AS home", w=want)[0]
        self.w("""MATCH (w:Want {id: $w})
                  SET w.status = 'declined', w.declined_reason = $reason, w.declined_at = $now, w.next_nudge_at = null, w.updated_at = $now
                  WITH w OPTIONAL MATCH (m:Move {outcome: 'pending'})-[:ABOUT]->(w) SET m.outcome = 'dismissed'""", w=want, reason=reason)
        self.event("decline", reason, id=f"decline|{want}")
        self.link(f"decline|{want}", "ABOUT", want)
        bid = self.principle(f"boundary|{want}", f"No coaching on: {w['t']}", home=w["home"], event=event, kind="boundary",
                             scope_category=w["cat"] or w["t"], strength=0.9)
        self.link(bid, "GOVERNS", want)
        return bid

    def merge_person(self, keep, dup):
        self.w("""MATCH (x)-[r:INVOLVES]->(d:Person {id: $dup}), (k:Person {id: $keep})
                  CREATE (x)-[r2:INVOLVES]->(k) SET r2 = properties(r) DELETE r""", keep=keep, dup=dup)
        self.w("""MATCH (d:Person {id: $dup}), (k:Person {id: $keep})
                  SET k.aliases = coalesce(k.aliases, []) + [d.title] + coalesce(d.aliases, []), k.updated_at = $now""", keep=keep, dup=dup)
        self.archive(dup, cascade_in=False)

    def lapse_sweep(self):
        """Hard deadlines that passed unfinished (W25): lapsed, with a missed Event. Returns the ids."""
        rows = self.w("""MATCH (w:Want) WHERE (w:Project OR w:Task) AND w.due_kind = 'hard' AND w.due_at < $now
                         AND w.status IN ['active', 'waiting'] AND NOT (w)-[:IN]->(:Archive)
                         SET w.status = 'lapsed', w.done_at = $now
                         CREATE (e:Event {id: randomUUID(), type: 'missed', title: 'Deadline passed: ' + w.title, at: $now, created_at: $now,
                                          visibility: coalesce(w.visibility, 'normal'), want_id: w.id})
                         CREATE (e)-[:ABOUT]->(w)
                         RETURN w.id AS id""")
        return [r["id"] for r in rows]


# ------------------------------------------------------------------------- integrity checks (each returns 0 rows)
CHECKS = [
    ("at most one home", "MATCH (n)-[r:IN]->() WITH n, count(r) AS k WHERE k > 1 RETURN n.id"),
    ("only Notes and containers have a home", "MATCH (n)-[:IN]->(c) WHERE NOT (n:Note OR n:Area OR n:Project OR n:Resource) AND NOT c:Archive RETURN n.id"),
    ("a home is a container", "MATCH (n)-[:IN]->(c) WHERE NOT (c:Area OR c:Project OR c:Resource OR c:Archive) RETURN n.id"),
    ("containers only live in the Archive", "MATCH (c)-[:IN]->(h) WHERE (c:Area OR c:Project OR c:Resource) AND NOT h:Archive RETURN c.id"),
    ("an archived item remembers where it came from or had none",
     "MATCH (n)-[r:IN]->(:Archive) WHERE r.at IS NULL RETURN n.id"),
    ("nothing active in an archived container",
     "MATCH (n)-[:IN]->(c)-[:IN]->(:Archive) WHERE NOT c:Archive AND NOT (n)-[:IN]->(:Archive) RETURN n.id"),
    ("Project has an outcome", "MATCH (p:Project) WHERE p.outcome IS NULL RETURN p.id"),
    ("Area has slug, charter, standard", "MATCH (a:Area) WHERE a.slug IS NULL OR a.charter IS NULL OR a.standard IS NULL RETURN a.id"),
    ("Area nesting is at most two levels", "MATCH (a:Area)-[:PART_OF*2..]->(:Area) RETURN a.id"),
    ("Appointment has starts_at", "MATCH (a:Appointment) WHERE a.starts_at IS NULL RETURN a.id"),
    ("hard deadline has due_at", "MATCH (w:Want {due_kind: 'hard'}) WHERE w.due_at IS NULL RETURN w.id"),
    ("declined has declined_at", "MATCH (w:Want {status: 'declined'}) WHERE w.declined_at IS NULL RETURN w.id"),
    ("Want label on every actionable node",
     "MATCH (n) WHERE (n:Project OR n:Task OR n:Routine OR n:Appointment) AND NOT n:Want RETURN n.id"),
    ("no DEPENDS_ON cycles", "MATCH (w:Want)-[:DEPENDS_ON*1..10]->(w) RETURN w.id"),
    ("superseded nodes are archived", "MATCH ()-[:SUPERSEDES]->(o) WHERE NOT (o)-[:IN]->(:Archive) RETURN o.id"),
    ("derived nodes have provenance",
     "MATCH (n) WHERE (n:Obstacle OR n:Protocol OR n:Principle OR n:Dynamic OR n:Lesson OR (n:Note AND size(labels(n)) = 1)) AND NOT (n)-[:FROM]->() RETURN n.id"),
    ("no Event less private than what came from it",
     "WITH " + RANK + " AS rank MATCH (n)-[:FROM]->(e:Event) WHERE rank[coalesce(n.visibility,'normal')] > rank[coalesce(e.visibility,'normal')] RETURN n.id, e.id"),
    ("a State with a value expires", "MATCH (s:State) WHERE s.value IS NOT NULL AND s.expires_at IS NULL RETURN s.slot"),
    ("exactly seven State slots", "MATCH (s:State) WITH count(s) AS k WHERE k <> 7 RETURN k"),
    ("Moves are complete",
     "MATCH (m:Move) WHERE m.action IS NULL OR m.reason IS NULL OR m.origin IS NULL OR m.outcome IS NULL RETURN m.id"),
    ("no secret-shaped text",
     "MATCH (n) WHERE any(v IN [n.title, n.body] WHERE v IS NOT NULL AND (toLower(v) CONTAINS 'password' OR v =~ '.*\\\\d{12,}.*')) RETURN n.id"),
    ("a Project's Area is an Area", "MATCH (p:Project)-[:SERVES]->(a) WHERE NOT a:Area RETURN p.id"),
    ("an active self Dynamic has 3 pieces of evidence or is confirmed",
     "MATCH (d:Dynamic {scope: 'self', status: 'active'}) WHERE NOT coalesce(d.confirmed, false) AND COUNT { (d)-[:FROM]->() } < 3 RETURN d.id"),
    ("ids are unique across labels", "MATCH (n) WHERE n.id IS NOT NULL WITH n.id AS id, count(*) AS k WHERE k > 1 RETURN id"),
    ("Dynamic window times are minutes", "MATCH (d:Dynamic) WHERE d.after IS NOT NULL AND NOT d.after IS :: INTEGER RETURN d.id"),
    ("Project is not a Note", "MATCH (p:Project:Note) RETURN p.id"),
    ("Goal has horizon and valid status", "MATCH (g:Goal) WHERE g.horizon IS NULL OR NOT coalesce(g.status, '') IN ['active', 'paused', 'achieved', 'revised', 'dropped'] RETURN g.id"),
    ("Goal is never a Want", "MATCH (g:Goal:Want) RETURN g.id"),
    ("no ADVANCES cycles", "MATCH (x)-[:ADVANCES*1..8]->(x) RETURN x.id"),
    ("AskWindow has valid status and is not a Note", "MATCH (w:AskWindow) WHERE w:Note OR NOT coalesce(w.status, '') IN ['active', 'retired'] RETURN w.id"),
]


def run_checks(g: Graph) -> list[str]:
    out = []
    for name, cypher in CHECKS:
        rows = g.run(cypher, write=False)
        if rows:
            out.append(f"check '{name}': {len(rows)} row(s) {rows[:3]}")
    return out
