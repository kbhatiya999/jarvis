# 09. Container-first vs connection-first

There are two broad ways to organise a personal knowledge graph for an assistant. Jarvis has a candidate design in
each style. This primer explains both neutrally and gives you the questions to compare them.

## The shared starting point

Both start by asking **"What is it?"**: separating kinds of content (an action, an obstacle, a method, a lasting
statement, something that happened, a person). They differ on the second question.

| | Container-first | Connection-first |
|---|---|---|
| Second question | **"Where does it live?"** (really: how actionable is it?) | **"What does it connect to?"** |
| Organising unit | containers: Project, Area, Resource | the person's intentions, obstacles, people, domains of life |
| Every item has… | exactly one home, plus optional cross-links | no home; any number of meaningful links |
| Inspired by | PARA (primer 05) | person models and closed-loop agents (primers 06, 08) |

## Container-first, in brief

Each item lives in one container. Containers carry their own facts: a project's outcome and deadline, an area's
standard and filing rules. Archiving a container archives everything inside. New items without a home sit in an
inbox until filed.

```
(Task "buy a stool") -[:IN]-> (Area "Home › Kitchen")
(Project "Ship ticket 123") -[:SERVES]-> (Area "Work")
```

**Strengths**
- Familiar mental model; easy to explain and browse.
- "Where does this go?" always has an answer, and the inbox shows what hasn't been decided.
- Containers bound context: load one area or project, not the whole graph.
- Actionability is built in: project > area > resource.

**Weaknesses and risks**
- Filing is a decision on every write, and the Area-vs-Resource boundary is a common source of mistakes.
- One home is a folder constraint; real items often belong to several things equally.
- The design gravitates towards *organising information*; the model of the person (patterns, the moment, what
  helps) has to be added deliberately or it goes missing.

## Connection-first, in brief

Items have no home. Their meaning comes from their links: this obstacle blocks that intention; this method solves
that obstacle; this event involves that person; this intention belongs to the health domain. Domains of life are
usually a small fixed set used as a tag-like link, not as folders.

```
(Hurdle "can't reach the top shelf") -[:BLOCKS]-> (Intention "keep the kitchen clean")
(Intention "be healthier")  // standing value: no dates, still a first-class node
```

**Strengths**
- No filing dilemma; an item links to whatever it relates to.
- Centred on the person's wants (intentions) and obstacles, which is what an acting agent reasons about.
- Fits the "intention as general unit" idea: reminders, routines, projects and standing values are one type with
  different fields.

**Weaknesses and risks**
- Without containers, "show me everything about my kitchen" depends on links being complete and consistent.
- Free linking can sprawl: many relationship types, many ways to say the same thing.
- Without strong rules, it degrades into a tag soup (the failure mode that triggered the redesign in the first place).
- Context bounding needs another mechanism (domains, recency, the current moment).

## They're not as far apart as they look

Hybrid designs are common:
- Container-first designs add direct links (obstacle → method, item → person) so common questions don't go through
  the container.
- Connection-first designs add a small fixed set of domains (like PARA Areas) so browsing and bounding still work.
- Either can put an "intention" at the centre: in container-first, a project-shaped intention can act as a
  container for its steps.

The real question is **which one is the backbone**, the structure everything else hangs off when rules conflict.

## How to compare them

Use the tools from the earlier primers:

1. **Competency questions (primer 04).** For each question, user-asked and system-asked, trace the route in each
   design: which nodes, which links, how many hops, how many choices the agent must make.
2. **The agent-writing test (primer 07).** For ten real messages, file each one in both designs. Count the choices
   per message and how often two careful people would disagree.
3. **The vision test (primers 06, 08).** Does the design hold a model of the person (wants, patterns, the moment,
   what helps), or mainly an organised store of their information?
4. **The remove-the-obvious test (primer 04).** Delete tasks and reminders. What's left?
5. **Drift risk.** Which failure is each design more prone to: filing friction and store-of-stuff drift
   (container-first), or tag-soup and sprawl (connection-first)?
6. **Migration cost.** How much existing data maps cleanly, and how much needs judgement?

## Key takeaways

- Both separate "what is it?". They differ on "where does it live?" vs "what does it connect to?".
- Container-first: bounded, familiar, actionability built in; risks filing friction and losing the person model.
- Connection-first: person- and intention-centred, no filing; risks sprawl and weak boundaries.
- Hybrids are normal; decide which structure is the backbone, then test against competency questions and the vision.
