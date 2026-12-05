# 02. Query catalogue

Every read and write Jarvis makes goes through one of these parameterised Cypher templates. R01–R08 answer the core
competency questions; the rest came from replaying ten days of real use (466 prompts) and covering every read and
write in it. All 81 compile on Neo4j 5 (AuraDB) with `EXPLAIN`, which checks syntax and planning, not behaviour.
[03-usecases](../usecases/00-index.md) dry-runs them against real-shaped scenarios.

Labels like **(D′.1)** mark properties added in schema v1.1 ([01-model.md](01-model.md)).

## 1. Conventions

Every template gets these from the caller, in kb's timezone:

| Parameter | Type | Meaning |
|---|---|---|
| `$now` | datetime | now, with zone |
| `$today` | date | today |
| `$local_time` | localtime | local wall-clock time |
| `$event_id` | string | the capture Event (W01) written in this turn. Everything derived points `FROM` it |
| `$area` | string | a standard's `slug` (`office`, `kitchen`, `supplies`, …). `null` means inbox |

Rules every template follows:
- **Two active filters** on reads (model §2, §7.3). **Operational** templates (R01–R06, R08, R12–R14, R17, R19,
  R36, R37, R41) accept `visibility IN ['normal', 'private']`: kb's own loops must still remind him of private
  items. **Recall** templates (everything else) accept `normal` only. Vault appears only in R31.
- **Redaction is the speaking layer's job:** when kb isn't alone (`location` is `office` or `out`, or `company` is
  `with_people` or `on_call`), a proactive nudge about a private item says "a private Family item" instead of its
  title.
- **Optional links** use `FOREACH (x IN CASE WHEN … THEN [x] ELSE [] END | CREATE …)`, so a missing area or parent
  never drops the row.
- **List links** use a unit subquery (`CALL (n) { UNWIND … CREATE … }`), so an empty list is fine.
- **Dedupe first.** Before any create, run R40 (content) or R39 (people).
- **Privacy follows the area.** Creates default to the area's `default_visibility`. Any write that creates, edits
  or mentions a node stricter than this turn's capture Event tightens that Event in the same write, so captures
  never leak through R16 or R33. When one message mixes visibilities, write one W01 per visibility.
- **One turn, one transaction.** A message that splits into five ideas runs W01 once, then the derived writes, in
  one transaction.

## 2. Write templates

### W01 capture (every turn that carries content)
```cypher
CREATE (e:Event {id: randomUUID(), type: coalesce($type, 'said'), title: $text, at: $now,
  when_text: $when_text, when_certainty: $when_certainty, when_from: $when_from, when_to: $when_to,
  feeling: $feeling, intensity: $intensity, tags: coalesce($tags, []), value: $value,
  visibility: coalesce($visibility, 'normal'), source: 'user', created_at: $now, updated_at: $now})
WITH e
CALL (e) {
  UNWIND coalesce($about_ids, []) AS aid
  MATCH (t {id: aid})
  CREATE (e)-[:ABOUT]->(t)
  SET e.visibility = CASE WHEN {normal: 0, private: 1, vault: 2}[coalesce(t.visibility, 'normal')]
                             > {normal: 0, private: 1, vault: 2}[e.visibility]
                          THEN t.visibility ELSE e.visibility END
}
RETURN e.id AS event_id, e.visibility AS visibility
```
Mentioning a stricter node (`about_ids`) tightens the capture to that node's visibility, so date recall can't show a
private item's title under `about`.
`tags` is (D′.1). `type: 'happened'` covers health episodes, small accidents and the start of a timed test.
A transition ("just woke up", "just got home") is W01 with `type: 'transition'` and `value` set to the anchor.

### W02 situation slot update (expire into the log)
```cypher
MATCH (s:Situation {slot: $slot})
FOREACH (_ IN CASE WHEN s.value IS NULL THEN [] ELSE [1] END |
  CREATE (:Event {id: randomUUID(), type: 'observation', slot: s.slot, value: s.value,
    title: s.slot + '=' + s.value + coalesce(' (' + s.note + ')', ''), at: s.updated_at,
    ended_at: CASE WHEN s.expires_at < $now THEN s.expires_at ELSE $now END,
    expires_at: s.expires_at, protocol_id: s.protocol_id, commitment_id: s.commitment_id,
    step: s.step, visibility: s.visibility, source: 'jarvis',
    created_at: $now, updated_at: $now}))
SET s.value = $value, s.note = $note, s.updated_at = $now,
    s.expires_at = CASE WHEN $value IS NULL THEN null      // idle slots have no expiry (model §3.1)
                        ELSE coalesce($expires_at, $now + duration({minutes: $default_minutes})) END,
    s.visibility = 'normal',
    s.protocol_id = $protocol_id, s.commitment_id = $commitment_id,
    s.step = $step                                      // focus slot only (D′.1)
RETURN s.slot, s.value, s.expires_at
```
`ended_at` is when the old value actually stopped (now, or its expiry if it lapsed first). For the focus slot,
`ended_at - at` is how long the step took.

### W03 commitment (any scale)
```cypher
MATCH (src:Event {id: $event_id})
OPTIONAL MATCH (area:Commitment {slug: $area, scale: 'standard'})
OPTIONAL MATCH (parent:Commitment {id: $serves_id})
CREATE (c:Commitment {id: randomUUID(), title: $title, body: $body, scale: $scale,
  status: coalesce($status, 'active'), essential: coalesce($essential, false),
  criticality: coalesce($criticality, 0), due_at: $due_at, due_kind: coalesce($due_kind, 'none'),
  lead_days: $lead_days, cadence: $cadence, days: $days, rrule: $rrule, next_due_at: $next_due_at,
  anchor: $anchor, offset_min: $offset_min,
  window_start: $window_start, window_end: $window_end, target_per_period: $target_per_period,
  done_criteria: $done_criteria, progress: $progress, progress_target: $progress_target,
  progress_unit: $progress_unit,
  waiting_on: $waiting_on, wake_at: $wake_at, key: $key, qty: $qty, nudge_rule: $nudge_rule,
  starts_at: $starts_at, ends_at: $ends_at,
  visibility: coalesce($visibility, area.default_visibility, 'normal'), source: coalesce($source, 'user'),
  category: $category, created_at: $now, updated_at: $now})
CREATE (c)-[:FROM]->(src)
FOREACH (_ IN CASE WHEN {normal: 0, private: 1, vault: 2}[c.visibility]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                 THEN [1] ELSE [] END | SET src.visibility = c.visibility)
FOREACH (a IN CASE WHEN area IS NULL THEN [] ELSE [area] END | CREATE (c)-[:IN_AREA]->(a))
FOREACH (p IN CASE WHEN parent IS NULL THEN [] ELSE [parent] END | CREATE (c)-[:SERVES]->(p))
WITH c
CALL (c) {
  UNWIND coalesce($people, []) AS pr
  MATCH (p:Person {id: pr.id})
  CREATE (c)-[:INVOLVES {role: pr.role}]->(p)
}
CALL (c) { UNWIND coalesce($resolves_ids, []) AS rid
           MATCH (o:Obstacle {id: rid}) CREATE (c)-[:RESOLVES]->(o) }
RETURN c.id AS id
```
**Template layer:** the graph keeps one `:Commitment`, but the agent sees W03 as three lean entry points with only
the parameters each scale uses: **W03a** action / outcome / curiosity, **W03b** habit (`days`/`rrule`, window,
anchor), **W03c** appointment (`starts_at`, `ends_at`). All three run this statement. That stops `due_at` being
confused with `starts_at`, or a `cadence` landing on an action.

These are all (D′.1): `rrule`, `next_due_at`; `anchor`, `offset_min`; `category`; `progress*`; `qty`;
`nudge_rule`; `starts_at` and `ends_at`. Unset parameters are simply not stored.

### W04 plan the first step for a hard deadline (§7.6; also the brief sweep after R36)
```cypher
MATCH (c:Commitment {id: $cid})
CALL () { MATCH (s:Situation) WHERE s.expires_at > $now
          RETURN collect(s.slot + '=' + s.value) AS slots }
SET c.next_nudge_at = $step_at, c.updated_at = $now
CREATE (m:Move {id: randomUUID(), title: 'remind: ' + $step, action: 'remind', origin: 'noticed',
  reason: $step, snapshot_slots: slots, outcome: 'pending', at: $now, due_at: $step_at,
  visibility: c.visibility, source: 'jarvis', created_at: $now, updated_at: $now})
CREATE (m)-[:ABOUT]->(c)
RETURN m.id AS move_id
```
`Move.due_at` is (D′.1).

### W05 obstacle
```cypher
MATCH (src:Event {id: $event_id})
OPTIONAL MATCH (area:Commitment {slug: $area, scale: 'standard'})
CREATE (o:Obstacle {id: randomUUID(), title: $title, body: $body, status: 'open',
  severity: coalesce($severity, 1), visibility: coalesce($visibility, area.default_visibility, 'normal'),
  source: 'user', created_at: $now, updated_at: $now})
CREATE (o)-[:FROM]->(src)
FOREACH (_ IN CASE WHEN {normal: 0, private: 1, vault: 2}[o.visibility]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                 THEN [1] ELSE [] END | SET src.visibility = o.visibility)
FOREACH (a IN CASE WHEN area IS NULL THEN [] ELSE [area] END | CREATE (o)-[:IN_AREA]->(a))
WITH o
CALL (o) {
  UNWIND coalesce($blocks_ids, []) AS bid
  MATCH (c:Commitment {id: bid})
  CREATE (o)-[:BLOCKS]->(c)
}
RETURN o.id AS id
```

### W06 protocol
```cypher
MATCH (src {id: $from_id}) WHERE src:Event OR src:Lesson
OPTIONAL MATCH (area:Commitment {slug: $area, scale: 'standard'})
CREATE (p:Protocol {id: randomUUID(), title: $title, body: $body, steps: $steps,
  status: coalesce($status, 'trying'), version: 1,
  visibility: coalesce($visibility, area.default_visibility, 'normal'),
  source: coalesce($source, 'user'), created_at: $now, updated_at: $now})
CREATE (p)-[:FROM]->(src)
FOREACH (_ IN CASE WHEN {normal: 0, private: 1, vault: 2}[p.visibility]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                 THEN [1] ELSE [] END | SET src.visibility = p.visibility)
FOREACH (a IN CASE WHEN area IS NULL THEN [] ELSE [area] END | CREATE (p)-[:IN_AREA]->(a))
WITH p
CALL (p) { UNWIND coalesce($guides_ids, []) AS gid
           MATCH (c:Commitment {id: gid}) CREATE (p)-[:GUIDES]->(c) }
CALL (p) { UNWIND coalesce($resolves_ids, []) AS rid
           MATCH (o:Obstacle {id: rid}) CREATE (p)-[:RESOLVES]->(o) }
CALL (p) { UNWIND coalesce($uses, []) AS u
           MATCH (t:Thing {id: u.id}) CREATE (p)-[:USES {role: u.role}]->(t) }
CALL (p) { UNWIND coalesce($people, []) AS pr
           MATCH (h:Person {id: pr.id}) CREATE (p)-[:INVOLVES {role: pr.role}]->(h) }
RETURN p.id AS id
```

