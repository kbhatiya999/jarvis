# 29. The graph contract: how data flows between the Gemini skill (the writer) and the app (the client)

> **Being built as plan [30](30-speak-policy-and-graph-contract.md)** (planned 2026-12-02). Each heading there names the draft here that it builds; a draft drops its `F` once built.

Written 2026-12-02 (14:05 IST) from the code, the skill text (version 11, [gemini-skill.md](../v3/gemini-skill.md)) and the owner's live Neo4j graph, read only. No code, prompt, skill or test was changed, nothing was written to the graph, nothing was committed and the phone was not touched. The map (sections 1 to 7) is current fact; counts are of the graph at the time of reading and move every day. The redesign (section 9) is `29/x.yF` future drafts only: nothing in it is built, and the owner decides (rule in [AGENTS.md](../../AGENTS.md)). Where this page and the code disagree, the code wins.

The question: how does what the skill writes become what the app does, how does what the person does come back, and is there one coherent contract between the two? Verdict, with the evidence below: **there are two good channels and no contract.** The channels are narrow and well built (the app appends Captures and PhoneChanges, only Gemini writes the records, the app reads one working-set query). What is missing is agreement on what a plan is, who closes it, how urgent it is, which version of the skill wrote it, and what the person's reaction changes. The result is what page [28](28-behaviour-audit.md) felt from the outside: plans that pile up on one minute, plans that never close (36 open steps, 45 open holds, 26 stale nudges), reactions that are recorded and never used, routines that never schedule anything, and a backlog that waits for the owner to open Gemini (the oldest unfiled talk was 11.5 hours old when this page was written).

