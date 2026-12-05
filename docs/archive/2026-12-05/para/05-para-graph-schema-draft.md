# 05. PARA graph schema for Jarvis (draft)

Status: **draft, 2026-11-27.** Not applied to any graph. This is the *container-first* candidate from
[primer 09](../primer/09-container-vs-connection.md), written to be compared with the connection-first
[D′.1 model](../schema/01-model.md). It borrows D′.1's conventions (common properties, closed vocabularies,
check script) so the two can be compared fairly.

## 1. Design rules

1. **Three container labels, one state.** `Project`, `Area`, `Resource` are nodes. **Archive is not a node**; it
   is `archived_at` on any node (kb's pattern, [04](04-neo4j-repo-schemas.md)).
2. **Type is separate from place.** What something *is* (`Task`, `Note`, ...) is its label. Where it lives is one
   `IN` edge to a container. "Resource" is never a content type.
3. **Exactly one home.** Every content node has at most one `IN` edge. None means **inbox** (derived, no node).
4. **Placement means actionability.** Re-homing is an event, not an edit: it changes urgency and lifecycle.
5. **Areas emerge.** Start with a few seeded Areas; split or add only when the filing rules say so (Forte warns
   that Areas defined too early distort projects).
6. **Capture first, closed vocabularies, scalar properties only.** Same as D′.1.

## 2. Common properties (every node)

`id` (uuid, unique per label), `title` (≤100), `body`, `visibility` (normal / private / vault), `source`
(user / jarvis / import), `created_at`, `updated_at`, `archived_at`.

## 3. Containers

### Project: short-term effort, a goal, an end

| Property | Meaning |
|---|---|
| `status` | active / on_hold / done / dropped |
| `outcome` | what "done" looks like, one sentence (required) |
| `due_at`, `due_kind` | datetime; hard / soft / none |
| `goal` | optional: the larger goal it advances (Forte prefers project to goal over project to area) |
| `done_at` | set on done / dropped; archiving follows at the weekly review |
| `key` | external id (ticket number) |

A Project with no `due_at` and no `outcome` is probably an Area or a Resource. The check script flags it.

### Area: ongoing responsibility, a standard to keep, no end

| Property | Meaning |
|---|---|
| `slug` | stable id, never renamed (unique) |
| `standard` | what good looks like |
| `charter` | what belongs here; the filing rule |
| `trust` | Jarvis's autonomy, 0 to 1 |
| `review_every_days`, `last_reviewed_at` | review cadence |
| `default_visibility` | visibility new items in this Area start with |

Areas nest at most two levels: `(:Area)-[:PART_OF]->(:Area)`.

### Resource: interest, no responsibility

| Property | Meaning |
|---|---|
| `topic` | what it is about |
| `status` | active / dormant |
| `last_used_at` | when anything in it was last read or used; drives dormancy and archive suggestions |

**Area or Resource?** Ask: *if kb ignored this for a month, would a standard slip?* Yes: Area. No: Resource.
Store the answer's reason in `Event{type:'refiled'}` when it is changed.

## 4. Content nodes (what it is)

PARA says nothing about these. This is the minimum an acting assistant needs, kept small.

| Label | Test | Key properties |
|---|---|---|
| `Task` | one step kb or Jarvis does | `status` (open / waiting / done / dropped), `due_at`, `qty`, `waiting_on`, `wake_at` |
| `Routine` | something that repeats | `rrule`, `next_due_at`, `window_start`, `window_end`, `anchor`, `status` |
| `Event` | something kb said or that happened (capture log) | `type`, `at`, `when_text`, `key` |
| `Obstacle` | gets in the way of a Task, Routine or Project | `status` (open / eased / resolved), `severity` 0-3 |
| `Protocol` | reusable how-to | `status` (idea / trying / working / retired), `steps` (list) |
| `Principle` | what is good, off limits, preferred | `kind` (value / boundary / preference), `strength` |
| `Note` | knowledge that has no other role | `confidence`, `read_status` for sources |
| `Person` | someone | `relation`, `aliases`, stable identity properties |
| `Thing` | item, place, tool, card, device, source | `kind`, `owned`, `canonical_url`, flat `spec_*` |

Appointments are a `Task` with `starts_at` and `ends_at`. If that proves awkward, split out `Appointment`.
Situation, Move, Dynamic and Lesson from D′.1 (the person model) sit alongside unchanged; PARA does not
replace them.

## 5. Edges

| Edge | From to | Cardinality | Meaning |
|---|---|---|---|
| `IN` | content node to Project / Area / Resource | 0..1 (0 = inbox) | **the one home** |
| `SERVES` | Project to Area | 0..1 | which responsibility it moves forward (optional, per Forte) |
| `SUPPORTS` | Resource to Area / Project | 0..n | "if no project, the area it supports"; informational |
| `PART_OF` | Area to Area; Thing to Thing | 0..1 | containment (Area nesting max 2 levels) |
| `BLOCKS` | Obstacle to Task / Routine / Project | 1..n | in the way of |
| `RESOLVES` | Protocol / Task to Obstacle | 0..n | removes or eases |
| `GUIDES` | Protocol to Task / Routine / Project | 0..n | how to carry it out |
| `DEPENDS_ON` | Task / Project to Task / Project | 0..n | if the target slips, this breaks |
| `GOVERNS` | Principle to anything | 0..n | applies here |
| `USES {role}` | Protocol / Task / Routine to Thing | 0..n | role: tool, item, place, source |
| `INVOLVES {role}` | any to Person | 0..n | role: about, holder, waiting_on, with |
| `ABOUT` | Event / Note to any | 0..n | what it concerns |
| `FROM` | derived node to Event | 1..n | provenance |
| `SUPERSEDES` | node to older node of the same type | 0..1 | old one gets `archived_at` |

Cross-links are how an item belongs to several things without having several homes: `IN` is the single
actionability home; everything else is a link.

## 6. Filing procedure

1. **Capture:** write `Event{type:'said'}` with kb's words.
2. **Split** the message into single ideas.
3. **Type:** pick the label by the tests in section 4.
4. **Home**, first match wins:
   1. It advances a live Project: `IN` that Project.
   2. Else it supports an ongoing responsibility: `IN` the most specific Area whose `charter` fits.
   3. Else it is an interest with no standard: `IN` a Resource (create one only when 3+ items share a topic).
   4. Else no edge: **inbox**. Ask kb in the next batch.
5. **Link:** `BLOCKS` / `RESOLVES` / `GUIDES` / `GOVERNS` / `USES` / `INVOLVES` / `ABOUT`, plus `FROM` the Event.
6. **Dedupe:** search the same container first; update or supersede instead of duplicating.

## 7. Lifecycle (where PARA earns its keep)

| Move | How |
|---|---|
| Resource becomes Project (kb decides to act) | Create the Project; re-home the relevant items; `Event{type:'refiled', from_id, to_id, reason}`. Keep the Resource if other items remain. |
| Project ends | `status: done`, `done_at`. At weekly review set `archived_at` on the Project **and every node `IN` it, in one operation**, unless re-homed to an Area or Resource first (the useful notes). |
| Area ends (moved out, left job) | Same: re-home or archive all contents in one operation, then archive the Area. |
| Resource goes dormant | `last_used_at` older than 90 days: suggest archive; kb confirms. |
| Item changes home | Delete the old `IN` edge, create the new one, write the `refiled` Event. Never leave two. |

Archive keeps the `IN` edge, so an archived item still knows where it came from and can be restored by clearing
`archived_at`. Operational queries skip anything with `archived_at` set.

## 8. Constraints and indexes

```cypher
CREATE CONSTRAINT FOR (n:Project)  REQUIRE n.id IS UNIQUE;   // repeat for every label
CREATE CONSTRAINT FOR (n:Area)     REQUIRE n.slug IS UNIQUE;
CREATE CONSTRAINT FOR (n:Event)    REQUIRE n.key IS UNIQUE;  // attempts; nodes without key ignored
CREATE INDEX FOR (n:Project) ON (n.status, n.due_at);
CREATE INDEX FOR (n:Task)    ON (n.status, n.due_at);
CREATE INDEX FOR (n:Routine) ON (n.next_due_at);
CREATE INDEX FOR (n:Resource) ON (n.status, n.last_used_at);
CREATE FULLTEXT INDEX content_text FOR
  (n:Project|Area|Resource|Task|Routine|Obstacle|Protocol|Principle|Note|Person|Thing)
  ON EACH [n.title, n.body];
```

## 9. Check script (each returns 0 rows unless stated)

```cypher
// 1. at most one home
MATCH (n)-[r:IN]->() WITH n, count(r) AS k WHERE k > 1 RETURN n.id;
// 2. home is a container
MATCH (n)-[:IN]->(c) WHERE NOT (c:Project OR c:Area OR c:Resource) RETURN n.id;
// 3. containers have no home themselves
MATCH (c)-[:IN]->() WHERE c:Project OR c:Area OR c:Resource RETURN c.id;
// 4. Project completeness
MATCH (p:Project) WHERE p.outcome IS NULL RETURN p.id;
MATCH (p:Project {due_kind: 'hard'}) WHERE p.due_at IS NULL RETURN p.id;
// 5. Area completeness; nesting max 2 levels
MATCH (a:Area) WHERE a.slug IS NULL OR a.charter IS NULL OR a.standard IS NULL RETURN a.id;
MATCH (a:Area)-[:PART_OF*2..]->(:Area) RETURN a.id;
// 6. no active node in an archived container
MATCH (n)-[:IN]->(c) WHERE n.archived_at IS NULL AND c.archived_at IS NOT NULL RETURN n.id;
// 7. done or dropped Project that is overdue for archiving (report; 14 days)
MATCH (p:Project) WHERE p.status IN ['done','dropped'] AND p.archived_at IS NULL
  AND p.done_at < datetime() - duration('P14D') RETURN p.id;
// 8. soft limit: more than 15 active projects (report count)
MATCH (p:Project {status:'active'}) WHERE p.archived_at IS NULL
RETURN count(p) AS active_projects;
// 9. inbox size (report)
MATCH (n) WHERE (n:Task OR n:Routine OR n:Obstacle OR n:Protocol OR n:Principle OR n:Note)
  AND n.archived_at IS NULL AND NOT (n)-[:IN]->() RETURN count(n) AS inbox;
// 10. Projects with no Area (report; allowed, but worth seeing)
MATCH (p:Project) WHERE p.archived_at IS NULL AND NOT (p)-[:SERVES]->() RETURN p.id;
// 11. derived nodes have provenance
MATCH (n) WHERE (n:Obstacle OR n:Protocol OR n:Principle OR n:Note) AND NOT (n)-[:FROM]->() RETURN n.id;
// 12. superseded nodes are archived
MATCH ()-[:SUPERSEDES]->(old) WHERE old.archived_at IS NULL RETURN old.id;
```

## 10. Sample queries

```cypher
// Load one container as context (the bounding PARA gives)
MATCH (c {id: $id})<-[:IN]-(n) WHERE n.archived_at IS NULL AND n.visibility IN ['normal','private']
RETURN labels(n)[0] AS type, n.title, n.status ORDER BY type;

// What is active under each Area, via its Projects
MATCH (a:Area)<-[:SERVES]-(p:Project {status:'active'})
WHERE a.archived_at IS NULL AND p.archived_at IS NULL
RETURN a.title, collect(p.title) AS projects;

// Areas with no active project and a stale review: slipping standards
MATCH (a:Area) WHERE a.archived_at IS NULL
  AND coalesce(a.last_reviewed_at, a.created_at) < datetime() - duration({days: a.review_every_days})
RETURN a.title, a.last_reviewed_at;

// Resources worth promoting: many recent items, no Project
MATCH (r:Resource {status:'active'})<-[:IN]-(n) WHERE n.created_at > datetime() - duration('P30D')
WITH r, count(n) AS recent WHERE recent >= 3 RETURN r.title, recent;
```

## 11. Mapping to D′.1

| This draft | D′.1 | Difference |
|---|---|---|
| `Area` | `Commitment{scale:'standard'}` | separate label instead of a scale value |
| `Project` | `Commitment{scale:'outcome'}` | separate label; `SERVES` goes to Area only |
| `Task` | `Commitment{scale:'action'}` | same idea |
| `Routine` | `Commitment{scale:'habit'}` | same idea |
| `Resource` | `Commitment{scale:'curiosity'}` | **a container here, a want there** |
| `IN` | `IN_AREA` | targets three container types, not one |
| archive | `archived_at` | same |
| inbox | no `IN_AREA` | same |

The real differences: D′.1 puts all wants in one type and only Areas are containers; this draft makes Project
and Resource containers too, so a Resource can hold material and not just be one. This draft has no `SERVES`
chain below Project, so there is no deep hierarchy to keep consistent with `IN`.

## 12. Open questions

- **Is the Resource container needed?** D′.1 shows curiosities can be a want without holding items.
- **Task vs Project:** D′.1 allows an action to serve an outcome. Here a Task is `IN` a Project. Same, but one
  edge fewer.
- **Does `SERVES` stay optional?** Forte says yes. D′.1 requires an area for everything.
- **Where do Person and Thing live?** They are `IN`-less here (shared). Check this doesn't break the
  "one home" rule's promise of bounded context.
- **Comparison done:** see [06](06-comparison-with-d1.md). It found gaps in this draft (Project lacks progress and nudge fields) and favoured D′.1 as the backbone.
