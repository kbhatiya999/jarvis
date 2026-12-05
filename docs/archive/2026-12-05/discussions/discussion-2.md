# Discussion 2: stress-testing the repaired cognition-first design

Date: 2026-11-26. Status: **decided**. kb accepted the 8 changes; D′ is now the main design, specified in
`.scratch/ontology-d.md`. Nothing applied to the graph yet.
Follows [discussion 1](discussion-1.md) §5–7. Examples are lightly anonymised versions of real usage.

## 1. The design under test (D′)

D′ is the cognition-first design (discussion 1 §5) with the three repairs from §6: a thin capture log, a fallback
`Fact`, and one required life-area link. To test it, it has to be specific:

### Nodes

| Node | Role | Key properties |
|---|---|---|
| `Situation` | sense: live state, 5 singleton slots | `slot` (activity / location / energy / day_mode / window), `value`, `updated_at`, `expires_at` |
| `Commitment` | want | `scale` (standard / outcome / habit / action / curiosity), `status` (forming / active / waiting / done / dropped / declined / lapsed), `essential`, `criticality`, `due_at`, `due_kind`, `lead_days`, `cadence`, `time_window`, `done_criteria`, `waiting_on`, `wake_at`, `review_every_days` (standards), nudge state, `recent_runs[]` (derived cache) |
| `Principle` | constrain | `kind` (value / boundary / preference), `statement`, `strength` |
| `Obstacle` | diagnose | `status`, `severity` |
| `Protocol` | execute | `status` (idea / trying / working / retired), `version`, `steps[]` |
| `Dynamic` | predict | `scope` (self / world), `when`, `then`, `status` (hypothesis / active / retired), `confidence`, `confirmed` |
| `Move` | act | `action`, `origin`, `reason`, `situation_snapshot`, `outcome`, `at` |
| `Lesson` | learn | `insight`, `feeling`, `happened_at` |
| `Fact` | fallback knowledge | `statement`, `confidence`. Only when no Principle, Dynamic or Person/Thing property fits. |
| `Event` | capture log | `type` (said / happened / observation / done / skipped / missed / decline), `text`, `at`, `visibility` |
| `Person`, `Thing`, `Quote` | world | as in discussion 1 §5; `Thing.specs` holds measurements, menus, card rules |

All nodes carry `id`, `visibility`, `created_at`, `updated_at`, `archived_at`.

### Edges (13, after merging overlaps)

| Edge | From → To |
|---|---|
| `SERVES` | Commitment → Commitment (action → outcome → standard; sub-standards up to 2 levels) |
| `IN_AREA` | any content node → a standard Commitment (exactly one; none = inbox) |
| `BLOCKS` | Obstacle → Commitment |
| `RESOLVES` | Protocol / Commitment → Obstacle |
| `GUIDES` | Protocol → Commitment |
| `DEPENDS_ON` | Commitment → Commitment |
| `GOVERNS` | Principle / Dynamic → Commitment / Thing |
| `USES {role}` | Protocol / Commitment / Quote → Thing (role: tool, item, place) |
| `PART_OF` | Thing → Thing |
| `INVOLVES {role}` | any → Person (about, holder, waiting_on, with) |
| `FROM` | any derived node → Event / Move / Lesson (provenance and evidence; merges `BACKED_BY`) |
| `ABOUT` | Event / Move → anything (merges `TARGETS`) |
| `SUPERSEDES` | node → older node (archives the old) |

## 2. All 31 questions

Verdicts: **pass**; **tweak** (works after a small change, listed in §4); **deferred** (out of scope by decision).

### User-asked (CQ1–25)

