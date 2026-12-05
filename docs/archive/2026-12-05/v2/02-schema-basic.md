# Schema (basic, PARA backbone) for use case 1

Status: **draft, 2026-11-27.** The smallest PARA-shaped schema that serves
[use case 1](01-usecase-day-went-sideways.md). The earlier version, where all wants were one type, is kept as
[02b-schema-basic-want-backbone.md](02b-schema-basic-want-backbone.md) for comparison. Background:
[../para/05-para-graph-schema-draft.md](../para/05-para-graph-schema-draft.md) (full PARA draft) and
[../para/06-comparison-with-d1.md](../para/06-comparison-with-d1.md) (its known gaps, fixed here).

## 1. Rules

1. **PARA is the backbone.** Three containers: `Project`, `Area`, `Resource`. **Archive is not a node**; it is
   `archived_at` on any node.
2. **Type is separate from place.** The label says what something is; one `IN` edge says where it lives.
3. **One home.** A content node has at most one `IN` edge. None means **inbox** (derived, no node).
4. **Placement means actionability.** Changing a home is an event (`refiled`), not an edit.
5. **Shared behaviour lives in one place.** `Project`, `Task`, `Routine` and `Appointment` all carry a second label
   `:Want`, so deadlines, criticality, nudges and status are defined once, not four times. (This fixes the biggest
   gap the PARA comparison found.)
6. **Keep first, interpret second:** every message becomes an `Event` first; every derived node is `FROM` it.
7. **Closed vocabularies, scalar properties only.** Dates come from code, never the model. Nothing is deleted.

## 2. Common properties (every node)

`id` (uuid, unique per label), `title` (<=100), `body`, `source` (user / jarvis), `created_at`, `updated_at`,
`archived_at`.

## 3. Containers

### Area: an ongoing responsibility, no end
`slug` (unique, never renamed), `charter` (what belongs here: the filing rule), `standard` (what good looks like).
Nesting at most two levels with `PART_OF`. Seeded, not invented per message.

### Project: a short-term effort with an outcome and an end
Also `:Want`. `outcome` (required: what done looks like), `key` (external id, `PROJ-4151`). Dates, status and
criticality come from `Want`.

### Resource: an interest, nothing slips if ignored
`topic`, `last_used_at`. **Defined but not exercised by use case 1.** Created only when three or more items share
an interest with no standard behind it.

**Area or Resource?** If kb ignored it for a month, would a standard slip? Yes: Area. No: Resource.

## 4. Content nodes

| Label | Is | Also `:Want`? | Own properties |
|---|---|---|---|
| `Task` | one step | yes | `qty` (buy actions) |
| `Routine` | repeats | yes | `essential`, `window_start`, `window_end`, `anchor`, `offset_min`, `days`, `rrule`, `next_due_at` |
| `Appointment` | a fixed block kb attends (UAT, release) | yes | `starts_at`, `ends_at` |
| `Obstacle` | gets in the way | no | `status` (open / eased / resolved), `severity` 0-3 |
| `Event` | what kb said or what happened; never edited | no | `type`, `at`, `when_from`, `key`, `note`, `value` |
| `State` | how kb is right now, one node per slot | no | `slot`, `value`, `expires_at` |
| `Person` | someone kb mentions | no | `relation`, `aliases` |
| `Move` | something Jarvis chose to raise | no | `action`, `origin`, `reason`, `outcome`, `at`, `due_at` |

**`:Want` properties** (the shared set; use case 1 needs these only):

| Property | Meaning |
|---|---|
| `status` | active / waiting / done / dropped / lapsed |
| `criticality` | 0-3 (3 = keep asking until done) |
| `due_at`, `due_kind` | datetime; hard / soft / none |
| `lead_days` | for hard deadlines: when active help starts |
| `done_at` | set on done / dropped / lapsed |
| `last_asked_at` | when Jarvis last raised it (drives the cooldown) |
| `next_nudge_at` | a planned future reminder |

Later use cases add `progress*`, `waiting_on`, `wake_at`, `probe_every_days`, `snooze_until`, `declined_*` **here,
once**, for all four labels.

**Event types:** `said`; `transition` (`value` = wake / leave_home / sleep, `when_from` = when it really
happened); `done` / `partial` / `missed` / `skipped` (a Routine result, only when kb says so, `key` =
`<routine id>|<date>`); `observation` (a State value that ended: `slot`, `value`, `ended_at`); `refiled`
(`from_id`, `to_id`, `reason`). Anchoring uses `coalesce(when_from, at)`.

**State slots for now:** `activity` (free, working, eating, sleeping, other), `location` (home, office, out),
`energy` (fresh, ok, tired, stressed), `day_mode` (office_day, wfh_day, weekend, holiday). `expires_at` is
mandatory once a value is set; an expired slot reads as unknown; the old value becomes an `observation`.

**Move:** logged for every item Jarvis chooses to raise in a prompted check-in or brief, not just unprompted ones.

## 5. Edges (8)

