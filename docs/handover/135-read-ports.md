# 135 Read ports

Read queries in `shared/` move behind domain ports with Neo4j adapters in one package (D5 / A3).

### 135/1.1

Fourth and final `shared/` slice of D5 (after `122/1.1`, `124/1.1`, and `130/1.1`). Pure Kotlin Multiplatform read ports now live in `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/ReadPorts.kt` (stdlib only, no Cypher, no JSON, no database names), with Neo4j adapters in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/neo4j/`. Behaviour is unchanged: every statement is byte-identical, keeps the same parameters and exception propagation, and runs through the walled `GraphStore`.

**Families moved (whole families):**
- **Feature, runtime, hand-off, checklist & item-history reads** (`MemoryReadPort` / `Neo4jMemoryReads`, with `PlanCheckRecord`, `HandOffReplyResult`, `ItemHistoryRecord`):
  - `readPhoneSyncVersion` (`LivingDayUseCase.kt`): `PhoneSync.version` lookup.
  - `readProfile` (`SkillRuntime.kt`): reuses `SkillText.PROFILE_QUERY`. `SkillRuntime` keeps a default `Neo4jMemoryReads(graph)` argument so existing unit tests calling `SkillRuntime(chat, graph)` continue to compile unchanged.
  - `readPlanFacts` (`Memory.kt`): reuses `PlanCheck.QUERY` and `PlanCheck.facts(...)`.
  - `readHandOffReplies` (`Memory.kt`): `checkHandOffs()` union query returning `rowCount` and `titles`.
  - `readLastTalkMoveId` (`WakeLifecycleUseCase.kt`): `lastTalkMove(since)`.
  - `readChecklistBodies` (`LivingWorldUseCase.kt`): `livingFetchChecklistBodies(ids)` (moved out of `NowActionOps.kt` in `133/1.1`).
  - `readItemHistory` (`ItemMutationsUseCase.kt`): `:Event` timeline query matching `ItemHistory.timelineStatement` and `ItemHistory.fromGraphRows` (excluding raw `was` blobs and respecting visibility).
- **Setup & conversion review reads** (`SetupReadPort` / `Neo4jSetupReads`):
  - `countMatchingEvents` (`SetupUseCase.kt`): `checkGeminiTest()`.
  - `countConvertReviewMarks` (`SetupUseCase.kt`): `convertMarksAsync()`.

`Memory.kt` exposes `memoryReads` and `setupReads` as `internal val` instances backed by the walled `graph`. `shared/src/commonMain/` now has zero direct `graph.run(...)` calls (aside from the `rawGraph` adapter delegate in `Memory.kt`) and zero feature `reader.read(...)` calls outside `FastReads`. Existing `ItemHistory`, `PlanCheck`, and `SkillText` helpers/constants stay in place unchanged for tests and callers.

**Still outside `core/memory/neo4j/` (out of scope for this slice):**
- **Admin/setup/schema/runtime files in `core-coach/`**: `MemorySchema.kt`, `MemoryErase.kt`, `MemoryConvert.kt`, `MemoryExport.kt`, `ConversionChecks.kt`, `GraphTools.kt`, `Wall.kt` (`InboxWriter`, `GraphReader`), `PhoneSync.kt`, `Templates.kt`, `local/WriteQueue.kt`, `local/ProfileWrites.kt`, `local/SaidWords.kt`, `local/SenseWriter.kt`, `TieredWall.kt`, `V2Statements.kt`, `Inbox.kt`, `WantCode.kt`.
- **Generic fast-read tool path in `shared/`**: `VoiceToolsUseCase.kt` (`FastReads.neighbours` read-ahead) and `SkillRuntime.kt` (`FastReads.execute` / `GraphTools` for LLM tool calls).

**Not verified:** No Gradle build, test run, or iOS compile was run in this step (symbols, imports, statements, and bracket balance were checked by grep/script only).
