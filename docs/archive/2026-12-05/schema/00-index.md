# Schema: start here

Jarvis's memory is a Neo4j graph shaped by the **cognition-first ontology D′.1**. Every node type plays a role in
the loop Jarvis runs moment by moment: sense, want, constrain, diagnose, execute, predict, act, learn.

| Doc | What's in it |
|---|---|
| [01-model.md](01-model.md) | The schema: 13 node types, 13 relationships, properties, closed vocabularies, filing procedure, life areas, rules, indexes, check script |
| [02-queries.md](02-queries.md) | The query catalogue: 34 write templates (W01–W34) and 47 read templates (R01–R42 plus variants), with the composite commands `brief`, `today`, `check in` |
| [../usecases/00-index.md](../usecases/00-index.md) | Six long scenarios from kb's real usage, dry-run step by step through the templates, and the 25 gaps they found (23 fixed) |

Read the [primers](../primer/00-index.md) first if "ontology", "property graph" or "competency question" are new.

## The model on one page

```
Sense ─→ Want ─→ Constrain ─→ Diagnose ─→ Execute ─→ Predict ─→ Act ─→ Learn
Situation Commitment Principle  Obstacle  Protocol   Dynamic   Move   Lesson
        + Person, Thing, Quote (the world)  + Event (what was said and happened)  + Fact (fallback)
```

- **Commitment** holds every want: life areas (`standard`), projects (`outcome`), routines (`habit`), steps
  (`action`), fixed blocks (`appointment`) and interests (`curiosity`), linked by `SERVES`.
- **Every content node sits in exactly one life area** through `IN_AREA`; none means the inbox.
- **Capture first:** what the user says is logged as an `Event`, and everything derived points `FROM` it.
- **Privacy is part of the graph:** `visibility` normal / private / vault on every node, with area defaults and
  propagation to the source Event.
- **Secrets are never stored.**
