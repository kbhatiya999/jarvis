# 33. Audit: does the loop close? Inbox and cache refresh after Gemini applies

> Counting ([38](38-hand-over-everything-and-queue.md) 2.1): "a change Gemini must apply" is one definition, `PhoneChange.forGemini` (waiting, travels as a `PhoneChange` node); the card, Hand over and its request count with it. Hand over also writes the changes to the graph first and waits (38/2.2).

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md) 2.2): the Waiting for Gemini card of Today, and Today's loop-health and skill-version lines (33/6.1), are on the Gemini tab.

Written 2026-12-03 from the code, the skill (version 13, [gemini-skill.md](../v3/gemini-skill.md)) and the owner's live graph, read only (`read-cypher`; `write-cypher` was never called). No app, shared or skill code was changed, nothing was committed, the phone was not touched. Pages read: [02](02-memory-and-routing.md), [06](06-state-and-storage.md), [16](16-inbox-wall-and-voice-router.md), [26](26-handoff-audit.md), [29](29-graph-data-flow.md), [30](30-speak-policy-and-graph-contract.md). The fixes started as future drafts and are now plan items 33/4.1 to 33/6.1 (section 4). Path prefixes are those of the [README](README.md).

The owner's concern: "handover is not clearing or changing inbox or cache. If it does not refresh then there's no point."

