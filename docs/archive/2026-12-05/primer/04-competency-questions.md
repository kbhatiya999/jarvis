# 04. Competency questions and drift

How do you know an ontology is good? Not by how elegant it looks, but by whether it answers the questions it was
built for, and keeps answering them as the system grows.

## Competency questions

A **competency question (CQ)** is a question the system must be able to answer well. Writing them is the first
step of ontology design, before any types are chosen. Every later decision is judged against them.

Good CQs are:
- **Concrete:** "What blocks Sam from cooking dinner tonight?", not "support hurdles".
- **Grounded:** taken from real use, not imagined.
- **Testable:** you can write a query for each and check the answer on real data.

A design is then evaluated CQ by CQ: which nodes and relationships does each one touch, how many hops does it take,
and how easily could an agent get it wrong?

## Two sources of questions

There are two very different places CQs come from, and a design built from only one will be lopsided:

| Source | Example | Builds |
|---|---|---|
| **What the user asks** | "What hurdles do I have for dishwashing?" | a good *retrieval* system |
| **What the system must ask itself** | "Is now a good moment to speak?" "What is slipping today that nobody mentioned?" | a good *agent* |

The first kind can be mined from logs of past conversations. The second kind can't: users don't ask an assistant
whether it should interrupt them. It has to be derived from the product's vision. An agent whose ontology was
designed only from user questions will retrieve well and act poorly.

## Drift

**Drift** is when a system slowly moves away from what it was meant to be, through many small changes that each
looked reasonable. Common forms in assistant products:

- **Passivity drift:** every complaint ("too many reminders") is fixed by making the system quieter, until it never
  acts on its own. It looks polite and helps no one.
- **To-do-app drift:** the design slowly centres on tasks and reminders, and the deeper model of the person withers.
- **Store-of-stuff drift:** the memory becomes a well-organised archive of the user's information instead of an
  understanding of the user.
- **Synonym drift:** free-text tags multiply into near-duplicates.

## Catching drift

Two tools, at different levels:

1. **A vision** you can check against: one or two sentences saying what the product *is*. Ask of every design:
   does this move us towards that, or away? Judgement is required; that's the point.
2. **A charter of falsifiable checks:** short statements that can each be shown false by looking at real behaviour
   ("before any deadline lapses, the system took at least one action toward it"). Useful as tripwires and tests.

Checks are good at catching known failure modes; they can't tell you whether the whole design still serves the
vision. Use the vision for direction and the checks for guardrails. Don't let the checklist replace the judgement.

## A useful test: remove the obvious features

Imagine the most obvious features (tasks, reminders) didn't exist. How much of the design still makes sense? If
almost nothing survives, the product was really those features, and the deeper idea never made it into the design.

## Key takeaways

- Write competency questions first; judge every design decision against them.
- Mine user questions from real use, but derive the system's own questions from the vision.
- Drift is gradual and each step looks reasonable; check against the vision, and use falsifiable checks as tripwires.
