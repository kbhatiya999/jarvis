# 03. Modelling decisions

Every ontology is a stack of small decisions. This primer lists the ones that come up again and again, with the
usual rule of thumb for each. When you read a design doc, look for how it answered these.

## 1. Node, property, label or relationship?

The most important decision. Rules of thumb:

| Make it a… | When | Example |
|---|---|---|
| **Node** | it has its own identity, its own properties, several things point to it, or you start queries from it | a Contact, a Store, a product |
| **Property** | it only describes one thing and nothing else points to it | a task's `due_at` |
| **Label** | the things behave differently or need different required fields | `:Task` vs `:Hurdle` |
| **Relationship** | it connects two things that each have identity | `(task)-[:BLOCKED_BY]->(hurdle)` |

Common traps:
- **A topic as a node** when it's really a property (or a missing concept). If nobody stores facts *about* the
  topic, it may not deserve a node.
- **A person as a tag** (`#alex`) when they should be a node you can attach facts to.
- **A type as a property value** (`kind: 'hurdle'`) when hurdles need their own edges; then it should be a label.

## 2. How many types?

More types = more precise, but more chances to pick the wrong one. Fewer types = easier to file, but each type means
less. For memory written by an AI agent, aim for a **small closed set** where each type has a one-line test that
tells it apart from its neighbours.

## 3. Closed vs open vocabularies

- **Closed** (an enum): `status ∈ {open, waiting, done, dropped}`. Reliable to query, easy to validate.
- **Open** (free text): anything goes. Flexible, but drifts into synonyms.

Prefer closed wherever the value drives logic (status, kind, role). Keep free text for human-readable content.

## 4. Relationship design

For each relationship type decide:
- **Direction** and its reading: `(task)-[:BLOCKED_BY]->(hurdle)` reads "task is blocked by hurdle".
- **Domain and range:** which labels may sit at each end.
- **Cardinality:** exactly one (every item has one home), zero-or-one, or many.
- **Properties on the edge:** use them for facts about the *link* (`role`, `since`), not about either end.

A **closed set** of relationship types (say, a dozen) is far easier for an agent to use correctly than an open one.

## 5. Derived and denormalised fields

Sometimes you copy information onto a node so queries don't need hops: for example, storing the path of an item's
home (`home/kitchen`) on the item itself.

- Upside: common queries become 0 hops.
- Downside: copies can drift from the truth.
- Rules that make it safe: the source of truth stays the relationships; derived fields are **never set by hand**;
  one process recomputes them whenever their inputs change; a check script asserts they match.

## 6. Lifecycle and state

Decide what states each type moves through and which moves are allowed. Separate:
- **Status** (where it is in its life: open, done, declined)
- **Archived** (whether it's still in the active view)

Keep an item's own state separate from state it *inherits* (for example, "archived because its container was
archived"). Otherwise undoing the container's change damages the items.

## 7. Change over time: update or version?

When something changes, either:
- **Update in place:** typo fixes, status changes, small additions. History is lost, which is fine.
- **Create a new version** linked to the old one (`SUPERSEDES`), and archive the old one: when the earlier state
  matters (a method changed, a belief shifted, a fact about life changed).

Write the rule down. Otherwise an agent will version trivial edits and overwrite important history.

## 8. Time: when true vs when recorded

Two different times:
- **Valid time:** when it was true in the world ("lived abroad for 3 years, during college").
- **Record time:** when the system learned it (`created_at`).

Many personal memories have fuzzy valid times ("around college"), so designs often store a text version plus a
certainty level alongside exact timestamps.

## 9. Provenance: where did this come from?

Every derived belief should point to the evidence it came from (what the user said, what happened). This lets you:
- show the user *why* the system believes something,
- revise a belief when its evidence is contradicted,
- require a minimum amount of evidence before acting on a guess.

## 10. Privacy as a property of the graph

Some memory must not surface in normal use. If privacy lives only on derived nodes, the raw evidence (the user's
own words) can still leak through search. Privacy rules must cover the evidence too, and inheritance should take
the **strictest** setting along the chain.

## 11. Granularity

How big is one node? One idea per node makes linking and revising easy; one document per node makes reading easy
but hides structure. Personal-memory systems usually want **one idea per node**, with longer reference material
(a menu, a list of measurements) as a single node.

## 12. Evolution

Ontologies change. Plan for it: a schema version number, migrations that can be replayed, and a check script that
must pass before anything switches to the new shape.

## Key takeaways

- Node vs property vs label vs relationship is the decision that shapes everything else.
- Small closed sets of types, statuses and relationships beat rich open ones when an agent writes the data.
- Derived fields are fine if they are never hand-set and always checked.
- Write explicit rules for versioning, time, provenance and privacy; they are where real systems go wrong.
