# Primer: start here

These primers teach the ideas you need **before** reading Jarvis's design docs or code. None of them assume you
have seen the project. Read them in order; each builds on the one before.

Jarvis is a voice-first assistant that keeps a **living model of one person** and, moment by moment, tries to do
the single most useful thing for them, or stays quiet. Its memory is a graph database. How that memory is shaped
(its **ontology**) is the most important design decision in the project, and there are two competing answers.
These primers give you the vocabulary to judge them.

## Reading order

| # | Primer | You'll be able to answer |
|---|---|---|
| 01 | [What is an ontology?](01-ontology.md) | What are concepts, instances, relations and identity? How is an ontology different from a schema, a taxonomy or tags? |
| 02 | [Property graphs](02-property-graphs.md) | What are nodes, labels, properties, relationships and hops? How does a graph query read? |
| 03 | [Modelling decisions](03-modelling-decisions.md) | Node or property? Label or field? When do you version, derive or denormalise? |
| 04 | [Competency questions and drift](04-competency-questions.md) | How do you know an ontology is good? What is drift and how do you catch it? |
| 05 | [PARA](05-para.md) | What are Projects, Areas, Resources and Archives, and what does "organise by actionability" mean? |
| 06 | [Person models](06-person-models.md) | What does it mean to model a person? Semantic, episodic and working memory; beliefs with evidence |
| 07 | [Memory for LLM agents](07-agent-memory.md) | How does a language model read and write structured memory without making a mess? |
| 08 | [Closed-loop agents](08-closed-loop-agents.md) | Sense, estimate, act. Active vs passive. Why "staying silent" is a decision |
| 09 | [Container-first vs connection-first](09-container-vs-connection.md) | The two ways to organise a personal knowledge graph, and how to compare them |
| 10 | [Glossary](10-glossary.md) | Every term used in the primers and design docs, in one place |

## The two competing ideas, in one paragraph

**Container-first** (PARA-based): every piece of memory has exactly one home, a Project, an Area or a Resource,
ranked by how actionable it is. "What is it?" and "Where does it live?" are separate questions. **Connection-first**
(person-graph): memory items have no home; their meaning comes from what they connect to: a person, an intention,
a hurdle, a domain of life. Both can store the same facts. They differ in what is easy to ask, what is easy to get
wrong, and how well they serve an agent that has to act in the moment. Primer 09 compares them; primers 01–08 give
you the ground to stand on.

## Conventions

- Examples use a fictional user, **Sam** (they/them), and everyday life: chores, work tickets, groceries, health.
- Code samples are Cypher (the Neo4j query language); primer 02 explains enough to read them.
- "Jarvis" means the assistant; "the user" means the one person it models.
