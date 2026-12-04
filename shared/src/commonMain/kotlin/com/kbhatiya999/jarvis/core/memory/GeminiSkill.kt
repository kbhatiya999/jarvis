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