**Verdict: partly.** The design closes the loop (the skill's scripts settle each entry as they apply it, the phone reads the settlement and drops its overlay in the same read as the new base). In the owner's real graph today it does not close, for three concrete reasons found by reading both sides (section 3), and several smaller gaps follow.

## 1. Inbox: who clears what

| Item | Who settles | How | Guard against a second apply | Ageing out |
|---|---|---|---|---|
| `PhoneChange` (done, skipped, partial, missed, later, follow_up, ack_step, cancel_step, raised, spoke, lapsed, withdraw, reorg) | the skill's script, in the same statement that writes the change | `SET p.status = 'applied', p.settled_at, p.settled_by` (`memory/SkillParts.kt` `SHAPE_APPLY_RESULT` and its siblings) | every script matches `{status: 'new'}`; the Event is keyed `<want>|<date>` (`MERGE`) | none: applied and rejected nodes stay in the graph for ever |
| `PhoneChange` (remind, working_on_it, timed_reminder, journal, note) and every entry a script "left" | Gemini by hand, with `settle a phone change` (`SkillParts.kt:268`), a separate call after the write | `SET status, note, settled_at` | only the `status new` read (`PHONE CHANGES`, `SkillParts.kt:452`); the writes (`plan a step`, `SkillParts.kt:124`) are `CREATE` with a random id and carry no `from_change` | none |
| `Capture` (talks, journal and note words) | Gemini by hand, `settle a capture` (`SkillParts.kt:179`) | `SET status filed|discarded|needs-asking, settled_at` | the `CAPTURES` read takes `new` and `needs-asking`; `filed_so_far` (`FROM` edges) tells what was written | none |
| the phone's list "N changes ready" (`settings.changesReady`) | the phone | cleared when the hand-off is **copied** (`memory/Memory.kt:484`, `:2276`), not when Gemini files | | 20 kept (`ChangesReady.MAX_KEPT`) |
| `PhoneChange` entry on the phone (`phone_changes.json`) | the phone, from the read | `settleFromSync` (`memory/Memory.kt:623`) marks it applied or rejected, `prune` (`local/PhoneChanges.kt:150`) keeps the last 50 settled | | settled beyond 50: dropped; local 24 h; `spoke` and `lapsed` 14 days; sent and unsettled: **never** |

Nothing in the graph archives or deletes a settled inbox node. That is by the skill's rule ("never delete"), but it means the inbox is a log that only grows and every "waiting" count must filter on `status`. The skill's own counts do (`status IN ['new', 'needs-asking']`), so a pile of settled nodes does not make a stale item. A stale item is one that was never settled (section 3).

## 2. Phone side after the apply

What the phone does when the graph changed (all in `memory/Memory.kt` unless named):

| Trigger | What is read | Evidence |
|---|---|---|
| app comes to the front | working set if older than 5 minutes (`refreshIfStale(5 * 60_000L)`), then `checkHandOffs` | `:1789`, `:1820` |
| a talk starts | working set if older than 10 minutes, catalogue if older than 6 h | `:3065`, `TALK_REFRESH_MS` |
| background tick (WorkManager, at best every 15 minutes) | working set if older than 30 minutes | `app/Background.kt:31`, `:859` |
| after the phone's own write | working set again | `:948`, `:1411`, `:1667`, `:2743` |
| "Read again" on Today, Structure, Plan, Journal | forced read (the Plan one also forces the horizon) | `app/TodayScreen.kt:57`, `ParaScreen.kt:65`, `PlanScreen.kt:52`, `JournalScreen.kt:57` |
| `PhoneSync.version` rises (a `phone synced`) | catalogue forced, journal read, one chat line; **not** the horizon | `:635` |
| a hand-off was recorded and the app is opened | one Event query for anything not written by the phone since the hand-off; a hit clears the hand-off and reads the working set; 20 minutes of nothing says "Did you paste and send it?" | `:1820`, `HANDOFF_WAIT_MS` (`:3765`) |

Nothing watches the graph: there is no push and no "Gemini finished" signal. Returning from Gemini is the same event as any app resume (`app/MainActivity.kt:177` `onResume` calls `onAppOpened`); `GeminiAccountWatcher` and `GeminiHandOff` never read memory when the run ends (they call `geminiAnswered` and `geminiHelperSaid`, which only post text).

What refreshes, by cache (TTL in brackets):

| Cache | Refreshed by the Gemini apply? | Notes |
|---|---|---|
| Working set: Today, planned steps, deadlines, routines, hurdles, contract counts (the `ContractCheck.countCalls` come in the same row), Stuck, the speak gate's inputs | yes, at the next read (5 / 10 / 30 min, or forced) | one row, one transaction: the base and the settlement are consistent |
| Pending local `PhoneChange` overlay | yes, **only through the `settled` list**: `p.settled_at >= now - 14 days`, newest 60 (`local/WorkingSet.kt:226`) | an entry the list does not return is never reconciled (gap 1, 4) |
| Catalogue (titles, Structure tree, word search; 6 h) | forced only when `PhoneSync.version` changes; otherwise on the 6 h age | Structure is built from the catalogue plus the working set |
| Horizon (Plan ahead; 1 h) | not forced by a sync, only by its age or "Read again" on Plan | |
| Journal (5 min) | forced on a version bump | |
| Routines, goals, contract check | part of the working set (routines, counts) and the horizon (goals view): they follow those two | the handshake (`Contract`, skill version, features) comes with the working set |
| the phone's ledger of raised items | rebuilt from `Move.outcome` history (`:766`) | an unsettled `spoke` never reaches the history |
| `changesReady` list and the "waiting for Gemini" card | cleared on copy, never reconciled with what Gemini filed | |
| Talk `Capture` status | **never read back**: the read tracks only Captures named by journal and note entries (`:760`) | the phone cannot know whether a talk was filed |

## 3. Gaps, with evidence and a failure scenario

### 3.1 The graph check (read only, 2026-12-03 04:37 UTC)

| Query | Result |
|---|---|
| `PhoneChange` by status, kind | 7 nodes, all `applied` (2 `done`, 5 `raised`), from 2 Dec 02:31 to 04:07 UTC, **none has `settled_at`** |
| `Capture` by status | 11 `new` (oldest 2 Dec 02:35, newest 3 Dec 04:28), 18 `sorted` (1 Dec 12:51 to 2 Dec 20:57), **none has `settled_at`** |
| `PhoneSync {id:'phone'}` | does not exist (no `phone synced` has ever run) |
| `Contract {id:'contract'}` | does not exist (skill 12 and 13 were never pasted; no `skill_version`, no features) |

No settled-and-forgotten pile exists (7 PhoneChange nodes in all). What exists is worse: settled nodes the phone cannot see as settled.

### 3.2 The gaps

1. **Applied entries that carry no `settled_at` never reach the phone as settled.** `WorkingSetReader.QUERY` returns settled entries only where `p.settled_at >= datetime() - duration('P14D')` (`shared/.../local/WorkingSet.kt:226`); a null `settled_at` is not true. All 7 real PhoneChanges are `applied` with a null `settled_at` (older skill text did not write it). Scenario: the owner ticks X done, hands off, Gemini applies it and the node says `applied`. The phone reads, finds nothing settled, and keeps the entry as `SENT` for ever: Today still hides X by the overlay (fine), the "Changes on this phone" list keeps counting it, and it never leaves `phone_changes.json` (`prune` removes only settled entries, `local/PhoneChanges.kt:150`). Fix: read by status and `coalesce(p.settled_at, p.at)`.
2. **The skill that settles is not installed.** There is no `Contract` node: the phone treats the skill as old, so `spoke`, `lapsed`, `reorg`, the apply scripts' features and the 30/7 behaviour stay off (`memory/Memory.kt:529`, `:561`, `:2193`), and with no `PhoneSync` node `info.version` stays null, so `bumped` is never true (`:634`) and the catalogue, Structure and journal are not forced after an apply. Scenario: Gemini (an older skill) applies a reorg or a later; Structure shows the old tree for up to 6 hours and Plan ahead for up to 1 hour unless the owner taps "Read again".
3. **Talk Captures are not tracked and the Capture vocabulary has drifted.** The 18 `sorted` Captures are outside the contract (`Contract.CAPTURE_STATUSES`), and `settleFromSync` maps only applied, filed, rejected, discarded, needs-asking (`memory/Memory.kt:626`); the read asks only for Captures a journal or note entry names (`:760`). Scenario: the owner talks, "N changes ready" shows, the hand-off is copied and the list is cleared (`:484`); Gemini files the talk or never opens it. The phone shows nothing either way: no "waiting for Gemini: 11 talks", no "filed". Eleven `new` Captures are in the graph now, the oldest a day old, and the phone has no way to say so.
4. **A change Gemini does not settle lingers on the phone for ever.** Sent entries never expire: `prune` has no rule for `SENT` or `NEEDS_ASKING`, and the 14-day, 60-row `settled` window (`local/WorkingSet.kt:226`) means an entry settled while the phone was not reading (or one of more than 60 in that window) is never seen. `needs-asking` is not settled (`PhoneChange.settled`, `:75`), so the overlay keeps applying it. Scenario: Gemini asks a question about a `remind` entry, the chat ends, the answer is never given. The skill's `PHONE CHANGES` read takes only `status 'new'` (`SkillParts.kt:452`), so no later session ever finds that entry again either: it lives in the graph as `needs-asking` and on the phone as an applied-looking overlay, for ever.
5. **Returning from Gemini does not force a read.** The resume path reads only if the copy is older than 5 minutes (`:1789`); `checkHandOffs` looks for new `Event`s not written by the phone (`:1827`), but the scripts write `Move`s for `later`, `follow_up`, `raised`, `ack_step` and `cancel_step` and an `Event` only for results. Scenario: the owner postpones three reminders, hands off, Gemini applies them (no Event), the owner comes back 6 minutes after the last read: Today reads, fine; but at 3 minutes it does not read, and after 20 minutes the chat says "Nothing new in memory since the hand-off ... Did you paste and send it?" while everything was applied, and the hand-off is cleared without a read.
6. **A reject silently undoes what the person did.** The scripts apply only if the item is `unchanged since the entry's at` (`coalesce(w.updated_at, w.created_at) <= p.at`). The first applied entry sets `updated_at`, so the second entry for the same item in the same batch is "left", and Gemini is told to settle left entries `rejected` when the graph changed (`SkillParts.kt:102`). Scenario: the owner moves X to 15:00, then to 17:00; one batch: the 15:00 entry applies, the 17:00 entry is rejected; the phone drops its overlay and Today shows 15:00, the opposite of the last tap. The phone's note shows it only in the history list.
7. **Hand-written applies are not idempotent.** `remind`, `working_on_it` and the filing of `journal` and `note` use `plan a step` (`SkillParts.kt:124`: `CREATE (m:Move {id: randomUUID()...})`) and settle in a separate call. A session that writes and stops before settling will, next time, write again: two Moves and two timers' worth of "remind". No node records which `PhoneChange` it came from.
8. **The ledger and bookkeeping depend on the same chain.** A `spoke` or `lapsed` is never settled without skill 13, so the phone's outcome history (`:766`, ledger back-off, Stuck) has nothing to learn from and the entries are forgotten at 14 days.
9. **Small ones.** The `WITHDRAW` entry is counted as a waiting change in the hand-off count (`memory/Memory.kt:2271`, it is `waiting` unless settled). `Overlay` re-applies a sent entry over a base that already holds the change; for a `later` whose settlement was missed, the old time can come back as a step that `PlanReducer` then lapses (`memory/Memory.kt:517`), by the code, not seen.

## 4. Plan: the fixes, built on the owner's word (2026-12-03)

The owner said "Build page 33 fixes" on 2026-12-03, so the drafts that were `33/1.1F` to `33/3.1F` became plan items: phone side 4.x, skill side 5.x, the visible check 6.1 (old 1.1F → 4.1, 1.2F → 4.2, 1.3F → 4.3, 1.4F → 4.4, 2.1F → 5.1, 2.2F → 5.2, 2.3F → 5.3, 3.1F → 6.1). Each heading is cited as `33/x.y`. All eight are built (2026-12-03); where the build differs from the draft, the item says so.

### 4.1 Read settled entries by status, not by a date that may be null

Built. `WorkingSetReader.QUERY` (`memory/local/WorkingSet.kt`) returns `PhoneChange` nodes whose status is applied, rejected or needs-asking and that are either one the phone sent (`p.id IN $sent`) or settled (or, with no `settled_at`, made) in the last 30 days: `coalesce(p.settled_at, p.at)`. The sent ones come first and the list holds 150. `Memory.refreshWorkingSet` passes as `$sent` the last 100 entries it holds as sent or needs-asking, so a long wait cannot hide one. The 7 real entries that an older skill applied without `settled_at` now settle on the next read. Test: `LoopRefreshTest.settledEntriesAreReadByStatusAndTheSentIdsFirst`.

### 4.2 A sent entry that nobody settles is shown, asked about and finally dropped

Built, without a new status. `PhoneChange.stale(now)` (`memory/local/PhoneChanges.kt`) is true for a change sent more than 3 days ago (`PhoneChangeLog.STALE_MS`) and never settled. Today's "Changes on this phone" then says "Gemini has not applied this for N days: hand it off again or withdraw it", with the Withdraw button it already had. `PhoneChangeLog.prune` drops a sent or needs-asking change after 14 days (`UNSETTLED_MAX_AGE_MS`); the graph keeps it, and Gemini still finds it. A Capture's words are never dropped. `Overlay.apply` no longer lays a needs-asking entry over the base: that status is Gemini's question, not a change still on its way. Today shows it as "Gemini asks: <the note>". Test: `LoopRefreshTest.anUnsettledEntryIsStaleAfterThreeDaysAndLeavesAfterFourteen`.

### 4.3 Track every Capture the phone wrote, and say what waits

Built, with a simpler shape than the draft. The working-set read now also counts the graph's Captures still new or needs-asking (`captures_waiting`), whoever wrote them, along with the oldest one's end (`captures_oldest_ms`). Both come in `PhoneSyncInfo`. `Memory.backlog` gives the Waiting for Gemini card the larger of the phone's own list and that count (`GeminiBacklog.of`, `memory/Rhythm.kt`). So a hand-off that was copied but never filed still shows "Waiting for Gemini: 11 talks", and the card's tap asks for them (`ChangesReady.waitingRequest`) even when the phone's list is empty. `changesReady` is still cleared on copy, so the same talks are not requested twice. `settleFromSync` reads the older `sorted` status as filed. The draft kept a per-Capture id list; that was not built, because the graph's own count says the same thing and needs no local state. Test: `LoopRefreshTest.theReadCarriesTheGraphsWaitingCaptures` and `theBacklogCountsTalksFromTheGraphAfterTheListWasCleared`.

### 4.4 A read when the person comes back from Gemini

Built. `Memory.onAppOpened` reads the working set at once while a hand-off is pending, whatever the copy's age. Otherwise it reads only when the copy is older than 5 minutes, as before. `checkHandOffs` counts three things as an answer: Gemini's Events, Moves written by `gemini…` since the hand-off, and PhoneChanges settled since. When a read has already seen a settlement after the hand-off (`lastSettledAt`, which covers an older skill that writes no `settled_at`), the chat says "Gemini applied what this phone sent" instead of "Did you paste and send it?". `settleFromSync` forces the catalogue, the horizon and the journal on a sync bump and on any new settlement. Not unit-tested: the check needs a live graph. The pure parts are tested above.

### 5.1 One sync signal, written by the scripts

Built in skill 13, which is still unpasted: the version stays 13 and its text grew to 109,893 characters. All 16 apply statements in `SkillParts.kt` raise `PhoneSync.version` in the same statement: results, postpones, ack and cancel, raised, spoke, lapsed, withdraw, and the 9 reorg scripts. `phone synced` stays for entries settled by hand. The settle shapes already wrote `settled_at` in skill 13. The `PHONE CHANGES` read and `PHONE CHANGES COUNT` now take `status IN ['new', 'needs-asking']` (needs-asking after the new ones) and return status and note, so a question left unanswered comes back. Test: `LoopRefreshTest.everyApplyScriptRaisesTheSyncAndIgnoresItsOwnBatchsWrites`, plus `PhoneChangeFilingTest`, which was updated.

### 5.2 Write which phone entry made each record, and apply twice safely

Built for `working_on_it` and `remind`. The new shape `plan a step for a phone entry` (`SkillParts.SHAPE_PLAN_PHONE_STEP`, Gemini only) matches the entry while it is new or needs-asking, `MERGE`s the Move on `from_change = p.id`, settles the entry applied and raises the sync, all in one statement. A second run finds no row. The one-by-one rules use it, and say that every node made by hand from an entry carries `from_change` and is merged on it. `Move` in the schema lists `from_change`. Not covered: the "file a Task in the inbox" step of a `remind` that names no item still uses `file a Task` (`CREATE`). Test: `LoopRefreshTest.aHandAppliedEntryIsWrittenOnceAndSettledInTheSameStatement`, plus `TemplatesTest` and `SkillKitTest`.

### 5.3 Applying several entries for one item in one batch

Built. Each apply statement writes `phone_applied_at` with the same statement time as `updated_at` (`now` in the reorg scripts). The "unchanged since the entry's at" check also passes when `updated_at = phone_applied_at`, that is when the last change came from a phone entry, so a later entry for the same item applies and the last one wins. A change Gemini made by hand moves `updated_at` away from `phone_applied_at`, so the check rejects the entry as before. The draft's "Gemini kept its own version" note on Today was not built: the rejection note already shows in the history. Test: as in 5.1. Run on a live graph: not yet.

### 6.1 Install the skill and prove the loop from the phone

Built as a check that only reads. `LoopHealth` (`memory/LoopHealth.kt`) reads what the phone already holds: the handshake, the sync marker, the graph's waiting Captures, stale entries and the last settlement seen. It lists what keeps the loop open. Today shows each problem as a warning; the missing skill is said once, by the version line that was already there. The Self-check screen has a "Memory loop" row (`app/src/main/java/com/kbhatiya999/jarvis/CheckScreen.kt`, `Memory.loopHealth`). The draft's dummy `PhoneChange` was not built: it would put a fake entry in Gemini's real inbox, which goes against the phone writing nothing but what the person did. Test: `LoopRefreshTest.theLoopReportSaysWhatKeepsItOpen`.
