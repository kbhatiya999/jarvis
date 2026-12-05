# 7. Build, test, release

> Added ([36](36-gemini-handoff-only-in-gemini-tab.md) 4.1): `HandOffOnlyInGeminiTabGuardTest` (six tests) fails when a hand-off call, link or button label appears in any app source but the Gemini tab and the two hand-off mechanism files, or when a notification opens Gemini instead of the tab.

## 1. Tooling rules

- Everything goes through **mise** tasks (`mise.toml`); mise provides the tools (JDK, Android SDK setup, Tilt, fnox). Do not run raw `tilt`; run Gradle through `mise exec -- ./gradlew ...` (a bare `gradlew` may use the wrong Java).
- Secrets and signing settings come from **fnox** (`fnox.toml`, plus `fnox.local.toml` for values on this Mac). `scripts/run.sh` runs a command with that environment (variables already set win).
- **Tilt** is the pipeline UI; the `tilt:*` mise tasks start it in the background and run a step through `scripts/tilt-run.sh <step>`. Inputs from the task line are stored by `scripts/tilt-input.sh` in `.tilt-inputs/` (`version`, `log-level`, `connect-address`, `logs-filter`, `logs-lines`, `eval-model`).

## 2. Tasks you will use

| Task | Does |
|---|---|
| `mise run test` | `./gradlew --no-daemon :freellm:testDebugUnitTest :shared:testDebugUnitTest` (all unit tests of both modules, about 15 s warm) |
| `mise run freellm:sync` | update the bundled copy of FreeLLMAPI's public model catalogue in the `freellm` module: fetch, check, replace, run the module's tests, put the old files back if they fail; `-- --check` only looks, `-- --no-test` skips the tests ([25](25-freellm-library.md) 2.2) |
| `mise run lint` | `./gradlew --no-daemon lintRelease` |
| `mise run tilt:build` | the signed APK (the only build; release and install reuse it): `app/build/outputs/apk/release/jarvis-<version>.apk` |
| `mise run tilt:install` | build + `adb install` on the paired phone (upgrades the Obtainium copy) |
| `mise run tilt:release [version]` | from this Mac: check -> lint -> signed build -> publish to a GitHub release (Obtainium reads it) |
| `mise run tilt:build-ci`, `tilt:release-ci` | the same on GitHub Actions (same scripts, same key) |
| `mise run tilt:devices`, `tilt:phone-pair`, `tilt:phone-connect <addr>` | adb over Wi-Fi (Wireless debugging) |
| `mise run tilt:phone-logs [filter] [lines]` | Jarvis's own log from the phone (dev builds) |
| `mise run tilt:eval [provider:model]` | the mind eval on a real model, keys from fnox (16/7.1; uses free-tier calls) |
| `mise run tilt:setup`, `tilt:keystore-gen`, `tilt:secrets-push` | install SDK packages; make the release key once; copy it to GitHub secrets |
| `mise run tilt:ios-build`, `tilt:ios-sim` | iOS: **on hold**, do not run in routine work |

## 3. Versions and signing

