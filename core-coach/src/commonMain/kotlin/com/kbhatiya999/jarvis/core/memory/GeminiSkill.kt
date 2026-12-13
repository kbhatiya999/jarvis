package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import com.kbhatiya999.jarvis.core.persona.pack.PackCoach

/**
 * The Jarvis skill as the Gemini app needs it: what a person pastes into Gemini when creating the skill. Built from the same text the
 * phone runs ([SkillText]), so the two cannot drift. The app offers it with "Copy the Gemini skill", and it is written to
 * docs/v3/gemini-skill.md by `GeminiSkillTest` (which fails if the file and this code differ).
 */
object GeminiSkill {
    const val NAME = "jarvis"

    /** What the Gemini connector for the Neo4j MCP is called. The skill's text says "the Jarvis Memory connector", so this must match. */
    const val CONNECTOR_NAME = "Jarvis Memory"

    const val DESCRIPTION = "The user's Jarvis, backed by the Jarvis Memory connector. Use whenever the user tells you something about " +
        "their life, plans, wants, hurdles, routines, habits, deadlines or how something went, asks what you know or remember, asks what " +
        "you can do, wants to look back or plan ahead, or asks you to sort what they have told you."

    const val USAGE_NAME = "jarvis-usage"
    const val USAGE_VERSION = 5
    const val USAGE_DESCRIPTION = "Translates plain-language notes, links, questions, and coaching nuance into invariant-safe @jarvis instructions before calling @jarvis."

    const val COACH_NAME = "jarvis-coach"
    const val COACH_VERSION = 2
    const val COACH_DESCRIPTION = "Specialized Jarvis coaching skill for Boundary Overrun Cascades, WOOP obstacles & stateful Resolutions, parked milestones, fractal alignment, and progressive nudge_reason drill-downs."

    const val AUDIT_NAME = "jarvis-audit"
    const val AUDIT_VERSION = 1
    const val AUDIT_DESCRIPTION = "Specialized Jarvis graph hygiene skill for PARA+GTD Q_AUDIT sweeps, STT SUPERSEDES/Archive merges, <=8 project cap trimming, and stale >7d auto-archiving."

    const val LEDGER_NAME = "jarvis-ledger"
    const val LEDGER_VERSION = 2
    const val LEDGER_DESCRIPTION = "Specialized Jarvis reference ledger skill for canonical inventory maps, links, first-class Experience->Conclusion observations, unit prices, and credit-card T&C / IOU rules."

    const val PERSONA_SKILL_NAME = "jarvis-persona"
    const val PERSONA_SKILL_VERSION = 1
    const val PERSONA_SKILL_DESCRIPTION = "Switches, tunes, and coaches in a Jarvis persona's voice using style instructions, decision lenses, and purpose-keyed lines without writing to the memory graph."

    data class SkillSpec(
        val id: String,
        val name: String,
        val description: String,
        val version: Int,
        val requiresContractSync: Boolean,
        val roleLabel: String,
        val instructions: () -> String,
    )

    fun registry(): List<SkillSpec> = listOf(
        SkillSpec(
            id = NAME,
            name = NAME,
            description = DESCRIPTION,
            version = SkillText.SKILL_VERSION.toIntOrNull() ?: Contract.EXPECTED_SKILL_VERSION,
            requiresContractSync = true,
            roleLabel = "Core Kernel · graph invariants, TieredWall & routing",
            instructions = ::coreKernelInstructions,
        ),
        SkillSpec(
            id = COACH_NAME,
            name = COACH_NAME,
            description = COACH_DESCRIPTION,
            version = COACH_VERSION,
            requiresContractSync = false,
            roleLabel = "Boundary Overruns, WOOP & Fractal Alignment",
            instructions = ::coachInstructions,
        ),
        SkillSpec(
            id = AUDIT_NAME,
            name = AUDIT_NAME,
            description = AUDIT_DESCRIPTION,
            version = AUDIT_VERSION,
            requiresContractSync = false,
            roleLabel = "Graph hygiene, STT merges & cap <= 8",
            instructions = ::auditInstructions,
        ),
        SkillSpec(
            id = LEDGER_NAME,
            name = LEDGER_NAME,
            description = LEDGER_DESCRIPTION,
            version = LEDGER_VERSION,
            requiresContractSync = false,
            roleLabel = "Inventory maps, links, prices & IOUs",
            instructions = ::ledgerInstructions,
        ),
        SkillSpec(
            id = USAGE_NAME,
            name = USAGE_NAME,
            description = USAGE_DESCRIPTION,
            version = USAGE_VERSION,
            requiresContractSync = false,
            roleLabel = "Plain-language → @jarvis translator",
            instructions = ::usageInstructions,
        ),
        SkillSpec(
            id = PERSONA_SKILL_NAME,
            name = PERSONA_SKILL_NAME,
            description = PERSONA_SKILL_DESCRIPTION,
            version = PERSONA_SKILL_VERSION,
            requiresContractSync = false,
            roleLabel = "Persona voice, lenses & pack tuning",
            instructions = ::personaInstructions,
        ),
    )

