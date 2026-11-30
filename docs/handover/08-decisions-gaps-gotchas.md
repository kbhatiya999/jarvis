# 8. Decisions, gaps, unverified, and traps

## 1. Decisions that shaped the code (newest last)

| Date | Decision | Where it shows |
|---|---|---|
| 2026-11-18 | iOS is on hold; Android only; `shared/` stays multiplatform and the iOS targets must keep compiling | [AGENTS.md](../../AGENTS.md); `ios/` untouched |
| 2026-11-27 | the bridge and SurrealDB are removed (parked); memory is a Neo4j Aura graph plus a skill | `core/GeminiBridge.kt` leftover, `docs/v3/04-stalled-ideas-details.md` |
| 2026-11-28 | v3: the PARA-close schema; the Android app is a thin client (router, local skill runtime, hand-off); standing wellbeing reminders removed on Android; reminders come from the graph | `docs/v3/00-spec.md`, `06-para-schema.md`, `core/Reminders.kt` (legacy) |
| 2026-11-29 | **one UI kit**: solid buttons and cards only, colours only from theme roles; white default theme with custom skins; a curated **Essentials** page where a setting is drawn once and shown in two places | `app/UiKit.kt`, `Theme.kt`, `SettingControls.kt`, the guard tests |
| 2026-11-29 | Gemini opens in the browser by default; a Google user is an **email** (`authuser=<email>`), never `/u/N`, used only to open Google websites | `GeminiLinks.kt`, `MemorySettings.googleEmail(s)` |
| 2026-11-29 | up to 5 keys per provider used in turn (rest on limit, rotate); a curated model list; providers with one small shared allowance are greyed out | `MemorySettings` key functions, `ModelCatalog.curated`, `providerGreyedOut` |
| 2026-11-29 | loudspeaker echo: put the phone on the call audio path while the mic listens | `app/CallPath.kt`, `AndroidAudio.kt` |
| 2026-11-29 | **offload first**: Gemini (skill in the app/web) is where deep work goes; the phone keeps a visible tray, reminds, tracks and stays on top of what it handed over | `Offload.kt`, `Memory` tray functions, `GeminiBar`, `HandOffCard` |
| 2026-11-29 | **the skill in parts**, lanes per purpose, templates shared by code and text, Gemini = the union (version 5) | `SkillParts/Kit/Text`, `Templates`, [docs/v3/09](../v3/09-skill-parts-and-lanes.md) |
| 2026-11-29 | **the edit lane** replaces the classifier: one cheap request reads a request into a typed tool call, the phone writes; deep work only is offloaded | `EditLane.kt`, `Memory.editFirst` |
| 2026-11-29 | quiet by typing and talking (`quiet_until`, `go_quiet`); chat bar icons (search, active mode blue, quiet amber) | `Tools.kt`, `UiKit.kt`, `ChatScreen.kt` |
| 2026-11-29 | **"Everything on this phone" is locked** (code `POWER_CODE`, greyed out and off by default); **"You handle it yourself" removed** (read from kb's answer "no option for you handle it yourself"; confirm if wrong) | `MemorySettings.unlockPower/lockPowerOnce`, `SettingControls.kt` |
| 2026-11-29 | **the journal lives in the graph and Gemini alone sorts it**: entries are written by the phone with no model (Journal tab, a typed "journal ..." in the chat, `save_journal` by voice); no phone lane carries the sort rule; vault entries are typed only and never counted or sorted | `SkillPart.geminiOnly`, `Memory.journal`, [09](09-journal-today-screens.md) |
| 2026-11-29 | the bottom bar is **Chat, Today, Wake, Journal, Settings**; Wake wakes Jarvis from any screen like "Jarvis wake up" (and sleeps it while awake) | `UiKit.BottomBar`, `WakeButton.kt`, `WakeAction` |
| 2026-11-29 | **the handover is part of every change**: a plan numbers its changes x.y, the handover gets a placeholder per number before any code, and the doc is updated in the same commit | [AGENTS.md](../../AGENTS.md), [09](09-journal-today-screens.md), `HandoverGuardTest` |

Standing principles from the owner: no keyword rules or commands (a model understands plain words); nothing is claimed saved unless the tool or the graph said so; private and vault nodes never reach a third party unasked; free API limits are the scarce resource, so prefer no model, then one cheap request, then Gemini; setup lives in the app and Tilt, never auto-open URLs; the app links only to pages where the person acts, never to documentation.

## 2. Not built (planned or discussed)

- **Exact-time reminders (fixed by [12](12-speaking-limits.md) 4.1).** The edit lane now arms an exact timer for a reminder; it ignores every limit and also "quiet until" (it is the person's own request). Left: the graph step is not marked acted after the timer says it.
- **Journal extras** (the journal itself is built, [09](09-journal-today-screens.md)): valence, energy and frustration on an entry and the signals behind them, tags, the evening prompted entry, a mood line over the weeks, the weekly review, search beyond a word filter, a typed "journal ..." with offload-first off (the ANSWER lane has no journal part; the Journal tab and voice work in both modes).
- **Today extras**: appointments cannot be ticked or moved (moving one means changing its start; no template does that), and "Later" moves a step, not a deadline.
- Part B of [docs/v3/08](../v3/08-gemini-first-and-takeover-plan.md): leashes and the capability ladder, mood signals and proposals (the journal as `Event type 'journal'` sorted by Gemini is built), taking over the phone. Doc 08 section 11 has five open questions for the owner.
- A nudge when something waits too long in the Gemini tray; answers from the working set with zero models; a tray protocol with `handoff_done` markers; scheduled Gemini actions.
- WhatsApp caller announcement: probably possible through the existing notification listener, but the call notification's contents are not known and the listener's promise ("only Google apps, nothing stored") would change; probe first.
- Named queries shared by the prompt and `WorkingSetReader.QUERY`, with a test that compares them on a seeded graph.
- Convert as its own Gemini skill; prompt shrinking beyond the lanes (section gating inside a lane).
- `Intent`, the classifier and `handleHere` were deleted; nothing references them. `Reminders.kt` and the bridge are the remaining dead weight.

## 3. Written and tested, but not seen working

Nothing from 2026-11-29 has been reported back from the phone. In particular: **the Journal tab, the five-slot bar and the Wake button (their icons and layout were never seen), Today's ticks, Later and message bar, `show_screen`, the voice model actually calling `save_journal`, and Gemini sorting an entry with the version 6 skill (27,317 characters; the owner has to paste it first)**, and every UI change (icons, cards, buttons, Essentials, themes, locked switch), the loudspeaker echo fix, `authuser=<email>` on gemini.google.com, key rotation against real providers (only fakes), the curated list (a judgement), **the edit-lane and wake prompts with a real model** (only fake models and a real Neo4j for the statements), Gemini taking the 23,595-character skill and the 37,043-character convert variant, Gemini working a long numbered bundle, Android 14 opening Gemini from the background, background alarms with the new wake lane. iOS targets were not compiled after these changes (`tilt:ios-build` not run, per the hold; `commonMain` uses no JVM-only APIs, to be confirmed by a build).

## 4. Traps (each cost time once)

**Environment**
- macOS has BSD `sed`: no `\b`, `-i ''`; edit multi-line code with Python or perl.
- A skipped live test looks like a pass; check testcase times. Gradle may not pass environment variables to a reused daemon: use `--no-daemon`.
- `mise run test` and `lint` use `--no-daemon`; first runs are slow.
- A release APK is not debuggable (no `run-as`); the app's own log file is the evidence.
- Aura Free allows one instance: "a new empty database" deletes the only one. Back up (`MemoryErase` gates). Aura's MCP returns no counters and cannot return datetimes (wrap in `toString`).

**Kotlin and tests**
- Kotlin raw strings read `$`: the skill text uses `§`; `SkillParts.part()` swaps it.
- Jarvis is a process singleton in tests (`Jarvis.setUp(FakePlatform())`): state leaks between tests; helpers must reset settings (`clearWaiting()`, `quietUntil = 0L`, ...). A test method that returns a value from `runBlocking` fails JUnit discovery: use `runBlocking<Unit>`.
- `Jarvis.scope` is bound to `Dispatchers.Main`: `scope.launch` in code under test fails in unit tests ("Module with the Main dispatcher had failed to initialize"). Do the work inline or in the caller's coroutine.
- `FakeChat` answers in order and throws "the script ran out" when empty; a request that makes one more model call than the script has looks like a model failure.
- `capture()` returns null when the write had to be queued (so a hand-off's `captured=` never names an Event that is not in the graph); pass `idWhenQueued = true` when queued writes follow in order (the edit lane's `remind`).
- `Offload.applies` is false for a wake; the wake lane has no `escalate` tool.
- The tests set `settings.powerful = true` directly; the lock is in the UI (`PrefSwitch(locked)`) and one migration (`lockPowerOnce`), not in the setter.
- `FakePlatform.now` is one clock shared by every test in the run (the `Jarvis` singleton keeps the first platform): a test that moves it must put it back in a `finally`, or key rest and quota timers in other tests shift and they fail at random, in a different test each run (this broke `KeysTest` and `MemoryTest` once). A full run must be repeated with `cleanTestDebugUnitTest`; a cached success proves nothing.
- `Memory.journal` and the Today actions answer "not connected" and write nothing unless `settings.graphReady` is true: set it in a test that expects a write.
- A voice tool that launches work (`save_journal`) cannot reach its asynchronous branch in a unit test (`Jarvis.scope` is the Main dispatcher): check what can be checked at once (`journalBlocker()`) and test the logic in `Memory`.
- `LiveNeo4jTest.runAll` is at the JVM's method-size limit ("Method too large" shows as an internal compiler error): add live cases as methods of their own (`journalCases`).

**Compose and UI**
- A composable that shows a setting must call `settings.live()` or it keeps drawing the old state.
- Never write a colour, a border, a Material button or a card in a screen (the guard tests fail the build); add to `UiKit.kt`.
- Every Google address goes through `GeminiLinks`; never `/u/N`.
- A `when` branch may not end with a trailing comma (the error reads as a type mismatch two lines up).
- The journal's words must not enter the working set, the catalogue or the word index (`WorkingSetTest.theJournalIsOnlyCountedAndNeverRendered`, `JournalTest.theWordsOfAnEntryNeverReachAModelsPromptOrTheWordSearch`); keep it so when adding anything that reads the graph for a prompt.
- The Wake button is not a tab: nothing may route it through `onSelect` (`BottomBarGuardTest`).
- `PromptParts.sections` finds the prompt's sections by their headings (and `CallLogTest` checks it): rename a heading and the Model calls screen mislabels.

**Prompts and memory**
- Changing any part changes the golden hashes and, if it is in the Gemini text, the generated doc and the version; do all three together ([03](03-skill-and-prompts.md) section 9).
- `Router`'s HEAVY -> hand-off rule (toggle off) is older than the edit lane and still applies to the wake, deep and classic paths; with the lock on it is the intended behaviour, but do not assume a typed request reaches it.
- Appointments have no id in the working set: the edit lane cannot move one (it can move wants, tasks and planned steps), and Today shows them read-only.
- `until_ms` is a hidden argument of `postpone` for taps on Today; it is not in the schema a model sees, so a model cannot pass it.
- A phone lane never carries a `geminiOnly` part (`SkillKit.Spec.include`): adding such a part changes the Gemini hashes and version and nothing else (the golden test proves it).
- Marking an item done or skipped also ends its planned step (`EditWrites.mark`): a test that expects exactly one write for a mark on an item that has a planned step will see two.
- The edit lane's answer text is made by the phone, not the model: change `EditWrites` to change the wording.
- Writes by the phone carry `by: 'phone'` (capture) or `'phone-skill'` (edit lane and phone runs); Gemini's carry `'gemini:<version>'`. `checkHandOffs` ignores anything whose `by` starts with `phone`.

## Changed by page 09 (journal, Today actions, Wake)

- **09/4.2** done: this page (decisions, not built, not verified, traps).

## Added by page [10](10-gemini-account-hyper-wake.md) (2026-11-29)
- **Decisions:** the Gemini account is an email, not a number (numbers follow the browser's sign-in order); the Gemini app cannot be pointed at an account, so Jarvis checks which one it opened (accessibility, 60 s after it opens the app); journal entries are never guessed (Jarvis asks Private, Normal or Not a journal) and Gemini asks before reading the journal, each conversation; hyper mode listens all the time with no rests.
- **Not verified on a phone:** the account check (tap position and toolbar id come from one dump), the two bar buttons, the spoken hand-over, hyper mode (lock screen, battery), the icons, the journal card.
- **Traps:** a background start of Gemini is refused by Android, so a spoken hand-over is a notification tap; the iOS targets do not have `putIfAbsent` (shared code must not use it).
- **Open:** the wrong "partial" result on the kitchen-cloths routine (key `<routine id>|2026-11-29`) is still in the user's Aura database; repairing it waits for their OK.

## Added by page [11](11-accounts-and-hyper-fix.md) (2026-11-29)
- **Decisions:** accounts live in one Accounts area (Settings, the three dots, Essentials), keys left Models; the Gemini email is typed in its Essentials row; the Gemini app extras (type, Task, send, Live, open chat) need the "Jarvis Gemini helper" and are off by default; Share to Jarvis keeps an answer as a note.
- **Traps:** an accessibility service only sees view ids when its configuration has `flagReportViewIds`; Gemini's chat screen has unlabelled and non-clickable controls (Task, the picture), so the helper taps by position; `putIfAbsent` is JVM-only (iOS targets).
- **Not verified on a phone:** Accounts, the helper's steps, the share target, Live.
