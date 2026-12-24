# Next three: leaving on time, plain notices, the tick widget (2026-12-24)

To-dos from D-122 to D-125 ([log](../product/DECISIONS-LOG.md)). Decided by proxy from imagined use, not a real test. Nothing built.

## Rules for every step
- Behind the same switch, **First piece** (`FirstPiece.on`, off by default). Off means today's app: its alarms and notices come back, and the widget says it is off.
- Nothing removed, no data moved. No drawing over other apps: the new notices never call `ReminderCard`.
- **Nothing new is sent to a model.** Fixed words only. Ticks and Done use today's write path, which may go to the database or wait in today's queue.
- Light theme in our own views. Notices take the system's colours.
- Every gesture has a visible tap way and Undo. An amount can be typed or said (keyboard mic), never only slid. These three add no sliders.
- **Lock screen:** private, money, health and family show "Important reminder" only, using `PrivacyPolicy` and `LockScreenNotifications`. No Done on a locked private item.
- Take the next handover number and its `> IN PROGRESS` placeholder before code; finish it in the same commit.

**Proof:** `mise run tilt:build` passes, plus `mise run tilt:ios-kmp` if `domain/` or `shared/` changes. That proves it compiles, **not that it rings**. "You notice" is checked by hand on the phone.

`app/` means `app/src/main/java/com/kbhatiya999/jarvis/`.

## What exists today (read in code)
- `CalendarAlarms.kt` already rings at the leave time (start minus the "Prep / leave time"), 14 days ahead, and re-arms after a restart.
- **But it is not loud.** The notice says "Appointment at HH:MM", so `FullScreenRule` does not count it as urgent unless the title has an urgent word: one ordinary sound. Payment mode holds it.
- There is one number (the lead). There is no separate "getting ready" time.
- `FaintAlarms.kt` (piece A) has the pattern to copy: exact alarm, fixed words, rings in Payment mode, reply box, safe lock version.
- `ReminderActionReceiver.kt` has Done and Not now. Both just clear the notice: **no receipt, and no undo for Done**.
- Checklists can be ticked (`toggleChecklistLine`). There is **no widget** in the app.

## Build (a) first
A missed leave time is the worst failure, today's alert is weak, and A1 and A2 make the two channels that (b) needs. Then (b), then (c).

## (a) Leaving on time

| Id | Build | Files | Reuse | You notice | After |
|---|---|---|---|---|---|
| A1 | Two channels: **Quiet** (no sound) and **Ringing** (alarm sound) | new `app/Notices.kt` | `FaintAlarms.ensureChannel` | Two new rows in phone settings | - |
| A2 | For an appointment with a leave time, **one ringing alarm at leave time, set on its own**, whether or not anything was tapped. Own id and store. Sound repeats until answered or swiped; if not answered, one more ring 5 minutes later (no more, D-126). During Payment mode: no sound, vibrates hard and shows prominently, then rings out loud as soon as Payment mode ends if still unanswered (D-126). Replaces the `cal:` alarm for it, never both. Added after the leave time but before the start: rings at once. Re-armed after restart, update, clock change. Cannot arm or notices off: say so on the Note | new `app/LeaveAlarms.kt`; `CalendarAlarms.kt` (hand over in `plan`), `AgentAndroid.kt` (route **before** the Payment check; re-arm), `PaymentSwitch.kt`, `NotePage.kt` | `CalendarAlarms.plan`, `AlarmScheduler`, `FaintAlarms.armWarning` | Tap nothing: it still rings loudly at leave time. Locked: "Important reminder" if private | A1 |
| A3 | Buttons: **I'm leaving** (stops, receipt "Left" with Undo) and **5 more** (rings again in 5) | `LeaveAlarms.kt`, `ReminderActionReceiver.kt` | `ReminderActions` pattern | Answer from the notice | A2 |
| A4 | A quiet card 30 minutes before leaving (D-126), with **Start getting ready**. Tap: a countdown to leave time. Not tapped: nothing changes, A2 still rings | `LeaveAlarms.kt`, `ReminderActionReceiver.kt` | system chronometer countdown | A countdown only if you asked | A2 |

## (b) Plain notices: answer, receipt, Undo

| Id | Build | Files | Reuse | You notice | After |
|---|---|---|---|---|---|
| B1 | **Done waits before it is written.** Looks done at once; receipt "Done · Undo" (D-126); the write happens after 10 minutes or when the receipt is swiped. Kept in a small phone file and finished after a restart | new `app/PendingDone.kt`; `ReminderActionReceiver.kt`, `AgentAndroid.kt` | `LivingPhoneData.done` | Tap Done, tap Undo, the item is still open | A1 |
| B2 | Up to three answers: **Done · In an hour · New time** (reply box, typed or said, read on the phone). Each gives a receipt with Undo. An unreadable or past time keeps the notice and says so | `Notices.kt`, `ReminderActionReceiver.kt` | `snooze`, `armForStep`, `PhoneFaint.parseDateWords`, `FaintAlarms.notifyUnreadableDate` | Move a reminder without opening the app | B1 |
| B3 | Move existing notices onto the two channels: timed reminders, appointments and timed deadlines **ring**; date-only deadlines at 9:00 and missed reports are **quiet** | `CalendarAlarms.kt`, `MissedReminders.kt`, the timed-reminder path from `AgentAndroid.kt`, `Notices.kt` | `LockScreenNotifications.apply` | Only timed things make a sound from these paths | B2 |

Other notices (talk, Gemini, faint dates, tools) stay as they are.

## (c) Home widget with tick boxes

| Id | Build | Files | Reuse | You notice | After |
|---|---|---|---|---|---|
| C1 | A light widget showing one checklist (a shopping one first, else the first by name), with "as of" time. Skips private, vault and sensitive lists. Plain Android widget, no new library | new `app/TickWidget.kt`, `res/layout/`, `res/xml/`, `AndroidManifest.xml` | `LivingPhoneData.checklists`, `resolvedChecklistBody`, `PrivacyPolicy.isSensitive` | Add it from the launcher | - |
| C2 | Tap a box: ticked and struck, **stays in place**; tap again to untick (the Undo). If it cannot be saved or loaded, say so and do not show it ticked | `TickWidget.kt` | `toggleChecklistLine` | Tick milk without opening the app | C1 |
| C3 | Redraw after a change in the app and on the background refresh | `LivingPhoneData.kt`, `Background.kt` | `Background` refresh | The widget matches the app | C2 |

## Not verified
- Nothing was built or run. I read parts of the files, not all.
- That alarm-type sound is heard in silent or Do Not Disturb, repeats as planned, and survives this phone's battery settings or a restart before first unlock.
- That every appointment reaches the phone's copy in time; the plan only refreshes when the app or the background tick runs.
- **10 minutes** is my guess; 30 minutes before leaving, one 5-minute repeat, and Payment-mode vibrate-then-ring are decided in D-126.
- Where timed reminders post their notice and whether any wording there comes from a model (B3 must check first).
- That `parseDateWords` reads "in two hours" or a bare time.
- Ticking from the widget with the app closed: whether the list body is loaded and the tick survives the process ending.
- Whether Android 16 QPR2 lets this widget sit on the lock screen, and how to keep it off with `compileSdk` 35. Until checked, treat it as readable by anyone holding the phone.
- A live countdown chip (Android 16 or later) is not planned here; A4 is an ordinary countdown.
