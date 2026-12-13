# Plan 78: Setup and auth engine

One declarative registry of setup steps (`SetupRecipe`, `SetupStep`) with a mode per step (automatic intent, accessibility run, clipboard probe, manual guided, planned stub), a ready probe and a re-auth trigger. Runs after plan 76 `A2.2` and before `A2.3` (see [76](76-multi-module-core-and-spacious-shell.md)). Built in steps 78/1.1 to 78/1.5; 78/1.6F is a draft.

## 78/1.1 Setup recipe model, probes and re-auth triggers

`SetupModel.kt` in `core-coach`. `AutomationMode`: `AUTO_INTENT`, `AUTO_ACCESSIBILITY`, `CLIPBOARD_PROBE`, `MANUAL_GUIDED`, `PLANNED_STUB`. `ReadyProbe`: `SettingFlag(key)` (a `MemorySettings` key, or `device:<name>` for what only the phone can answer), `ClipboardLooksLike(MCP_URL|API_KEY)`, `HttpCheck(name)`, `AccessibilityCheck(name)`, `Never` (stubs only). `ReAuthTrigger`: `TokenRefused`, `AccountChanged`, `ProviderRejected(providerId)`, `Every(days)`. A `SetupStep` has an id (`<recipe>.<name>`), a mode, one probe, an optional `route` (the screen that hosts it, for the one-tap jump), `drivePlan` (accessibility steps), `intent` (intent steps) and `upgrades` (a stub names the manual step it will replace). `SetupEngine` (`SetupEngine.kt`): `stepsHitBy(event)` and `expired(recipes, status, now)`; a step counts as expired only if it was ready once (`lastOkMs`) and was refused after that, or is older than an `Every` trigger. A step never set up is not expired, it is just not done. Tests: `SetupEngineTest` (11).

## 78/1.2 The registered recipes

`SetupRegistry.kt`. `memory-graph` (Aura account manual, MCP address by clipboard, Aura sign-in as `AUTO_INTENT` with `TokenRefused`, connection check), `gemini-hand-off` (skill `AUTO_ACCESSIBILITY` driving `GeminiDrive.planRecreateSkillWeb`; connector `MANUAL_GUIDED` with `AccountChanged` and a `PLANNED_STUB` slot `connector-auto` that upgrades it; account check `AUTO_ACCESSIBILITY` driving `GeminiDrive.plan`), `device-wake` (permissions, battery, accessibility, notifications, assistant as `AUTO_INTENT`; the Google Home routine and the `Verify wake` probe as `AUTO_ACCESSIBILITY` driving `GoogleHomeRoutineSetupAutomator`), `free-llm` (one `MANUAL_GUIDED` key step per `Provider` with `ProviderRejected`, made from the enum, and a hidden `PLANNED_STUB` auto-setup slot per provider), `surrealdb` (one stub, see 78/1.6F). Every visible step names an existing screen as its `route`. `gemini.key` stays `MANUAL_GUIDED`.

## 78/1.3 Re-auth surfacing: the Queue pill and the Settings badge

Signals (in `SetupOps.kt`, `SetupSignalsOps.kt`, `GeminiAccountWatcher.kt`): a graph error that says the sign-in is gone reports `TokenRefused(memory-graph)`; a key test where the provider rejects the key reports `ProviderRejected(<provider>)` (a passing test marks the key step ready again); a Gemini account check that finds another account reports `AccountChanged(gemini-hand-off)` (a match clears it). `MemorySettings` keeps `setup_ok_<step>` and `setup_refused_<step>` stamps; steps ready by a settings flag are noticed as ready each time the queue is viewed, so an old sign-in can show as expired later. `Memory.setupExpired()` gives the steps to do again. They show in (1) the queue pill: `QueueView.View.authIssues` makes the strip urgent and shows "Sign-in needed: n", each line jumps to the step's screen with one tap (`QueueSheet.kt`), and (2) Settings: `CoachReads.settingsBadges()` counts them per group, and today's Settings screen shows a "Needs your attention" block with a Fix button per step. Not covered: a refused key found during a normal request (only the key test reports); the Settings group badges render in the new shell (`76/4.1`).

## 78/1.4 The Android `AutomationRunner` port

`AutomationRunner` and `RunPolicy` (`core/setup/AutomationRunner.kt`), `AndroidAutomationRunner` (`AndroidAutomationRunner.kt` in the app). An `AUTO_*` step runs only with an `OptIn` made from the person's tap on that same step; manual, clipboard and stub steps are never run by a runner. The runner starts the system screens of the intent steps (battery exemption, accessibility, notification and assistant settings); the permission prompt, the Aura sign-in and every accessibility step answer `NEEDS_USER`, and the screen named by the step's route hosts them (the existing Gemini and Google Home drives): one runner for the accessibility drives is not built. `RunPolicy.isThirdPartyConsent` names the words of a third party's consent or risk box (agree, accept, terms, risk, ...); the Google Home drive refuses to click such a node.

## 78/1.5 `SetupRegistryGuardTest`

`SetupRegistryGuardTest` (`shared`, 6 tests): step ids unique; every real step has a probe and a settings-flag key that exists in `MemorySettings`; every accessibility step names a `GeminiDrive` plan or an app class that exists; every intent step has its intent; every visible step opens a screen that `MainActivity` routes; stubs are hidden and no screen names `PLANNED_STUB`; the runner asks `RunPolicy.mayRun`; the Google Home drive asks `isThirdPartyConsent`; the three signals and the queue view are hooked. Mutation-checked with a misspelled route.

## 78/2.1 A key refused during a normal request asks for it again

> IN PROGRESS

Today only the key test reports `ProviderRejected` (78/1.3). A provider that rejects the key during a normal model request reports it too, so the queue pill and Settings ask for that key.

## 1.6F `surrealdb` recipe, cited as 78/1.6F (stub, not built)

> FUTURE DRAFT

One stub recipe `surrealdb` (`surrealdb.connect`, `PLANNED_STUB`, probe `Never`) is registered so the slot exists; the user never sees it. Building it (a second graph backend, its setup steps and re-auth) needs the owner's word.