### W07 refine a protocol in place (added or corrected steps that don't change the approach)
```cypher
MATCH (p:Protocol {id: $pid})
OPTIONAL MATCH (src:Event {id: $event_id})
SET p.steps = CASE WHEN $replace_steps IS NOT NULL THEN $replace_steps
                   ELSE coalesce(p.steps, []) + coalesce($add_steps, []) END,
    p.status = coalesce($status, p.status), p.updated_at = $now
FOREACH (e IN CASE WHEN src IS NULL THEN [] ELSE [src] END | MERGE (p)-[:FROM]->(e))
FOREACH (x IN CASE WHEN src IS NOT NULL
                    AND {normal: 0, private: 1, vault: 2}[coalesce(p.visibility, 'normal')]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                   THEN [src] ELSE [] END | SET x.visibility = p.visibility)
RETURN p.title, p.steps, p.status
```

### W08 supersede (the new node already exists; any label)
```cypher
MATCH (new {id: $new_id}), (old {id: $old_id})
WHERE labels(new) = labels(old) AND old.archived_at IS NULL AND new <> old
CREATE (new)-[:SUPERSEDES]->(old)
SET old.archived_at = $now, old.updated_at = $now,
    new.version = CASE WHEN new:Protocol THEN coalesce(old.version, 1) + 1 ELSE new.version END
RETURN new.id, old.id
```

### W09 principle (kb's own, or held by someone else)
```cypher
MATCH (src:Event {id: $event_id})
OPTIONAL MATCH (area:Commitment {slug: $area, scale: 'standard'})
OPTIONAL MATCH (holder:Person {id: $holder_id})
CREATE (pr:Principle {id: randomUUID(), title: $title, body: $body, kind: $kind,
  strength: coalesce($strength, 0.7), scope_category: $scope_category,
  visibility: coalesce($visibility, area.default_visibility, 'normal'), source: 'user',
  created_at: $now, updated_at: $now})
CREATE (pr)-[:FROM]->(src)
FOREACH (_ IN CASE WHEN {normal: 0, private: 1, vault: 2}[pr.visibility]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                 THEN [1] ELSE [] END | SET src.visibility = pr.visibility)
FOREACH (a IN CASE WHEN area IS NULL THEN [] ELSE [area] END | CREATE (pr)-[:IN_AREA]->(a))
FOREACH (h IN CASE WHEN holder IS NULL THEN [] ELSE [holder] END |
  CREATE (pr)-[:INVOLVES {role: 'holder'}]->(h))
WITH pr
CALL (pr) {
  UNWIND coalesce($governs_ids, []) AS gid
  MATCH (t {id: gid}) WHERE t:Commitment OR t:Thing
  CREATE (pr)-[:GOVERNS]->(t)
}
CALL (pr) {
  UNWIND coalesce($stances, []) AS st
  MATCH (other:Principle {id: st.id})
  CREATE (pr)-[:ABOUT {stance: st.stance}]->(other)
}
RETURN pr.id AS id
```
`scope_category` is (D′.1). `ABOUT {stance}` from a Principle is (D′.1).

### W10 dynamic (world rules are active at once; self rules start as a hypothesis)
```cypher
MATCH (src {id: $from_id}) WHERE src:Event OR src:Move OR src:Lesson
OPTIONAL MATCH (area:Commitment {slug: $area, scale: 'standard'})
CREATE (d:Dynamic {id: randomUUID(), title: $when + ' → ' + $then, when: $when, then: $then,
  scope: $scope, when_slots: coalesce($when_slots, []), when_after: $when_after,
  when_before: $when_before, rrule: $rrule, confirmed: coalesce($confirmed, false),
  confidence: coalesce($confidence, 0.3),
  status: CASE WHEN $scope = 'world' OR coalesce($confirmed, false) THEN 'active' ELSE 'hypothesis' END,
  visibility: coalesce($visibility, area.default_visibility, 'normal'), source: coalesce($source, 'user'),
  created_at: $now, updated_at: $now})
CREATE (d)-[:FROM]->(src)
FOREACH (_ IN CASE WHEN {normal: 0, private: 1, vault: 2}[d.visibility]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                 THEN [1] ELSE [] END | SET src.visibility = d.visibility)
FOREACH (a IN CASE WHEN area IS NULL THEN [] ELSE [area] END | CREATE (d)-[:IN_AREA]->(a))
WITH d
CALL (d) { UNWIND coalesce($governs_ids, []) AS gid
           MATCH (t {id: gid}) WHERE t:Commitment OR t:Thing CREATE (d)-[:GOVERNS]->(t) }
RETURN d.id AS id, d.status AS status
```
`rrule` is (D′.1), used for the release cadence.

### W11 add evidence to a dynamic, promote it when the bar is met
```cypher
MATCH (d:Dynamic {id: $did})
MATCH (ev {id: $evidence_id}) WHERE ev:Event OR ev:Move OR ev:Lesson
MERGE (d)-[:FROM]->(ev)
WITH d
SET d.confirmed = coalesce($confirmed, d.confirmed),
    d.status = CASE WHEN d.status = 'hypothesis'
                     AND (coalesce(d.confirmed, false) OR COUNT { (d)-[:FROM]->() } >= 3)
                    THEN 'active' ELSE d.status END,
    d.updated_at = $now
RETURN d.status, COUNT { (d)-[:FROM]->() } AS evidence
```

### W12 lesson (an experience)
```cypher
MATCH (src:Event {id: $event_id})
OPTIONAL MATCH (area:Commitment {slug: $area, scale: 'standard'})
CREATE (l:Lesson {id: randomUUID(), title: $insight, body: $story, happened_at: $happened_at,
  when_text: $when_text, when_certainty: $when_certainty, feeling: $feeling,
  context_slots: coalesce($context_slots, []),
  visibility: coalesce($visibility, area.default_visibility, 'normal'), source: 'user',
  created_at: $now, updated_at: $now})
CREATE (l)-[:FROM]->(src)
FOREACH (_ IN CASE WHEN {normal: 0, private: 1, vault: 2}[l.visibility]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                 THEN [1] ELSE [] END | SET src.visibility = l.visibility)
FOREACH (a IN CASE WHEN area IS NULL THEN [] ELSE [area] END | CREATE (l)-[:IN_AREA]->(a))
WITH l
CALL (l) { UNWIND coalesce($about_ids, []) AS aid MATCH (t {id: aid}) CREATE (l)-[:ABOUT]->(t) }
CALL (l) { UNWIND coalesce($people, []) AS pr
           MATCH (p:Person {id: pr.id}) CREATE (l)-[:INVOLVES {role: pr.role}]->(p) }
RETURN l.id AS id
```
`context_slots` is (D′.1).

### W13 fact
```cypher
MATCH (src:Event {id: $event_id})
OPTIONAL MATCH (area:Commitment {slug: $area, scale: 'standard'})
CREATE (f:Fact {id: randomUUID(), title: $title, body: $body, confidence: coalesce($confidence, 0.9),
  visibility: coalesce($visibility, area.default_visibility, 'normal'), source: coalesce($source, 'user'),
  created_at: $now, updated_at: $now})
CREATE (f)-[:FROM]->(src)
FOREACH (_ IN CASE WHEN {normal: 0, private: 1, vault: 2}[f.visibility]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                 THEN [1] ELSE [] END | SET src.visibility = f.visibility)
FOREACH (a IN CASE WHEN area IS NULL THEN [] ELSE [area] END | CREATE (f)-[:IN_AREA]->(a))
WITH f
CALL (f) { UNWIND coalesce($about_ids, []) AS aid MATCH (t {id: aid}) CREATE (f)-[:ABOUT]->(t) }
RETURN f.id AS id
```

### W14 person upsert (after R39)
```cypher
MERGE (p:Person {id: coalesce($person_id, randomUUID())})
ON CREATE SET p.title = $name, p.aliases = coalesce($aliases, []), p.relation = $relation,
  p.visibility = coalesce($visibility, 'normal'), p.source = 'user', p.created_at = $now
SET p += coalesce($props, {}), p.updated_at = $now,
    p.aliases = apoc.coll.toSet(coalesce(p.aliases, []) + coalesce($add_aliases, []))
WITH p
OPTIONAL MATCH (src:Event {id: $event_id})
FOREACH (e IN CASE WHEN src IS NULL THEN [] ELSE [src] END | MERGE (e)-[:ABOUT]->(p))
FOREACH (x IN CASE WHEN src IS NOT NULL
                    AND {normal: 0, private: 1, vault: 2}[coalesce(p.visibility, 'normal')]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                   THEN [src] ELSE [] END | SET x.visibility = p.visibility)
RETURN p.id AS id
```
`$props` holds **flat scalars only**: `waist_in: 34`, `pronouns: 'they/them'`.

### W15 thing upsert (items, places, tools, cards, devices, sources)
```cypher
MERGE (t:Thing {id: coalesce($thing_id, randomUUID())})
ON CREATE SET t.title = $title, t.kind = $kind, t.owned = coalesce($owned, false),
  t.visibility = coalesce($visibility, 'normal'), t.source = 'user', t.created_at = $now
SET t += coalesce($props, {}), t.updated_at = $now
WITH t
OPTIONAL MATCH (parent:Thing {id: $part_of_id})
FOREACH (x IN CASE WHEN parent IS NULL THEN [] ELSE [parent] END | MERGE (t)-[:PART_OF]->(x))
WITH t
OPTIONAL MATCH (src:Event {id: $event_id})
FOREACH (e IN CASE WHEN src IS NULL THEN [] ELSE [src] END | MERGE (e)-[:ABOUT]->(t))
FOREACH (x IN CASE WHEN src IS NOT NULL
                    AND {normal: 0, private: 1, vault: 2}[coalesce(t.visibility, 'normal')]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                   THEN [src] ELSE [] END | SET x.visibility = t.visibility)
RETURN t.id AS id
```
`$props` holds flat scalars: `model`, `canonical_url`, `category`, `tags`, `spec_width_cm`,
`spec_inner_depth_cm`, `spec_drain_cm`, `annual_min_spend_inr`. Lists of structured rows (menu lines, card benefit
rules) are child nodes, never a property: a menu line is a Quote at the counter (W16); a card benefit rule is a Fact
`ABOUT` the card (W13).

### W16 quote (a price seen, a menu line, availability)
```cypher
MATCH (item:Thing {id: $item_id})
OPTIONAL MATCH (place:Thing {id: $place_id})
CREATE (q:Quote {id: randomUUID(), title: item.title + ' @ ' + coalesce(place.title, '?'),
  price: toFloat($price), currency: coalesce($currency, 'INR'), qty: $qty, unit: $unit,
  base_unit: $base_unit,
  unit_price: CASE WHEN $price IS NOT NULL AND $qty_in_base > 0
                  THEN toFloat($price) / $qty_in_base ELSE null END,
  at: $now, available: coalesce($available, true), offers: coalesce($offers, []),
  url: $url, bought: coalesce($bought, false), size_note: $size_note, quality: $quality,
  visibility: 'normal', source: 'user', created_at: $now, updated_at: $now})
CREATE (q)-[:USES {role: 'item'}]->(item)
FOREACH (p IN CASE WHEN place IS NULL THEN [] ELSE [place] END | CREATE (q)-[:USES {role: 'place'}]->(p))
WITH q
OPTIONAL MATCH (src:Event {id: $event_id})
FOREACH (e IN CASE WHEN src IS NULL THEN [] ELSE [src] END | CREATE (q)-[:FROM]->(e))
RETURN q.id, q.unit_price
```
`$qty_in_base` is the quantity in base units (500 g → 5 for `100g`). `size_note` and `quality` are (D′.1). Availability on the spot ("that dish is sold out") is a Quote with `available: false` and no price.

