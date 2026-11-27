# 06. No, not like that

**Sunday 22 and Monday 23 Nov 2026.** kb sets a reminder and then says "stop coaching me about the gym", asks what
Jarvis believes and deletes one belief, gets his pronouns set wrong and fixes them, asks for help with a password
pattern, stores something in the vault, finds that two "people" are the same person, and adds a critical task for
family. This exercises the parts of the model that protect kb: decline, retraction, correction, privacy, secrets and
deduplication.

## Extra seed

| id | Node | Fields |
|---|---|---|
| `p:rohan` | Person | "Rohan", `relation: 'cousin'`, `aliases: []` |
| `p:a` | Person | "A", created by an earlier capture ("A's phone has no internet"), `relation: null` |
| `c:a-net` | Commitment (action) | "Make sure A's phone has internet", INVOLVES{about} `p:a`, area `family`, private |

## Step 1 · Sun 17:00 · a reminder

> **kb:** Remind me to go to the gym tomorrow at 6 PM.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:1` |
| 2 | R40 | `q: 'gym'`, `label: 'Commitment'` | none |
| 3 | W03 (W03a) | `title: 'Go to the gym'`, `scale: 'action'`, `area: 'body'`, `category: 'health/exercise/gym'`, `due_at: Mon 18:00`, `due_kind: 'soft'` | `c:gym` |
| 4 | W04 | `cid: c:gym`, `step: 'Leave for the gym'`, `step_at: Mon 17:30` | `next_nudge_at` Mon 17:30; Move `m:1` pending |

W04 is the general "schedule a reminder" template. §7.6 uses it for hard deadlines, but nothing limits it to them.

## Step 2 · Sun 17:10 · "stop coaching me about the gym"

> **kb:** Actually, stop coaching me about the gym; I'll handle it myself. Separately, I want to be healthier in
> general.

**Jarvis thinks.** Two ideas:
- **a decline:** the gym item, plus a boundary over the gym topic
- **a new, broad want:** "healthier in general", which has no plan yet, so it's a `forming` habit in Health

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:2` |
| 2 | W20 | `cid: c:gym`, `reason: "I'll handle the gym myself"` | `c:gym` declined; `Event{decline}`; boundary `pr:no-gym` with **`scope_category: health/exercise/gym`** (copied from the item) |
| 3 | W03 (W03b) | `title: 'Be healthier in general'`, `scale: 'habit'`, `status: 'forming'`, `area: 'health'`, `category: 'health'` | `c:healthier` |

> **What went wrong:** `m:1`, the reminder for Mon 17:30, is still `pending` with a `due_at`, and `c:gym.next_nudge_at`
> is still set. W20 doesn't cancel scheduled reminders, so on Monday at 17:30 Jarvis would remind kb about the gym he
> just told it to drop (G20).

## Step 3 · Sun 19:30 · `brief`, "my evening is free"

> **kb:** jarvis brief. My evening is free today.

| # | Template | Parameters | Result |
|---|---|---|---|
| 1 | W01 | the message | `e:3` |
| 2 | W02 | `slot: 'window'`, `value: 'free'`, `expires_at: 23:00` | |
| 3 | (brief chain) | — | nothing hard, nothing critical |
| 4 | R34 (J5) | `n: 3` | **`c:healthier`** (forming, never touched). Its category `health` is the parent of the boundary's scope, not inside it, so it passes. A hypothetical "Renew gym membership" with `category: health/exercise/gym` would be filtered out |
| 5 | R06 | `cid: c:healthier` | the boundary `pr:no-gym` doesn't match by category (`health` isn't `health/exercise/gym` or under it), and it sits in `body` while `c:healthier` is in `health` → **speak**. But any later item in **Body & posture**, such as a posture stretch, *would* be held by R06's "boundary in the same area" clause (G24) |
| 6 | W03 (W03a) | `title: '20-minute evening walk'`, `scale: 'action'`, `serves_id: c:healthier`, `area: 'health'`, `category: 'health/exercise/walk'` | `c:walk`, Jarvis's concrete suggestion |
| 7 | W21 | `target_id: c:healthier`, `action: 'coach-toward'`, `origin: 'prompted'`, `reason: 'free evening; forming want never touched'` | `m:2` |

**Jarvis says:** Free evening and nothing urgent. A small start on "healthier": a 20-minute walk before dinner? No
gym talk, promise.

## Step 4 · Sun 21:00 · not sure

