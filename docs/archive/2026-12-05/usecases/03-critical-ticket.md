# 03. A critical ticket, from assignment to release

**Wednesday 2 Dec to Monday 7 Dec 2026.** A new critical ticket lands with a hard date and a plan due tomorrow.
There's a blocker, another ticket goes on hold waiting for a colleague, a third sits in UAT with "nothing on me until
the release", and kb misses the dev deadline by a day. This exercises every part of the deadline machinery: hard
dates with lead time, backward planning, appointments, waiting with probes, lapse and recovery.

## Extra seed

| id | Node | Fields |
|---|---|---|
| `c:t4102` | Commitment (outcome) | "PROJ-4102 JSON log format check", `key: PROJ-4102`, area `office`, active |
| `c:t4151` | Commitment (outcome) | "PROJ-4151 Python 3.14 upgrade", `key: PROJ-4151`, area `office`, active, `criticality: 2` |
| `c:rel7` | Commitment (appointment) | "Release 7 Dec", `starts_at: Mon 7 Dec 10:00`, DEPENDS_ON `c:t4151` |
| `d:release` | Dynamic (world, active) | release every Monday (`rrule: FREQ=WEEKLY;BYDAY=MO`), UAT Thu–Fri before |

## Step 1 · Wed 11:00 · a new critical

> **kb:** New critical on my plate: PROJ-4410, assigned right now. Dev done by Friday 4th evening. We need a
> high-level plan by tomorrow. Approach with Ravi.

**Jarvis thinks.** Four ideas:
- **an outcome** with a hard date and criticality 3
- **an action serving it**, also hard: the plan, by tomorrow end of day
- **a person** taking part: Ravi
- **backward planning:** the plan has to land Thursday so dev has a day and a half

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:1` |
| 2 | R39 | `name: 'Ravi'` | none |
| 3 | W14 | `name: 'Ravi'`, `relation: 'colleague'`, `event_id: e:1` | `p:ravi` |
| 4 | R40 | `q: 'PROJ-4410'`, `label: 'Commitment'`, `area: 'office'` | none |
| 5 | W03 (W03a) | `title: 'PROJ-4410 dev done'`, `scale: 'outcome'`, `key: 'PROJ-4410'`, `area: 'office'`, `criticality: 3`, `due_at: Fri 4 Dec 18:00`, `due_kind: 'hard'`, `lead_days: 2`, `done_criteria: 'dev complete, testing included'`, `people: [{id: p:ravi, role: 'with'}]` | `c:t4410` |
| 6 | W03 (W03a) | `title: 'High-level plan for PROJ-4410'`, `scale: 'action'`, `serves_id: c:t4410`, `area: 'office'`, `criticality: 3`, `due_at: Thu 3 Dec 18:00`, `due_kind: 'hard'`, `lead_days: 1`, `people: [{id: p:ravi, role: 'with'}]` | `c:plan` |
| 7 | W04 | `cid: c:plan`, `step: 'Book 45 min with Ravi today'`, `step_at: Wed 15:00` | `next_nudge_at` Wed 15:00 |
| 8 | W04 | `cid: c:t4410`, `step: 'Start dev right after plan sign-off'`, `step_at: Thu 10:00` | `next_nudge_at` Thu 10:00 |

**Jarvis says:** Logged 4410 as critical: dev done Friday 6 PM, with the plan due tomorrow 6 PM. Working backwards,
grab 45 minutes with Ravi this afternoon; I'll remind you at 3.

## Step 2 · Wed 11:10 · release target and blocker

> **kb:** 21st December release is the target for 4410. One blocker: my local setup isn't done, and it has to be from
> the develop branch.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:2` |
| 2 | W03 (W03c) | `title: 'Release 21 Dec'`, `scale: 'appointment'`, `starts_at: Mon 21 Dec 10:00`, `area: 'office'` | `c:rel21`. The date helper confirms 21 Dec matches `d:release`'s RRULE |
| 3 | W28 | `from: c:rel21`, `to: c:t4410`, `type: 'DEPENDS_ON'` | the release breaks if 4410 slips |
| 4 | W05 | `title: 'Local setup not done (must be from develop)'`, `area: 'office'`, `severity: 2`, `blocks_ids: [c:t4410]` | `o:setup` |
| 5 | W03 (W03a) | `title: 'Set up local env from develop'`, `scale: 'action'`, `serves_id: c:t4410`, `area: 'office'`, `due_at: Wed 18:00`, `due_kind: 'soft'` | `c:setup` |
| 6 | W28 | `from: c:setup`, `to: o:setup`, `type: 'RESOLVES'` | W03 has no `resolves_ids` (G9) |

## Step 3 · Wed 13:00 · "my office work and any hurdles"

| # | Template | Parameters | Result |
|---|---|---|---|
| 1 | R12 | `areas: ['office', 'work']` | see below |

