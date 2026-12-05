# 01. The model: Jarvis ontology D′.1

Status: v1.2 spec, 2026-11-27. Not yet applied to the live graph. v1.2 adds four ideas borrowed from PARA
([../para/06-comparison-with-d1.md](../para/06-comparison-with-d1.md)): the standard-or-curiosity test (§3.2, §5),
the finished-outcome cascade and curiosity dormancy (§7.1), and checks 17 to 20 (§10).

This is the schema of Jarvis's memory graph: what node types exist, what properties and relationships they carry,
the closed vocabularies, the filing rules, and the check script that enforces them. The primers explain the ideas
behind it ([../primer/00-index.md](../primer/00-index.md)); [discussion-1](../discussions/discussion-1.md) and
[discussion-2](../discussions/discussion-2.md) explain why this design was chosen.

"kb" is the user Jarvis models. Pronouns are always read from `Person{id:'me'}`, never assumed.

## 1. What the graph is

The graph is **Jarvis's working brain**, not a filing cabinet and not a chat log. Every node type exists because it
plays a role in the loop Jarvis runs moment by moment:

```
Sense ─→ Want ─→ Constrain ─→ Diagnose ─→ Execute ─→ Predict ─→ Act ─→ Learn
Situation Commitment Principle  Obstacle  Protocol   Dynamic   Move   Lesson
                    (+ Person, Thing, Quote: the world)   (+ Event: what was said and happened)
                    (+ Fact: knowledge with no other role)
```

### Design rules

1. **Typed by role, not by topic.** A node's type says what Jarvis does with it.
2. **One type for every want.** Life areas, projects, routines, steps and curiosities are all `Commitment`,
   distinguished by `scale`, and linked by `SERVES`.
3. **Specs live on the thing.** Measurements, menus and card rules are properties of the `Thing` they describe.
4. **Capture first.** What kb says is logged as an `Event` before anything is derived. Every derived node points
   `FROM` its evidence.
5. **One required life area.** Every content node links `IN_AREA` to exactly one standard Commitment. None means
   inbox.
