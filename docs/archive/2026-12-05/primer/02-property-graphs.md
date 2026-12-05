# 02. Property graphs

Jarvis stores memory in **Neo4j**, a *property graph* database. This primer covers the building blocks and just
enough Cypher (Neo4j's query language) to read the design docs.

## The building blocks

| Block | What it is | Example |
|---|---|---|
| **Node** | A thing | Sam; the task "pay the electricity bill" |
| **Label** | A node's type (a node can have several) | `:Task`, `:Content` |
| **Property** | A key–value pair on a node or relationship | `title: "Pay the electricity bill"`, `due_at: 2026-11-27T20:00` |
| **Relationship** | A typed, directed link between two nodes | `(task)-[:BLOCKED_BY]->(hurdle)` |

Relationships always have a direction and exactly one type, and they can carry properties too
(`[:WITH {role: 'holder'}]`).

Drawn as text, the way Cypher writes it:

```
(:Task {title: "Wash the dishes"})-[:BLOCKED_BY]->(:Hurdle {title: "No clean sponge"})
```

Round brackets are nodes, square brackets are relationships, arrows show direction.

## Reading Cypher

Cypher describes a *pattern* and asks the database to find every place it matches.

```cypher
MATCH (t:Task)-[:BLOCKED_BY]->(h:Hurdle)
WHERE t.status = 'open'
RETURN t.title, h.title
```

"Find open tasks and the hurdles blocking them." The other verbs you'll meet:

| Verb | Does |
|---|---|
| `MATCH` | find a pattern |
| `WHERE` | filter |
| `RETURN` | choose what to send back |
| `CREATE` | make new nodes or relationships |
| `MERGE` | find, or create if missing (used to avoid duplicates) |
| `SET` | change properties |
| `OPTIONAL MATCH` | like MATCH, but keep going if nothing matches |

`$name` is a **parameter**: a value supplied at run time. Stored query templates use parameters so an agent fills
in values instead of writing queries from scratch.

## Hops

A **hop** is following one relationship. Hop count is the main cost lever in graph design.

- **0 hops:** read properties of the node you already have. `t.status`
- **1 hop:** follow one relationship. Task → its Hurdle.
- **2 hops:** Task → Hurdle → the Playbook that solves it.

Each hop is cheap for the database but costs something elsewhere: longer queries, more chances for an agent to
write the pattern wrong, and more text to fit into a language model's context. Ontology redesigns often aim to
"reduce hops": put the most common question within 0–1 hops of where you start.

## Indexes and constraints

- An **index** makes lookups by a property fast (`due_at`, `status`, `title`).
- A **uniqueness constraint** stops two nodes with the same label from sharing a value (`id`).
- A **fulltext index** lets you search words inside text properties, across labels.

Index list properties with care: a property holding a list (like `tags: [...]`) is cheap to store but harder to
filter on than a single value.

## Property graphs vs RDF (briefly)

There are two main families of graph data:

| | Property graph (Neo4j) | RDF / Semantic Web |
|---|---|---|
| Unit | nodes and relationships with properties | triples: subject – predicate – object |
| Relationship properties | yes, directly | needs extra modelling (reification) |
| Schema | optional, by convention | formal ontologies (RDFS, OWL) |
| Reasoning | by queries you write | built-in inference engines |

Jarvis uses a property graph: simpler to work with, and the "rules" live in conventions, stored templates and
check scripts rather than a reasoner.

## A word on scale

Free hosted tiers have limits (for example, around 200,000 nodes and 400,000 relationships). For one person's
memory that is plenty, unless the design logs every heartbeat of the system as a node. Design for what is worth
remembering, not for everything that happens.

## Key takeaways

- Nodes (with labels and properties) plus directed, typed relationships.
- Cypher matches patterns: `MATCH (a)-[:REL]->(b) WHERE … RETURN …`.
- A hop is one relationship followed; fewer hops for common questions means simpler, cheaper, safer queries.
- Constraints and indexes enforce identity and speed; they are part of the design, not an afterthought.