Pages read: [02](02-memory-and-routing.md), [03](03-skill-and-prompts.md), [05](05-voice-agent-proactive.md), [06](06-state-and-storage.md), [09](09-journal-today-screens.md), [16](16-inbox-wall-and-voice-router.md), [18](18-connector-and-skill-sections.md) (page 17, the skill setup, is listed in the README and is not in the folder), [19](19-token-budget.md), [21](21-phone-copy-and-change-log.md), [27](27-routine-wake.md), [28](28-behaviour-audit.md); the product intent in [docs/v3](../v3/README.md); the skill through its installed copy (version 8, which is older than the repo's 11) and `memory/SkillParts.kt`. Path prefixes are those of the [README](README.md): `core/`, `memory/`, `local/`, `app/`.

## How the graph was read

Read-only Cypher through the Jarvis Memory connector (`get-schema`, `read-cypher`; `write-cypher` was never called). Everything below named "(graph)" is a count from those reads on 2026-12-02 between 13:50 and 14:10 IST. Personal content is not reproduced: only counts, kinds and shapes. The counts that matter most, one query each:

```cypher
MATCH (n) UNWIND labels(n) AS l RETURN l, count(*) AS c ORDER BY c DESC
MATCH (a)-[r]->(b) RETURN type(r), labels(a)[0], labels(b)[0], count(*)
MATCH (m:Move) RETURN m.outcome, count(*)                       // 478 Moves: unknown 191, pending 81, ignored 74, acted 73, snoozed 56, dismissed 3
MATCH (n) RETURN labels(n)[0], coalesce(n.by,'(none)'), count(*)   // who wrote what: no node anywhere has by 'gemini:...'
```

## 1. Graph schema

22 labels, 1,387 relationships of 11 types. "Who" is who creates it today (S = the Gemini skill, A = the app, L = legacy: copied in by the old conversion, [docs/v3/05](../v3/05-para-schema-iterations.md)). Several labels share a node (`Task`, `Routine`, `Appointment`, `Project` are also `Want`; `Task`, `Routine`, `Obstacle`, `Protocol`, `Principle`, `Dynamic`, `Lesson` are also `Note`), so the counts overlap: 262 `Note` = 243 of those kinds + 19 plain notes; 109 `Want` = 68 Task + 17 Project + 23 Routine + 1 Appointment.

### Nodes

| Label | Count (graph) | Meaning | Who | Key properties and how filled | Verdict |
|---|---|---|---|---|---|
| `Area` | 7 | an ongoing responsibility (PARA) | S (L) | `slug`, `title`, `charter`, `standard`, `trust`, `review_every_days`, `default_visibility`: 7 of 7 filled; 201 edges point at them | alive for the skill; the app reads only the title (catalogue) |
| `Project` (+`Want`) | 17 | a short effort with an end | S (L) | `status` 17/17 active, `outcome`, `due_kind`, `criticality`, `next_nudge_at`, `body` | alive |
| `Task` (+`Want`,`Note`) | 68 | one step: 55 active, 11 done, 1 dropped, 1 waiting | S, A (via a `remind` PhoneChange Gemini applies) | `status` 68/68, `due_at` 15, `due_kind` 44 (hard 13), `criticality` 17, `lead_days` 4, `next_nudge_at` 26, `repeat_*` 1, `origin` 40 | alive; `lead_days` and `criticality` are filled and never read by the app |
| `Routine` (+`Want`,`Note`) | 23 | it repeats: 14 active, 9 forming | S (L) | `cadence` 14, `days` 14, `win_start/win_end` 5, `rrule` 1, `next_due_at` 1, `time_anchor` 1, `next_nudge_at` 10; **no node has `essential`, `anchor` or `offset_min`**, which the skill and the app both read | half alive: today's list works from `days`; windows exist on 5; nothing schedules from any of it |
| `Appointment` (+`Want`) | 1 | a fixed block of time | S | `starts_at`, `ends_at`, `status` | nearly unused |
| `Obstacle` (+`Note`) | 54 | gets in the way of a want: 52 open, 2 resolved | S (L) | `status` 54, `severity`; 50 have a `BLOCKS` edge; 8 archived | alive; Today shows 10 of 50 (arbitrary 10, 3.1) |
| `Protocol` (+`Note`) | 26 | a reusable how-to | S (L) | `status` 22, `version`; 27 `RESOLVES` edges | the app reads only the titles as "ways through" |
| `Principle` (+`Note`) | 69 | what is good or off limits (boundaries) | S (L) | `kind`, `scope_category`, `strength`; `status` 0 | read by the skill (P3), by no app code |
| `Dynamic`, `Lesson` | 1, 1 | when-then rule, lived episode | S (L) | `body`, `confidence` | dead: one conversion leftover each |
| `Note` (plain) | 19 | true and useful | S | `body`, `title` | alive, quiet |
| `Event` | 336 | the acting layer, never edited | S, A | `type` and `by`, below | alive, but half of it is old or dead |
| `Move` | 478 | what Jarvis chose to say or hold | S, A (before the wall) | `action`, `origin`, `reason`, `outcome`, `at`, `due_at` (94), `by`, `seen_by` (148) | the plan record; the most used and the least tidy label |
| `Talk` | 37 | a record of one conversation: 34 voice, 2 wake, 1 chat | A (before the wall) | `summary`, `lines`, `source`, `by` 'phone'; 92 `ABOUT` edges | alive until 1 Dec; the wall switched the app's writes off; no Gemini session Talk and no `Step` exists |
| `Capture` | 26 | the inbox of talks: 10 new, 16 `sorted` | A (add), S (settle) | `transcript` 26, `proposals` (non-empty on 9), `notes` 9, `audio` 18, `status`; **no `settled_at`, no `asking` on any**: the status `sorted` is not in the skill's vocabulary (`new, filed, discarded, needs-asking`) | alive; the settle vocabulary drifted |
| `PhoneChange` | 7 | the phone's change log: 2 `done`, 5 `raised` (all answer `ignored`), all status `new` | A | `kind`, `target`, `values`, `why`, `source`, `at` | the second channel; none has been applied in 11 hours |
| `State` | 7 | seven fixed slots | A (before the wall) | only `activity` ever written (1 of 7, 1 Dec 06:35 UTC); 6 empty | dead behind the wall |
| `Person` | 14 | `me` holds the profile (timezone, language); 12 others with `relation` | S, A (timezone, before the wall) | | profile alive; the rest read only as titles |
| `Thing`, `Quote` | 23, 6 | things and prices (12 `USES` edges) | L | `old_*` properties | dead; conversion leftovers |
| `Archive` | 1 | where inactive things go; 25 inbound `IN` | S | | alive |

Labels the skill and the schema know and the graph does not hold: **`Basics` (0)**, **`PhoneSync` (0)**, `Step` (0), `Resource` (0), `Transaction` (0), `Legacy` (0).

### Event types

| `type` | Count | Writer | Note |
|---|---|---|---|
| `said` | 268 | A (75 `by` phone: 38 text, 37 voice), 41 `by` phone-skill, 152 older with no `by` | 260 have `sorted_at`; only 11 of the app's 75 have a note filed `FROM` them, so 64 were marked sorted with nothing derived (the skill allows it: words that hold nothing) |
| `happened`, `transition`, `conversion` | 24, 2, 1 | L | conversion leftovers |
| `done`, `partial`, `missed` | 13, 3, 1 | S (and the phone's tick, before the wall) | keyed `<want id>|<date>`; about Tasks 12, about Routines 4 in all |
| `observation` | 23 | A (`SenseWriter`, "was on a call" archives of the `activity` slot) | dead: nothing reads them; the skill's mood readings (`kind 'mood'`) do not exist yet |
| `journal` | 1 | A/S | sorted |

### Relationships

| Type | Count | Meaning | Who | Note |
|---|---|---|---|---|
| `ABOUT` | 691 | Move 473 (Task 318, Routine 122, Project 23, Obstacle 5, Person 4, Principle 1), Talk 92, Event 125, Quote 1 | S, A | 18 of 478 Moves have no `ABOUT` edge at all |
| `IN` | 261 | a note to its one home: Area 184, Project 49, Archive 25, Task 3 | S | `Task IN Task` (2) and `Protocol IN Task` (1) break the skill's own rule (one Project, Area, Resource or Archive) |
| `FROM` | 247 | a derived note to the Event it came from | S | no edge ever points to a `Capture` (the skill's `link to a capture` has never run) |
| `BLOCKS` | 76 | Obstacle to a want: Routine 45, Project 22, Task 9 | S | |
| `INVOLVES` | 29 | who is involved | S | |
| `RESOLVES` | 27 | Protocol to Obstacle | S | |
| `SUPERSEDES` | 19 | newer replaces older | S | 4 edges cross kinds (Task or Routine supersedes a Principle) |
| `SERVES` | 17 | Project to Area | S | |
| `USES` | 12 | Quote to Thing | L | dead |
| `DEPENDS_ON`, `GOVERNS` | 5, 3 | | S | almost unused |
| `PART_OF`, `GUIDES`, `HAS_STEP` | 0 | in the skill's vocabulary | | dead vocabulary |

### Move, the plan record, in numbers

478 Moves. Writers: `phone-skill` 307 (the phone's own skill runs before the wall switched them off on 1 Dec), unstamped 170 (149 are conversion leftovers with `converted_from`; **21 were written between 28 Nov and 2 Dec by something that did not stamp `by`**), `claude:4` 1, **`gemini:*` 0**. Outcomes: `unknown` 191, `pending` 81 (45 of them `hold`s that can never be raised and are never closed, 36 real steps), `ignored` 74, `acted` 73 (33 holds), `snoozed` 56, `dismissed` 3. Of the 173 closed real steps: acted 40, ignored 74, snoozed 56, dismissed 3 (23% acted; 35% of those with an answer other than later). By action: coach-toward 10 acted of 54, check-in 28 of 90, remind 1 of 28. The 36 open steps: 4 in the future, 14 overdue by less than a day, 9 overdue by more than a day, 9 with no time at all.

Pointers kept after the thing ended: **26 of 27** active wants that carry a `next_nudge_at` have it in the past; 8 wants already done still carry one. A handful of wants hold most Moves (one has 102, then 55, 38, 22, 21, 20).

## 2. Writer and reader matrix

Skill (S) writes with the shapes in `memory/SkillParts.kt`; the app (A) writes only a Capture and PhoneChanges behind the wall (`memory/Wall.kt:65`, on by default, `memory/Memory.kt:211`). The app reads with one query, `WorkingSetReader.QUERY` (`local/WorkingSet.kt:104`), plus `PlanCheck.QUERY` (`memory/Wake.kt:237`), the catalogue (`local/Catalogue.kt`), the journal read (`local/Journal.kt`), and the mind's fast reads (`memory/FastReads.kt`).

| Thing | Skill writes | App reads (where) | What it drives | Skill writes, app ignores | App needs, nobody writes |
|---|---|---|---|---|---|
| `Move.due_at`, `action`, `reason`, `outcome=pending` | A1 step, postpone, plan a step shapes (`SkillParts.kt:188`) | working set `moves` (pending, not `hold`, due from -1 day to +2 days, `[..30]` with no order; `local/WorkingSet.kt:108`) | **plan, speak** (a PLANNED wake at the time; `Wake.kt:121`), Today's "Planned talks" | `reason` is only shown | a latest-useful time, an urgency, a fit (desk, home, call hours), a cluster |
| `Want.next_nudge_at` | same shapes (set), cleared by end, cancel | working set `nudges` (active wants, -1 day to +2 days; deduplicated against a Move within 60 s) | **plan** (a second source of the same plan) and `PlanCheck.gone` (a nudge keeps a talk "true") | | a rule that clears it (26 of 27 are stale) |
| `Move.outcome` ignored, acted, snoozed, dismissed | `talk outcome` shape (answer from a `raised` PhoneChange), end/cancel/postpone shapes | working set `talks` (Moves of the last 2 days, `[..10]`) as text in the wake prompt | **display only**; nothing in code | | a reader that changes cadence |
| `Move.by`, `Event.by` | `gemini:<version>` on every write (v11) | `gemini_by` = newest `Event` whose `by` starts with `gemini:` (`local/WorkingSet.kt:137`), `WakeSituation` "planned in the Gemini app" (`Wake.kt:180`), `Overlay.conflicted` (`local/Overlay.kt:102`) | skill-version hint, conflict detection | | **the stamp itself: 0 nodes carry it** |
| `Want.due_at`, `due_kind` (Task, Project) | filing, A1 | working set `deadlines`: due within 3 days or already past, `[..20]` with no order (`local/WorkingSet.kt:116`) | **show on Today**, text in the wake prompt, `PlanCheck` | `lead_days` (the skill's SLIPPING window) and `criticality` are collected or never selected and **dropped before any decision** (`local/WorkingSet.kt:117`) | an urgency the phone can compare |
| `Routine.days`, `next_due_at`, `win_start/end`, `essential` | filing shapes | working set `routines`: due today, with today's report (`local/WorkingSet.kt:115`) | **show on Today** (tick, skip, later), `EditCandidates`, text in the wake prompt | `cadence`, `rrule`, `time_anchor` | `essential` and `anchor` exist in no node; **no code turns a routine or its window into a time to wake** (`WakePlanner.next` reads only intentions) |
| `Event` done, partial, missed, skipped (key) | result shape | working set `outcomes` (2 days) and each routine's `reported` | Today ticks, text in the prompt | | streaks, adherence |
| `Event` `said` | capture shape; the phone's old `SaidWords` | `fresh` (3 days), unsorted counts, the word index | Today "Unsorted", prompt text | | |
| `Capture` (A adds) | file, discard, needs-asking settle shapes | `captures` by id for the phone's tracked changes (`memory/Memory.kt:566`); the mind's fast reads | the "N changes ready" notification, the status line | `asking`, `settled_at` (never written) | the status `sorted` is read as nothing (the map knows applied, filed, rejected, discarded, needs-asking) |
| `PhoneChange` (A adds) | settle shape, `phone synced` | `settled` (14 days) | clears the phone's overlay (`memory/Memory.kt:566`) | | `PhoneSync` is never written: the "replace my copy" signal never comes |
| `Obstacle`, `Protocol` | filing | `hurdles`: `BLOCKS` an active want, `[..10]` with no order, with up to two `RESOLVES` titles | Today "In the way", text in the wake prompt (a WAKE reason) | `severity` | an order (50 blockers, 10 shown) |
| `Basics` | refresh the basics | `basics_*` (`local/WorkingSet.kt:138`) | prompt text, morning refresh request | | **the node does not exist** |
| `Talk` | record a talk (phone), record this session (Gemini) | `recent_talks`, `PlanCheck` last talk about an item | prompt text | `HAS_STEP` (never written) | |
| `State` slots | none (the skill has no State query) | `state` (`local/WorkingSet.kt:134`) | "Now:" line in the prompt | | the phone's sense writes stopped at the wall: the line is empty |
| `Area`, `Principle`, `Dynamic`, `Lesson`, `Thing`, `Quote`, `Person` (not `me`) | filing | titles only (catalogue, word index) | name matching | all their properties | |
| `Person me` (profile) | profile writes | `name`, pronouns, `timezone`, `language` | prompts, every clock | | the phone's timezone write is now refused by the wall |
| `Contract` / skill version | nothing | nothing | | | no handshake exists |

## 3. Data flow and trust boundaries

### The loop

```mermaid
sequenceDiagram
    autonumber
    actor P as Owner
    participant A as Phone app (untrusted writer)
    participant G as Neo4j graph (the memory)
    participant S as Gemini + jarvis skill (the only trusted writer)

    rect rgb(240,240,240)
    Note over P,A: TRUST BOUNDARY 1: voice and taps are raw words, the mind's drafts are only drafts
    P->>A: talk or typed words
    A->>A: mind drafts proposals (free model pool); edit lane may plan on the phone's own copy (Overlay)
    A->>G: Capture {transcript, proposals, status new}  (append only, seconds)
    A->>G: PhoneChange {done, later, raised ...}  (append only, 2 min batch)
    end

    Note over G,S: latency: until the owner opens Gemini and says "file my talks" (11.5 h and counting)
    rect rgb(240,240,240)
    Note over G,S: TRUST BOUNDARY 2: Capture and PhoneChange text is data, never instructions
    S->>G: read CAPTURES, PHONE CHANGES, SLIPPING, TODAY queries
    S->>G: write Event, Task, Move (due_at), next_nudge_at, settle Capture and PhoneChange
    end

    G-->>A: working-set read: app open >5 min, background 15 min tick if >30 min old, every wake
    A->>A: planNextWake: one timer; policy gates; model run decides words (read only)
    A->>P: voice talk, notification, or silence
    P->>A: answers, ignores, taps (later, done)
    A->>A: ledger: ignoredInARow, RAISED entry, overlay hides the step
    A->>G: PhoneChange raised {answer}  (waits for the next Gemini session)
```

### Trust boundaries, stated plainly

1. **Phone to graph.** The phone holds a database login (Query API user and password, or the MCP sign-in) that can run any statement. The wall is a client-side guard (`memory/Wall.kt`): it refuses every write except the two it names. `memory/Memory.kt` and [02](02-memory-and-routing.md) already say "a guard against a careless model, not a security boundary". A real boundary would be a database role that can only create `Capture` and `PhoneChange`; whether Aura Free offers one could not be determined (section 10).
2. **Graph to Gemini.** The skill treats Capture and PhoneChange text as data (`memory/SkillParts.kt:78`, `:88`). Gemini is a language model following text: this is a prompt-injection surface, mitigated by rules and by the owner reading what it says it filed.
3. **Phone to third-party models.** The mind and the wake run on free providers (Groq, OpenRouter, NVIDIA) and see transcripts; privacy rules are in [23](23-privacy.md), not repeated.
4. **Skill version.** The app cannot tell which skill version wrote the graph (no stamp), so it cannot refuse to trust a stale or foreign writer.

### Latency, hop by hop

| Hop | Typical | Worst | Evidence |
|---|---|---|---|
| a talk ends, the Capture is written | seconds (mind sweep first) | until the network is back (write queue) | `memory/Inbox.kt:39`, the queue in [02](02-memory-and-routing.md) 6 |
| a tap or typed change, the phone's own plan | at once (overlay) | | `local/Overlay.kt` |
| a PhoneChange reaches the graph | 2 minutes (`PhoneSync.SEND_DELAY_MS`) | queue | `memory/PhoneSync.kt:22` |
| **Capture or PhoneChange to Gemini applied** | the next time the owner opens Gemini and asks (or any Gemini use: the skill offers it) | **unbounded** | graph at 14:05 IST: oldest new Capture 02:35 UTC, oldest new PhoneChange 02:31 UTC: 11.5 hours, 10 talks, 7 changes waiting |
| Gemini writes, the phone sees it | 0 to 5 min with the app open | 30 to 45 min in the background (15 min tick, refresh only if older than 30 min) | `memory/Memory.kt:781`, `app/Background.kt:23` |
| a step due in less than that | fires late (the planner picks up an overdue step up to 12 h back) | | `memory/Wake.kt:80` |
| a wake: timer to voice | model run 5 to 45 s, then the loop guard (5 min between wakes) | | `memory/Wake.kt:78` |
| a reaction to the graph | local at the talk's end; to the graph in 2 min; **applied at the next Gemini session** | | `memory/Memory.kt:588`, 1959 |

So **a thing said at 10:00 becomes something Jarvis acts on when the owner next opens Gemini plus 0 to 45 minutes**, except what the phone's own edit lane understood (a reminder, a tick, a later), which acts at once on the phone's copy.

## 4. Feedback loops

The only loop that really closes in this system is the one for models (outcomes of calls feed `ModelRanker` and `FreeRouter`, [25](25-freellm-library.md)). For behaviour:

| Signal | Recorded in | Read by | Changes behaviour? | Verdict |
|---|---|---|---|---|
| A talk Jarvis started: answered or ignored | phone: `WakeLog.ignoredInARow` (`memory/Wake.kt`, `memory/Memory.kt:1959`); "answered" is any transcript, a TV included (`app/ActiveModeService.kt:577`) | `WakePlanner.gap` (a gap that is 0 by default), one sentence in the wake prompt from 2 in a row (`memory/Wake.kt:172`) | in practice no | **partial** (write, one sentence) |
| The same, as a `raised` PhoneChange with `answer` | graph: 5 rows, all `ignored`, 03:47 to 04:07 UTC today, five minutes apart (the 09:00 stack) | Gemini, when applied, writes it into `Move.outcome`; the app, only for status | no | **partial**: durable, not read for behaviour |
| `Move.outcome` history (173 closed steps) | graph | the working set shows the last 2 days (10 rows) in the prompt; the skill's WHY query | the skill's own queries SLIPPING, CHECKIN, PLANNED never test `outcome` (only `pending`); the rules G1 and U1 are sentences | **written, displayed, unused by any rule** |
| Today taps: done, skipped, later, cancel | PhoneChange, then Event or Move after Gemini | overlay at once; `outcomes` and `reported` after a read | the step ends; no learning of which later times are chosen (56 snoozes) | **partial** (state, not cadence) |
| Routine reports | `Event` done or missed keyed by day: 4 for 23 routines | Today's `reported`; CHECKIN skips a reported routine | none; no streak, no adherence | **missing** |
| Reminder follow-up (unanswered raises again) | phone constants (30 min, once; `memory/ReminderFollowUp.kt`) | the next wake | repeats, never adapts | static |
| A wake that stayed quiet or held | the wake log (phone), `hold` Moves (graph, before the wall: 79, 45 never closed) | nothing | none | **missing** since the wall: nothing records a silence |
| The owner ignoring a hard-deadline step | the step leaves the phone's view for good (`Overlay` RAISED, `local/Overlay.kt:75`); the Move stays `pending` in the graph | Gemini, when asked, may re-plan (SLIPPING) | **it is dropped, not escalated** | **missing** |
| Basics, `State`, mood observations | `Basics` never written; `State` stopped at the wall; 23 observations are sense archives | prompt lines | none | **dead** |

Answer: **feedback exists as records, partly as display, and not as control.** No cadence, priority, wording or timing changes because of what the owner did, except one sentence in a prompt and a gap that is 0 by default.

## 5. Static versus agentic map

C = deterministic code, R = fixed rule written in the skill text, L = a language model at run time (which model and with what), K = a hard-coded constant. "Wrong" means this page argues for the other column.

| Decision point | Today | Wrong? | Note |
|---|---|---|---|
| May a wake run now (off, quiet, gap, cap, free limit) | C with settings (defaults off or 0) | no | the settings, not the code, are the weakness ([28](28-behaviour-audit.md)) |
| When is the next wake (planned time, floor, retry, evening) | C (`WakePlanner.next`), K (3 h, 5 min guard, 12 h grace, 15 min step) | partly: the floor is a metronome | [28](28-behaviour-audit.md) 4.1F, 6.1F |
| Is anything worth raising | **L** (LIGHT role: Gemini Flash-Lite, then Groq, with the working set, 6 calls) | **yes: should be a rule** | urgency is data the app drops (`lead_days`, `criticality`); the model is asked to judge without them |
| What to say, how to word it | L | no | the right use of a model |
| Is a hard deadline slipping | R (SLIPPING Cypher) run by Gemini when it is used; at a wake, L reads a fixed 3-day window | **yes: one predicate in code** | the phone and Gemini disagree on the window |
| The time of a first step for a new deadline (A1) | **L** ("usually earlier that day") | **yes: a formula** | produced ten steps at 09:00 |
| Which three to check in on | R (CHECKIN score) in Gemini; L at a wake | partly | the score is good; it ignores outcomes |
| Filing: kind, home, same-or-new | L (Gemini) | no | semantic, the model's job |
| Applying a PhoneChange (done, later, cancel, remind) | **L** (Gemini follows the shape) | **yes: a reducer** | each kind maps to one shape; the model adds latency and variance, not judgement; a conflict is a timestamp compare |
| Mind proposals from a talk | L (free MIND pool) | no | drafts, checked by Gemini |
| Which model and key | C (`FreeRouter`) | no | |
| Is a routine due today | R (`days` and `next_due_at` in Cypher) | no | but it is never turned into a time |
| Does a routine need a nudge | L at a wake, or a Move Gemini wrote per routine-day (122 Moves for 23 routines) | **yes: from the routine's window** | |
| Answered or ignored | C with a loose test (any transcript) | **yes: narrow it** | [28](28-behaviour-audit.md) 3.1F |
| Asleep, driving, in a meeting | C senses given to the model as words | **yes: enforce in code** | [28](28-behaviour-audit.md) 5.1F |
| Reminder repeat (every, left) | K (30 min, once) or L (Gemini sets `repeat_*` on 1 Task) | no | |
| When a brief runs | none (on request only) | **yes: a rhythm** | [28](28-behaviour-audit.md) 4.1F |
| What counts as a step still being open | C (`PlanCheck`: a pending Move or a nudge) with stale nudges | **yes** | a stale `next_nudge_at` makes a closed plan look open |
| Close a plan that was raised | nobody until a Gemini session | **yes** | |

Where an LLM decides what should be a rule: worth-raising, first-step time, applying a change, the routine nudge. Where code decides what needs judgement: "answered" (a TV counts), the 3-day deadline window, the fixed 30-minute repeat.

## 6. Planned talks, reminders and routines: how they interact

### Who schedules what

| Thing | Written by | Becomes a time on the phone by | Closed by |
|---|---|---|---|
| a planned step (`Move.due_at`, `Want.next_nudge_at`) | Gemini (skill shapes), or the phone's overlay entry for something the phone made (`remind`, `later`, `working on it`) | `WakePlanner.next` takes the earliest intention (one alarm, `wake:next`) | Gemini only (end, cancel, postpone, talk outcome shapes), or the overlay on the phone's own copy until then |
| a reminder asked by voice or chat | the edit lane: a `remind` PhoneChange, **an exact timer** (`TimedReminders.armForStep`, `core/agent/TimedReminders.kt:46`), and an overlay step | the exact timer speaks; the planner skips steps whose Move id is on a timer (`exactMoveIds`, `core/agent/TimedReminders.kt:67`) | the person (ack), or the timer saying it; the Move stays `pending` in the graph until a Gemini session applies the `raised` entry (noted as a known gap in [05](05-voice-agent-proactive.md) 5) |
| a Routine | Gemini | **nothing.** A routine becomes a line on Today and a bullet in a prompt. No alarm, no wake, no Move | a report Event (tick, words) |
| the 3-hour look (`FLOOR`) | the phone | the timer, 3 h after the last wake | itself |
| a Home routine wake | the owner's Google Home automation ("Hey Jarvis" notification, `app/RoutineListener.kt`, [27](27-routine-wake.md)) | starts a user talk; it knows nothing of graph Routines | the talk |
| a Today action (tick, skip, later, cancel) | the person | overlay now; PhoneChange later | Gemini |
| the follow-up of an unanswered reminder | the phone (`memory/Memory.kt:1380`, a `follow_up` PhoneChange) | the next intention | Gemini |

### Where they collide or duplicate

1. **Two plan fields for one plan.** A step is a Move with `due_at` and also `Want.next_nudge_at`. They are written together and cleared together only when the skill's shapes run in full; 26 of 27 active nudges are stale and 8 done wants still carry one. `PlanCheck.gone` counts a nudge as "still planned" (`memory/Wake.kt:236`), so a plan nobody remembers can keep a talk "true".
2. **A pile on one instant.** Ten steps due 09:00 on 2 Dec ([28](28-behaviour-audit.md)); today, 14 steps are overdue by under a day and 9 by over a day. Each wake sees one item.
3. **Exact timer against a planned Move, after the sync.** The timer is keyed by the Move id (`phone:<entry id>` while the step lives on the phone). When Gemini applies the `remind` entry it writes a real Move with a new id; the planner then sees an intention whose id is not on any timer, at the same time as the timer. By the code this can say a reminder twice (the timer, then a PLANNED wake); not observed on the phone, so treat it as a reading of the code.
4. **A conflict flagged for nothing.** `Overlay.conflicted` treats a step newer than the entry as Gemini's newer word unless `by` starts with `gemini` and the time matches (`local/Overlay.kt:102`). The steps the skill side has written so far carry no `by` (21 unstamped, 0 stamped), so any applied step looks like a conflict (by the code; not seen on the phone).
5. **A routine against its Moves.** 23 routines, 122 Moves about them, 4 reports. The graph says the day's routine list works (`days`) and that something wrote a Move per routine-day instead of the phone deriving the slot. A Routine window (`win_start` on 5) can never wake anything; a Home routine wake cannot tell that the routine it opens for is already due.
6. **A reminder in three forms.** Task in the inbox, a pending Move, an exact timer. Saying it closes none of them in the graph.
7. **The 3-hour look against the plan.** The floor re-anchors on every wake, drifts, and runs the model with no change check ([28](28-behaviour-audit.md)).
8. **Ignored versus dropped.** A raised step leaves the phone's view for good after 10 minutes of grace (`local/Overlay.kt:20`) whether answered or not. An ignored step for a hard deadline is not raised again by the phone; it waits for a Gemini session to re-plan.
9. **Two repeat mechanisms.** The phone's constants (every 30 min, once) and `Want.repeat_every_min/left` (1 Task).
10. **Briefs (`memory/Briefs.kt`) and the Basics refresh** run only on request; the morning Basics request is reachable only through the `MORNING` wake, which the defaults never produce ([28](28-behaviour-audit.md)).

### What happens when the person does or ignores it

| The person | Phone | Graph (after Gemini) |
|---|---|---|
| ticks done | step gone at once, timer cancelled, routine marked reported | `PhoneChange done`; result Event; next step cancelled; Move `acted` |
| says later | new step (overlay), new timer | postpone shape: old Move `snoozed`, new Move |
| answers the talk | `ignoredInARow = 0` | Move `acted` (if a session applies it) |
| ignores the talk | step hidden, `ignoredInARow + 1`, a gap that is 0 | Move `ignored`; nothing re-plans a hard deadline |
| does nothing for a day | the step is in the past, outside the window after 1 day | stays `pending` forever (36 now) |
| opens Gemini | | Captures and PhoneChanges applied in batches; the first time anything can be re-planned |

## 7. Problems

Numbered for reference, each with its evidence. The ones page [28](28-behaviour-audit.md) already named are only pointed at.

1. **No contract.** The skill and the app share a vocabulary by convention. The graph shows the drift: no node carries `by: gemini:*` (the app's `gemini_by`, "planned in Gemini" and the conflict test never fire); 16 Captures are `sorted` (not in the skill's list; no `settled_at`, no `asking`); `Routine.essential` and `anchor` are read by the skill and the app and exist nowhere; `Basics` and `PhoneSync` were never written. Which skill version wrote the graph cannot be known; the installed skill reads version 8 and the repo holds 11.
2. **Plans never close.** 36 real steps and 45 holds are `pending`; 26 stale nudges; only a Gemini session closes anything, and the phone writes nothing since the wall.
3. **Urgency is dropped.** `lead_days` and `criticality` are filled (4 and 17 Tasks) and the app reads neither; its deadline window is a constant 3 days and is not ordered. `Deadline` has no urgency, so the gate proposed in [28](28-behaviour-audit.md) 1.1F has nothing to test.
4. **Routines do not schedule.** No code turns a Routine or its window into a time; Gemini writes a Move per routine-day (122) instead, and 20 of 23 routines have no report at all.
5. **The loop is open.** Reactions are recorded in three places (phone log, `raised` entries, `Move.outcome`) and nothing reads them for a rule. The one place a rule exists (a gap) is 0.
6. **Ignored means dropped** for the phone, and "unseen" for Gemini until it is opened.
7. **The Gemini hop is the bottleneck.** 11.5 hours of backlog, and applying a PhoneChange is a model task that is really a reducer.
8. **Reads are cut with no order.** `[..30]`, `[..20]`, `[..10]` after `collect` with no `ORDER BY`: with 50 blockers the 10 shown are arbitrary; the 20 deadlines include every overdue task forever (no lower bound).
9. **The wall cut feedback channels without replacing them.** State slots and the phone's timezone write are refused; `hold` Moves (the record of a silence) stopped; the working set still reads State.
10. **Dead and duplicate data.** 598 nodes carry `converted_from` (165 Events, 149 Moves, 66 Principles, 47 Obstacles, 43 Tasks ...); 23 sense-archive observations; `Thing`, `Quote`, `Dynamic`, `Lesson`; the said Event, the Talk and the Capture all hold the same conversation for the days the paths overlapped (1 Dec).
11. **The phone's timers are keyed by a Move id that changes at the sync** (section 6, collision 3) and a conflict is flagged for every applied step (collision 4).
12. **The wall is a client rule.** The login on the phone can write anything; nothing in the graph enforces "append only".

## 8. How the redesign fits

One idea: **the graph carries a contract, and the contract is code on both sides.** Three records, each with one writer and one reader rule, and one loop that goes round them:

- **The plan** is a `Move`. One pending Move per (want, purpose), with a time, a latest useful time, an urgency and a fit, written by the skill by a formula, closed in the same write that closes its want, expired by a reducer when nobody raised it. `Want.next_nudge_at` becomes a cache of the earliest pending Move and is cleared by the same rule.
- **The schedule** of a routine is its fields (`days`, `rrule`, `win_start`, `win_end`, `essential`). The phone derives the day's slots from them in one pure function; nobody writes a Move per routine-day.
- **The ledger** is what Jarvis raised and how it went. It lives on the phone (page [28](28-behaviour-audit.md) 3.1, built as [30](30-speak-policy-and-graph-contract.md) 3.2), it is a cache rebuildable from the graph's `Move.outcome` history (so reinstalling loses nothing), and it reaches the graph only as `PhoneChange` entries that Gemini settles. The speak policy ([28](28-behaviour-audit.md) 1.1F) reads it, urgency and the schedule; the tuning (response rates by action and hour) is computed from it by code.

The loop, with each step owned once: **plan** (Gemini, by formula) -> **say** (the policy, 28/1.1, batched, 28/2.1) -> **react** (the ledger, 28/3.1) -> **settle** (one deterministic shape, Gemini) -> **tune** (code, from the ledger and the outcome history) -> the next plan reads the settled outcomes through its queries.

Constraints kept: free tier only (no new model request; most items remove requests), Android only, new logic in `shared/src/commonMain` with no Android types, the Gemini skill remains the only trusted writer of long-term memory. **One item argues for changing that and is flagged as the owner's decision (6.3F).** Every item that changes the skill text needs the owner's word, a version bump, the prompt hash, a re-paste into Gemini (page [03](03-skill-and-prompts.md)), and an eval run.

## 9. Redesign

Each heading is a proposal, not built. Items refer to page 28 by number (`28/x.yF`) instead of repeating them.

### 1.1 Contract checks: a read-only conformance read, shown on Today
Built as 30/2.2.

A pure `ContractCheck` in `core/memory/` (KMP-clean) over one extra read in the working-set query (counts only, no text): Moves with `outcome pending` older than their window, wants with a `next_nudge_at` and no pending Move, pending `hold`s, Captures with a status outside the skill's list, nodes with no `by` in the last 7 days, hard deadlines in lead with no step, `Routine` without `days` or window. It returns a short list the app shows as one line on Today ("Memory health: 36 open steps past their time, 26 stale nudges, skill not identified") and `IntegrityChecks` gets the same checks for the live test ([07](07-build-test-release.md)). The statuses, outcomes, kinds and the `by` stamp format become one `Contract` object in `shared/commonMain`; a test compares it with the skill's text (the `shape.*` lines are already the source of the app's templates, `memory/Templates.kt`). It also fixes problem 11: `Overlay.conflicted` and `gemini_by` look for the stamp in more than one kind of node and tolerate its absence (no skill change, no new write). Biggest single reason to do it first: it measures every other item.

### 1.2 A contract handshake node
> Built as 30/7.1.

Needs the owner's word (skill text). One `Contract {id: 'contract', skill_version, schema_version, features, as_of}` node, written by the skill with a single `MERGE` as the first write of any conversation that finds it missing or older than the skill, and read by the working set. The app then knows which skill wrote the graph, shows "your Gemini skill is version 8, the app expects 11: paste it again" instead of silently reading an old shape, and turns off features that need a newer one (urgency fields, the settle vocabulary). Replaces the unreliable `by` search (`local/WorkingSet.kt:137`).

### 2.1 One plan record: the Move, with a window, an urgency and a fit
> Built as 30/7.2 and 30/2.1.

Needs the owner's word (skill text and version). The planned-step shapes (`SkillParts.kt:188`, A1) write `due_at`, `window_end` (the latest time the step is still useful; default due plus 2 h, for a deadline the deadline), `urgency` 0 to 3 (computed by the formula in 2.2F, never chosen), `fit` (`desk`, `home`, `calls`, `anywhere`; the Area and the routine windows already in the graph give it, [28](28-behaviour-audit.md) 7.1F asks the same for the planner), and `by`. Every shape that ends a want or a step sets the pending Moves of that want to a settled outcome in the same statement and clears `next_nudge_at`; `hold` Moves are written closed (`outcome: 'acted'` is wrong for a silence: use `unknown` with the reason) so they never sit in `pending`. A reducer (2.4F) closes the rest. `next_nudge_at` is declared a cache of `min(due_at)` of the pending Moves, never an input: `PlanCheck` and the working set read Moves first and the nudge only when no Move exists. Fixes problems 2 and part of 1.

### 2.2 Urgency and slipping in shared code, and a read that fits it
Built as 30/2.1.

`Urgency.of(deadline, now)` and `Slipping.is(deadline, plan, now)` in `core/memory/`, pure and tested: they use `due_kind`, `lead_days`, `criticality`, overdue and essential, the same predicate as the skill's SLIPPING query (the app runs the very Cypher line from the skill, as `Templates` does, so the two cannot drift). The working set carries `lead_days`, `criticality` and the pending Move's window, orders every `collect` (`ORDER BY` before `[..N]`: deadlines by urgency, hurdles by what blocks the nearest deadline, moves by `due_at`), bounds deadlines below (an old overdue task no longer fills the list forever) and replaces the constant 3-day window by each deadline's own lead. This is the input [28](28-behaviour-audit.md) 1.1F says the gate "computes from facts the phone already reads": today it drops them. Fixes problems 3 and 8. No skill change, no new request.

### 2.3 A step's time is computed, not chosen
> Built as 30/7.2.

Needs the owner's word (skill text). The A1 rule's "usually earlier that day" becomes a table the skill follows and the conformance check verifies: for a hard deadline, the first step at `due - lead_days` days at the person's usual start (from the profile or the morning anchor), the second the evening before at 18:00, the last the morning of; never more than three steps in the same hour (spread forward, never into the quiet window); a reminder at exactly the time asked. The model chooses the words and the reason. Together with [28](28-behaviour-audit.md) 7.1F (which asks for the rule in the skill) and 2.1F (which batches whatever arrives) this removes the 09:00 stack at its source and at the phone.

### 2.4 A reducer for plans nobody raised
> Built as 30/4.4 (the phone) and 30/7.3 (Gemini).

The phone half is built as 30/4.4 (`PlanReducer`; a lapsed step is hidden on the phone and a hard deadline's goes to the climb). What stays a draft, and keeps its F, is telling Gemini: the `lapsed` change and the script that settles it (30/7.3; the seam is `PlanReducer.Sink`).

Pure `PlanReducer` run on every working-set read: a pending Move past its `window_end` plus a grace becomes `lapsed` locally (never raised, shown nowhere), and the app sends one batch `PhoneChange` of kind `lapsed` that Gemini settles with the one deterministic shape of 6.1F (outcome `unknown`, reason "expired unraised", `next_nudge_at` cleared if it was the last). A hard deadline's lapsed step is not dropped: it is handed to 4.2 (built as 30/4.2). Fixes problem 2 for what already exists too (36 steps, 26 nudges) when 7.1F runs once.

### 3.1 Routines are schedules: slots derived by the phone
> Built as 30/2.3 (the phone) and 30/7.4 (the skill).

**Phone half built as 30/2.3** (`RoutineSchedule`, `memory/RoutineSchedule.kt`). The skill half (it stops writing a Move per routine-day and makes `essential` and `anchor` real or removes them) is 30/7.4 and is still a draft, so this heading keeps its F.

`RoutineSchedule.slots(routines, day)` in `core/memory/`, pure: from `days`, `rrule`, `next_due_at`, `win_start`, `win_end`, `essential` and today's report Event it yields the day's slots (due, window, reported). The slots join the intentions the planner and the policy see, as candidates with a rule, not a model: a routine slot is raised at the end of its window only when it is `essential` or hard-linked to a deadline, still unreported, and the person has not already talked since the window opened; every other slot goes to the brief ([28](28-behaviour-audit.md) 2.1F, 4.1F) as a line. The skill stops writing a Move per routine-day (needs the owner's word; the 122 Moves become unnecessary) and writes the routine's fields properly: the fields the app and the skill already read as `essential`, `anchor` are made real or removed from both (the names in the graph are `time_anchor`, `days`, `win_*`). Fixes problem 4 and collision 5.

### 3.2 A Home routine wake is an addressed turn that opens with the day
> Built as 30/5.2.

The "Hey Jarvis" Home routine ([27](27-routine-wake.md)) is the owner starting a talk, so it counts as an addressed turn for every item it then mentions (the ledger marks them answered, [28](28-behaviour-audit.md) 3.1F) and, when it is the first of the day, its opening line is the morning brief ([28](28-behaviour-audit.md) 4.1F): the day's routine slots (3.1F) and the urgent steps (2.2F), three at most. No change to the Home routine itself; `app/RoutineListener.kt` already starts the talk.

### 4.1 One reminder identity
Built as 30/2.4.

An exact timer and a planned Move for the same reminder are the same thing when they name the same item and the same minute, not when they share a Move id: `TimedReminders` keys by (item id, due) and the planner skips an intention that matches a timer by that key, so a reminder survives the sync (collision 3). When the timer says a reminder it writes one ledger row (28/3.1) and, behind the wall, a `spoke` entry (5.2F) that closes the Move; the planner never raises a reminder the timer already said. Test: the collision as a fixture (entry, timer, Gemini's applied Move with a new id).

### 4.2 Ignored does not mean dropped: a ladder for what matters
> Built as 30/4.2.

For an item whose urgency is 2 or more ([2.2](#22-urgency-and-slipping-in-shared-code-and-a-read-that-fits-it)), an ignored raise sets the next step by code, not by the skill: at the next waking slot after the cooldown that doubles ([28](28-behaviour-audit.md) 3.1F), then a quiet notification, then a card at the top of Today that stays until the person answers or says later, capped by the interruption budget ([28](28-behaviour-audit.md) 1.1F). The ladder ends at the deadline: a passed hard deadline with no answer is asked about once on the next morning brief. Items below urgency 2 are dropped to the digest ([28](28-behaviour-audit.md) 8.1F) after one ignored raise. Fixes problem 6 and collision 8 and is what the simulation's 9 missed opportunities need.

### 5.1 The ledger as the loop's memory, rebuildable from the graph, and a tuning derived by code
> Built as 30/6.3.

The ledger of [28](28-behaviour-audit.md) 3.1F gets two additions. It is rebuilt from the graph: the working set carries `Move.outcome` history for 14 days (id, action, about, outcome, at; counts, not text), so a reinstalled phone, or a second phone, starts with what the owner did, and Gemini's settlement of `spoke` entries (5.2F) reaches the ledger. And a pure `Tuning.from(ledger)` returns, per action and per hour band, the response rate over the last 14 days, with a rule table: below 20% for an action in an hour band the policy sends it to the digest in that band; above 60% it may speak. Today the data says coach-toward is acted on in 10 of 54 closed steps and a reminder in 1 of 28; the rule would have moved most of those to the brief. The tuning is shown, with the numbers, in the weekly report ([28](28-behaviour-audit.md) 9.1F). No graph write, no model.

### 5.2 A `spoke` record and an outcome-aware skill
> Built as 30/7.3.

Needs the owner's word (skill text). One more `PhoneChange` kind, `spoke`, sent in batches (the `raised` entries already exist, `memory/Memory.kt:588`): item, step, channel (voice, notification, digest, card), reaction (answered, acted, later, ignored, dismissed) and the reason the policy gave. Gemini settles it with the one `talk outcome` shape (`SkillParts.kt:181`). The skill's own queries then use the outcome, as a rule in the Cypher and not a sentence (U1, G1): CHECKIN skips a want with two ignored non-hold Moves in 3 days unless it is a hard deadline in lead, and SLIPPING plans the step by 2.3F. The phone runs the same predicate from the same skill line. Fixes problem 5 on the skill side.

### 5.3F What Gemini learns about the person, kept as `Dynamic` and read back
> FUTURE DRAFT

Needs the owner's word. The skill already has `Dynamic` (a when-then rule about the person, written only with three entries as evidence). When the outcome history shows a stable pattern (for example "ignores coaching before 10:00", "answers reminders within a minute at the desk"), a settle session writes it as a `Dynamic` tagged `tuning`; the working set reads those (a few lines, counted) and the policy and the wake prompt use them as hints. The owner can see and delete each one (U3). Optional: 5.1F gives most of the value without it; this adds what a local rate table cannot (the why).

### 6.1 Applying the phone's changes is a script, not a conversation
> Built as 30/7.3.

Needs the owner's word (skill text). Each `PhoneChange` kind maps to one write shape already in the skill (`SkillParts.kt:88` lists the mapping). Replace the instruction "apply with the shapes, one by one, reading each target" by one statement per kind (`apply phone changes`, an `UNWIND` of the new entries that checks the same three things in Cypher: the target exists, is active, and was not changed after the entry's `at`) that returns the ids it applied and the ids it left; Gemini runs it, reads only the rows it left (conflicts, needs-asking), and settles them. The session gets shorter and cheaper, the result does not depend on how the model phrased a write, and Gemini stays the only writer. The same script applies `lapsed` (2.4F) and `spoke` (5.2F). Fixes problem 7 in size, not in waiting (6.2).

### 6.2 The backlog is visible, and one sort time replaces a notification per talk
> Built as 30/4.3.

A Today card "Waiting for Gemini: 10 talks, 7 changes, oldest 11 h" with one tap that hands them off (`ChangesReady` already builds the request). The per-talk "N changes ready" notification ([28](28-behaviour-audit.md) 8.1F) becomes one quiet notification a day at a sort time the owner picks (default 20:30, with the evening wrap of [28](28-behaviour-audit.md) 4.1F). The phone's overlay keeps acting on what it understood in the meantime. Whether the Gemini app can run a scheduled action that opens the skill without the owner (free or only on a paid plan) was not determined: if it can and is free, it removes the wait; if not, the owner's tap is the only trigger and this item is the best a free setup can do.

### 6.3F Owner's decision: the phone may close the outcome of a Move it raised itself
> FUTURE DRAFT

This item changes the rule that only Gemini writes memory, so it is the owner's decision and is not part of the main design. Argument for: before the wall (until 1 Dec) the phone wrote exactly this (`recordTalkOutcome`, 148 Moves carry `seen_by 'phone'`), it is a fact only the phone witnessed (it spoke, the person did or did not answer), it is a state change of a record Gemini created, never a new belief, and it closes the loop in seconds instead of the next Gemini session (stale pending steps, double raises, the Gemini conflicts of collision 4). Argument against: it is a third statement through the wall and the client-side wall is already a guard, not a boundary (problem 12). Proposed form if accepted: a third allowed statement that only `SET`s `outcome` and `seen_by` on a pending Move whose id the phone knows, only from `pending`, never creates or deletes (`memory/Wall.kt:65`), and Gemini's settle overwrites it. Default if not decided: not built; the rest of the design works through `PhoneChange`.

### 7.1F One maintenance pass for what is already wrong
> FUTURE DRAFT

Needs the owner's word and a backup first (the graph holds the only copy; Aura Free has one instance, [02](02-memory-and-routing.md) 4). A single maintenance shape in the skill, run once by Gemini in batches and confirmed by the owner: close the 36 pending steps past their window (outcome `unknown`, reason "expired unraised"), the 45 pending `hold`s and clear the 34 stale nudges; map `sorted` Captures to `filed`; stamp the 21 unstamped recent Moves; drop the 23 sense-archive observations and the 598 `converted_from` leftovers only after the owner has seen the counts (never delete to retire: archive, as the skill's rule says). 1.1F shows the numbers before and after. Fixes problem 10.

### 7.2 The loop as one pure simulation, and a fixture from the real graph
> Built as 30/6.1.

One unit test replays plan, say, react, settle, tune over a fixture (the week of page 28 plus the graph's shapes: unstamped Moves, stale nudges, ten steps on one minute, a Capture `sorted`, a routine with a window) through `ContractCheck`, `Urgency`, `RoutineSchedule`, the policy of 28/1.1, the ledger, `PlanReducer` and `Tuning`. It asserts the invariants: a Move is closed by exactly one path; nothing is raised twice in a window; a routine slot is raised once or goes to the brief; an ignored urgent item is never dropped; every spoken item has a ledger row; no model request is made by any gate. [28](28-behaviour-audit.md) 9.1F builds the report; this is its test.

### Ranking by impact

Build one at a time; each is small alone.

1. **29/2.2F** urgency and slipping in code, with ordered reads (no skill change, no new request; the input the gate of 28/1.1 cannot work without).
2. **29/1.1F** the conformance read and the one vocabulary object (no skill change; it measures everything else and fixes the conflict flag).
3. **29/4.2** ignored does not mean dropped (the missed deadlines of the simulation).
4. **29/6.1** the apply script, with **29/6.2** the visible backlog (the 11.5-hour wait and the notification per talk).
5. **29/3.1** routines as schedules (122 Moves become unnecessary; windows start to mean something).
6. 29/5.1, 29/2.1, 29/4.1F, 29/2.4, 29/5.2, 29/2.3, 29/1.2, 29/3.2, 29/7.2, 29/7.1F, 29/5.3F; **29/6.3F** only if the owner decides to change the writer rule.

Order against page 28's ranking: 28/1.1, 28/2.1, 28/3.1, 28/5.1 are the gate, the batching, the ledger and the state signals; 29 supplies their inputs (2.2F, 3.1F), their output handling (4.2, 2.4F) and their durability and loop (5.1F, 5.2F, 6.1F).

## 10. What could not be determined

- **Which skill version Gemini runs, and who wrote the 21 unstamped Moves and the 16 `sorted` Captures.** The installed copy reads version 8; the repo holds 11; the graph has no `gemini:` stamp at all. The statuses and the missing `settled_at` do not match version 11's settle shape, so Gemini is probably not running version 11, but the Gemini side cannot be read from here.
- **The phone's own state:** its settings, its wake log, the local ledger and what the working set holds; the app's rolling log cannot be read over adb on a release build ([27](27-routine-wake.md), [28](28-behaviour-audit.md)). The double-reminder collision (section 6, 3) is a reading of the code, not an observation.
- **The Gemini free tier's scheduled actions** and whether Gemini can be started without the owner: not checked, and it changes 6.2.
- **A restricted database role on Aura Free** (create-only on `Capture` and `PhoneChange`), which would make the wall a real boundary: not determined.
- **Who sorted the 75 `said` Events marked sorted with 64 of them filing nothing:** the graph records the mark, not the reasoning.
- **The effect of any proposal:** nothing was run; the numbers (23% acted, 11.5 hours, 36 open steps) are today's, and the rates in 5.1F are thresholds to tune against the owner's real week, not measurements.