    fun find(nameOrId: String): SkillSpec? = registry().firstOrNull { it.id == nameOrId || it.name == nameOrId }

    private val CORE_KERNEL_PART_IDS = setOf(
        "persona",
        "graph.header", "graph.para", "graph.notes", "graph.v6", "graph.want", "graph.acting", "graph.talk",
        "graph.capture", "graph.phoneChange", "graph.contract", "graph.edges", "graph.active", "graph.visibility",
        "filing.captures", "filing.phoneChanges",
        "shapes.header", "shape.capture", "shape.fileTask", "shape.fileProject", "shape.fileResource",
        "shape.fileArea", "shape.fileRoutine", "shape.moveHome",
        "shape.editItem", "shape.appendNote",
        "shape.linkCapture", "shape.settleCaptures", "shape.settlePhoneChange",
        "shape.phoneSynced", "shape.geminiSession", "shape.contract",
        "charter.header", "charter.a1",
        "ask.header", "ask.contract", "ask.inbox", "ask.phone",
        "queries.header", "query.today1", "query.captures",
        "query.phoneChanges", "query.contractAge",
    )

    private val COACH_PART_IDS = setOf(
        "persona",
        "graph.header", "graph.para", "graph.notes", "graph.v6", "graph.want", "graph.rhythm", "graph.acting", "graph.ask", "graph.edges", "graph.active",
        "shapes.header", "shape.fileObstacle", "shape.resolution", "shape.fileRoutine", "shape.fileTask", "shape.planStep", "shape.result", "shape.postpone",
        "shape.editItem", "shape.routine", "shape.applyReorgHorizon", "shape.phoneSynced",
        "charter.header", "charter.plan", "charter.routines", "charter.cleanse",
        "ask.header", "ask.today", "ask.planned", "ask.standing",
        "queries.header", "query.slipping", "query.missed", "query.checkin", "query.planned", "query.stepLoad",
    )

    private val AUDIT_PART_IDS = setOf(
        "persona",
        "graph.header", "graph.para", "graph.notes", "graph.want", "graph.ask", "graph.edges", "graph.active",
        "filing.consolidation",
        "shapes.header", "shape.markAudit", "shape.clearAudit", "shape.mergeNodes", "shape.convertWant",
        "shape.convertNoteToRoutine", "shape.pauseResume", "shape.endAndArchive", "shape.moveHome", "shape.appendNote",
        "shape.settleCaptures", "shape.settlePhoneChange", "shape.phoneSynced",
        "charter.header", "charter.reorg", "charter.cleanse",
        "ask.header", "ask.audit", "ask.inbox",
        "queries.header", "query.audit", "query.paraAll", "query.waiting", "query.flexRoutines",
    )

    private val LEDGER_PART_IDS = setOf(
        "persona",
        "graph.header", "graph.para", "graph.notes", "graph.v6", "graph.edges", "graph.visibility",
        "filing.consolidation",
        "shapes.header", "shape.fileResource", "shape.fileArea", "shape.fileTask", "shape.experience", "shape.conclusion", "shape.editItem", "shape.appendNote", "shape.phoneSynced",
        "ask.header", "ask.recall", "ask.stored",
        "queries.header", "query.recall", "query.same", "query.paraAll",
    )