R12 returns these, ordered waiting-last, then by criticality, then by due date. `c:rel21` and `c:rel7` are
appointments; R12 includes them, but they have no blockers.

| key | title | status | due | crit | serves | blockers | people |
|---|---|---|---|---|---|---|---|
| — | High-level plan for PROJ-4410 | active | Thu 18:00 | 3 | PROJ-4410 dev done | — | with: Ravi |
| PROJ-4410 | PROJ-4410 dev done | active | Fri 18:00 | 3 | — | Local setup not done | with: Ravi |
| PROJ-4151 | Python 3.14 upgrade | active | — | 2 | — | — | — |
| — | Set up local env from develop | active | Wed 18:00 | 0 | PROJ-4410 dev done | — | — |
| PROJ-4102 | JSON log format check | active | — | 0 | — | — | — |
| — | Release 7 Dec · Release 21 Dec | active (appointments) | — | 0 | — | — | — |

**Jarvis says:** Critical first: the 4410 plan (tomorrow 6 PM), then 4410 itself (Friday). It's blocked on your local
setup, so that's today's real first move. 4151 and 4102 have no hard dates.

## Step 4 · Wed 13:05 · one on hold, one in UAT

> **kb:** 4102 is blocked and assigned to Neha, so it's on temporary hold. No need to discuss it for a few days. The
> upgrade, 4151, is already in UAT; sign-off is tomorrow. Let's have one review session tomorrow midday.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:3` |
| 2 | R39, W14 | `name: 'Neha'`, `relation: 'colleague'` | `p:neha` |
| 3 | W19 | `cid: c:t4102`, `status: 'waiting'`, `waiting_on: 'Neha unblocks it'`, `waiting_on_person: p:neha`, `wake_at: Sat 5 Dec 10:00` | INVOLVES{waiting_on} Neha |
| 4 | W19 | `cid: c:t4151`, `status: 'waiting'`, `waiting_on: 'UAT sign-off'`, `wake_at: Thu 3 Dec 17:00` | |
| 5 | W03 (W03c) | `title: 'Midday review'`, `scale: 'appointment'`, `starts_at: Thu 13:00`, `ends_at: Thu 13:30`, `area: 'office'` | `c:review` |

## Step 5 · Thu 09:30 · `brief`

