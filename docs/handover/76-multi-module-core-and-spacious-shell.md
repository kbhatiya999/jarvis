# Plan 76: Multi-module core and spacious swappable shell

Plan source: `.scratch/round1-architecture-audit.md`, `.scratch/round2-blueprint.md`, `.scratch/round3-final-plan.md` (local, git-ignored). Order: A2.0 guards first, then A2.1 to A2.4, then A5. Nothing here changes what the app does until A2.2.

## 76/1.1 A2.0 Guard tests read app sources through one helper

Tests only; the app behaves exactly as before.

- **`tests/AppSources.kt` (`AppSources`):** the one place guards learn where the app's sources are: `main`, `javaRoot`, `kotlinDir`, `manifest`, `res`, `assets`, `kotlinFiles()` (recursive scan of every app `.kt` file) and `file(name)` (finds NowScreen (removed in 84/9.1) anywhere under `kotlinDir`; a missing name returns the direct path so a guard can assert a file is gone; two files of one name in different packages fail loudly).
- **Re-pointed:** every guard and test that read `../app/...` (39 test files: `QueueStripGuardTest`, `SettingsLayoutGuardTest`, `ThemeGuardTest`, `BlockGuardTest`, `GeminiTabGuardTest`, `PlanAheadGuardTest`, `HandOffOnlyInGeminiTabGuardTest` and the rest) now goes through `AppSources`; no test hard-codes `../app` any more except the helper itself.
- **Flat listings made recursive:** `HandOffOnlyInGeminiTabGuardTest.screens()` and `SpeakGateGuardTest` use `AppSources.kotlinFiles()`; `ChatsGuardTest`, `FreeLlmGuardTest`, `BackupRulesGuardTest`, `GeminiLinksTest` take their app roots from `AppSources`.
- **`HandoverGuardTest`:** a code path written `app/<File>.kt` in a page now resolves to the file anywhere under the app's Kotlin sources.
- **Verification:** 1,487 tests, 0 failures, before and after (`:shared:testDebugUnitTest --rerun`; Gradle does not track the app sources or the handover pages as inputs, so a plain run says UP-TO-DATE). With NowScreen (removed in 84/9.1) and `QueueSheet.kt` temporarily moved into `app/.../ui/screens/`, every code guard still passed; only handover pages that hand-write the old full path or a `../../app/src/main/java/...` link failed (45, 46, 47, 52), which is the guard doing its job: a move must fix those pages in the same commit.
- **Trap:** `kotlinFiles()` includes files in sub-packages, so a new sub-package file is scanned by guards that scan everything (`ThemeGuardTest`, `AppButtonGuardTest`, `BlockGuardTest`). Name pins still need the file name to be unique across packages.

The queue guards (`QueueStripGuardTest`, `HandOffOnlyInGeminiTabGuardTest`) were only re-pointed here. Their rewrite for the pill and sheet is part of `76/4.1`, because a guard that asserts a pill and sheet that do not exist yet would fail the build.

## 76/2.1 A2.1 Extract `:core-persona` with persona unit tests

