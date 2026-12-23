# Plan 144: reminders arrive, "saved" is true, wrong guesses are quick to fix

From the reviewed to-do list (`docs/design-v2/todos.md`, T10, T13, T22). Android only.

---

### 144/1.1 Reminders arrive

Three ways a reminder was lost: an alarm that fired in Payment mode was swallowed; after a restart or update, appointments and
deadlines already past were skipped; a fresh process in Payment mode fired due timers into blocked notifications.

- `Agent.held` keeps a due timer while Payment mode is on; `Agent.dropDueAsMissed` and `TimedReminders.onMissed` report it afterwards.
- `CalendarAlarms`: a fired entry is removed from the saved list, so a past entry means "missed" (`reportMissed`). The first run after the
  update drops old past entries without a word, because earlier versions kept fired ones.
- `MissedReminders` posts the notice on the appointments channel. Not spoken: a spoken catch-up needs the owner's yes (T3.5).
- `PaymentSwitch.rearmTimer` sets the mode's own timer again after a restart. `AgentRearmReceiver` now also runs in Payment mode.
- Permissions: **Start after restart** row for makers that block autostart.
- **Not done:** alarms before the first unlock (needs reminder titles in less protected storage).
- **Not tried on a phone:** overnight, doze, restart, swipe away, Payment mode, airplane mode.
- Unread reminder and "Missed" notices now stay when Payment mode starts (`144/1.2`).
- **Known gap:** a "Missed" notice can show its text on a locked phone; covered by [T14](../design-v2/todos.md#t14).
- **Known gap:** an item finished or deleted while the phone was off is still reported "Missed".

### 144/1.2 Payment mode keeps unread reminders

[T10](../design-v2/todos.md#t10). Turning Payment mode on no longer clears notices on the appointments and "speaking up" channels; other
notices are cleared as before. The owner asked for the human agent's view, which was to keep them, quietly. **Not done:** several reminders
that came due during Payment mode still arrive one by one when it ends. **Not compiled, not tested.**

### 144/2.1 "Saved", "waiting" or "didn't catch that", truthfully

- Voice actions have a failure path (`failed`): "not found", an unreadable time, nothing changed or nothing heard reach the voice model
  as an **error**, not as a success.
- What only waits says so: quick capture, Waiting For, the Future log and a blocker are "kept on your phone", not "added".
- The journal tool no longer offers a vault by voice (it was always refused).
- **Blocker (`0552ee5`):** `Memory.voiceBlock` looks the item up; a name that matches nothing fails.
- **Offline voice edit (`0552ee5`):** a change that is only on the phone is told as "kept on the phone, not filed yet", never "Updated".
- **Not tried by voice or on a phone.**

### 144/3.1 Fix a wrong guess in a few seconds

To-do [T22](../design-v2/todos.md#t22). Both review lists (the living world's Hand over pane and the queue sheet):

- **Edit** changes a suggestion's words or date and time before Approve (`OutboxReview.edited`, `OutboxReviewUseCase.edit`). Nothing is
  sent by editing. Done and drop suggestions have nothing to edit.
- **Reject** keeps the row with **Undo reject** until the list closes (`ReviewEdit.kt`, `HeldRejects`); it is carried out then. If the
  app dies first, the change is still waiting for review. Suggestions that depend on a rejected one show that they go with it.
- **Alarms (`79eaae0`):** a suggested new reminder gets an exact phone timer, set again on Edit and Approve; a held rejection cancels it and
  Undo sets it again. Editing or rejecting a suggested change to an existing item leaves that item's own reminder alone.
- **Known gap:** a suggested hard deadline's appointment-channel alarm follows the view until the list closes.
- The pop-up **Undo** names what it takes back and stays 20 seconds.
- **Not tried on a phone.**

### 144/4.1 Ask before pressing consent buttons

To-do [T41](../design-v2/todos.md#t41).
- `GeminiAccountWatcher.auraSignInStep` no longer presses Accept, Continue or Allow on a consent screen; it says what to tap and carries on when the screen changes. Picking the provider and the saved account is still automatic.
- **Not done:** not tried on Chrome; if Chrome hides its address bar on Google's consent screen no prompt is shown (nothing is pressed).
- **Not compiled, not tested.**

### 144/5.1 A half-typed note survives

To-do [T12](../design-v2/todos.md#t12).
- The capture sheet's text is kept on the phone (`CaptureSheet.kt`, prefs `capture`) and the sheet stays open across activity recreation.
- **Not done:** not tried on a phone.
- **Not compiled, not tested.**

### 144/6.1 A next action stays with its project

To-do [T32](../design-v2/todos.md#t32).
- `V2Actions.addProjectNextAction` uses the existing add-task path; when that is not available the words are kept in the in-tray with the project's name and the screen says so.
- **Not done:** T31, which this to-do follows, is not built; the voice side of 'done with no follow-up' was not checked; not tried.
- **Not compiled, not tested.**

### 144/7.1 Paused and reference items show where the screen rules say

To-do [T33](../design-v2/todos.md#t33).
- Screen half only (`LivingV2.kt`): paused projects show under Archive labelled paused; price, lesson, principle, protocol and dynamic notes count as folder material.
- **Not done:** finding them by an everyday question (after T28); checklists stay under Engage.
- **Not compiled, not tested.**

### 144/4.2 Consent stays with the person

[T41](../design-v2/todos.md#t41). On accounts.google.com only the account chooser is touched; any other screen there is left to the person.
The run stays alive while they read (up to ten minutes). A sign-in counts only when the browser comes back with an answer
(`SignInStatus.redirectAt`). **Not compiled, not tested.**

### 144/3.2 A held rejection leaves the view

[T22](../design-v2/todos.md#t22). A rejection waiting with Undo is hidden from the view (`PhoneChangeLog.held`), so no re-plan raises it, and
**Give to Gemini** no longer sets its timer again first. **Not done:** after a restart the suggestion waits for review again, without its
exact timer until Edit or Approve. **Not compiled, not tested.**

### 144/5.2 A note is never dropped with memory off

[T12](../design-v2/todos.md#t12). With memory off the sheet says "Not saved" and keeps the text; typing while it closes cannot bring a saved
draft back. **Not compiled, not tested.**

### 144/6.2 The next action says what happened

[T32](../design-v2/todos.md#t32). Never "Done" for a write that may be queued. A private project's step is not copied to the in-tray; it says
"Not saved" and the words stay on screen. **Not done:** a star or field edit just before may make sync refuse the queued step; a step for a
project the database no longer has still reads "Saved, will sync".
**Not compiled, not tested.**

### 144/7.2 Paused and private items

[T33](../design-v2/todos.md#t33). A paused project is no longer counted under Reflect → Projects; private reference notes do not show in
folders. **Not compiled, not tested.**

### 144/3.3 A decided entry is never left hidden

[T22](../design-v2/todos.md#t22). A held rejection hides an entry only while it still waits for review, so approving, removing or editing it
from the other list shows it again. **Not compiled, not tested.**

---

### Commits and to-dos

| Commit | To-do | What | Checked |
|---|---|---|---|
| `6fb1a23` | [T10](../design-v2/todos.md#t10) | Reminders arrive or are said to be missed | `tilt:build` passed; not on a phone |
| `7eb1638` | [T13](../design-v2/todos.md#t13) | Voice actions say saved, waiting or not done | `tilt:build` passed; not by voice |
| `b437584` | [T22](../design-v2/todos.md#t22) | Edit and undo reject in review | `tilt:build` passed; not on a phone |
| `0552ee5` | [T13](../design-v2/todos.md#t13) | Unknown blocker fails; offline wording | `tilt:build` passed; not by voice |
| `79eaae0` | [T22](../design-v2/todos.md#t22) | Suggested reminders' alarms | `tilt:build` passed; not on a phone |
| `30dc5a5` | [T10](../design-v2/todos.md#t10) | Review notes answered (docs) | docs only |
| `fe58caf` | [T41](../design-v2/todos.md#t41) | Consent buttons left to the person | not compiled |
| `23fca15` | [T12](../design-v2/todos.md#t12) | Half-typed note kept | not compiled |
| `b4aaa6a` | [T32](../design-v2/todos.md#t32) | '+ Next action' attaches to the project | not compiled |
| `28eb828` | [T33](../design-v2/todos.md#t33) | Paused and reference items shown | not compiled |
| `ad6aac8` | [T41](../design-v2/todos.md#t41) | Consent screens left alone | not compiled |
| `691d78c` | [T22](../design-v2/todos.md#t22) | Held rejection leaves the view | not compiled |
| `fb7ab8a` | [T12](../design-v2/todos.md#t12) | No note dropped with memory off | not compiled |
| `336ab3e` | [T32](../design-v2/todos.md#t32) | Next action says what happened | not compiled |
| `a0de36b` | [T33](../design-v2/todos.md#t33) | Paused and private items | not compiled |
