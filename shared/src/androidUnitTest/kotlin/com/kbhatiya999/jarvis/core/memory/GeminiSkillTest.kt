package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose
import com.kbhatiya999.jarvis.core.persona.PersonaImportResult
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import java.io.File
import java.util.zip.ZipFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
        assertTrue(coreChars in 30_000..38_000, "jarvis Core Kernel should stay ~30-38k chars, was $coreChars")
    }

    // ---- Combined from PersonaSkillTest ----

    private fun bundledMjZip(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "app/src/main/assets/personas/mj/mj.zip").isFile) dir = dir.parentFile
        val root = checkNotNull(dir) { "app/src/main/assets/personas/mj/mj.zip not found above ${System.getProperty("user.dir")}" }
        return File(root, "app/src/main/assets/personas/mj/mj.zip")
    }

    @Test fun personaSkillRegistryMetadataAndMjVoiceAndValidJson() {
        val reg = GeminiSkill.registry()
        assertEquals("jarvis-persona", reg.last().name)
        val spec = assertNotNull(GeminiSkill.find("jarvis-persona"))
        assertEquals(GeminiSkill.PERSONA_SKILL_NAME, spec.id)
        assertEquals(GeminiSkill.PERSONA_SKILL_VERSION, spec.version)
        assertFalse(spec.requiresContractSync)

        val text = GeminiSkill.personaInstructions()
        assertEquals(text, spec.instructions())
        assertTrue(text.length < 5000, "personaInstructions length was ${text.length}, must be < 5000")
        assertFalse("{{" in text || "§" in text, "unresolved placeholder found in personaInstructions")
        assertTrue(Regex("""\b(MERGE|CREATE|DELETE|SET)\b""").find(text) == null, "unexpected Cypher write keyword in personaInstructions")

        for (purpose in PersonaGifPurpose.entries) assertTrue(purpose.key in text, "missing PersonaGifPurpose key: ${purpose.key}")
        for (field in listOf("coach.styleInstructions", "coach.decisionLenses", "coach.linesByPurpose")) assertTrue(field in text, "missing pack coach field: $field")

        val manifestJson = ZipFile(bundledMjZip()).use { zip ->
            val entry = assertNotNull(zip.getEntry("manifest.json"))
            zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
        val coach = assertNotNull(Json.parseToJsonElement(manifestJson).jsonObject["coach"]?.jsonObject)
        assertTrue(assertNotNull(coach["styleInstructions"]?.jsonPrimitive?.content) in text)
        for (lensEl in assertNotNull(coach["decisionLenses"]?.jsonArray)) assertTrue(lensEl.jsonPrimitive.content in text)
        for ((purpose, arrEl) in assertNotNull(coach["linesByPurpose"]?.jsonObject)) {
            assertTrue(purpose in text)
            for (lineEl in arrEl.jsonArray) assertTrue(lineEl.jsonPrimitive.content in text)
        }
        val builtInPrompt = assertNotNull(PersonaPluginRegistry.MJ.prompt)
        assertFalse(builtInPrompt.styleInstructions in text)

        val match = assertNotNull(Regex("""```json\s*(\{.*?\})\s*```""", RegexOption.DOT_MATCHES_ALL).find(text))
        val parsed = assertNotNull(PersonaPluginRegistry.parseJsonPack(match.groupValues[1]) as? PersonaImportResult.Ok)
        assertTrue(assertNotNull(parsed.plugin.prompt).styleInstructions.isNotBlank())
        assertTrue(parsed.plugin.audio?.sampleCatchphrases.orEmpty().isNotEmpty())
    }

    // ---- Combined from PlanVsTruthGuardTest ----

    @Test fun everyLaneAndGeminiSkillTreatsPlanAsFilteredNotTruth() {
        val tz = "Asia/Kolkata"
        val now = "Mon 2026-11-30 09:40 (Asia/Kolkata)"
        val known = "(read Mon 09:30; ${com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.WINDOW_NOTE})\nTalks you planned: Mon 6 pm remind about \"device purchase\" (id w1)"
        fun lane(l: Lane) = SkillKit.compose(l, tz, "name kb", now, 8, thirdParty = false, known = known, eventId = "ev1")

        for (l in listOf(Lane.ANSWER, Lane.READ, Lane.DEEP, Lane.WAKE)) {
            val t = lane(l)
            assertTrue("TRUTH vs PLAN" in t && "never from what was planned" in t, "$l reads the rule")
            assertTrue("PLANNED (a filtered window, not the truth)" in t, "$l names the window for what it is")
        }
        val editText = lane(Lane.EDIT)
        assertTrue("call truth" in editText && "is plan" in editText && "CANDIDATES (only to find an id, not the truth" in editText)

        val gemini = SkillText.gemini()
        assertTrue("TRUTH vs PLAN" in gemini && "PLANNED, the plan and not the truth" in gemini)
        for (t in listOf(Lane.ANSWER, Lane.READ, Lane.DEEP, Lane.WAKE, Lane.EDIT).map(::lane) + gemini) {
            assertFalse("WHAT YOU ALREADY KNOW" in t)
            assertFalse("use it before reading the graph" in t)
        }
        for (part in SkillParts.ALL) assertFalse("WHAT YOU ALREADY KNOW" in part.text, part.id)
        val ids = SkillParts.ALL.map { it.id }
        assertTrue("charter.truth" in ids && "ask.planned" in ids && "query.planned" in ids)
        assertTrue("n.next_nudge_at IS NOT NULL" in SkillParts.Q_PLANNED.text && "LIMIT 20" in SkillParts.Q_PLANNED.text)
    }

    // ---- Combined from Skill13GuardTest ----

    private fun reorgStatement(p: SkillPart) = p.text.substring(p.text.indexOf("MATCH (p:PhoneChange")).substringBefore("   (ids applied")

    @Test fun everyReorgScriptIsBoundedCheckedNoNodeDeleteAndCoversAllOps() {
        val gemini = SkillText.gemini()
        val ops = mapOf(
            SkillParts.SHAPE_APPLY_REORG_END to listOf("terminate", "retire", "drop"),
            SkillParts.SHAPE_APPLY_REORG_PAUSE to listOf("pause", "resume"),
            SkillParts.SHAPE_APPLY_REORG_CONVERT to listOf("convert", "only_reminder"),
            SkillParts.SHAPE_APPLY_REORG_MOVE to listOf("move"),
            SkillParts.SHAPE_APPLY_REORG_AREA to listOf("merge_area"),
            SkillParts.SHAPE_APPLY_REORG_TIME to listOf("move_date", "move_step"),
            SkillParts.SHAPE_APPLY_REORG_ROUTINE to listOf("reschedule"),
            SkillParts.SHAPE_APPLY_REORG_HORIZON to listOf("set_horizon"),
            SkillParts.SHAPE_APPLY_REORG_FIT to listOf("set_fit"),
            SkillParts.SHAPE_APPLY_REORG_WAIT_FOR to listOf("wait_for"),
            SkillParts.SHAPE_APPLY_REORG_ADD_TASK to listOf("add_task"),
            SkillParts.SHAPE_APPLY_REORG_UNDO to listOf("undo"),
        )
        for ((p, list) in ops) {
            val q = reorgStatement(p)
            assertTrue(p.geminiOnly && p.text.take(40) in gemini, "${p.id} is for Gemini alone")
            assertTrue(q.startsWith("MATCH (p:PhoneChange {status: 'new', kind: 'reorg'})"), p.id)
            assertTrue("ORDER BY p.at LIMIT 50" in q, p.id)
            assertTrue("<= p.at" in q || "g IS NOT NULL" in q, p.id)
            assertTrue("p.status = 'applied'" in q && "p.settled_by = {{BY}}" in q, p.id)
            assertTrue(q.trimEnd().endsWith("AS applied, collect(CASE WHEN ok THEN null ELSE p.id END) AS left"), p.id)
            assertTrue(Cypher.writesData(q), p.id)
            assertFalse("DETACH" in q, "${p.id}: no node is ever deleted")
            for (m in Regex("DELETE (\\w+)").findAll(q)) assertTrue(m.groupValues[1] in setOf("r", "s"), "${p.id} deletes ${m.groupValues[1]}")
            assertTrue("'status': 'new'" !in q && "{{TZ}}" in q, p.id)
            assertTrue(list.all { "'$it'" in q }, p.id)
        }
        val expectedOps = ReorgRequest.Op.entries.filter { it.scripted && it.feature != Contract.F_GOALS }.map { it.wire }.toSet()
        assertEquals(expectedOps, ops.values.flatten().toSet())

        val snap = reorgStatement(SkillParts.SHAPE_REORG_SNAPSHOT)
        assertTrue("v.op <> 'undo'" in snap && "group: p.id" in snap && "was: apoc.convert.toJson" in snap && "NOT EXISTS" in snap)
    }

    @Test fun skill13RulesRhythmsAndFeatureHandshakeGates() {
        val kinds = SkillParts.CHARTER_KINDS.text
        for (r in listOf("R1", "R2", "R3", "R4", "R5")) assertTrue(r in kinds, r)
        assertTrue("due_kind 'none'" in SkillParts.SHAPE_FILE_TASK.text)
        assertEquals(0, Urgency.of(Urgency.Due(dueMs = null, hard = false), StructureTestKit.NOW + 30 * StructureTestKit.DAY))
        assertEquals(3, Urgency.of(Urgency.Due(StructureTestKit.DKB_DUE, true), StructureTestKit.NOW))
        assertTrue(Climb.cards(Ledger(), StructureTestKit.ws(deadlines = emptyList()), StructureTestKit.NOW).none { it.id == "dkb" })

        val newFeatures = listOf(Contract.F_ROUTINE_RHYTHMS, Contract.F_RESULT_FOR_DATE, Contract.F_REORG, Contract.F_PAUSE, Contract.F_UNDO)
        for (f in newFeatures) {
            assertEquals(13, Contract.FEATURE_SINCE[f], f)
            assertFalse(Contract.supports(Contract.Handshake(12, 2, Contract.FEATURES.toSet(), null), f))
            assertFalse(Contract.supports(Contract.Handshake(13, 3, Contract.FEATURES.toSet() - f, null), f))
            assertTrue(Contract.supports(Contract.Handshake(13, 3, Contract.FEATURES.toSet(), null), f))
        }
        assertTrue("c.features = [" in SkillParts.SHAPE_CONTRACT.text && newFeatures.all { "'$it'" in SkillParts.SHAPE_CONTRACT.text })
        assertEquals(7, Contract.SCHEMA_VERSION)
    }
}
