# 7. Build, test, release

## 1. Tooling rules

- Everything goes through **mise** tasks (`mise.toml`); mise provides the tools (JDK, Android SDK setup, Tilt, fnox). Do not run raw `tilt`; run Gradle through `mise exec -- ./gradlew ...` (a bare `gradlew` may use the wrong Java).
- Secrets and signing settings come from **fnox** (`fnox.toml`, plus `fnox.local.toml` for values on this Mac). `scripts/run.sh` runs a command with that environment (variables already set win).
- **Tilt** is the pipeline UI; the `tilt:*` mise tasks start it in the background and run a step through `scripts/tilt-run.sh <step>`. Inputs from the task line are stored by `scripts/tilt-input.sh` in `.tilt-inputs/` (`version`, `log-level`, `connect-address`, `logs-filter`, `logs-lines`).

## 2. Tasks you will use

| Task | Does |
|---|---|
| `mise run test` | `./gradlew --no-daemon :shared:testDebugUnitTest` (all unit tests, about 15 s warm) |
| `mise run lint` | `./gradlew --no-daemon lintRelease` |
| `mise run tilt:build` | the signed APK (the only build; release and install reuse it): `app/build/outputs/apk/release/jarvis-<version>.apk` |
| `mise run tilt:install` | build + `adb install` on the paired phone (upgrades the Obtainium copy) |
| `mise run tilt:release [version]` | from this Mac: check -> lint -> signed build -> publish to a GitHub release (Obtainium reads it) |
| `mise run tilt:build-ci`, `tilt:release-ci` | the same on GitHub Actions (same scripts, same key) |
| `mise run tilt:devices`, `tilt:phone-pair`, `tilt:phone-connect <addr>` | adb over Wi-Fi (Wireless debugging) |
| `mise run tilt:phone-logs [filter] [lines]` | Jarvis's own log from the phone (dev builds) |
| `mise run tilt:setup`, `tilt:keystore-gen`, `tilt:secrets-push` | install SDK packages; make the release key once; copy it to GitHub secrets |
| `mise run tilt:ios-build`, `tilt:ios-sim` | iOS: **on hold**, do not run in routine work |

## 3. Versions and signing

