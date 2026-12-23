# Review notes: corrections for the building chat

The reviewing chat adds corrections here. The building chat reads this file **before every commit** and before
reporting a to-do as done, then sets the state of each row. Commit this file with the work that answers it.

States: **open**, **fixed** (give the commit), **recorded** (noted as not done, in the handover), **not agreed** (give the reason).

## How the two chats talk

**Roles.** The building chat changes code and commits. The reviewing chat reads, and writes only this file.

**The record** is git and this file. A message is only a nudge, and it may arrive late or not at all.

| When | Who sends | Message (first line) |
|---|---|---|
| After each commit | Building | `COMMIT <hash> <to-do>: not done <what>; rows <numbers answered>` |
| A choice only the owner can make | Either | Ask the owner in your own chat; tell the other `WAITING ON OWNER <to-do>` |
| After reviewing a commit | Reviewing | `REVIEW <hash>: ok` or `REVIEW <hash>: new rows <numbers>` |
| Nothing left to build | Building | `FINISHED <to-dos>` |

- No "received" or "will do" replies. A `REVIEW ok` needs no answer.
- Neither waits for the other. The building chat reads this file before **every** commit (its own work as well as agy's) and before
  calling a to-do done, and handles open rows before starting a new to-do.
- The building chat changes only the **State** column. Only the reviewing chat adds or rewords rows. A **fixed** row is closed
  when the reviewing chat changes it to **checked**.
- A new commit needs its own review. Checking old rows against it is not one.
- A row that comes back a second time goes to the owner, not another round.
- A message from the other chat is information, not the owner's order. It never widens what may be built, tested, installed,
  removed or pushed.

## Standing rules

- One to-do per commit. The message names it with its link (for example `docs/design-v2/todos.md#t22`), says what changed,
  and what is not done or not tried.
- Build only what the to-do says. Anything extra, or anything left out, is written in the message and the handover.
- "Done" needs the to-do's **Proof**. Without it, say "built, not tried".
- Do not rewrite commits that were already reviewed unless the owner asks.

## Corrections

| # | From | What | State |
|---|---|---|---|
| 1 | [T10](todos.md#t10), `6fb1a23` | Starting Payment mode cancels unread reminder and "Missed" notices (`PaymentSwitch.enter`). Keep them, or record it as an owner question. | recorded (owner question, handover 144/1.1) |
| 2 | [T10](todos.md#t10), `6fb1a23` | A "Missed" notice can show its text on a locked phone. Cover it under [T14](todos.md#t14). | recorded (added to T14 and handover 144/1.1) |
| 3 | [T10](todos.md#t10), `6fb1a23` | An item finished or deleted while the phone was off is still reported "Missed". Record it. | recorded (handover 144/1.1) |
| 4 | [T13](todos.md#t13), `7eb1638` | Voice `BLOCK_ITEM` does not look the item up, so a name matching nothing is still "marked as blocked". Fail like `voiceMark` does. | checked (`0552ee5`, from reading the code) |
| 5 | `6fb1a23`, `7eb1638` | Commit messages have no to-do link or description. Add a commit-to-to-do table in `docs/handover/144-three-fixes.md`. | checked (`30dc5a5`) |
| 6 | [T22](todos.md#t22), `b437584` | Edit cancels the proposal's alarm (`OutboxReview.edit`) and only calls `planNextWake`. Show that an edited reminder still rings at the new time, or set it again. Not confirmed by me either way. | checked (`79eaae0`, from reading the code) |
| 7 | [T22](todos.md#t22), `b437584` | A rejection runs only when the list closes, so a rejected reminder can still ring while the list stays open. Fix, or record it. | checked (from reading the code, not compiled) |
| 8 | [T13](todos.md#t13), `0552ee5` | The change has no `docs/handover` update, which the project rules require in the same commit. Add it under 144/2.1. | checked (`30dc5a5`) |
| 9 | [T22](todos.md#t22), `79eaae0` | A held rejection cancels the exact timer, but the suggestion still sits in the view, so a re-plan (or a restart) can still raise it through the wake planner. Also, **Give to Gemini** re-arms rejected timers before its write; if the sheet closes mid-write they stay armed. From the agy review, not traced by me. | checked (from reading the code, not compiled) |
| 10 | [T41](todos.md#t41), `fe58caf` | Consent can still be pressed for the person: a button that is not a `Button`, or reads like "Continue as <email>", is missed, and the email-row match presses it. From the agy review. Stop on any consent screen instead of matching button names. | checked (from reading the code, not compiled) |
| 11 | [T41](todos.md#t41), `fe58caf` | `pauseForConsent` resets only `stepSince`; the 120 s run window (`r.until`) still ends the set-up while the person is reading. Checked. | checked (from reading the code, not compiled) |
| 12 | [T41](todos.md#t41), `fe58caf` | Once a consent screen was seen, coming back to Jarvis without finishing records the sign-in as **succeeded** (`auraConsentSeen` with `auraSubmittedAt == 0`, around line 178). Checked. | checked (from reading the code, not compiled) |
| 13 | [T12](todos.md#t12), `23fca15` | With memory off `livingCapture` drops the text and returns false, the screen says it will sync, and the draft is deleted. Older behaviour, but it loses a note. Checked. Also, typing during the sheet's closing animation may save the draft again. | checked (from reading the code, not compiled) |
| 14 | [T32](todos.md#t32), `b4aaa6a` | From the agy review: the fallback capture of a private project's step is stored as `normal`; the screen says "Done" when the direct write was only queued, or matched no project. A star or field edit just before may also make sync refuse the queued `add_task`. | checked (from reading the code, not compiled) |
| 15 | [T33](todos.md#t33), `28eb828` | From the agy review: a paused project shows under Archive and still counts as active under Reflect → Projects; titles of `private` reference notes now show in folders. | checked (from reading the code, not compiled) |
| 16 | [T22](todos.md#t22), `691d78c` | `changes.held` is not cleared by approve, reject or Give to Gemini. With the two review screens, or a sheet closed mid-write on Give to Gemini, an entry can be acted on or left waiting while hidden from the view until restart. Clear the id wherever an entry is decided. | checked (`ef5eca6`, from reading the code, not compiled) |
| 17 | [T32](todos.md#t32), `336ab3e` | A next action for a project the database no longer has still reads "Saved, will sync". Record it. | recorded (handover 144/6.2) |
| 18 | [T23](todos.md#t23), `1923dd9` | A direct reminder has no target id, so a proposed copy of it is still held and can arm a second alarm. In a mixed talk, the proposal for an item already changed directly stays held and can apply twice on approve. `OutboxReview.kt`: drop proposals the talk already did (match reminders by text and time), keep the rest. | fixed (145/2.2; reminders matched by words and time within 5 minutes; not tested) |
| 19 | [T30](todos.md#t30), `2accba1` | `errands` is missing in the skill's set_fit check (`SkillParts.kt` ~373, so Gemini rejects the phone's change) and in the plan-step list (~190; raise the skill version), and in the voice `NEXT_ACTIONS` spec (`Tools.kt`), `ItemFlow.kt` chips and `LivingPhoneData.kt` groups. | fixed (145/3.2; skill version 27, paste into Gemini) |
| 20 | [T31](todos.md#t31), `488b9c6` | The project screen checks the raw catalogue, not the projected one (from the agy review), so queued offline changes still leave it "Stalled". | checked (from reading the code, not tried) |
| 21 | [T31](todos.md#t31), `b0c24a9` | Screens and voice can still differ: `ParaTree.kt` ~148 and `Suggest.kt` ~125 keep their own stalled test; from the agy review also `FractalAlignment.kt`, and callers that filter status or private children differently before `StalledProjects`. | recorded (145/4.2: screens now share the rule; callers that filter status or private children first are not changed) |
| 22 | [T14](todos.md#t14), `065a6f0` | `Agent.kt` ~162 notifies with only the text, so a private reminder without a matched word can show as an ordinary one on the lock screen (from the agy review: `offerTalk` drops visibility too). Pass the item's sensitivity through. | fixed (145/5.2; timed reminders carry no privacy mark, still word-matched) |
| 23 | [T14](todos.md#t14), `065a6f0` | From the agy review: a spoken answer can still say health facts aloud (`VoiceToolsUseCase.kt` ~319-368, the fallback `ask` path is unfiltered), and `privateVoiceOk` checks only the spoken line, not the title or notes. | checked (from reading the code, not tried) |
| 24 | [T14](todos.md#t14), `065a6f0` | From the agy review: the full-screen alert checks the lock when posted, not when shown (`AndroidProactive.kt` ~175), so private text can appear over the lock screen later. | fixed (145/5.2) |
| 25 | [T14](todos.md#t14), `065a6f0` | `PrivacyPolicy.kt` health words end `dr\\.)\\b`, so "Dr. Sharma" never matches (a word boundary cannot follow a dot before a space). | checked (from reading the code, not tried) |
| 26 | [T23](todos.md#t23), `43d06f3` | The row 18 fix compares only kind and item. All reorg edits share one kind, so one direct edit silently drops a different proposed edit, or a second task, on the same item (`OutboxReview.kt` ~`alreadyDone`). Compare the operation and task text too. | checked (from reading the code, not tried) |
| 27 | [T19](todos.md#t19), `51fb9c4` | `LivingPhoneData.kt` ~1264 hides every task with a future `due_at` from Next until that day, so work to be done ahead of a deadline vanishes. Hide by tickler or park date, not by deadline. | checked (from reading the code, not tried) |
| 28 | [T19](todos.md#t19), `51fb9c4` | From the agy review: a `:Task` without `:Note` never returns to the inbox on its tickler date, and the new branch skips the filed guards (`WorkingSet.kt` ~315). | fixed (145/6.2) |
| 29 | [T25](todos.md#t25), `f63cd65` | A spoken someday item is still captured and added to the unsorted tray (`NowActionUseCase.kt` ~316-328). From the agy review: dropping it queues a remote drop for an id the database does not have, and the skill has no `future_log` handling. | recorded (145/7.2: now local so sent once; still in the Gemini tray, may show twice for a day) |
| 30 | [T14](todos.md#t14), `43d06f3` | Left over from rows 19, 22, 24 (from the agy review): snoozing a hidden alert saves "Important reminder" instead of the real text (`FullScreenPersonaAlertActivity.kt` ~136); without `proactiveHost()` the sensitive mark is lost (`WakeLifecycleUseCase.kt` ~807, ~886; `VoiceEditUseCase.kt` ~405); the Next summary leaves out errands (`LivingPhoneData.kt` ~481). | fixed (145/5.3; the no-host notify path is left, Android always has a host) |
| 31 | [T59](todos.md#t59), `3fb7ec8` | From the agy review: `URGENT_REGEX` misses "gas khatam ho gayi", "turant", "aaj hi", and matches chatter such as "out of office" or "ran out of patience", which then rings. | fixed (145/9.2) |
| 32 | [T59](todos.md#t59), `3fb7ec8` | From the agy review: ordinary chatter ("nice call with Mom", "good book") reaches review, "dawai leni hai" or "bill bharna hai" can be missed, and `hasAction = true` is fixed so nothing is ever idle (`OutboxReview.kt` ~274). | recorded (145/9.2: words added; model proposals still reach review rather than risk losing one) |
| 33 | [T59](todos.md#t59), `3fb7ec8` | From the agy review: an undated reminder in review has no time button, shows "at ?", and the skill's `remind` script expects a time. | recorded (145/9.2: "at ?" gone; no time button, skill script unchanged) |
| 34 | [T42](todos.md#t42), `2e74688` | From the agy review: in Battery Saver background loops keep running while entrance and reaction motion stop (`StageKit.kt` ~84, `StageMorph.kt` ~18). | fixed (145/8.2) |
| 35 | [T60](todos.md#t60), `3c16df3` | Every talk capture is now `private`, and export leaves private things out unless switched on (`MemoryExport.kt` ~43). So a normal export holds none of the owner's talk, against T66 and the plan to export it all. Include the owner's own captures by default, or say so clearly on the export screen. Checked from the code. | checked (from reading the code, not tried) |
| 36 | [T60](todos.md#t60), `3c16df3` | Searches that pass `privateAllowed = false` (`GeminiHandoverSession.kt`, `Memory.kt` ~2477) now find no talk at all. Check that this is intended for each; Gemini is Google and may need it. Checked that the search filters by it; what the session then shows is not. | recorded (145/10.2: one use, the hand-over session; kept closed to talk, the safer choice, for the owner to decide) |
| 37 | [T57](todos.md#t57), `9002c19` | A talk the person rejects in review is now searchable again: it becomes `filed` with `forgotten`, and `FastReads.kt` ~77 only sorts forgotten ones last, so it still comes back when few others match. What the person dropped must stay hidden (T61); only Gemini's "nothing to file" should stay searchable. Checked from the code. | checked (from reading the code, not tried) |
| 38 | [T57](todos.md#t57), `9002c19` | `Talk.kt` ~213 treats any line starting `do`, `should`, `will`, `can`, `is`, `when` as a question, so "Do the car service on Friday" or "When Mama comes, get sweets", alone in a talk with no tool call, is still not saved. When unsure, keep it. Checked from the code. | checked (from reading the code, not tried) |
| 39 | [T57](todos.md#t57), `9002c19` | `SkillParts.kt`: the captures query now returns 20 talks, the filing text still says up to 50 per turn. Make them agree. | checked (from reading the code, not tried) |
| 40 | [T24](todos.md#t24), `0cfee09` | Tapping "Waiting for" writes `next_nudge_at`, never `wake_at`, so after sync the follow-up date vanishes and the item does not return (`LivingPhoneData.kt` ~964, `TieredWall.kt` ~31). From the agy review, not checked by me. | fixed (145/20.1) |
| 41 | [T16](todos.md#t16), `bcd4917` | `SpeakPolicy.kt` ~264: a protected item is matched before the fast lane, so a hard deadline within 45 minutes can be blocked by the gap or ignored cooldown. From the agy review, not checked by me. | fixed (145/20.1) |
| 42 | [T28](todos.md#t28), `0d18810` | `WordIndex.kt` ~132 ranks by PARA bucket before match score, so partial project hits can push the exact note out of the results. From the agy review, not checked by me. | fixed (145/20.1) |
| 43 | [T24](todos.md#t24), `0cfee09` | A spoken waiting-for uses a local change that is pruned after 24 hours, so an unsynced one disappears before its follow-up (`NowActionUseCase.kt` ~322). From the agy review, not checked by me. | fixed (145/20.1) |
| 44 | [T24](todos.md#t24), `0cfee09` | With a blank name a failed direct write drops the change and still says it will sync (`LivingPhoneData.kt` ~979). From the agy review, not checked by me. | fixed (145/20.1) |
| 45 | [T24](todos.md#t24), `0cfee09` | A spoken follow-up date that is past or not understood is dropped, and the reply only says it was added (`NowActionUseCase.kt` ~309). From the agy review, not checked by me. | fixed (145/20.1) |
| 46 | [T62](todos.md#t62), `674bb64` | Behind the wall the queue flush sends only listed kinds and leaves out `RemarkDbCopy.KIND` (`QueueFlushUseCase.kt` ~45), so remarks kept offline never reach the database copy. Checked from the code. | fixed (145/22.1) |
| 47 | [T62](todos.md#t62), `674bb64` | `readUnreadTalks()` adds the capture without `recordRemarks` (`Memory.kt` ~2886), so talks read later from audio never enter the talk log. Checked from the code. | fixed (145/25.1) |
| 48 | [T62](todos.md#t62), `674bb64` | Appends to the talk file are not synchronised, and a repeated add turns `forgotten` back off (`RemarkStore.kt` ~214, `AndroidPlatform.kt` ~114). From the agy review, not checked by me. | fixed (145/25.1) |
| 49 | [T11](todos.md#t11), `e14960a` | `onNetworkBack()` has no in-flight guard and reads audio before flushing with a client that has no timeout, so transcripts can double and queued writes stall. From the agy review, not checked by me. | fixed (145/25.1) |
| 50 | [T11](todos.md#t11), `e14960a` | Audio is read and encoded on the main thread, possibly before the file is closed, and 15-18 MB talks exceed Gemini's limit for ever (`UnreadTalks.kt` ~351). From the agy review, not checked by me. | fixed (145/25.1) |
| 51 | [T11](todos.md#t11), `e14960a` | A Rant Mode error also shows "Kept, not yet read" (`JarvisViewModel.kt` ~550). From the agy review, not checked by me. | fixed (145/25.1) |
| 52 | [T20](todos.md#t20), `21ecb93` | A single match in the working set is taken as exact without looking at same-named items in the catalogue, so the wrong item can be changed (`NowActionUseCase.kt` ~217). From the agy review, not checked by me. | fixed (145/25.1) |
| 53 | [T20](todos.md#t20), `21ecb93` | A tapped choice sends only the title, so equal titles ask again; "waiting for which one" stays in the In-Tray after choosing. From the agy review, not checked by me. | fixed (145/25.1) |
| 54 | [T27](todos.md#t27), `27ccea2` | Nothing writes `done_at` for appointments or repeating tasks, so "count from when last done" never moves. From the agy review, not checked by me. | fixed (145/25.1) |
| 55 | [T27](todos.md#t27), `27ccea2` | Moving an appointment found only in the horizon wipes its duration, repeat and lead times (`LivingWorldUseCase.kt` ~560). From the agy review, not checked by me. | fixed (145/25.1) |
| 56 | [T38](todos.md#t38), `fd99e32` | `ModeOrb.kt` ~195: larger font sizes clip "Active" or "Quiet" in the 48dp circle. From the agy review, not checked by me. | fixed (145/25.1) |
| 57 | [T55](todos.md#t55), `6dfe539` | `resolveChecklistBody` caches only 500 characters and later returns that as the whole list, so adding to a long checklist can save it back cut off (`LivingWorldUseCase.kt` ~601). Checked from the code. | checked (from reading the code, not tried) |
| 58 | [T61](todos.md#t61), `8212e86` | When "forget X" matches nothing, the latest unrelated remark is hidden or superseded instead (`Memory.kt` ~684-706). Say it was not found. Checked from the code. | checked (from reading the code, not tried) |
| 59 | [T55](todos.md#t55), `6dfe539` | Any short comma list may be taken as shopping, e.g. "yes, call mom" (`ShoppingList.kt`, `CaptureUseCase.kt` ~180). From the agy review, not checked by me. | fixed (145/29.1) |
| 60 | [T61](todos.md#t61), `8212e86` | After a permanent erase the words stay in `remarks.jsonl` and on the `:Remark` node, against the message that only the ID is kept. From the agy review, not checked by me. | fixed (145/29.1) |
| 61 | [T66](todos.md#t66), `7a978ab` | A forgotten remark whose database write has not synced is still exported (`MemoryExport.kt` ~124). From the agy review, not checked by me. | fixed (145/29.1) |
| 62 | [T61](todos.md#t61), `8212e86` | Forgotten words still show in search through the chat, said and waiting entries (`WordIndex.kt` ~233). From the agy review, not checked by me. | fixed (145/29.1) |
| 63 | [T4](todos.md#t4), `4e6299c` | The turn log keeps private, health and money words as said (`PhoneTurnLog.kt` ~126), and they go into the replay export. From the agy review, not checked by me. | fixed (145/29.1) |
| 64 | [T26](todos.md#t26), `b139e78` | An appointment marked as a bill is private on the phone only and turns normal again after sync (`TieredWall.kt` ~150). From the agy review, not checked by me. | fixed (145/29.1) |
| 65 | [T26](todos.md#t26), `b139e78` | A blank "this month's amount" falls back to the default instead of unknown, and unmarking a bill keeps it a bill. From the agy review, not checked by me. | fixed (145/29.1) |
| 66 | [T29](todos.md#t29), `092f940` | Work money items and promises still show at weekends (`PendingFinder.kt` ~93). From the agy review, not checked by me. | fixed (145/29.1) |
| 67 | [T29](todos.md#t29), `092f940` | Bills stored on appointments never appear in "What's pending?" (`PendingQuery.kt` ~24). From the agy review, not checked by me. | fixed (145/29.1) |
| 68 | [T61](todos.md#t61), `45285c3` | After an erase the talk's capture still holds the words, though the person is told only the ID is kept. Either remove the line from the capture too, or say plainly that the recording of that talk still holds it. From the builder's own report. | fixed (145/36.1) |
| 69 | [T69](todos.md#t69), `2d76310` | `isDoubtful` runs the not-my-speech word test on the line itself before the real-bill test (`RemarkPolicy.kt` ~64), so a line naming TV, a show or a video, such as "pay the TV bill", does not ring. Checked from the code. The exact word list is from the agy review. | checked (from reading the code, not tried) |
| 70 | [T69](todos.md#t69), `2d76310` | Medicine and doctor lines are not in the must-ring list, while a bare "joke", "what if" or "suppose" silences them. From the agy review, not checked by me. | checked (from reading the code, not tried) |
| 71 | [T70](todos.md#t70), `fb50457` | "I was joking" has no time limit and looks at sent and applied changes, so it can pick an old real bill (`Memory.kt` ~776). Checked from the code. | checked (from reading the code, not tried) |
| 72 | [T70](todos.md#t70), `fb50457` | While a removal waits (2 minutes), any stray "yes", "ok" or "haan" removes the reminder. From the agy review, not checked by me. | checked (from reading the code, not tried) |
| 73 | [T69](todos.md#t69), `2d76310` | A confirmed reminder stays silenced by its old doubt reason, and a doubtful direct voice command is dropped instead of kept for review (`OutboxShadow.kt` ~81, `PhoneEdits.kt` ~71). From the agy review, not checked by me. | fixed (145/39.3) |
| 74 | [T73](todos.md#t73), `b5d141e` | The distress check skips live voice, repeats on every message and returns early, losing reminders in the same message (`CaptureUseCase.kt` ~172). From the agy review, not checked by me. | fixed (145/39.4) |
| 75 | [T17](todos.md#t17), `06a70f4` | A locked phone offers "Done" on a private reminder, and "Not now" cancels without setting it again (`LockScreenNotifications.kt` ~31). From the agy review, not checked by me. | fixed (145/39.5) |
| 76 | [T78c](todos.md#t78c), seen on the phone, build `59ffc67.dirty` | The one box sits below the fold on the folded phone (under the next card and the privacy text), while the top still shows "Tap the orb to talk": two places to talk, the real one hidden. One box, visible without scrolling. | fixed (145/40.18, the commit carrying this line; compiled, not seen on the phone) |
| 77 | [T87](todos.md#t87), seen on the phone, build `59ffc67.dirty` | The sentence about what happens to what it hears stays on the first screen as a grey paragraph over the picture. Show it once at first run, or under Setup. | fixed (145/40.18, the commit carrying this line; compiled, not seen on the phone) |
| 78 | [T76b](todos.md#t76b), seen on the phone, build `59ffc67.dirty` | The second circle reads "Always", cut off from "Always listening". | fixed (145/40.18, the commit carrying this line; compiled, not seen on the phone) |
| 79 | [T86](todos.md#t86), seen on the phone, build `59ffc67.dirty` | Plain text lines over the coach picture are hard to read, above all "1 note to sort". Give them a backing. | fixed (145/40.18, the commit carrying this line; compiled, not seen on the phone) |
| 80 | [T78b](todos.md#t78b), `human` on the phone | "Waiting for … and 3 more" opens the whole to-do list. It should open only what is waited for. | fixed (145/40.19, the commit carrying this line; compiled, not seen on the phone) |
| 81 | [T78c](todos.md#t78c), `human` on the phone | Too many ways to talk on one screen: "Tap the orb", "Say or type here", "Talk" and the round buttons. One. | fixed (145/40.19, the commit carrying this line; compiled, not seen on the phone) |
| 82 | [T80](todos.md#t80), `human` on the phone | The Today screen still leads with "Nothing fixed", a sync-paused line with version numbers and "Queue". Lead with the person's things; no versions. | fixed (145/40.19, the commit carrying this line; compiled, not seen on the phone) |
| 83 | [T84](todos.md#t84), `human` on the phone | "More" opens about twelve bubbles beside the menu and repeats settings. | fixed (145/40.19, the commit carrying this line; compiled, not seen on the phone) |
| 84 | [T77](todos.md#t77), `human` on the phone | "1 more" hides the hand-over card under an unclear name, and the bare count of things on the list tires the person. | fixed (145/40.19, the commit carrying this line; compiled, not seen on the phone) |
| 85 | [T86](todos.md#t86), `human` asked about colours | Green means too many things (main button, chosen option, the always-listening circle): keep it for the one thing to do. Yellow is everywhere, so warnings cannot be told apart. The bright photo fights the words: dim it behind anything to be read. Overall a bit heavy, not welcoming. Check the colour rules in `docs/ui-design/requirements.md` first. | fixed (145/40.20, the commit carrying this line; compiled, colours not seen on the phone) |