6. **Closed vocabularies.** 13 node types, 13 edges, enumerated statuses, slots and roles. Properties hold scalars
   or lists of scalars only (Neo4j can't store maps): structured detail is flat `spec_*` properties or child nodes. The rules live in
   `:Schema` nodes; reads go through `:Query` templates; a check script enforces the rules.
7. **Hard to file wrong.** Each type has a one-line test (§5). When unsure, leave the item in the inbox and ask.

## 2. Common properties

Every node (except `Schema` and `Query`) has:

| Property | Type | Notes |
|---|---|---|
| `id` | string (uuid) | unique per label |
| `title` | string ≤ 100 | the display text: a principle's statement, a lesson's insight, an event's text |
| `body` | string | optional detail |
| `visibility` | normal / private / vault | default normal; see §7.3 |
| `source` | user / jarvis / import | who created it |
| `created_at`, `updated_at` | datetime | always set |
| `archived_at` | datetime | set on archive or supersede |

**Secrets are never stored** (passwords, patterns, PINs, OTPs, card or account numbers). A message carrying one is
captured as `Event{title: '[secret withheld]'}` and nothing is derived from it.

**Active filters.** Every template applies one of two, on every node it returns, including neighbours (§7.3):
- **operational** (kb's own loops: today, missed, check-in, slipping, speak-or-hold, criticals, deadlines, probes):
  `n.archived_at IS NULL AND n.visibility IN ['normal', 'private']`
- **recall** (search, people, history, graph inspection, suggestions from free time):
  `n.archived_at IS NULL AND n.visibility = 'normal'`

## 3. Node types

### 3.1 Situation (sense)
Live working memory. **Exactly seven singleton nodes**, one per slot, updated in place. They carry the common
properties too, including `visibility`.

| Property | Values |
|---|---|
| `slot` | activity / location / energy / day_mode / window / focus / company |
| `value` | from the slot vocabulary below |
| `note` | free text ("lying in bed, on a call with a friend") |
| `updated_at`, `expires_at` | expiry is mandatory once the slot has a value |
| `protocol_id`, `commitment_id`, `step` | `focus` slot only: where kb is in a Protocol |

| Slot | Vocabulary | Default expiry |
|---|---|---|
| activity | sleeping, in_bed, working, cooking, dishwashing, chores, eating, commuting, exercising, out, free, other | 60 min |
| location | home, office, commuting, out | 90 min |
| energy | fresh, ok, tired, exhausted, stressed, unwell | 3 h |
| day_mode | office_day, wfh_day, weekend, holiday, sick_day | end of day |
| window | free, busy | the stated end ("25 min before the cab") |
| focus | the Protocol being carried out (`value` = its title), with `step` = index into `steps` | 30 min |
| company | alone, with_people, on_call | 60 min |

**Expire into the log.** Before overwriting a slot, the old value is written as `Event{type:'observation'}` with
`slot`, `value`, `at`, `ended_at` (now, or its expiry if that came first) and `expires_at`, plus `protocol_id`,
`commitment_id` and `step` from `focus`. For `focus`, `ended_at - at` is how long a step took. Patterns learn from
that history. An expired slot counts as unknown. An idle slot (`value` null) has no expiry.

**`company` is who kb is with, not what he's doing.** It's independent of `activity`: kb can be `in_bed`, `eating`
or `commuting` while `on_call` or `with_people`. Keep it to the three values; specifics ("with his brother", "on a
call with a friend") go in `note`. A call is never an `activity`.

### 3.2 Commitment (want)
Anything kb, or Jarvis on kb's behalf, wants to be true.

| Property | Values / meaning |
|---|---|
| `scale` | standard / outcome / habit / action / appointment / curiosity |
| `status` | forming / active / waiting / done / dropped / declined / lapsed |
| `essential` | bool: part of a basic day (breakfast, hydration, hygiene) |
| `criticality` | 0–3 (3 = confirm until done) |
| `due_at`, `due_kind` | datetime; hard / soft / none |
| `lead_days` | for hard deadlines: when active help starts |
| `rrule`, `next_due_at` | habits: the recurrence as RFC 5545 text (`FREQ=MONTHLY;BYMONTHDAY=27`); `next_due_at` is materialised by the writer from a date helper, never computed by the model |
| `cadence`, `days`, `window_start`, `window_end`, `target_per_period` | habits; `days` is a derived weekly shortcut (ISO 1–7); windows are local times |
| `anchor`, `offset_min` | habits timed from kb's day, not the clock: wake / leave_home / arrive_office / return_home / sleep |
| `starts_at`, `ends_at` | appointments: fixed blocks kb attends |
| `progress`, `progress_target`, `progress_unit` | outcomes with countable progress ("112 of 250") |
| `qty` | buy actions |
| `category` | slash path (`health/exercise/gym`), shared with Thing and Principle `scope_category` |
| `nudge_rule` | RRULE for repeat-until-done reminders on any scale; `next_nudge_at` follows from it |
| `probe_every_days`, `last_probed_at` | waiting items: how often to ask "anything new?" |
| `done_criteria` | when it counts as done |
| `waiting_on`, `wake_at` | a milestone or condition; quiet until `wake_at` |
| `declined_reason`, `declined_at` | when kb doesn't want Jarvis's help on it |
| `done_at` | set on done / dropped / lapsed |
| `key` | external id (ticket number) |
| `last_used_at` | curiosities: when kb last talked about it or something serving it changed; set by the writer, drives dormancy (§7.1) |
| `next_nudge_at`, `last_nudged_at`, `nudge_count`, `snooze_until` | nudge state (a cache; `Move`s are the record) |
| `recent_runs` | derived cache of the last 14 attempts (`"2026-11-26|done"`), rebuilt from Events |
| `standard`, `charter`, `trust`, `review_every_days`, `last_reviewed_at`, `slug`, `default_visibility` | **standards only**: what good looks like, what belongs here, Jarvis's autonomy (0–1), review cadence, the visibility new items in this area start with |

**Scales:**

| Scale | Is | Usually has | Example |
|---|---|---|---|
| standard | an ongoing "keep this good", no end; **the life areas** | `standard`, `charter`, `trust` | "Home runs smoothly"; "Kitchen usable every night" |
| outcome | has a done state | `done_criteria` or `due_at`; actions serve it | "PROJ-4410 delivered"; "NeetCode 250 all green" |
| habit | repeats | `cadence`, `days`, window | "Wash dishes nightly"; "Morning ball routine" |
| action | one step | maybe `due_at` | "Buy a 1-step stool"; "Measure the sink drain" |
| appointment | a fixed-time block kb attends | `starts_at`, `ends_at` | "Cab 16:00"; "Release 30 Nov"; "UAT Thu–Fri" |
| curiosity | something to explore, no obligation | nothing time-bound | "Graph & ontology"; "MCP and ACP" |

**Standard or curiosity?** The most common mix-up. Test: *if kb ignored this for a month, would some standard in
his life slip?* Yes: `standard` (a responsibility). No: `curiosity` (an interest). "Keep the kitchen usable" slips;
"MCP and ACP" doesn't.

`forming` = wanted, not yet planned (a habit with no schedule yet). `declined` = kb doesn't want Jarvis's help;
`dropped` = kb gave it up; `lapsed` = a hard deadline passed undone.

Templates expose Commitment through three entry points with only the parameters each needs: action / outcome /
curiosity, habit, appointment. The graph keeps one label.

**Hierarchy:** `action → outcome → standard`, or `habit → standard`. Top-level standards have no parent;
sub-standards `SERVES` one top-level standard (at most 2 levels).

### 3.3 Principle (constrain)
What "good" means and what is off limits. `kind`: value / boundary / preference; `strength`: 0–1;
`scope_category`: a category path the Principle applies to as a whole ("reusable over disposable" → `home/cleaning`).
A match is exact or a child path (`gym` never matches `gymnastics`).

### 3.4 Obstacle (diagnose)
Something in the way of a Commitment. `status`: open / eased / resolved; `severity`: 0–3; `resolved_at`. A purchase
or action that RESOLVES it being done doesn't resolve it automatically: Jarvis asks once whether the hurdle is eased
or gone.

### 3.5 Protocol (execute)
A reusable how-to. `status`: idea / trying / working / retired; `version`; `steps` (list of atomic, hand-by-hand
steps).

### 3.6 Dynamic (predict)
A when → then rule about kb (`scope: self`) or kb's world (`scope: world`).

| Property | Meaning |
|---|---|
| `when`, `then` | human text |
| `when_slots` | list of `slot=value` from the Situation vocabulary (`["activity=in_bed"]`) |
| `when_after`, `when_before` | local times; `when_after > when_before` means the window crosses midnight |
| `rrule` | world rules on a calendar ("release every Monday") |
| `status` | hypothesis / active / retired |
| `confidence`, `confirmed` | 0–1; true if kb confirmed it |

**Evidence bar:** a self Dynamic becomes `active` only with ≥ 3 `FROM` links (Events, Moves, Lessons) or
`confirmed = true`. A world Dynamic kb states directly ("book the cab by 2 PM") is active at once, `FROM` that
Event. Disproved means `retired`, never deleted.

### 3.7 Move (act)
A decision Jarvis made. **Logged when Jarvis spoke unprompted, deliberately held back a suggestion that had
qualified, or chose an item to raise in a prompted brief or check-in** (`origin: prompted`). Never for idle checks.
A spoken Move sets the Commitment's `last_nudged_at`, which drives the check-in cooldown; a `hold` doesn't.

| Property | Values |
|---|---|
| `action` | remind / coach-toward / check-in / encourage / seek-context / rescue / guide / connect-people / just-talk / hold |
| `origin` | prompted / noticed |
| `reason` | why, in one line |
| `snapshot_slots` | the Situation at the time, as `slot=value` list |
| `outcome` | acted / snoozed / ignored / dismissed / pending / unknown (migrated) |
| `at` | datetime |
| `due_at` | a planned step or an open question: when to act or ask. A pending `seek-context` Move with `due_at` is the question queue |

### 3.8 Lesson (learn)
A dated episode kb lived through, and what it taught: `happened_at` or `when_text` + `when_certainty`, `feeling`,
`context_slots` (the Situation it applies to, same vocabulary as `when_slots`).

### 3.9 Fact (fallback knowledge)
A statement that is true and useful, but isn't a Principle, a Dynamic, or a stable property of a Person or Thing.
`confidence`: 0–1.

### 3.10 Event (capture log)
What kb said or what happened.

| Property | Values |
|---|---|
| `type` | said / happened / observation / transition / done / partial / skipped / missed / unsure / decline |
| `title` | the words or a faithful summary |
| `at` | when recorded |
| `when_text`, `when_certainty`, `when_from`, `when_to` | for things that happened earlier |
| `key` | attempts only: `<commitment id>|<date>` or `<commitment id>|<date>|<run>` for habits that run more than once a day (unique, idempotent). Reads match the day by prefix |
| `slot`, `value`, `ended_at`, `expires_at`, `protocol_id`, `commitment_id`, `step` | expired observations |
| `value` | transitions: the anchor (wake / leave_home / arrive_office / return_home / sleep) |
| `tags` | `happened` episodes: a closed health vocabulary in a Schema node (digestion, sleep, low_mood, …) |
| `feeling`, `intensity` | optional |

Attempts (`done`, `partial`, `skipped`, `missed`, `unsure`) are recorded **only when kb says so**. `partial` and
`unsure` count as half in scoring; `unsure` is asked about once.

### 3.11 Person, Thing, Quote (the world)
- **Person:** `{id:'me'}` holds kb's profile (name, pronouns, timezone, language, trust_phase). Others: `relation`,
  `aliases`, stable identity properties (birth date, family, where they live).
- **Thing:** `kind` (item / place / tool / card / device / source), `owned`, `model`, `canonical_url` (tracking
  stripped), `category`, `tags`, and flat `spec_*` scalars (`spec_width_cm`, `spec_battery_h`). Repeating
  structured rows are child nodes: a menu line is a Quote at the counter; a card benefit rule is a Fact `ABOUT` the
  card. A `source` (article, video, tool page) has `url`, `author`, `read_status` (unread / reading / read).
  Containment uses `PART_OF`.
- **Quote:** `price`, `currency`, `qty`, `unit`, `unit_price`, `base_unit` (100g / 100ml / 1pc), `at`,
  `available`, `offers`, `url`, `bought`, `size_note`, `quality` (1–5). An outage ("not available today") is a
  Quote with `available: false` and no price.

### 3.12 System nodes
`Schema` (one per type, scale, kind, slot and role: `definition`, `test`, `examples`), `Query` (named templates),
`JarvisConfig`, `Migration`.

## 4. Edges (closed set of 13)

| Edge | From → To | Cardinality | Meaning |
|---|---|---|---|
| `SERVES` | Commitment → Commitment | 0..1 | moves that want forward (the most specific one) |
| `IN_AREA` | content node → standard Commitment | exactly 1 (0 = inbox; top-level standards have none) | the life area: scoping and the phone's cache unit |
| `BLOCKS` | Obstacle → Commitment | 1..n | in the way of |
| `RESOLVES` | Protocol / Commitment → Obstacle | 0..n | removes or eases |
| `GUIDES` | Protocol → Commitment | 0..n | how to carry it out |
| `DEPENDS_ON` | Commitment → Commitment | 0..n | if the target slips, this breaks |
| `GOVERNS` | Principle / Dynamic → Commitment / Thing | 0..n | applies here |
| `USES {role}` | Protocol / Commitment / Quote / Transaction → Thing | 0..n | role: tool, item, place, source |
| `PART_OF` | Thing → Thing | 0..1 | physical containment |
| `INVOLVES {role}` | any → Person | 0..n | role: about, holder, waiting_on, with |
| `FROM` | derived node → Event / Move / Lesson | 1..n for derived nodes | provenance and evidence |
| `ABOUT {stance}` | Event / Move / Fact / Lesson → any; Principle → Principle | 0..n | what it concerns; from a Principle, kb's stance (agree / disagree / partly) on someone else's view |
| `SUPERSEDES` | node → older node of the same type | 0..1 | newer version; the old one is archived |

**`INVOLVES` roles:** `about` = it concerns this person; `holder` = this person holds the view (a Principle with no
holder is kb's own); `waiting_on` = they're the blocker; `with` = took part.

**Waiting rule:** `waiting_on` (text) names the milestone; add `INVOLVES{waiting_on}` only when a person blocks it.

## 5. Filing procedure

**Capture (always, same turn):** write an `Event{type:'said'}` with kb's words. If kb marks it private, set
`visibility` now. If the split (step 0) produces ideas of different visibility, such as a normal favour and private
advice in one message, write **one Event per visibility** and point each derived node at its own, so the normal part
stays findable. Any write that creates, edits or mentions a stricter node tightens that turn's Event to match.

**Step 0: split** the message into single ideas. "The bin is full, I want to empty it daily, but tying bags and
changing clothes are hurdles" → one habit + two obstacles.

**Step 1: what role does each idea play?** Take the first row whose test fits:

| Test | Type |
|---|---|
| it contains a secret (password, pattern, PIN, OTP, card or account number) | **nothing**: Event with `[secret withheld]` |
| kb wants something to be true, or to explore it | **Commitment** (choose scale by §3.2) |
| it gets in the way of a want | **Obstacle** |
| a reusable how-to: steps or a method, no commitment ("first clear the slab…") | **Protocol** |
| it says what's good, what's off limits, or how kb likes things | **Principle** |
| a general when → then that predicts behaviour or outcomes (self: needs evidence; world: stated rule) | **Dynamic** |
| a dated episode kb lived, with something learned | **Lesson** (split any how-to into a Protocol `FROM` it) |
| a stable detail of a person or object (relation, size, measurements, menu, card rule) | **property** on the Person / Thing |
| a current state (in bed, tired, free for 25 min) | **Situation** slot update |
| true and useful, none of the above | **Fact** |
| chat, a passing remark | Event only |

Tie-breakers:
- Steps without a commitment → Protocol, not Commitment.
- One good experience → Lesson, never a Dynamic.
- A changing detail that needs history → Fact, not a property.
- A world rule kb must act on ("book the drop by 2 PM") → a world Dynamic **and** a habit it `GOVERNS`.
- A fixed-time block kb attends → appointment, never an action with `due_at`.
- Standard or curiosity → would a standard slip if kb ignored it for a month? Yes: standard. No: curiosity (§3.2).

**Step 2: area.** Link `IN_AREA` to the most specific standard whose `charter` fits. The new node takes the area's
`default_visibility` unless kb says otherwise, and tightens its source Event to match. Unsure → leave it in the
inbox and ask kb in the next batch.

**Step 3: link.**
- `SERVES` the most specific Commitment it moves forward.
- `BLOCKS` / `RESOLVES` / `GUIDES` / `GOVERNS` / `USES` / `INVOLVES{role}` / `ABOUT` as they apply.
- Always `FROM` the Event.

**Dedupe:** search the same area for a similar title first. Update instead of creating, or supersede (§7.2).

## 6. Starting standards (life areas)

| Top-level standard | Sub-standards | Charter, in short |
|---|---|---|
| Work goes well | Office | tickets, releases, timesheets, commute, office food |
| Health is looked after | Food & digestion; Body & posture | eating, sleep, exercise, symptoms, hygiene |
| Home runs smoothly | Kitchen; Supplies; Clothes & laundry; Safety | chores, shopping and restocking, devices, family members' setups |
| Relationships are cared for | Family; Friends; Marriage | people and how kb handles them |
| Money is under control | Cards & bills | accounts, bills, subscriptions, card rules (ledger: phase 2) |
| Learning keeps moving | | skills kb has committed to (DSA, git); curiosities live here |
| Self: habits and mind | | focus, procrastination, mindset, decision-making |
| Jarvis improves | | design notes, schema, Android client |

Each starts with `trust` 0.3–0.4 (carried over from the Sphere trust values) and `review_every_days` 7. Marriage
and Family start with `default_visibility: private`; the rest `normal`.

**Splitting and renaming** (Schema node `area-rules`): split a sub-standard out when it has ≥ 15 active items or a
distinct charter; rename only by editing `title`, never `slug`.

## 7. Rules

### 7.1 Lifecycle
- Done and dropped items stay visible until the weekly review, then get `archived_at`.
- **Archiving a standard** requires moving or archiving everything `IN_AREA` it, in the same operation (no derived
  cascade). The check script asserts no active node points at an archived standard.
- **Finished outcomes cascade.** At the weekly review, an outcome that is `done` or `dropped` is archived together
  with the actions that `SERVES` it, in one operation. Protocols, Principles, Facts and Lessons linked to it are not
  archived: they keep their `IN_AREA`. Jarvis asks once whether any of them should be retired. Nothing active may
  `SERVES` an archived outcome (check 20).
- **Soft cap.** More than 15 active or waiting outcomes is reported at the weekly review, not blocked (check 17).
  The point is to prompt "which of these are real?".
- **Curiosity dormancy.** An active curiosity with no `last_used_at` activity for 90 days is offered back to kb once:
  "still interested?" Yes resets `last_used_at`; no archives it (check 18).
- `lapsed` is set by the brief or check when a hard `due_at` passes with status still active. Only actions and
  outcomes lapse; a recurring habit with a hard daily cutoff records `missed` for that day instead.

### 7.2 Update vs supersede
- **Update in place:** status changes, typos, small additions that don't contradict.
- **New node + `SUPERSEDES` + archive the old:** a Protocol changes approach, a Principle shifts, a Dynamic is
  revised, or a Fact changes and the earlier state matters. Creating the edge sets `archived_at` on the old node in
  the same write.

### 7.3 Privacy
Three tiers, each with its own job:

| Tier | In kb's own brief, today, check-in, criticals | In search, recall, graph inspection, free-time suggestions | Guard |
|---|---|---|---|
| `normal` | yes | yes | none |
| `private` | **yes** | only on an explicit ask, or by asking about that person or item directly | when kb isn't alone (`location` is office or out, or `company` is with_people or on_call), a proactive nudge says "a private Family item" instead of the title |
| `vault` | no | no | only on an explicit ask (R31); never in dedupe |

- `visibility` on every node.
- The strictest visibility of anything derived from an Event is copied onto that Event, and onto a Person or Thing
  that only private nodes use.
- Every template and fulltext search applies the operational or recall filter (§2), on every node it returns,
  including neighbours.
- Moving a node into an area with a stricter `default_visibility` tightens the node and its source Events.
- The dedupe search includes private nodes (so they aren't stored twice) but never vault ones.
- Vault content is still visible to kb on explicit request (everything Jarvis believes is visible and deletable).

### 7.4 Retention
- Events and Moves are kept: they are evidence and the record of why Jarvis acted.
- Expired observations are kept.
- Volume estimate: ~30 Events + ~10 Moves a day ≈ 15k a year, inside AuraDB Free (200k nodes).
- Revisit if raw `said` text grows large: a later rule could trim old text and keep the links.

### 7.5 Saying no
- "Stop X": set `status: declined` with `declined_reason` and `declined_at`, write `Event{type:'decline'}` `ABOUT`
  it, and a boundary Principle `GOVERNS` it.
- The same write cancels what was already scheduled: pending Moves about the item become `dismissed`, and its
  `next_nudge_at` and `nudge_rule` are cleared.
- Suggestion templates skip declined items and governing boundaries unless a newer Event gives a new reason.
- A boundary's reach is set **only** by `GOVERNS` and `scope_category`, never by the area it's filed in. Declining
  the gym (`health/exercise/gym`) doesn't silence posture coaching in the same area. For a genuinely area-wide ban,
  the boundary `GOVERNS` the area's standard.

### 7.6 Active help on deadlines
- A new Commitment with a hard `due_at` gets, in the same write, `next_nudge_at` set to the first step that can
  still change the outcome, plus a `Move` describing that step.
- The brief and check-in first look for active hard items whose `next_nudge_at` is missing or already past, and
  plan a step for each.

### 7.7 Dates come from code
Cypher can't evaluate RRULEs and the model is unreliable at calendar arithmetic. `next_due_at` and `next_nudge_at`
are computed by a small date helper in the MCP server (`next_occurrence(rrule, after, tz)`). Until it exists, rules
stay within `FREQ=DAILY`, `FREQ=WEEKLY;BYDAY=…` and `FREQ=MONTHLY;BYMONTHDAY=…`.

## 8. Indexes and constraints

```cypher
// uniqueness
CREATE CONSTRAINT FOR (n:Commitment) REQUIRE n.id IS UNIQUE;   // repeat for every label
CREATE CONSTRAINT FOR (n:Situation) REQUIRE n.slot IS UNIQUE;
CREATE CONSTRAINT FOR (n:Event) REQUIRE n.key IS UNIQUE;        // attempts; nodes without key are ignored
CREATE CONSTRAINT FOR (n:Commitment) REQUIRE n.slug IS UNIQUE;  // standards only carry slug
// range
CREATE INDEX FOR (n:Commitment) ON (n.status, n.scale);
CREATE INDEX FOR (n:Commitment) ON (n.due_at);
CREATE INDEX FOR (n:Commitment) ON (n.next_nudge_at);
CREATE INDEX FOR (n:Commitment) ON (n.next_due_at);
CREATE INDEX FOR (n:Commitment) ON (n.starts_at);
CREATE INDEX FOR (n:Quote) ON (n.at);
CREATE INDEX FOR (n:Event) ON (n.at);
CREATE INDEX FOR (n:Event) ON (n.type);
CREATE INDEX FOR (n:Move) ON (n.at);
CREATE INDEX FOR (n:Dynamic) ON (n.status, n.scope);
// fulltext across content
CREATE FULLTEXT INDEX content_text FOR
  (n:Commitment|Principle|Obstacle|Protocol|Dynamic|Lesson|Fact|Event|Person|Thing) ON EACH [n.title, n.body];
// a Dynamic's title is "when → then", so its condition and consequence are both searchable
```

## 9. Query templates

All templates, including the core eight below, are in [02-queries.md](02-queries.md), so there's one copy to
maintain. Every template receives these parameters from the caller, computed in kb's timezone: `$now` (datetime with
zone), `$today` (date), `$local_time` (localtime).

| Template | Answers | Filter |
|---|---|---|
| R01 | J1: current situation | operational |
| R02 | CQ2: today, essentials first (appointments tier 0; anchored windows; partial attempts stay listed) | operational |
| R03 | CQ3: what did I miss, and what does it break (includes recorded misses and today's lapses) | operational |
| R04 | CQ4: which few to check in on (cooldown from `last_nudged_at`) | operational |
| R05 | J2: what is slipping without anyone saying so | operational |
| R06 | J3: speak or hold (Dynamics with midnight wrap, boundaries by GOVERNS or category, active appointments) | operational |
| R07 | J4: what helped or backfired in a similar situation | recall |
| R08 | CQ12–13: blockers and fixes for a Commitment | operational |

## 10. Check script

Each assertion must return **0 rows** (or the stated count) before switching the skill over.

```cypher
// 1. at most one IN_AREA, and it points at a standard
MATCH (n)-[r:IN_AREA]->() WITH n, count(r) AS k WHERE k > 1 RETURN n.id;
MATCH (n)-[:IN_AREA]->(a) WHERE NOT (a:Commitment AND a.scale = 'standard') RETURN n.id;

// 2. inbox count (report, not fail): content with no area, excluding top-level standards
MATCH (n) WHERE (n:Commitment OR n:Principle OR n:Obstacle OR n:Protocol OR n:Dynamic OR n:Lesson OR n:Fact)
  AND NOT (n)-[:IN_AREA]->()
  AND NOT (n:Commitment AND n.scale = 'standard' AND NOT (n)-[:SERVES]->())
RETURN count(n) AS inbox;

// 3. IN_AREA agrees with the SERVES chain
MATCH (c:Commitment)-[:IN_AREA]->(a)
WHERE c.scale <> 'standard'
  AND EXISTS { (c)-[:SERVES*1..4]->(:Commitment {scale: 'standard'}) }
  AND NOT EXISTS { (c)-[:SERVES*1..4]->(a) }
RETURN c.id;

// 4. no SERVES cycles; standards at most 2 levels
MATCH (c:Commitment)-[:SERVES*1..10]->(c) RETURN c.id;
MATCH (s:Commitment {scale: 'standard'})-[:SERVES*2..]->(:Commitment) RETURN s.id;

// 5. superseded nodes are archived
MATCH ()-[:SUPERSEDES]->(old) WHERE old.archived_at IS NULL RETURN old.id;

// 6. active self Dynamics meet the evidence bar
MATCH (d:Dynamic {scope: 'self', status: 'active'})
WHERE NOT coalesce(d.confirmed, false) AND COUNT { (d)-[:FROM]->() } < 3 RETURN d.id;

// 7. every derived node has provenance
MATCH (n) WHERE (n:Principle OR n:Obstacle OR n:Protocol OR n:Dynamic OR n:Lesson OR n:Fact)
  AND NOT (n)-[:FROM]->() RETURN n.id;

// 8. no Event less private than what was derived from it
WITH {normal: 0, private: 1, vault: 2} AS rank
MATCH (n)-[:FROM]->(e:Event)
WHERE rank[coalesce(n.visibility, 'normal')] > rank[coalesce(e.visibility, 'normal')]
RETURN n.id, e.id;

// 9. exactly seven Situation slots; every slot with a value has an expiry (expect 7 rows; idle slots have null value)
MATCH (s:Situation) RETURN s.slot, s.value, s.expires_at;
MATCH (s:Situation) WHERE s.value IS NOT NULL AND s.expires_at IS NULL RETURN s.slot;

// 10. Moves are complete
MATCH (m:Move) WHERE m.action IS NULL OR m.reason IS NULL OR m.origin IS NULL OR m.outcome IS NULL RETURN m.id;

// 11. no active node in an archived area
MATCH (n)-[:IN_AREA]->(a) WHERE n.archived_at IS NULL AND a.archived_at IS NOT NULL RETURN n.id;

// 12. shape rules
MATCH (c:Commitment {scale: 'habit'}) WHERE c.status = 'active' AND c.next_due_at IS NULL
  AND (c.days IS NULL OR size(c.days) = 0) RETURN c.id;
MATCH (c:Commitment {scale: 'appointment'}) WHERE c.starts_at IS NULL RETURN c.id;
MATCH (c:Commitment {due_kind: 'hard'}) WHERE c.due_at IS NULL RETURN c.id;
MATCH (c:Commitment {status: 'declined'}) WHERE c.declined_at IS NULL RETURN c.id;
MATCH (s:Commitment {scale: 'standard'}) WHERE s.charter IS NULL OR s.slug IS NULL RETURN s.id;

// 13. no map-shaped spec property (M1)
MATCH (n) WHERE n.specs IS NOT NULL RETURN n.id;

// 14. no two people share a name or alias (M15)
MATCH (a:Person), (b:Person) WHERE elementId(a) < elementId(b)
  AND any(x IN [a.title] + coalesce(a.aliases, []) WHERE toLower(x) IN [y IN [b.title] + coalesce(b.aliases, []) | toLower(y)])
RETURN a.id, b.id;

// 15. no secret-shaped text in title or body (M14)
MATCH (n) WHERE any(v IN [n.title, n.body] WHERE v IS NOT NULL
  AND (toLower(v) CONTAINS 'password' OR v =~ '.*\\d{12,}.*'))
RETURN n.id;

// 16. every :Query template runs on the sample parameters (run by the harness, not Cypher)

// 17. REPORT, not fail: active or waiting outcomes (soft cap 15, §7.1)
MATCH (c:Commitment {scale: 'outcome'}) WHERE c.status IN ['active', 'waiting'] AND c.archived_at IS NULL
RETURN count(c) AS active_outcomes;

// 18. REPORT, not fail: dormant curiosities, 90 days without use (§7.1)
MATCH (c:Commitment {scale: 'curiosity', status: 'active'})
WHERE c.archived_at IS NULL AND coalesce(c.last_used_at, c.created_at) < datetime() - duration('P90D')
RETURN c.id;

// 19. REPORT, not fail: done or dropped outcomes overdue for archiving (14 days, §7.1)
MATCH (c:Commitment {scale: 'outcome'})
WHERE c.status IN ['done', 'dropped'] AND c.archived_at IS NULL AND c.done_at < datetime() - duration('P14D')
RETURN c.id;

// 20. nothing active serves an archived outcome
MATCH (a:Commitment)-[:SERVES]->(o:Commitment {scale: 'outcome'})
WHERE a.archived_at IS NULL AND o.archived_at IS NOT NULL RETURN a.id;
```

## 11. Open items

- **Ledger** (accounts, transactions, EMI schedules): phase 2, as a `Transaction` label (W33, R28 in [02-queries.md](02-queries.md)).
- **Date helper** in the MCP server (§7.7): needed before monthly and yearly rules go beyond the three simple shapes.
- **Habits that run several times a day** may later want `runs_per_day`, so "done" means that many runs; today a
  run-keyed habit counts as done after its first run.
- **Who updates Situation:** cues in kb's messages now; phone signals later (calendar, location, app state).
- **The check-in score in §9.4** is a starting point; tune it from Move outcomes.
- **Retention of raw `said` text:** revisit once volume is known.
- **Parallel Protocol steps** (a soak running while washing) aren't represented by the single `focus` step. Accepted
  for now.
- **Executable regression suite:** the six scenarios in [../usecases](../usecases/00-index.md), run against a
  disposable Neo4j with the check script after each, before migrating the live graph.
