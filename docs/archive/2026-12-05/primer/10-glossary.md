# 10. Glossary

Terms used across the primers and Jarvis's design docs. The number in brackets is the primer that explains it.

| Term | Meaning |
|---|---|
| **Action vocabulary** | The fixed set of things the agent can do: remind, coach-toward, check-in, encourage, seek-context, rescue, connect-people, just-talk, stay-silent (08) |
| **Active filter** | The standard condition that hides archived, private and inactive items from everyday queries (03) |
| **Archive** | In PARA, inactive material; in the graph, a state (a timestamp), not a place (05) |
| **Area** | PARA: an ongoing responsibility with a standard to keep and no end date (05) |
| **Belief** | Something the system infers about the person, held with confidence and evidence (06) |
| **Boundary** | Something the person has said no to; must be respected durably (06, 08) |
| **Capture** | Saving what the user said, raw, before deciding what it means (07) |
| **Cardinality** | How many relationships of a type a node may have: exactly one, zero-or-one, many (03) |
| **Charter** | A list of falsifiable checks used as tripwires against drift (04) |
| **Closed loop** | Sense → estimate → act → learn, continuously, aiming at outcomes (08) |
| **Closed vocabulary** | A fixed list of allowed values (an enum) (03) |
| **CODE** | Forte's Capture, Organise, Distil, Express (05) |
| **Competency question (CQ)** | A question the ontology must answer well; written before the design (04) |
| **Concept / class / type** | A kind of thing, such as Task or Hurdle (01) |
| **Connection-first** | Organising memory by what items link to, with no single home (09) |
| **Consolidation** | Periodic clean-up by a stronger model: merge duplicates, promote patterns, refresh summaries (07) |
| **Constraint** | A rule the database enforces, such as uniqueness (02) |
| **Container** | A PARA node (Project, Area, Resource) that holds content (05, 09) |
| **Container-first** | Organising memory so every item has one home container (09) |
| **Content type** | What an item *is* (task, obstacle, method, note…), separate from where it lives (05, 09) |
| **Cypher** | Neo4j's pattern-matching query language (02) |
| **Derived field** | A copy of information stored for speed, recomputed automatically, never hand-set (03) |
| **Drift** | Gradual movement away from the product's purpose through small reasonable-looking changes (04) |
| **Edge / relationship** | A typed, directed link between two nodes (02) |
| **Episodic memory** | What happened and how it went (06) |
| **Evidence bar** | Minimum support (e.g. three independent events, or confirmation) before a belief affects behaviour (06) |
| **Expiry (TTL)** | When fleeting state stops counting, such as "in bed" expiring after an hour (07) |
| **Folksonomy / tags** | Free labels with no agreed meaning (01) |
| **Fulltext index** | An index for searching words inside text (02) |
| **Hop** | Following one relationship in a query (02) |
| **Identity rule** | How to tell whether two items are the same thing (01) |
| **Inbox** | Captured items that haven't been given a home yet (05, 07) |
| **Instance** | One particular thing of a concept, such as "wash the dishes" (01) |
| **Intention** | Anything the person (or agent) wants to be true; reminders, goals, routines and values are shapes of it (08) |
| **Intermediate packet** | Forte: a small reusable building block, like a checklist (05) |
| **Intervention** | A recorded decision by the agent: what it said or deliberately held back, why, and how it landed (08) |
| **is-a / part-of** | The two kinds of hierarchy: kind-of vs piece-of (01) |
| **Label** | A node's type in a property graph (02) |
| **LLM** | Large language model, the AI that reads and writes memory (07) |
| **Node** | A thing in a graph (02) |
| **Ontology** | An agreed model of what exists in a domain, how it relates, and what must hold (01) |
| **Open / closed world** | Whether missing data means "false" or "unknown" (01) |
| **PARA** | Projects, Areas, Resources, Archives: Forte's method of organising by actionability (05) |
| **Pattern** | A recurring behaviour the system believes it has noticed, held as a belief (06) |
| **Person model** | A living model of one person: wants, standards, obstacles, methods, patterns, the moment (06) |
| **Project** | PARA: a short-term effort with a goal and an end (05) |
| **Property** | A key–value pair on a node or relationship (02) |
| **Property graph** | A graph of nodes and relationships that both carry properties; Neo4j's model (02) |
| **Provenance** | Where a piece of memory came from; usually a link back to the original event (03) |
| **Query template** | A stored, tested query the agent fills with parameters instead of writing its own (07) |
| **RDF** | The triple-based graph standard of the Semantic Web (02) |
| **Resource** | PARA: a topic of interest with no responsibility attached (05) |
| **Schema** | The storage shape that implements an ontology (01) |
| **Semantic memory** | Lasting knowledge about the person (06) |
| **Standing value** | An intention with no time fields, such as "be healthier" (08) |
| **Supersede** | Replace an item with a new version linked to the old one, archiving the old (03) |
| **Taxonomy** | A tree of is-a categories (01) |
| **Valid time / record time** | When something was true vs when the system learned it (03) |
| **Vision** | The one-sentence statement of what the product is, used to judge drift (04) |
| **Working memory** | The current moment: activity, place, energy, free time (06) |
