# Jarvis: active handover

This folder holds numbered plans currently in progress under `AGENTS.md`. Historical handover pages (`01` through `41` as of `2026-12-05`) live in [docs/archive/2026-12-05/handover/README.md](../archive/2026-12-05/handover/README.md), and the four living docs live in [`docs/`](../ARCHITECTURE.md).

## Active plans

| File | What it gives you |
|---|---|
| [42-active-coaching-and-day-planning.md](42-active-coaching-and-day-planning.md) | The 6-round architecture and 3-phase numbered plan (`42/1.1` to `42/3.5`) for guaranteed Morning Check-in, Voice-Confirmed Automatic Gemini Handover, approximate day bands, instant `SET_HORIZON` / `Basics.Anchor` planning, `DayPlanScreen`, upgraded `ReviewScreen`, and Band-End / Evening Wrap cadence; includes exact per-phase subagent file ownership. |

## Path prefixes used in Plan 42

| Short | Full path |
|---|---|
| `core/` | `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/` |
| `memory/` | `core/memory/` |
| `local/` | `core/memory/local/` |
| `app/` | `app/src/main/java/com/kbhatiya999/jarvis/` |
| `tests/` | `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/` |
