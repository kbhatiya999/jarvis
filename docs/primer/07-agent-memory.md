# 07. Memory for LLM agents

Jarvis's memory is read and written by a large language model (LLM), not by forms and code alone. That changes what
makes an ontology good. This primer covers the patterns that matter.

## The LLM is the writer and the classifier

In a normal app, a form decides where data goes. In agent memory, the model decides, every time:
- what kind of thing this is,
- where (or what) it belongs to,
- whether it already exists,
- how to link it.

Every decision is a chance to be wrong, and mistakes compound: a duplicate today becomes two diverging copies next
month. Design for a model of **moderate** ability: capable, but not reliable at subtle distinctions under time
pressure.

## Patterns that make agent memory reliable

**1. Small, closed vocabularies.** A dozen relationship types, a handful of node types, enumerated statuses. Every
near-synonym (`schema`, `schema-review`, `jarvis-schema`) is a coin flip for the model.

**2. A test for every choice.** For each type, a one-line test that tells it apart from its neighbours:
"a commitment to act once → task; a reusable how-to with no commitment → method". Tests beat definitions.

**3. Rules stored where the model reads them.** Put definitions, tests and examples in the graph itself (schema
nodes), or in the instructions the model loads every time. Don't rely on the model remembering.

**4. Capture separately from organising.** Writing what the user said should be nearly impossible to get wrong:
save the raw words as an event. Deciding what it means and where it goes can happen in a separate step, with more
context, or later in a batch. This mirrors PARA's "capture freely, organise later".

**5. Split before classifying.** One message often contains several things ("the bin is full, I want to empty it
daily, but tying the bags is annoying" = one routine + one obstacle). Split into single ideas first, then classify
each.

**6. Check for duplicates before writing.** Search for a similar item in the same context and update it instead of
creating a new one.

**7. Stored query templates.** Instead of writing database queries from scratch, the model picks a named template
("today", "blockers for X") and fills in parameters. Fewer syntax errors, consistent results, and the templates can
be tested.

**8. Bounded context.** A language model has a limited context window, and every token costs time and money. Good
memory design lets a question load one small, relevant slice (one area, one project, the current moment), not the
whole graph. Summaries on containers help.

**9. Provenance on everything.** Each derived item points back to what the user actually said. When the model
misreads, the original words are still there to re-derive from.

**10. A check script.** Rules the model is supposed to follow (one home per item, no orphan beliefs, privacy
propagated) are verified by code, regularly and before any migration.

## Hierarchical memory

Agent memory is often layered by speed and cost:
- **Hot:** what the agent needs every moment (the current state, today's items). Small, often cached on the device.
- **Warm:** the full model, queried on demand.
- **Cold:** heavy reflection and reorganisation done occasionally by a stronger model ("consolidation": merge
  duplicates, promote patterns, refresh summaries).

A cheap model on a phone can then handle quick reads and simple writes, and hand the hard thinking to a bigger
model.

## Where agent memory goes wrong

- **Synonym sprawl:** tags and categories multiply.
- **Triple storage:** the same idea saved as an event, a fact and a task, each worded differently, never linked.
- **Misused types:** the "value" category fills up with things that aren't values because nothing better fit.
- **System chatter as memory:** every internal step logged as if it were a memory, drowning the real ones.
- **Stale state:** "the user is in bed" recorded at 8 AM still blocking actions at noon. Moment-to-moment state
  needs expiry times.

## Key takeaways

- The model classifies on every write; design so it's hard to classify wrongly.
- Closed vocabularies, explicit tests, rules in the graph, query templates, check scripts.
- Capture raw first; split, classify and link as separate steps.
- Keep context small; give fleeting state an expiry.
