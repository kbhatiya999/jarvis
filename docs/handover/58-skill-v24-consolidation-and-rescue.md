# Plan 58: Skill v24 Reference Consolidation, Personal Profiles & Hard-Deadline Rescue

Eliminates `:Note` / `:Resource` sprawl, enables durable URL enrichment and cross-container personal preference lookup, splits hard-deadline neglected triage toward Rescue coaching / WOOP, and prevents bundled phone-fallback Q&A requests (`why=no model is usable on this phone`) from being filed as synthetic `:Note` or `:Task` nodes — strictly inside `geminiPart` with `+0` characters added to all 7 phone lanes (`SKILL_VERSION = "24"`, `164,860` chars, `SCHEMA_VERSION = 5` unchanged).

---

### 58/1.1 Plan 58 Handover Scaffold
- [README.md](README.md): Added Plan 58 (`58/1.1`–`58/1.3`).

### 58/1.2 `SHAPE_APPEND_NOTE`, `FILING_CONSOLIDATION`, Hooks & `SKILL_VERSION = "24"` (`:shared`)
- [SkillParts.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillParts.kt):
  - Added `SHAPE_APPEND_NOTE` (`geminiPart("shape.appendNote", ...)`) taking `(id, entry, event, why)` with non-blank `entry` guard, empty-body newline guard, optional `MERGE (n)-[:FROM]->(e)`, `n.updated_at` / `n.by` update (bumping `WorkingSet.max_upd_ms`), empty-`why` guard on the `transition` `Event`, and `toString(n.updated_at)` return.
  - Added `FILING_CONSOLIDATION` (`geminiPart("filing.consolidation", ...)`) inside `FILING_MORE` covering: (1) living reference `:Note` consolidation under owning `:Area`s (inventory maps and personal health/dietary baselines); (2) `:Resource` container/child-`:Note` routing (`Saved Links & Watchlist` or topic `:Resource`), public URL lookup + durable `[context pending]` fallback with `Capture` settled `filed` and replacement via `SHAPE_EDIT_ITEM`; (3) cross-container lookup inspecting topic `:Resource` `:Note`s alongside owning `:Area` living reference/principle `:Note`s with full `n.body` read by id (`'normal'`/`'private'`).
  - Added Plan 58 hooks in `FILING_CAPTURES`, `CHARTER_CLEANSE` (`- NEGLECT.` preserving soft/optional keep/defer/drop substrings while routing `due_kind = 'hard'` pushed `>= 2x` into Rescue coaching / WOOP), `ASK_INBOX`, `ASK_AUDIT` (`(b) Collapse` semantic check for sibling micro-inventory `:Note` clusters and trivial 1-note ad-hoc `:Resource` sprawl), and `HOST_GEMINI` (bundled read-only Q&A / `why=no model is usable on this phone`).
- [SkillText.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillText.kt): Bumped `SKILL_VERSION` from `"23"` to `"24"`.

### 58/1.3 Living Docs, Generated Skill & Test Verification (`docs/` + `androidUnitTest`)
- [SCHEMA.md](../SCHEMA.md) & [BEHAVIOR_SPEC.md](../BEHAVIOR_SPEC.md): Updated `EXPECTED_SKILL_VERSION = 24` and documented Skill v24 reference consolidation, cross-container preference recall, hard-deadline neglect split, and bundled read-only Q&A rules.
- [gemini-skill.md](../archive/2026-12-05/v3/gemini-skill.md): Regenerated via `JARVIS_WRITE_GEMINI_SKILL=1` (`164,860` chars).
- Tests (`ContractTest.kt`, `MethodologyTest.kt`, `HandshakeTest.kt`, `PlanAheadGuardTest.kt`, `CaptureFilingTest.kt`, `SkillPlanRecordTest.kt`, `HandOverEverythingTest.kt`, `SkillKitTest.kt`, `TemplatesTest.kt`, `GeminiSkillTest.kt`, `PromptGoldenTest.kt`):
  - Updated `"23"` -> `"24"` fixtures and `PromptGoldenTest` (`gemini skill`: `164,860` chars, `f6cb1d20dc652ba07c58312afd529562e64f9a163129b28ec5fc8e8e274f686b`; `gemini convert instructions`: `178,294` chars, `f43734ae2023b3142eefdbf381051fd6abf3f5b707addb7f0e29ca913e9dd4d2`; all 7 phone lanes unchanged).
  - Registered `"filing.consolidation"` and `"shape.appendNote"` in `SkillKitTest` (`geminiOnly`) and added `TemplatesTest.appendNoteAndPlan58RulesAreBoundAndGuarded`; scoped `GeminiSkillTest.theConvertInstructionsAreTheWholePlainSkillPlusTheConvertSection` skill-add-on check so `:Note.body` append shapes are permitted while `"append it"` / `"append to the skill"` stay forbidden.
  - Verified all 4 Gradle gates (`:shared:testDebugUnitTest`, `:app:assembleDebug`, `:app:lintDebug`, `:shared:compileKotlinIosArm64`) and zero `> IN PROGRESS` / `> FUTURE DRAFT` markers in `docs/handover/`.
