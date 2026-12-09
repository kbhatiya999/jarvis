# Plan 61: Tiered `inboxWall` (`Tier A` Sub-Second Direct Writes + `:PhoneChange` Audit)

Introduces a strict two-tier `inboxWall` write boundary (`SCHEMA_VERSION = 5` unchanged): bounded single-node scalar edits and `State {slot: 'day_mode'}` updates execute directly in Neo4j in `~300–566 ms` (`Tier A`) with an atomic `:PhoneChange {status: 'applied'}` audit node and `PhoneSync` bump—zero Chrome hops—while multi-node restructuring, WOOP links, `SUPERSEDES` merges, and `NUANCE_FOLLOWUP` reasoning remain on Gemini Web (`Tier B`).

---

### 61/1.1 Plan 61 Handover Scaffold & Architecture Docs
- [README.md](README.md): Added Plan 61 (`61/1.1`–`61/1.3`).
- [ARCHITECTURE.md](../ARCHITECTURE.md) & [DECISIONS.md](../DECISIONS.md): Updated read/write boundary notes and appended `ADR-011`.

### 61/1.2 Tier A Direct Cypher Allowlist & `WalledGraph` Integration (`:shared`)
- [TieredWall.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/TieredWall.kt): Added exact allowlisted Cypher constants `DIRECT_NODE_STATEMENT` (updating `essential`, `win_start`, `win_end`, `prep_lead_min`, `due_at`, `next_nudge_at`, `horizon` in `today|week|month|future`, `status` in `done|active|waiting`, `done_at`, `window_end`, clearing `nudge_action`/`nudge_reason`, recording `:PhoneChange {status: 'applied', settled_by: 'phone'}`, and bumping `PhoneSync.version`) and `DIRECT_DAY_MODE_STATEMENT` (`State {slot: 'day_mode'}` + `:PhoneChange {status: 'applied'}` + `PhoneSync`), plus `canApplyDirectNode`, `buildDirectNodeWrite`, and `buildDirectDayModeWrite` (`KIND = "tier-a"`).
- [Wall.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Wall.kt): Updated `WalledGraph.allowed` to permit `TieredWall.allowed(statement)` by exact statement equality while continuing to refuse arbitrary Cypher writes.
- [DirectKnob.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/DirectKnob.kt) & [Tools.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Tools.kt): Extended `DirectKnob.Spec` and `Tools.SET_ITEM_FIELD` with optional `horizon` and `status` fields for `<1s` Tier A direct updates.
- [Memory.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt) & [GeminiPromptComposer.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiPromptComposer.kt): Updated `applyDirectKnobUpdate`, `setDayMode`/`voiceSetDayMode` (`persistDirectDayMode`), and `flushQueue()` to execute Tier A writes directly (queueing offline under `TieredWall.KIND` and falling back to Tier B Chrome handover only when ineligible or missing from Neo4j), and noted Tier A `:PhoneChange {status: 'applied'}` audit nodes in `GeminiPromptComposer.compose`.

### 61/1.3 `ReviewScreen` Progress Copy & Live Verification (`:app` + Gradle + Pixel)
- [ReviewScreen.kt](../../app/src/main/java/com/kbhatiya999/jarvis/ReviewScreen.kt): Changed `onDirectEssential` status text from `"Opening Gemini…"` to `"Saving…"`.
- Verified `:shared:testDebugUnitTest`, `:shared:compileKotlinIosArm64`, `:app:assembleDebug`, `:app:lintDebug`, signed release build (`versionCode=3650020`), and live Pixel `Flexible` toggle on `ROUTINE-23` (`I/TieredWall: Tier A direct write ... in 566ms (sync=93) -> :PhoneChange(applied)`, zero Chrome launch).
