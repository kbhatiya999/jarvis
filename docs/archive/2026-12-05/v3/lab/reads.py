"""Read patterns for the PARA-close schema: one method per competency question the six scenarios ask. Iteration v1."""
from __future__ import annotations

import datetime as dt

from model import ACT, OP, RC, Para, prefix_match

SPOKEN = "m.action <> 'hold' AND (m.due_at IS NULL OR m.due_at <= $now)"  # a Move that counts for cooldown and 'never asked'


class Reads:
    def __init__(self, p: Para):
        self.p = p

    def _t(self):
        now = self.p.now
        start = now.replace(hour=0, minute=0, second=0, microsecond=0)
        return dict(now=now, today=now.date(), today_s=str(now.date()), dow=now.isoweekday(), day_start=start,
                    minutes=now.hour * 60 + now.minute)

    def q(self, cypher, **p):
        return self.p.r(cypher, **{**self._t(), **p})

    # ------------------------------------------------------------------ J1: the moment
    def state_now(self) -> dict:
        rows = self.q("MATCH (s:State) WHERE s.value IS NOT NULL AND s.expires_at > $now RETURN s.slot AS slot, s.value AS value")
        return {r["slot"]: r["value"] for r in rows}

    # ------------------------------------------------------------------ CQ2: today, in tiers
    def _routines_today(self):
        return self.q(f"""MATCH (n:Routine) WHERE {ACT} AND {OP} AND n.status = 'active'
                          AND ($dow IN coalesce(n.days, []) OR (n.next_due_at IS NOT NULL AND date(n.next_due_at) = $today))
                          OPTIONAL MATCH (tr:Event {{type: 'transition', value: n.anchor}}) WHERE date(coalesce(tr.when_from, tr.at)) = $today
                          WITH n, max(coalesce(tr.when_from, tr.at)) AS anchored
                          OPTIONAL MATCH (e:Event {{key: n.id + '|' + $today_s}})
                          WITH n, anchored, e WHERE e IS NULL OR NOT e.type IN ['done', 'skipped', 'missed']
                          RETURN n.id AS id, n.title AS title, coalesce(n.essential, false) AS essential, e.type AS partial,
                                 CASE WHEN n.anchor IS NOT NULL AND anchored IS NOT NULL THEN anchored + duration({{minutes: coalesce(n.offset_min, 0)}})
                                      WHEN n.win_start IS NOT NULL THEN $day_start + duration({{minutes: n.win_start}}) END AS opens
                          ORDER BY essential DESC, opens, title""")

    def today(self, soft_n=3) -> dict:
        out = {0: [], 1: [], 2: [], 4: [], 5: []}
        out[0] = [r["t"] for r in self.q(f"""MATCH (n:Appointment) WHERE {ACT} AND {OP} AND n.status = 'active' AND date(n.starts_at) = $today
                                              RETURN n.title AS t ORDER BY n.starts_at""")]
        for r in self._routines_today():
            out[1 if r["essential"] else 4].append(r["title"] + (" (partly done)" if r["partial"] == "partial" else ""))
        hard = self.q(f"""MATCH (n:Want) WHERE (n:Project OR n:Task) AND {ACT} AND {OP} AND n.status = 'active' AND n.due_kind = 'hard'
                          AND $now >= n.due_at - duration({{days: coalesce(n.lead_days, 0)}}) RETURN n.id AS id, n.title AS t
                          ORDER BY n.due_at""")
        out[2] = [r["t"] for r in hard]
        out[5] = [r["t"] for r in self.q(f"""MATCH (n:Want) WHERE (n:Project OR n:Task) AND {ACT} AND {OP} AND n.status = 'active'
                                              AND NOT n.id IN $hard RETURN n.title AS t
                                              ORDER BY coalesce(n.criticality, 0) DESC, n.due_at IS NULL, n.due_at, n.title LIMIT $n""",
                                          hard=[r["id"] for r in hard], n=soft_n)]
        return out

    def opens(self, routine: str):
        """When an anchored routine's window opens today: from the moment it was anchored to (G1), not when it was reported."""
        rows = self.q("""MATCH (n:Routine {id: $r})
                         OPTIONAL MATCH (tr:Event {type: 'transition', value: n.anchor}) WHERE date(coalesce(tr.when_from, tr.at)) = $today
                         WITH n, max(coalesce(tr.when_from, tr.at)) AS anchored
                         RETURN CASE WHEN n.anchor IS NOT NULL AND anchored IS NOT NULL THEN anchored + duration({minutes: coalesce(n.offset_min, 0)})
                                     WHEN n.win_start IS NOT NULL THEN $day_start + duration({minutes: n.win_start}) END AS opens""", r=routine)
        return rows[0]["opens"] if rows else None

    def slack(self) -> list[str]:
        """J5: wants noted but never acted on (forming, never raised), not declined and not under a boundary."""
        return [r["t"] for r in self.q(f"""MATCH (n:Want {{status: 'forming'}}) WHERE {ACT} AND {OP}
                                           AND NOT EXISTS {{ MATCH (m:Move)-[:ABOUT]->(n) WHERE {SPOKEN} }}
                                           AND NOT EXISTS {{ MATCH (p:Principle {{kind: 'boundary'}}) WHERE NOT (p)-[:IN]->(:Archive)
                                                  AND p.scope_category IS NOT NULL AND n.category IS NOT NULL
                                                  AND {prefix_match('n.category', 'p.scope_category')} }}
                                           RETURN n.title AS t""")]

    # ------------------------------------------------------------------ J2: what is slipping without anyone saying so
    def slipping(self) -> dict:
        ess = [r["title"] + (" (partly done)" if r["partial"] == "partial" else "")
               for r in self._routines_today() if r["essential"] and r["opens"] is not None and r["opens"] <= self.p.now]
        # opens is None when a routine is anchored to a moment that has not happened yet: not slipping
        hard = [r["t"] for r in self.q(f"""MATCH (n:Want) WHERE (n:Project OR n:Task) AND {ACT} AND {OP} AND n.status = 'active'
                                           AND n.due_kind = 'hard' AND $now >= n.due_at - duration({{days: coalesce(n.lead_days, 0)}})
                                           AND (n.next_nudge_at IS NULL OR n.next_nudge_at <= $now)
                                           AND NOT EXISTS {{ MATCH (m:Move)-[:ABOUT]->(n) WHERE {SPOKEN} AND m.at >= $now - duration('P1D') }}
                                           RETURN n.title AS t""")]
        return {"essentials": ess, "hard": hard}

    # ------------------------------------------------------------------ CQ3: what did I miss, and what does it break
    def missed(self) -> list[dict]:
        """One row per want: a recorded miss today, an overdue action, or a lapse; with what it breaks and what it threatens."""
        return self.q(f"""MATCH (n:Want) WHERE {ACT} AND {OP}
                          AND (
                            (n.due_at < $now AND (n:Project OR n:Task)
                               AND (n.status IN ['active', 'waiting'] OR (n.status = 'lapsed' AND date(n.done_at) = $today)))
                            OR EXISTS {{ MATCH (e:Event)-[:ABOUT]->(n) WHERE e.type IN ['missed', 'skipped'] AND date(e.at) = $today }})
                          RETURN n.title AS t,
                                 CASE WHEN n.status = 'lapsed' THEN 'lapsed'
                                      WHEN (n:Project OR n:Task) AND n.due_at < $now THEN 'overdue' ELSE 'recorded' END AS why,
                                 [(d:Want)-[:DEPENDS_ON]->(n) WHERE NOT (d)-[:IN]->(:Archive) | d.title] AS breaks,
                                 [(n)-[:IN]->(p:Project) | p.title] AS threatens
                          ORDER BY t""")

    # ------------------------------------------------------------------ CQ4: which few to check in on
    def checkin(self, n=3) -> list[dict]:
        return self.q(f"""MATCH (n:Want) WHERE (n:Project OR n:Task OR n:Routine) AND {ACT} AND {OP} AND n.status = 'active'
                          AND (NOT n:Routine OR ($dow IN coalesce(n.days, []) OR (n.next_due_at IS NOT NULL AND date(n.next_due_at) = $today)))
                          AND NOT (n:Routine AND EXISTS {{ MATCH (e:Event {{key: n.id + '|' + $today_s}}) WHERE e.type IN ['done', 'skipped', 'missed'] }})
                          WITH n, COUNT {{ MATCH (m:Move)-[:ABOUT]->(n) WHERE {SPOKEN} }} AS asked,
                               EXISTS {{ MATCH (m:Move)-[:ABOUT]->(n) WHERE {SPOKEN} AND m.at >= $now - duration('PT4H') }} AS cooling
                          WHERE NOT cooling
                          WITH n, asked,
                               coalesce(n.criticality, 0) * 3
                               + CASE WHEN n.due_kind = 'hard' AND $now >= n.due_at - duration({{days: coalesce(n.lead_days, 0)}}) THEN 4 ELSE 0 END
                               + CASE WHEN EXISTS {{ MATCH (o:Obstacle {{status: 'open'}})-[:BLOCKS]->(n) WHERE {ACT.replace('(n)', '(o)')} }} THEN 2 ELSE 0 END
                               + CASE WHEN coalesce(n.essential, false) THEN 2 ELSE 0 END
                               + CASE WHEN asked = 0 THEN 1 ELSE 0 END AS score
                          RETURN n.id AS id, n.title AS title, score
                          ORDER BY score DESC, n.due_at IS NULL, n.due_at, coalesce(n.essential, false) DESC, n.title LIMIT $n""", n=n)

    # ------------------------------------------------------------------ J3: speak or hold
    def speak_or_hold(self, want: str) -> list[str]:
        """Reasons to hold. An empty list means speak."""
        return [r["why"] for r in self.q(f"""
            MATCH (w:Want {{id: $w}})
            CALL {{ WITH w
              MATCH (d:Dynamic {{scope: 'self', status: 'active'}})
              WHERE all(sv IN coalesce(d.when_slots, []) WHERE EXISTS {{ MATCH (s:State) WHERE s.value IS NOT NULL
                          AND s.slot + '=' + s.value = sv AND s.expires_at > $now }})
                AND (d.after IS NULL OR d.before IS NULL OR (d.after <= d.before AND $minutes >= d.after AND $minutes < d.before)
                     OR (d.after > d.before AND ($minutes >= d.after OR $minutes < d.before)))
              RETURN 'dynamic: ' + d.title AS why
              UNION WITH w
              MATCH (p:Principle {{kind: 'boundary'}}) WHERE NOT (p)-[:IN]->(:Archive)
                AND ((p)-[:GOVERNS]->(w) OR (p.scope_category IS NOT NULL AND w.category IS NOT NULL
                     AND {prefix_match('w.category', 'p.scope_category')}))
              RETURN 'boundary: ' + p.title AS why
              UNION WITH w
              MATCH (w) WHERE w.status = 'declined' RETURN 'declined' AS why
              UNION WITH w
              MATCH (s:State {{slot: 'company', value: 'on_call'}}) WHERE s.expires_at > $now AND coalesce(w.criticality, 0) < 3
                AND (w.due_at IS NULL OR w.due_at > $now + duration('PT1H')) RETURN 'on a call' AS why
            }}
            RETURN why""", w=want)]

    # ------------------------------------------------------------------ CQ12-13: blockers and what fixes them
    def blockers(self, want: str) -> list[dict]:
        return self.q(f"""MATCH (o:Obstacle)-[:BLOCKS]->(w:Want {{id: $w}}) WHERE o.status IN ['open', 'eased'] AND {ACT.replace('(n)', '(o)')}
                          RETURN o.title AS obstacle, o.severity AS severity, o.status AS status,
                                 [(f)-[:RESOLVES]->(o) WHERE NOT (f)-[:IN]->(:Archive) | f.title] AS fixes""", w=want)

    def office_work(self, areas: list[str]) -> list[dict]:
        """CQ6: work in an area (and its sub-areas): in the area, or in a Project that serves it, with blockers and people."""
        return self.q(f"""MATCH (a:Area) WHERE a.slug IN $areas
                          MATCH (a)<-[:PART_OF*0..1]-(a2:Area)
                          MATCH (n:Want) WHERE (n:Project OR n:Task OR n:Routine OR n:Appointment) AND {ACT} AND {OP}
                            AND n.status IN ['active', 'waiting']
                            AND ((n)-[:IN]->(a2) OR (n:Project AND (n)-[:SERVES]->(a2)) OR EXISTS {{ (n)-[:IN]->(:Project)-[:SERVES]->(a2) }})
                          WITH DISTINCT n
                          RETURN n.title AS title, n.key AS key, n.status AS status, n.due_at AS due, coalesce(n.criticality, 0) AS crit,
                                 [(o:Obstacle {{status: 'open'}})-[:BLOCKS]->(n) | o.title] AS blockers,
                                 [(n)-[:INVOLVES {{role: 'with'}}]->(p:Person) | p.title] AS people,
                                 [(n)-[:IN]->(pr:Project) | pr.title] AS project
                          ORDER BY n.status = 'waiting', crit DESC, n.due_at IS NULL, n.due_at, title""", areas=areas)

    # ------------------------------------------------------------------ CQ7: the state of a project
    def project(self, project: str) -> dict:
        row = self.q(f"""MATCH (p:Project {{id: $p}})
                         RETURN p.title AS title, p.status AS status, p.due_at AS due, p.outcome AS outcome,
                                [(n)-[:IN]->(p) WHERE NOT (n)-[:IN]->(:Archive) AND n.visibility IN ['normal', 'private'] | labels(n)[0] + ': ' + n.title] AS items,
                                [(o:Obstacle {{status: 'open'}})-[:BLOCKS]->(p) | o.title] AS blockers,
                                [(p)-[:SERVES]->(a) | a.slug] AS area""", p=project)
        return row[0] if row else {}

    def area_items(self, slug: str) -> list[str]:
        """'Everything about the kitchen': homed in the area or its sub-areas, or in a Project that serves them."""
        return [r["t"] for r in self.q(f"""MATCH (a:Area {{slug: $s}}) MATCH (a)<-[:PART_OF*0..1]-(a2:Area)
                                            MATCH (n:Note) WHERE (n)-[:IN]->(a2) OR EXISTS {{ (n)-[:IN]->(:Project)-[:SERVES]->(a2) }}
                                            WITH DISTINCT n WHERE {ACT} AND {OP} RETURN n.title AS t""", s=slug)]

    def inbox(self) -> list[str]:
        return [r["t"] for r in self.q("""MATCH (n:Note) WHERE NOT (n)-[:IN]->() RETURN n.title AS t""")]

    # ------------------------------------------------------------------ CQ5: criticals (a lapsed one stays for a week: G11)
    def criticals(self) -> list[str]:
        return [r["t"] for r in self.q(f"""MATCH (n:Want) WHERE (n:Project OR n:Task OR n:Routine) AND {ACT} AND {OP} AND n.criticality = 3
                                           AND (n.status IN ['active', 'waiting'] OR (n.status = 'lapsed' AND n.done_at > $now - duration('P7D')))
                                           RETURN n.title AS t ORDER BY n.due_at""")]

    # ------------------------------------------------------------------ R36: hard items whose next step is missing or past
    def needs_a_step(self) -> list[str]:
        return [r["t"] for r in self.q(f"""MATCH (n:Want) WHERE (n:Project OR n:Task) AND {ACT} AND {OP} AND n.status = 'active'
                                           AND n.due_kind = 'hard' AND (n.next_nudge_at IS NULL OR n.next_nudge_at < $now) AND n.due_at > $now
                                           RETURN n.title AS t""")]

    # ------------------------------------------------------------------ R41: waiting items due a probe
    def probes(self) -> list[str]:
        return [r["t"] for r in self.q(f"""MATCH (n:Want) WHERE {ACT} AND {OP} AND n.status = 'waiting'
                                           AND ((n.wake_at IS NOT NULL AND n.wake_at <= $now)
                                                OR (n.probe_every_days IS NOT NULL
                                                    AND coalesce(n.last_probed_at, n.updated_at) <= $now - duration({{days: n.probe_every_days}})))
                                           RETURN n.title AS t ORDER BY n.title""")]

    # ------------------------------------------------------------------ dedupe (R40): similar title in the same place
    def similar(self, words: str, labels=None, area=None) -> list[str]:
        rows = self.q(f"""CALL db.index.fulltext.queryNodes('content_text', $q) YIELD node AS n, score
                          WHERE n.visibility IN ['normal', 'private'] AND {ACT}
                            AND ($labels IS NULL OR any(l IN labels(n) WHERE l IN $labels))
                            AND ($area IS NULL OR EXISTS {{ (n)-[:IN]->(:Area {{slug: $area}}) }}
                                 OR EXISTS {{ (n)-[:IN]->(:Project)-[:SERVES]->(:Area {{slug: $area}}) }}
                                 OR EXISTS {{ (n)-[:IN]->(:Area)-[:PART_OF]->(:Area {{slug: $area}}) }})
                          RETURN n.title AS t ORDER BY score DESC LIMIT 5""", q=" OR ".join(words.split()), labels=labels, area=area)
        return [r["t"] for r in rows]

    # ------------------------------------------------------------------ J4: what helped in a similar moment
    def helped_before(self) -> list[dict]:
        cur = [f"{k}={v}" for k, v in self.state_now().items()]
        return self.q("""MATCH (m:Move {outcome: 'acted'}) WITH m, [x IN m.snapshot_slots WHERE x IN $cur] AS hit WHERE size(hit) > 0
                         RETURN m.reason AS reason, m.action AS action, size(hit) AS overlap ORDER BY overlap DESC, m.at DESC""", cur=cur)

    def lessons_for(self, cur_slots: list[str]) -> list[dict]:
        return self.q(f"""MATCH (n:Lesson) WHERE {ACT} AND {RC}
                          WITH n, [x IN coalesce(n.context_slots, []) WHERE x IN $cur] AS hit WHERE size(hit) > 0
                          RETURN n.title AS lesson, size(hit) AS overlap ORDER BY overlap DESC""", cur=cur_slots)

    def step_timings(self, protocol: str) -> list[dict]:
        """G7: how long each step of a guided Protocol takes, from the focus observations."""
        return self.q("""MATCH (e:Event {type: 'observation', slot: 'focus', protocol_id: $p}) WHERE e.ended_at IS NOT NULL
                         RETURN e.step AS step, avg(duration.inSeconds(e.at, e.ended_at).seconds) AS avg_s, count(*) AS n
                         ORDER BY avg_s DESC""", p=protocol)

    # ------------------------------------------------------------------ CQ14: guide me, with my real setup
    def protocol_for(self, want: str) -> dict:
        rows = self.q(f"""MATCH (p:Protocol)-[:GUIDES]->(w:Want {{id: $w}}) WHERE {ACT.replace('(n)', '(p)')} AND p.status <> 'retired'
                          RETURN p.title AS title, p.steps AS steps, p.version AS version, p.status AS status,
                                 [(p)-[:USES]->(t:Thing) | t.title] AS setup,
                                 [(o:Obstacle)-[:BLOCKS]->(w) WHERE o.status = 'open' | o.title] AS hurdles,
                                 [(r:Principle)-[:GOVERNS]->(w) WHERE NOT (r)-[:IN]->(:Archive) | r.title] AS rules,
                                 [(l:Lesson)-[:ABOUT]->(w) | l.title] AS lessons""", w=want)
        return rows[0] if rows else {}

    # ------------------------------------------------------------------ CQ16-17: prices, availability, preferences
    def rules_for_category(self, category: str) -> list[dict]:
        return self.q(f"""MATCH (p:Principle) WHERE p.scope_category IS NOT NULL AND {ACT.replace('(n)', '(p)')} AND p.visibility IN ['normal', 'private']
                          AND {prefix_match('$cat', 'p.scope_category')}
                          RETURN p.title AS title, p.scope_category AS scope,
                                 [(p)-[:INVOLVES {{role: 'holder'}}]->(h:Person) | h.title] AS holder""", cat=category)

    def menu(self, place: str, budget: float, want_tags: list[str]) -> list[dict]:
        """Items sold at a counter inside a place: priced today, not out of stock today, ranked by fit then price (R23)."""
        return self.q(f"""MATCH (pl:Thing {{id: $place}})<-[:PART_OF]-(c:Thing)
                          MATCH (q:Quote)-[:USES {{role: 'place'}}]->(c), (q)-[:USES {{role: 'item'}}]->(i:Thing)
                          WITH i, c, q ORDER BY q.at DESC
                          WITH i, c, collect(q) AS qs
                          WHERE NOT any(x IN qs WHERE x.available = false AND date(x.at) = $today)
                          WITH i, c, [x IN qs WHERE x.price IS NOT NULL][0] AS cur WHERE cur IS NOT NULL AND cur.price <= $budget
                          RETURN i.title AS item, c.title AS counter, cur.price AS price,
                                 size([t IN coalesce(i.tags, []) WHERE t IN $tags]) AS fit
                          ORDER BY fit DESC, price""", place=place, budget=budget, tags=want_tags)

    def price_items(self, category: str) -> list[dict]:
        return self.q(f"""MATCH (i:Thing {{kind: 'item'}}) WHERE {prefix_match('i.category', '$cat')}
                          OPTIONAL MATCH (q:Quote)-[:USES {{role: 'item'}}]->(i) WHERE q.price IS NOT NULL
                          WITH i, q ORDER BY q.at DESC
                          WITH i, collect(q)[0] AS cur
                          RETURN i.title AS item, cur.unit_price AS unit_price, cur.base_unit AS base_unit,
                                 [(cur)-[:USES {{role: 'place'}}]->(pl) | pl.title][0] AS place ORDER BY unit_price""", cat=category)

    def shopping_list(self, project: str) -> list[dict]:
        return self.q(f"""MATCH (t:Task)-[:IN]->(p:Project {{id: $p}}) WHERE {ACT.replace('(n)', '(t)')} AND t.status = 'active'
                          OPTIONAL MATCH (t)-[:USES {{role: 'item'}}]->(i:Thing)
                          OPTIONAL MATCH (q:Quote)-[:USES {{role: 'item'}}]->(i) WHERE q.unit_price IS NOT NULL
                          WITH t, i, q ORDER BY q.unit_price
                          WITH t, i, collect(q)[0] AS best
                          RETURN t.title AS title, t.qty AS qty, best.unit_price AS best_unit_price,
                                 [(best)-[:USES {{role: 'place'}}]->(pl) | pl.title][0] AS place,
                                 [(t)-[:RESOLVES]->(o) | o.title] AS solves ORDER BY title""", p=project)

    def solved_by(self, item: str) -> dict:
        """CQ15: which hurdle does buying this solve, and what does that unblock."""
        rows = self.q("""MATCH (t:Task)-[:USES {role: 'item'}]->(:Thing {id: $i}) MATCH (t)-[:RESOLVES]->(o:Obstacle)
                         RETURN collect(DISTINCT o.title) AS solves,
                                collect(DISTINCT [(o)-[:BLOCKS]->(w) | w.title][0]) AS unblocks""", i=item)
        return rows[0] if rows else {}

    # ------------------------------------------------------------------ CQ20-21: people, theirs versus mine
    def person(self, name: str, explicit_private=False) -> dict:
        vis = "n.visibility IN ['normal','private']" if explicit_private else RC
        rows = self.q(f"""MATCH (p:Person) WHERE toLower(p.title) = toLower($name) OR toLower($name) IN [x IN coalesce(p.aliases, []) | toLower(x)]
                          RETURN p.title AS person, p.relation AS relation,
                                 [(n)-[:INVOLVES]->(p) WHERE {vis} AND {ACT} | labels(n)[0] + ': ' + n.title] AS linked""", name=name)
        return rows[0] if rows else {}

    def views(self, person: str, explicit_private=False) -> dict:
        """The brain filter (R26b). Their views: Principles, Protocols and Notes they hold. Mine: Principles with no holder."""
        vis = "x.visibility IN ['normal','private']" if explicit_private else RC.replace("n.", "x.")
        theirs = self.q(f"""MATCH (x)-[:INVOLVES {{role: 'holder'}}]->(:Person {{id: $p}}) WHERE (x:Principle OR x:Protocol OR x:Note)
                            AND {vis} AND {ACT.replace('(n)', '(x)')} RETURN x.title AS t""", p=person)
        about = self.q(f"""MATCH (x)-[:INVOLVES {{role: 'about'}}]->(:Person {{id: $p}}) WHERE (x:Note OR x:Principle) AND {vis}
                           AND {ACT.replace('(n)', '(x)')} RETURN x.title AS t""", p=person)
        mine = self.q(f"""MATCH (x:Principle) WHERE NOT (x)-[:INVOLVES {{role: 'holder'}}]->() AND {vis} AND {ACT.replace('(n)', '(x)')}
                          RETURN x.title AS t, [(x)-[a:ABOUT]->(o) WHERE a.stance IS NOT NULL | a.stance + ': ' + o.title] AS stances""")
        return {"theirs": [r["t"] for r in theirs], "about": [r["t"] for r in about], "mine": [r["t"] for r in mine],
                "mine_full": mine}

    def beliefs(self) -> list[str]:
        """What Jarvis believes about kb (U3): his own Principles and Dynamics, plus the wants he has noted (G21)."""
        return [r["t"] for r in self.q(f"""MATCH (n) WHERE ((n:Principle OR n:Dynamic) AND NOT (n)-[:INVOLVES {{role: 'holder'}}]->())
                                           OR (n:Want AND n.status = 'forming') WITH n WHERE {ACT} AND {OP} RETURN n.title AS t""")]

    def recall(self, words: str, explicit_private=False, vault=False) -> list[str]:
        """Search. Normal only by default; private on an explicit ask; vault only when asked for the vault."""
        vis = "n.visibility IN ['normal','private','vault']" if vault else (
            "n.visibility IN ['normal','private']" if explicit_private else RC)
        return [r["t"] for r in self.q(f"""CALL db.index.fulltext.queryNodes('content_text', $q) YIELD node AS n, score
                                           WHERE {vis} AND {ACT} RETURN n.title AS t ORDER BY score DESC LIMIT 10""",
                                       q=" OR ".join(words.split()))]

    def on_date(self, day: dt.date) -> list[str]:
        """R33: what was said or happened on a day (normal visibility only)."""
        return [r["t"] for r in self.q(f"""MATCH (n:Event) WHERE {RC} AND n.type IN ['said', 'happened'] AND date(n.at) = $d RETURN n.title AS t""", d=day)]

    # ------------------------------------------------------------------ CQ22 (phase 2): money
    def owed(self, person: str, from_: dt.datetime, to: dt.datetime) -> dict:
        row = self.q("""MATCH (t:Transaction {direction: 'owed_to_me'})-[:INVOLVES {role: 'counterparty'}]->(:Person {id: $p})
                        WITH t ORDER BY t.due_at WITH collect(t) AS ts
                        RETURN reduce(s = 0, x IN ts | CASE WHEN x.settled THEN s ELSE s + x.amount END) AS owed_total,
                               reduce(s = 0, x IN ts | CASE WHEN NOT x.settled AND x.due_at >= $from AND x.due_at < $to THEN s + x.amount ELSE s END) AS pending_in_period,
                               [x IN ts WHERE NOT x.settled | x.due_at][0] AS next_due""", p=person, **{"from": from_, "to": to})
        return row[0]

    # ------------------------------------------------------------------ CQ9: routines on track
    def adherence(self, days=14) -> list[dict]:
        """Per active routine over the last [days]: days it was due, days done, days missed or skipped."""
        now = self.p.now
        out = []
        for row in self.q(f"""MATCH (n:Routine {{status: 'active'}}) WHERE {ACT} AND {OP}
                              OPTIONAL MATCH (e:Event)-[:ABOUT]->(n) WHERE e.key IS NOT NULL AND e.at >= $now - duration({{days: $days}})
                              RETURN n.title AS title, coalesce(n.days, []) AS dow, n.created_at AS created,
                                     count(CASE WHEN e.type = 'done' THEN 1 END) AS done,
                                     count(CASE WHEN e.type IN ['missed', 'skipped'] THEN 1 END) AS missed""", days=days):
            start = max(row["created"].date(), (now - dt.timedelta(days=days)).date())
            expected = sum(1 for i in range((now.date() - start).days + 1)
                           if (start + dt.timedelta(days=i)).isoweekday() in row["dow"])
            out.append({"title": row["title"], "expected": expected, "done": row["done"], "missed": row["missed"]})
        return out

    # ------------------------------------------------------------------ CQ24: show me how it is stored
    def show(self, ids: list[str]) -> list[dict]:
        return self.q("""MATCH (n) WHERE n.id IN $ids
                         RETURN n.id AS id, n.title AS title, [l IN labels(n) WHERE l <> 'Want'] AS labels,
                                [(n)-[r]->(m) | type(r) + ' -> ' + coalesce(m.title, m.id)] AS out,
                                [(m)-[r]->(n) | type(r) + ' <- ' + coalesce(m.title, m.id)] AS inn ORDER BY id""", ids=ids)

    # ------------------------------------------------------------------ J6: what new belief, and is it supported
    def dynamics(self) -> list[dict]:
        return self.q(f"""MATCH (n:Dynamic) WHERE {ACT} AND {OP}
                          RETURN n.title AS title, n.scope AS scope, n.status AS status, COUNT {{ (n)-[:FROM]->() }} AS evidence,
                                 coalesce(n.confirmed, false) AS confirmed ORDER BY title""")

    def projects_without_area(self) -> list[str]:
        return [r["t"] for r in self.q(f"""MATCH (n:Project) WHERE {ACT} AND NOT (n)-[:SERVES]->() RETURN n.title AS t""")]
