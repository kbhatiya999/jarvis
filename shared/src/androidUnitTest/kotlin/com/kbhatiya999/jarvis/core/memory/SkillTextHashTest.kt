package com.kbhatiya999.jarvis.core.memory

import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 145/40.120 Pins every generated skill text against the previously committed generated document
 * (`docs/archive/2026-12-05/v3/gemini-skill.md`) via SHA-256 and checks the exact pre-change literals
 * for the active-project cap and repeat list in [SkillParts].
 *
 * Note: SHA-256 values were not precomputed by hand because tests could not be run in the worktree.
 * The archived document is still at `SKILL_VERSION = 26` while [SkillText.SKILL_VERSION] is `28`,
 * so [generatedDocumentMatchesCommittedDocHash] will fail on pre-existing v26→v28 differences until
 * the committed document is regenerated or replaced with pinned v28 digests.
 */
class SkillTextHashTest {
    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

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

    @Test fun generatedDocumentMatchesCommittedDocHash() {
        val committed = docFile().readText()
        val generated = GeminiSkill.document()
        val committedHash = sha256(committed)
        val generatedHash = sha256(generated)

        // Print digests for all generated skill texts so the owner can pin v28 hashes on first run.
        println("SKILL_HASH document=$generatedHash committed=$committedHash")
        println("SKILL_HASH instructions=${sha256(GeminiSkill.instructions())}")
        println("SKILL_HASH convertInstructions=${sha256(GeminiSkill.convertInstructions())}")
        for (spec in GeminiSkill.registry()) {
            println("SKILL_HASH registry:${spec.name}=${sha256(spec.instructions())}")
        }
        for (lane in Lane.entries) {
            val composed = SkillKit.compose(lane, "UTC", "", "now", 8, thirdParty = false)
            println("SKILL_HASH lane:${lane.name}=${sha256(composed)}")
        }

        assertEquals(
            committedHash,
            generatedHash,
            "Generated GeminiSkill.document() SHA-256 differs from committed ${docFile().name} " +
                "(note: archived doc is v26 while SkillText.SKILL_VERSION is ${SkillText.SKILL_VERSION})",
        )
    }

    @Test fun hardRulesInterpolationsRenderExactPreChangeLiterals() {
        val compact = "['daily','weekdays','weekly','monthly']"
        assertTrue("repeat ('daily|weekdays|weekly|monthly'," in SkillParts.GRAPH_WANT.text)
        assertTrue("check 8 active Projects cap first" in SkillParts.SHAPE_FILE_PROJECT.text)
        assertTrue("\$repeat IN ['daily', 'weekdays', 'weekly', 'monthly'])" in SkillParts.SHAPE_REPEAT.text)
        assertEquals(2, SkillParts.SHAPE_RESULT.text.split(compact).size - 1, "SHAPE_RESULT compact repeat list count")
        assertTrue("w.repeat IN $compact" in SkillParts.SHAPE_RESULT.text)
        assertTrue("coalesce(w.repeat, '') IN $compact)" in SkillParts.SHAPE_RESULT.text)
        assertEquals(2, SkillParts.SHAPE_APPLY_RESULT.text.split(compact).size - 1, "SHAPE_APPLY_RESULT compact repeat list count")
        assertTrue("w.repeat IN $compact" in SkillParts.SHAPE_APPLY_RESULT.text)
        assertTrue("coalesce(w.repeat, '') IN $compact)" in SkillParts.SHAPE_APPLY_RESULT.text)
        assertTrue("repeat is daily|weekdays|weekly|monthly;" in SkillParts.CHARTER_KINDS.text)
        assertTrue("more than 8 active Projects" in SkillParts.CHARTER_CLEANSE.text)
        assertTrue("and the 8-active-Project trim" in SkillParts.CHARTER_CLEANSE.text)
        assertTrue("active Project trims to <= 8" in SkillParts.ASK_AUDIT.text)
        assertTrue("active_projects > 8 AS over_project_cap" in SkillParts.Q_AUDIT.text)
    }
}
