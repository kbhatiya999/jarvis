package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Ensures the 4 living source-of-truth docs exist under `docs/` and that `docs/SCHEMA.md` cannot drift from [MemorySchema], [Contract], [SkillText], or [ParaHealth].
 */
class SchemaDocGuardTest {
    private val docs = java.io.File("../docs")

    @Test fun theFourLivingDocsExist() {
        for (name in listOf("ARCHITECTURE.md", "SCHEMA.md", "BEHAVIOR_SPEC.md", "DECISIONS.md")) {
            val f = java.io.File(docs, name)
            assertTrue(f.isFile && f.readText().isNotBlank(), "missing or empty docs/$name")
        }
    }

    @Test fun schemaDocMatchesMemorySchemaContractAndCap() {
        val text = java.io.File(docs, "SCHEMA.md").readText()
        val requiredLabels = MemorySchema.labels + listOf("Want", "Basics", "Talk", "Capture", "PhoneChange", "PhoneSync", "AskWindow", "Contract")
        for (label in requiredLabels) {
            assertTrue(label in text, "docs/SCHEMA.md must document active label :$label")
        }
        val edges = listOf("IN", "SERVES", "PART_OF", "BLOCKS", "RESOLVES", "GUIDES", "DEPENDS_ON", "GOVERNS", "INVOLVES", "ABOUT", "FROM", "SUPERSEDES")
        for (edge in edges) {
            assertTrue(edge in text, "docs/SCHEMA.md must document relationship :$edge")
        }
        assertTrue("SCHEMA_VERSION = ${Contract.SCHEMA_VERSION}" in text, "docs/SCHEMA.md must match Contract.SCHEMA_VERSION")
        assertTrue("EXPECTED_SKILL_VERSION = ${SkillText.SKILL_VERSION}" in text, "docs/SCHEMA.md must match SkillText.SKILL_VERSION")
        assertTrue("ACTIVE_PROJECT_CAP = ${ParaHealth.ACTIVE_PROJECT_CAP}" in text, "docs/SCHEMA.md must match ParaHealth.ACTIVE_PROJECT_CAP")

        val vocabularies = listOf(
            Contract.WANT_STATUSES,
            Contract.DUE_KINDS,
            Contract.EVENT_TYPES,
            Contract.CLOSING_RESULTS.toList(),
            Contract.MOVE_ACTIONS,
            Contract.MOVE_ORIGINS,
            Contract.MOVE_OUTCOMES,
            Contract.CAPTURE_STATUSES,
            Contract.PHONE_CHANGE_STATUSES,
            Contract.PHONE_CHANGE_KINDS,
        )
        for (list in vocabularies) {
            for (token in list) {
                assertTrue(token in text, "docs/SCHEMA.md must list Contract vocabulary value '$token'")
            }
        }
    }
}
