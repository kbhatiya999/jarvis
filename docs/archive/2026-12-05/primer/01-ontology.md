# 01. What is an ontology?

## The short answer

An **ontology** is an agreed answer to three questions about some part of the world:

1. **What kinds of things exist?** (concepts, also called classes or types)
2. **How do they relate to each other?** (relations)
3. **What must always be true about them?** (rules, also called constraints or axioms)

The word comes from philosophy (the study of what exists). In computing it means something practical: a shared,
explicit model of a domain that both people and programs can rely on.

## A tiny example

Domain: Sam's chores.

- **Concepts:** Person, Chore, Hurdle (something that gets in the way), Tool.
- **Relations:** a Person *does* a Chore; a Hurdle *blocks* a Chore; a Tool *helps with* a Chore.
- **Rules:** every Chore has exactly one name; a Hurdle must block at least one thing; a Tool can't block anything.

With that agreed, "the dishes" becomes an **instance** of Chore, "no clean sponge" an instance of Hurdle, and the
fact that the second blocks the first is an instance of the *blocks* relation.

## Concepts vs instances

| Level | Example | Also called |
|---|---|---|
| Concept | Chore | class, type, label |
| Instance | "wash the dishes" | individual, node, record |

Most design mistakes come from confusing the two: for example, making "Dishwashing" a type when it is really one
instance of Chore, or making each brand of sponge its own concept.

## Identity: when are two things the same thing?

Every concept needs an **identity rule**: what makes two instances the same thing, or different?

- Two Chores called "dishes" and "wash the dishes": same thing or not?
- A fact that changed ("office days are Tue only" → "Tue, Wed, Thu"): one fact updated, or two facts, one replacing
  the other?

Without identity rules you get duplicates, and duplicates are the main way a memory system rots. A good ontology
says, for each concept, how to tell whether something already exists before creating it.

## Ontology vs schema vs taxonomy vs tags

These words get mixed up. They are related but not the same:

| Term | What it is | Example |
|---|---|---|
| **Ontology** | The *meaning*: concepts, relations, rules, identity | "A Hurdle blocks something the person wants to do" |
| **Schema** | The *storage shape* that implements an ontology in a database | `(:Hurdle {id, title, status})-[:BLOCKED_BY]-…` |
| **Taxonomy** | A tree of *is-a* categories | Food → Spice → Cumin |
| **Tags (folksonomy)** | Free labels people attach, with no agreed meaning | `#kitchen #dishes #dishwashing #cleaning` |

An ontology can be implemented by many schemas. A taxonomy is one kind of structure an ontology may contain. Tags
are what you get when there is no ontology: easy to add, hard to rely on. Five near-identical tags
(`dishes`, `dishwashing`, `kitchen`, `cleaning`, `sink`) are the classic symptom.

## Two kinds of hierarchy

- **is-a** (a kind of): a Routine *is a kind of* Intention. Inherits meaning.
- **part-of** (a piece of): a Step *is part of* a Plan. Doesn't inherit meaning; describes composition.

Mixing these up is common: "Kitchen is part of Home" (part-of) is not the same as "Kitchen is a kind of Home".

## Open-world vs closed-world

- **Closed world:** if the database doesn't say it, it's false. Most application databases work this way.
- **Open world:** if the database doesn't say it, it's unknown. Formal ontologies (OWL, the Semantic Web) work this way.

A personal assistant usually needs a mix: "no deadline recorded" means *no deadline* (closed), but "no allergy
recorded" means *we don't know* (open). Good designs say which applies where.

## Why an ontology matters more for an AI agent

When a human fills a database, the form enforces the shape. When a language model writes to memory, nothing does,
unless the ontology is small, clear and written down where the model can read it. Every ambiguity becomes an
inconsistent write. So for agent memory, an ontology is judged less by how expressive it is and more by **how hard
it is to use wrongly**. Primer 07 goes deeper.

## Key takeaways

- An ontology answers *what exists, how it relates, what must hold*.
- Separate concepts from instances; give every concept an identity rule.
- Schema is storage; ontology is meaning. Tags without an ontology drift into synonyms.
- For agent memory, prefer a small ontology that's hard to misuse over a rich one that's easy to misuse.