### W17 add to the shopping list
```cypher
MATCH (src:Event {id: $event_id})
MATCH (area:Commitment {slug: $area, scale: 'standard'})
MATCH (item:Thing {id: $item_id})
OPTIONAL MATCH (trip:Commitment {id: $list_id})
CREATE (a:Commitment {id: randomUUID(), title: 'Buy ' + item.title, body: $why, scale: 'action',
  status: 'active', criticality: coalesce($criticality, 0), due_at: $due_at,
  due_kind: coalesce($due_kind, 'none'), qty: $qty,
  visibility: coalesce($visibility, area.default_visibility, 'normal'),
  source: 'user', created_at: $now, updated_at: $now})
CREATE (a)-[:FROM]->(src)
FOREACH (_ IN CASE WHEN {normal: 0, private: 1, vault: 2}[a.visibility]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                 THEN [1] ELSE [] END | SET src.visibility = a.visibility)
CREATE (a)-[:IN_AREA]->(area)
CREATE (a)-[:USES {role: 'item'}]->(item)
FOREACH (t IN CASE WHEN trip IS NULL THEN [] ELSE [trip] END | CREATE (a)-[:SERVES]->(t))
WITH a
CALL (a) { UNWIND coalesce($resolves_ids, []) AS rid
           MATCH (o:Obstacle {id: rid}) CREATE (a)-[:RESOLVES]->(o) }
RETURN a.id AS id
```
The area follows what the purchase serves: bin liners go in `supplies`, a gift for a parent in `family`. R19 finds every
buy action through `USES{item}`, whatever its area.

### W18 attempt (only when kb says so)
```cypher
MATCH (c:Commitment {id: $cid})
OPTIONAL MATCH (src:Event {id: $event_id})
FOREACH (x IN CASE WHEN src IS NOT NULL
                    AND {normal: 0, private: 1, vault: 2}[coalesce(c.visibility, 'normal')]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                   THEN [src] ELSE [] END | SET x.visibility = c.visibility)
MERGE (e:Event {key: c.id + '|' + toString($date) + coalesce('|' + $run, '')})
ON CREATE SET e.id = randomUUID(), e.created_at = $now, e.source = 'user', e.visibility = c.visibility
SET e.type = $outcome, e.title = c.title + ': ' + $outcome + coalesce(' (' + $note + ')', ''),
    e.at = $now, e.updated_at = $now
MERGE (e)-[:ABOUT]->(c)
WITH c, e, toString($date) + coalesce('|' + $run, '') AS run_key
SET c.recent_runs = apoc.coll.sort(
                      [r IN coalesce(c.recent_runs, []) WHERE NOT r STARTS WITH run_key + '|']
                      + [run_key + '|' + $outcome])[-14..],
    c.next_due_at = coalesce($next_due_at, c.next_due_at),
    c.status = CASE WHEN c.scale <> 'habit' AND $outcome = 'done' THEN 'done' ELSE c.status END,
    c.done_at = CASE WHEN c.scale <> 'habit' AND $outcome = 'done' THEN $now ELSE c.done_at END,
    c.updated_at = $now
RETURN e.id, c.recent_runs,
       [(c)-[:RESOLVES]->(o:Obstacle) WHERE o.status <> 'resolved' | o {.id, .title}] AS ask_about_obstacles
```
`$outcome` is one of done / skipped / missed, plus (D′.1) partial / unsure. After a `done`, any open Obstacle the
Commitment RESOLVES comes back in `ask_about_obstacles`: Jarvis asks once whether it's eased or gone, then runs
W34. Buying a stool doesn't prove the reach problem is solved. `$run` is optional: set it
(`am`, `pm`) for habits that run more than once a day, so each run gets its own key. Backfilling an earlier date
stays in order because the list is sorted before it's cut to 14. `$next_due_at` comes from the date helper,
never from the model's own calendar arithmetic.

### W19 status change (done, waiting, dropped, back to active)
```cypher
MATCH (c:Commitment {id: $cid})
OPTIONAL MATCH (src:Event {id: $event_id})
SET c.status = $status,
    c.waiting_on = CASE WHEN $status = 'waiting' THEN $waiting_on ELSE null END,
    c.wake_at = CASE WHEN $status = 'waiting' THEN $wake_at ELSE null END,
    c.probe_every_days = CASE WHEN $status = 'waiting' THEN coalesce($probe_every_days, c.probe_every_days)
                              ELSE null END,
    c.done_at = CASE WHEN $status IN ['done', 'dropped', 'lapsed'] THEN $now ELSE null END,
    c.updated_at = $now
FOREACH (e IN CASE WHEN src IS NULL THEN [] ELSE [src] END | MERGE (e)-[:ABOUT]->(c))
FOREACH (x IN CASE WHEN src IS NOT NULL
                    AND {normal: 0, private: 1, vault: 2}[coalesce(c.visibility, 'normal')]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                   THEN [src] ELSE [] END | SET x.visibility = c.visibility)
WITH c
CALL (c) {
  OPTIONAL MATCH (p:Person {id: $waiting_on_person})
  FOREACH (x IN CASE WHEN p IS NULL THEN [] ELSE [p] END |
    MERGE (c)-[:INVOLVES {role: 'waiting_on'}]->(x))
}
RETURN c.title, c.status, c.wake_at
```
`probe_every_days` is (D′.1).

### W20 decline ("stop coaching me about X", §7.5)
```cypher
MATCH (c:Commitment {id: $cid})
MATCH (src:Event {id: $event_id})
OPTIONAL MATCH (c)-[:IN_AREA]->(area)
SET c.status = 'declined', c.declined_reason = $reason, c.declined_at = $now, c.updated_at = $now,
    c.next_nudge_at = null, c.nudge_rule = null
WITH c, src, area
CALL (c) { MATCH (pm:Move {outcome: 'pending'})-[:ABOUT]->(c) SET pm.outcome = 'dismissed', pm.updated_at = $now }
CREATE (d:Event {id: randomUUID(), type: 'decline', title: 'Declined help: ' + c.title, at: $now,
  visibility: c.visibility, source: 'user', created_at: $now, updated_at: $now})
CREATE (d)-[:ABOUT]->(c)
CREATE (b:Principle {id: randomUUID(), kind: 'boundary', strength: 1.0,
  title: 'No coaching on: ' + c.title, body: $reason, visibility: c.visibility,
  scope_category: coalesce($scope_category, c.category),
  source: 'user', created_at: $now, updated_at: $now})
CREATE (b)-[:GOVERNS]->(c)
CREATE (b)-[:FROM]->(src)
FOREACH (a IN CASE WHEN area IS NULL THEN [] ELSE [area] END | CREATE (b)-[:IN_AREA]->(a))
RETURN c.status, b.id
```

### W21 log a move (Jarvis spoke unprompted, or held a qualified suggestion)
```cypher
MATCH (t {id: $target_id})
CALL () { MATCH (s:Situation) WHERE s.expires_at > $now
          RETURN collect(s.slot + '=' + s.value) AS slots }
CREATE (m:Move {id: randomUUID(), title: $action + ': ' + coalesce(t.title, ''), action: $action,
  origin: $origin, reason: $reason, snapshot_slots: slots, outcome: 'pending', at: $now,
  due_at: $ask_at, visibility: coalesce(t.visibility, 'normal'), source: 'jarvis',
  created_at: $now, updated_at: $now})
CREATE (m)-[:ABOUT]->(t)
WITH m, t
SET t.last_nudged_at = CASE WHEN t:Commitment AND $action <> 'hold' THEN $now ELSE t.last_nudged_at END,
    t.nudge_count = CASE WHEN t:Commitment AND $action <> 'hold'
                         THEN coalesce(t.nudge_count, 0) + 1 ELSE t.nudge_count END
RETURN m.id AS move_id
```
A Move is logged for every item Jarvis chooses to raise in a prompted brief or check-in too
(`origin: 'prompted'`, `action: 'check-in'`), so the cooldown advances. An open question for kb ("which other days are you in the office?") is a Move with `action: 'seek-context'`, outcome
`pending` and `due_at` set to when to ask.

### W22 move outcome (and snooze)
```cypher
MATCH (m:Move {id: $move_id})
SET m.outcome = $outcome, m.updated_at = $now
WITH m
OPTIONAL MATCH (m)-[:ABOUT]->(c:Commitment)
FOREACH (x IN CASE WHEN c IS NOT NULL AND $outcome = 'snoozed' THEN [c] ELSE [] END |
  SET x.snooze_until = $snooze_until, x.updated_at = $now)
FOREACH (x IN CASE WHEN c IS NOT NULL AND c.status = 'waiting' AND $outcome <> 'pending'
                   THEN [c] ELSE [] END |
  SET x.last_probed_at = $now)
RETURN m.outcome
```

### W23 make private / vault (propagates to the source Event)
```cypher
WITH {normal: 0, private: 1, vault: 2} AS rank
MATCH (n {id: $node_id})
SET n.visibility = $visibility, n.updated_at = $now
WITH n, rank
OPTIONAL MATCH (n)-[:FROM]->(e:Event)
FOREACH (x IN CASE WHEN e IS NOT NULL
                    AND rank[$visibility] > rank[coalesce(e.visibility, 'normal')]
                   THEN [e] ELSE [] END |
  SET x.visibility = $visibility, x.updated_at = $now)
RETURN n.id, count(e) AS events_checked
```

### W24 kb's profile
```cypher
MATCH (me:Person {id: 'me'})
SET me += $props, me.updated_at = $now
WITH me
OPTIONAL MATCH (src:Event {id: $event_id})
FOREACH (e IN CASE WHEN src IS NULL THEN [] ELSE [src] END | MERGE (e)-[:ABOUT]->(me))
FOREACH (x IN CASE WHEN src IS NOT NULL
                    AND {normal: 0, private: 1, vault: 2}[coalesce(me.visibility, 'normal')]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                   THEN [src] ELSE [] END | SET x.visibility = me.visibility)
RETURN me {.title, .pronouns, .timezone, .language}
```

### W25 lapse sweep (run by brief and check-in)
```cypher
MATCH (c:Commitment {status: 'active', due_kind: 'hard'})
WHERE c.archived_at IS NULL AND c.due_at < $now AND c.scale IN ['action', 'outcome']
SET c.status = 'lapsed', c.done_at = $now, c.updated_at = $now
CREATE (e:Event {id: randomUUID(), type: 'missed', title: 'Deadline passed: ' + c.title,
  at: $now, visibility: c.visibility, source: 'jarvis', created_at: $now, updated_at: $now})
CREATE (e)-[:ABOUT]->(c)
RETURN c.id, c.title
```

