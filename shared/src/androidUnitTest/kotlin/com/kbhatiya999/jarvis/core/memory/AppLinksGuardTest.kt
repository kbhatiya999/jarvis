package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The app links to the pages where a person does something (a provider's key page, Aura's console, a credits or billing page), never to documentation: a docs page is reading, not a step,
 * and the app already says what to do in its own words. This reads the app's sources and fails for a docs site or a URL with a `/docs` path.
 */
class AppLinksGuardTest {
    private val dir = AppSources.kotlinDir

    @Test fun theAppLinksToNoDocsPage() {
        assertTrue(dir.exists(), "the app's sources were found")
        val docs = Regex("""NEO4J_DOCS|https?://[^"\s]*/docs?(/|\b)|https?://docs\.""")
        val offenders = dir.walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            file.readLines().withIndex().mapNotNull { (n, line) ->
                val t = line.trim()
                if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")) return@mapNotNull null
                if (docs.containsMatchIn(line)) "${file.name}:${n + 1}: $t" else null
            }
        }.toList()
        assertEquals(emptyList(), offenders, "a link is for doing something (a key page, a console); say what to do in the app's own words instead of linking to docs")
    }

    @Test fun theSharedProviderLinksHaveNoDocsPageEither() {
        val links = com.kbhatiya999.jarvis.core.CoachSources.of("../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ProviderLinks.kt").readLines()
            .filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n")
        assertTrue(Regex("""https?://[^"\s]*/docs?(/|\b)|https?://docs\.""").find(links) == null, "the provider links point at pages where a person acts, not at docs")
    }
}
