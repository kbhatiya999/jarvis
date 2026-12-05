# Discussion 1: container-first vs connection-first vs cognition-first

Date: 2026-11-26. Status: open for discussion; nothing decided or applied.

Prerequisites: [primer 09](../primer/09-container-vs-connection.md) and the primers before it.
Design sources (local, gitignored): `.scratch/ontology-para.md` (container-first, v1.1),
`.scratch/core-idea.md` and `.scratch/core-architecture.md` (vision and the intention-centred model),
`.scratch/competency-questions.md` (CQ1–25 from real use, J1–J6 from the vision),
`.scratch/ontology-reviews.md` (review history).

Examples are lightly anonymised versions of real usage.

## 1. The two candidates, at their best

Comparing the messy live graph against a clean new design would be unfair, so both are stated in their best form.
Both share the same person-model loop from v1.1:
- patterns with an evidence bar
- observations with expiry for the moment
- interventions with outcomes
- durable declines

That part isn't in dispute.

### A. Container-first (PARA v1.1)

- **Containers:** Area (with `standard`, `charter`, `trust`, sub-areas up to 2 levels), Project (outcome, deadline,
  `SERVES` one Area), Resource (topic of interest). Archive is a state.
- **Content types:** Task, Routine, Hurdle, Playbook, Experience, Note. Each has exactly one `IN` home (inbox if
  none), optional `ALSO_IN`.
- **Entities:** Contact, Item, Place, PriceCheck, Event.
- **12 edges.** Derived `home_path` gives 0-hop scoping.

### B. Connection-first (intention-centred)

The model the vision describes (core-idea §4), cleaned up with what the reviews taught us:
- **Intention** is the one actionable type. Its shape comes from its fields:
  - deadline + stakes: project-like
  - cadence: routine
  - neither: a standing value
  - a parent: a step
- **Knowledge types:** Hurdle, Method (playbook), Experience, Note, plus Contact, Item, Place, PriceCheck, Event.
- **Domains:** a small fixed set (the 7–8 life areas), linked, not used as folders. Topics of interest are optional
  nodes.
- **No homes.** Items carry meaning through links: `BLOCKS`, `SOLVES`, `PART_OF` (step → intention), `ABOUT`,
  `WITH`, `REFS`, `IN_DOMAIN`.
- Same closed-vocabulary discipline: a fixed edge set, schema nodes, query templates, a check script.

## 2. The six tests

### Test 1: competency questions (routes and hops)

| Question | A: container-first | B: connection-first | Edge |
|---|---|---|---|
| CQ2 today, essentials first | Routines + Tasks + Projects, 0 hops via derived fields; 3 labels to union | one `Intention` scan, shape by fields, 0 hops | **B** (one label) |
| CQ6 office work + hurdles | `home_path` under Work, then `BLOCKED_BY`, 0–1 | domain = work, then `BLOCKS`, 0–1 | tie |
| CQ7 state of a project | Project + content in its home | intention + steps via `PART_OF` + linked hurdles | tie |
| CQ10 standing facts for an area | Notes by `home_path`, 0 | Notes by domain, 0–1 | **A** slightly |
| CQ12–13 blockers, then fixes | `BLOCKED_BY` → Hurdle ← `SOLVES` | `BLOCKS` → Intention; Method `SOLVES` Hurdle | tie |
| CQ14 step-by-step guide | Task/Routine `REFS` Playbook + reference Notes in same home | Intention `REFS` Method + Notes in same domain | tie |
| CQ18 a topic I'm exploring | everything in the Resource, 0 hops | topic node ← linked items, 1 | **A** |
| CQ20 a person, theirs vs mine | `WITH{about/holder}` | same | tie |
| "Show me everything about my kitchen" | one container, complete by construction | depends on every item linking to the sub-domain | **A** |
| J1 state now / J3 speak or hold | observations (shared) | same | tie |
| J2 what is slipping | 3 labels + area review dates | one label + domain review dates | **B** slightly |
| J5 slack for something neglected | forming Routines + soft Projects + area standards (standing values live in a text field) | standing-value Intentions are first-class, 0 hops | **B** |

**Reading:** A wins on bounded browsing ("everything about X"). B wins wherever Jarvis reasons about *what the user
wants*, because one type with shapes is simpler than three types plus a text field. Hop counts are close; neither
design is slow.

### Test 2: the agent-writing test (choices per message)

Six representative messages, filed in each design. "Choices" = decisions the agent must make that two careful
people could disagree on.