### W26 retract a belief ("delete the 'wants to be healthier' belief")
```cypher
MATCH (n {id: $node_id})
WHERE n:Principle OR n:Dynamic OR n:Fact OR n:Lesson OR n:Commitment
SET n.archived_at = $now, n.updated_at = $now,
    n.status = CASE WHEN n:Dynamic THEN 'retired'
                    WHEN n:Commitment THEN 'dropped' ELSE n.status END
RETURN n.id, head(labels(n)) AS type,
       [(ch:Commitment)-[:SERVES]->(n) WHERE ch.archived_at IS NULL | ch {.id, .title}] AS children_to_ask_about
```
Permanent removal only on an explicit "delete it for good", after confirming. This is the one destructive template:
`MATCH (n {id: $node_id}) DETACH DELETE n`.

### W27 edit fields in place (criticality, due date, office days, …)
`id`, `created_at` and `slug` never change; `visibility` changes only through W23. `scale` changes only by creating
the new shape (W03a/b/c) and superseding the old node (W08), so the shape rules run.
```cypher
MATCH (n {id: $node_id})
WHERE NOT n:Schema AND NOT n:Query
SET n += apoc.map.removeKeys($changes, ['id', 'created_at', 'visibility', 'slug', 'scale']), n.updated_at = $now
WITH n
OPTIONAL MATCH (src:Event {id: $event_id})
FOREACH (e IN CASE WHEN src IS NULL THEN [] ELSE [src] END | MERGE (e)-[:ABOUT]->(n))
FOREACH (x IN CASE WHEN src IS NOT NULL
                    AND {normal: 0, private: 1, vault: 2}[coalesce(n.visibility, 'normal')]
                      > {normal: 0, private: 1, vault: 2}[coalesce(src.visibility, 'normal')]
                   THEN [src] ELSE [] END | SET x.visibility = n.visibility)
RETURN n {.*}
```

### W28 link two existing nodes (any edge in the closed set except IN_AREA and SUPERSEDES)
```cypher
MATCH (a {id: $from_id}), (b {id: $to_id})
WHERE $type IN ['SERVES', 'BLOCKS', 'RESOLVES', 'GUIDES', 'DEPENDS_ON', 'GOVERNS', 'USES',
                'PART_OF', 'INVOLVES', 'FROM', 'ABOUT']
CALL apoc.merge.relationship(a, $type, coalesce($props, {}), {}, b, {}) YIELD rel
RETURN type(rel), a.title, b.title
```
The check script enforces each edge's domain and range.

### W29 move to another area
```cypher
MATCH (n {id: $node_id})
MATCH (area:Commitment {slug: $area, scale: 'standard'})
OPTIONAL MATCH (n)-[old:IN_AREA]->()
WITH n, area, collect(old) AS olds
FOREACH (r IN olds | DELETE r)
CREATE (n)-[:IN_AREA]->(area)
SET n.updated_at = $now
WITH n, area, {normal: 0, private: 1, vault: 2} AS rank
FOREACH (_ IN CASE WHEN rank[coalesce(area.default_visibility, 'normal')] > rank[coalesce(n.visibility, 'normal')]
                   THEN [1] ELSE [] END | SET n.visibility = area.default_visibility)
WITH n, area, rank
OPTIONAL MATCH (n)-[:FROM]->(e:Event)
FOREACH (x IN CASE WHEN e IS NOT NULL AND rank[n.visibility] > rank[coalesce(e.visibility, 'normal')]
                   THEN [e] ELSE [] END | SET x.visibility = n.visibility)
RETURN n.title, area.title, n.visibility, count(e) AS events_checked
```

### W30 new sub-standard, and the review stamp
```cypher
MATCH (top:Commitment {slug: $parent_slug, scale: 'standard'})
MERGE (s:Commitment {slug: $slug})
ON CREATE SET s.id = randomUUID(), s.title = $title, s.scale = 'standard', s.status = 'active',
  s.standard = $standard, s.charter = $charter, s.trust = coalesce($trust, top.trust),
  s.review_every_days = coalesce($review_every_days, 7),
  s.default_visibility = coalesce($default_visibility, 'normal'),
  s.visibility = 'normal', s.source = 'user', s.created_at = $now
SET s.updated_at = $now
MERGE (s)-[:SERVES]->(top)
RETURN s.id
```
`default_visibility` is (D′.1). Review stamp, after a weekly review:
```cypher
MATCH (s:Commitment {slug: $slug, scale: 'standard'})
SET s.last_reviewed_at = $now, s.updated_at = $now
RETURN s.title
```

### W31 merge duplicate people
```cypher
MATCH (keep:Person {id: $keep_id}), (dup:Person {id: $dup_id})
WHERE keep <> dup AND dup.id <> 'me'
SET keep.aliases = apoc.coll.toSet(coalesce(keep.aliases, []) + coalesce(dup.aliases, []) + [dup.title])
WITH keep, dup
CALL apoc.refactor.mergeNodes([keep, dup], {properties: 'discard', mergeRels: true}) YIELD node
RETURN node.id, node.aliases
```

### W32 bulk filing after "review this chat and save everything"
There's no new template. It's one transaction:
1. W01 once per distinct statement. Not once per chat, so evidence stays fine-grained.
2. R40 for each idea.
3. The matching create or update templates.
4. R30 on the new ids, to show kb what was stored.

### W33 ledger entry (phase 2)
```cypher
MATCH (src:Event {id: $event_id})
OPTIONAL MATCH (p:Person {id: $counterparty_id})
OPTIONAL MATCH (card:Thing {id: $card_id, kind: 'card'})
CREATE (t:Transaction {id: randomUUID(), title: $title, amount: toFloat($amount),
  currency: coalesce($currency, 'INR'), direction: $direction, at: $at, due_at: $due_at,
  settled: coalesce($settled, false), visibility: 'normal', source: 'user',
  created_at: $now, updated_at: $now})
CREATE (t)-[:FROM]->(src)
FOREACH (x IN CASE WHEN p IS NULL THEN [] ELSE [p] END | CREATE (t)-[:INVOLVES {role: 'with'}]->(x))
FOREACH (x IN CASE WHEN card IS NULL THEN [] ELSE [card] END | CREATE (t)-[:USES {role: 'tool'}]->(x))
RETURN t.id
```
`direction`: paid / received / lent / owed_to_me / owed_by_me. An EMI is a habit-like Commitment with
`rrule: FREQ=MONTHLY` that creates one Transaction per payment.

### W34 obstacle status (eased / resolved / reopened)
```cypher
MATCH (o:Obstacle {id: $oid})
OPTIONAL MATCH (src:Event {id: $event_id})
SET o.status = $status,
    o.resolved_at = CASE WHEN $status = 'resolved' THEN $now ELSE null END,
    o.updated_at = $now
FOREACH (e IN CASE WHEN src IS NULL THEN [] ELSE [src] END | MERGE (e)-[:ABOUT]->(o))
RETURN o.title, o.status, [(o)-[:BLOCKS]->(c:Commitment) | c.title] AS was_blocking
```

## 3. Read templates

### R01 J1: current situation
```cypher
MATCH (s:Situation)
WHERE s.expires_at > $now AND s.visibility = 'normal'
RETURN s.slot AS slot, s.value AS value, s.note AS note, s.expires_at AS until
```

### R02 CQ2: today, essentials first
Tiers:
- **0:** today's appointments, as fixed blocks
- **1:** essential habits due and not yet attempted
- **2:** hard deadlines inside their lead time
- **3:** critical items
- **4:** other habits due
- **5:** soft items, top `$soft_n` only

A habit is due when its `next_due_at` is today or earlier (weekly-only habits without one fall back to `days`). An
anchored habit takes its window from today's transition; before that it shows as "after wake".
```cypher
MATCH (c:Commitment)
WHERE c.archived_at IS NULL AND c.visibility IN ['normal', 'private']
  AND c.status = 'active' AND c.scale IN ['appointment', 'habit', 'action', 'outcome']
  AND (c.wake_at IS NULL OR c.wake_at <= $now)
  AND (c.snooze_until IS NULL OR c.snooze_until <= $now)
OPTIONAL MATCH (c)-[:IN_AREA]->(a:Commitment)
CALL (c) {
  OPTIONAL MATCH (tr:Event {type: 'transition', value: c.anchor})
  WHERE c.anchor IS NOT NULL AND date(coalesce(tr.when_from, tr.at)) = $today
  RETURN max(coalesce(tr.when_from, tr.at)) AS anchor_at
}
WITH c, a, anchor_at, c.id + '|' + toString($today) AS day_prefix,
     CASE WHEN c.anchor IS NOT NULL AND anchor_at IS NOT NULL
          THEN localtime(anchor_at + duration({minutes: coalesce(c.offset_min, 0)}))
          ELSE c.window_start END AS eff_start
WITH c, a, anchor_at, eff_start,
     (c.scale = 'habit'
      AND ( (c.next_due_at IS NOT NULL AND date(c.next_due_at) <= $today)
         OR (c.next_due_at IS NULL AND $today.dayOfWeek IN coalesce(c.days, [])) )
      AND NOT EXISTS { MATCH (e:Event)
                       WHERE (e.key = day_prefix OR e.key STARTS WITH day_prefix + '|')
                         AND e.type IN ['done', 'skipped', 'missed'] }) AS habit_due
WITH c, a, anchor_at, eff_start, CASE
  WHEN c.scale = 'appointment' AND date(c.starts_at) = $today THEN 0
  WHEN habit_due AND c.essential THEN 1
  WHEN c.due_kind = 'hard' AND c.due_at <= $now + duration({days: coalesce(c.lead_days, 1)}) THEN 2
  WHEN c.criticality = 3 AND c.scale <> 'appointment' THEN 3
  WHEN habit_due THEN 4
  WHEN c.scale IN ['action', 'outcome'] AND coalesce(c.due_kind, 'none') <> 'hard' THEN 5
END AS tier
WHERE tier IS NOT NULL
WITH tier, c, a, anchor_at, eff_start
ORDER BY tier, coalesce(c.criticality, 0) DESC, c.starts_at, eff_start, c.due_at
WITH tier, collect({id: c.id, title: c.title, scale: c.scale,
                    starts_at: c.starts_at, ends_at: c.ends_at, due_at: c.due_at,
                    window: CASE WHEN c.anchor IS NOT NULL AND anchor_at IS NULL
                                 THEN ['after ' + c.anchor, null]
                                 ELSE [eff_start, c.window_end] END,
                    area: a.title}) AS items
RETURN tier, CASE WHEN tier = 5 THEN items[0..$soft_n] ELSE items END AS items
ORDER BY tier
```

