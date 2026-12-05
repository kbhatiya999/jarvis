# The PARA-close memory schema (v3)

Status: **accepted by the dry-run yardstick, 2026-11-27; awaiting kb's review.** Written from the iteration loop in
[05-para-schema-iterations.md](05-para-schema-iterations.md). The executable evidence is [lab/](lab/): 10 scenarios, 170
assertions, run on a real Neo4j 5 (`docs/v3/lab/run.sh`). It replaces D′.1 as the proposed memory schema; the
`docs/v2/` experiments are superseded by it.

## 1. The shape in one paragraph

Everything kb files is a **Note** with **one home**: a **Project** (a goal with an end), an **Area** (a responsibility
with a standard), a **Resource** (an interest), or nothing yet (the **inbox**). When it stops mattering it is **moved to the
Archive**, remembering where it came from. That is PARA, and it is the backbone: every Forte principle (F1 to F10, section
14) holds literally. Around that backbone sit things PARA does not have and kb's use cases cannot do without: an
**acting layer** (deadlines, routines, results, the moment, what Jarvis said) and a **world layer** (people, things,
prices). Each addition is tied to an assertion that fails without it (section 13).

```
PARA layer     Area  Project  Resource  Archive          containers; a Project or Area has no home but the Archive
               Note  (every homed item), refined by a kind: Task Routine Appointment Obstacle Protocol Principle Dynamic Lesson Transaction
                     exactly one  IN  edge, or none (inbox)
acting layer   :Want fields on Project/Task/Routine/Appointment (status, criticality, deadline, nudge, waiting, progress)
               Event (said / happened / results)   State (the moment, with expiry)   Move (what Jarvis chose to say)
world layer    Person   Thing (item, place, tool, card, device, source)   Quote (a price or an outage)      no home
```

## 2. Labels (Path A aligned: 16 core + `Want` runtime + `Talk` transcript + `Basics`/`PhoneSync`/`PhoneChange`/`Contract` sync)

> **Path A Break & Rebuild (2026-12-05, `41/7.2`):** Retired `:Step`/`HAS_STEP`, `:Move`, `:Goal`/`ADVANCES`, `:Thing`, and `:Quote`; collapsed `:Principle`, `:Protocol`, `:Lesson`, `:Dynamic`, and price `:Quote` into `:Note {kind: 'note'|'principle'|'protocol'|'lesson'|'dynamic'|'price'}` (preserving `principle_kind: 'value'|'boundary'|'preference'`). Active nudges live on `:Want` (`next_nudge_at`, `window_end`, `nudge_action`, `nudge_reason`), and coaching history / holds / outcomes live in `:Event` (`type: 'nudge_acted'|'nudge_snoozed'|'nudge_ignored'|'nudge_dismissed'|'nudge_hold'`).

| Layer | Label | Is |
|---|---|---|
| PARA | `Area` | an ongoing responsibility with a `standard` and `charter` (no end) |
| PARA | `Project` (also `:Want`) | a short-term effort with an `outcome` and an end (`SERVES` Area, never `:Note` or `IN`) |
| PARA | `Resource` | an interest with no standard behind it (top container, never `:Note`) |
| PARA | `Archive` | one node, `id: 'archive'`: where inactive or on-hold things go |
| PARA | `Note` | the unit that is filed; `kind` (`'note'\|'principle'\|'protocol'\|'lesson'\|'dynamic'\|'price'`) replaces separate knowledge labels |
| GTD + Coach | `Task`, `Routine`, `Appointment` (also `:Want`) | one step (`waiting_on`, `horizon`, `migration_count`); repeating routine; fixed calendar block |
| Coach | `Obstacle` (`:Note`) | what gets in the way (`BLOCKS` wants; resolved by `Note {kind:'protocol'}` via `RESOLVES`) |
| Acting & Context | `Event`, `State`, `Talk` | immutable history/outcomes; 7 singleton context slots; conversation transcript logs |
| GTD Inbox & Sync | `Capture`, `Basics`, `PhoneSync`, `PhoneChange`, `Contract` | raw talk inbox + CQRS / offline-first sync bus |
| World | `Person` | contacts & user profile (`id: 'me'`) |
| shared | `Want` | polymorphic label on `Project`, `Task`, `Routine`, `Appointment` for deadlines, `next_nudge_at`/`window_end`, BuJo migration and Eisenhower criticality |