| Edge | From to | Cardinality | Meaning |
|---|---|---|---|
| `IN` | Task / Routine / Appointment / Obstacle to Project / Area / Resource | 0..1 | **the one home** (0 = inbox) |
| `SERVES` | Project to Area | 0..1 | which responsibility it moves forward (optional, per Forte) |
| `PART_OF` | Area to Area | 0..1 | nesting, two levels max |
| `BLOCKS` | Obstacle to Project / Task / Routine | 1..n | in the way of |
| `RESOLVES` | Task to Obstacle | 0..n | would clear it |
| `DEPENDS_ON` | Want to Want | 0..n | **release DEPENDS_ON ticket**: if the ticket slips, the release breaks |
| `INVOLVES` | any to Person | 0..n | about / with |
| `FROM` | derived node to Event | 1..n | provenance |

Containers have no `IN`. Events, State, Person and Move have no home. Deferred edges: `SUPPORTS` (Resource),
`GUIDES`, `GOVERNS`, `USES`, `ABOUT`, `SUPERSEDES`.

## 6. Filing a message

1. Write `Event{type:'said'}` with the words. 2. **Split** into single ideas. 3. Type, first test that fits:

| Test | Becomes |
|---|---|
| a fixed-time block kb attends, or a release / milestone date | `Appointment` (never a Project, never a Task with a date) |
| kb wants a result with a done state, effort over days | `Project` |
| one step | `Task` |
| repeats | `Routine` |
| gets in the way of a want | `Obstacle` |
| he did / didn't do a routine | result `Event` (only if he says so) |
| a moment (woke, left home) | transition `Event` with `when_from` |
| how he is right now | `State` slot |
| a person not yet known | `Person` |
| chat | the Event only |

4. **Home**, first match wins:
   1. It advances a live Project: `IN` that Project. (An Obstacle goes `IN` the Project it blocks if it blocks
      exactly one; if it spans several or is about kb himself, `IN` an Area.)
   2. Else it supports an ongoing responsibility: `IN` the most specific Area whose `charter` fits.
   3. Else an interest with no standard: `IN` a Resource.
   4. Else no `IN`: **inbox**; ask in the next batch.
5. **Dedupe:** search the same container (and its Area) for a similar title; update instead of creating.
6. **Link:** `BLOCKS` / `RESOLVES` / `DEPENDS_ON` / `INVOLVES`, and always `FROM` the Event.

## 7. Lifecycle

- **Project ends:** `status: done`, `done_at`; at the weekly review set `archived_at` on the Project **and on
  everything `IN` it, in one operation**, after asking whether any note-like item should be re-homed to an Area
  first. Nothing active may be `IN` an archived container (check 6).
- **Home changes:** delete the old `IN`, create the new one, write `Event{type:'refiled'}`. Never two.
- **Soft cap:** more than 15 active Projects is reported, not blocked.

## 8. Seed

Areas: `office`, `health` > `food`, `home`, `self`. Everything else arrives with later use cases.

## 9. How use case 1 files, step by step

| kb says | Result |
|---|---|
| The 13:55 vent | 1 `said` Event; `State` x4; `transition` wake (`when_from` 10:30); results: Morning routine `partial`, Breakfast `missed`; Obstacles "no overview of timelines" and "timesheets 3 weeks behind" `IN` Area office, `BLOCKS` the Timesheet Routine; Task "Backfill timesheets" `IN` Area office, `RESOLVES` the timesheet Obstacle |
| Release rhythm | Appointments "UAT 3-4 Dec" and "Release 7 Dec"; both `DEPENDS_ON` Project PROJ-4151; 4151 gets `due_at` Wed 2 Dec, `due_kind` hard, `lead_days` 2; person Kabir created |
| "Keep tickets updated" | Existing Routine found by dedupe (`IN` Area office); body updated, nothing created |
| Reels urge | Project "Skip the scroll urge" `IN` Area self (outcome only, no date); Obstacle `IN` Area self (about kb himself) `BLOCKS` PROJ-4151 |
| `brief` | Q2/Q3/Q6 below |
| `check in` | results on Water (`partial`) and Jira Routine (`done`); Moves logged for the 3 raised items |

Two judgement calls to review: "Skip the scroll urge" as a `Project` with no end (the other option is a Routine
or a Resource), and tickets as Projects (a one-hour ticket might be a Task).

## 10. Queries (unrun sketches; `$now`, `$today`, `$dow` from the caller)

