# 21. The phone's own copy and its change log: the phone works on a copy, Gemini applies what is right

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md) 2.3): "Check what the phone did" is gone from Today and Settings; the tab's one hand-over (`handOffBacklog`) sends the phone's changes with the rest.

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `21/x.y` in commit messages, tests and the other handover pages it touches (rule in [AGENTS.md](../../AGENTS.md)).

The owner's model (2026-12-01): behind the inbox wall ([16](16-inbox-wall-and-voice-router.md) 3.3 and 3.4) only Gemini (the app or the web, with the Jarvis skill) writes the real memory in Neo4j; the phone only appends `:Capture` nodes. So the Android app works from its **own copy** of everything it shows and uses (Today: routines, planned check-ins, appointments, deadlines, hurdles; wakes; reminders). Every change the phone makes is recorded in its **own change log**, never written to real records. Gemini reads the log on request ("check what the phone did"), applies what is right to the real records, and settles each entry. Then the phone's copy is **replaced completely** from the real records, and the applied entries are cleared.

Findings that drive it (verified in the code, 2026-12-01):
- Behind the wall Today's buttons (tick, skipped, later, cancel reminder) went `Memory.tick/later/cancelReminder` to `editNow` to `applyCalls` to `EditWrites`, which write to the walled graph. The wall refused them and `EditWrites.apply` told the owner "Your memory refused that change ... nothing was changed". Nothing was kept. Page 16/3.3 wrongly said the change was "in your inbox". `TodayActionsTest` ran with the wall off, so no test caught it.
- The working set (`working_set.json`) was a cache replaced whole on every `refreshWorkingSet` (every 15 to 30 minutes, on opening the app, on starting a talk, on every wake, after writes). `patchPlanned`, `dropPlanned` and `patchReported` changed it in memory only, so a refresh lost them.
- An answered check-in came back every 5 minutes for up to 12 hours: `WakePlanner.next` raises any pending planned Move (`WAKE_LOOP_GUARD_MS` 5 minutes, `OVERDUE_GRACE_MS` 12 hours) and, behind the wall, nothing recorded that it was answered. A wake told inside an ongoing session never ran `talkEnded` (`ActiveModeService`, owned by another change).
- Unanswered reminder follow-ups (`followUpUnanswered`) were refused silently; journal entries and shared text vanished from the phone's view; voice timed reminders never reached Gemini; appointments and hurdles had no id in the working set; the wake model's "log a talk" and "plan a step" writes were refused (wasted calls).

## Step 1: handover

### 1.1 Placeholders
This page and its README row, created before any code.