## 3. Containers

| | Properties |
|---|---|
| `Area` | `slug` (unique, never renamed), `title`, `standard` (what good looks like), `charter` (what belongs here: the filing rule), `trust` 0-1, `review_every_days`, `default_visibility`. Sub-areas through `PART_OF`, at most two levels |
| `Project` | `outcome` (required), `key` (ticket id), `status`, `due_at`, `due_kind` (hard/soft/none), `open_ended` (boolean), `lead_days`, `criticality` 0-3, `done_criteria`, `progress`, `progress_target`, `progress_unit`; the other `:Want` fields. It `SERVES` an Area **optionally** (Forte: the link matters less) and never carries `:Note` or `IN` an Area |
| `Resource` | `topic`, `status` (active/dormant), `last_used_at` |
| `Archive` | none. An archived thing has `(n)-[:IN {at, from}]->(archive)`; `from` is the id of its old home |

**Area or Resource?** If kb ignored it for a month, would a standard slip? Yes: Area. No: Resource.
**Project or something else?** It has a goal and an end, and effort over days. A fixed-time block is an Appointment, never a Project.

## 4. Kinds of Note, and the one-line test for each

| Label | Test | Key properties |
|---|---|---|
| `Task` | one step kb or Jarvis does | `:Want` fields, `qty`, `category` |
| `Routine` | it repeats | `essential`, `anchor` + `offset_min`, `win_start`/`win_end` (minutes after local midnight), `days` (ISO 1-7), `rrule`, `next_due_at`, `target_per_period`, `status` incl. `forming` |
| `Appointment` | a fixed block kb attends | `starts_at`, `ends_at` |
| `Obstacle` | it gets in the way of a want | `status` open/eased/resolved, `severity` 0-3 |
| `Protocol` | a reusable how-to with no commitment | `steps[]`, `status` idea/trying/working/retired, `version` |
| `Principle` | what is good, off limits, or liked | `kind` value/boundary/preference, `strength`, `scope_category` (slash path) |
| `Dynamic` | a when-then rule about kb (`self`, needs evidence) or his world (`world`, as stated) | `when_slots[]` (`slot=value`), `after`/`before` (minutes, may wrap midnight), `rrule`, `status` hypothesis/active/retired, `confirmed` |
| `Lesson` | a dated episode kb lived, with something learned | `happened_at`, `feeling`, `context_slots[]` |
| `Transaction` | a ledger row | `direction` charge/owed_to_me/received, `amount`, `due_at`, `settled` |
| `Note` | true and useful, none of the above | `confidence`, `source` |

Every Note has `id`, `title`, `body`, `visibility`, `created_at`, `updated_at`. A stable detail of a person or thing is a
**property** of it, not a Note. A Dynamic is `active` only with at least three `FROM` links or `confirmed: true`.

## 5. The acting layer

**`:Want` fields** (on Project, Task, Routine, Appointment; defined once): `status` (forming, active, waiting, done, dropped,
declined, lapsed), `criticality` (0–3 Eisenhower importance), `due_at`, `due_kind`, `lead_days`, `next_nudge_at`, `waiting_on` (external person/thing for GTD Waiting For, or `'paused'`), `wake_at`, `fit` (GTD context: `desk|home|calls|anywhere`), `horizon` (`today|week|month|future` for BuJo / GTD Someday-Maybe), `migration_count`, `last_migrated_at`, `heavy`,
`probe_every_days`, `last_probed_at`, `declined_reason`, `declined_at`, `done_at`, `progress*`. (`Routine` adds `target_per_period`, `period`, `days_allowed`, `every_days`, `every_from`, `on_miss`, `pause_until`, `ends_on`.)

