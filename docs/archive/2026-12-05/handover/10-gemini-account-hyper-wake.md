# 10. Gemini account, two Gemini buttons, hyper mic mode, hand-over by voice and the hurdle note

> Moved ([36](36-gemini-handoff-only-in-gemini-tab.md) 2.1, 3.1): the two Gemini buttons of the bar (mic, app/web switch) and Gemini Live in the three dots are gone from the chat; Gemini Live and Dictate are on the Gemini tab, the app/web choice is the Settings switch only. A hand-over by voice queues and offers the Gemini tab.

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `10/x.y` in commit messages, tests and the other handover pages it touches. **A heading marked `> IN PROGRESS` is a placeholder: its text is not true yet.** The marker is removed only when the section describes what the code does. Someone working in parallel claims their own numbers and adds their headings here (or on their own page).

Plan (2026-11-29, kept outside the repo). Findings that drive it:
- The edit lane had no way to note a hurdle: the model misused `mark` and wrote a "partial" result on an unrelated routine, with no `said` Event and nothing queued for Gemini.
- Gemini web opens as the account in the link: `gemini.google.com/app?authuser=<email>` redirects to `/u/N/app` for that account (tested on the Pixel). The Gemini app cannot be pointed at an account by any intent extra (tested: none, `authAccount`, `account`, `EXTRA_EMAIL` all opened the default account).
- A Wake-button voice talk that says "take this to Gemini" called no tool: nothing was captured or queued, and nothing opened Gemini.

## Step 1: hurdles and new facts go to the tray (edit lane)