- `scripts/version.sh`: `.tilt-inputs/version` if a release is in progress (`vX.Y.Z`), else a dev build `vX.Y.Z-dev+<commit>` (with `.dirty` if uncommitted). The APK name carries it. `versionName` from `APP_VERSION`; **`versionCode` = minutes since 2020-01-01 at build time**, so every build is an upgrade. `LOG_LEVEL` (error|warn|info|debug) is a build config default: info for stable releases, debug for dev.
- **The same key must sign every build**, or Android refuses the update. The key comes from fnox (`SIGNING_KEYSTORE_PATH`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`); `tilt:secrets-push` copies it to GitHub secrets.
- CI: `.github/workflows/build.yml` and `release.yml`, both **manual** (`workflow_dispatch`): lint, test, build, iOS build, publish. They exist so a release does not need this laptop.
- Distribution: Android via Obtainium reading the GitHub release; iOS via an AltStore/SideStore source (`scripts/altstore-source.sh`), on hold.

## 4. Tests

The app's unit tests live in `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/`, the `freellm` module's in `freellm/src/androidUnitTest/kotlin/dev/freellm/` (run them with `mise exec -- ./gradlew :freellm:testDebugUnitTest`; 25/5.1; `FacadeTest` and `FitRequestTest` are the one interface's, 25/6.9) (791 tests, 0 failing at the last run on 2026-12-01). Run one: `mise exec -- ./gradlew :shared:testDebugUnitTest --tests '*EditLaneTest'`; add `-i` to see printed output (the lane size table, golden hashes); results are XML in `shared/build/test-results/testDebugUnitTest/`. `./gradlew -q` hides everything on success.

| Area | Tests |
|---|---|
| front door and routing | `OffloadTest`, `EditLaneTest`, `TodayActionsTest`, `QuickFirstTest`, `MemoryTest`, `RouterTest` |
| skill and prompts | `SkillRuntimeTest`, `SkillPartsTest`, `SkillKitTest`, `ReadLaneTest` (19/5.1), `ToolResultsTest` (19/5.2), `RequestFitTest` (19/4.1, 19/5.5), `RestsTest` (19/7.4, through `FreeLlm.run`, 25/6.2), `FreeLlmGuardTest` (25/6.7, 6.8), `FreeTiersTest` (20/2.1-2.3, 3.1), `UsageLedgerTest` (20/3.1-3.3), `KeyGroupsTest` (20/3.4), `FreeRouterTest` (20/4.1-4.4), `KeyCatalogueTest` (20/5.1), `FreeTierReportTest` (20/6.2), `FreeTierMigrationTest` (20/6.1, 7.1; the 2026-12-01 19:52 sequence), `TemplatesTest`, `PromptGoldenTest`, `GeminiSkillTest`, `GraphToolsTest`, `CallLogTest` |
| caches and queue | `WorkingSetTest`, `JournalTest`, `JournalReaderTest`, `CaptureQueueTest`, `WordSearchTest`, `SenseWriterTest`, `TimezoneTest` |
| speak policy and graph contract (30) | `UrgencyTest` (30/2.1), `ContractTest` (30/2.2), `RoutineScheduleTest` (30/2.3), `SpeakPolicyTest` (30/3.1), `LedgerTest` (30/3.2), `BatchTest` (30/3.3), `IdleLookTest` (30/3.4), `SpeakWeekTest` (30/3.1 to 3.4, page 28's week), `SpeakGateGuardTest` (30/3.1, 3.5), and the gate cases in `WakeTest` (30/3), `agent/ReminderIdentityTest` (30/2.4), `LadderTest` (30/4.1, the state-to-channel tables and `Presence`), `ClimbTest` (30/4.2), `PlanReducerTest` (30/4.4), `RhythmTest` (30/4.3, 30/5.1: digest, backlog, the morning, a week of unlocks), the signal, morning and routine cases in `WakeTest` (30/4 and 30/5), `SpeakWeekTest` (30/4.1: asleep and in a meeting) and `Step4GuardTest` (30/4.1, 5.1, 5.2: the manifest permission and the Android fills), `LoopSimulationTest` (30/6.1), `WeeklyTest` (30/6.2), `TuningTest` (30/6.3, 7.3: tuning, the outcome rule, the ledger rebuilt from the graph), `HandshakeTest` (30/7.1), `SkillPlanRecordTest` (30/7.2, 7.4), `SpokeTest` (30/7.3), `SpeakFitTest` (30/7.2) |
| wake and quiet | `WakeTest`, `WakeActionTest`, `LaterChoicesTest`, `VoiceQuietTest`, `QuietJarvisTest`, `SilenceTest`, `ActiveModeTest`, `agent/AgentTest` |
| models and keys | `KeysTest`, `ModelRankerTest`, `ModelChoiceTest`, `CuratedModelsTest`, `FreeLimitTest`, `AccountsTest`, `NvidiaTest`, `ClientsTest`, `McpTest`, `PowerLockTest` |
| setup, links, themes | `SetupTest`, `GeminiLinksTest`, `theme/ThemeTest`, `RoutineTriggerTest` |
| move an earlier memory | `ConvertTest`, `MemoryExportTest`, `SyntheticExport`, `ConvertLiveTest`, `ReplaceLiveTest` |
| guards that read the sources | `AppButtonGuardTest`, `AppLinksGuardTest`, `CallPathGuardTest`, `ChatBarGuardTest`, `EssentialsGuardTest`, `LiveSettingsGuardTest`, `ThemeGuardTest`, `BottomBarGuardTest` (34/1.2: the seventh slot), `GeminiTabGuardTest` (34/1.2 to 1.4), `SkillUpdateTest` (34/1.1), `StructureScreenGuardTest` (31/2.2, 2.4: the Structure tab in the bar, Today without the health line, the links to a row's home, the kit-only screen, no model in a reorganise request), `PlanAheadGuardTest` (31/3.1 to 3.4 and 6.1: the engine files are pure, Plan ahead reached from Structure and Today and kit only, a draft sent through `ReorgRequest` with no model, a suggestion only through the gate's digest, the ladder at the top of Structure, the skill version untouched), `HandoverGuardTest` (every link and `.kt`/`.md` path in `docs/handover` resolves, every page is in its README, the rule is in AGENTS.md) |
| talks and the inbox (16) | `SessionResumeTest` (16/2.1), `MicHoldTest` (16/2.4), `LongTalkTest` (16/2.5), `AnswerWaitTest` (16/2.6, 16/2.7), `AsleepWakeTest` (27/1.1–1.3), `TalkTest` (16/2.2), `ThinkingAloudTest` (16/2.3), `InboxTest` (16/3.1), `TalkAudioTest` (16/3.2), `InboxWallTest` (16/3.3), `WallTest` (16/3.4, with a guard that reads `Memory.kt`), `ModelPoolTest` (16/4.1), `WhisperTest` (16/4.2), `ProposalsTest` (16/4.3), `SweepTest` (16/4.4), `QuestionsTest` (16/4.5), `ReadBackTest` (16/4.6), `FastReadsTest` (16/4.7), `VocabularyTest` (16/5.1), `NameFixesTest` (16/5.3), `CaptureFilingTest` (16/6.1), `ChangesReadyTest` (16/6.2), `TalkHandOffTest` (16/6.3), `EvalSetTest` (16/7.1, with the pin on the mind's prompts), `MindEvalLiveTest` (16/7.1, opt-in: a real model) |
| voice and the rest | `VoiceJournalTest`, `ScreensTest`, `LanguageTest(s)`, `WireFormatTest`, `BridgeTest`, `ChatsTest`, `ChatMigrationTest`, `ChatRetentionTest`, `ChatAssignTest`, `ChatContextTest` (22), `JarvisLogTest`, `PrivacyTest` (23/3.1, 23/4.1), `BackupRulesGuardTest` (23/2.1: the manifest names the rules and they exclude `talks/` and `logs/`) |

**Helpers** (`tests/memory/Fakes.kt`, `tests/TestPlatform.kt`): `FakeGraph(script)` records every statement and answers by a script (`qr(fields, rows...)`); `FakeChat(script...)` answers in order (a `String`, a `ChatReply` made with `say(...)`/`call(name, args)`, or a `Throwable` to throw) and records models, messages and tool counts; `FakeHost` records hand-offs; `FakePlatform(now = 1_000_000_000_000)`; `Memory(jarvis, FakeGraph(), FakeChat())`.

**Live tests (opt-in, real Neo4j).** `LiveNeo4jTest`, `ConvertLiveTest`, `ReplaceLiveTest` run every query and write template of the skill on a **disposable** Neo4j 5 and wipe it. They skip (and still show as passed) unless these are set, and refuse a non-local address unless `JARVIS_NEO4J_TEST_WIPE=yes`:

```bash
docker run -d --rm --name jarvis-neo4j-test -p 127.0.0.1:17474:7474 -e NEO4J_AUTH=neo4j/<password> neo4j:5-community
JARVIS_NEO4J_TEST_URL=http://127.0.0.1:17474 JARVIS_NEO4J_TEST_USER=neo4j JARVIS_NEO4J_TEST_PASSWORD=<password> \
  mise exec -- ./gradlew --no-daemon :shared:cleanTestDebugUnitTest :shared:testDebugUnitTest --tests '*LiveNeo4jTest'
```

A skipped live test looks like a pass: check the testcase times in `TEST-...LiveNeo4jTest.xml` (about 0.001 s each means skipped; seconds means it ran). If the variables do not reach the test JVM, run with `--no-daemon` and `cleanTestDebugUnitTest`. **Never point these at Aura.** (A container named `jarvis-neo4j-test` was on port 17474 on the dev Mac.)

**The eval set (opt-in, real model; 16/7.1).** `MindEvalLiveTest` is different: it never wipes anything. Its memory questions and its draft export read the owner's real memory (Aura) through `WalledGraph`, which refuses every write. It also skips and shows as passed without `JARVIS_EVAL_MODEL` and `JARVIS_EVAL_KEY`, so it runs as its own Tilt step, `mise run tilt:eval [provider:model]`, which takes the settings from fnox (encrypted with age) and runs with `--no-daemon` and `cleanTestDebugUnitTest` so they reach it. See [16](16-inbox-wall-and-voice-router.md) 7.1.

## 5. Doc generation

`docs/v3/gemini-skill.md` is generated: `JARVIS_WRITE_GEMINI_SKILL=1 mise exec -- ./gradlew :shared:cleanTestDebugUnitTest :shared:testDebugUnitTest --tests '*GeminiSkillTest'`. Prompt hashes: `JARVIS_PRINT_GOLDEN=1 ... --tests '*PromptGoldenTest' -i`.

## 6. Working with the phone

- It is **the owner's live phone** (adb over Wi-Fi). Check what is in the foreground before any tap or input; never tap blind.
- `tilt:install` printing "Activity not started, its current task has been brought to the front" means the app was running: close it and open it again to run the new build.
- A release build is **not debuggable**: `adb shell run-as` is refused and logcat does not carry the app's lines reliably. Read the app's log from Settings > Advanced & diagnostics > Logs > Share (24/4.5), or the Model calls screen (same place) for what each model call sent.
- The test phone is a foldable with two displays: `adb exec-out screencap -p` alone prints a warning before the PNG, and the inner display is black while folded. List the ids with `adb shell dumpsys SurfaceFlinger --display-id` and capture the outer one with `-d <id>` (a screenshot of the right one is 1080x2364). Coordinates for `adb shell input tap` are in that size.
- Gradle may print "SDK XML version" warnings about the command-line tools; they are only warnings.

## Changed by page 09 (journal, Today actions, Wake)

- **09/4.3** done: `HandoverGuardTest` is in the guard row above; it already found one stale path (`tests/memory/Fakes.kt`, which lives in the test tree).

## 31 tests (structure, 2026-12-02)

`KindChecksTest` (31/1.1), `StuckTest` (31/1.2, with the DKB fixture), `ParaTreeTest` (31/2.1 and 2.4: the tree, the badges, the row counts, the id-to-path lookup, no model runtime), `ReorgRequestTest` (31/2.3: the words, ids, proposal and dates), `StructureScreenGuardTest` (31/2.2 and 2.4; 40/1.1 no actions on the screen, 40/1.2 the tree starts collapsed), `ParaOutlineTest` (40/1.2 and 40/1.3: the four buckets and counts, an Area's groups with its goals, the open keys, reveal, the chips, the health signals), `ReorgByVoiceTest` (40/1.1: the reorganise tool queues at once), with the shared fixtures in `StructureTestKit.kt`; and, for Plan ahead, `LookaheadTest` (31/3.1: the projection tables), `WhatIfTest` (31/3.3: the diffs and the requests a draft sends), `SuggestTest` (31/3.4: the rules, the cards, the gate), `LadderTest` (31/6.1: the rungs) and `HorizonTest` (31/3.1: the read and its file), with the fixtures in `LookaheadKit` (`LookaheadTest.kt`). `ReorgRequestTest` lists the two ops 3.3 added. `ScreensTest`, `SettingsLayoutGuardTest` and `VoiceJournalTest` were updated for the new screen and the tool text. `HandoverGuardTest` still fails only on the existing link to the missing page 17 in page 18 and the README.

## 31 tests (skill 13, 2026-12-02)

`RoutineRhythmTest` (31/4.1, 4.2), `ResultDayAdherenceTest` (31/4.2, 4.3), `ReorgOverlayTest` (31/5.1, 5.4), `Skill13GuardTest` (31/1.3, 5.2, version and Contract pins, features off until the node lists them, DKB under R1), `ReorgLiveTest` (31/5.2, 5.4: the skill's own scripts on a disposable Neo4j 5 with APOC, skipped without `JARVIS_NEO4J_TEST_URL`; run with `docker run -d --rm -p 127.0.0.1:17475:7474 -e NEO4J_AUTH=neo4j/<password> -e NEO4J_PLUGINS='["apoc"]' neo4j:5-community`, then `JARVIS_NEO4J_TEST_URL=http://127.0.0.1:17475 JARVIS_NEO4J_TEST_PASSWORD=<password>`), with additions to `ReorgRequestTest`, `EditLaneTest`, `PromptGoldenTest`, `HorizonTest` and `SpeakGateGuardTest` unchanged and passing.

31/6.2 to 6.5 (same skill 13): `GoalsTest` (31/6.2, 6.3, 6.5: the 14 levels and the kind rule, caps, the catalogue round trip, progress, pace and the benchmark lines, the ladder rungs and rows, the one goal item of the day, the brief's goal clause, the milestones, the `goals` and `reviews` Contract pins, goal previews, the skill's size), `ReviewsTest` (31/6.4: weekly, monthly, yearly and Season schedules, the switches, Not now and the weekly roll, one card a day, the gate's digest answer for every state, the request, a source guard that a review posts, speaks and asks no model), `GoalsLiveTest` (31/6.2 and 6.4: the goal shapes, the goal apply script and its undo on a real Neo4j with APOC; run it **alone**: `JARVIS_NEO4J_TEST_URL=http://127.0.0.1:17474 JARVIS_NEO4J_TEST_PASSWORD=<password> ./gradlew :shared:testDebugUnitTest --tests '*.GoalsLiveTest' --rerun`, because the live tests wipe the database and `LiveNeo4jTest` leaves a unique Event id behind; `GoalsLiveTest` and `ReorgLiveTest` now drop the schema first; `LiveNeo4jTest` itself fails on a missing `fit` parameter of the 30/7.2 plan step, which is older than this change), and additions to `Skill13GuardTest` (the goal script and its ops), `ReorgRequestTest`, `TemplatesTest`, `SkillKitTest`, `StructureScreenGuardTest` and `WakeTest` (reviews off: its fake clock is a Sunday). The golden hashes of every lane changed by 7 characters and the Gemini skill is 104,143.
33/4.1 to 6.1: `LoopRefreshTest` (settled entries read by status and the sent ids, the graph's waiting Captures, the backlog after a cleared list, stale and dropped entries, the loop report, the sync bump and `phone_applied_at` in every apply statement, `plan a step for a phone entry`). `PhoneChangeFilingTest`, `TemplatesTest`, `SkillKitTest` and `PromptGoldenTest` were updated for it.