### R03 CQ3: what did I miss, and what does it break?
Includes deadlines the brief lapsed today, so they don't vanish from "missed".
```cypher
MATCH (c:Commitment)
WHERE c.archived_at IS NULL AND c.visibility IN ['normal', 'private']
WITH c, c.id + '|' + toString($today) AS day_prefix
WHERE (c.status = 'lapsed' AND date(c.done_at) >= $today)
   OR (c.status = 'active' AND c.scale IN ['action', 'outcome'] AND c.due_at IS NOT NULL AND c.due_at < $now)
   OR (c.status = 'active' AND c.scale = 'habit'
       AND ( (c.next_due_at IS NOT NULL AND date(c.next_due_at) <= $today)
          OR (c.next_due_at IS NULL AND $today.dayOfWeek IN coalesce(c.days, [])) )
       AND ( (c.window_end IS NOT NULL AND $local_time > c.window_end
              AND NOT EXISTS { MATCH (e:Event)
                               WHERE e.key = day_prefix OR e.key STARTS WITH day_prefix + '|' })
          OR EXISTS { MATCH (e:Event)
                      WHERE (e.key = day_prefix OR e.key STARTS WITH day_prefix + '|')
                        AND e.type IN ['missed', 'skipped'] } ))
OPTIONAL MATCH (down:Commitment)-[:DEPENDS_ON*1..3]->(c)
WHERE down.archived_at IS NULL AND down.status = 'active' AND down.visibility IN ['normal', 'private']
OPTIONAL MATCH (c)-[:SERVES*1..3]->(up:Commitment)
WHERE up.visibility IN ['normal', 'private']
RETURN c.id AS id, c.title AS missed, c.status AS status, c.due_at AS due_at,
       collect(DISTINCT down.title) AS breaks_downstream,
       collect(DISTINCT up.title) AS threatens
ORDER BY c.due_at
```

### R04 CQ4: which few to check in on (score with cooldown)
Initial formula, to be tuned on real use. Cooldown: 4 h at criticality 3, 12 h at 2, 24 h otherwise. The cooldown
runs from `last_nudged_at`, which W21 sets only when Jarvis actually raised the item, including in a prompted
check-in. A `hold` or a reminder planned for later doesn't start it. Ties are broken by due date, then essential
items, then title. Waiting items come in separately through the probe template (R41).
```cypher
MATCH (c:Commitment)
WHERE c.archived_at IS NULL AND c.visibility IN ['normal', 'private'] AND c.status = 'active'
  AND c.scale IN ['habit','action','outcome']
  AND (c.wake_at IS NULL OR c.wake_at <= $now)
  AND (c.snooze_until IS NULL OR c.snooze_until <= $now)
WITH c, c.last_nudged_at AS last_move
WHERE last_move IS NULL OR last_move < $now - duration({hours:
      CASE coalesce(c.criticality, 0) WHEN 3 THEN 4 WHEN 2 THEN 12 ELSE 24 END})
OPTIONAL MATCH (o:Obstacle {status: 'open'})-[:BLOCKS]->(c)
WITH c, last_move, count(o) AS open_obstacles
WITH c, last_move, open_obstacles,
     coalesce(c.criticality, 0) * 3
   + CASE WHEN c.due_kind = 'hard'
          AND c.due_at < $now + duration({days: coalesce(c.lead_days, 1)}) THEN 4 ELSE 0 END
   + CASE WHEN open_obstacles > 0 THEN 2 ELSE 0 END
   + CASE WHEN c.essential THEN 2 ELSE 0 END
   + CASE WHEN last_move IS NULL THEN 1 ELSE 0 END AS score
RETURN c.id AS id, c.title AS title, score, open_obstacles, last_move
ORDER BY score DESC, c.due_at, c.essential DESC, c.title
LIMIT $n
```

### R05 J2: what is slipping without anyone saying so
```cypher
CALL () {
  MATCH (c:Commitment {scale: 'habit', status: 'active', essential: true})
  WHERE c.archived_at IS NULL AND c.visibility IN ['normal', 'private']
    AND ( (c.next_due_at IS NOT NULL AND date(c.next_due_at) <= $today)
       OR (c.next_due_at IS NULL AND $today.dayOfWeek IN coalesce(c.days, [])) )
    AND (c.window_start IS NULL OR c.window_start <= $local_time)
    AND NOT EXISTS { MATCH (e:Event)
                     WHERE (e.key = c.id + '|' + toString($today)
                            OR e.key STARTS WITH c.id + '|' + toString($today) + '|')
                       AND e.type IN ['done', 'skipped', 'missed'] }
  RETURN 'essential habit not done yet' AS why, c.id AS id, c.title AS title
  UNION
  MATCH (c:Commitment {status: 'active', due_kind: 'hard'})
  WHERE c.archived_at IS NULL AND c.visibility IN ['normal', 'private']
    AND c.due_at > $now AND c.due_at <= $now + duration({days: coalesce(c.lead_days, 1)})
    AND NOT EXISTS { MATCH (m:Move)-[:ABOUT]->(c)
                     WHERE m.action <> 'hold'
                       AND m.at > $now - duration({days: coalesce(c.lead_days, 1)}) }
  RETURN 'hard deadline close, no step taken' AS why, c.id AS id, c.title AS title
  UNION
  MATCH (s:Commitment {scale: 'standard', status: 'active'})
  WHERE s.archived_at IS NULL AND s.review_every_days IS NOT NULL
    AND coalesce(s.last_reviewed_at, s.created_at) < $now - duration({days: s.review_every_days})
  RETURN 'area overdue for review' AS why, s.id AS id, s.title AS title
}
RETURN why, id, title
```

### R06 J3: speak or hold, for a candidate Commitment
Returns the evidence. The decision rule is in the instructions:
- **hold** if any of these is true:
  - the item is declined or snoozed
  - a boundary governs it, governs its area's standard explicitly, or covers its category (filing a boundary in an
    area doesn't widen its reach)
  - kb is inside an appointment
  - kb is on a call (`company=on_call` in `now_slots`) and the item isn't urgent: criticality below 3 and not due
    within the hour
  - an active self Dynamic predicts failure now
  - the item is inside its cooldown
- otherwise **speak**, naming the Commitment it serves

Either way, log a Move when a qualified suggestion is spoken or held. A Dynamic window with
`when_after > when_before` crosses midnight (the bed trap: 21:00–02:00).
```cypher
MATCH (c:Commitment {id: $cid})
CALL () {
  MATCH (s:Situation) WHERE s.expires_at > $now AND s.visibility IN ['normal', 'private']
  RETURN collect(s.slot + '=' + s.value) AS now_slots
}
CALL () {
  MATCH (ap:Commitment {scale: 'appointment', status: 'active'})
  WHERE ap.archived_at IS NULL AND ap.visibility IN ['normal', 'private']
    AND ap.starts_at <= $now
    AND coalesce(ap.ends_at, ap.starts_at + duration({minutes: 30})) >= $now
  RETURN collect(ap {.title, .starts_at, .ends_at}) AS active_appointments
}
OPTIONAL MATCH (d:Dynamic {scope: 'self', status: 'active'})
WHERE d.archived_at IS NULL AND d.visibility IN ['normal', 'private']
  AND (size(coalesce(d.when_slots, [])) > 0 OR d.when_after IS NOT NULL OR d.when_before IS NOT NULL)
  AND all(w IN coalesce(d.when_slots, []) WHERE w IN now_slots)
  AND ( (d.when_after IS NULL AND d.when_before IS NULL)
     OR (d.when_after IS NOT NULL AND d.when_before IS NULL AND $local_time >= d.when_after)
     OR (d.when_after IS NULL AND d.when_before IS NOT NULL AND $local_time <= d.when_before)
     OR (d.when_after <= d.when_before AND $local_time >= d.when_after AND $local_time <= d.when_before)
     OR (d.when_after > d.when_before AND ($local_time >= d.when_after OR $local_time <= d.when_before)) )
WITH c, now_slots, active_appointments, collect(d {.title, .then, .confidence}) AS dynamics
OPTIONAL MATCH (p:Principle)
WHERE p.archived_at IS NULL AND p.visibility IN ['normal', 'private']
  AND ( (p)-[:GOVERNS]->(c)
     OR (p.kind = 'boundary' AND EXISTS { (p)-[:GOVERNS]->(:Commitment {scale: 'standard'})<-[:IN_AREA]-(c) })
     OR (p.kind = 'boundary' AND p.scope_category IS NOT NULL AND c.category IS NOT NULL
         AND (c.category = p.scope_category OR c.category STARTS WITH p.scope_category + '/')) )
WITH c, now_slots, active_appointments, dynamics,
     collect(DISTINCT p {.kind, .title, .scope_category}) AS principles
OPTIONAL MATCH (m:Move)-[:ABOUT]->(c)
WHERE m.visibility IN ['normal', 'private']
WITH c, now_slots, active_appointments, dynamics, principles, m ORDER BY m.at DESC
RETURN c.title AS commitment, c.status AS status, c.snooze_until AS snoozed_until,
       c.criticality AS criticality, c.due_at AS due_at,
       c.last_nudged_at AS last_nudged_at, now_slots, active_appointments,
       dynamics, principles, collect(m {.action, .outcome, .at})[0..5] AS recent_moves
```

### R07 J4: what helped, or backfired, in a similar situation
```cypher
CALL () { MATCH (s:Situation) WHERE s.expires_at > $now AND s.visibility = 'normal'
          RETURN collect(s.slot + '=' + s.value) AS now_slots }
MATCH (m:Move)
WHERE m.archived_at IS NULL AND m.visibility = 'normal'
  AND m.outcome IN ['acted', 'ignored', 'dismissed', 'snoozed']
WITH m, size([x IN coalesce(m.snapshot_slots, []) WHERE x IN now_slots]) AS overlap
WHERE overlap > 0
OPTIONAL MATCH (m)-[:ABOUT]->(t) WHERE coalesce(t.visibility, 'normal') = 'normal'
RETURN m.action AS action, m.outcome AS outcome, overlap, m.reason AS reason,
       head(labels(t)) AS target_type, t.title AS target, m.at AS at
ORDER BY overlap DESC, m.at DESC
LIMIT 10
```

### R08 CQ12–13: blockers and fixes for a Commitment
```cypher
MATCH (c:Commitment {id: $cid})
OPTIONAL MATCH (o:Obstacle)-[:BLOCKS]->(c)
WHERE o.archived_at IS NULL AND o.status <> 'resolved' AND o.visibility IN ['normal', 'private']
OPTIONAL MATCH (fix)-[:RESOLVES]->(o) WHERE fix.archived_at IS NULL AND fix.visibility IN ['normal', 'private']
WITH c, o, collect(fix {type: head(labels(fix)), .title, .status}) AS fixes
OPTIONAL MATCH (g:Protocol)-[:GUIDES]->(c) WHERE g.archived_at IS NULL AND g.visibility IN ['normal', 'private']
RETURN c.title AS commitment,
       collect(DISTINCT {obstacle: o.title, severity: o.severity, fixes: fixes}) AS obstacles,
       collect(DISTINCT g {.title, .status, .version}) AS protocols
```