- **New module `core-persona/` (`:core-persona`, in `settings.gradle.kts`):** pure KMP (androidTarget, iosArm64, iosSimulatorArm64), depends only on `kotlinx-serialization-json`, no Compose, no Android API, no other project module. Same package names as before, so no import in `shared/` or `app/` changed.
- **Moved into it:** `core/persona/PersonaPlugin.kt` and `core/theme/ThemeSpec.kt` (a persona carries a `ThemeSpec`, so the theme spec had to move with the contract). Each file now has its own private `parseJson` (the one in `core/Json.kt` is `internal` to `:shared`; a second top-level function in the same file class name would clash, so it is file-private).
- **Wiring:** `shared/build.gradle.kts` has `api(project(":core-persona"))` and `export(project(":core-persona"))` in the iOS framework, so `:shared` stays the one umbrella; the app sees persona types through `:shared` as before. Checked by linking `:shared:linkDebugFrameworkIosSimulatorArm64`: the generated `JarvisCore.h` exposes `PersonaPluginRegistry`.
- **Tests (`tests/` prefix also resolves in `core-persona/src/androidUnitTest/...`):** new `persona/PersonaPluginRegistryTest` (18 tests: the two built-ins, resolve by id, the strict typed switch matcher incl. the 72-character cap, the loose voice matcher, pack import: refusals, id cleaning, fenced JSON, clamps, theme token filtering, prompt/gif/uiCopy rules, confirmation lines) and `ThemeTest` (10, moved from `:shared`). Two deliberate source mutations (rotation clamp, 72-character cap) were each caught by a test.
- **Guards:** `HandoverGuardTest` resolves `core/...` and `tests/...` paths in `core-*` modules too. No other guard reads the moved files; guards that scan `shared/src/commonMain` (`ChatsGuardTest`, `FreeLlmGuardTest`) do not scan `core-persona`, which holds no chat or LLM code.
- **Pipeline:** `mise.toml` `test` runs `:core-persona:testDebugUnitTest` too and `ios:kmp` compiles `:core-persona` for iOS; `Tiltfile` watches `core-persona/src` for lint, test and the iOS check (a new `core-*` module must be added to those three places or its tests never run).
- **Docs:** `docs/ARCHITECTURE.md` (platform rules) and `docs/DECISIONS.md` (ADR-014).
- **Verification:** `:shared` 1,477 tests, `:core-persona` 28, `:freellm` 95, all 0 failing (`--rerun`); `:app:compileDebugKotlin`, `compileKotlinIosArm64` and `compileKotlinIosSimulatorArm64` for both modules, and the iOS framework link, all pass.
- **Built (2026-12-12):** `UiShellContract` (`UiShellContract.kt` in `:core-coach`: `WidthClass`, `ShellState`, `ShellIntent`, `ShellLayout`, the pill and the route helpers), tested by `UiShellContractTest`. The guard rewrites listed above are `76/4.6`; the queue levels are in `QueueView` (`WARM_COUNT` 5, `URGENT_COUNT` 10).
- **Trap:** adding a new `core-*` module needs its folder to hold a `build.gradle.kts` (the handover guard finds modules that way) and a line in `settings.gradle.kts`; no duplicate top-level file class names across modules (`JsonKt`, `ThemeSpecKt` ...) or the app fails to package.

## Locked order (Round 5, 2026-12-12)

`A2.4` (76/5.x) -> `A2.2` (76/3.1) -> plan 78 (`docs/handover/78-setup-and-auth-engine.md`, setup and auth engine) -> `A2.3` (76/4.1) -> `A3`, `A4` (plan 77) -> `A5` (76/6.1). Device gates, not assumed until proven on the phone: G1 Gemini skill accessibility run, G2 Google Home routine and "Verify wake", G3 unfolded inner-display dual pane. Full plan: `.scratch/living-world-final-plan.md` (local only).

## 76/3.1 A2.2 Presenters, `XState` and `XIntent` per screen

**Built (2026-12-12), not yet used by any screen.** `core-coach/src/commonMain/.../core/presenter/`:
- `Presenter<S, I>` base: `StateFlow<S>` and `onIntent(I)`; `Notice(text, revision)` replaces the `note`/`tick` counters (the same words twice still show twice).
- `CoachReads` (nowState, dayPlan, queueView, paraTree, journal, itemDetail, personas, activePersonaId, settingsBadges) and `CoachActions` (blockItem, `handOverBacklog`, selectPersona). `handOverBacklog` is the only door to Gemini and only `QueueSheetPresenter` calls it. `MemoryCoachReads` / `MemoryCoachActions` (`memory/MemoryCoachPorts.kt`) map each line to an existing `Memory` call.
- `Destination` (Stage, Broadsheet[TODAY|TALK], Landscape[STRUCTURE|REVIEW], Pensieve, Atlas, Settings[group], and the sheets ItemSheet, QueueSheet, PersonaSheet) with a text `key()`/`parse()`; `SpatialResolver` maps the old screen names (`Screens`) to destinations and decides overlay or beside for a sheet.
- Presenters: `WorldPresenter` (Go, OpenScreen, Back closes the sheet first then walks an 8-step trail, WindowChanged keeps place and sheet across the fold, Restore from `WorldState.snapshot()`), `StagePresenter`, `BroadsheetPresenter`, `LandscapePresenter`, `PensievePresenter`, `ItemSheetPresenter` (an id that is gone is `missing`, not a crash), `QueueSheetPresenter`, `PersonaSheetPresenter`, `AtlasPresenter`, `SettingsPresenter`.
- Surface names (owner, 2026-12-12): `Landscape` = PARA (areas, projects, resources, archive, mark reviewed); `Pensieve` = review and triage (triage, waiting, calendar, someday, three-stage weekly review; someday has no reader yet and is empty); `Journal` = a full page reached from the Atlas. `JournalPresenter` is the old journal search. Settings has the seven groups in this order: Gemini and Memory, Coaching and Voice, Models and Keys, Permissions and Phone, Look and Language, Privacy and Data, Help and Advanced, with Usage, Logs, Phone copy snapshot, Run setup again and Custom model entry inside the Advanced fold. `settingsBadges()` is filled by plan 78 (see [78](78-setup-and-auth-engine.md)).
- **Hand-over boundary for `76/4.1`:** the queue sheet keeps Process / Drop / Undo and a link to Gemini and Memory; the actual `handOverBacklog` call must sit only in the Gemini and Memory group (`HandOffOnlyInGeminiTabGuardTest`). Today `QueueSheetIntent.HandOver` exists in the presenter; `76/4.1` moves it to the Gemini and Memory presenter when it binds the screens.
- Tests: `PresentersTest.kt` in `core-coach` (20 tests, no Memory, no Compose). Mutation-checked on the queue sheet's empty-queue rule.
- Not done here, on purpose: binding any screen to a presenter and deleting the screens' direct `Memory` calls (that is `76/4.1`), Journal/Review/Chat write actions beyond block and hand-over, and the Stage events of `76/6.1`.