### 1.1 The `note` edit tool
`EditTools.note(why)` (`core/memory/EditLane.kt`), offered last before `offload`. `EditLane.decide` turns it into `EditPlan.Note(why)` (like `offload`, it is called alone). `Memory.note(...)` (called from `editFirst`): `capture(text, source, idWhenQueued = true)` saves the words as an Event `said` first, then `addToTray(text, source, "kept: <why>", ["kept on the phone as said; Gemini files it"], eventId)`, then `refreshWorkingSet()` when the Event was written (so Today's "Said lately" shows it; one graph read, no model request). The answer is the phone's own: "Saved, and queued for Gemini to file." (or, when the graph could not be reached, that it is saved on the phone and will reach memory later). No result Event is written and no card is shown; the "Gemini first" bar counts it as waiting, and one tap sends it with the rest.

### 1.2 `HOST_EDIT`: something new is `note`, never `mark` (no vocabulary)
`SkillParts.HOST_EDIT` lost the line "The user's words are saved by the phone: you do not save them" and gained one **defined by the situation, not by words** (the understanding is the model's, in any language, and no kinds of content are named, so Gemini stays free to decide later what a note is): if they are telling you something new (not a change to a CANDIDATES item, not a question, not small talk), call note; mark only when they say how an existing item went. The tool description of `note` says the same. A test asserts that neither text contains the word "hurdle". The EDIT lane stays inside its 5,000-character budget (`SkillKitTest`).

### 1.3 Tests, and the stray "partial" result
`EditLaneTest.aHurdleToNoteIsSavedAsSaidAndQueuedForGeminiAndNoResultIsWritten` (one model request, one `said` write, no result write, one tray item whose why is "kept: ...", nothing opened) and `theNoteToolIsOfferedAndMarkIsLimitedToHowSomethingWent`; the tool-list assertion in `theLanesPromptIsSmallAndHoldsNoQueriesOrShapes` now includes `note`. **Not done:** the existing wrong result on the kitchen-cloths routine (an Event `partial` keyed `<routine id>|2026-11-29`, titled with the spoon-washing words) is still in the user's Aura database; repairing it is a write there and waits for the user's explicit OK. Not seen on a phone yet.

## Step 2: the Gemini account

Decided after the adb test on the Pixel (2026-11-29): ask for the **email**, not a number. `gemini.google.com/app?authuser=<email>` works (Gemini redirects to `/u/N/app` for that account); the numbers follow the browser's sign-in order, which changes. The code already built `authuser=<email>` links (`GeminiLinks.kt`, only file allowed to write a Gemini address); nothing there changed.

### 2.1 The email decides the account (web)
`SettingCatalog` has a new entry `gemini-account` ("Gemini account", place "Gemini app", on Essentials by default): it shows `settings.webEmail()` or "Not set", a tap opens the Google users screen. (The guide that was here was removed: see [11](11-accounts-and-hyper-fix.md) 6.3.) `GeminiHandOff` still builds the web link from `webEmail()`. No numeric setting exists.

### 2.2 The guide that asks for the email
Removed (11/6.3): people know their own email, and `authuser=<email>` picks the account. There is only an email field (Accounts and the Essentials row).

### 2.3 The Gemini app: opens the app and checks which account it is on
The Gemini app cannot be told which account to use: tested on the Pixel with no extras and with `authAccount`, `account` and `android.intent.extra.EMAIL`, all opened the default account (a `VIEW` of the Gemini address with the app's package does not resolve). So after Jarvis opens the app it **checks**: `GeminiAccountWatcher.kt`, a second accessibility service (own entry in the manifest, `res/xml/gemini_account_watcher.xml`: `packageNames` limited to the Google app and the Gemini launcher package, `canRetrieveWindowContent` and `canPerformGestures` true; the existing `AppWatcher` is unchanged). `GeminiHandOff` arms it (`GeminiAccountWatcher.arm`) when it opens the app (target APP, or the default when the app is chosen and installed); it works only for `GeminiAccountCheck.WINDOW_MS` (60 s) after that. In the window it finds the Gemini chat toolbar by its view id, taps the picture once with a gesture at the toolbar's right end (the picture has no label and no click semantics), reads the one email shown in the account panel, presses Back, and posts a notification with the verdict. `core/memory/GeminiAccountCheck.kt` (shared, tested in `GeminiAccountCheckTest`) finds the email in the texts and words the verdict (match, mismatch with "switch account", not set, or "could not check": a failed read is never an OK). Nothing read is kept; the log has only the verdict's type. The user turns the service on in Accessibility settings (a row on the Gemini app screen opens them). **Not seen working on a phone: the tap position and the toolbar id come from one dump of the Gemini screen; Google can change either.** If the service is off, the app opens and says it uses the account selected inside it.

## Step 3: two Gemini buttons in the banner

### 3.1 `HandOffHost` target (web, app, default)
`GeminiTarget { DEFAULT, WEB, APP }` in `HandOff.kt`. `HandOffHost.handOff(prompt, interactive, target)` and `openGemini(interactive, target)` take it (default `DEFAULT`); `Memory.copyWaiting(interactive, target)` passes it on, and `JarvisViewModel.openGeminiNow(target)`. `GeminiHandOff.target(t)`: WEB is the browser at `GeminiLinks.chat(email)`, APP is the Gemini app, DEFAULT is the old rule (the "Open Gemini in the browser" setting). APP with the app not installed answers "The Gemini app is not installed on this phone. Use Gemini web." and opens nothing. Every other caller (the hand-off card, the composer's Gemini button, notification taps, wake follow-ups) keeps `DEFAULT`. **Since 11/6.1 and 14/9 no caller passes `WEB` or `APP` at all**: every hand-off uses `DEFAULT`, which follows the `handOffInBrowser` setting (the chat bar's app/web switch flips it). The two values and their branches in `GeminiHandOff` are kept but unused ([26](26-handoff-audit.md)).

### 3.2 `GeminiBar`: "Gemini web" and "Gemini app"
**Removed by 11/6.1 and then 14/9:** there is no `GeminiBar` and no pair of buttons any more (`AccountsGuardTest` asserts it); the top bar has a microphone button and an app/web switch, and "Send what is waiting to Gemini" is in the three dots. What follows is how it was.

`ChatScreen.kt` `GeminiBar`: the title and hint stay on the first row; a second row has two equal `AppButton`s, "Gemini web" and "Gemini app" ("Copy, open Gemini web/app" while items wait), Primary while something waits and Secondary otherwise. The app button's reply says which account the app uses.

### 3.3 Tests
`OffloadTest.theWebAndAppButtonsEachCarryTheirTargetAndTheDefaultIsUnchanged`; the fake hosts (`Fakes.kt`, `OffloadTest`) take the new parameter and `FakeHost` records the targets. Not seen on a phone.

## Step 4: hand over to Gemini by voice

### 4.1 The `hand_to_gemini` voice tool
`Tools.HAND_TO_GEMINI` (offered only when memory is on; `topic` in their words) -> `Memory.handToGeminiFromVoice` -> `handToGeminiNow`: the words are saved as `said` (`capture`, queued if offline), added to the tray ("discussion: handed over by voice"), then `copyWaiting(interactive = false)` copies the whole bundle and posts the "Open Gemini" notification. **It does not open Gemini by itself**: during a talk the app is not in front and Android may refuse a background start, so the tap is the user's. The result tells the voice model to say Gemini is NOT open yet, to tell them to tap the notification and to end the conversation. A phone that cannot open Gemini, or an empty topic, answers with an error and never claims a hand-over. Cause it fixes: a Wake-button talk that said "take this to Gemini" called no tool, so nothing was captured or queued. **Changed by 16/6.3:** with the inbox wall on (the default) and a talk going, the tool only keeps the words on the talk (`withTalk`) and the hand-off happens when the talk ends (`handOffTalk`); the path described here (`handToGeminiNow`, saving as `said`, the tray, the notification at once) is what runs with the wall off or with no talk object, and behind the wall `capture` saves nothing, so the words travel in the prompt and in the talk's or the typed chat's Capture ([26](26-handoff-audit.md) A1 and A4).

### 4.2 The voice prompt rule
The tool's description and one line in `Jarvis.systemPrompt` (memory on): when the user says "take this to Gemini" or wants something only Gemini can do (deep research, long documents), call `hand_to_gemini` (a long talk by itself is no reason to hand over: 16/2.3), follow its result, and never say Gemini is open or that something is handed over before the result says so.

### 4.3 Tests
`OffloadTest`: a spoken hand-over saves the words as said, copies one bundle with `interactive = false`, leaves nothing waiting and remembers the hand-off; a phone that cannot open Gemini never claims one and an empty topic is refused. Not seen on a phone.

## Step 5: hyper mode and three icons

### 5.1 State: `ActiveMode.hyper` and the derived Off / Active / Hyper mode
`ActiveMode.hyper` (prefs `jarvis_active`, key `hyper`, default off); `listensAlways` = hyper or voice commands set to always; `wakePauseReason` returns null in hyper (no battery, Battery Saver or quiet-hour rests; the checks for speaking stay). `enum ListenMode { OFF, ACTIVE, HYPER }` with `next()` (off, active, hyper, off) and `of(running, hyper)`: a stopped service is off whatever was saved. `Settings.hyper` is the Android handle.

### 5.2 Service: listen with no rests, wake on the lock screen, wake lock, notification
`ActiveModeService.refreshWake`: in hyper the phrase listener runs whatever the voice-command setting says (needs the speech model; without it the state says so), never rests, and `holdWake` keeps a `PARTIAL_WAKE_LOCK` (`jarvis:hyper`, taken for 15 minutes at every look, which repeats about every 5, released when hyper stops, the listener stops or the service dies) so the CPU hears the name with the screen off. The idle line says "Hyper: say Jarvis any time". `WAKE_LOCK` is in the manifest. The wake phrase already works on the lock screen (`wakePhrase` does not use the locked check); `speakWhenLocked` still governs Jarvis speaking up on its own. A microphone foreground service cannot be started from the background on Android 12 and newer, so hyper, like active mode, comes back after a reboot or a kill only when the app is opened (`MainActivity.onResume` restarts the service). **Not seen working on a phone, the lock-screen wake and the battery cost included.**

### 5.3 The tri-state switch and the Essentials row
`ActiveSwitch` has `mode`, `cycle()` (the chat bar icon: off, active, hyper, off) and `choose(mode)`; `setHyper` turns hyper on or off (asking for the microphone and notification permissions first when the service is not running, and calling `ActiveModeService.refreshWake`); turning active mode off also turns hyper off. The Essentials `active-mode` row is now a three-way choice (Off, Active, Hyper).

### 5.4 Three icons: grey, solid green, solid red
`UiKit.kt`: `IconTone` gained `Green` and `Red` (solid fills `Ui.Ok` and `Ui.Bad` with `Ui.Background` as the icon colour, so both themes keep their contrast; no colour of its own). `ActiveIconButton(mode, onNext)`: off is grey with the person struck through (`OffPersonIcon`), active is solid green with the person (`ActivePersonIcon`), hyper is solid red with the person and sound waves (`HyperPersonIcon`); each has its own spoken label. `ChatBarGuardTest` asserts the three tones, icons and mappings.

### 5.5 Tests
`ActiveModeTest` (hyper off by default; listens all the time with no rests; the icon cycle and the stopped-service rule), `ChatBarGuardTest`. The phone side (service, wake lock, switch) has no unit test.

## Step 6: journal asks and Gemini's consent to read it

Decided with the user (2026-11-29): the phone never guesses that something is a journal entry, and Gemini never reads the journal without asking. Visibility (private or normal) is the user's choice each time, so Jarvis asks. Vault stays something only the Journal screen can create.

### 6.1 The phone asks "journal entry?" instead of guessing
When the edit lane's model calls `journal`, `Memory.applyCalls` writes nothing: the words and mood become a `JournalAsk` in `Memory.journalAsk` (kept in `MemorySettings.journalAskJson`, so a restart does not lose it) and the reply asks. Typed: `ChatScreen.kt` `JournalAskCard` under the Gemini bar with **Private**, **Normal** and **Not a journal: just keep it**. Spoken: the reply is one sentence asking the same, and the voice tool `save_journal` now has a required `visibility` parameter: the model must ask and pass their answer; without it (or with `vault`) the tool answers "Ask the user whether it should be private or normal" and saves nothing. The check for the visibility comes before the connection check.

### 6.2 The visibility is the user's answer
`Memory.answerJournalAsk(choice)` (`answerJournalAskAsync` from the screen): Private or Normal writes the entry with that visibility (words as said, no raw copy; `journal()` now accepts `normal`, and refuses `vault` from anywhere but the Journal screen); Not a journal keeps the same words as a note (`keepAsNote`: saved as said, queued for Gemini). A refused write (memory not connected) keeps the question so the person can answer again.

### 6.3 Gemini asks before reading the journal, each conversation
The Gemini skill text (`SkillParts`): `filing.journal` starts with CONSENT FIRST (before reading any journal entry in a conversation, ask once whether it may read the private and normal entries; read only after a clear yes; do not remember the answer; vault only if they ask); `ask.journal` asks private or normal before writing an entry and reads `JOURNAL 2` only after the yes; the journal parts say `visibility private|normal|vault`. `SKILL_VERSION` is now 7 and `docs/v3/gemini-skill.md` was regenerated: **the user must paste the new text into Gemini** (the Gemini app screen says when its copy is older). `PromptGoldenTest` is pinned at 7; the phone lanes' hashes did not change.

### 6.4 Tests
`EditLaneTest` (a journal request waits for the answer, then is written with the chosen visibility and no raw copy; Private; Not a journal becomes a queued note; nothing waiting; a refused write keeps the question), `VoiceJournalTest` (the voice tool needs the answer and refuses vault), `JournalTest` (message), `GeminiSkillTest`, `PromptGoldenTest`. Not seen on a phone.

## Step 7: close-out

### 7.1 The other handover pages (02, 03, 04, 05, 06, 08) and the README row
Pages 03 (the `note` tool, the journal question), 04 (the guide screen, the bar's two buttons, the three icons), 05 (hyper mode, `hand_to_gemini`), 06 (the new prefs keys `hyper`, `journal_ask`), 08 (decisions and what is not verified) and the README row for this page carry one short paragraph each, pointing here. Also fixed on the way: `EditCandidates` used `putIfAbsent`, which the iOS targets do not have (they compile again), and page 07 named `tests/memory/Fakes.kt` without its `tests/` prefix.

### Not seen on a phone yet (read this first)
The account check (2.3: the tap and the toolbar id), the two bar buttons, the spoken hand-over, hyper mode (lock-screen wake, battery), the three icons and the journal card are built and unit-tested where they can be, installed on nothing yet. The wrong "partial" result written before step 1 is still in the user's Aura database.

See also [11](11-accounts-and-hyper-fix.md): the service of 2.3 is now the "Jarvis Gemini helper" (it also types, switches to Task and starts Gemini Live), its configuration gained `flagReportViewIds` (view-id lookups failed without it), and Accounts holds the rows 2.1 and 2.3 describe.

> Update (page [13](13-gemini-experiments.md)): the helper's account check is still after typing in the app (13/6.1 moves it first); on the web the check runs before anything is typed.
