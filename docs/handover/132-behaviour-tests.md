# 132 Remaining file-reading tests audited

The eight remaining tests flagged for reading files as strings were checked. Only one read Kotlin source files; the other seven read data fixtures, exported files, XML manifests, or the schema contract doc.

### 132/1.1

Production code did not change.

**Remade:** `WallTest.theUnwalledGraphIsUsedOnlyByTheOwnersSettingsActions` read `Memory.kt`, `SetupOps.kt`, and walked `src/commonMain` as text to pin `rawGraph` and `settingsActionGraph` placement. It is replaced by `WallTest.memoryGraphIsWalledWhileSettingsActionDoorReachesTheRawGraph`, a behaviour test checking that `Memory.graph` refuses arbitrary writes and passes `Inbox.STATEMENT` when `inboxWall` is on, while `Memory.settingsActionGraph()` reaches the raw graph directly. It does not depend on which file code lives in.

**Kept:**
- `BridgeTest` — reads the `bridge-fixture.json` data fixture to verify WebCrypto/Kotlin agreement.
- `CoreSafetyGuardTest` — reads `AndroidManifest.xml`, backup/network/accessibility XML configs, and the bundled `sslcom_tls_rsa_root_ca_2022.pem` certificate (plus `AppStateStore` / `ActiveStateStore` persistence behaviour).
- `GeminiSkillTest` — reads the generated `gemini-skill.md` export and the bundled `mj.zip` pack's `manifest.json` fixture.
- `EvalSetTest` — reads eval talk/question data fixtures, `last-run.json`, and `.gitignore` (keeping `eval/personal/` out of git).
- `ConvertLiveTest` — optionally reads an exported Neo4j JSON file (`JARVIS_IMPORT_EXPORT_FILE`).
- `SchemaDocGuardTest` — reads `docs/SCHEMA.md` (the schema contract) and the generated `docs/init.cypher` export.
- `ReplaceLiveTest` — optionally reads an exported Neo4j JSON file (`JARVIS_IMPORT_EXPORT_FILE`).

**No longer checked by any test** (check by review): that no other file in `commonMain` calls `Memory.settingsActionGraph()` or `rawGraph`, and that `SetupOps.kt` passes `settingsActionGraph()` only to the export/backup/erase/convert/schema helpers.

**Not compiled or run here:** verified by grep only.