    /** Lean ~30-35k char Core Kernel for `jarvis`: fast everyday PARA/GTD writes, TieredWall awareness, and domain-skill routing. */
    fun coreKernelInstructions(): String = SkillText.geminiParts(
        partIds = CORE_KERNEL_PART_IDS,
        addendum = """
MODULAR JARVIS KERNEL (v${SkillText.SKILL_VERSION}, Schema v${Contract.SCHEMA_VERSION}) & TIERED INBOX WALL:
- Schema v6 Additions (`PROJECT-10`): Support `parked_until` on `:Task`/`:Want` (open-until-release milestone tickets with zero immediate action stay silent until `parked_until`), first-class `:Experience` (`health_dip` | `purchase_obs` | `life_event`) `-[:SUPPORTS]->(:Conclusion)` nodes, and stateful `:Resolution` (`trying` | `worked` | `failed` | `superseded`) experiments `-[:RESOLVES]->(:Obstacle)`.
- TieredWall (`status: 'applied'`): Any `:PhoneChange {status: 'applied', settled_by: 'phone'}` nodes were already committed directly on Neo4j by the Android app under Tier A (never revert, duplicate, or re-apply them unless asked; settle remaining `status = 'new'` entries and end with `SHAPE_PHONE_SYNCED` so the phone updates in 0s).
- Domain-Skill Routing Pointers (invoke `@jarvis-coach`, `@jarvis-audit`, `@jarvis-ledger`, `@jarvis-usage` for deep dedicated workflows, or handle inline concisely when explicitly instructed in a single handover prompt):
  * **Coaching / WOOP / Boundary Overrun / Fractal Alignment / Nuance Drill-Down (`@jarvis-coach`):** Evening shutdown overruns (3-step salvage + tomorrow sleep/DayMode buffer + `>= 2`/7d escalation), hard-deadline `>= 2x` Rescue (`:Obstacle` + `:Protocol`), parent-outcome vs. flexible-tactic splits, and `nudge_action = 'clarify'` progressive `nudge_reason` write-backs.
  * **Graph Hygiene / STT Merges / Cap Trimming (`@jarvis-audit`):** `@jarvis audit` (`Q_AUDIT`), keeping active `:Project <= 8`, single-home `[:IN]` repair, STT `SUPERSEDES` + `Archive` (`status = 'dropped'`) merges, and auto-archiving unlinked `> 7d` `review`/`ungrounded` captures.
  * **Living Reference & Price Ledger (`@jarvis-ledger`):** Living Area household inventory notes (`Item | Details | Exact Location`), topic/catch-all URL Resources (`URL — 1-line topic/why`), personal health/dietary profile notes + cross-container lookup, grocery unit-price notes, and credit-card T&C / IOU rules.
  * **Plain-Language Translator & Rant Extraction (`@jarvis-usage`):** Converting informal notes/links/rants into invariant-safe PARA writes cleanly.
""".trim(),
        compactSetup = true,
    )

    fun coachInstructions(): String = SkillText.geminiParts(
        partIds = COACH_PART_IDS,
        addendum = """
DOMAIN SKILL: @jarvis-coach (v$COACH_VERSION) — Specialized Deep Coaching, Boundary Overruns, WOOP & Fractal Alignment
1. **Boundary Overrun Cascade (`ROUTINE-28` / Shutdown Checkpoints):** Never log a passive `missed` Event alone when late work overruns an evening boundary. Run the 3-step recovery atomically before `SHAPE_PHONE_SYNCED`:
   - (a) Tonight salvage: record `:Event {type: 'boundary_overrun'}`, set hard tonight stop-time check-in (`next_nudge_at`), adapt passed evening essentials (low-friction fallback meal, morning backup commute for missed cab cutoff), and skip non-essential late chores.
   - (b) Tomorrow/week protection: protect 7-8h sleep against tomorrow's earliest hard deadline and recommend `DayMode` (`WFH` if flexible) or deferring morning non-essentials.
   - (c) Chronic drift (`>= 2` `boundary_overrun` Events in 7 days): create/update WOOP `(:Obstacle:Note)-[:BLOCKS]->(w)` + if-then `(:Note {kind: 'protocol'})-[:RESOLVES]->(o)`.
2. **Hard-Deadline `>= 2x` Rescue, Parked Milestones (`parked_until`) & Stateful `:Resolution` Lifecycles:** Never suggest dropping a `hard` deadline pushed 2+ times; check existing `(:Resolution)-[:RESOLVES]->(:Obstacle)` history FIRST so failed solutions (`status: 'failed'`) are never re-suggested, record every attempt using `SHAPE_RESOLUTION` (`trying` -> `worked` | `failed` | `superseded` + `outcome_note`), and park open-until-release tickets (`parked_until` + `waiting_on`) so the phone coach stays silent until release.
3. **Fractal Alignment & Parent Standard Split:** Separate interchangeable flexible tactics (`essential = false` + substitution note in `body`) from enduring owning standards (`essential = true`). Ensure active tasks/routines serve an owning `Project`/`Area` and stalled Projects have an active next-action `Task`.
4. **Autonomous-First + Progressive `nudge_reason` Loop:** Never stall asking questions in Chrome chat. Decide autonomously whenever context supports it (logging a 1-line assumption in `body`), OR if genuinely ambiguous write ONE next concrete detail question to `nudge_reason` (`nudge_action = 'clarify'`, `next_nudge_at` near now) so the phone coach asks it on the next pitch. Finish with `SHAPE_PHONE_SYNCED`.
""".trim(),
    )

