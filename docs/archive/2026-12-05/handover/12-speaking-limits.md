# 12. Speaking limits off by default, limits as separate settings, reminders on time

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `12/x.y` in commit messages, tests and the other handover pages it touches.

Plan (2026-11-30, kept outside the repo). Findings that drive it:
- "Remind me to test in 2 minutes" (typed at 01:15) was accepted ("I will remind you at 1:17 am") but the phone's only pending Jarvis alarm stayed at 07:00 and nothing was said. The reminder is a planned wake, and `WakePlanner.next` pushes any wake out of quiet hours (11 pm to 7 am), past a hard-coded 10-minute spacing, the talkative gap and the daily cap; `mustStayQuiet` would silence it again at wake time.
- The limits were scattered and overlapped: the cooldown (`ActiveMode.cooldownSeconds`, 30 min), quiet hours (on), Rarely/Balanced/Often (cap, gap and look interval), a hidden 10-minute constant and a hidden back-off after ignored talks.
- Owner's decisions: no limits at all by default; the wait between talks is its own setting; reset everyone's limits.

## Step 1: handover first

### 1.1 Placeholders
This page and its README row. (Created before any code.)

## Step 2: one set of limits, all off by default

### 2.1 The model
Every speaking limit is a setting that starts OFF: **quiet hours** (`ActiveMode.quietHours`, default false; the ranges are kept), **wait between talks** (`ActiveMode.cooldownSeconds`, default 0; this is the one gap, read by both the app-open check `ActiveMode.allowed` and the memory's wake planner through `WakeRules.minGapMs`), **daily limit** (`MemorySettings.dailyCap`, 0 = none). `Talkativeness` (Rarely/Balanced/Often), `MemorySettings.minGapMinutes` and the hidden `MIN_SPACING_MS` are gone. `WakePlanner.next` and `mustStayQuiet` treat 0 as none (`gap()` is 0 with no wait, so the back-off after ignored talks only exists when a wait is set) and the planner schedules a planned talk at the end of the wait (`lastSpokeAt + gap`). What remains in `Wake.kt` is `WAKE_LOOP_GUARD_MS` (5 min): a wake that finds nothing to say re-plans no sooner than this after the last wake, so a pending step cannot ask a model every 30 seconds; it is a loop guard, not a limit on speech (a talk the person is owed is spoken at its time). The look-around interval (`MemorySettings.floorHours`, default 3) stays and is not a limit. Tests: `WakeTest` (`withNoLimitsATalkIsPlannedAtItsTimeAnyHour`, `theWaitBetweenTalksIsOneSettingAndPlansWhenItEnds`, the older ones now switch the limits on), `ActiveModeTest.defaults`, `LimitsGuardTest`.

### 2.2 Reset everyone
Once per install, in `Jarvis` after `active` exists (`Memory.resetLimitsOnce`): `ActiveMode.resetLimitsOnce()` sets quiet hours off and the wait to none and stores `limits_reset=1`; `MemorySettings.resetLimitsOnce()` sets the daily limit to none, drops `min_gap` and stores its own `limits_reset=1`. A later choice stays (the flag is set). `Memory.limitsWereReset` is true in the run that reset an install that already had settings, and the Jarvis page shows one line about it. Tests: `ActiveModeTest.theLimitsAreResetOnceAndLaterChoicesStay`, `ModelChoiceTest.theDailyLimitStartsAsNoneAndTheResetRunsOnce`.

## Step 3: settings you can understand

### 3.1 A "Limits" section on the Jarvis page
`JarvisScreen.kt`: one section **Limits** with a one-line hint ("Jarvis may speak at any time. Turn on only the limits you want. A reminder you asked for ignores all of them"), then Quiet hours (switch and the range editor, as before), **Wait between talks** (None, 10 min, 30 min, 1 h, 2 h) and **Daily limit** (None, 4, 8, 12, 20), drawn by `SettingRow` from two new catalog entries in `SettingControls.kt` (`wait-between-talks`, `daily-limit`, so Essentials can show them; `talkativeness` is removed and drops out of a saved Essentials list by itself), and **Look around every** (2 to 8 h, said not to be a limit). The Settings summary (`limitsLabel`) says "no limits" or lists what is on; Today says "talks today N" and adds "of M" only with a daily limit. Guard: `LimitsGuardTest`; `EssentialsGuardTest` no longer allows an own copy of `talkativeness`.

## Step 4: reminders you ask for are exact

### 4.1 The edit lane arms an exact timer
`Memory` (in the loop that applies an edit): a planned step with action `remind` calls `TimedReminders.armForStep(text, at, moveId, aboutId)` (a new reminder, or a moved one: it replaces the old timer for that item), and `applied.cancelled` (a cancelled or ended step) calls `cancelForAbout`. `Reminder` gained `moveId` and `aboutId` (stored). `WakePlanner.next(..., exactMoveIds)` skips planned steps whose reminder is on an exact timer (waiting, said or missed), so there is no second, limited wake for the same thing. The timer speaks through the existing path (`Outcome.Speak`, `proactive = false`): not held back by quiet hours, the wait or the daily limit, and also not by "quiet until" (it is the person's own request; the plan said it would respect it, the code does not). The phone's own checks still apply (a call, Do Not Disturb, silent mode); when it cannot speak it notifies. The step stays in memory so Today and Gemini see it. Known gap: after the timer says it, the graph step stays pending until a later sort; the planner ignores it. Tests: `EditLaneTest.somethingOnlySaidIsFiledAsATaskAndPlannedInTheSameRequest`, `AgentTest.aReminderTiedToAStepIsExactMovedAndEndedWithTheStep`.

### 4.2 A log line for every reminder
`TimedReminders.armForStep` logs `Reminder: armed for <time>: <text>` (tag `Reminder`, in logcat and the app log). The "unable to set the reminder for that exact time" answer seen at 01:13 is the voice model's own wording; it could not be reproduced and is not in the code. If it appears again, the log shows whether a reminder was armed at all.

## Step 5: tests, handover and the phone

### 5.1 Tests and the other handover pages
Added or changed: `WakeTest`, `ActiveModeTest`, `ModelChoiceTest`, `EditLaneTest`, `AgentTest`, `LimitsGuardTest`, `EssentialsGuardTest`. Pages updated: [02](02-memory-and-routing.md) (the planner and reminders), [05](05-voice-agent-proactive.md) (section 5), [08](08-decisions-gaps-gotchas.md) (the exact-time gap), and `docs/v3/03-android-thin-client.md` (the planner paragraph). `docs/v3/07-active-mode-settings.md` and `08-gemini-first-and-takeover-plan.md` are design documents of earlier plans and keep their wording.

### 5.2 Checked on the phone
2026-11-30 on the Pixel, with the user's OK to install: typed "Remind me to check the new build in 2 minutes" at 02:39. The edit lane answered "I will remind you at 2:41 am", `dumpsys alarm` showed an exact alarm at 02:41:00, and at 02:41:00.05 the log read `JarvisActive: session start: timed reminder` and `JarvisAgent: reminder:...: spoke`; the chat showed "Sir, it is time to check the new build." Not checked: with quiet hours switched ON the reminder still firing (quiet hours were off after the reset, so this run did not exercise the bypass; the unit test `AgentTest` does), Do Not Disturb, and the Limits section on the Jarvis page on the screen (built and linted, not looked at). The `Reminder: armed` log line did not appear under the filters used (the tag is not `Reminder` in logcat); look for the JarvisAgent and JarvisActive lines instead.

## Added by page [30](30-speak-policy-and-graph-contract.md) Step 3
- The limits above are the gate's holds now: `SpeakPolicy.hold(limits, now, kind, describe)` is the old `WakePlanner.mustStayQuiet` (same reasons, same order; 30/3.1), checked before any model request. They are still all off by default. The gate adds its own two settings, the daily interruption budget (6) and the lowest urgency that earns a voice (2), both under When Jarvis speaks up > Interruptions; the wait between talks is not the back-off of an ignored item (that is the ledger's, 1 h doubling to a day, 30/3.2).
- A regular look is never planned or run in the night window (23:00 to 07:00) even with quiet hours off (30/3.4); a talk planned about a step still comes at its time, as 2.1 says.

## Changed by page [30](30-speak-policy-and-graph-contract.md) Steps 4 and 5
- **Quiet hours and the evening wrap are on by default again, with the owner's approval** ("implement all" on plan 30, 2026-12-02; page 12 had switched them off on purpose). `ActiveMode.quietHours` (23:00 to 07:00) and `eveningLookBack` read as on when unset, the sort time is 20:30 (`eveningMinute`), and `ActiveMode.resetRhythmOnce()` (flag `rhythm_reset`, run with `resetLimitsOnce`) turns both on once for a phone that stored them off from the old default; the app says so once on When Jarvis speaks up. A person who switches them off afterwards keeps them off. Every other limit stays at the default 12/2.1 gave it.
- The morning is no longer planned by the clock: it is the first unlock after the quiet window (30/5.1). Quiet hours hold it, and an unlock inside the window does not use the day up.
- State holds talks too (30/4.1): asleep, a meeting (calendar signal, off by default), a locked phone without headphones or the car, and a low battery refuse a voice at the gate, so a talk becomes a quiet notification or the digest; the person's own timer and a reply are not held.