| Message (anonymised) | A: container-first | B: connection-first |
|---|---|---|
| "The bin is full; I want to empty it daily, but tying bags and changing clothes to go out are hurdles" | split into 3; Routine vs Task; home Area Home (vs Supplies?); 2 Hurdles homed where? (Routine's area or own) → **5** | split into 3; Intention (cadence); 2 Hurdles `BLOCKS` it; domain home → **3** |
| "Add a step stool to the shopping list: it solves not reaching the top shelf" | Task; home Kitchen vs Supplies; `SOLVES` hurdle; `REFS` Item → **3** | Intention (step); `SOLVES` hurdle; `REFS` Item; domain → **2** |
| "Ticket 123 is blocked: setup isn't done locally, needs the develop branch" | Hurdle; home = the Project (or Work › Office?); `BLOCKED_BY`; Task for setup in Project → **3** | Hurdle `BLOCKS` the ticket intention; step intention `PART_OF` it → **2** |
| "Ball below the collarbone relieved my neck tension, huge relief" | Experience; home Health › Body; maybe a Playbook `FROM` it; Routine `REFS`? → **3** | Experience; Method `FROM` it; domain → **2** |
| "A friend says committing means giving up five other outcomes" | Note kind; `WITH{holder}`; home Relationships › Friends vs Self (decision-making)? → **3** | Note kind; `WITH{holder}`; domain → **2** |
| "I want to eat healthy" | Area `standard`, or forming Routine, or Note value? → **2** (the rule helps, but it's a 3-way fork) | standing-value Intention, domain health → **1** |

**Reading:** B needs about a third fewer judgement calls. A's extra choices are almost all about the home: which
container (Project vs Area vs sub-area vs Resource). This matches the most common complaint in real use: "where
will this be stored?" (46 of 466 prompts).

### Test 3: the vision test

Vision: *a living model of one person, used moment by moment to do the single most valuable thing, or stay silent.*

| | A | B |
|---|---|---|
| Wants at every scale (deadline, routine, standing value) | split across 3 types plus `Area.standard` | one Intention type; standing values first-class |
| What "going well" means per domain | `Area.standard` | needs the same field on domains |
| Obstacles and what helps | strong (Hurdle ↔ Playbook) | equally strong |
| The moment, patterns, interventions | via v1.1 (shared) | same |
| Centre of gravity | where information is filed | what the person wants and what's in the way |

**Reading:** B is closer to the vision's centre. A got there only after v1.1 added the person-model loop on top.
A's `Area.standard` is a genuinely good idea that B should borrow.

### Test 4: remove the obvious

Delete tasks, routines and projects (A) / time-bearing intentions (B).
- **A** keeps Areas with standards, Hurdles, Playbooks, Experiences, Notes and People: a decent picture of the user.
- **B** keeps standing-value Intentions, Hurdles, Methods, Experiences, Notes and People: also decent, and the
  standing values keep pointing at what the user wants.

**Reading:** both pass. Neither is a to-do app any more.

### Test 5: drift risk

| Risk | A | B |
|---|---|---|
| Filing friction ("where does this go?") | **high**: a choice on every write | low |
| Store-of-stuff drift (organising info, not modelling the person) | **high**: it already happened once (v1) | low |
| Tag soup / link sprawl | low: homes and a closed edge set | **high**: this is how the live graph decayed (159 topics) |
| Incomplete scoping ("everything about X" misses items) | low | **medium**: depends on every item having a domain link |

**Reading:** each design's risk is the other's strength. B's main risk is real: the live v3 graph *is* a loose
connection-first graph, and it sprawled. A clean B must be as strict as A: a closed edge set, a required domain
link and no free tags.

### Test 6: migration cost from the live graph

The live v3 graph is already connection-first: Intention + Fact + Event, linked to Spheres and Topics.
- **A:** every one of ~250 content nodes needs a home decision; Intentions split into three labels; Topics are
  dropped or turned into Resources. Mostly judgement work.
- **B:** Intention stays one label (only cleaned up); Facts split into Hurdle / Note / Experience by kind (mostly
  mechanical); Sphere becomes Domain; Topics are dropped or kept only as interests. Mostly mechanical.

**Reading:** B is clearly cheaper to migrate, and it keeps the live Gemini skill's mental model.

## 3. Where this lands

Scorecard: A wins bounded browsing, topic collections and protection against sprawl. B wins on fewer filing choices,
closeness to the vision, simpler "wants" modelling and migration cost.

The two designs converge more than they differ. Stripped down, only **two real decisions** remain:

1. **Actionable things: one `Intention` type with shapes, or Task / Routine / Project as separate types?**
   The evidence favours one Intention: fewer choices, standing values first-class, the vision says so, and the live
   graph already works this way.
2. **Placement: one required home among Project / Area / Resource, or one required domain link plus meaningful links?**
   The evidence favours a required **domain** link (one of ~8 life areas, chosen by charter) over a three-way
   container choice. It keeps A's bounded context and the hot-cache slice unit (core-architecture §6) without the
   Project-vs-Area-vs-Resource fork.

### Proposed hybrid (C), for discussion

- **Backbone = connection-first:** Intention (shapes by fields), Hurdle, Method, Experience, Note, Event, Contact,
  Item, Place, PriceCheck.
- **From PARA, keep:**
  - **Areas** as the fixed domain set, with `standard`, `charter` and `trust`. Every item links to **exactly one**
    (the bounded-context and cache unit); sub-areas only where volume demands.
  - **Projects** = project-shaped Intentions; steps link `PART_OF`. No separate container type.
  - **Resources** = optional interest nodes for things that aren't responsibilities (learning topics). Linked, not
    homed.
  - **Archive** = status. **Inbox** = items with no Area link yet.
  - Actionability ordering (deadline > routine > standing > interest) lives in the "today" and "slipping" templates,
    not in folders.
- **Keep from v1.1 unchanged:** the person-model loop, statement ownership, privacy propagation, derived scoping
  fields, update-vs-supersede, slugs, the check script.

## 4. Questions to discuss (superseded by §7)

1. Do you agree the choice comes down to the two decisions in §3?
2. Is "exactly one Area link" enough of PARA for you, or is the single-home container model itself something you
   want (for example, to browse Jarvis like folders)?
3. Should Resources exist at all, or are learning topics just Notes and Intentions in the Learning area?
4. Are there competency questions where you feel A's containers would matter and this comparison missed them?

## 5. A third candidate: cognition-first (D)

Added the same day, from an external proposal. Full summary: `.scratch/ontology-reviews.md`.

### The idea

The graph is neither a filing cabinet nor a chat log; it is **the agent's working brain**. Each node type is
defined by its role in the loop **Sense → Want → Constrain → Diagnose → Execute → Predict → Act → Learn**:

| Role | Node | Replaces |
|---|---|---|
| Sense | `Situation`: 5 singleton slots (activity, location, energy, day_mode, window), updated in place, with expiry | observation Events |
| Want | `Commitment`, `scale`: standard / outcome / habit / action / curiosity; linked by `SERVES` | Area, Project, Task, Routine, Resource |
| Constrain | `Principle`: value / boundary / preference | value, boundary and preference Notes |
| Diagnose | `Obstacle` | Hurdle |
| Execute | `Protocol`: steps | Playbook |
| Predict | `Dynamic`: `when → then` rules about the user (self) or the world, with an evidence bar | pattern Notes, world-rule facts |
| Act | `Move`: what Jarvis said or deliberately held, and how it landed | interventions |
| Learn | `Lesson`: a lived moment worth keeping | Experience |
| World | `Person`, `Thing` (item / place / tool / card, carrying its own `specs`), `Quote` (price) | Contact, Item, Place, PriceCheck, reference Notes |

Edges are functional: `SERVES`, `BLOCKS`, `RESOLVES`, `GUIDES`, `DEPENDS_ON`, `GOVERNS`, `USES`, `PART_OF`,
`INVOLVES{role}`, `BACKED_BY`, `TARGETS`, `SUPERSEDES`, plus price links.

It removes `Note`, `Event` and all PARA plumbing (paths, slugs, derived archive and visibility, the inbox). Raw
chat stays in the chat app's history; habit history lives in a compact `recent_runs[]` list on the commitment.

### What it gets right

These are better than anything in A, B or C:

1. **Areas become standards.** "Keep the kitchen usable" is a standard-scale Commitment; outcomes and habits
   `SERVES` it. That is PARA's "projects serve areas" without folders, and it makes standing values first-class.
   It's also the cleanest unification of Area, Project, Task, Routine and Resource yet.
2. **`Dynamic` (when → then).** Patterns about the user ("in bed after 11 PM → delays everything") and world rules
   ("cab after 2 PM → no 4 PM drop") become one predictive type. It's exactly what J3 (speak or hold) and J4 (what
   helped) need, and it fixes the awkward "a world rule is a fact" filing.
3. **Specs live on the thing.** Sink measurements belong on the sink, cashback rules on the card, the menu on the
   canteen. That's real identity (primer 01) instead of free-floating reference notes.
4. **Every type maps to a decision step.** That's easy for an agent to reason with, and the clearest expression of
   the vision so far.

### Where it breaks

1. **No record of what was said.**
   - Without Events, there are no original words to re-derive from when the agent misreads (primer 07, pattern 9).
   - There's nothing to support "never claim done unless the user said so".
   - There's no answer to "what did we discuss on this date?", which the user has asked for.
   - The chat app's history isn't queryable by Jarvis. Gemini history is not available to the skill, and the
     Android app will have its own.
   - Deciding at capture time what is "worth keeping" as a Lesson is exactly the classification burden that
     capture-first avoids.
2. **Updating Situation in place erases the history that patterns learn from.**
   - "Late starts on days without breakfast" is about the user's states, not about Jarvis's moves.
   - Its evidence links (`BACKED_BY` → Move / Lesson) can't support it.
   - Expired observations need to stay as history.
3. **Plain facts have nowhere to go.**
   - Examples: "my brother lives with me", "office days are Tue–Thu", a learning note about a new tool, a
     prospect's background.
   - None of them is a principle, a when → then rule or a spec on a thing.
   - Forcing them into those types will cause the same misfiling the redesign set out to stop. Some knowledge type
     must remain.
4. **Scoping depends on a variable-length `SERVES` chain.**
   - "Everything about the kitchen" means walking commitments down the hierarchy, then the obstacles, protocols,
     principles and things attached to each.
   - The phone's hot-cache slice unit (one life area) has no direct handle.
5. **`recent_runs[]` as a list property** is cheap to read, but it grows without bound, is hard to index, and
   loses detail (who confirmed it, context). A capped list or a short event log is safer.
6. **A data error.** The proposal calls the user "her". The user uses he/him. Any design doc must take pronouns
   from the profile, never assume them.

### The six tests, briefly

| Test | D: cognition-first |
|---|---|
| 1. Competency questions | Strong on J1–J5 and wants (CQ2, CQ5, CQ13–14). Weak on CQ23 "did we record X?", date questions and "everything about X". |
| 2. Choices per message | Low for wants and obstacles (scale mostly follows fields). Higher for knowledge: Principle vs Dynamic vs spec vs Lesson, with no fallback type. |
| 3. Vision | **Best of all four.** The graph *is* the decision structure. |
| 4. Remove the obvious | Passes: standards, principles, dynamics, protocols and lessons remain. |
| 5. Drift risk | Low filing friction and low store-of-stuff drift. New risk: **forced-fit drift**, where facts get squeezed into the wrong cognitive type because there's no plain one. |
| 6. Migration | Medium: Facts split four ways, and Spheres become standard Commitments. Events have no target, so the live graph's history would be dropped or archived outside. |

## 6. Revised synthesis

D changes the picture: its best ideas are better than C's equivalents, and its gaps are fixable without losing
them. The strongest design so far is **D's cognitive backbone, repaired with three things from B and C**:

1. **Keep a thin capture log.** Store what the user said and what happened, with privacy on every Event and a
   retention rule. Raw "said" text could be trimmed after a period, keeping the derived links. It supports
   provenance, re-derivation, date questions and history for patterns. Situations expire into it instead of
   vanishing.
2. **Keep one plain knowledge type** (`Fact`) for statements that aren't principles, rules or specs. It has a strict
   test: "use only when none of Principle, Dynamic or a Thing/Person property fits".
3. **Keep one required domain link per node:** each node links to exactly one top-level standard Commitment (the
   life area). That gives cheap scoping and the cache slice unit without folders, paths or an inbox pass. Nodes
   without one are the inbox.

Everything else in D stays:
- Commitment with `scale` and `SERVES`
- Principle, Obstacle, Protocol
- Dynamic with its evidence bar
- Move with outcomes, Lesson
- Thing with `specs`, Quote
- Situation slots

From v1.1, keep:
- statement ownership (`about` / `holder`)
- update vs supersede
- privacy on every node
- the check script

The two decisions from §3 resolve as:
1. Actionable things → **one type** (Commitment), now including areas as standards.
2. Placement → **one required life-area link**, but to a standard Commitment, not a PARA container.

## 7. Questions to discuss (updated)

1. Does D's framing (the graph as the agent's brain, typed by the decision loop) match how you think of Jarvis?
2. Are you comfortable with **areas as standard-scale commitments** instead of PARA Areas, given that PARA
   terminology mostly disappears?
3. Capture log: keep raw words (with a retention rule), or follow D and keep only derived memory?
4. Is one fallback `Fact` type acceptable, or do you want every piece of knowledge forced into a cognitive role?
5. Next step: stress-test the repaired D against all 31 questions (CQ1–25, J1–6) and the six real messages from §2.
