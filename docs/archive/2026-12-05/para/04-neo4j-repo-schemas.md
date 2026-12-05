# 04. Two Neo4j repos, read in detail

Read 2026-11-27 via page fetches (README, docs, migrations). Neither models PARA. Both are useful prior art.
Anything not read is listed under "Not verified".

## okolovmark/kb ([repo](https://github.com/okolovmark/kb))

Personal notes, tasks and session history in one graph. Read: README, docs/model.md, src/kb/db.py.

**Labels.** Every record is `Record` plus one kind label: `Task`, `Note`, `Howto`, `Feedback`, `Reference`,
`Decision`, `Session`. Support nodes: `Event` (history), `Counter` (id generator), `Meta`.

**Scope is a property, not a node.** `Record.scope` is `global`, `personal`, or a project name (project names
map to directories in a config file). Indexed. Inside a project you see that project plus `global`.
No Project, Area or Scope node exists. Tags are a list property checked against a closed vocabulary.

**Relationships (closed vocabulary, each with `created_at`):**
`RELATED`, `SUPERSEDES` (new to old), `BLOCKS` (blocker to blocked), `PART_OF` (child to parent),
`OPENED_IN` (record to creating session), `TOUCHED` (session to record), `ON` (Event to Record).

**Patterns worth borrowing:**
- **Event log per record.** `(:Event {kind, at, payload})-[:ON]->(:Record)` with kinds `created`, `edited`,
  `done`, `skip`, `snooze`, `promoted`, `archived`, `superseded`, `merged`, `linked`. Edits keep before/after in
  `payload`. Archive is an event plus an `archived_at` property, not a container (matches our primer).
- **Task scheduling as properties:** `sched` (`hard|soft|age|window|once`), `due`, `window_rrule`, `skips`,
  `snoozed_until`, `escalation`.
- **Uniqueness constraints** on `Record.id`, `Record.slug`, `Session.session_id`; full-text index over
  `title`, `summary`, `body`.
- **Pin levels** (`pinned`, `pin_level`: critical/normal) for what always loads into the agent's context.

**Not verified:** cli.py, records.py, scopes.py, docs/adr, tests; how `Meta` is used; the Cypher behind
`kb link`.

## LeeChanJu/knowledge-os ([repo](https://github.com/LeeChanJu/knowledge-os))

Governed knowledge graph: the agent proposes, a human approves. Read: README, `migrations/001_core.cypher`.

**Labels (each unique on `id`):** `Source`, `Document`, `DocumentVersion`, `Chunk`, `Entity`, `Assertion`,
`Proposal`, `Approval`, `Event`, `Decision`, `Action`, `Workspace`, `User`.

**Evidence chain:** `Source -> Document -> DocumentVersion -> Chunk -> Assertion`.
Relationships named in the README: `SUPPORTED_BY` (Proposal to Chunk), `SUPERSEDES`, `CURRENT_VERSION`.

**Proposal to approval flow:**
1. Extraction can only create a `Proposal`, linked to its evidence chunks. It has a SHA-256 content identity,
   a type (assertion, decision, event) and a lifecycle state.
2. Approval re-checks ontology version, time bounds, evidence and supersession, then writes the canonical
   `Assertion`/`Entity`/`Decision`/`Event` in one transaction.
3. Approve and reject both write an immutable `Approval` record and an audit entry.
4. MCP and connectors cannot approve. Only the REST review path or a CLI can.

**Patterns worth borrowing:** bitemporal-style validity (`valid_from`, `valid_to`, half-open); `Action` nodes
with `execution_status` that stays `NOT_EXECUTED` after approval; idempotency keys; keeping semantic events
separate from operational ones (`event_class`).

**Not verified:** relationship types beyond the three above; the Approval-to-Proposal edge; vector index
migrations 002-009; `config/ontology.yaml` (could define project/area entity types).

## Comparison with a PARA graph

| | kb | knowledge-os | PARA would need |
|---|---|---|---|
| Container nodes | none (scope string) | none (`Workspace`) | Project, Area, Resource nodes |
| Archive | event + timestamp | supersession | state, not container |
| Content typing | kind label | Entity/Assertion | separate from placement |
| Placement | `scope` property | `Workspace` | one-home edge plus cross-links |

**Conclusion.** Neither repo gives a PARA schema. kb is the better model for records, events and archive
handling. knowledge-os is the better model if agent writes need human approval. The container nodes with
a home edge remain our own design.