## 76/4.1 A2.3 `UiShellContract`, spacious default shell, new queue urgency levels

**Zero-button stage rule (owner rule, 2026-12-12):** the persona stage carries no manual control buttons ("Play MJ Quote", "Stage alert", "Shuffle GIF", dense chip rows). Animation and audio fire on `CoachStageEvent` signals (`Wake`, `TaskDone`, `Urgent`, `FocusStart`, `CalmRecovery`, `Speak`) and on natural gestures (tap for a pulse or quote, swipe up to move smoothly into the operational screen). At most one translucent primary action floats on screen; every vault and settings control lives inside the Persona avatar sheet. Full-screen animations must be seamless (no cuts between cues).

Carries: rewrite `QueueStripGuardTest` and `HandOffOnlyInGeminiTabGuardTest` in their own reviewed commit for the top-bar "N queued" pill and `QueueSheet` (pill shows the level; explicit hand-over buttons, Process, Drop/Undo and the split/failed/skill warnings live only in the sheet; Process is one tap from the pill when urgent; the sheet never opens itself and never opens Gemini unconfirmed; the old "no Popup/Dialog/zIndex" rule is replaced by "sheet only from the pill"), and update `docs/BEHAVIOR_SPEC.md` for the new urgency levels (red for overdue or hard-cutoff items, sync or auth failures, or 10 or more queued; gold for 5 to 9; neutral for 1 to 4).

## 76/4.2 A2.3 Spacious shell: one pane under 600 dp, two panes from 600 dp

`MainActivity.kt` draws one adaptive shell from `UiShellContract.layout` and the window width (`LocalConfiguration`). Narrow: the bottom row (`BottomBar`) and the queue sheet over the page with a tap-away layer. Wide (600 dp and up): a rail (`NavRail` in `UiKit.kt`, same slots: Chat, Now, Wake, Review, Structure) and the queue sheet as a second pane beside the page. The manifest gives `MainActivity` `configChanges` for `screenSize`, `smallestScreenSize`, `screenLayout`, `orientation` and `keyboardHidden`, so unfolding does not recreate it. **Deviation (ADR-017):** the phone keeps its bottom row because Wake lives there, and the window-size-class library is not added. Not verified on a device: the unfolded inner-display check (gate G3) is still to run.

## 76/4.3 A2.3 Seven Settings groups, collapsed Advanced fold, badges

`SettingsScreen.kt` shows the seven groups of `SettingsGroup` in order: Gemini and Memory (Sync, Connector, Skill, Automation, Google accounts, Memory), Coaching and Voice (Voice, Proactive, Limits, Google Home Automation), Models and Keys (API keys, Models), Permissions and Phone (Permissions), Look and Language (Languages, Appearance, Persona plugins), Privacy and Data (Privacy), Help and Advanced (Help, then a collapsed Advanced fold with Usage, Logs, Phone copy snapshot, Run setup again, Custom model entry). A group whose setup step needs doing again shows a number after its name (`SetupEngine.badges`). Self-check is on the Diagnostics page that Phone copy snapshot opens. Guarded by `SettingsLayoutGuardTest`.

## 76/4.4 A2.3 `GeminiMemoryPresenter` owns the hand-over