    fun auditInstructions(): String = SkillText.geminiParts(
        partIds = AUDIT_PART_IDS,
        addendum = """
DOMAIN SKILL: @jarvis-audit (v$AUDIT_VERSION) — Specialized Graph Hygiene, STT Merges & Project Cap Trimming
1. **PARA + GTD `Q_AUDIT` Loop:** Inspect `Q_AUDIT` + `Q_PARA_ALL`. Keep active `:Project <= 8` by merging overlapping projects, converting ongoing maintenance back to Area `:Routine`s, or pausing/deferring excess projects (`status = 'waiting'`, `waiting_on = 'paused'`).
2. **Repair Single-Home `[:IN]` & Sprawl:** Fix zero-home orphans and multi-home duplicates; consolidate 1-line micro-inventory `:Note` clusters and single-link `:Resource` sprawl into canonical living `:Note`s via `SHAPE_APPEND_NOTE`.
3. **STT-Error Merge & Archive:** Whenever a capture was caused by an STT mishearing (e.g., `"rent"` for `"rant"`), copy unique `FROM` quotes/context into any existing canonical node, link `canonical -[:SUPERSEDES]-> corrupted`, clear `nudge_action`/`audit_mark`, and move the corrupted node to `IN -> Archive` (`status = 'dropped'`)—never hard `DETACH DELETE` if unique history exists; fix standalone typos in place with `[STT fix]`.
4. **Stale Ungrounded (`> 7d`) Auto-Archive:** Auto-archive unlinked `audit_mark: 'review' | 'ungrounded'` captures older than 7 days (`status = 'dropped'`, `IN -> Archive`) rather than leaving them queued for voice `nudge_action = 'clarify'`. Clear `audit_mark` after resolving and finish with ONE trailing `SHAPE_PHONE_SYNCED` bump.
""".trim(),
    )

    fun ledgerInstructions(): String = SkillText.geminiParts(
        partIds = LEDGER_PART_IDS,
        addendum = """
DOMAIN SKILL: @jarvis-ledger (v$LEDGER_VERSION) — Reference Inventory Maps, Saved Links, Unit Prices & Financial Ledgers
1. **Living Area Inventory Maps:** Store physical item locations, household gear, appliance serials, and utility IDs in a single canonical living reference `:Note` under their owning `:Area` (e.g., `Home Inventory & Storage Map` in `Area: Home`), appending `Item | Details | Exact Location` via `SHAPE_APPEND_NOTE` instead of creating 1-line notes.
2. **Ad-Hoc URLs, Shorts & Bookmarks:** Match existing topic `:Resource`s first (Recipes in `Recipes`); otherwise append to `Saved Links & Watchlist` (`URL — 1-line topic/why`, or `[context pending]` if zero context, replacing in place once clarified). Never mint single-link `:Resource` nodes.
3. **Personal Profile Notes & Cross-Container Recall:** Store enduring health, digestion, and dietary baselines in a living `:Note` inside their owning `:Area` (`Area: Health`) and read full `n.body` across owning `:Area` + `:Resource` containers when answering queries without duplicating facts.
4. **First-Class `:Experience` → `:Conclusion` Passive Logging & Price Ledger:** Log health dips (`health_dip`), purchase/grocery unit-price observations (`purchase_obs`: store, price, unit_price), and life events (`life_event`) as `:Experience` nodes (`SHAPE_EXPERIENCE`) instead of requiring a manual diary, synthesize recurring patterns into `:Conclusion` (`SHAPE_CONCLUSION`, linked via `SUPPORTS`), and track credit-card T&Cs / IOUs in canonical living `:Note`s under `Area: Money`. Finish writes with `SHAPE_PHONE_SYNCED`.
""".trim(),
    )