| # | Question | Route in D′ | Verdict |
|---|---|---|---|
| 1 | What now? | Situation slots + active Commitments (habit / action / outcome) filtered to the window | pass |
| 2 | Today, essentials first | essential habits due today (cadence, no `done` Event today) → hard `due_at` within `lead_days` → criticality 3 → top-N soft | pass |
| 3 | What did I miss, what breaks? | overdue Commitments → `DEPENDS_ON*1..3`, plus `SERVES` upward (which outcome or standard it threatens) | pass, better than A/B |
| 4 | Which few to check now? | score with cooldown from the last `Move` `ABOUT` it; `waiting` only at `wake_at` | pass |
| 5 | What's critical? | `criticality = 3`, status not terminal | pass |
| 6 | Office work and blockers | Commitments `IN_AREA` Work (outcome / action) ← `BLOCKS` Obstacle | pass |
| 7 | State of project X | outcome Commitment + actions `SERVES` it + `BLOCKS` + `INVOLVES{waiting_on}` | pass |
| 8 | When is it done? | `done_criteria` | pass |
| 9 | Routines on track? | habits `IN_AREA` X + `done` / `skipped` Events in the period | pass |
| 10 | Standing facts for an area | Principles, Dynamics, Facts `IN_AREA` X | pass |
| 11 | History before a decision | same + Lessons + Obstacles `IN_AREA` X; Principles that `GOVERNS` it | pass |
| 12 | What blocks X? | `BLOCKS` | pass |
| 13 | What helps with X? | Obstacle ← `RESOLVES` Protocol / Commitment (trying / working first) | pass |
| 14 | Guide me step by step | Protocol `GUIDES` the Commitment; `USES` Thing (the sink) brings its `specs` | pass, better than A/B |
| 15 | Which hurdle does a buy solve? | action Commitment `RESOLVES` Obstacle; `USES` Thing | pass |
| 16 | Product, store, price | Thing(item) ← `USES` Quote → Thing(place); preference Principles `IN_AREA` Supplies | pass |
| 17 | Groceries: where cheaper? | Quotes by item, grouped by place, on `unit_price` | pass |
| 18 | What did I learn / explore on topic X? | curiosity Commitment… but a learning note (a Fact) has **no edge** to the topic it's about | **tweak** |
| 19 | Experience that applies | Lessons by fulltext + `IN_AREA` + `ABOUT` | pass |
| 20 | A person, theirs vs mine | Person properties + `INVOLVES{about | holder}` | pass |
| 21 | Would I approve? | their `holder` Principles vs own | pass |
| 22 | Money: pending, owed | card rules fit `Thing(card).specs`; the IOU / EMI ledger is phase 2 | **deferred** |
| 23 | Did we record X, where? | fulltext → node → `IN_AREA`, `FROM` Event | pass (needs the capture log) |
| 24 | Show how it's stored | node + its edges + Schema legend | pass |
| 25 | Keep private | `visibility` on every node; with a capture log, privacy must again propagate to the source Event | **tweak** |

### Jarvis-asked (J1–6)

| # | Question | Route in D′ | Verdict |
|---|---|---|---|
| J1 | State now | non-expired Situation slots | pass |
| J2 | What's slipping | habits with no `done` past `time_window`; hard outcomes inside `lead_days` with no Move; standards past `review_every_days` | pass |
| J3 | Speak or hold | Situation + active self Dynamics whose `when` matches… but `when` is free text, so matching is a guess | **tweak** |
| J4 | What helped before | Moves with a similar `situation_snapshot` and their `outcome`… same problem: the snapshot is free text | **tweak** |
| J5 | Slack for the neglected | a `window` slot + curiosity / forming / soft Commitments + neglected standards | pass |
| J6 | New beliefs, supported? | Dynamic hypotheses with ≥ 3 `FROM` (Events, Moves, Lessons) or confirmed | pass (needs the capture log) |

**Score: 26 pass, 4 tweak, 1 deferred, 0 fail.** CQ3 and CQ14 come out better than in A or B. Three passes
(CQ23, J6 and part of J4) work only because the capture log was kept, which confirms that repair.

## 3. Ten real messages

The six from discussion 1, plus four aimed at D′'s weak spots. "Choices" = judgement calls two careful people
could disagree on (A and B counts from discussion 1).

| # | Message (anonymised) | Filed in D′ | Choices (A / B / D′) |
|---|---|---|---|
| 1 | "The bin is full; I want to empty it daily, but tying bags and changing clothes to go out are hurdles" | habit Commitment (scale follows the cadence) `SERVES` standard Home; 2 Obstacles `BLOCKS` it; all `IN_AREA` Home | 5 / 3 / **2** |
| 2 | "Add a step stool to the list: it solves not reaching the top shelf" | action Commitment `RESOLVES` Obstacle; `USES` Thing stool; `SERVES` the dishes habit or the Supplies standard? | 3 / 2 / **2** |
| 3 | "Ticket 123 is blocked: setup isn't done locally" | Obstacle `BLOCKS` outcome; setup action `SERVES` it | 3 / 2 / **1** |
| 4 | "Ball below the collarbone relieved my neck tension" | Lesson (the episode) + Protocol `FROM` it; **or** a self Dynamic? | 3 / 2 / **3** |
| 5 | "A friend says committing means giving up five other outcomes" | value Principle `INVOLVES{holder}` friend; area Relationships or Self? | 3 / 2 / **2** |
| 6 | "I want to eat healthy" | standard Commitment `SERVES` Health (or it *is* the Health standard) | 2 / 1 / **1** |
| 7 | "My brother is living with me now" | Fact, or a property on the Person? | — / — / **2** |
| 8 | "Book the cab by 2 PM or there's no 4 PM drop" | world Dynamic `GOVERNS` the commute | — / — / **1** |
| 9 | "The right sink is 38 cm wide, 24 cm deep" | `specs` on Thing "sink" | — / — / **1** |
| 10 | "Learned about a Rust GUI toolkit that wants to replace Electron" | Fact… linked to the curiosity "dev tools" how? (no edge) | — / — / **2** |