`GeminiMemoryPresenter` (`:core-coach`) holds `HandOver`; `QueueSheetPresenter` now has `Process`, `OpenGeminiMemory`, `Drop`, `Undo` and `Close` only (`CoachActions.dropQueued` and `undoQueued` are new). The app side matches: `QueueSheet.kt` never names a hand-over call, Process opens the Gemini tab, and the Open App, Open Web and Copy manually buttons that the old strip carried are on that tab. Tests: `PresentersTest` (hand-over, empty queue, sheet never hands over) and `HandOffOnlyInGeminiTabGuardTest`.

## 76/4.5 A2.3 `SetupScreen` text steps from `SetupRegistry`; the 20 setup pictures go

The 20 `setup_*.png` pictures (2.6 MB) are deleted and the Aura, connector, skill and test steps in `SetupScreen.kt` are text only (same titles and sentences; the Playbook still draws a picture when a step has one, and none does). The first write of this change was made by `agy -p` in its own worktree and reviewed and compiled here. The text moved into `SetupRegistry` in 76/7.4.

## 76/4.6 A2.3 Guard rewrites and `SpatialShellGuardTest`

`QueueStripGuardTest` (pill above the page, sheet only from the pill, no hand-over in the sheet), `HandOffOnlyInGeminiTabGuardTest` (the sheet allowance is gone; the presenter split is asserted), `BottomBarGuardTest` (the rail has the same slots), `StructureScreenGuardTest`, `GeminiTabGuardTest` and `SettingsLayoutGuardTest` (seven groups, the fold) are rewritten for the new shell, and `SpatialShellGuardTest` is new: only `MainActivity` compares `vm.screen`, it asks `UiShellContract` for the layout, the contract is pure and splits at 600 dp, and the manifest handles the fold. The queue levels of Rule 26 are in `QueueView` and tested in `UiShellContractTest`.

## 76/5.1 A2.4 Split `Memory.kt` into delegates and modules

Done in small commits (5.1 to 5.20; the last group moved with 76/5.19 and the module shape is ADR-015).