### R09 hurdles for a topic, with context and fixes
```cypher
CALL db.index.fulltext.queryNodes('content_text', $q) YIELD node, score
WHERE (node:Commitment OR node:Obstacle) AND node.archived_at IS NULL AND node.visibility = 'normal'
WITH node, score ORDER BY score DESC LIMIT 10
CALL (node) {
  MATCH (o:Obstacle) WHERE o = node OR (o)-[:BLOCKS]->(node)
  RETURN o
}
WITH DISTINCT o
WHERE o.archived_at IS NULL AND o.status <> 'resolved' AND o.visibility = 'normal'
OPTIONAL MATCH (o)-[:BLOCKS]->(c:Commitment)
OPTIONAL MATCH (fix)-[:RESOLVES]->(o) WHERE fix.archived_at IS NULL
OPTIONAL MATCH (o)-[:IN_AREA]->(a)
RETURN o.title AS hurdle, o.severity AS severity, o.body AS context, a.title AS area,
       collect(DISTINCT c.title) AS blocks,
       collect(DISTINCT fix {type: head(labels(fix)), .title, .status}) AS fixes,
       COUNT { (o)-[:FROM]->() } AS mentions
ORDER BY severity DESC, mentions DESC
```

### R09b all hurdles, by area
```cypher
MATCH (o:Obstacle)
WHERE o.archived_at IS NULL AND o.status <> 'resolved' AND o.visibility = 'normal'
OPTIONAL MATCH (o)-[:IN_AREA]->(a)
OPTIONAL MATCH (o)-[:BLOCKS]->(c:Commitment)
OPTIONAL MATCH (fix)-[:RESOLVES]->(o) WHERE fix.archived_at IS NULL
WITH a, o, collect(DISTINCT c.title) AS blocks, collect(DISTINCT fix.title) AS fixes
RETURN coalesce(a.title, 'Inbox') AS area,
       collect({hurdle: o.title, severity: o.severity, blocks: blocks, fixes: fixes}) AS hurdles
ORDER BY area
```

### R10 what helps with X
```cypher
CALL db.index.fulltext.queryNodes('content_text', $q) YIELD node, score
WHERE node.archived_at IS NULL AND node.visibility = 'normal'
  AND (node:Obstacle OR node:Protocol OR node:Lesson OR node:Commitment OR node:Thing)
WITH node, score ORDER BY score DESC LIMIT 10
CALL (node) {
  OPTIONAL MATCH (p:Protocol)-[:RESOLVES|GUIDES]->(node) WHERE p.archived_at IS NULL
  RETURN collect(DISTINCT p {.title, .status, .steps}) AS protocols
}
CALL (node) {
  OPTIONAL MATCH (l:Lesson)-[:ABOUT]->(node) WHERE l.archived_at IS NULL
  RETURN collect(DISTINCT l {.title, .happened_at}) AS lessons
}
CALL (node) {
  OPTIONAL MATCH (a:Commitment {scale: 'action'})-[:RESOLVES]->(node) WHERE a.archived_at IS NULL
  RETURN collect(DISTINCT a {.title, .status}) AS actions
}
RETURN head(labels(node)) AS type, node.title AS hit, score, protocols, lessons, actions
```

### R11 commitments about a topic
```cypher
CALL db.index.fulltext.queryNodes('content_text', $q) YIELD node, score
WHERE node:Commitment AND node.archived_at IS NULL AND node.visibility = 'normal'
  AND node.status IN ['active', 'forming', 'waiting']
OPTIONAL MATCH (node)-[:IN_AREA]->(a)
OPTIONAL MATCH (node)-[:SERVES]->(up)
OPTIONAL MATCH (o:Obstacle)-[:BLOCKS]->(node) WHERE o.status <> 'resolved'
RETURN node.title, node.scale, node.status, a.title AS area, up.title AS serves,
       collect(o.title) AS blockers, score
ORDER BY score DESC LIMIT 15
```

### R12 office work with blockers
```cypher
MATCH (a:Commitment {scale: 'standard'}) WHERE a.slug IN $areas
MATCH (c:Commitment)-[:IN_AREA]->(a)
WHERE c.archived_at IS NULL AND c.visibility IN ['normal', 'private']
  AND c.scale IN ['outcome', 'action', 'appointment'] AND c.status IN ['active', 'waiting', 'forming']
OPTIONAL MATCH (c)-[:SERVES]->(parent:Commitment)
OPTIONAL MATCH (o:Obstacle)-[:BLOCKS]->(c)
WHERE o.archived_at IS NULL AND o.status <> 'resolved' AND o.visibility IN ['normal', 'private']
OPTIONAL MATCH (c)-[r:INVOLVES]->(p:Person)
RETURN c.key, c.title, c.scale, c.status, c.due_at, c.due_kind, c.criticality, c.waiting_on,
       c.wake_at, parent.title AS serves, collect(DISTINCT o.title) AS blockers,
       collect(DISTINCT r.role + ': ' + p.title) AS people
ORDER BY c.status = 'waiting', c.criticality DESC, c.due_at
```

### R13 one project, by ticket key or id
```cypher
MATCH (c:Commitment) WHERE (c.key = $key OR c.id = $cid) AND c.visibility IN ['normal', 'private']
OPTIONAL MATCH (child:Commitment)-[:SERVES*1..2]->(c)
WHERE child.archived_at IS NULL AND child.visibility IN ['normal', 'private']
WITH c, collect(DISTINCT child {.title, .status, .due_at, .scale}) AS steps
OPTIONAL MATCH (o:Obstacle)-[:BLOCKS]->(c) WHERE o.archived_at IS NULL AND o.visibility IN ['normal', 'private']
WITH c, steps, collect(DISTINCT o {.title, .status, .body}) AS blockers
OPTIONAL MATCH (f:Fact)-[:ABOUT]->(c) WHERE f.archived_at IS NULL AND f.visibility IN ['normal', 'private']
WITH c, steps, blockers, collect(DISTINCT f.title) AS facts
OPTIONAL MATCH (c)-[:DEPENDS_ON]->(dep:Commitment)
OPTIONAL MATCH (c)-[r:INVOLVES]->(p:Person)
RETURN c {.*} AS project, steps, blockers, facts, collect(DISTINCT dep.title) AS depends_on,
       collect(DISTINCT {role: r.role, person: p.title}) AS people
```

### R14 routines and whether they're on track
```cypher
MATCH (c:Commitment {scale: 'habit'})
WHERE c.archived_at IS NULL AND c.visibility IN ['normal', 'private'] AND c.status IN ['active', 'forming']
OPTIONAL MATCH (c)-[:IN_AREA]->(a)
OPTIONAL MATCH (g:Protocol)-[:GUIDES]->(c) WHERE g.archived_at IS NULL
WITH c, a, g,
     size([r IN coalesce(c.recent_runs, []) WHERE r ENDS WITH '|done'])
     + 0.5 * size([r IN coalesce(c.recent_runs, []) WHERE r ENDS WITH '|partial' OR r ENDS WITH '|unsure']) AS score
RETURN a.title AS area, c.title, c.status, c.days, c.rrule, c.anchor, c.window_start, c.window_end,
       c.target_per_period, score AS done_last_14, c.recent_runs[-7..] AS last_7,
       g.title AS protocol, g.steps AS steps
ORDER BY area, c.window_start
```

### R15 standing rules and facts for an area
```cypher
MATCH (a:Commitment {slug: $area, scale: 'standard'})
OPTIONAL MATCH (sub:Commitment {scale: 'standard'})-[:SERVES]->(a)
WITH a, collect(sub) AS subs
WITH [a] + subs AS areas
UNWIND areas AS ar
MATCH (n)-[:IN_AREA]->(ar)
WHERE n.archived_at IS NULL AND n.visibility = 'normal'
  AND (n:Dynamic OR n:Fact OR n:Principle OR (n:Commitment AND n.scale = 'habit'))
  AND ($q IS NULL OR toLower(n.title) CONTAINS toLower($q))
RETURN ar.title AS area, head(labels(n)) AS type, n.title, n.when, n.then, n.days, n.rrule,
       n.window_start, coalesce(n.kind, n.scope, n.scale) AS kind, n.status
```

### R16 history to check before deciding in an area
```cypher
MATCH (a:Commitment {slug: $area, scale: 'standard'})
OPTIONAL MATCH (sub:Commitment {scale: 'standard'})-[:SERVES]->(a)
WITH a, collect(sub) AS subs
WITH [a] + subs AS areas
CALL (areas) {
  MATCH (n)-[:IN_AREA]->(ar) WHERE ar IN areas
    AND (n:Lesson OR n:Obstacle OR n:Principle OR n:Dynamic OR n:Fact)
    AND n.archived_at IS NULL AND n.visibility = 'normal'
  RETURN collect(n {type: head(labels(n)), .title, .kind, .status, .happened_at}) AS knowledge
}
CALL (areas) {
  MATCH (e:Event)-[:ABOUT]->(x)
  WHERE e.type IN ['happened', 'observation'] AND e.visibility = 'normal'
    AND e.at > $now - duration({days: $lookback_days})
    AND (x IN areas OR EXISTS { MATCH (x)-[:IN_AREA]->(y) WHERE y IN areas })
  RETURN collect(DISTINCT e {.at, .title, .feeling, .intensity, .tags}) AS episodes
}
RETURN knowledge, episodes
```

### R17 guide me through X, with my real setup
```cypher
MATCH (c:Commitment {id: $cid})
OPTIONAL MATCH (p:Protocol)-[:GUIDES]->(c)
WHERE p.archived_at IS NULL AND p.status IN ['trying', 'working']
WITH c, p ORDER BY CASE p.status WHEN 'working' THEN 0 ELSE 1 END, p.version DESC
WITH c, head(collect(p)) AS p
OPTIONAL MATCH (p)-[u:USES]->(t:Thing)
OPTIONAL MATCH (t)-[:PART_OF]->(inside:Thing)
WITH c, p, collect(DISTINCT t {.*, role: u.role, inside: inside.title}) AS setup
OPTIONAL MATCH (pr:Principle)-[:GOVERNS]->(c) WHERE pr.archived_at IS NULL AND pr.visibility IN ['normal', 'private']
WITH c, p, setup, collect(DISTINCT pr.title) AS rules
OPTIONAL MATCH (o:Obstacle)-[:BLOCKS]->(c)
WHERE o.archived_at IS NULL AND o.status <> 'resolved' AND o.visibility IN ['normal', 'private']
WITH c, p, setup, rules, collect(DISTINCT o.title) AS hurdles
OPTIONAL MATCH (l:Lesson)-[:ABOUT]->(c) WHERE l.archived_at IS NULL AND l.visibility IN ['normal', 'private']
WITH c, p, setup, rules, hurdles, collect(DISTINCT l.title) AS lessons
CALL () { OPTIONAL MATCH (s:Situation {slot: 'focus'}) WHERE s.expires_at > $now
          RETURN s.step AS step }
RETURN c.title, p.title AS protocol, p.version, p.steps, step AS resume_at,
       setup, rules, hurdles, lessons
```
The `focus` slot and `step` are (D′.1).

