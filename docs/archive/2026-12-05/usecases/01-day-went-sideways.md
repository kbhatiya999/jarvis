# 01. A day that went sideways

**Monday 30 Nov 2026, a work-from-home day.** kb wakes late, skips breakfast and hasn't started work by 2 PM. He
vents to Jarvis in one long message, learns the release rhythm from a colleague, fights the urge to scroll, then
asks for a brief and a check-in. This is the most common shape in the real export: one message carrying six ideas,
then "now what?".

## Extra seed

| id | Node | Fields |
|---|---|---|
| `c:t4102` | Commitment (outcome) | "PROJ-4102 JSON log format check", `key: PROJ-4102`, area `office`, active |
| `o:logs` | Obstacle | "Unclear whether the logging ask is client side or server side", BLOCKS `c:t4102` |
| `c:t4151` | Commitment (outcome) | "PROJ-4151 Python 3.14 upgrade", `key: PROJ-4151`, area `office`, active, `criticality: 2` |
| `o:pydantic` | Obstacle | "A dependency pins Pydantic v1", BLOCKS `c:t4151` |
| `c:jira` | Commitment (habit) | "Keep tickets updated: blockers and time", area `office`, `days: [1..7]`, `window_end: 18:30` |
| `c:timesheet` | (seed habit) | `recent_runs: ['2026-11-13\|missed', '2026-11-20\|missed', '2026-11-27\|missed']`, `next_due_at: Fri 4 Dec` |
| `c:office-days` | (seed habit) | `next_due_at: Tue 1 Dec 09:40` (Monday isn't an office day) |

## Step 1 · 13:55 · the vent

> **kb:** I woke up around 10:30, washed my face, brushed, and didn't have breakfast. It's two already and I haven't
> started work. I don't know the release timelines, I don't know which tickets are stuck, and I haven't filled
> timesheets for three weeks. I haven't run the code locally all month either, but that's not needed right now. I
> haven't had any water today. Office stuff is what's really stopping me.

**Jarvis thinks.** Seven ideas:
- **current state:** at home, WFH, stressed, not working
- **a transition:** woke at about 10:30
- **two attempts kb reported:**
  - morning routine partly done
  - breakfast missed
- **water:** not an attempt. kb said he hasn't had any yet, but the window is open until 21:00. That's state, not
  a result.
- **two Office obstacles:**
  - no overview of timelines and stuck tickets
  - timesheets three weeks behind
- **an Office obstacle that isn't blocking now:** local setup not run
- **a new action:** backfill three weeks of timesheets

**Queries:**

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | `type: 'said'`, `text: <the message>` | `e:1` |
| 2 | W02 ×4 | `location=home`, `day_mode=wfh_day`, `energy=stressed`, `activity=free` (default expiries) | slots set; nothing archived (all were idle) |
| 3 | W01 | `type: 'transition'`, `value: 'wake'`, `text: 'woke up'`, `when_from: 10:30 today` | `e:2` |
| 4 | W18 | `cid: c:morning`, `date: today`, `outcome: 'partial'`, `note: 'face and teeth, no ball, no water'` | Event key `c:morning\|2026-11-30`; `recent_runs` gets `2026-11-30\|partial` |
| 5 | W18 | `cid: c:breakfast`, `outcome: 'missed'` | key `c:breakfast\|2026-11-30` |
| 6 | R40 | `q: 'release timelines stuck tickets'`, `label: 'Obstacle'`, `area: 'office'` | no match |
| 7 | W05 | `title: 'No overview of release dates and stuck tickets'`, `area: 'office'`, `severity: 2`, `blocks_ids: [c:jira]` | `o:overview` |
| 8 | W05 | `title: 'Timesheets three weeks behind'`, `area: 'office'`, `severity: 2`, `blocks_ids: [c:timesheet]` | `o:ts` |
| 9 | W05 | `title: 'Local setup not run for a month'`, `area: 'office'`, `severity: 1` | `o:setup-stale`; blocks nothing yet |
| 10 | W03 (W03a) | `title: 'Backfill timesheets 13–27 Nov'`, `scale: 'action'`, `area: 'office'`, `criticality: 2`, `due_at: Fri 4 Dec 18:00`, `due_kind: 'soft'` | `c:backfill` |
| 11 | W28 | `from: c:backfill`, `to: o:ts`, `type: 'RESOLVES'` | link |
| 12 | R05 (J2) | — | 1 row: **essential habit not done yet: Drink 2 L of water** |
| 13 | R03 (CQ3) | — | **0 rows** (see gap G3) |
| 14 | R12 | `areas: ['office']` | t4151 (crit 2, blocker Pydantic), t4102 (blocker logs), backfill (soft, Fri) |

Tracing R05: `c:water`'s window opened at 09:00 and it has no attempt today, so it qualifies.
- `c:morning` has a `partial` attempt, so it's skipped (gap G2).
- `c:breakfast` has a `missed` attempt, so it's skipped.
- `c:khichdi`'s window opens at 20:00, so it isn't due yet.

**Jarvis says:** Water first: a full glass right now, while I line things up. Then food you can make in ten minutes.
For work: 4151 is the one with a known blocker (the Pydantic pin). Want 25 minutes on that, and the timesheet
backfill on Friday?

> **What went wrong:** kb asked "what did I miss?" in spirit, and R03 returned nothing. Breakfast and the morning
> routine already have attempt Events today, and R03 only looks for habits with *no* Event. A recorded miss is still
> a miss (G3). Worse, the transition at 10:30 is stored with `at: 13:55`, and R02 anchors windows on `tr.at`, so
> breakfast would now look due at 14:55 (G1). The breakfast attempt hides that here, but any anchored habit
> without an attempt would be timed wrong.

## Step 2 · 14:20 · the release rhythm

> **kb:** I asked my colleague Kabir. Releases happen every Monday, and Thursday–Friday before that is always UAT. So
> next release is 7 December. Can you work out the UAT dates and when I need my stories done and tested?

**Jarvis thinks.** Three ideas:
- **a world rule on a calendar:** a release every Monday, with UAT the Thursday and Friday before
- **two appointments it implies:** UAT on 3–4 Dec, and the release on Mon 7 Dec
- **a hard done-by date** for the ticket in that release: Wednesday 2 Dec, end of day

Kabir is new, so he's created after a person check.

The dates come from the date helper, `next_occurrence('FREQ=WEEKLY;BYDAY=MO', after: now)` = Mon 7 Dec, never from
the model.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:3` |
| 2 | R39 | `name: 'Kabir'` | none |
| 3 | W14 | `name: 'Kabir'`, `relation: 'colleague'`, `event_id: e:3` | `p:kabir`; `e:3` ABOUT him |
| 4 | W10 | `scope: 'world'`, `when: 'A release is planned for a Monday'`, `then: 'UAT runs the Thursday and Friday before; stories must be dev-done and tested by Wednesday'`, `rrule: 'FREQ=WEEKLY;BYDAY=MO'`, `area: 'office'`, `from_id: e:3` | `d:release`, **active at once** (world rule stated by kb) |
| 5 | W03 (W03c) | `title: 'UAT for 7 Dec release'`, `scale: 'appointment'`, `starts_at: Thu 3 Dec 10:00`, `ends_at: Fri 4 Dec 18:00`, `area: 'office'` | `c:uat` |
| 6 | W03 (W03c) | `title: 'Release 7 Dec'`, `scale: 'appointment'`, `starts_at: Mon 7 Dec 10:00`, `area: 'office'` | `c:rel7` |
| 7 | W27 | `node_id: c:t4151`, `changes: {due_at: Wed 2 Dec 18:00, due_kind: 'hard', lead_days: 2}` | t4151 now has a hard deadline |
| 8 | W28 ×2 | `c:uat` DEPENDS_ON `c:t4151`; `c:rel7` DEPENDS_ON `c:t4151` | if 4151 slips, both break |
| 9 | W04 | `cid: c:t4151`, `step: 'Pair with the dependency owner on the Pydantic pin'`, `step_at: Tue 1 Dec 11:00` | `next_nudge_at` set; Move `pending`, `due_at` Tue 11:00 |

> **Direction check:** the release depends on the ticket, so the edge is `(release)-[:DEPENDS_ON]->(ticket)`. Then a
> slipped ticket shows "breaks: Release 7 Dec" in R03. The earlier replay notes had this edge backwards; corrected.

**Jarvis says:** UAT is Thursday 3 and Friday 4 December, so 4151 needs to be dev-done and tested by Wednesday 2nd,
6 PM. I've set that as a hard deadline, and I'll nudge you tomorrow at 11 about the Pydantic pin.

## Step 3 · 14:40 · "I always forget my tickets"

> **kb:** I want to add an intention: always keep my tickets up to date with blockers and time spent. I always forget,
> and I don't even remember the ticket numbers.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:4` |
| 2 | R40 | `q: 'tickets up to date blockers time'`, `label: 'Commitment'`, `area: 'office'` | **hit: `c:jira`** (score high) |
| 3 | W27 | `node_id: c:jira`, `changes: {body: 'Also: keep a list of my ticket numbers handy'}` | updated in place, `e:4` ABOUT it |
| 4 | R12 | `areas: ['office']` | gives the ticket keys back to read out |

**Jarvis says:** You already have that one: "Keep tickets updated", daily, before 18:30. Your open tickets are 4151
and 4102. I'll read the keys back whenever you check in.

Dedupe worked: no second habit was created.

## Step 4 · 15:30 · the scrolling urge

> **kb:** I'm working, and suddenly I want to scroll reels. I don't want to. Even a break could be something else.
> Actually, forget productive. The goal isn't to be productive, it's to skip this urge. It wastes so much time.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:5` |
| 2 | W02 | `slot: 'activity'`, `value: 'working'` | the old `activity=free` is archived as an observation. It had already expired at 14:55 (60-minute default), so `ended_at` is 14:55, not 15:30 |
| 3 | W05 | `title: 'Urge to scroll reels mid-work'`, `area: 'self'`, `severity: 2`, `blocks_ids: [c:t4151]` | `o:scroll` |
| 4 | W03 (W03a) | `title: 'Skip the scroll urge'`, `scale: 'outcome'`, `area: 'self'` | `c:skip-urge` |
| 5 | W09 | `kind: 'preference'`, `title: 'The goal is skipping the urge, not being productive'`, `governs_ids: [c:skip-urge]`, `area: 'self'` | `pr:urge-goal` |
| 6 | W10 | `scope: 'self'`, `when: 'kb has been working for a while'`, `then: 'an urge to scroll reels appears'`, `when_slots: ['activity=working']`, `area: 'self'`, `from_id: e:5` | `d:scroll`, **hypothesis** (1 piece of evidence) |
| 7 | R07 (J4) | — | no past Moves with `activity=working` in the snapshot |
| 8 | R25 | `q: 'urge'` | no Lessons yet |

**Jarvis says:** Try a swap that gives the same small hit without the feed: stand up, refill your water (which also
helps the water goal), and look out of the window for two minutes. I've noted the urge as something to watch. If it
keeps showing up when you work, I'll start predicting it.

## Step 5 · 18:10 · `brief`

The composite runs in order:

| # | Template | Result on this graph |
|---|---|---|
| 1 | W25 lapse sweep | 0 rows: no hard action or outcome is past due |
| 2 | R36 | 0 rows: t4151's `next_nudge_at` (Tue 11:00) is in the future |
| 3 | R03 | 0 rows (G3 again) |
| 4 | R05 | essential habit not done yet: **Drink 2 L of water** |
| 5 | R37 | 0 rows: nothing at criticality 3 |
| 6 | R02 | see below |
| 7 | R41 | 0 rows: nothing waiting |

R02 tiers at 18:10:
- **Tier 0:** none. UAT and the release aren't today.
- **Tier 1** (essential habits due, no attempt):
  - Drink 2 L of water
  - Khichdi dinner (window 20:00–22:00)
- **Tier 2:** **PROJ-4151**, hard, due Wed 18:00, inside its 2-day lead time
- **Tier 3:** none
- **Tier 4:**
  - Wash dishes nightly (window from 21:00)
  - Keep tickets updated (until 18:30)
- **Tier 5** (`soft_n` = 3):
  - PROJ-4102
  - Backfill timesheets
  - Skip the scroll urge
- **Not listed:**
  - Morning routine and Breakfast, which already have attempts
  - Go to office, which isn't due until Tuesday
  - Timesheet, which isn't due until Friday

**Jarvis says:** Water's still the gap: you're far from 2 L. 4151 is due Wednesday 6 PM, and the tickets update
closes at 6:30, so update the Pydantic blocker on the ticket now; it's two minutes. Khichdi from 8, dishes after.

## Step 6 · 19:30 · `check in`

> **kb:** check in. I've had two glasses of water. 4151 code is done, PR raised; UAT next.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message, `about_ids: [c:t4151]` | `e:6` |
| 2 | W18 | `cid: c:water`, `outcome: 'partial'`, `note: '2 glasses'` | key `c:water\|2026-11-30` |
| 3 | W18 | `cid: c:jira`, `outcome: 'done'` (kb updated the ticket) | key `c:jira\|2026-11-30` |
| 4 | R01 | — | only `day_mode=wfh_day` is live; `location` expired at 15:25, `activity` at 16:30, `energy` at 16:55 |
| 5 | R04 (`n` = 3) | — | see below |
| 6 | R06 ×3 | `cid` each | no Dynamic matches (`activity` expired), no Principles → **speak** |
| 7 | W21 ×3? | `action: 'check-in'`, `origin: 'prompted'` | **not allowed** by §3.7, which logs Moves only for unprompted speech or holds (G5) |

R04 scores (criticality × 3, + 4 hard inside lead time, + 2 open obstacle, + 2 essential, + 1 never asked):
- t4151: 6 + 4 + 2 + 0 + 1 = **13**. Its W04 Move has `due_at` Tue 11:00, in the future, so it doesn't start the
  cooldown.
- backfill: 6 + 0 + 0 + 0 + 1 = **7**
- water, khichdi, dishes (bed-trap obstacle), t4102 (logs obstacle): **3 each**
- jira, skip-urge: 1

The third slot is a four-way tie at 3 and R04 has no tie-break (G4).

**Jarvis says:** Nice: 4151 is in PR. Three quick ones:
1. Who reviews the PR, and is the Pydantic pin solved or worked around?
2. Backfill: still Friday, or start a week tonight?
3. Water: two more glasses before 9?

## What the dry run proved

- **Capture and split held:** one message became 1 Event, 4 Situation updates, 1 transition, 2 attempts, 3
  Obstacles and 1 action, all `FROM e:1`.
- **Dedupe stopped a duplicate habit** (step 3).
- **The world rule plus appointments and DEPENDS_ON** model the release rhythm cleanly, and the date helper keeps
  date arithmetic out of the model.
- **The R04 fix works:** a planned future reminder doesn't silence the item.

## Gaps found

| Gap | Where | Problem |
|---|---|---|
| **G1** | R02 | A transition reported late ("woke around 10:30") is anchored at the time it was *recorded* |
| **G2** | R02, R05 | A `partial` attempt hides the habit for the rest of the day |
| **G3** | R03 | A recorded `missed` or `skipped` attempt doesn't show in "what did I miss" |
| **G4** | R04 | Ties are unordered |
| **G5** | §3.7, R04 | Check-in questions can't be logged as Moves, so the cooldown never starts for prompted check-ins and kb gets the same three questions every time |

Fixes are in [99-gaps.md](99-gaps.md).
