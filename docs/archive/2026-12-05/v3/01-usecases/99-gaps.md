# 99. Gaps found by the dry runs

Tracing the six scenarios by hand against the templates turned up 25 gaps that `EXPLAIN` can't see: logic, privacy
and lifecycle problems. None needs a new node type or relationship. They're ranked by what would hurt kb most;
**decision** marks the ones that are kb's call.

**Status, 2026-11-27: 23 of the 25 are fixed** in [02-queries.md](../../schema/02-queries.md) and
[01-model.md](../../schema/01-model.md), and every changed template compiles on AuraDB (`EXPLAIN`). The other two:
- **G8:** accepted as is
- **G15:** phase 2

The scenario traces above still show the behaviour *before* the fixes, which is what they found.

## High

| Gap | Found in | Problem | Proposed fix |
|---|---|---|---|
| **G23** | [06](06-saying-no-and-corrections.md) step 10 | Private items, including everything in private-by-default Family and Marriage, are hidden from kb's own brief, today, criticals and check-ins. A critical family task is never reminded | **Decision.** Split the active filter in two. **Operational** reads (R02–R06, R36, R37, R41, the composite commands) use `visibility IN ['normal', 'private']`; the speaking layer redacts private titles to "a private Family item" when the device is in a shared setting. **Recall and search** reads (R09–R33) stay `normal` only. Vault is never surfaced unless asked for |
| **G19** | [05](05-people-and-views.md) step 7 | R26b returns the other person's views with no visibility filter, so private marriage advice surfaces in a normal turn | `WHERE theirs.archived_at IS NULL AND theirs.visibility = 'normal'` |
| **G20** | [06](06-saying-no-and-corrections.md) step 2 | Declining doesn't cancel a scheduled reminder, so kb is reminded about the gym he just dropped | In W20: `OPTIONAL MATCH (m:Move {outcome: 'pending'})-[:ABOUT]->(c) SET m.outcome = 'dismissed'` and `SET c.next_nudge_at = null, c.nudge_rule = null` |
| **G5** | [01](01-day-went-sideways.md) step 6 | §3.7 logs Moves only for unprompted speech or holds, so check-in questions leave no Move, the cooldown never starts, and kb gets the same three questions every time | §3.7: also log a Move (`origin: 'prompted'`) for every item Jarvis *chooses* to raise in a prompted check-in or brief. Still nothing for idle ticks |
| **G10** | [03](03-critical-ticket.md) step 6 | Nothing resolves an Obstacle. A done action that RESOLVES it leaves it open, so a gone blocker keeps showing in R12 and R13 and inflates R04 | New **W34 obstacle status** (`SET o.status = $status`, `open / eased / resolved`). After W18 `done` on anything that RESOLVES an Obstacle, Jarvis asks "is the blocker gone?" and runs W34 |

## Medium