| # | Template | Result |
|---|---|---|
| 1 | W25 | 0 rows: nothing hard is past due |
| 2 | R36 | **`c:plan`**: hard, active, `next_nudge_at` Wed 15:00 is past. (`c:t4410`'s nudge, Thu 10:00, is still ahead) |
| 3 | W04 | `cid: c:plan`, `step: 'Plan sign-off with Ravi at 12:00'`, `step_at: Thu 11:30` |
| 4 | R03 | **`c:setup`**: active action, `due_at` Wed 18:00 has passed. Breaks downstream: none. Threatens (SERVES ↑): "PROJ-4410 dev done" |
| 5 | R05 | 0 slipping hard items: both hard items have recent non-hold Moves |
| 6 | R37 | `c:plan` (Thu 18:00), `c:t4410` (Fri 18:00) |
| 7 | R02 | see below |
| 8 | R41 | 0 rows: 4151 wakes at 17:00; 4102 on Saturday |

R02 tiers:
- **Tier 0:** Midday review, 13:00–13:30
- **Tier 1:** essentials (seed habits)
- **Tier 2:**
  - plan, due within its 1-day lead
  - 4410, due within its 2-day lead
- **Tier 5:** set up local env

R03 shows the soft setup action as missed, because CQ3 counts any action past `due_at`. That's correct here, since
setup blocks the critical item.

**Jarvis says:** Plan sign-off with Ravi is the one that matters today: aim for noon, before the 1 PM review. The
local setup slipped yesterday, and it's what's blocking 4410, so do it this morning.

## Step 6 · Thu 12:40 · plan done; "nothing on me until the release"

> **kb:** Plan's agreed with Ravi. 4151: UAT signed off, I'll put it in the prod playbook. After that nothing's on
> me; it stays open till the 7th release. Don't keep asking me about it in check-ins, just occasionally if something
> new comes up. And check-ins should be a few things at a time, not everything.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:4` |
| 2 | W18 | `cid: c:plan`, `outcome: 'done'` | action: `status: done`, `done_at` set |
| 3 | W19 | `cid: c:t4151`, `status: 'waiting'`, `waiting_on: 'Release 7 Dec'`, `wake_at: Mon 7 Dec 12:00`, `probe_every_days: 3` | quiet; probed every 3 days |
| 4 | W09 | `kind: 'preference'`, `title: 'Check-ins: a few items at a time; waiting items only occasionally'`, `area: 'jarvis'` | `pr:checkin` |
| 5 | W18 | `cid: c:setup`, `outcome: 'done'` (kb mentions setup is now done) | |
| 6 | W19 | `o:setup`? **Obstacles have no status template** | (G10) |

The setup action RESOLVES `o:setup`, and it's done. But nothing marks the Obstacle `resolved`. W19 only handles
Commitments, and W27 can set `status` but isn't tied to the RESOLVES link. So 4410 still shows "blocked by local
setup" in R12 and R13.

## Step 7 · Fri 19:00 · the deadline passes

kb has gone quiet since Thursday. At 19:00 the scheduled brief runs.

| # | Template | Result |
|---|---|---|
| 1 | W25 | **`c:t4410` lapses**: hard, outcome, `due_at` Fri 18:00 < now. `status: lapsed`, `done_at: now`, plus `Event{type: 'missed'}` |
| 2 | R03 | `c:t4410`, status lapsed, `date(done_at) = today` → listed. **Breaks downstream: "Release 21 Dec"**. Threatens: none |
| 3 | R37 | empty: 4410 is no longer active or waiting. **A lapsed critical disappears from criticals** (G11) |

**Jarvis says:** 4410 passed its Friday 6 PM dev deadline without being marked done, and the 21 Dec release depends on
it. Where is it?

> **kb:** 90% there. I'll finish Monday morning; Ravi knows.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:5` |
| 2 | W19 | `cid: c:t4410`, `status: 'active'` | back to active, `done_at` cleared |
| 3 | W27 | `node_id: c:t4410`, `changes: {due_at: Mon 7 Dec 13:00, progress: 90, progress_target: 100, progress_unit: 'percent'}` | new hard date |
| 4 | W04 | `cid: c:t4410`, `step: 'Finish 4410 first thing Monday'`, `step_at: Mon 09:30` | |

The lapse stays on record as the `missed` Event.

## Step 8 · Mon 7 Dec 09:30 · `check in` on release day

| # | Template | Result |
|---|---|---|
| 1 | R04 (`n` = 3) | 4410: its last counted Move is Friday's (the W04 step, `due_at` 09:30, now due), well outside the 4 h cooldown. Score: 9 (criticality 3) + 4 (hard, inside lead) + 2 (open obstacle: the stale `o:setup`, G10) = **15**, the top item |
| 2 | R41 | **`c:t4151`**: `probe_every_days` 3 and `last_probed_at` is null, so it falls back to `updated_at` (Thu 12:40). That's older than 3 days, so it's due for a probe. **`c:t4102`**: `wake_at` Sat 5 Dec has passed |
| 3 | R06 ×3 | no Dynamics, no boundaries → speak |
| 4 | W21 ×3 | `action: 'check-in'`, `origin: 'prompted'`. Allowed only once G5 is fixed |

**Jarvis says:**
1. 4410: finishing this morning as planned?
2. Anything new on 4151 before today's release?
3. 4102: still blocked on Neha?

> **kb:** 4410 done by 11. 4151 released, all good. 4102 still blocked.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W18 | `cid: c:t4410`, `outcome: 'done'` | outcome done |
| 2 | W22 | the 4151 probe Move → `acted` | `last_probed_at` set (it's waiting) |
| 3 | W18 | `cid: c:t4151`, `outcome: 'done'` | outcome done |
| 4 | W22 | the 4102 probe Move → `acted` | `last_probed_at` set |
| 5 | W19 | `cid: c:t4102`, `status: 'waiting'`, `waiting_on: 'Neha unblocks it'`, `waiting_on_person: p:neha`, `wake_at: Thu 10 Dec 10:00` | re-waited. `probe_every_days` must be passed again or it's cleared (G12) |

## What the dry run proved

- **Hard dates with lead time and W04 steps give real backward planning:** the plan was surfaced, re-nudged by R36
  when its first step passed, and finished on time.
- **Appointments** (review, releases) sit in tier 0 and in the DEPENDS_ON chain. A slipped ticket shows "breaks:
  Release 21 Dec", which is exactly the impact analysis kb asked for.
- **Waiting with `wake_at` and `probe_every_days`** keeps "nothing on me" items quiet but not forgotten.
- **Lapse and recovery keep history:** the `missed` Event stays after reopening.

## Gaps found

| Gap | Where | Problem |
|---|---|---|
| **G9** | W03 | No `resolves_ids`, so linking an action to the Obstacle it fixes needs an extra W28 |
| **G10** | Obstacles | No template resolves an Obstacle. A done action that RESOLVES it leaves it `open`, so R12 and R13 keep showing a blocker that's gone |
| **G11** | R37 | A lapsed critical item drops out of "criticals", exactly when it most needs attention |
| **G12** | W19 | Re-setting `waiting` clears `probe_every_days` unless the caller passes it again |

Fixes are in [99-gaps.md](99-gaps.md).