### R18 which hurdle a purchase solves
```cypher
MATCH (a:Commitment {scale: 'action'})-[:USES {role: 'item'}]->(t:Thing)
WHERE a.archived_at IS NULL AND a.visibility = 'normal' AND t.visibility = 'normal'
  AND ($item_id IS NULL OR t.id = $item_id)
OPTIONAL MATCH (a)-[:RESOLVES]->(o:Obstacle) WHERE o.visibility = 'normal'
OPTIONAL MATCH (o)-[:BLOCKS]->(c:Commitment) WHERE c.visibility = 'normal'
OPTIONAL MATCH (p:Protocol)-[:USES]->(t) WHERE p.visibility = 'normal'
RETURN t.title AS item, a.status, collect(DISTINCT o.title) AS solves,
       collect(DISTINCT c.title) AS unblocks, collect(DISTINCT p.title) AS enables_protocol
```

### R19 shopping list, with the best known price
```cypher
MATCH (a:Commitment {scale: 'action', status: 'active'})-[:USES {role: 'item'}]->(t:Thing)
WHERE a.archived_at IS NULL AND a.visibility IN ['normal', 'private']
OPTIONAL MATCH (a)-[:SERVES]->(trip:Commitment)
OPTIONAL MATCH (q:Quote)-[:USES {role: 'item'}]->(t)
OPTIONAL MATCH (q)-[:USES {role: 'place'}]->(pl:Thing)
WITH a, t, trip, q, pl ORDER BY q.unit_price
WITH a, t, trip, collect(q {.unit_price, .base_unit, .at, .url, place: pl.title})[0..3] AS best
OPTIONAL MATCH (a)-[:RESOLVES]->(o:Obstacle) WHERE o.visibility IN ['normal', 'private']
RETURN trip.title AS list, a.title, t.title AS item, a.qty, a.criticality, a.due_at, best,
       collect(DISTINCT o.title) AS solves
ORDER BY list, a.criticality DESC
```

### R20 compare products
```cypher
MATCH (t:Thing {kind: 'item'})
WHERE t.visibility = 'normal' AND t.archived_at IS NULL
  AND (t.id IN coalesce($item_ids, []) OR ($category IS NOT NULL AND (t.category = $category OR t.category STARTS WITH $category + '/')))
OPTIONAL MATCH (q:Quote)-[:USES {role: 'item'}]->(t)
OPTIONAL MATCH (q)-[:USES {role: 'place'}]->(pl:Thing)
WITH t, q, pl ORDER BY q.at DESC
WITH t, collect(q {.price, .unit_price, .base_unit, .available, .url, .at, place: pl.title})[0..5] AS quotes
OPTIONAL MATCH (pr:Principle)
WHERE pr.archived_at IS NULL AND pr.visibility = 'normal'
  AND ( (pr)-[:GOVERNS]->(t)
     OR (pr.scope_category IS NOT NULL AND t.category IS NOT NULL
         AND (t.category = pr.scope_category OR t.category STARTS WITH pr.scope_category + '/')) )
RETURN t.title, t {.*} AS props, quotes, collect(pr.title) AS rules
```

### R21 where an item is cheaper or better
```cypher
MATCH (q:Quote)-[:USES {role: 'item'}]->(t:Thing)
WHERE (t.id = $item_id OR toLower(t.title) CONTAINS toLower($q))
  AND q.at > $now - duration({days: $lookback_days}) AND q.price IS NOT NULL
MATCH (q)-[:USES {role: 'place'}]->(pl:Thing)
WITH t, pl, min(q.unit_price) AS best, avg(q.unit_price) AS typical, count(q) AS seen,
     head(collect(q.base_unit)) AS per, collect(q.size_note)[0..3] AS sizes,
     avg(q.quality) AS quality, max(q.at) AS last_seen
RETURN t.title AS item, pl.title AS place, best, typical, per, seen, sizes, quality, last_seen
ORDER BY item, best
```

### R22 preferences that apply to a category
```cypher
MATCH (pr:Principle)
WHERE pr.archived_at IS NULL AND pr.visibility = 'normal' AND pr.kind IN ['preference', 'value']
  AND ( EXISTS { MATCH (pr)-[:GOVERNS]->(t:Thing)
                 WHERE t.category = $category OR t.category STARTS WITH $category + '/' }
     OR $category = pr.scope_category OR $category STARTS WITH pr.scope_category + '/'
     OR ($q IS NOT NULL AND toLower(pr.title) CONTAINS toLower($q)) )
OPTIONAL MATCH (pr)-[:GOVERNS]->(t:Thing)
OPTIONAL MATCH (pr)-[:INVOLVES {role: 'holder'}]->(h:Person)
RETURN pr.title, pr.kind, pr.strength, collect(t.title) AS applies_to, coalesce(h.title, 'kb') AS holder
```

### R23 what to buy here, under a budget
```cypher
MATCH (counter:Thing)-[:PART_OF]->(venue:Thing {id: $place_id})
MATCH (q:Quote)-[:USES {role: 'place'}]->(counter)
WHERE q.price IS NOT NULL
MATCH (q)-[:USES {role: 'item'}]->(item:Thing)
WHERE item.visibility = 'normal'
WITH counter, item, q ORDER BY q.at DESC
WITH counter, item, head(collect(q)) AS latest
WHERE latest.price <= $budget
  AND NOT EXISTS { MATCH (out:Quote {available: false})-[:USES {role: 'item'}]->(item)
                   WHERE date(out.at) = $today }
OPTIONAL MATCH (pr:Principle)
WHERE pr.archived_at IS NULL AND pr.visibility = 'normal'
  AND ( (pr)-[:GOVERNS]->(item)
     OR (pr.scope_category IS NOT NULL AND item.category IS NOT NULL
         AND (item.category = pr.scope_category OR item.category STARTS WITH pr.scope_category + '/')) )
RETURN counter.title AS counter, item.title AS item, latest.price AS price, item.tags AS tags,
       collect(pr.title) AS rules,
       size([x IN coalesce(item.tags, []) WHERE x IN $want_tags]) AS fit
ORDER BY fit DESC, price
```
The price is the latest **priced** line, so an earlier "not available" note never hides an item. Only today's
outages are excluded.

### R24 learning and curiosities, with sources
```cypher
MATCH (c:Commitment)
WHERE c.scale IN ['curiosity', 'outcome', 'habit'] AND c.archived_at IS NULL AND c.visibility = 'normal'
  AND c.status IN ['active', 'forming', 'waiting']
  AND EXISTS { (c)-[:IN_AREA]->(:Commitment {slug: coalesce($area, 'learning')}) }
OPTIONAL MATCH (c)-[:USES {role: 'source'}]->(s:Thing {kind: 'source'})
OPTIONAL MATCH (f:Fact)-[:ABOUT]->(c)
RETURN c.title, c.scale, c.status, c.updated_at AS updated,
       collect(DISTINCT s {.title, .url, .read_status}) AS sources,
       collect(DISTINCT f.title)[0..5] AS notes
ORDER BY c.scale, updated DESC
```
Thing kind `source` and the `USES{source}` role are (D′.1).

### R25 experiences that apply now
```cypher
CALL () { MATCH (s:Situation) WHERE s.expires_at > $now
          RETURN collect(s.slot + '=' + s.value) AS now_slots }
MATCH (l:Lesson)
WHERE l.archived_at IS NULL AND l.visibility = 'normal'
WITH l, size([x IN coalesce(l.context_slots, []) WHERE x IN now_slots]) AS overlap
OPTIONAL MATCH (l)-[:ABOUT]->(t)
WITH l, overlap, collect(t.title) AS about
WHERE overlap > 0
   OR ($q IS NOT NULL AND (toLower(l.title) CONTAINS toLower($q)
                           OR any(a IN about WHERE toLower(a) CONTAINS toLower($q))))
OPTIONAL MATCH (p:Protocol)-[:FROM]->(l)
RETURN l.title, l.happened_at, l.feeling, overlap, about, collect(p.title) AS protocols
ORDER BY overlap DESC, l.happened_at DESC LIMIT 10
```

### R26 a person: what's theirs, what involves them
```cypher
MATCH (p:Person)
WHERE p.visibility = 'normal'
  AND (p.id = $person_id OR toLower(p.title) = toLower($name)
       OR toLower($name) IN [a IN coalesce(p.aliases, []) | toLower(a)])
OPTIONAL MATCH (n)-[r:INVOLVES]->(p)
WHERE n.archived_at IS NULL AND n.visibility = 'normal'
WITH p, collect(DISTINCT {role: r.role, type: head(labels(n)), title: n.title, status: n.status}) AS linked
OPTIONAL MATCH (f:Fact)-[:ABOUT]->(p) WHERE f.archived_at IS NULL AND f.visibility = 'normal'
WITH p, linked, collect(f.title) AS facts
OPTIONAL MATCH (e:Event)-[:ABOUT]->(p) WHERE e.visibility = 'normal'
WITH p, linked, facts, e ORDER BY e.at DESC
RETURN p {.*} AS person, linked, facts, collect(e.title)[0..10] AS recent
```

### R26b brain filter: their views next to mine
```cypher
MATCH (h:Person {id: $person_id})
CALL (h) {
  OPTIONAL MATCH (theirs)-[:INVOLVES {role: 'holder'}]->(h)
  WHERE (theirs:Principle OR theirs:Protocol) AND theirs.archived_at IS NULL AND theirs.visibility = 'normal'
  OPTIONAL MATCH (theirs)-[:FROM]->(e:Event) WHERE e.visibility = 'normal'
  RETURN collect(DISTINCT theirs {type: head(labels(theirs)), .title, .kind, .steps, said: e.title}) AS their_views
}
CALL (h) {
  OPTIONAL MATCH (f:Fact)-[:ABOUT]->(h)
  WHERE f.archived_at IS NULL AND f.visibility = 'normal'
  RETURN collect(f.title) AS about_them
}
MATCH (mine:Principle)
WHERE mine.archived_at IS NULL AND mine.visibility = 'normal'
  AND NOT EXISTS { (mine)-[:INVOLVES {role: 'holder'}]->() }
OPTIONAL MATCH (mine)-[s:ABOUT]->(tp:Principle)-[:INVOLVES {role: 'holder'}]->(h)
RETURN their_views, about_them,
       collect(DISTINCT mine {.title, .kind, .strength, stance: s.stance, about: tp.title}) AS my_views
```
Their views include the methods they hold (Protocols) and what kb has said about them (Facts). Private views of
theirs appear only through R31, on an explicit ask.

### R27 which card to use for a bill
```cypher
MATCH (card:Thing {kind: 'card', owned: true})
WHERE card.archived_at IS NULL
OPTIONAL MATCH (f:Fact)-[:ABOUT]->(card) WHERE f.archived_at IS NULL
OPTIONAL MATCH (c:Commitment)-[:USES]->(card) WHERE c.status = 'active'
RETURN card.title, card {.*} AS rules, collect(DISTINCT f.title) AS facts,
       collect(DISTINCT c {.title, .due_at}) AS obligations
```

### R28 who owes what, between dates (CQ22, phase 2)
```cypher
MATCH (t:Transaction)
WHERE t.at >= $from AND t.at < $to AND t.archived_at IS NULL
OPTIONAL MATCH (t)-[:INVOLVES]->(p:Person)
WITH coalesce(p.title, '-') AS who, t
RETURN who,
  sum(CASE t.direction WHEN 'owed_to_me' THEN t.amount WHEN 'received' THEN -t.amount ELSE 0 END) AS owed_to_me,
  sum(CASE WHEN NOT t.settled AND t.due_at < $to THEN t.amount ELSE 0 END) AS pending_in_period
ORDER BY owed_to_me DESC
```

