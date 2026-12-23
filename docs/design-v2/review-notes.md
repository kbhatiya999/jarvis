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
| 20 | [T31](todos.md#t31), `488b9c6` | The project screen checks the raw catalogue, not the projected one (from the agy review), so queued offline changes still leave it "Stalled". | fixed (145/4.2) |
| 21 | [T31](todos.md#t31), `b0c24a9` | Screens and voice can still differ: `ParaTree.kt` ~148 and `Suggest.kt` ~125 keep their own stalled test; from the agy review also `FractalAlignment.kt`, and callers that filter status or private children differently before `StalledProjects`. | recorded (145/4.2: screens now share the rule; callers that filter status or private children first are not changed) |
| 22 | [T14](todos.md#t14), `065a6f0` | `Agent.kt` ~162 notifies with only the text, so a private reminder without a matched word can show as an ordinary one on the lock screen (from the agy review: `offerTalk` drops visibility too). Pass the item's sensitivity through. | fixed (145/5.2; timed reminders carry no privacy mark, still word-matched) |
| 23 | [T14](todos.md#t14), `065a6f0` | From the agy review: a spoken answer can still say health facts aloud (`VoiceToolsUseCase.kt` ~319-368, the fallback `ask` path is unfiltered), and `privateVoiceOk` checks only the spoken line, not the title or notes. | fixed (145/5.2; the refused answer goes to the chat) |
| 24 | [T14](todos.md#t14), `065a6f0` | From the agy review: the full-screen alert checks the lock when posted, not when shown (`AndroidProactive.kt` ~175), so private text can appear over the lock screen later. | fixed (145/5.2) |
| 25 | [T14](todos.md#t14), `065a6f0` | `PrivacyPolicy.kt` health words end `dr\\.)\\b`, so "Dr. Sharma" never matches (a word boundary cannot follow a dot before a space). | fixed (145/5.2) |
