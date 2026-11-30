# Jarvis: code handover

Written 2026-11-29. The work since release v1.0.2 (the central UI kit, themes, Essentials, Gemini links by email, keys and curated models, offload-first routing, the skill in parts, the edit lane, the code lock) is committed on `main` as `6431d5a`. Page 09 is the numbered plan being built on top of it (journal, Today actions, `show_screen`, the Wake button).

This folder says how the code is put together, so nobody has to read it all again. It is about the code. The *why* and the product decisions are in [`docs/v3`](../v3/README.md) (start with [00-spec](../v3/00-spec.md), [03-android-thin-client](../v3/03-android-thin-client.md) and [09-skill-parts-and-lanes](../v3/09-skill-parts-and-lanes.md)). Where this folder and the code disagree, the code wins; tell the next person.

## What it is, in six lines

- An Android voice assistant (J.A.R.V.I.S. persona) that is a **thin client** of a long-term memory in a **Neo4j Aura graph**. The same memory is used by a "Jarvis" skill in the Gemini app/web, which is where deep work is offloaded.
- The phone talks (Gemini Live voice, typed chat), reminds, asks, speaks up on its own (wake planner), and makes small changes to memory itself (the **edit lane**). It never holds the truth: memory does; the phone keeps caches.
- Free API limits are the scarce thing, so everything is built to spend few model requests: one cheap request per message, small per-purpose prompts, caches, offline queue, key rotation, curated models.
- Android only for now. `ios/` is on hold and must not be touched; `shared/` stays Kotlin Multiplatform and the iOS targets must keep compiling (see [AGENTS.md](../../AGENTS.md)).
- Language: Kotlin; UI: Jetpack Compose; storage: SharedPreferences, files, Android Keystore; HTTP: Ktor.
- Not verified on a phone or with a real model after the latest work: see [08-decisions-gaps-gotchas](08-decisions-gaps-gotchas.md).

## Read in this order

| File | What it gives you |
|---|---|
| [01-architecture.md](01-architecture.md) | modules, the one `Jarvis` object, the platform seam, the four ways in, the request flows |
| [02-memory-and-routing.md](02-memory-and-routing.md) | `Memory.kt` map, router, models and keys, graph access, caches and refresh, the Gemini tray, wake planner |
| [03-skill-and-prompts.md](03-skill-and-prompts.md) | `SkillParts`, `SkillKit` lanes, `Templates`, the edit lane, the Gemini skill, how to change a prompt safely |
| [04-android-app.md](04-android-app.md) | screens and navigation, the UI kit and its guard tests, services, audio, Essentials, themes |
| [05-voice-agent-proactive.md](05-voice-agent-proactive.md) | Live voice, voice tools, active mode, the agent framework (alarms), quiet, reminders |
| [06-state-and-storage.md](06-state-and-storage.md) | every store, file, secret, setting family and what refreshes when |
| [07-build-test-release.md](07-build-test-release.md) | mise/Tilt tasks, versions, signing, CI, the test suites and how to run the live ones |
| [08-decisions-gaps-gotchas.md](08-decisions-gaps-gotchas.md) | decisions with dates, what is not done, what is not verified, traps |
| [09-journal-today-screens.md](09-journal-today-screens.md) | the numbered plan for the Journal tab, Today actions, `show_screen` and the Wake button; one heading per change number `09/x.y` |
| [10-gemini-account-hyper-wake.md](10-gemini-account-hyper-wake.md) | the numbered plan for the Gemini account (email), the two Gemini buttons, hyper mic mode, hand-over by voice and the hurdle `note` tool; one heading per change number `10/x.y` |
| [11-accounts-and-hyper-fix.md](11-accounts-and-hyper-fix.md) | the numbered plan for the hyper wake fix, the Accounts area and a smoother Gemini app hand-off; one heading per change number `11/x.y` |
| [13-gemini-experiments.md](13-gemini-experiments.md) | the numbered plan for the Gemini helper on the web first (type, send, bring the answer back), then the Gemini app (account check first, switch, speak); one heading per change number `13/x.y` |
| [12-speaking-limits.md](12-speaking-limits.md) | the numbered plan for speaking limits off by default, the wait between talks as its own setting, and reminders that fire on time; one heading per change number `12/x.y` |

## Path prefixes used below

| Short | Full path |
|---|---|
| `core/` | `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/` |
| `memory/` | `core/memory/` (the v3 memory, router, skill, models) |
| `local/` | `core/memory/local/` (the phone's caches and direct writes) |
| `app/` | `app/src/main/java/com/kbhatiya999/jarvis/` (Android UI, services) |
| `tests/` | `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/` (all unit tests live here, in `shared`) |

## Quick start

```bash
mise run test            # all unit tests of shared (565, about 15 s warm)
mise run lint            # Android lint (release)
mise run tilt:build      # signed APK -> app/build/outputs/apk/release/
mise run tilt:install    # build + adb install on the paired phone
```

Use `mise` tasks, never raw `tilt` or a bare `gradlew` (mise provides the tools; `scripts/run.sh` adds the secrets). Details and the live-database tests: [07](07-build-test-release.md).

## "Where do I look when..."

| Question | Start at |
|---|---|
| a typed message does the wrong thing | `Memory.askNow` -> `editFirst` (offload-first) or `attempt` (otherwise), then [02](02-memory-and-routing.md) |
| a prompt is too big or wrong | `core/memory/SkillParts.kt`, `SkillKit.kt`; run `SkillKitTest` for the size table; [03](03-skill-and-prompts.md) |
| something writes the wrong thing to memory | `core/memory/Templates.kt` (the statements) and `EditLane.kt` (`EditWrites`); `SkillParts.SHAPES` |
| Today shows stale data | `Memory.refreshWorkingSet`, triggers in [02](02-memory-and-routing.md) section 6 |
| a model is skipped or a key rests | `MemorySettings` (key rest, ranking), `ModelRanker.kt`, `Memory.noteKeyFailed` |
| Jarvis speaks (or does not) at a time | `memory/Wake.kt` (`WakePlanner`), `Memory.wake`, `app/AgentAndroid.kt` |
| the voice cuts itself off | `app/CallPath.kt`, `app/AndroidAudio.kt`, `app/MicHub.kt` |
| a button or card looks different | `app/UiKit.kt` only; the guard tests in [04](04-android-app.md) |
| a setting appears in two places | `app/SettingControls.kt` (`SettingCatalog`) |
| the Gemini skill changed | `SkillText.SKILL_VERSION`, `docs/v3/gemini-skill.md` (generated), [03](03-skill-and-prompts.md) |