**`Event`** (its content is never edited; two bookkeeping fields may be set later: `sorted_at`, once the deep side has filed what it said or found
nothing to keep, and a stricter `visibility` when what came from it is more private): `said`; `transition` (`value` wake/return_home/..., `when_from` = when it really happened);
results `done`/`partial`/`missed`/`skipped`/`unsure` (key `<routine id>|<date>`, only when kb says so); `observation` (a State value
that ended: `slot`, `value`, `ended_at`); `decline`; `refiled` (`from_id`, `to_id`). `at` is when recorded; anchoring uses
`coalesce(when_from, at)`.

**`State`**: seven singleton nodes, one per slot (activity, location, energy, day_mode, window, focus, company), each with
`value` and a mandatory `expires_at`. Overwriting archives the old value as an `observation` with the real end time.

**`Move`**: `action` (remind, coach-toward, check-in, encourage, seek-context, rescue, connect-people, just-talk, hold),
`origin` (prompted/noticed), `reason`, `outcome` (pending/acted/snoozed/ignored/dismissed/unknown), `at`, `due_at`,
`snapshot_slots[]`. A hold never starts a cooldown; a planned future step does not count until it comes due.

**Provenance (`by`, added 2026-11-28).** Events and Moves carry who wrote them: `by: 'phone'` for what the Android app writes itself (the raw words it
captures, the outcome it saw after speaking, sensed State), `by: 'gemini:<skill version>'` for what the Jarvis skill writes inside the Gemini app, and
`by: 'phone-skill'` for what the skill writes when it runs on the phone. The phone uses it to tell its own writes from Gemini's (a hand-off is answered
only when Gemini wrote something) and to learn which version of the skill Gemini runs. Older nodes have no `by`.

**Unsorted.** A `said` Event with no Note derived `FROM` it and no `sorted_at`, or a Note with no home (the inbox). The deep side (Gemini, or a heavy model
on the phone) sorts them: it files each idea, links it `FROM` its Event and sets `sorted_at`; raw words with nothing worth keeping get `sorted_at` alone.

## 6. The world layer (no home)

