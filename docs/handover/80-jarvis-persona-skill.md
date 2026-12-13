# Plan 80: The `jarvis-persona` Gemini skill

A sixth skill at the end of `GeminiSkill.registry()`, so Gemini can coach in a persona's voice without touching the memory graph.

## 80/1.1 A `jarvis-persona` skill in the registry

Added `jarvis-persona` (`GeminiSkill.PERSONA_SKILL_NAME`, `PERSONA_SKILL_VERSION = 1`, `requiresContractSync = false`) as the last entry in `GeminiSkill.registry()` in [GeminiSkill.kt](../../core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiSkill.kt), backed by standalone `GeminiSkill.personaInstructions()` (no `SkillText.geminiParts`, no Cypher). The skill switches, tunes, and coaches in a persona's voice—opening in 2–3 sentences with one fitting lens from `decisionLenses`, picking purpose-keyed lines from `coach.linesByPurpose`, keeping wake/shutdown replies to 1–2 words, and preserving node codes and `[said]` quotes—while routing any graph reads or writes to `@jarvis` or `@jarvis-coach`.

The instructions template `PersonaGifPurpose.entries` and `PersonaPluginRegistry.MJ` (`id`, `displayName`, `voiceTriggers`) from [PersonaPlugin.kt](../../core-persona/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/persona/PersonaPlugin.kt), carry a copy of the bundled pack `app/src/main/assets/personas/mj/mj.zip` coach block (and `PersonaSkillTest` fails if they differ), document both the pack manifest `coach` block ([PackModel.kt](../../core-persona/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/persona/pack/PackModel.kt), [manifest.v2.json](../../tools/persona_studio/schema/manifest.v2.json)) and app import JSON (`PersonaPluginRegistry.parseJsonPack`, noting reserved `default` and `mj` ids), and provide a fenced JSON import example for saving chat tweaks via the Persona screen's Paste JSON pack button.

**Trap:** Gemini cannot read which persona is active on the phone because it is a local phone setting, not stored in the memory graph. The instructions forbid claiming to know or to have changed the phone's setting; Gemini uses the persona named or pasted in chat, or asks once or falls back to Default (`80/1.1`).

Verified by [PersonaSkillTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/PersonaSkillTest.kt) and the updated registry name list assertion in [GeminiSkillTest.kt](../../shared/src/androidUnitTest/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiSkillTest.kt).