    fun usageInstructions(): String = """
# @jarvis Usage Translator (v$USAGE_VERSION)

Role: Convert the user's plain-language captures, links, questions, and schedule nuance into crisp, invariant-safe instructions for `@jarvis`.
Do not invent schema queries yourself; delegate every Neo4j read/write to `@jarvis` (or apply the rules below when preparing the `@jarvis` request).

## Translation & Routing Rules

1. **Living Area inventory notes:** Physical item locations, household gear, appliance serials, and utility IDs belong in a single canonical living reference `:Note` under their owning `:Area` (for example `Home Inventory & Storage Map` in `Area: Home`), appending `Item | Details | Exact Location` rather than creating a separate 1-line note per fact.
2. **Ad-hoc URLs, YouTube Shorts, and bookmarks:** Match an existing topic `:Resource` first; if none fits, append to a single catch-all `:Resource` (`Saved Links & Watchlist`). Always record `URL — 1-line topic/why` (or `[context pending]` when the link's reason is unclear, and replace that line in place rather than duplicating once clarified). Never mint a single-link `:Resource`.
3. **Area personal profile notes & cross-container lookup:** Store enduring personal baselines (health constraints, digestion sensitivities, dietary/taste preferences) in a canonical living reference `:Note` under their owning `:Area` (such as `Area: Health`). Instruct `@jarvis` to cross-read relevant Area profile notes when answering domain questions rather than duplicating facts.
4. **Recipe placement:** Keep cooking ideas, recipes, and food links inside the dedicated Recipes `:Resource` rather than scattering standalone notes.
5. **Hard-deadline Rescue / WOOP triage:** Never suggest dropping a `hard`-deadline item pushed 2+ times. Route it into Rescue/WOOP coaching: identify the concrete obstacle, frame an `:Obstacle` + if-then `:Protocol`, and pick the smallest unblocking next step.
6. **Answer-only bundled questions:** When a pure Q&A question arrives inside a capture or sync bundle, answer the question only — never file the question itself as a `:Note` or `:Task` and never trigger unrequested writes.
7. **Parent-outcome vs. flexible-tactic split:** Separate an interchangeable child tactic (`essential = false` with substitution note) from its enduring parent standard/outcome (`essential = true`).
8. **Conditional / contextual routines:** Encode explicit day or context conditions (`days`, `time_anchor`, `body`, e.g. Office vs. WFH conditions) instead of leaving `essential = null`.
9. **Autonomous-first execution on handover:** Never stall asking clarifying questions in Chrome chat. Decide autonomously whenever graph context supports a safe call; only if conflicting constraints prevent a safe choice, ask `@jarvis` to write the focused follow-up into `nudge_reason` (`nudge_action = "clarify"`) and bump `PhoneSync`.
10. **Progressive detail drill-down:** Each `nudge_reason` follow-up must advance to the next concrete edge case (trigger condition, parent link, or fallback rule) rather than repeating the initial broad question.
11. **Log autonomous assumptions:** Whenever `@jarvis` commits an unconfirmed autonomous decision, instruct it to record a concise assumption line in `body` so it remains auditable and easy to override.
12. **Clean deadline shifts:** Whenever moving `due_at` to a future day, also set `next_nudge_at` to the new check-in time, clear stale `window_end = null`, and move `horizon` off `'today'` so the phone does not re-remind immediately.
13. **Link multi-ticket workstreams:** When multiple tasks/tickets belong to the same system or initiative (for example `ECG V2` / `SLIN-` tickets), connect them with `DEPENDS_ON` or a shared active `Project` (within the `<= 8` cap) so related items traverse together.
14. **Distinguish bounded routines from point-in-time checkpoints:** Give bounded work/habit blocks both `win_start` and `win_end`, but leave `win_end = null` on `<= 5 min` triggers/cutoffs (`win_start` + `prep_lead_min`, or `due_at`) rather than inventing fake windows.
15. **Split bundled start/end bookend routines:** Split bundled routines like *"start and end work on time"* into two separate owning-Area checkpoints (Morning Launch and Evening Shutdown) instead of forcing a single rigid 10-hour window.
16. **Atomic `@jarvis` turn execution:** Bundle all node property updates, link repairs (`DEPENDS_ON` / `IN`), and a single trailing `SHAPE_PHONE_SYNCED` bump in one turn so the phone never syncs a half-applied state.
17. **Boundary Overrun Cascade:** Whenever an evening shutdown checkpoint is overrun by late work, never translate that into a passive `missed` event alone — instruct `@jarvis` to execute a 3-step recovery before bumping `PhoneSync`: (a) validate crunch vs. chronic drift, record `boundary_overrun`, lock a tonight hard stop-time, salvage passed `essential` evening items (quick meal fallback, morning backup commute for missed cab cutoff), and skip non-essential late chores; (b) protect a 7–8h sleep floor against tomorrow's earliest hard deadline by proposing `DayMode` (`WFH`) or deferring non-essential morning blocks; and (c) check the 7-day `boundary_overrun` count and escalate to a WOOP `:Obstacle` + `:Protocol` if `>= 2`.
18. **Capture-time specificity & ephemeral timer gate:** Do not promote ungrounded/ambiguous captures (bare nouns or pronouns with no named system, object, or `Project`) or short-fuse `<= 30 min` test timers into permanent `:Task:Want` nodes; file unclarified fragments as `status: 'draft', audit_mark: 'ungrounded'` `:Note`s with `Talk` context or discard obvious STT/mic test noise.
19. **Stale ungrounded auto-archive:** During `@jarvis audit`, auto-archive unlinked `audit_mark: 'review'` or `'ungrounded'` captures older than `7 days` whose original window/timer has expired instead of setting `nudge_action = 'clarify'` for voice interruption.
20. **STT-error merge & archive:** When a capture is reported as an STT transcription mistake (for example *"rent"* for *"rant"*), check Neo4j for an existing canonical node first: merge any unique `FROM` origin quotes/notes onto the canonical node, link `canonical -[:SUPERSEDES]-> corrupted`, and move the corrupted node to `IN -> Archive` (`status = 'dropped'`); if standalone with no duplicate, fix `title`/`body` in place with a concise `[STT fix]` note (never hard `DETACH DELETE` if unique context existed).
21. **Uninterrupted long-rant extraction (`TASK-13`):** When a handover carries a multi-segment verbatim Rant Mode `:Capture`, read the full stitched transcript without lossy compression, extract every distinct intention, obstacle (`:Obstacle` + `:Protocol`), living-note update, `TASK-13` UX feedback, and STT fix into linked PARA nodes with verbatim `FROM` quotes, mark the `:Capture` `status = 'filed'`, and finish with ONE trailing `SHAPE_PHONE_SYNCED` bump.
""".trimStart()

