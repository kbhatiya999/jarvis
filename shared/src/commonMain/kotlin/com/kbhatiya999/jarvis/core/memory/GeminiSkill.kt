package com.kbhatiya999.jarvis.core.memory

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
            roleLabel = "Core memory & Neo4j writer",
            instructions = ::instructions,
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
    )

    fun find(nameOrId: String): SkillSpec? = registry().firstOrNull { it.id == nameOrId || it.name == nameOrId }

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