| Gap | Found in | Problem | Proposed fix |
|---|---|---|---|
| **G3** | [01](01-day-went-sideways.md) step 1 | "What did I miss" skips habits with a recorded `missed` or `skipped` attempt today | Add a branch to R03: an active habit due today with an Event under today's key whose `type IN ['missed', 'skipped']` |
| **G1** | [01](01-day-went-sideways.md) step 1 | A transition reported late ("woke around 10:30") is anchored at the time it was recorded | R02: `max(coalesce(tr.when_from, tr.at))`, filtered on `date(coalesce(tr.when_from, tr.at)) = $today` |
| **G2** | [01](01-day-went-sideways.md) step 1 | A `partial` attempt hides the habit from today and slipping for the rest of the day | In R02 and R05, a habit is done only if today's Event has `type IN ['done', 'skipped', 'missed']`; with `partial`, it stays listed as "partly done" |
| **G24** | [06](06-saying-no-and-corrections.md) step 3 | R06 holds anything in the same area as any boundary, so declining the gym silences all Body & posture coaching | Drop R06's "boundary in the item's area" clause. Boundaries match by GOVERNS or by `scope_category` only, and W20 always sets `scope_category` (the item's category, or its title when it has none) |
| **G25** | [06](06-saying-no-and-corrections.md) step 10 | Editing a private node (W27, W19, W18) doesn't tighten that turn's capture Event, so the details stay in a normal Event | Add the same Event-tightening `FOREACH` as the create templates to W18, W19 and W27, keyed on the `$event_id` they already take |
| **G11** | [03](03-critical-ticket.md) step 7 | A lapsed critical item drops out of "criticals" exactly when it needs attention | R37: `c.status IN ['active', 'waiting'] OR (c.status = 'lapsed' AND c.done_at > $now - duration({days: 7}))` |
| **G17** | [05](05-people-and-views.md) step 3 | The brain filter only reads Principles held by the person; their methods (Protocols) and situations (Facts about them) are invisible | R26b: also collect `Protocol` with INVOLVES{holder} → person, and `Fact` ABOUT person, all visibility-filtered |
| **G18** | [05](05-people-and-views.md) step 6 | One capture Event mixing normal and private ideas becomes private as a whole, hiding the normal part from date recall | Filing rule: when the split produces ideas with different visibilities, write one W01 per visibility class and give each derived node its matching Event |

## Low

| Gap | Found in | Problem | Proposed fix |
|---|---|---|---|
| **G13** | [04](04-shopping-and-money.md) step 1 | R23 and R20 take rules only from GOVERNS edges; category-scoped preferences need a separate R22 | Add to both: `OPTIONAL MATCH (cp:Principle) WHERE cp.scope_category IS NOT NULL AND (item.category = cp.scope_category OR item.category STARTS WITH cp.scope_category + '/')` |
| **G14** | [04](04-shopping-and-money.md) step 5 | W27 can change `scale`, skipping the shape rules (action → habit) | Strip `scale` in W27's `removeKeys`; convert with W03b (new habit) + W08 (supersede) |
| **G7** | [02](02-bed-trap-to-clean-kitchen.md) | Focus step durations are archived but never read | New **R42 step timings**: `MATCH (e:Event {type: 'observation', slot: 'focus', protocol_id: $pid}) RETURN e.step, avg(duration.inSeconds(e.at, e.ended_at).seconds) AS avg_s, count(*) ORDER BY avg_s DESC` |
| **G6** | [02](02-bed-trap-to-clean-kitchen.md) step 2 | `activity` holds one value, so "in bed **and** on a call" loses one, and a Dynamic can't match `on_call` | **Fixed:** a 7th slot `company` (alone / with_people / on_call), so the bed-trap Dynamic can say `['activity=in_bed', 'company=on_call']` |
| **G9** | [03](03-critical-ticket.md) step 2 | W03 has no `resolves_ids` | Add the same `CALL (c) { UNWIND $resolves_ids … CREATE (c)-[:RESOLVES]->(o) }` as W17 |
| **G16** | [05](05-people-and-views.md) step 2 | W06 has no `people`, so a Protocol held by someone needs W28 | Add the `people` subquery from W03 |
| **G12** | [03](03-critical-ticket.md) step 8 | Re-setting `waiting` clears `probe_every_days` unless passed again | W19: `coalesce($probe_every_days, c.probe_every_days)` while the status stays `waiting` |
| **G21** | [06](06-saying-no-and-corrections.md) step 5 | "Beliefs" leaves out kb's own forming wants, so deleting "wants to be healthier" needs a second search | R32b gets a second section: `forming` Commitments, labelled "wants I've noted" |
| **G22** | [06](06-saying-no-and-corrections.md) step 5 | Retracting a Commitment doesn't offer its SERVES children | W26 returns `[(ch:Commitment)-[:SERVES]->(n) WHERE ch.archived_at IS NULL \| ch.title]` so Jarvis can ask before archiving them |
| **G4** | [01](01-day-went-sideways.md) step 6 | R04 ties are unordered | `ORDER BY score DESC, c.due_at, c.essential DESC, c.title` |
| **G8** | [02](02-bed-trap-to-clean-kitchen.md) step 5 | The focus step is one index, so parallel steps (a soak running during washing) can't be shown | Accept: say it in the reply; revisit only if guided sessions need it |

