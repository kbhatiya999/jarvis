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

### 144/2.1 "Saved", "waiting" or "didn't catch that", truthfully

- Voice actions have a failure path (`failed`): "not found", an unreadable time, nothing changed or nothing heard reach the voice model
  as an **error**, not as a success.
- What only waits says so: quick capture, Waiting For, the Future log and a blocker are "kept on your phone", not "added".
- The journal tool no longer offers a vault by voice (it was always refused).
- **Not tried by voice or on a phone.**

### 144/3.1 Fix a wrong guess in a few seconds

> IN PROGRESS
