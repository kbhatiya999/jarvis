# Plan 63: Modular Skill Decomposition

Splits the ~164k-char `jarvis` monolith for Gemini Web into a lean **~33k-char Core Kernel** (`jarvis`) plus focused domain skills (`jarvis-coach`, `jarvis-audit`, `jarvis-ledger`, and `jarvis-usage` `v5`), reusing canonical `SkillParts` Cypher shapes/queries without duplicating templates and keeping `SCHEMA_VERSION = 5` and all monorepo guard tests intact.

---

### 63/1.1 Modular `SkillParts` Subset Composition & Domain Skill Registry (`:shared`)
- [SkillText.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SkillText.kt): Added `geminiParts(partIds, addendum, compactSetup)` with `COMPACT_GEMINI_TOOLS`, `COMPACT_GEMINI_CLOCK`, and compact `SETUP` check composition using canonical `SkillParts.body { ... }` and `by: 'gemini:$SKILL_VERSION'`.
- [GeminiSkill.kt](../../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiSkill.kt): Added `coreKernelInstructions()` (`33,017` chars), `coachInstructions()` (`jarvis-coach` `v1`, `30,133` chars), `auditInstructions()` (`jarvis-audit` `v1`, `46,305` chars), and `ledgerInstructions()` (`jarvis-ledger` `v1`, `16,807` chars) alongside `jarvis-usage` (`v5`, `6,854` chars) in `GeminiSkill.registry()`.
- [GeminiSkillTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiSkillTest.kt): Added `theModularRegistrySplitsCoreKernelAndDomainSkillsCleanly` asserting all 5 registry entries, zero unresolved placeholders, and `30_000..35_500` Core Kernel bounds.

### 63/1.2 `Settings → Skill` Modular UI & Pixel Deploy (`:app`)
- [GeminiSetupScreens.kt](../../app/src/main/java/com/kbhatiya999/jarvis/GeminiSetupScreens.kt): Updated `GeminiSkillScreen` so every card in `GeminiSkill.registry()` uses `spec.instructions()`, displays char count + version/sync badge, exposes per-skill **Copy instructions** / **Recreate skill**, and keeps **Copy full monolith** inside `jarvis` `Fields`. Verified all Gradle gates + installed signed release `versionCode=3650236` onto Pixel.
