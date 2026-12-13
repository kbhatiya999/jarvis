package com.kbhatiya999.jarvis.core.memory

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GeminiSkillTest {
    /** `docs/v3/gemini-skill.md` or the latest dated archive under `docs/archive`, found from wherever Gradle runs the test. */
    private fun docFile(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "docs").isDirectory) dir = dir.parentFile
        val root = checkNotNull(dir) { "docs not found above ${System.getProperty("user.dir")}" }
        val active = File(root, "docs/v3/gemini-skill.md")
        if (active.parentFile.isDirectory) return active
        val archived = File(root, "docs/archive").listFiles { f -> f.isDirectory }.orEmpty()
            .sortedByDescending { it.name }
            .map { File(it, "v3/gemini-skill.md") }
            .firstOrNull { it.parentFile.isDirectory }
        return checkNotNull(archived) { "docs/v3 or docs/archive/*/v3 not found under $root" }
    }

    @Test fun theDocumentInTheRepoIsTheOneTheCodeGenerates() {
        val expected = GeminiSkill.document()
        if (System.getenv("JARVIS_WRITE_GEMINI_SKILL") == "1") docFile().writeText(expected)
        assertTrue(docFile().exists(), "docs/v3/gemini-skill.md is missing: regenerate with JARVIS_WRITE_GEMINI_SKILL=1")
        assertEquals(expected, docFile().readText(), "docs/v3/gemini-skill.md is stale: regenerate with JARVIS_WRITE_GEMINI_SKILL=1")
    }

    @Test fun noPlaceholderIsLeft_andTheTimezoneIsAParameter() {
        val text = GeminiSkill.instructions()
        assertFalse("{{" in text || "§" in text, "a placeholder is left in the Gemini text")
        assertTrue("datetime({timezone: \$tz})" in text && "{\"tz\"" in text, "the timezone is passed as the parameter tz")
        assertFalse("timezone: '" in text, "no timezone literal: the profile's timezone comes in as a parameter")
    }

    /** 17/1.3 The skill sets its own database up: it holds every statement the app's setup runs, and no longer stops on a database that is not set up. */
    @Test fun theSkillCanSetItsOwnDatabaseUp() {
        val text = GeminiSkill.instructions()
        assertTrue("follow SETUP" in text && "\nSETUP. " in text, "a database that is not set up leads to SETUP")
        assertFalse("write nothing at all, and stop" in text, "the skill no longer stops on a database that is not set up")
        for (s in MemorySchema.ddl) assertTrue(s in text, "the setup lists: $s")
        assertTrue(MemorySchema.SEED_ONE in text && MemorySchema.CHECK_QUERY in text && MemorySchema.STATE_QUERY in text)
        assertEquals(MemorySchema.ddl.size, MemorySchema.NAMES.toSet().size, "one unique name per statement")
        assertTrue("force" in text && "never changes or deletes anything" in text, "a forced setup only adds")
        assertTrue(GeminiSkill.convertInstructions().startsWith(text), "the convert text carries the setup too")
    }

    @Test fun theToolsAreTheConnectorsNotTheAppsOwn() {
        val text = GeminiSkill.instructions()
        assertTrue("Get Neo4j Schema, Read Cypher and Write Cypher" in text)
        assertFalse("write-cypher(query, params, reason)" in text, "the connector's Write Cypher has no reason field")
        assertTrue("read the profile" in text && "MATCH (p:Person {id:'me'})" in text, "Gemini is given no profile: it reads it")
        assertTrue("(context: now=" in text, "it knows the hand-off line")
    }

    @Test fun theConnectorNameIsTheOneTheSkillTextUses() {
        assertEquals("Jarvis Memory", GeminiSkill.CONNECTOR_NAME)
        assertTrue("the ${GeminiSkill.CONNECTOR_NAME} connector" in GeminiSkill.instructions(), "the skill refers to its connector by name")
        assertTrue("the ${GeminiSkill.CONNECTOR_NAME} connector" in GeminiSkill.DESCRIPTION)
    }

    @Test fun itSharesTheGraphAndWhatPeopleAskWithThePhone() {
        val phone = SkillText.build("UTC", "", "now", 8, thirdParty = false)
        val gemini = GeminiSkill.instructions()
        for (part in listOf("THE GRAPH.", "FILING what the user tells you.", "THE CHARTER", "WHAT PEOPLE ASK YOU.", "TWO KINDS OF WORK.", "TODAY 3, projects and tasks:", "CHECKIN:", "FRESH", "UNSORTED COUNT:")) {
            assertTrue(part in phone && part in gemini, "both runtimes carry: $part")
        }
        assertTrue("you are the quick side" in phone && "escalate" in phone, "the phone knows it is the quick side and how to hand over")
        assertTrue("you are the deep side" in gemini && "SORTING" in gemini, "Gemini knows it is the deep side and sorts in passing")
        assertTrue(GeminiSkill.DESCRIPTION.contains("Jarvis Memory connector"))
    }

    @Test fun noCommandWordsAreLeftForPeopleToLearn() {
        // kb: "nobody says these words to another human". The model understands plain words; the only tag left is how Gemini picks a skill.
        val texts = listOf(SkillText.build("UTC", "", "now", 8, thirdParty = false), GeminiSkill.instructions(), GeminiSkill.DESCRIPTION)
        for (t in texts) {
            assertFalse("COMMANDS." in t || "types a command" in t || "start with \"jarvis\"" in t, "no command section or list")
            for (word in listOf("help", "profile", "set", "status", "today", "brief", "check", "recall", "beliefs", "why")) {
                assertFalse(Regex("(?i)\\bjarvis $word\\b|^- $word:", RegexOption.MULTILINE).containsMatchIn(t), "no command \"$word\"")
            }
        }
    }

    @Test fun everyWriteSaysWhoWroteIt() {
        val phone = SkillText.build("UTC", "", "now", 8, thirdParty = false)
        val gemini = GeminiSkill.instructions()
        assertTrue("by: 'phone-skill'" in phone && "'gemini:" !in phone)
        assertTrue("by: 'gemini:${SkillText.SKILL_VERSION}'" in gemini && "by: 'phone-skill'" !in gemini)
    }

    @Test fun theConvertInstructionsAreTheWholePlainSkillPlusTheConvertSection() {
        val all = GeminiSkill.convertInstructions()
        assertTrue(all.startsWith(GeminiSkill.instructions()), "everything the plain skill says is still there, unchanged")
        assertTrue(all.endsWith(GeminiSkill.convertSection()))
        assertTrue("CONVERT STATUS:" in all && "CONVERT BATCH:" in all && "CONVERT CHECK:" in all && "CONVERT FOLD:" in all)
        assertTrue("{{" !in all && "§" !in all, "no placeholder is left")
        assertTrue("CONVERT" !in GeminiSkill.instructions(), "the everyday skill carries no convert command, so replacing it back removes it entirely")
        assertTrue("add-on" !in all.lowercase() && "append it" !in all.lowercase() && "append to the skill" !in all.lowercase(), "nothing tells the model or the person to append convert as a skill add-on")
    }

    @Test fun theSkillSaysTheMemoryIsTheGraphAndNotGeminisOwn() {
        for (text in listOf(GeminiSkill.instructions(), GeminiSkill.convertInstructions())) {
            assertTrue("this graph and nothing else" in text && "Gemini's own saved info" in text, "the plain and the convert text both keep Gemini's own memory out")
        }
        assertTrue("never from Gemini's own memory of the user" in GeminiSkill.convertInstructions())
    }

    @Test fun theModularRegistrySplitsCoreKernelAndDomainSkillsCleanly() {
        val reg = GeminiSkill.registry()
        assertEquals(listOf("jarvis", "jarvis-coach", "jarvis-audit", "jarvis-ledger", "jarvis-usage", "jarvis-persona"), reg.map { it.name })
        for (spec in reg) {
            val text = spec.instructions()
            println("MODULAR_SKILL ${spec.name} v${spec.version} chars=${text.length}")
            assertTrue(text.isNotBlank(), "${spec.name} is empty")
            assertFalse("{{" in text || "§" in text, "${spec.name} leaves unresolved placeholders")
        }
        val coreChars = GeminiSkill.coreKernelInstructions().length
        assertTrue(coreChars in 30_000..35_500, "jarvis Core Kernel should stay ~30-35k chars, was $coreChars")
    }
}
