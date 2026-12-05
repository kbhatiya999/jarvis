package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 14/1.2: a handover heading whose number ends in `F` (`14/7.4F`) is a future draft: it carries `> FUTURE DRAFT` and never `> IN PROGRESS`, and no other heading carries `> FUTURE DRAFT`. So
 * `grep -rn "^> IN PROGRESS" docs/handover` keeps meaning "unfinished current work". The rule is in AGENTS.md.
 */
class FutureDraftGuardTest {
    private val handover: java.io.File by lazy {
        val active = java.io.File("../docs/handover")
        if (active.isDirectory) active
        else java.io.File("../docs/archive").listFiles { f -> f.isDirectory }.orEmpty()
            .sortedByDescending { it.name }
            .map { java.io.File(it, "handover") }
            .firstOrNull { it.isDirectory }
            ?: active
    }
    private val pages get() = handover.listFiles { f -> f.extension == "md" }.orEmpty().sortedBy { it.name }
    private val heading = Regex("""^#{2,4} (\d+\.\d+)(F?)\b""")

    @Test fun everyFutureDraftHeadingSaysSoAndNothingElseDoes() {
        assertTrue(pages.isNotEmpty(), "the handover pages were found")
        val bad = ArrayList<String>()
        for (page in pages) {
            var current: String? = null
            var isFuture = false
            var marked = false
            fun close() { if (current != null && isFuture && !marked) bad += "${page.name}: $current is an F heading without > FUTURE DRAFT" }
            for (line in page.readLines()) {
                val h = heading.find(line)
                if (h != null || line.startsWith("#")) {
                    close()
                    current = h?.groupValues?.get(1)?.let { it + h.groupValues[2] }
                    isFuture = h?.groupValues?.get(2) == "F"
                    marked = false
                    continue
                }
                if (line.startsWith("> FUTURE DRAFT")) {
                    if (current == null || !isFuture) bad += "${page.name}: > FUTURE DRAFT under ${current ?: "no numbered heading"}" else marked = true
                }
                if (isFuture && line.startsWith("> IN PROGRESS")) bad += "${page.name}: $current is a future draft and says IN PROGRESS"
            }
            close()
        }
        assertEquals(emptyList(), bad, "future drafts: an F heading carries > FUTURE DRAFT, others never do")
    }

    @Test fun theFutureDraftRuleIsWrittenWhereEveryAgentReadsIt() {
        val agents = java.io.File("../AGENTS.md").readText()
        assertTrue("future draft" in agents && "FUTURE DRAFT" in agents, "AGENTS.md holds the F rule")
    }
}
