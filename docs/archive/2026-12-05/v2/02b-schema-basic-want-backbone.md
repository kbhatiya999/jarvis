# Schema (basic) for use case 1, ALTERNATIVE: wants as one type

Status: **kept for comparison, not the current v2 backbone.** The current draft is [02-schema-basic.md](02-schema-basic.md) (PARA backbone). Original status: draft, 2026-11-27.
It is a trimmed form of D′.1: 7 node types and 6 edges, versus D′.1's 13 and 13. Each addition after this needs
a use case that fails without it.

## 1. Rules

1. **Keep first, interpret second.** Every message becomes an `Event` before anything is derived.
2. **Every derived node points `FROM` the event that produced it.**
3. **One type for every want** (`Want`), told apart by `scale`.
4. **Areas are the only containers.** Every want and obstacle is `IN_AREA` exactly one area, or none (inbox).
5. **Closed vocabularies; scalar properties only** (Neo4j can't store maps).
6. **Dates are computed by code**, never by the model. `next_due_at` is written by a helper.
7. **Nothing is deleted**; archive with `archived_at`.

## 2. Common properties (every node)

`id` (uuid, unique per label), `title` (<=100), `body`, `source` (user / jarvis), `created_at`, `updated_at`,
`archived_at`.

## 3. Node types

### Area
A responsibility kb keeps up. Seeded, not invented per message. `slug` (unique, never renamed), `charter` (what
belongs here). At most two levels via `PART_OF`.

### Want
Anything kb wants to be true. `scale` chooses the shape:

| scale | Is | Use-case example |
|---|---|---|
| outcome | has a done state | PROJ-4151 upgrade; "skip the scroll urge" |
| habit | repeats | breakfast, drink water, keep tickets updated |
| action | one step | backfill timesheets |
| appointment | fixed-time block kb attends | UAT 3-4 Dec; release 7 Dec |

| Property | Applies to | Meaning |
|---|---|---|
| `status` | all | active / waiting / done / dropped / lapsed |
| `essential` | habit | part of a basic day (breakfast, water) |
| `criticality` | all | 0-3 (3 = keep asking until done) |
| `due_at`, `due_kind` | outcome, action | datetime; hard / soft / none |
| `lead_days` | hard deadlines | when active help starts |
| `window_start`, `window_end` | habit | local times; "due" only inside the window |
| `anchor`, `offset_min` | habit | timed from kb's day: wake / leave_home / sleep... |
| `days` | habit | ISO weekdays 1-7 |
| `rrule`, `next_due_at` | habit | recurrence text; next due written by the helper |
| `starts_at`, `ends_at` | appointment | the block |
| `key` | outcome | external id (PROJ-4151) |
| `done_at` | all | set on done / dropped / lapsed |
| `last_asked_at` | all | when Jarvis last raised it (drives the cooldown) |
| `next_nudge_at` | all | a planned future reminder |

### Obstacle
Something in the way of a want. `status` open / eased / resolved, `severity` 0-3.

### Event
What kb said or what happened. Never edited.

| `type` | Meaning | Extra properties |
|---|---|---|
| said | kb's words | |
| transition | an anchor happened (wake, leave_home...) | `value`, `when_from` (when it really happened) |
| done / partial / missed / skipped | result of a habit, as kb reports it | `want_id`, `key` = `<want id>\|<date>`, `note` |
| observation | a State value that ended | `slot`, `value`, `ended_at` |

`at` is when recorded; `when_from` is when it happened, if earlier. **Anchoring uses `coalesce(when_from, at)`.**
Results are recorded only when kb says so; "no water yet" is state, not a result.

### State
Seven slots would do; use case 1 needs four: `activity`, `location`, `energy`, `day_mode`. One node per slot,
updated in place. `value`, `expires_at` (mandatory once a value is set); an expired slot reads as unknown. Before
an overwrite, write the old value as `Event{type:'observation', slot, value, at, ended_at}` (`ended_at` is now, or
the expiry if that came first). `activity` values for now:
free, working, eating, sleeping, other; `energy`: fresh, ok, tired, stressed; `location`: home, office, out;
`day_mode`: office_day, wfh_day, weekend, holiday.

### Person
Someone kb mentions (Kabir). `relation`, `aliases`. `Person{id:'me'}` holds kb's profile (name, pronouns,
timezone). Check the name and aliases before creating one.

### Move
Something Jarvis chose to raise. `action` (remind / check-in / hold), `origin` (prompted / noticed), `reason`,
`outcome` (acted / snoozed / ignored / pending), `at`, `due_at` (a planned step). **Logged for every item Jarvis
chooses to raise in a prompted check-in or brief**, so the cooldown works.

## 4. Edges (6)

| Edge | From to | Meaning |
|---|---|---|
| `IN_AREA` | Want / Obstacle to Area | the area; 0 means inbox |
| `BLOCKS` | Obstacle to Want | in the way of |
| `RESOLVES` | Want to Obstacle | would clear it |
| `DEPENDS_ON` | Want to Want | **release DEPENDS_ON ticket**: if the ticket slips, the release breaks |
| `INVOLVES` | any to Person | about / with |
| `FROM` | derived node to Event | provenance |