`Person` (`relation`, `aliases`, stable properties; `id: 'me'` holds kb's profile: pronouns, timezone, language),
`Thing` (`kind`, `owned`, `category`, `tags`, `canonical_url`, `read_status`, flat `spec_*` scalars, `PART_OF` containment),
`Quote` (`price`, `qty`, `unit`, `base_unit`, `qty_in_base`, `unit_price`, `at`, `available`; an outage is `available: false` with no price).

## 7. Edges (13)

| Edge | From to | Cardinality | Meaning |
|---|---|---|---|
| `IN` | Note to Project / Area / Resource / Archive; Project/Area/Resource to Archive | 0..1 (0 = inbox) | **the one home** |
| `SERVES` | Project to Area; Task to Routine | 0..1 | which responsibility it moves forward |
| `PART_OF` | Area to Area; Thing to Thing | 0..1 | containment (Areas two levels at most) |
| `BLOCKS` | Obstacle to Project / Task / Routine | 1..n | in the way of |
| `RESOLVES` | Task / Protocol to Obstacle | 0..n | clears or eases it |
| `GUIDES` | Protocol to Task / Routine | 0..n | how to carry it out |
| `DEPENDS_ON` | Want to Want | 0..n | if the target slips, this breaks |
| `GOVERNS` | Principle to Want | 0..n | applies here |
| `USES {role}` | Protocol / Task / Project / Quote to Thing | 0..n | role: tool, item, place |
| `INVOLVES {role}` | any to Person | 0..n | role: about, holder, with, waiting_on, counterparty |
| `ABOUT {stance}` | Event / Move / Lesson / Principle to any | 0..n | what it concerns; kb's stance (agree/disagree) on someone else's view |
| `FROM` | derived Note to Event | 1..n | provenance and evidence |
| `SUPERSEDES` | node to older node of the same type | 0..1 | newer version; the old one moves to the Archive |

## 8. Filing a message

**Step 0.** Write `Event{said}` with kb's words (one Event per visibility if the message mixes tiers). **Step 1.** Split into single
ideas. **Step 2.** Type, first test that fits: secret (nothing, `[secret withheld]`) / want with a done state over days
(Project) / one step (Task) / repeats (Routine) / fixed block or milestone date (Appointment) / gets in the way
(Obstacle) / reusable how-to (Protocol) / what is good or off limits (Principle) / when-then (Dynamic) / lived episode
(Lesson) / a stable detail (property) / the moment (State) / true and useful (Note). **Step 3.** Home, first match wins:

1. It advances a live Project: `IN` that Project. (An Obstacle goes `IN` the Project it blocks only if it would end with that Project;
   a recurring pattern about kb himself goes `IN` an Area.)
2. Else it supports a responsibility: `IN` the most specific Area whose `charter` fits.
3. Else it is an interest with no standard: `IN` a Resource.
4. Else no `IN`: it waits in the **inbox** and Jarvis asks in the next batch. Never guess.

**Step 4.** Dedupe: search the same place first; update or supersede instead of duplicating. **Step 5.** Link and always `FROM` the Event.

## 9. Lifecycle: moving is the only lifecycle

| | How |
|---|---|
| Re-home | delete the old `IN`, create the new one, write `Event{refiled}` with `from_id` and `to_id` |
| Interest becomes a Project | create the Project, re-home the notes it needs; the rest stay in the Resource |
| Finish | `status: done`; at the weekly review move the Project **and what is still `IN` it** to the Archive; re-home anything worth keeping first |
| Archive | `(n)-[:IN {at, from}]->(archive)`; reads exclude it with `NOT (n)-[:IN]->(:Archive)` (measured: 8% slower than a stored flag at 30k tasks) |
| Restore | move back to `from` |
| Supersede | new node `SUPERSEDES` old; the old one is archived in the same write. A changed shape (task to routine) is a new node, never an in-place change |
| Retract | archive the node and, if kb agrees, what `SERVES` it (the writer returns the list to ask about) |
| Decline ("stop X") | `status: declined`, an `Event{decline}`, a boundary `Principle` with `scope_category`, pending Moves dismissed, nudge cleared |
| Soft cap | more than 15 active Projects is reported at the weekly review, not blocked |

## 10. Privacy

`visibility` on every node: `normal`, `private`, `vault`. A new node takes its home's `default_visibility`
(Family and Marriage are private). **Operational** reads (kb's own brief, today, check-in, criticals) include `private`;
**recall** reads (search, people, history) are `normal` only unless kb asks; `vault` appears only on an explicit vault ask and never in dedupe. A source Event is tightened
to the strictest visibility derived from it; a message mixing tiers is captured as one Event per tier.

## 11. Integrity checks

25 checks in `lab/model.py` (CHECKS), also in the Android app as `IntegrityChecks.kt` (the import runs them after it writes), each returns zero rows after every scenario: at most one home; a home is a container;
only Notes and containers have a home; containers live only in the Archive; an archived item records when it was archived; nothing active in an
archived container; Project has an outcome; Area has slug, charter and standard; Area nesting; Appointment has `starts_at`; a hard deadline has `due_at`;
declined has `declined_at`; the `Want` label is on every actionable node; no `DEPENDS_ON` cycles; superseded nodes are archived;
derived Notes have provenance; no Event is less private than what came from it; a State with a value expires; exactly seven
slots; Moves are complete; no secret-shaped text; a Project's Area is an Area; an active self Dynamic has three pieces of evidence or is confirmed; ids unique across labels; Dynamic window times are integers.

## 12. Every competency question has a read

All 31 run in the lab (`lab/reads.py`), each proved by an assertion in the scenario named.

| Question | Read | Proved in |
|---|---|---|
| CQ1 what now, given time and state / J1 | `state_now`, `today` | s01 steps 1, 5 |
| CQ2 today, essentials first | `today` (tiers 0-5) | s01 5, s03 5 |
| CQ3 what did I miss, what does it break | `missed` | s01 1, s03 5 and 7 |
| CQ4 which few to check in on | `checkin` (score, cooldown, tie-breaks) | s01 6, s03 8 |
| CQ5 critical until done | `criticals` | s03 5 and 7, s06 10 |
| CQ6 office work with blockers | `office_work` | s03 3 |
| CQ7 state of a project, CQ8 when is it done | `project` | s03 3 |
| CQ9 routines on track | `adherence` | s03 3 |
| CQ10 standing things in an area | `area_items` | s01 3, s07 |
| CQ11 history before a decision, CQ19 an experience that applies | `lessons_for`, `recall` | s02 8 |
| CQ12-13 what blocks X, what helps | `blockers` | s03 6, s02 3 |
| CQ14 guide me with my real setup | `protocol_for` + the `focus` State | s02 3, 5 |
| CQ15 which hurdle a purchase solves | `solved_by` | s02 6 |
| CQ16 product, store, size, price; CQ17 where cheaper | `menu`, `price_items` | s04 1, 3 |
| CQ18 what I learned on topic X, CQ23 did we record X | `recall`, `similar` | s02 7, s04 4 |
| CQ20 a person, theirs versus mine; CQ21 the brain filter | `person`, `views` | s05 3, 5, 7 |
| CQ22 who owes what (phase 2) | `owed` | s04 7 |
| CQ24 show how it is stored | `show` | s02 7 |
| CQ25 keep it private | visibility tiers | s05 6-7, s06 8, 10 |
| J2 what is silently slipping | `slipping` | s01 1, s03 5 |
| J3 speak or hold | `speak_or_hold` | s02 2, s06 3 |
| J4 what helped in a similar moment | `helped_before` | s02 2 |
| J5 slack for something neglected | `slack` | s06 3 |
| J6 what new belief, and is it supported | `dynamics` | s02 7 |

## 13. The departure ledger

A departure is anything beyond strict PARA (two node types, one `IN` edge). Each row names what forces it. "Ablation" =
switch it off in the lab and count what breaks across all ten scenarios (assertions failed / scenarios that crashed / integrity violations).

| Departure | Forced by (ablation) |
|---|---|
| Typed kinds of Note: Obstacle | 10 failed |
| Protocol | 2 failed, 2 crashed |
| Principle | 10 failed, 1 crashed |
| Dynamic | 4 failed, 1 crashed |
| Lesson | 1 crashed (the situation recall, CQ19) |
| Routine | 17 failed, 3 crashed |
| Appointment | 4 failed, 1 crashed |
| Transaction | 1 failed (phase 2: the EMI question) |
| The acting layer: Event | 13 failed, 1 crashed, 20 integrity violations |
| State | 7 failed, 1 crashed |
| Move | 4 failed |
| The world layer: Person | 11 failed, 1 crashed |
| Thing | 5 failed, 1 crashed |
| Quote | 2 failed, 1 crashed |
| Entities have **no home** | homing them adds **14 forks** to the 10 the filing scenarios have (s10): 24 instead of 10 |
| Links beyond the home: BLOCKS | 6 failed |
| RESOLVES | 4 failed |
| GUIDES | 2 crashed |
| DEPENDS_ON | 2 failed |
| GOVERNS | 2 failed |
| USES | 5 failed, 1 crashed |
| INVOLVES | 9 failed |
| ABOUT | 2 failed |
| FROM | 6 failed, 20 integrity violations |
| SUPERSEDES | 1 failed |
| `SERVES` (kept from PARA, optional) | 1 failed |
| `PART_OF` (Area nesting, Thing containment) | 1 failed, 1 crashed |
| Privacy tiers | 11 failed |
| `:Want` shared fields | used by today, check-in, lapse, probes, waiting, progress in s01, s03, s04 (not ablated field by field) |

**Weakest evidence** (one assertion or one crash): SERVES, SUPERSEDES, PART_OF, Transaction, Lesson. **Not departures, kept for
fidelity:** `Resource` is not needed by any of kb's six scenarios (only by the lifecycle scenario s07 and the fresh messages s09, both mine; 8 failed
when off); Archive as a container (cost measured: +8%).

## 14. Forte's principles, as kept

| | Principle | Result |
|---|---|---|
| F1 | four categories | kept: Project, Area, Resource, Archive |
| F2 | ordered by actionability, not topic | kept: the home rule goes Project, then Area, then Resource, then inbox |
| F3 | one home per item | kept and checked on every run |
| F4 | a Project has a goal and an end | kept: `outcome` required; a goalless want is a Routine or a Principle |
| F5 | an Area is a responsibility with a standard | kept: `standard` and `charter` |
| F6 | a Resource is an interest | kept: the "would a standard slip?" test |
| F7 | archive is where inactive things go; moving is the lifecycle | kept literally (a move to the Archive node) |
| F8 | just-in-time organising | kept: the inbox, capture first, sort later |
| F9 | shallow | kept: Areas two levels; four containers |
| F10 | Projects serve Areas | kept as optional, as Forte says |

By principles, 10 of 10 hold. By surface, 5 of 21 labels (Area, Project, Resource, Archive, Note) and 3 of 13 edges (IN, SERVES, PART_OF) are PARA; the rest are
additions the use cases force, none of which changes how anything is filed.

## 15. Evidence

- **Runs:** 10 scenarios, 170 assertions, 0 failures, 0 integrity violations, on 3 consecutive runs; the six kb scenarios plus
  the PARA lifecycle (s07), the six messages of discussion 1 (s08), eleven fresh messages the docs never traced (s09) and the
  entity what-if (s10). 24 of the 25 gaps G1 to G25 have a passing assertion (G8 accepted as before).
- **Filing burden:** on the six messages of discussion 1, **6 forks** (D′.1: 11, the earlier PARA-first design: 19). Counted by
  the same reader who wrote the rules, so treat the exact figure with care; the per-item reasons are in `lab/scenarios.py` s08.
- **Speed:** 40k nodes, 60% archived: today 106 ms, check-in 220 ms, office work 311 ms, missed 129 ms, inbox 13 ms (local Neo4j; Aura adds network time).
- **What it cost to get here:** see the iteration log; it found one writer bug, one read bug and one check regression the first draft had.

## 16. Not covered (honest limits)

- Only the reads and writes the scenarios use are ported (roughly half of D′.1's 81 templates). The rest need porting: area review dates and
  `trust` updates (Area properties exist, no read), nudge scheduling beyond `next_nudge_at`, the `rrule` helper (dates were set by hand in the lab), runs several times a day.
- The messages are the six scenarios, the six of discussion 1 and eleven fresh ones, all hand-encoded by one reader. Real use may
  fork more. The 466-message export was not re-run.
- Tests ran on local Neo4j 5 Community, not AuraDB; the Aura Query API from Android is still unverified.
- Skill text and Android runtime are not yet built on this schema ([02](02-jarvis-skill.md), [03](03-android-thin-client.md)).

## 17. How to run it

```bash
docs/v3/lab/run.sh                # all ten scenarios, throwaway Neo4j in Docker, container removed after
docs/v3/lab/run.sh s03 s06        # some
LAB_KEEP=1 docs/v3/lab/run.sh --ablate   # the ablation table (keeps the container for speed)
```
Needs Docker (Colima works) and `uv`; talks only to a local `bolt://`; never AuraDB.
