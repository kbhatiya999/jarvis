# 130 Command ports

Write commands move behind domain ports with Neo4j adapters in one package (D5 / A3).

### 130/1.1

Third slice of D5 (after `122/1.1` and `124/1.1`). Pure Kotlin Multiplatform write-command ports now live in `domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/CommandPorts.kt` (stdlib only, no Cypher, no JSON, no database names), with Neo4j adapters in `core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/neo4j/`. Behaviour is unchanged: same statements, params, `:PhoneChange` audit records, queueing and `WalledGraph`/`TieredWall`/`Inbox` rules.

**Families moved (whole families):**
- **Tier-A direct writes** (`TierACommandPort` / `Neo4jTierACommands`, with `ItemFieldPatch`): item scalar patches (`setItemFitImpl`, `setItemDueImpl`, `waitForItemImpl`, `writeHorizonDirect`, `livingApplyDirectImpl`, `VoiceEditOps`), day mode (`WakePlanOps`), area review stamp (`markAreaReviewedImpl`), appointment create/move/cancel and checklist body updates (`NowActionOps`).
- **V2 GTD screen writes** (`V2GtdCommandPort` / `Neo4jV2GtdCommands`): all six `V2Statements` operations in `V2Ops.kt` (`clarifyNode`, `clarifySaid`, `clarifyProject`, `setItemProperties`, `addFolderNote`, `setHorizonLevel`).
- **Direct item mutations** (`ItemMutationCommandPort` / `Neo4jItemMutationCommands`): all seven `!wall` writes in `ItemMutations.kt` (`setFit`, `setAppointmentTiming`, `setDue`, `waitFor`, `pause`, `resume`, `addProjectNextAction`). `runItemMutation` now takes `directWrite: suspend () -> CommandResult` instead of raw Cypher/JSON.
- **Planning, blocker, anchor & code-backfill writes** (`PlanningCommandPort` / `Neo4jPlanningCommands`): `recordBlocker`, `moveHorizonWithBand`, `saveAnchors`, `backfillItemCodes`.
- **Housekeeping, raw said-words, talk transcript & outcome writes** (`MemoryWritePort` / `Neo4jMemoryWrites`): `sendHeartbeat` (`QueueFlushUseCase`), `recordTalkOutcome` (`WakeLifecycleOps`), `recordSaidWords` (`CaptureOps`), `recordTalkTranscript` (`Memory.kt`).

`Memory.kt` exposes all five ports as `internal val` instances backed by the walled `graph` and `queue`. `shared/src/commonMain` now has zero `QueuedWrite(` calls and zero direct write `graph.run(...)` calls. Existing `TieredWall`, `V2Statements`, `Inbox`, `PhoneSync`, `SaidWords`, `WantCode` and `Templates` constants/helpers stay in place unchanged so statement-matching tests and `app/src/main/java/com/kbhatiya999/jarvis/living/LivingPhoneData.kt` keep compiling.

**Still outside `core/memory/neo4j/`:**
- **Read queries in `shared/`**: `ItemHistory.kt`, `LivingDayOps.kt` (`PhoneSync.version`), `Memory.kt` (`PlanCheck.QUERY`, `checkHandOffs`), `NowActionOps.kt` (checklist body fetch), `SetupOps.kt` (Gemini test check, `convert_review` counts), `SkillRuntime.kt` (`PROFILE_QUERY`), `WakeLifecycleOps.kt` (`lastTalkMove`).
- **Admin/setup/runtime writes & statement homes in `core-coach/`**: `MemorySchema.kt`, `MemoryErase.kt`, `MemoryConvert.kt`, `GraphTools.kt`, `Wall.kt` (`InboxWriter`), `PhoneSync.kt` (`PhoneChangeSender`), `Templates.kt` (`TemplateSender` used by `EditLane.kt` and `JournalUseCase.kt`), `local/WriteQueue.kt` (`flush`), `local/ProfileWrites.kt`, `local/SaidWords.kt`, `local/SenseWriter.kt`, `TieredWall.kt`, `V2Statements.kt`, `Inbox.kt`, `WantCode.kt`.

**Not verified:** No Gradle build, test run, or iOS compile was run in this step (symbols, imports, and bracket balance were checked by grep/script only).