## Phase 2

| Gap | Found in | Problem | Proposed fix |
|---|---|---|---|
| **G15** | [04](04-shopping-and-money.md) step 7 | Instalments aren't rows, so "what's pending this month" can't be answered | The EMI habit's writer materialises each period as `Transaction{direction: 'owed_to_me', due_at, settled: false}`; a payment settles the matching row; R28 sums unsettled rows in the window |

## What held up

Across 6 scenarios, 46 steps and about 250 template calls, every write found a home in the 13 node types and 13
relationships. The behaviours kb asked for most all ran end to end:
- the "now what?" loop
- hurdles and fixes
- purchases linked to hurdles
- release impact
- "these are his views, not mine"
- stopping a reminder
- keeping secrets out

## How the fixes landed

A third-party review of this list (2026-11-27) agreed with the fixes, with these refinements:

| Gap | Applied as | Note on the review |
|---|---|---|
| G23 | **Three tiers.** Operational templates accept `normal` + `private`; recall templates accept `normal` only; vault only through R31. Model §2, §7.3 | The review proposed *suppressing* private nudges at the office or on a call. Adopted as *redacting* the title instead ("a private Family item"), so a critical family task isn't silenced for a whole workday |
| G5 | Prompted check-ins log a Move; **R04's cooldown runs from `last_nudged_at`**, which W21 sets only for items actually raised | Adopted from the review; simpler than filtering Moves |
| G1 | R02 anchors on `coalesce(tr.when_from, tr.at)` | The review proposed a new `occurred_at` property; W01 already stores `when_from` for this, so no new property |
| G10 | New **W34 obstacle status**; W18 returns `ask_about_obstacles` after a `done` | Agreed with the review: never auto-resolve, ask once |
| G24 | R06 matches boundaries by GOVERNS or `scope_category` only; an area-wide ban is an explicit GOVERNS to the area's standard | Agreed |
| G25 | Event tightening added to W07, W14, W15, W18, W19, W24, W27 | The review widened this from W27 alone; agreed |
| G6 | 7th Situation slot **`company`** (alone / with_people / on_call, 60 min); `on_call` removed from `activity`. R06 holds non-urgent items on a call and returns `criticality` and `due_at` to decide urgency; redaction also applies when `company` isn't `alone`. Model §3.1, §7.3, check 9 | kb's call, from a review: adopted, except that private nudges are still *redacted*, not suppressed (as in G23) |
| G2, G3, G4, G11, G12, G13, G14, G16, G17, G19, G20, G21 (R32c), G22, G9, G18 | as proposed in the tables above | G7 became **R42** |

## Bugs found by the regression suite

Running the scenarios on a disposable Neo4j (`scripts/ontology-regression/run.sh`, 2026-11-27) found six template
bugs that the hand traces missed. All six are fixed in [02-queries.md](../../schema/02-queries.md), and the suite runs
green with all 81 templates exercised.

| Template | Bug | Fix |
|---|---|---|
| W01 | `about_ids` naming a private node left the capture Event normal | the ABOUT subquery tightens the Event to the strictest node mentioned |
| R33 | listed private titles under `about` in a normal date recall | `about` and `derived` neighbours are filtered to `normal` |
| R26 | returned private Facts about a person in a normal recall | `f.visibility = 'normal'` (same shape as G19) |
| W02 | gave an idle slot (`value` null) an expiry, so R01 showed `focus = null` for 30 min | `expires_at` is null when `$value` is null |
| W03 | no `$progress_unit`, though the model has it | added |
| R40 | `PROJ-4410` matched every `PROJ-*` item: the analyzer splits and ORs the key | key-shaped queries match `key` exactly and search titles as a phrase |

**Regression suite:** built on branch `claude/awesome-lamport-499cc6` (`scripts/ontology-regression/`). Run it
before the v3 migration and after any template change.