### R29 did we record X, and where
```cypher
CALL db.index.fulltext.queryNodes('content_text', $q) YIELD node, score
WHERE node.visibility = 'normal'
OPTIONAL MATCH (node)-[:IN_AREA]->(a)
RETURN head(labels(node)) AS type, node.title, node.created_at,
       node.archived_at IS NOT NULL AS archived, a.title AS area, score
ORDER BY score DESC LIMIT 15
```

### R30 show me how this is stored
```cypher
MATCH (n) WHERE n.id IN $ids AND coalesce(n.visibility, 'normal') = 'normal'
OPTIONAL MATCH (n)-[r]-(m)
WHERE NOT m:Schema AND NOT m:Query AND coalesce(m.visibility, 'normal') = 'normal'
RETURN head(labels(n)) AS type, n.title,
       collect(DISTINCT {rel: type(r), dir: CASE WHEN startNode(r) = n THEN 'out' ELSE 'in' END,
                         other: head(labels(m)) + ': ' + coalesce(m.title, m.slot, '')}) AS links
```

### R30b the whole graph at a glance
```cypher
CALL () {
  MATCH (n) RETURN 'node' AS kind, head(labels(n)) AS name, count(*) AS total
  UNION ALL
  MATCH ()-[r]->() RETURN 'edge' AS kind, type(r) AS name, count(*) AS total
}
RETURN kind, name, total ORDER BY kind, total DESC
```

### R31 private recall, only on an explicit ask (CQ25)
```cypher
CALL db.index.fulltext.queryNodes('content_text', $q) YIELD node, score
WHERE node.visibility IN ['private', 'vault'] AND node.archived_at IS NULL
RETURN head(labels(node)) AS type, node.title, node.visibility, score
ORDER BY score DESC LIMIT 20
```

### R32 status and profile (`jarvis status`, `jarvis profile`)
```cypher
MATCH (me:Person {id: 'me'})
CALL () { MATCH (c:Commitment) WHERE c.archived_at IS NULL AND c.scale <> 'standard'
          WITH c.scale + '/' + c.status AS k, count(*) AS total
          RETURN collect([k, total]) AS commitments }
CALL () { MATCH (o:Obstacle) WHERE o.archived_at IS NULL AND o.status <> 'resolved'
          RETURN count(o) AS open_obstacles }
CALL () { MATCH (e:Event) RETURN max(e.at) AS last_capture }
CALL () { MATCH (s:Situation) WHERE s.expires_at > $now
          RETURN collect(s.slot + '=' + s.value) AS now_slots }
RETURN me {.title, .pronouns, .timezone, .language, .trust_phase} AS profile,
       commitments, open_obstacles, last_capture, now_slots
```

### R32b what Jarvis believes about me (`jarvis beliefs`, J6)
```cypher
MATCH (b)
WHERE (b:Dynamic OR b:Principle OR b:Fact) AND b.archived_at IS NULL AND b.visibility = 'normal'
  AND NOT EXISTS { (b)-[:INVOLVES {role: 'holder'}]->() }
RETURN head(labels(b)) AS type, b.id, b.title, coalesce(b.status, b.kind) AS state,
       coalesce(b.confidence, b.strength) AS strength, COUNT { (b)-[:FROM]->() } AS evidence,
       b.updated_at
ORDER BY b.updated_at DESC LIMIT $n
```

### R32c wants I've noted (the second half of `jarvis beliefs`)
```cypher
MATCH (w:Commitment)
WHERE w.status = 'forming' AND w.archived_at IS NULL AND w.visibility = 'normal'
OPTIONAL MATCH (w)-[:IN_AREA]->(a)
RETURN w.id, w.title, w.scale, a.title AS area, w.created_at
ORDER BY w.created_at DESC LIMIT $n
```

### R33 what happened between dates
```cypher
MATCH (e:Event)
WHERE e.visibility = 'normal' AND ($types IS NULL OR e.type IN $types)
  AND ( (e.at >= $from AND e.at < $to)
     OR (e.when_from IS NOT NULL AND e.when_from < $to AND coalesce(e.when_to, e.when_from) >= $from) )
OPTIONAL MATCH (e)-[:ABOUT]->(t) WHERE t.visibility = 'normal'
OPTIONAL MATCH (d)-[:FROM]->(e) WHERE d.visibility = 'normal'
RETURN e.at, e.type, e.title, collect(DISTINCT t.title) AS about,
       collect(DISTINCT head(labels(d)) + ': ' + d.title) AS derived
ORDER BY e.at
```

### R34 J5: slack for something neglected
```cypher
CALL () { MATCH (s:Situation {slot: 'window'}) WHERE s.expires_at > $now
          RETURN s.value AS win, s.expires_at AS until }
WITH win, until WHERE win = 'free'
MATCH (c:Commitment)
WHERE c.archived_at IS NULL AND c.visibility = 'normal'
  AND ( c.status = 'forming'
     OR (c.scale = 'curiosity' AND c.status = 'active')
     OR (c.status = 'active' AND coalesce(c.due_kind, 'none') = 'soft') )
  AND NOT EXISTS { (:Principle {kind: 'boundary'})-[:GOVERNS]->(c) }
  AND NOT EXISTS { MATCH (b:Principle {kind: 'boundary'})
                   WHERE b.archived_at IS NULL AND b.scope_category IS NOT NULL AND c.category IS NOT NULL
                     AND (c.category = b.scope_category OR c.category STARTS WITH b.scope_category + '/') }
OPTIONAL MATCH (m:Move)-[:ABOUT]->(c)
WITH c, until, max(m.at) AS last_touch
OPTIONAL MATCH (c)-[:IN_AREA]->(a)
RETURN c.id, c.title, c.scale, c.status, a.title AS area, last_touch,
       duration.inSeconds($now, until).seconds / 60 AS minutes_free
ORDER BY coalesce(last_touch, datetime('1970-01-01T00:00:00Z')) ASC
LIMIT $n
```

### R35 time left before I have to leave
```cypher
MATCH (c:Commitment {id: $cid})
RETURN c.title, c.window_start AS leave_by,
       duration.inSeconds($local_time, c.window_start).seconds / 60 AS minutes_left
```

### R36 hard deadlines that need a next step (§7.6; the brief)
```cypher
MATCH (c:Commitment {status: 'active', due_kind: 'hard'})
WHERE c.archived_at IS NULL AND c.visibility IN ['normal', 'private'] AND c.due_at > $now
  AND (c.next_nudge_at IS NULL OR c.next_nudge_at < $now)
OPTIONAL MATCH (child:Commitment)-[:SERVES]->(c) WHERE child.status = 'active'
RETURN c.id, c.title, c.due_at, c.lead_days, c.next_nudge_at, collect(child.title) AS open_steps
ORDER BY c.due_at
```

### R37 the criticals
```cypher
MATCH (c:Commitment)
WHERE c.archived_at IS NULL AND c.visibility IN ['normal', 'private']
  AND c.criticality = 3
  AND (c.status IN ['active', 'waiting']
       OR (c.status = 'lapsed' AND c.done_at > $now - duration({days: 7})))
OPTIONAL MATCH (c)-[:IN_AREA]->(a)
OPTIONAL MATCH (m:Move)-[:ABOUT]->(c)
RETURN c.id, c.title, c.status, c.due_at, a.title AS area, c.visibility AS visibility,
       max(m.at) AS last_reminded
ORDER BY c.due_at
```

### R38 time since something started
```cypher
MATCH (c:Commitment {id: $cid})<-[:ABOUT]-(e:Event {type: 'happened'})
WITH c, e ORDER BY e.at
WITH c, collect(e) AS evs
RETURN c.title, evs[0].title AS started, evs[0].at AS start_at,
       CASE WHEN size(evs) > 1 THEN duration.between(evs[0].at, evs[-1].at)
            ELSE duration.between(evs[0].at, $now) END AS elapsed
```

### R39 resolve a person by name or alias (before W14)
```cypher
MATCH (p:Person)
WHERE toLower(p.title) CONTAINS toLower($name)
   OR any(a IN coalesce(p.aliases, []) WHERE toLower(a) CONTAINS toLower($name))
RETURN p.id, p.title, p.relation, p.aliases
```

### R40 dedupe before create (§5)
```cypher
WITH $q =~ '[A-Za-z][A-Za-z0-9]*-[0-9]+' AS is_key
CALL (is_key) {
  MATCH (node) WHERE is_key AND node.key = $q
  RETURN node, 1000.0 AS score
  UNION
  CALL db.index.fulltext.queryNodes('content_text',
         CASE WHEN is_key THEN '"' + $q + '"' ELSE $q END) YIELD node, score
  RETURN node, score
}
WITH node, max(score) AS score
WHERE $label IN labels(node) AND node.archived_at IS NULL AND node.visibility <> 'vault'
  AND ($area IS NULL OR EXISTS { (node)-[:IN_AREA]->(:Commitment {slug: $area}) })
RETURN node.id, node.title, node.visibility, score
ORDER BY score DESC LIMIT 5
```
**Ticket keys match exactly.** The fulltext analyzer splits `PROJ-4410` into `proj` + `4410` and ORs them, which would
make every `PROJ-*` item a candidate. A key-shaped query matches `key` exactly and searches titles for the key as a
phrase. Any other query is a plain fulltext search.
Private nodes are included so they aren't duplicated; the caller never repeats a private title back to kb in a
normal turn. Vault nodes are left out, so a normal turn can never pull a vault title into context.

### R41 waiting items due a probe
```cypher
MATCH (c:Commitment {status: 'waiting'})
WHERE c.archived_at IS NULL AND c.visibility IN ['normal', 'private']
  AND ( (c.wake_at IS NOT NULL AND c.wake_at <= $now)
     OR (c.probe_every_days IS NOT NULL
         AND coalesce(c.last_probed_at, c.updated_at) < $now - duration({days: c.probe_every_days})) )
RETURN c.id, c.title, c.waiting_on, c.wake_at, c.last_probed_at
```
`probe_every_days` and `last_probed_at` are (D′.1).

### R42 which Protocol steps are slow (learning from guided sessions)
```cypher
MATCH (e:Event {type: 'observation', slot: 'focus', protocol_id: $pid})
WHERE e.step IS NOT NULL AND e.ended_at IS NOT NULL
WITH e.step AS step, duration.inSeconds(e.at, e.ended_at).seconds AS secs
RETURN step, count(*) AS runs, avg(secs) AS avg_seconds, max(secs) AS worst_seconds
ORDER BY avg_seconds DESC
```

### Composite commands

| kb types | Jarvis runs, in order |
|---|---|
| `brief` | W25 lapse sweep → R36 (+ W04 for each) → R03 → R05 → R37 → R02 → R41 |
| `today` | R01 → R02 (tier 1 first; asks about essentials with no attempt yet) → R03 |
| `check in` | R01 → R04 (`$n` = 3) → R41 → R06 per candidate → W21 / W22 |
| `status` | R32 |
| `beliefs` | R32b |
| `profile` | R32 (profile part) |