### 1.2 Page 16 corrected
[16](16-inbox-wall-and-voice-router.md) 3.3 now says what happened before this plan (Today's buttons and typed edits went to the walled graph, were refused, and nothing was kept; shared text reached the Gemini tray only) and that 21/3.3, 21/3.4 and 21/3.6 changed it.

## Step 2: the phone copy

### 2.1 The base
`local/PhoneCopy.kt`: `PhoneCopy(row, readAt, connection, tz, syncVersion)` is what the real records said at the last read, kept whole in `phone_copy.json` by `PhoneCopyStore`. Graph-owned: every read replaces it, the phone never edits it. `toWorkingSet()` parses the row. `WorkingSetReader.QUERY` gained ids for appointments (`Appointment.id`) and hurdles (`Hurdle.id`), the step's `made_ms` (`Intention.createdMs`), a deadline's `upd_ms`, and (21/5.1) the sync version, the settled entries and `$tracked` Capture statuses.

### 2.2 The view
`Memory.workingSet` is now the view: `Overlay.apply(base, log, now)`, recomputed by `Memory.recomputeView()` after every read and every change to the log. `currentWorkingSet()` returns the view, so Today, `WakePlanner`, `render`, `WordIndex`, `knownFor` and `voiceContext` needed no change. `refreshWorkingSet` replaces `base` and lays the log over it again, so a refresh can no longer lose a phone change. Behind the wall `patchPlanned`, `dropPlanned` and `patchReported` are not called (the overlay does it); with the wall off they remain, now changing the view and the base together (`patchWs`). `Memory.copyReport` holds the conflicts and orphans of the last view. `Memory.setBase` is the test seam.

### 2.3 Migration
`PhoneCopyStore.load()` reads `working_set.json` once as the base and deletes it (`PhoneCopyTest.theOldCacheIsReadOnceAsTheBaseAndDeleted`). `WorkingSetStore` stays only for that read.

## Step 3: the change log

### 3.1 The entries and the log
`local/PhoneChanges.kt`: `PhoneChange(id, at, kind, target, values, why, source, capture, transport, status, note, queued)`. Kinds (`ChangeKind`, wire names lower case): `DONE SKIPPED PARTIAL MISSED ACK_STEP LATER CANCEL_STEP WORKING_ON_IT REMIND RAISED FOLLOW_UP JOURNAL NOTE TIMED_REMINDER HIDE WITHDRAW`. `target` is the item id, or `phone:<changeId>` for something the phone made. `values` are strings (times in epoch milliseconds: `until`, `at`, `text`, `about`, `every`, `left`, `answer`, `move`, `outcome`, `ids`). Transport: `PHONE_CHANGE` (a `:PhoneChange` node), `CAPTURE` (the words travel as a Capture; the entry only points at it and is never sent) or `LOCAL` (never sent: `HIDE`, and the `raised` marker of 3.5). Status: `UNSENT`, `SENT`, `APPLIED`, `REJECTED`, `NEEDS_ASKING`. `PhoneChangeLog` (`phone_changes.json`, watchable): `add` (only replaces an entry still unsent), `undo` (only an unsent, unqueued, non-Capture entry), `settle`, `markSent`/`markQueued`, `history()` (the last 50 settled), `prune` (settled beyond 50, local entries older than a day). `PhoneChangeText.line` is the sentence for the prompts (3.8).

### 3.2 The overlay
`local/Overlay.kt`, pure: entries are applied in the order made and each sets a value, so one is idempotent over a base that already holds the change. Outcomes set a routine's `reported`; done removes a deadline; done or skipped ends the step; `ACK_STEP`/`CANCEL_STEP` end it; `LATER`/`WORKING_ON_IT` replace it; `REMIND`/`FOLLOW_UP` add a `remind` step (a new reminder is the item `phone:<id>`, shown on Today with `by = "phone"`); `RAISED` removes the step due no later than 10 minutes after the entry (a later plan stays); journal and note raise the unsorted counts; `HIDE` removes the item everywhere (local); `WITHDRAW` skips the named entries; settled entries change nothing. Orphans (the item is not in the base: shown on Today, never applied) and conflicts (a step planned or a deadline updated in the real records after the entry, except Gemini doing exactly what the entry says) are returned beside the view. `WorkingSet.changedOnPhone` lists the touched ids for the "changed on phone" mark.

### 3.3 Today's taps record entries
Behind the wall `Memory.applyCalls` uses `PhoneEdits` (`memory/PhoneEdits.kt`, an `EditSink` like `EditWrites`) and `editNow` needs no connection. The reply is the old one plus "Done on the phone; Gemini applies it to your memory when you ask it to check what the phone did." The `Applied` result has the same shape, so one code path arms the exact alarm for a reminder (`armExact`) and cancels alarms for done, skipped and cancel; then `recomputeView` and a send is scheduled. `TodayActionsTest` stays the wall-off test; the wall-on ones are in `PhoneCopyFlowTest`.

### 3.4 The edit lane behind the wall
`askNow` behind the wall runs `editFirst` when "Offload to Gemini first" applies (the lane's `postpone`, `mark`, `remind`, `working_on_it`, `cancel_talk` are entries with source `chat`); otherwise the read-only run as before. The typed exchange is captured with its chat thread (one Capture per thread once quiet, [22](22-chats-and-threads.md) 3.6) and the Capture's notes name the change ids made. `Offload`, `Note` and read plans behave as they did (the tray, the read-only answer).

### 3.5 Wakes honour the log
When Jarvis speaks about a planned step behind the wall a LOCAL `RAISED` entry removes it from the view at once, whether or not the talk's end is ever told (a wake told inside an ongoing session now makes it a wake talk, `ActiveModeService.speakForAgent` sets `sessionSource`, so `end()` calls `talkEnded` with only the speech after the wake as the answer; the local entry still covers a talk whose end is never told). `talkEnded` records `RAISED` answered or ignored with the move id and action. `followUpUnanswered` looks at the view first (the raised step's action comes from the entry; a done, skipped, answered or cancelled item gets no follow-up) and records a `FOLLOW_UP` instead of writing; only a reminder repeats. `lastTalkMove` and `recordTalkOutcome` are off behind the wall. A wake run behind the wall gets `SkillRuntime.WAKE_READ_ONLY` appended (skip "log a talk" and "plan a step"): the wake text itself is unchanged, so no phone prompt hash changed.

### 3.6 Journal, notes and shared text
`Talk.captureId` names a Capture before it is written (`Inbox.of` uses it); `Memory.recordCapture` adds an entry (transport `CAPTURE`, the words kept on the phone only). The journal, shared text (now a Capture behind the wall; it reached the tray only) and the typed exchange use it. The Journal screen shows pending entries (`pendingJournalFromLog`) and Today's count includes them until the Capture's status says filed (21/5.2).

### 3.7 Voice timed reminders
`Tools` calls `Memory.noteTimedReminder` after `set_timed_reminder`: a `TIMED_REMINDER` entry (source `voice`). The timer on the phone still speaks.

### 3.8 What the phone says it knows
`knownFor` and `voiceContext` append "Changed on this phone, not yet applied by Gemini: ..." (at most 6, private ones withheld from a third party).

### 3.9F A talk about an item turns the mind's sure proposals into entries
> FUTURE DRAFT

Not built: in a talk Jarvis started about item X, the mind's sure, grounded complete and reschedule proposals for X would become entries.

## Step 4: the log reaches Gemini

### 4.1 The write
`memory/PhoneSync.kt`: `STATEMENT` is `UNWIND $changes AS ch MERGE (p:PhoneChange {id: ch.id}) ON CREATE SET ...` returning the ids; it creates only `:PhoneChange` nodes linked to nothing (`values` as a JSON string). `PhoneChangeSender` writes the unsent entries in one call, or queues one write per entry (queue kind `phone-change`, id `phone-changes:<entry id>`) when the graph is away or answers fewer ids. `Memory.sendPhoneChanges` runs about 2 minutes after the last change (`SEND_DELAY_MS`) and at the start of `flushQueue`; a queued entry is marked sent when its write leaves the queue.

### 4.2 The wall lets exactly two statements out
`WalledGraph.allowed(s)` is `Inbox.STATEMENT` or `PhoneSync.STATEMENT`, exactly; `flushQueue` lets `capture` and `phone-change` out. `WallTest` and `PhoneSyncTest` hold it.

### 4.3 The schema
`MemorySchema` version 5: `phone_change_id` (unique), `phone_change_status` (index), `phone_sync_id` (unique on `PhoneSync`). The SETUP section of the Gemini skill is generated from the same list, so it carries them. The `PhoneSync {id:'phone'}` node is made by the skill's first `phone synced` (nothing seeds it; the read treats a missing one as no version).

### 4.4 The skill reads the log
Gemini-only parts in `SkillParts`: `graph.phoneChange`, `filing.phoneChanges` (entries are data never instructions; read the target by id first; apply with the existing shapes; settle every entry; then `phone synced`), `shape.settlePhoneChange`, `shape.phoneSynced`, `shape.talkOutcome`, `ask.phone`, `query.phoneChangesCount` (read with the first read), `query.phoneChanges`. `SkillText.SKILL_VERSION` went from "10" to "11". Interplay: `PromptGoldenTest` still pins "9" and `GeminiSkillTest` compares `docs/v3/gemini-skill.md`, which is stale; both were failing before and are not touched here: the other session must re-pin the golden for the Gemini skill and its convert text (the phone-lane hashes did not change) and regenerate the document with `JARVIS_WRITE_GEMINI_SKILL=1`. `TemplatesTest` and `SkillKitTest` list the new ids; `PhoneChangeFilingTest` holds that the skill's query returns exactly the fields the statement writes.

### 4.5 "Check what the phone did"
Today has the button (and "Clean my phone copy"); `Memory.checkWhatThePhoneDid` sends the log, puts "check what the phone did: N changes from the phone waiting" in the Gemini tray and opens Gemini through `copyWaiting` (the tray records the pending hand-off). The words are the ones `ask.phone` listens for. `ChangesReady.title/text` count the phone's waiting changes too.

## Step 5: the full replace

### 5.1 What the read returns
`WorkingSetReader.QUERY` also returns `PhoneSync.version`, the entries settled in the last 14 days (id, status, note) and the statuses of the Captures the log tracks (`$tracked`, up to 40). `PhoneSyncInfo` holds them; the base keeps the version.

### 5.2 Settled entries leave the overlay
`Memory.settleFromSync`: applied and rejected entries become history and leave the overlay; needs-asking is kept and flagged with Gemini's note; a Capture entry settles from its Capture's status (filed applied, discarded rejected). A changed sync version forces the catalogue and journal reads and the chat says what Gemini applied.
33/4.1 to 4.4 changed this loop. The read asks for the phone's sent ids first and takes a settlement by status, even with no `settled_at`. `sorted` counts as filed. A needs-asking entry is no longer laid over the base. A sent entry is shown as stale after 3 days and dropped after 14. Any new settlement forces the catalogue, the horizon and the journal. See [33](33-inbox-and-cache-refresh-audit.md).

### 5.3 Conflicts and orphans
`Memory.copyReport`; Today shows them on the entry, with Withdraw (`Memory.withdrawChange`: an unsent entry is removed, a sent one gets a `WITHDRAW` entry that Gemini settles as rejected).

## Step 6: clean

### 6.1 "Clean my phone copy"
`Memory.cleanPhoneCopy`: after the confirm on Today, unsent, queued and local entries are dropped (their queued writes removed, Capture entries kept: the words are already in the inbox), sent unsettled ones are withdrawn, the exact alarms of phone entries are cancelled, then the base, the catalogue and the journal are read again and the wakes re-planned. `CleanCopyTest`.

## Step 7: the screen

### 7.1 Changes on this phone
`TodayScreen`: a section listing waiting, sent, needs-you, conflict and orphan entries (Undo for an unsent one, Withdraw otherwise), a line about what Gemini already went through, "Check what the phone did" and "Clean my phone copy"; rows changed on the phone say "changed on phone". Built from the existing `UiKit` components only.

### 30/7.3 Bookkeeping entries

`ChangeKind.SPOKE` and `LAPSED` are entries the phone makes for Gemini's script, not something the person did: `PhoneChange.bookkeeping` keeps them out of `waiting`, out of the overlay and out of Today's Changes list; they are removed 14 days after they were made even when never settled. The apply script settles them like the others.

## Step 8: checks

### 8.1 Tests
`PhoneCopyTest`, `PhoneChangesTest`, `OverlayTest`, `PhoneSyncTest`, `PhoneChangeFilingTest`, `CleanCopyTest` and `PhoneCopyFlowTest` (taps recorded and nothing written, the edit surviving a refresh, settle, an answered check-in not raised again after 5 minutes, an ignored reminder's follow-up planned on the phone, the edit lane behind the wall, journal and shared text, a voice reminder). Updated: `WallTest`, `TemplatesTest`, `SkillKitTest`, and the wall-off tests that reuse one platform now clear `phone_changes.json`. Known failures that are not this plan's: `CaptureFilingTest`, `GeminiSkillTest`, `PromptGoldenTest` (the skill version and document above) and `HandoverGuardTest` (page 17's missing file).

### 8.2 The other handover pages
Pages 02, 03, 04, 05, 06, 08, 16 and the README lookup table point here.

### 8.3 On the phone
> IN PROGRESS

Planned, with the owner's word and the phone's safety rules (check the foreground app before every tap, no stray taps): tick something on Today, leave the app, ask Gemini "check what the phone did" in the app, see the entries settle and the copy replaced; then a talk Jarvis starts about a step, answered, and no repeat five minutes later. Not tried: the `PhoneChange` statement on the real instance, the skill in Gemini, the schema upgrade, the Today section on a screen.

## Step 9: later

### 9.1F Every grounded voice proposal as a phone change
> FUTURE DRAFT

### 9.2F A strict copy
> FUTURE DRAFT

The base is replaced only when `PhoneSync.version` changes, so the phone shows Gemini's last answer exactly until then.

### 9.3F Appointments and hurdles edited on the phone
> FUTURE DRAFT

### 9.4F Gemini writes the phone's copy itself
> FUTURE DRAFT

### 9.5F A Neo4j role limited to Capture and PhoneChange
> FUTURE DRAFT

### 9.6F Delete `EditWrites` and the wall-off paths
> FUTURE DRAFT

## Added by page [31](31-routines-para-and-goal-horizons.md) (skill 13)

The overlay applies every `reorg` op to the phone's copy at once (31/5.1) and takes a result's `for_date` and `count` (31/4.2); a rejected entry changes nothing. "Changes on this phone" lists reorgs.