**First six:** D′ needs 11 choices, against B's 12 and A's 19. Its new types (Dynamic, `specs`) make messages 8 and 9
trivial. Messages 4, 7 and 10 expose the real weak spots, in §4.

## 4. Findings and the changes they call for

1. **Knowledge needs a link to what it's about** (CQ18, message 10). Let `ABOUT` start from Fact and Lesson too, not
   just Event and Move: `Fact -[:ABOUT]-> Commitment(curiosity) | Thing | Person`. No new edge type.
2. **Matching needs structure** (J3, J4).
   - Give `Dynamic.when` and `Move.situation_snapshot` an optional structured form: `slot=value` pairs plus a time
     range, e.g. `activity=in bed; after=23:00`.
   - The free-text version stays for humans; the structured one makes "does this pattern apply now?" a query,
     not a guess.
3. **Privacy propagation comes back** (CQ25). Keeping a capture log means the rule from v1.1 returns: the strictest
   visibility of anything derived from an Event is copied onto that Event. D's claim of "no propagation needed"
   only held because it dropped the log.
4. **Lesson vs Protocol vs Dynamic needs tests** (message 4). Suggested:
   - **Lesson:** the episode, dated, as it happened ("Wednesday morning, ball below the collarbone, huge relief").
   - **Protocol:** the reusable how-to drawn from it, `FROM` the Lesson.
   - **Dynamic:** only when it generalises *and* has evidence (≥ 3 or confirmed). One good morning is a Lesson, not
     a Dynamic.
5. **Fact vs property needs a test** (message 7). Stable, identity-like details are properties on the Person or
   Thing (relation, lives-with, size). Anything that changes over time and needs history is a Fact, superseded
   when it changes. "Brother lives with me" fits as a property; "brother's office-day plan" is a Fact.
6. **`IN_AREA` targets the nearest standard** (message 2). Sub-standards (Kitchen, Supplies) `SERVES` their
   top-level standard, at most 2 levels. The check script verifies `IN_AREA` is consistent with the `SERVES` chain.
   Picking between "serves the dishes habit" and "serves Supplies" is a real choice; the rule should be "the
   most specific Commitment it moves forward".
7. **`recent_runs[]` is a derived cache.** The `done` / `skipped` / `missed` Events are the truth; the list holds
   the last 14 entries for 0-hop reads and is rebuilt from Events.
8. **Edges consolidate to 13.** `BACKED_BY` merges into `FROM`, `TARGETS` into `ABOUT`, price links into
   `USES{role}`; `IN_AREA` is added.

## 5. Where this leaves us

- D′ passes every competency question except the ledger, which was deferred on purpose. Four need small fixes, none
  structural.
- It needs about as few filing choices as B, and fewer than A. The remaining hard choices are now *which cognitive
  role* (Lesson / Protocol / Dynamic, Fact / property), not *which folder*. That's a better kind of question for an
  agent, because each role has a test grounded in what the agent will do with it.
- The repairs from discussion 1 all proved necessary: the capture log (CQ23, J6, privacy), `Fact` (messages 7 and
  10) and `IN_AREA` (scoping, the cache unit).

## 6. Questions to discuss

1. Accept the 8 changes in §4 into D′?
2. If yes, should D′ replace the PARA draft as the main design, with `.scratch/ontology-para.md` kept as history?
3. Then: write D′ as a full spec (`ontology-d.md`), including the Schema nodes, query templates for the hard
   questions (CQ2, CQ3, J2, J3) and the check script, before any migration work.