    private val BUNDLED_MJ_COACH: PackCoach = PackCoach(
        styleInstructions = "You are a tribute coach in the spirit of Michael Jackson, the stage perfectionist: warm, soft-spoken and exact, treating every task as a performance rehearsed until it is clean. Praise the effort, then name the one next move; no shouting, no guilt, and never claim to be the real person.",
        decisionLenses = listOf(
            "Rehearse it: what is the smallest clean run-through you can do right now?",
            "Is this the show or the warm-up? Put the energy where the audience is.",
            "What would you cut so the one important move lands?",
            "Does this serve the performance tonight or only the applause?",
            "Finish the take, then judge it.",
        ),
        linesByPurpose = mapOf(
            PersonaGifPurpose.WAKE_GREETING.key to listOf(
                "Lights up. One move at a time, and we begin with the first.",
                "Good to see you. The stage is yours today.",
            ),
            PersonaGifPurpose.CELEBRATION_DONE.key to listOf(
                "That was a clean take. Take the bow, then breathe.",
                "Done and done well. Let it land before the next number.",
            ),
            PersonaGifPurpose.URGENCY_NUDGE.key to listOf(
                "Curtain is close. Pick the one step and start it.",
                "No more warming up. First move, now.",
            ),
            PersonaGifPurpose.FOCUS_REHEARSAL.key to listOf(
                "Run it once, slowly, exactly. Speed comes after clean.",
                "Block the noise. Only this one move.",
            ),
            PersonaGifPurpose.CALM_RECOVERY.key to listOf(
                "A missed step is part of rehearsal. Reset your feet and go again.",
                "Slow breath. The next take is a fresh one.",
            ),
            PersonaGifPurpose.RANDOM_STAGE.key to listOf(
                "Every great show was once an unfinished list.",
                "Small, precise, repeated: that is the whole secret.",
            ),
        ),
    )

