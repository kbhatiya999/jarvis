# Jarvis: active handover

This folder holds numbered plans currently in progress under `AGENTS.md`. Historical handover pages (`01` through `41` as of `2026-12-05`) live in [docs/archive/2026-12-05/handover/README.md](../archive/2026-12-05/handover/README.md), and the four living docs live in [`docs/`](../ARCHITECTURE.md).

## Active plans

| File | What it gives you |
|---|---|
| [42-active-coaching-and-day-planning.md](42-active-coaching-and-day-planning.md) | The 6-round architecture and 3-phase numbered plan (`42/1.1` to `42/3.5`) for guaranteed Morning Check-in, Voice-Confirmed Automatic Gemini Handover, approximate day bands, instant `SET_HORIZON` / `Basics.Anchor` planning, `DayPlanScreen`, upgraded `ReviewScreen`, and Band-End / Evening Wrap cadence; includes exact per-phase subagent file ownership. |
| [43-voice-stability-and-batch-handoff.md](43-voice-stability-and-batch-handoff.md) | Active voice turn hold & `stay_silent` cutoff fixes (`43/1.1`), 100-item handover bundling + native `ACTION_PASTE` (`43/2.1`), and Skill v20 Cypher `UNWIND` batching (`43/2.2`). |
| [44-tilt-multi-pipeline.md](44-tilt-multi-pipeline.md) | Multi-pipeline `Tiltfile` (`verify`, `android-dev`, `android-emu`, `android-release`, `ios-release`) with `00-`..`09-` top-down ordering, multi-label shared steps, confirmation safeguards, `.tilt-inputs/version` cleanup, and lockstep `mise.toml` tasks. |
| [45-queue-visibility-and-batch-limits.md](45-queue-visibility-and-batch-limits.md) | Phone-side adjustable handover batch size (`50` / `100` / `All`), zero silent queue evictions, `handedOverReady` title preservation, `WriteQueue` retry/dismiss UI, and persisted split notice across `Sync`, `QueueStrip`, and Live Voice (`45/1.1`–`45/1.4`). |
| [46-web-task-handoff-and-sync-warnings.md](46-web-task-handoff-and-sync-warnings.md) | Web `Task` toggle switch (`SWITCH_TASK`), `Source.SYNC` / Jarvis Memory bundle wording, reconciled `SkillUpdate` & Aura auth warnings on `Sync` and `QueueStrip`, direct `Open App` / `Open Web` / `Copy` strip actions, and `unsettledChanges` drain on return (`46/1.1`–`46/1.4`). |
| [47-gtd-dates-item-codes-and-inspector.md](47-gtd-dates-item-codes-and-inspector.md) | Phone-side GTD date/time clarity (`47/1.x`), atomic `:Event` history + PARA Cypher fixes + `<KIND>-<num>` item codes via Neo4j `:Counter` & Skill v21 (`47/2.x`), and lean nested `ItemDetailScreen` (`"item"` route) with history + everyday GTD controls (`47/3.x`). |
| [48-top-bar-skill-pill-and-loop-health.md](48-top-bar-skill-pill-and-loop-health.md) | Top-bar `SkillWarnPill` next to `SettingsGearButton`, removal of leftover `Review` bottom-tab badge, clickable `QueueStrip` skill warning to `"gemini-skill"`, and `LoopHealth` outdated `skill_version` detection (`48/1.1`–`48/1.3`). |
| [49-memory-mcp-ux-and-release.md](49-memory-mcp-ux-and-release.md) | Dedicated view/copy, edit/save, non-destructive `Memory.verifyMcp`, sign-in/out, and separated setup flows across `MemoryScreen` and `MemoryLoginScreen` (`49/1.1`–`49/1.3`). |

## Path prefixes used in Plan 42

| Short | Full path |
|---|---|
| `core/` | `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/` |
| `memory/` | `core/memory/` |
| `local/` | `core/memory/local/` |
| `app/` | `app/src/main/java/com/kbhatiya999/jarvis/` |
| `tests/` | `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/` |