> **kb:** Hmm, I think I might have done that walk already. Not really sure.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:4` |
| 2 | W18 | `cid: c:walk`, `outcome: 'unsure'` | key `c:walk\|2026-11-22`; the action **stays active**, since only `done` closes an action |
| 3 | W22 | `move_id: m:2`, `outcome: 'unknown'` | |

## Step 5 · Sun 21:10 · beliefs, and deleting one

> **kb:** jarvis beliefs.

| # | Template | Parameters | Result |
|---|---|---|---|
| 1 | R32b | `n: 20` | Principles and Dynamics with no holder, e.g. "No coaching on: Go to the gym" (boundary), the bed-trap Dynamic (5 evidence), "Two kinds of doubt"… |

> **kb:** Delete the "wants to be healthier" belief.

| # | Template | Parameters | Result / effect |
|---|---|---|---|
| 1 | R29 | `q: 'healthier'` | **`c:healthier`** (Commitment, Health). It isn't in R32b's list, because beliefs there are only Principles, Dynamics and Facts (G21) |
| 2 | W26 | `node_id: c:healthier` | archived, `status: dropped` |
| 3 | W26 | `node_id: c:walk` | the walk served it, so archive it too. W26 doesn't cascade to children; Jarvis has to find them itself (G22) |

**Jarvis says:** Removed "Be healthier in general" and the walk that served it. If you want it gone for good rather
than archived, say "delete it permanently".

## Step 6 · Sun 21:20 · pronouns

> **kb:** Use she/her for me.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message, `about_ids: [p:me]` | `e:6` |
| 2 | W24 | `props: {pronouns: 'she/her'}` | |

> **kb (a minute later):** jarvis set pronouns he/him.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message, `about_ids: [p:me]` | `e:7` |
| 2 | W24 | `props: {pronouns: 'he/him'}` | current value he/him |
| 3 | R32 | — | profile shows he/him; both changes stay as Events ABOUT `p:me` |

Every reply after this reads pronouns from `p:me`; none are assumed from a name.

## Step 7 · Mon 09:00 · a password pattern

> **kb:** I keep forgetting my passwords. Can I make a pattern so I remember one for each website? Something like
> [a pattern built from site letters and digits]…

**Jarvis thinks.** This contains a secret: a credential-generating pattern. Filing row 0 applies, so nothing is
stored beyond a withheld capture. Jarvis can still help in the conversation.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | `text: '[secret withheld]'` | `e:8`, the only write |

Check script #15 (secret scan on `title` and `body`) stays clean, because the Event text is the placeholder.

**Jarvis says:** I won't store any of this, patterns included. A predictable pattern is weaker than it feels: one
leaked password reveals the rest. A password manager with one strong passphrase you remember is the safer version
of what you want.

## Step 8 · Mon 09:20 · the vault

> **kb:** Note this in Jarvis memory but keep it in the private vault. Don't pull it unless I ask specifically.
> [personal content]

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message, `visibility: 'vault'` | `e:9`, vault |
| 2 | W13 | `title: <the note>`, `area: 'self'`, `visibility: 'vault'` | `f:v1`, vault |

Later checks:
- **R29** ("did we record…"): `f:v1` isn't returned, since it filters for `normal`.
- **R40** (dedupe): never sees vault.
- **R33** (date recall): skips `e:9`.
- **R31** returns it only on an explicit ask.
- **Check #8:** Event rank equals Fact rank, so it passes.

## Step 9 · Mon 09:30 · two people are one

> **kb:** By the way, "A" is my cousin Rohan.

| # | Template | Parameters | Result / effect |
|---|---|---|---|
| 1 | W01 | the message | `e:10` |
| 2 | R39 | `name: 'A'` | `p:a` ("A") |
| 3 | R39 | `name: 'Rohan'` | `p:rohan` |
| 4 | W31 | `keep_id: p:rohan`, `dup_id: p:a` | merged: Rohan's aliases `['A']`; `c:a-net` now INVOLVES Rohan |

Check #14 (shared names or aliases) would **not** have caught this beforehand: "A" and "Rohan" share nothing. Only kb
knows they're one person. That's expected; no change needed.

## Step 10 · Mon 09:40 · a critical family task

> **kb:** This is critical: Rohan's phone must have internet, and find-my-device must be set up on it. Keep confirming
> until it's done.

| # | Template | Parameters | Effect |
|---|---|---|---|
| 1 | W01 | the message | `e:11`, normal. **It stays normal**: W27 (row 3) is an update, and only creates tighten the source Event (G25) |
| 2 | R40 | `q: 'phone internet'`, `area: 'family'` | **`c:a-net`** (private is included for dedupe) |
| 3 | W27 | `node_id: c:a-net`, `changes: {title: "Rohan's phone: internet + find-my-device", criticality: 3, nudge_rule: 'FREQ=DAILY;BYHOUR=10'}` | critical; daily nudge; still private (Family default) |
| 4 | R37 (next brief) | — | **empty**: R37 filters `visibility = 'normal'`, so the private critical never appears (G23) |

> **What went wrong:** privacy-by-area and criticals collide. Family is private so that family details don't
> surface casually, but this critical task is then hidden from the brief that exists to keep confirming it. kb would
> never be reminded.

## What the dry run proved

- **Decline plus a topic boundary works,** with the slash guard: "health" stays coachable while "gym" stays off
  limits, including for items that don't exist yet.
- **Unsure attempts, corrections and pronoun changes keep their history as Events,** with the current value in
  place.
- **Secrets never reach the graph.** The vault stays out of every normal read.
- **Merging duplicate people** keeps aliases and moves links.

## Gaps found

| Gap | Where | Problem |
|---|---|---|
| **G20** | W20 | Declining doesn't cancel pending reminder Moves or clear `next_nudge_at` |
| **G21** | R32b | "Beliefs" excludes Commitments, so "delete the 'wants to be healthier' belief" needs a second search |
| **G22** | W26 | Retracting a Commitment doesn't offer its SERVES children |
| **G24** | R06 | "Any boundary in the item's area" is too broad now that boundaries carry `scope_category`. Declining the gym silences all Body & posture coaching |
| **G25** | W27 | Editing a private node doesn't tighten the capture Event of that turn, so family details stay in a normal Event |
| **G23** | R37, R02, R04 and privacy | Private items, including private-by-default Family items, are hidden from kb's own brief, criticals and check-ins. **This is the most serious gap found:** "private" must mean "not surfaced to others or in casual recall", not "never reminded" |

Fixes are in [99-gaps.md](99-gaps.md).
