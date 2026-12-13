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

/** 80/1.1 Checks for the standalone `jarvis-persona` skill in [GeminiSkill.registry]. */
class PersonaSkillTest {
    private fun bundledMjZip(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "app/src/main/assets/personas/mj/mj.zip").isFile) {
            dir = dir.parentFile
        }
        val root = checkNotNull(dir) { "app/src/main/assets/personas/mj/mj.zip not found above ${System.getProperty("user.dir")}" }
        return File(root, "app/src/main/assets/personas/mj/mj.zip")
    }
    @Test fun registryContainsJarvisPersonaLastWithContractSyncFalse() {
        val reg = GeminiSkill.registry()
        assertEquals("jarvis-persona", reg.last().name)
        val spec = GeminiSkill.find("jarvis-persona")
        assertNotNull(spec, "GeminiSkill.find('jarvis-persona') returned null")
        assertEquals(GeminiSkill.PERSONA_SKILL_NAME, spec.id)
        assertEquals(GeminiSkill.PERSONA_SKILL_VERSION, spec.version)
        assertFalse(spec.requiresContractSync)
        assertEquals(GeminiSkill.personaInstructions(), spec.instructions())
    }

    @Test fun instructionsIncludePurposeKeysCoachFieldsAndMjVoice() {
        val text = GeminiSkill.personaInstructions()
        for (purpose in PersonaGifPurpose.entries) {
            assertTrue(purpose.key in text, "missing PersonaGifPurpose key: ${purpose.key}")
        }
        for (field in listOf("coach.styleInstructions", "coach.decisionLenses", "coach.linesByPurpose")) {
            assertTrue(field in text, "missing pack coach field: $field")
        }
        val zipFile = bundledMjZip()
        val manifestJson = ZipFile(zipFile).use { zip ->
            val entry = assertNotNull(zip.getEntry("manifest.json"), "manifest.json missing from ${zipFile.name}")
            zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
        val coach = assertNotNull(
            Json.parseToJsonElement(manifestJson).jsonObject["coach"]?.jsonObject,
            "coach object missing from manifest.json",
        )
        val styleInstructions = assertNotNull(
            coach["styleInstructions"]?.jsonPrimitive?.content,
            "coach.styleInstructions missing from manifest.json",
        )
        assertTrue(styleInstructions in text, "missing bundled MJ styleInstructions")
        val lenses = assertNotNull(coach["decisionLenses"]?.jsonArray, "coach.decisionLenses missing from manifest.json")
        assertTrue(lenses.isNotEmpty(), "expected non-empty coach.decisionLenses in manifest.json")
        for (lensEl in lenses) {
            val lens = lensEl.jsonPrimitive.content
            assertTrue(lens in text, "missing bundled MJ decision lens: $lens")
        }
        val linesByPurpose = assertNotNull(coach["linesByPurpose"]?.jsonObject, "coach.linesByPurpose missing from manifest.json")
        assertTrue(linesByPurpose.isNotEmpty(), "expected non-empty coach.linesByPurpose in manifest.json")
        for ((purpose, arrEl) in linesByPurpose) {
            assertTrue(purpose in text, "missing bundled MJ purpose key: $purpose")
            val lines = arrEl.jsonArray
            assertTrue(lines.isNotEmpty(), "expected lines for $purpose in manifest.json")
            for (lineEl in lines) {
                val line = lineEl.jsonPrimitive.content
                assertTrue(line in text, "missing bundled MJ line for $purpose: $line")
            }
        }
        val builtInPrompt = assertNotNull(PersonaPluginRegistry.MJ.prompt)
        assertFalse(builtInPrompt.styleInstructions in text, "built-in MJ styleInstructions should be replaced by bundled pack")
        for (lens in builtInPrompt.decisionLenses) {
            assertFalse(lens in text, "built-in MJ lens should be replaced by bundled pack: $lens")
        }
        for (catchphrase in PersonaPluginRegistry.MJ.audio?.sampleCatchphrases.orEmpty()) {
            assertFalse(catchphrase in text, "built-in MJ sampleCatchphrase should not be in text: $catchphrase")
        }
    }

    @Test fun instructionsHaveNoCypherWriteKeywordsNoPlaceholdersAndFitUnder5000Chars() {
        val text = GeminiSkill.personaInstructions()
        assertTrue(text.length < 5000, "personaInstructions length was ${text.length}, must be < 5000")
        assertFalse("{{" in text || "§" in text, "unresolved placeholder found in personaInstructions")
        val cypherWriteKeyword = Regex("""\b(MERGE|CREATE|DELETE|SET)\b""")
        val match = cypherWriteKeyword.find(text)
        assertTrue(match == null, "unexpected Cypher write keyword '${match?.value}' in personaInstructions")
    }

    @Test fun fencedJsonExampleParsesWithParseJsonPack() {
        val text = GeminiSkill.personaInstructions()
        val match = Regex("""```json\s*(\{.*?\})\s*```""", RegexOption.DOT_MATCHES_ALL).find(text)
        assertNotNull(match, "expected a fenced json example in personaInstructions")
        val result = PersonaPluginRegistry.parseJsonPack(match.groupValues[1])
        assertTrue(result is PersonaImportResult.Ok, "expected PersonaImportResult.Ok but got $result")
        val ok = result as PersonaImportResult.Ok
        val prompt = assertNotNull(ok.plugin.prompt, "parsed pack must include prompt")
        assertTrue(prompt.styleInstructions.isNotBlank())
        assertTrue(prompt.decisionLenses.isNotEmpty())
        val catchphrases = ok.plugin.audio?.sampleCatchphrases.orEmpty()
        assertTrue(catchphrases.isNotEmpty(), "parsed pack must include audio.sampleCatchphrases")
    }
}
