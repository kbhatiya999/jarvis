# 108 Google Home wake screen

Owner, 2026-12-21: the "Google Home wake" screen is unreadable, shows a "Step 1 of 7" tutorial for something the automation already does, and every wake attempt reads "the text did not match". Reviewed by the UX, wellbeing and product agents and a code read before building.

### 1.1 The automator builds the right routine and says what happened, cited as 108/1.1

Owner, 2026-12-21: the spoken command is "Hey Google, activate listener" and that is correct; only the notification's message is "Hey Jarvis", which is what the listener matches.

- **One home for the words:** `RoutineTrigger` (core-coach): `STARTER` ("Activate listener": the routine's name and what is said after "Hey Google"), `PHRASE` ("Hey Jarvis": the notification message the listener matches), `spoken()` ("Hey Google, activate listener"). `homeSteps()` uses them. The automator, the settings field and text, the setup notice, the Finish-setup page (`SetupGate` titles), the Talking & voice row, the help text and the wake screen read them and type nothing (`RoutineWakeGuardTest.noOneTypesTheRoutineWordsAgain` fails if a literal comes back). A first draft of this plan used "Hey Jarvis" for the starter; that was wrong and is reverted.
- **Automator (`GoogleHomeRoutineSetupAutomator`):** the action is Notify only (it no longer picks "Open app", which sends no notification and so cannot wake Jarvis); it types `PHRASE` as the message. It reports `outcome` (RUNNING, SAVED when Home's list shows the routine name, UNSURE when the editor closed but the name was not seen, TIMED_OUT), `lastScreen` and `blocker(context)` (Payment mode is on; Accessibility is off; Google Home is not installed) so a failed start is no longer silent. `start` refuses while Payment mode is on.
- Tests: `RoutineTriggerTest`, `RoutineWakeGuardTest`. Not yet re-run on a phone after this change; the old live check (plan 71) used the same starter.

### 1.2 The wake screen is one status and one action, cited as 108/1.2

Written by agy from a UX and wellbeing brief, reviewed and adjusted here. Three blocks: **readiness** (one line "Phone ready · N of N", or only the failing rows with their Fix button); **the action** (a green "Set it up" that runs the automator; "Turn on setup help" opens Accessibility when it is off; Google Home missing or Payment mode on show a reason and open the manual steps; running shows "Setting it up in Google Home…" and Cancel; the result lines are calm, with no "failed", counts or red); **attempts** (when Google sent notifications that were not the phrase, one neutral line with "Copy message" and "Set it up again"; the log sits under "Older attempts" and never shows notification text). The spoken command shows as "Say: Hey Google, activate listener" with Copy.

The manual steps are the `Playbook`, one at a time, with its new `showProgress = false` (no "Step n of N", no bar). Removed: the long grey paragraphs, the OK rows when all are fine, and the tutorial as the default view.

Traps: the Playbook kit change is a default-on parameter, so no other flow changed. Small text left in shared kit parts (`CopyBlock` preview and `Chip` at 11 sp) is not fixed here. The wake log still counts repeats inside "Older attempts". Any Google notification that is not the phrase (a camera alert, for example) is logged as "did not match", so a few of those are not failed wakes.

### 1.3 Recreate: an existing routine is replaced, cited as 108/1.3

Owner, 2026-12-21: "recreate as well if exists".

`GoogleHomeRoutineSetupAutomator.start(context, phrase, recreate = true)` first looks for a routine in Home's list whose name is exactly the starter words (`RoutineTrigger.STARTER`, or the editable starter), opens it, uses the editor's overflow menu ("More options"), picks Delete and confirms, and only then creates the new one, so a run leaves one routine. It deletes nothing else: the match is on the exact name, never a part of it. If the old routine cannot be removed within 35 seconds the run goes on creating anyway and ends as "unsure" (not "saved"), because an old copy may remain. The wake screen says "One with the same name is replaced." under the action.

Untested on the phone: the labels used for the menu and the delete buttons ("More options", "Delete automation", "Delete") are my best guess at Google Home's current screens, the same way the creation steps match text, and Home changes its screens. If a run stops while removing, the toast and `lastScreen` say where; the labels in `removeStep` are the place to fix. Not unit-tested (it is driven by Home's live screens).


### 1.4 An end-to-end wake test through Gemini, cited as 108/1.4

Owner, 2026-12-21: nothing tested the whole chain through Gemini.

"Test it through Gemini" on the wake screen (`WakeTest`): Jarvis types the starter words ("Activate listener", `RoutineTrigger.STARTER`) into the Gemini app and presses send through the Accessibility helper (`GeminiHandOff.sendInApp`; `armGemini` now honours `forceSend` for the app too, it only did for the web), then watches the wake log. `WakeCheck.verdict` (core-coach, `WakeCheckTest`) answers from the attempts logged since the start: **woke** (the whole chain works, and the Finish-setup row ticks by itself because the listener records the wake), **Active mode was off**, **reached Jarvis but did not start listening**, **Google sent a notification that did not say the phrase**, or **nothing reached Jarvis** after 45 seconds. Each has one calm line. It wakes Jarvis on purpose and says so above the button. It is blocked in Payment mode, with Accessibility off, or without the Gemini app.

What it does and does not prove: a "woke" proves Gemini ran the routine, Home posted its notification, and Jarvis's listener matched it and woke Active mode. It does not prove Google's own voice recognition of "Hey Google" (a typed command goes through Gemini, not the microphone), so the spoken test on a locked phone stays. A "nothing reached Jarvis" can also mean Gemini treated the typed words as a question and not as the routine's starter; the log cannot tell those apart. Not yet run on the phone.