Deferred edges: `SERVES`, `GUIDES`, `GOVERNS`, `USES`, `ABOUT`, `SUPERSEDES`, `PART_OF` (other than Area nesting).

## 5. Filing a message

1. Write `Event{type:'said'}` with the words.
2. **Split** into single ideas.
3. First test that fits, per idea:

| Test | Becomes |
|---|---|
| kb wants something to be true | `Want` (pick the scale) |
| it gets in the way of a want | `Obstacle` |
| something he did or didn't do | result `Event` (only if he says so) |
| a moment (woke, left home) | transition `Event` with `when_from` |
| how he is right now | `State` slot |
| a person not yet known | `Person` |
| chat | the Event only |

4. **Area:** the most specific whose `charter` fits; unsure means inbox, ask next time.
5. **Dedupe:** search the same area for a similar title; update instead of creating.
6. **Link:** `BLOCKS` / `RESOLVES` / `DEPENDS_ON` / `INVOLVES`, and always `FROM` the Event.

## 6. Seed areas (use case 1 touches three)

`office`, `health` (with `food`), `home`, `self`. The rest come with later use cases.

## 7. The questions, as query sketches

Unrun sketches; parameters `$now`, `$today` come from the caller.

```cypher
// Q2 due today: active habits whose window covers now and with no result today
MATCH (h:Want {scale:'habit', status:'active'}) WHERE h.archived_at IS NULL
  AND $today_dow IN h.days
  AND NOT EXISTS { MATCH (e:Event) WHERE e.key = h.id + '|' + toString($today)
                   AND e.type IN ['done','skipped','missed'] }   // partial stays listed
RETURN h.title, h.essential, h.window_end;

// Q3 missed: recorded misses today, plus lapsed hard deadlines
MATCH (e:Event) WHERE e.key STARTS WITH $prefix AND e.type IN ['missed','skipped'] RETURN e.key, e.note;

// Q4 blockers for a want
MATCH (o:Obstacle {status:'open'})-[:BLOCKS]->(w:Want {id:$id})
OPTIONAL MATCH (fix:Want)-[:RESOLVES]->(o) RETURN o.title, o.severity, fix.title;

// Q5 what breaks if this slips
MATCH (d:Want)-[:DEPENDS_ON]->(w:Want {id:$id}) RETURN d.title, d.starts_at;

// Q6 who to ask about: score, then break ties by due date, essential, title
MATCH (w:Want) WHERE w.status IN ['active','waiting'] AND w.archived_at IS NULL
  AND (w.last_asked_at IS NULL OR w.last_asked_at < $now - duration('P1D'))
RETURN w.title, w.criticality ORDER BY w.criticality DESC, w.due_at, w.essential DESC, w.title LIMIT 3;
```

## 8. Check script (each returns 0 rows)

```cypher
MATCH (n)-[r:IN_AREA]->() WITH n, count(r) AS k WHERE k > 1 RETURN n.id;         // at most one area
MATCH (c:Want)-[:DEPENDS_ON*1..10]->(c) RETURN c.id;                              // no cycles
MATCH (w:Want {scale:'appointment'}) WHERE w.starts_at IS NULL RETURN w.id;
MATCH (w:Want {due_kind:'hard'}) WHERE w.due_at IS NULL RETURN w.id;
MATCH (n) WHERE (n:Obstacle OR n:Want) AND n.source = 'jarvis' AND NOT (n)-[:FROM]->() RETURN n.id;
MATCH (s:State) WHERE s.value IS NOT NULL AND s.expires_at IS NULL RETURN s.slot;
MATCH (m:Move) WHERE m.action IS NULL OR m.reason IS NULL OR m.origin IS NULL OR m.outcome IS NULL RETURN m.id;
```

## 9. How this covers the five gaps the full dry run found

| Gap | Handled by |
|---|---|
| G1 late transition anchored wrongly | `when_from`; anchor on `coalesce(when_from, at)` |
| G2 partial hides the habit | Q2 treats only done / skipped / missed as finished |
| G3 recorded miss not shown | Q3 reads missed and skipped Events |
| G4 unordered ties | Q6 `ORDER BY` has tie-breakers |
| G5 check-ins leave no record | Move logged for every raised item; `last_asked_at` drives cooldown |

## 10. Deferred (needs a use case that fails without it)

Principle, Dynamic, Lesson, Protocol, Fact, Thing, Quote; the other three State slots (`window`, `focus`,
`company`); visibility tiers and vault; `declined` status and boundaries; `SERVES` hierarchy; scheduling beyond
`days` + window; fulltext index; query templates as stored nodes.

## 11. Open questions

- **Keep `Want` as one label?** It is what the PARA comparison favoured; the cost is that outcome, habit and
  action share one property list (most are null for any one scale).
- **`State` as nodes or as properties on `Person{id:'me'}`?** Four slots is small enough for either.
- **Where does the "inbox" get surfaced?** Not needed by this use case, needed soon.