- `scripts/version.sh`: `.tilt-inputs/version` if a release is in progress (`vX.Y.Z`), else a dev build `vX.Y.Z-dev+<commit>` (with `.dirty` if uncommitted). The APK name carries it. `versionName` from `APP_VERSION`; **`versionCode` = minutes since 2020-01-01 at build time**, so every build is an upgrade. `LOG_LEVEL` (error|warn|info|debug) is a build config default: info for stable releases, debug for dev.
- **The same key must sign every build**, or Android refuses the update. The key comes from fnox (`SIGNING_KEYSTORE_PATH`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`); `tilt:secrets-push` copies it to GitHub secrets.
- CI: `.github/workflows/build.yml` and `release.yml`, both **manual** (`workflow_dispatch`): lint, test, build, iOS build, publish. They exist so a release does not need this laptop.
- Distribution: Android via Obtainium reading the GitHub release; iOS via an AltStore/SideStore source (`scripts/altstore-source.sh`), on hold.

## 4. Tests

All unit tests live in `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/` (565 tests, 0 failing at the last run on 2026-11-29). Run one: `mise exec -- ./gradlew :shared:testDebugUnitTest --tests '*EditLaneTest'`; add `-i` to see printed output (the lane size table, golden hashes); results are XML in `shared/build/test-results/testDebugUnitTest/`. `./gradlew -q` hides everything on success.

| Area | Tests |
|---|---|
| front door and routing | `OffloadTest`, `EditLaneTest`, `TodayActionsTest`, `QuickFirstTest`, `MemoryTest`, `RouterTest` |
| skill and prompts | `SkillRuntimeTest`, `SkillPartsTest`, `SkillKitTest`, `TemplatesTest`, `PromptGoldenTest`, `GeminiSkillTest`, `GraphToolsTest`, `CallLogTest` |
| caches and queue | `WorkingSetTest`, `JournalTest`, `JournalReaderTest`, `CaptureQueueTest`, `WordSearchTest`, `SenseWriterTest`, `TimezoneTest` |
| wake and quiet | `WakeTest`, `WakeActionTest`, `LaterChoicesTest`, `VoiceQuietTest`, `QuietJarvisTest`, `SilenceTest`, `ActiveModeTest`, `agent/AgentTest` |
| models and keys | `KeysTest`, `ModelRankerTest`, `ModelChoiceTest`, `CuratedModelsTest`, `FreeLimitTest`, `AccountsTest`, `NvidiaTest`, `ClientsTest`, `McpTest`, `PowerLockTest` |
| setup, links, themes | `SetupTest`, `GeminiLinksTest`, `theme/ThemeTest`, `RoutineTriggerTest` |
| move an earlier memory | `ConvertTest`, `MemoryExportTest`, `SyntheticExport`, `ConvertLiveTest`, `ReplaceLiveTest` |
| guards that read the sources | `AppButtonGuardTest`, `AppLinksGuardTest`, `CallPathGuardTest`, `ChatBarGuardTest`, `EssentialsGuardTest`, `LiveSettingsGuardTest`, `ThemeGuardTest`, `BottomBarGuardTest`, `HandoverGuardTest` (every link and `.kt`/`.md` path in `docs/handover` resolves, every page is in its README, the rule is in AGENTS.md) |
| voice and the rest | `VoiceJournalTest`, `ScreensTest`, `LanguageTest(s)`, `WireFormatTest`, `BridgeTest`, `ConversationThreadsTest`, `JarvisLogTest` |

**Helpers** (`tests/memory/Fakes.kt`, `tests/TestPlatform.kt`): `FakeGraph(script)` records every statement and answers by a script (`qr(fields, rows...)`); `FakeChat(script...)` answers in order (a `String`, a `ChatReply` made with `say(...)`/`call(name, args)`, or a `Throwable` to throw) and records models, messages and tool counts; `FakeHost` records hand-offs; `FakePlatform(now = 1_000_000_000_000)`; `Memory(jarvis, FakeGraph(), FakeChat())`.

**Live tests (opt-in, real Neo4j).** `LiveNeo4jTest`, `ConvertLiveTest`, `ReplaceLiveTest` run every query and write template of the skill on a **disposable** Neo4j 5 and wipe it. They skip (and still show as passed) unless these are set, and refuse a non-local address unless `JARVIS_NEO4J_TEST_WIPE=yes`:

```bash
docker run -d --rm --name jarvis-neo4j-test -p 127.0.0.1:17474:7474 -e NEO4J_AUTH=neo4j/<password> neo4j:5-community
JARVIS_NEO4J_TEST_URL=http://127.0.0.1:17474 JARVIS_NEO4J_TEST_USER=neo4j JARVIS_NEO4J_TEST_PASSWORD=<password> \
  mise exec -- ./gradlew --no-daemon :shared:cleanTestDebugUnitTest :shared:testDebugUnitTest --tests '*LiveNeo4jTest'
```

A skipped live test looks like a pass: check the testcase times in `TEST-...LiveNeo4jTest.xml` (about 0.001 s each means skipped; seconds means it ran). If the variables do not reach the test JVM, run with `--no-daemon` and `cleanTestDebugUnitTest`. **Never point these at Aura.** (A container named `jarvis-neo4j-test` was on port 17474 on the dev Mac.)

## 5. Doc generation

`docs/v3/gemini-skill.md` is generated: `JARVIS_WRITE_GEMINI_SKILL=1 mise exec -- ./gradlew :shared:cleanTestDebugUnitTest :shared:testDebugUnitTest --tests '*GeminiSkillTest'`. Prompt hashes: `JARVIS_PRINT_GOLDEN=1 ... --tests '*PromptGoldenTest' -i`.

## 6. Working with the phone

- It is **the owner's live phone** (adb over Wi-Fi). Check what is in the foreground before any tap or input; never tap blind.
- `tilt:install` printing "Activity not started, its current task has been brought to the front" means the app was running: close it and open it again to run the new build.
- A release build is **not debuggable**: `adb shell run-as` is refused and logcat does not carry the app's lines reliably. Read the app's log from Settings > Logs > Share, or the Model calls screen (Settings) for what each model call sent.
- The test phone is a foldable with two displays: `adb exec-out screencap -p` alone prints a warning before the PNG, and the inner display is black while folded. List the ids with `adb shell dumpsys SurfaceFlinger --display-id` and capture the outer one with `-d <id>` (a screenshot of the right one is 1080x2364). Coordinates for `adb shell input tap` are in that size.
- Gradle may print "SDK XML version" warnings about the command-line tools; they are only warnings.

## Changed by page 09 (journal, Today actions, Wake)

- **09/4.3** done: `HandoverGuardTest` is in the guard row above; it already found one stale path (`tests/memory/Fakes.kt`, which lives in the test tree).