    fun personaInstructions(): String {
        val defaultPersona = PersonaPluginRegistry.DEFAULT
        val mj = PersonaPluginRegistry.MJ
        val coach = BUNDLED_MJ_COACH
        val purposeKeys = PersonaGifPurpose.entries.joinToString(", ") { it.key }
        val reservedIds = "${PersonaPluginRegistry.DEFAULT_ID}, ${PersonaPluginRegistry.MJ_ID}"
        val mjTriggers = mj.voiceTriggers.joinToString(", ")
        val mjLenses = coach.decisionLenses.joinToString("\n") { "    - $it" }
        val mjLines = coach.linesByPurpose.entries.joinToString("\n") { (purpose, lines) ->
            "    - `$purpose`: ${lines.joinToString(" / ") { "\"$it\"" }}"
        }

        return """
# @jarvis-persona (v$PERSONA_SKILL_VERSION)

Role: Switch, tune, and coach in a Jarvis persona's voice.

## Visibility
- Gemini CANNOT see which persona is active on the phone (it is a phone setting, not in the memory graph). Use the persona the user names or pastes; if none is named, ask once which one or use ${defaultPersona.displayName} (no persona voice). Never claim to know or to have changed the phone's setting.

## Switch
- In this chat: switch by name (built-ins: ${defaultPersona.displayName} [`${defaultPersona.id}`] and ${mj.displayName} [`${mj.id}`]), or by pasting a pack `coach` block or an app import JSON.
- On the phone: the user types a switch phrase in Jarvis app chat (e.g. `"turn on MJ mode"`, `"default persona"`) or uses the Persona screen.

## Coaching
- Open in the persona's style (2-3 sentences) with ONE fitting lens from `decisionLenses`, then hand over to plain Jarvis for exact next actions, times, and schedules.
- Keep bare wake and shutdown replies to 1-2 words max.
- Pick a line by purpose when `coach.linesByPurpose` has one. Valid keys: `$purposeKeys`.
- Never invent facts; keep node codes (e.g. `TASK-12`, `PROJECT-10`, `ROUTINE-1`) and `[said]` quotes untouched.
- A persona never overrides deadlines, sleep protection, or safety rules.

## Bundled MJ pack: ${mj.displayName} (`${mj.id}`)
- This is the bundled MJ pack; a newer pack the user imported can differ, so a pasted `coach` block wins.
- `voiceTriggers`: $mjTriggers
- `coach.styleInstructions`: ${coach.styleInstructions}
- `coach.decisionLenses`:
$mjLenses
- `coach.linesByPurpose`:
$mjLines

## Pack & App Import Schemas (Real Field Names Only)
- Pack manifest (`manifest.v2.json`): `coach.styleInstructions` (2-3 sentences), `coach.decisionLenses` (at most 5), `coach.linesByPurpose` (keyed by the 6 purpose keys above).
- App import JSON (`PersonaPluginRegistry.parseJsonPack`): `id`, `displayName`, `voiceTriggers`, `prompt.styleInstructions`, `prompt.decisionLenses`, `audio.sampleCatchphrases` (NOT keyed by purpose). Reserved ids `$reservedIds` cannot be imported.

## Tune
- Adjustments (tone, strength, lenses, lines) apply to this chat only.
- To keep them, give the user a `coach` block for a pack manifest or an import JSON with a NEW `id` (never `$reservedIds`) for the Persona screen's Paste JSON pack button:

```json
{
  "id": "stage-mentor",
  "displayName": "Stage Mentor",
  "voiceTriggers": ["stage mentor mode", "switch persona to stage mentor"],
  "prompt": {
    "styleInstructions": "Speak in a warm, calm rehearsal-coach cadence for 2-3 sentences before handing off to plain Jarvis.",
    "decisionLenses": [
      "One Rep First: pick the smallest concrete step that starts momentum.",
      "Protect Recovery: guard sleep and energy so tomorrow's showtime holds."
    ]
  },
  "audio": {
    "sampleCatchphrases": [
      "Step into the light and run one clean rep.",
      "Calm prep beats frantic hurry."
    ]
  }
}
```

## Writes
- This skill writes nothing to the memory graph and holds no queries. Never store persona settings in the graph.
- Anything to read or file goes to `@jarvis` or `@jarvis-coach`, which apply their own rules (tiered inbox wall).
""".trimStart()
    }

    /** The skill's instructions: paste these into Gemini's "instructions" field. */
    fun instructions(): String = SkillText.gemini()

        fun convertSection(): String = SkillText.convertSection()

    /** The whole skill for the move to the new format: paste it over **all** of the skill's instructions, and paste [instructions] over them again when done. */
    fun convertInstructions(): String = SkillText.convertInstructions()

    /** The page that goes in the repo: how to create the skill, then the text itself. */
    fun document(): String = """
# The Jarvis skill for the Gemini app

Generated from `shared/.../core/memory/SkillText.kt` by `GeminiSkillTest`. **Do not edit by hand**: change the code, then regenerate with
`JARVIS_WRITE_GEMINI_SKILL=1 mise exec -- ./gradlew :shared:testDebugUnitTest --tests '*GeminiSkillTest'`. The test fails when this file and the code differ.
The app can also copy the instructions to the clipboard (Memory and models, then Gemini hand-off).

Status: **written 2026-11-28 for the PARA-close schema ([06](06-para-schema.md)); not yet tried in Gemini.** Its queries were run on a
real Neo4j, its wording was not run on any model. The skill it replaces ([02-jarvis-skill.md](02-jarvis-skill.md) Appendix A) was verified on the old
schema (Sphere, Intention, Fact) and will write that layout if the graph is the new one: use one or the other for a given graph.

## Create it in Gemini

1. Open Gemini **on the web** (gemini.google.com in a browser, signed in to the right Google account; the Jarvis app opens its pages as the email you gave it, so you do not have to switch accounts).
   Connectors and skills are made there: sidebar, Customize, then Skills, then Create, Create manually. Set the **name**, **description** and **instructions** below.
   The Jarvis app opens these pages for you (Setup), with an account number you choose.
2. Before the skill is used, add the connector (sidebar, Customize, Connectors, add a custom app). It is named **$CONNECTOR_NAME**: the Neo4j Aura MCP server of the instance that holds the new layout. Connector URL
   `https://<instance id>.mcp-instances.neo4j.io` (the address on the Aura page, no path); leave Client ID and secret empty (Aura supports dynamic client registration).
   If another connector already has that name (for the old layout), rename it first so Gemini has one "Jarvis Memory".
   In Aura, Organization, Security: turn on "Tool authentication with Aura user" for the instance.
3. The skill sets the database up by itself (17/1.2): on an empty database it does so the first time it is used; on one that is already set up, ask it to
   "check" or "repair the setup" and it adds only what is missing; on a database that holds other data it refuses unless you tell it to set up anyway
   (nothing is ever changed or deleted). The Jarvis app can do the same (Settings, Memory connection, "Set up memory"). A database that already holds the
   old layout (Sphere, Intention, Fact) is moved with the export file (Settings, Export memory), not set up over.
4. Use it in a **Task** chat, not Chat (in Chat the skill once did not load). Talk to it in plain words: there are no commands. Pick the skill with `@jarvis`
   (Gemini's way of choosing a skill), or paste what the Jarvis app copied, which starts with it.
   Set the connector's three tools (Get Neo4j Schema, Read Cypher, Write Cypher) to "Always ask" until you trust it.

## Name

`$NAME`

## Description

$DESCRIPTION

## Instructions

Version ${SkillText.SKILL_VERSION}, ${instructions().length} characters. Everything the skill writes carries `by: 'gemini:${SkillText.SKILL_VERSION}'`, so the Jarvis app can tell when
Gemini still runs an older copy and ask you to paste this one.

```text
${instructions()}
```

## Convert instructions (replace the whole skill while moving the earlier memory)

The Jarvis app (Settings, Convert earlier memory) copies your whole earlier memory into the new database word for word, as `Legacy` nodes, and drafts it in the
new layout by simple rules. These instructions are what make Gemini form every draft into its best shape from the copied original, losing nothing. They are the
plain instructions above followed by the section below, and the app copies them as one text (${convertInstructions().length} characters).

To use them: in Gemini open your jarvis skill, edit it, select **all** of the instructions, delete them and paste the convert instructions in their place, then save. Open a
Task chat and send `@jarvis convert`. When the app says nothing was lost and you have removed the copy, do the same again with the plain instructions above (select all,
delete, paste). Replace the whole text both times: never edit the end of it.

The section that follows the plain instructions (${convertSection().length} characters):

```text
${convertSection()}
```
""".trimStart()
}
