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
| [50-unified-accessibility-and-indicator.md](50-unified-accessibility-and-indicator.md) | Consolidates `AppWatcher` and `GeminiAccountWatcher` into one `"Jarvis"` Accessibility service, adds colored `AccessibilityTileService` + standing status-bar indicator + 1-tap `Turn off` for payments (`50/1.1`–`50/1.3`). |
| [51-voice-note-and-edit-recall.md](51-voice-note-and-edit-recall.md) | Broadens voice `quick_capture` + anti-hallucination rule in `Prompts`/`Jarvis`, routes `EditLane` past-recall misses to `truth` and Gemini follow-up notes to `note` (`51/1.1`–`51/1.3`). |
| [52-skill-v22-para-redesign-and-app-fidelity.md](52-skill-v22-para-redesign-and-app-fidelity.md) | Aligns Skill v22 holistic PARA/Routine redesign shapes, queries & charter rules (`Q_PARA_ALL`, `Q_AUDIT`, `prep_lead_min`, `PhoneSync`) with `0s` sync propagation, midnight-safe `RoutineSchedule`, `Overlay` conflict fidelity, and pre-window `ReadyChecks` / `NowScreen` UI (`52/1.1`–`52/3.4`). |
| [53-coaching-glossary-help.md](53-coaching-glossary-help.md) | Adds shared `CoachingGlossary` (3 groups, 12 terms) in `:shared` and read-only `GlossaryScreen` with 1-tap copy under Settings → Help (`53/1.1`–`53/1.3`). |
| [54-recreate-skill-automation.md](54-recreate-skill-automation.md) | Adds `"Recreate skill"` button on `GeminiSkillScreen` and Chrome Accessibility automation to delete and recreate `jarvis` in Gemini Skills (`54/1.1`–`54/1.3`). |
| [55-aura-google-login-automation.md](55-aura-google-login-automation.md) | Passes saved Google email `login_hint` to Aura MCP OAuth, links Google account setup on Memory sign-in screens, and automates Neo4j Aura `"Continue with Google"` flow in Chrome (`55/1.1`–`55/1.3`). |
| [56-jarvis-audit-subcommand-and-hygiene.md](56-jarvis-audit-subcommand-and-hygiene.md) | Adds `@jarvis audit` Skill v23 workflow, additive `audit_mark`/`audit_reason`/`audit_at` markers, enriched `Q_PARA_ALL` & PARA+GTD `Q_AUDIT`, direct Collapse/Expand/Revise shapes (`0` phone-lane chars), phone-vs-audit parity, and calm `ReviewScreen` / `ItemDetailScreen` hooks (`56/1.1`–`56/3.3`). |
| [57-audio-focus-interruption-fallback.md](57-audio-focus-interruption-fallback.md) | Unifies `requestFocus()` across `ActiveModeService` and `AndroidAudio`, ignores brief `AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK`, and handles `AUDIOFOCUS_LOSS`/`AUDIOFOCUS_LOSS_TRANSIENT` during unaddressed `WAKE_SOURCE` / `TimedReminders` opening speech via `undelivered()` / `offerTalk()` fallback without burning `morningDay`, `bandEndKey`, `WakeLog`, `RAISED_NOW`, or `Status.SAID` (`57/1.1`–`57/1.3`). |
| [58-skill-v24-consolidation-and-rescue.md](58-skill-v24-consolidation-and-rescue.md) | Adds `SHAPE_APPEND_NOTE`, `FILING_CONSOLIDATION`, cross-container full-body preference lookup, hard-deadline `>= 2x` Rescue/WOOP triage, semantic `@jarvis audit` sprawl folding, and answer-only bundled Q&A handling in `geminiPart` (`SKILL_VERSION = "24"`, `+0` phone-lane chars) (`58/1.1`–`58/1.3`). |
| [59-voice-attention-coach-and-autonomous-dispatch.md](59-voice-attention-coach-and-autonomous-dispatch.md) | Ships the proactive `AttentionDetector`/`AttentionPacer` + 6-mode coach (`CoachingModes`, start-only `win_end = null` checkpoints, `FractalAlignment`, `DayMode`), zero-429 `LocalGraphContext`, `inboxWall`-safe `DirectKnob` + `GeminiPromptComposer` autonomous dispatch with conditional `120s` `PhoneSync` auto-return, `ReviewScreen` Readiness/Day Mode/Audit UI, `jarvis-usage` v2 multi-skill screen, and returning-user `Quick Reconnect` (`59/1.1`–`59/4.1`). |

## Path prefixes used in Plan 42

| Short | Full path |
|---|---|
| `core/` | `shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/` |
| `memory/` | `core/memory/` |
| `local/` | `core/memory/local/` |
| `app/` | `app/src/main/java/com/kbhatiya999/jarvis/` |
| `tests/` | `shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/` |