```cypher
// Q2 due today: active Routines for today with no finishing result
MATCH (r:Routine:Want {status:'active'}) WHERE r.archived_at IS NULL AND $dow IN r.days
  AND NOT EXISTS { MATCH (e:Event) WHERE e.key = r.id + '|' + toString($today)
                   AND e.type IN ['done','skipped','missed'] }          // partial stays listed
RETURN r.title, r.essential, r.window_end;

// Q3 missed today
MATCH (e:Event) WHERE e.key ENDS WITH '|' + toString($today) AND e.type IN ['missed','skipped'] RETURN e.key, e.note;

// Q4 blockers and fixes for a Project, Task or Routine
MATCH (o:Obstacle {status:'open'})-[:BLOCKS]->(w:Want {id:$id})
OPTIONAL MATCH (fix:Task)-[:RESOLVES]->(o) RETURN o.title, o.severity, fix.title;

// Q5 what breaks if this slips
MATCH (d:Want)-[:DEPENDS_ON]->(w:Want {id:$id}) RETURN d.title, d.starts_at;

// Q6 who to ask about, with tie-breakers
MATCH (w:Want) WHERE w.status IN ['active','waiting'] AND w.archived_at IS NULL
  AND (w.last_asked_at IS NULL OR w.last_asked_at < $now - duration('P1D'))
RETURN w.title, w.criticality ORDER BY w.criticality DESC, w.due_at, w.title LIMIT 3;

// Q7 one container as context (the bounding PARA gives)
MATCH (c {id:$id})<-[:IN]-(n) WHERE n.archived_at IS NULL RETURN labels(n)[0] AS type, n.title, n.status;
```

## 11. Constraints and check script (each returns 0 rows)

```cypher
CREATE CONSTRAINT FOR (n:Project)  REQUIRE n.id IS UNIQUE;        // repeat for every label
CREATE CONSTRAINT FOR (n:Area)     REQUIRE n.slug IS UNIQUE;
CREATE CONSTRAINT FOR (n:Event)    REQUIRE n.key IS UNIQUE;       // results; nodes without key ignored
CREATE INDEX FOR (n:Want) ON (n.status, n.due_at);
```
```cypher
// 1 at most one home; 2 home is a container; 3 containers have no home
MATCH (n)-[r:IN]->() WITH n, count(r) AS k WHERE k > 1 RETURN n.id;
MATCH (n)-[:IN]->(c) WHERE NOT (c:Project OR c:Area OR c:Resource) RETURN n.id;
MATCH (c)-[:IN]->() WHERE c:Project OR c:Area OR c:Resource RETURN c.id;
// 4 completeness
MATCH (p:Project) WHERE p.outcome IS NULL RETURN p.id;
MATCH (a:Area) WHERE a.slug IS NULL OR a.charter IS NULL RETURN a.id;
MATCH (w:Appointment) WHERE w.starts_at IS NULL RETURN w.id;
MATCH (w:Want {due_kind:'hard'}) WHERE w.due_at IS NULL RETURN w.id;
// 5 Want label is on every actionable node
MATCH (n) WHERE (n:Project OR n:Task OR n:Routine OR n:Appointment) AND NOT n:Want RETURN n.id;
// 6 nothing active in an archived container; no DEPENDS_ON cycles; Area nesting
MATCH (n)-[:IN]->(c) WHERE n.archived_at IS NULL AND c.archived_at IS NOT NULL RETURN n.id;
MATCH (w:Want)-[:DEPENDS_ON*1..10]->(w) RETURN w.id;
MATCH (a:Area)-[:PART_OF*2..]->(:Area) RETURN a.id;
// 7 provenance, state expiry, complete Moves
MATCH (n) WHERE (n:Obstacle OR n:Want) AND n.source = 'jarvis' AND NOT (n)-[:FROM]->() RETURN n.id;
MATCH (s:State) WHERE s.value IS NOT NULL AND s.expires_at IS NULL RETURN s.slot;
MATCH (m:Move) WHERE m.action IS NULL OR m.reason IS NULL OR m.origin IS NULL OR m.outcome IS NULL RETURN m.id;
```

## 12. The five dry-run gaps

| Gap | Handled by |
|---|---|
| G1 late transition | `when_from`; anchor on `coalesce(when_from, at)` |
| G2 partial hides a routine | Q2 finishes only on done / skipped / missed |
| G3 recorded miss not shown | Q3 reads missed and skipped Events |
| G4 unordered ties | Q6 `ORDER BY` with tie-breakers |
| G5 check-ins leave no record | Move for every raised item; `last_asked_at` drives cooldown |

## 13. What this version costs and gains vs the Want-backbone version

| | PARA backbone (this) | Want backbone (02b) |
|---|---|---|
| Node labels | 11 plus the shared `:Want` | 7 |
| Edges | 8 | 6 |
| Filing decisions per message | type + home (4-step rule) | type + area |
| Browse one effort | `(:Project)<-[:IN]-()`, one hop | query over `SERVES` chains |
| Finished work | archive container and contents together | archive each node |
| Known filing risks | release as Project vs Appointment (fixed by test); Obstacle home (rule added); reels as Project (open) | none new |

## 14. Open questions

- **Is the secondary `:Want` label acceptable?** It removes the field duplication but means Project is both a
  container and a want. The alternative is repeating the set on four labels.
- **Reels urge:** Project, Routine or Resource?
- **Is a ticket always a Project?** Cut-off between Task and Project is "effort over days"; confirm.
- **Where does the inbox get surfaced?** Needed soon, not by use case 1.
- **`State`:** nodes, or properties on `Person{id:'me'}`?