- **5.1 Model types.** `JournalAsk`, `JournalChoice`, `ItemChildTask` and `ItemDetail` moved out of `Memory.kt` into the new pure-KMP module `core-memory` (same package `com.kbhatiya999.jarvis.core.memory`, so no caller changes). `:shared` depends on it with `api` and exports it to the iOS framework.
- **5.2 Item mutations.** The item inspector's calls (`itemDetail`, `loadItemHistory`, `setItemHorizon`, `setItemNudge`, `setItemFit`, `setItemDue`, `markAreaReviewed`, `waitForItem`, `pauseItem`, `resumeItem`, `addProjectNextAction`, the private `runItemMutation`) now live as `internal fun Memory.<name>Impl(...)` extensions in `ItemMutations.kt`. `Memory` keeps each public member as a one-line forwarder with the same signature, so no caller changed. They stay in `:shared` for now: they use `Memory`'s settings, queue and graph, which have not moved yet.
- **5.3 Setup and operations.** Aura sign-in, the Gemini test of setup, export, backup and erase, convert, the Settings screen's calls and the key test moved the same way into `SetupOps.kt`. `Memory.BackupResult` stays nested in `Memory`.
- **5.4 Ask, route and capture.** `CaptureOps.kt`: the ask entry points, routing, typed-thread capture, `capture`, `captureTalk`, `changesReady`, `handOffReady`, `keepSaid`.
- **5.5 Working set and phone copy.** `GraphSyncOps.kt`: `recomputeView`, `setBase`, the patchers, phone-send and settle, `cleanPhoneCopy`, `withdrawChange`, `undoChange`, and the refresh of working set, catalogue and horizon.
- **5.6 Search, queue and model fallback.** `QueueOps.kt`: `searchHere`/`searchText`, `flushQueue`, `onNetworkBack`, `attempt`, `escalate`, `followUp`, quiet-until, the fallback order, `runLocal`.
- **5.7 Wake planning, day mode and anchors.** `WakePlanOps.kt`: wake rules, night sort, day mode (read, confirm, set by voice), today's slots, effective anchors, bands, saving the phone's anchors.
- **5.8 The living day.** `LivingDayOps.kt`: `dayInput`/`dayPlan`/`dayRipple`, ready cards and their acknowledgement, the sentinel deadlines, derived raises, the speak state and gate rules, the ask-window status, the sync-version wait and `admit`.
- **5.9 Cards, plan ahead, reviews and PARA.** `CardsOps.kt`: Today and Stuck cards, lookahead and what-if, suggestions, reviews, the PARA tree and reorganise calls, decide cards, future log, day close, the weekly report, backlog and `queueView`.
- **5.10 Queue hygiene and hand-over backlog.** `HandOverBacklogOps.kt`: clear synced, deadline shifts, failed writes, basics due, what waits for Gemini.
- **5.11 Attention and the proactive side.** `AttentionOps.kt`: the daily notice, delivered marks, band-end and morning candidates, `planNextWake`, the attention pick and trigger, readiness items, area health, weekly review stages, stale nudges, archive, dispatch.
- **5.12 Wake and talk lifecycle.** `WakeLifecycleOps.kt`: `wake`, `wakeNow`, `runWake`, talk outcomes, `talkEnded`, `talkInterrupted`, `replyFromNotification`, `conversationEnded`, the digest, `senseChanged`, quiet. Before moving it, six characterization tests were added at the end of `WakeTest` and run green on the unmoved code: every wake is counted (woke/silent tally), the morning look is not run twice in a day, a regular look does not run in the night window, no model answering is silent with a reason, plain words from a model with no tool are spoken as they are, and a band-end look with nothing open is silent without a model.
- **5.13 Voice item edits.** `VoiceEditOps.kt`: `voiceSetItemField`, `applyDirectKnobUpdate`, `pitchAttentionByVoice`.
- **5.14 Journal and screens.** `JournalOps.kt`: journal asks and choices, screen requests, `reorganiseByVoice`.
- **5.15 The voice model's functions.** `VoiceToolsOps.kt`: consult, rant mode, hand-off from voice (`handToGeminiFromVoice`), follow talk, read-ahead.
- **5.16 Now screen and unified voice/text helpers.** `NowActionOps.kt`: `nowState`, `blockItem`, quick capture, the voice commands, planning candidates, `setHorizon`, `handOffPlan`.
- **5.17 `rawGraph` private again.** `rawGraph` is `private` in `Memory.kt`; the Settings actions in `SetupOps.kt` reach the unwalled graph only through `Memory.settingsActionGraph()`. `WallTest` pins that `Memory.kt` names `rawGraph` three times (define, wall, hand over), that only `SetupOps.kt` calls the door, and only for the export/backup/erase/convert/schema helpers. Mutation-checked.
- **5.18 Blocker types out of heavy files.** No behaviour change, same package: `Candidate` → `Candidate.kt` (was in `EditLane.kt`), `WakeFeature` → `WakeFeature.kt` (the only part of `Wake.kt` that names `Memory`, so `WakePlan`, `WakeReason`, `WakePlanner`, `Senses` and the rest of `Wake.kt` are now free of it), `QueryResult` and `GraphException` → `GraphResult.kt` (was in `Neo4jClient.kt`). A word scan said `ContractCheck` and `LivingDay` named `Memory`/`Jarvis`; they only do so inside strings, so they need no change.
- **5.19 `:core-coach` created.** A compiler-driven move (a script moved every file whose name the compiler could not resolve, until the module compiled) took about 19,000 lines out of `:shared`: the pure engines (`NowPicker`, `SpeakPolicy`, `Ledger`, `ReadyChecks`, `Lookahead`, `Suggest`, `Climb`, `Reviews`, `WakeCandidates`, `AskWindows`, `ParaTree`, ...), `WorkingSet` and the other `local/` copies, `Wake`/`WakePlanner`, `Talk`, `Rhythm`, `Prompts`, `Identity`, `Watchable`, `Tuning`. Same packages, so no import changed. What stays in `:shared`: `Jarvis`, `Memory` and its ops files, `MemorySettings`, `Relay`, `LiveSession`, `Tools`, `Chats` and everything that names them. Costs, on purpose: (1) every `internal` in `core-coach/` became public, since `:shared` calls them across the module line (tighten later when the callers move); (2) `Watchable.value` has a public setter; (3) a few `!!` where a smart cast no longer crosses the module (`dueMs`, `intention`, ...); (4) two seams: `ToolNames.STAY_SILENT` (so `Prompts` does not name `Tools`) and `PhoneRequest.TEXT` (so `QueueView` does not name `Memory`); `PendingHandOff` left `MemorySettings.kt`. Guards: `CoachSources.file(dir, name)` / `CoachSources.of(path)` find a file in `shared/` or `core-coach/`; `HandoverGuardTest` resolves `shared/...` paths in `core-*` modules too. Tests still live in `:shared` (they need both). `:core-coach` is wired into `settings.gradle.kts`, `shared/build.gradle.kts` (`api` + iOS `export`), `mise.toml` and `Tiltfile`.
- **5.20 ADR and `CoachReads`.** `docs/DECISIONS.md` ADR-015 records the module shape (no `:core-voice`). The planned `CoachReads` interfaces are not written yet: with `WorkingSet` and the engines now in `:core-coach` the first presenter reads them directly, so the interface is added by `A2.2` (`76/3.1`) only where a presenter needs data that still lives in `Memory`.
- **Left in `Memory.kt` on purpose:** every field and state holder (`var`/`val`), nested types, the companion, generic helpers (`tryEach`), and the Gemini hand-off surface (`openGemini`, `copyWaiting`, the tray), which guards pin by name. `lapsedHard`, `lapseSink`, `proactiveHost`, `nextWake` and `lastHandOffSyncVersion` stay there too. After cut 5 `Memory.kt` holds the state, the nested types (`QuietFor`, `RantUiState`, ...), `rantState`, `blockedNowIds`, the companion, the generic LLM helpers (`tryEach`, `asRefusal`, now `internal`) and the one-line forwarders; the bodies are in the ops files.
- **Still to do for 5.1:** when the graph, queue and settings state move into a module, `rawGraph` must go back to `private` behind that boundary and `WallTest` goes back to one owning file.
- **Pattern and trap.** Members the extensions need went from `private` to `internal` (`jarvis`, `now`, `graph`, `rawGraph`, `patchWs`, `patchCatalogue`, `projectedCatalogue`, `catalogueItems`, `capture`, `recordCapture`, `addToTray`, `schedulePhoneSend`, `FREE_TEST_MODELS`). `WallTest` (the guard that only the owner's Settings actions use the unwalled graph) now reads `Memory.kt` and `SetupOps.kt` together and still fails on any other file that names `rawGraph`. A forwarder with a lambda parameter must pass it on: the generator that split the file once dropped `done`, and the compiler caught it. A `val`/`var` without a modifier inside a moved range is swallowed into the function above it and becomes a global: check for top-level `val`/`var` in the ops files after a split (`lapsedHard` was one). Guards that read the memory as text now use `MemorySources.code()` (extension files first, then `Memory.kt`), and must name the `Impl` function (`fun Memory.refreshWorkingSetImpl(`), or they read the one-line forwarder and pass without checking anything.

## 76/6.1 A5 `CoachStageEvent` bus, stage motion and sound, full-bleed MJ shell

**Built (2026-12-12):** `StageKit.kt` in `:core-coach` (`CoachStageEvent` Wake, TaskDone, Urgent, FocusStart, CalmRecovery, Speak, Tap; the six pack purposes; `MotionTier`; `StageKit.cue` as pure rules; the `StageEvents` bus), tested by `StageKitTest` and guarded by `StageKitGuardTest`. **Emitters:** Wake (stage opens), Tap (gesture), Urgent (`StagePresenter` when the queue turns red), and TaskDone, FocusStart, CalmRecovery (76/7.1). Marking a task done by voice does not go through `Memory.tick`, so it has no cue.

**Zero-button stage rule** (see `76/4.1`) applies to the full-bleed MJ stage shell: no manual stage buttons, cues fire from `CoachStageEvent` and tap or swipe gestures, one translucent primary action at most, vault and settings controls only in the Persona avatar sheet. Later choreography (the "Living Newspaper" morph) is a separate item after A5 and is a future draft until the owner says to build it.

## 76/6.2 A5 `StageLevels`: mic and voice amplitude from audio we own

`StageLevels.kt` (pure, `:core-coach`) turns 16-bit PCM into a 0..1 level with a fast rise and slow fall; `MicHub` feeds the input level with each recorded chunk and `AndroidAudio` feeds the output level when it queues audio to play, so it needs no permission and no `Visualizer`. The output level leads the sound by the playback queue delay. Audio of the Gemini app after a hand-over is not seen. Tested by `StageLevelsTest`.

## 76/6.3 A5 Motion tiers Full, Reduced, Still

`MotionTier` Full, Reduced (default) and Still, chosen under Appearance, Stage (`MemorySettings.stageMotion`, `stageAmbient`). `StageEnvironment.kt` forces Still when the phone removes animations (animator scale 0) or Battery Saver is on. Ambient motion is off by default and never runs in Still. Tested by `StageKitTest`.

## 76/6.4 A5 Zero-button full-bleed `StageScreen`

StageScreen (removed in 84/9.1) (route `stage`, opened from Settings, Look and Language, Stage) is full-bleed with no button of any kind: a tap pulses the persona, a long press opens Persona plugins, a swipe up opens Today; TalkBack gets the same three as custom actions. A circle of the theme colour stands in for the persona: it scales with the mic and voice levels and plays the cue motion. Pack art, clips and the way onto the stage came in 76/7.1. Nothing has been run on a device.

## 76/6.5 A5 Procedural sound through `AudioFocus`, off by default

`StageSound.kt` makes a short quiet sine tone per event (no sound files). It plays only when the cue allows it (stage sounds on, no call, no voice activity), asks `AudioFocus` first and gives it back at once. The switch is under Appearance, Stage (`MemorySettings.stageSound`, off by default). Guarded by `StageKitGuardTest`.

## 76/7.1 A6 Pack activation, stage art and audio, remaining cue emitters, stage as portal

**Built (2026-12-13), not run on a device.**
- **A pack is a persona.** `PackPersona` (`:core-persona`) turns an installed manifest into persona JSON; `PersonaPacks.sync` rewrites `MemorySettings.installedPackPersonas` at start and after every install or removal, so every caller of `personaPluginPacks` (theme, coach prompt, voice switching, the persona sheet) sees it. A pack with a built-in's id (the bundled `mj`) lays its colours, coach style and lines over that persona; a pasted JSON persona still cannot take a built-in id. Persona plugins has Activate and Remove per pack.
- **Stage art.** `StageArt.kt` draws the active pack's still (9:16 preferred) full-bleed and, for a cue with a clip, the animated WebP (`ImageDecoder`, API 28+; loops in Full, plays once in Reduced, none in Still). On API 26 and 27 the clip's first frame or the still is shown, with a 250 ms cross-fade. `StageSound` plays the pack's `.ogg` for the cue's purpose instead of the tone, under the same rules. A persona without a pack keeps the circle.
- **Emitters.** TaskDone: `Memory.tick`. FocusStart: the Google Home routine wake (`ActiveModeService`); the app has no focus timer, so this is the nearest "routine window starts". CalmRecovery: Jarvis put to sleep by the person. The last TaskDone, FocusStart or CalmRecovery waits two minutes for the stage (`StageEvents.takePending`).
- **Portal.** With a persona other than the default on stage, opening the app from its icon starts on the stage (swipe up: Now; Back: chat), and the persona badge at the top of Now opens the stage. With the default persona nothing changes.
- Tested by `PackPersonaTest`, `StagePendingTest`, `StageKitGuardTest`.
- Trap (found on the emulator): `AndroidPlatform.jarvis` writes the persona theme, which is Compose state, so from a background thread it must post to the main thread; the first launch crashed otherwise.
- Trap (found on the phone): when the queue pill row shows it is the top of the screen, so it takes the status bar's room itself and the page below consumes that inset (`SpatialShellGuardTest`).

## 76/7.2 Stage portrait from the photo vault; no manual stage buttons on Now

- When the active pack has no still or clip, `StageScreen` shows the persona's photo vault portrait (`PersonaPhotoRotator`, cached or from the chosen folder) full-bleed; a filled pack replaces it. No motion on art in Still.
- "Play MJ Quote" and "Stage alert" are gone from Now. The "Done" button that closes the celebration line stays. Chat and `FullScreenPersonaAlertActivity` still have their own quote and shuffle buttons.
- Trap (found on the phone, unfolded): the stage is not a `Page`, so it needs its own `BackHandler`; without it Back left the app.
- Tested by `StageKitGuardTest`.
- Checked unfolded on the Pixel 10 Pro Fold (2026-12-13): left rail, queue sheet beside the page (its column is filled to the bottom), Back from the stage.

## 76/7.3 No manual stage buttons on Chat or the Stage Alert

"Play MJ Quote" and "Shuffle GIF" are gone from the persona card on Chat (ChatScreen (removed in 84/9.1)) and from the full-screen alert (`app/src/main/java/com/kbhatiya999/jarvis/FullScreenPersonaAlertActivity.kt`). Tapping the picture still shuffles it; the alert keeps Lock It In, Snooze and Dismiss. Guard: `StageKitGuardTest`.

## 76/7.4 Setup step text from `SetupRegistry`

Every Setup step's title, sentence and "Why?" text, and each part's note, live in `SetupRegistry.parts()` (`:core-coach`); `SetupScreen.kt` looks them up by key and adds only the fields, buttons, readiness and checks. Each part names the registry steps it stands for, and the overview adds "Needs doing again." from `memory.setupExpired()`, the list Settings badges, so `ReAuthTrigger` has one source. Done and waiting states still come from `SetupGuide`. This replaces the note in 76/4.5. Guard: `SetupRegistryGuardTest`.

## 76/7.5 Unfolded-screen faults: Stage crop, chat header title, settings search

- **Stage crop (`StageArt.kt`, StageScreen (removed in 84/9.1)):** the pack still and the borrowed photo-vault portrait (both `ContentScale.Crop`) now align to `Alignment.TopCenter`, so a 9:16 portrait does not lose the head on a near-square screen. Animated clips are still centre-cropped.
- **Chat header title (ChatScreen (removed in 84/9.1), `PersonaPluginsScreen.kt`):** `ChatScreen` measures the header width with `BoxWithConstraints` and passes `showLabel = maxWidth >= 380.dp` to `PersonaTopBarBadge`; narrower headers (such as ~355 dp beside the open queue pane) show the thumbnail only (keeping click and content description, falling back to the label if no thumbnail is cached) while 380 dp and wider keep the full badge.
- **Settings search (`SettingsScreen.kt`):** added `Stage` (`"stage"`), `Logs` (`"logs"`), and `Run setup again` (`"setup"`, clearing `setupHidden` on tap) to `SettingsSearchResults`. Guard: `SettingsSearchGuardTest`.

## 76/8.1 Stealth Mode

One switch, `MemorySettings.stealthMode` (off by default): the eye icon in the chat header and Settings, Privacy. No gesture. It is display only: stored data, prompts and graph writes are unchanged.

- **Titles:** Now, Review, Structure, Day plan, the item page, the chat, the queue sheet, `JournalScreen`, `GeminiTabScreen` (Sync), the memory pages (`MemoryPageScreen`, `MemoryScreen`, `ConvertScreen`), `JarvisScreen` (`CoachingLimitsScreen` routine adherence and AskWindow topics), and `SearchPane` results show "Task" (the removed Stealth mask) or hide/scrub the person's words (the removed Stealth mask, `maskedTitle` and `stealthScrub` in `AndroidPlatform.kt`). `stealthScrub` covers unsynced local sources too (pending `PhoneChange`s, `WriteQueue` items and set-aside writes, `fresh` captures, tray items, journal entries, hurdles, ask-window topics, intentions and migration candidates), and raw captured/tray words on Journal, Sync, Queue sheet and SearchPane render the removed Stealth mask. Outcomes, hurdles, reasons and chat list previews are hidden; chat search filters are hidden.
- **Persona:** no art, cards, chips, quotes or persona theme on those screens, on `StageScreen`, on `PersonaPluginsScreen` (masked rows and summary, hidden visuals and GIFs) or in the full-screen alert.
- **Sound & speech:** voice talks the person starts themselves (mic button, Wake button/phrase/routine, tapping Talk on a notification) play audio normally in Stealth Mode (`AndroidPlatform.createAudio` only mutes `speakOnly` sessions). Stage sounds (`StageSound.kt`), chimes (`ActiveModeService.chime`) and speech that Jarvis starts on its own stay silent: `ActiveModeService` (`cantSpeak`, `allowedNow`, `speak`, `appOpened`, `messageArrived`) and `AgentAndroid.startTalkFromBackground` refuse in stealth so proactive talks fall back to generic notifications and queued proactive outcomes are never spoken into a user-started session. `"Speak for me"` (SpeakForMe (removed in `118/1.1`)) refuses with `"Stealth Mode is on: say it yourself"` so the caller keeps the prompt copied and reports the note.
- **Notifications:** "Jarvis" and "You have an update.", silent. Turning the switch on clears posted notifications that are not ongoing.
- **Off:** the full-screen alert draws the pack's still full-bleed, cropped from the top, with the headline and buttons over it.
- **Remaining:** free text the user types into compose/search fields or database login/URL setup fields on `MemoryLoginScreen` while open, plus developer/diagnostic views (`AdvancedScreen` snapshot, `CallsScreen`, `LogsScreen`), stay readable.

The stage screen itself shows no art, persona name or headline while stealth is on, and its context carries the flag so no stage sound plays (StageScreen (removed in 84/9.1), `StageEnvironment.kt`).
