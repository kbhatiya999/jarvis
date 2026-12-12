package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 25/6.7 and 25/6.8: callers never reach a provider themselves. Nothing in `shared/` or `app/` builds a provider's URL, makes a chat client, or keeps the four aliases that once let the
 * screens name the library's types from this package. The library (`freellm/`) is where providers are named; the one exception outside it is the Gemini Live WebSocket (25/3.6F).
 */
class FreeLlmGuardTest {
    private val roots = listOf(com.kbhatiya999.jarvis.core.CoachSources.of("src/commonMain"), AppSources.main)

    private fun sources() = roots.flatMap { r -> r.walkTopDown().filter { it.extension == "kt" }.toList() }

    private fun code(f: java.io.File) = f.readLines().withIndex().filter { (_, l) -> l.trim().let { !it.startsWith("*") && !it.startsWith("//") && !it.startsWith("/*") } }

    @Test fun noProviderUrlOrClientIsBuiltOutsideTheLibrary() {
        assertTrue(roots.all { it.exists() }, "the sources were found")
        val urls = Regex("generativelanguage\\.googleapis|api\\.groq\\.com/openai|openrouter\\.ai/api|integrate\\.api\\.nvidia\\.com")
        val offenders = sources().flatMap { f ->
            code(f).mapNotNull { (n, l) ->
                // the Gemini Live WebSocket is outside the library (25/3.6F); a settings link to a provider's own page is not an API URL
                if (f.name == "LiveSession.kt") return@mapNotNull null
                if (urls.containsMatchIn(l) || "OpenAiCompatClient(" in l) "${f.name}:${n + 1}: ${l.trim()}" else null
            }
        }
        assertEquals(emptyList(), offenders, "go through FreeLlm (chat, run, walk): it holds the providers and their clients")
    }

    @Test fun theFourAliasesAreGone() {
        val src = com.kbhatiya999.jarvis.core.CoachSources.of("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/LlmProvider.kt").readText()
        assertTrue("typealias" !in src, "Provider, ModelRef, Grade and PingKind are imported from dev.freellm")
        val offenders = sources().flatMap { f -> code(f).mapNotNull { (n, l) -> if (Regex("core\\.memory\\.(Provider|ModelRef|Grade|PingKind)\\b").containsMatchIn(l)) "${f.name}:${n + 1}" else null } }
        assertEquals(emptyList(), offenders)
    }

    @Test fun noRetryOrRestPolicyForAProviderLivesInTheApp() {
        // what a refusal does to a key, a provider or a model is the library's (FreeLlm.run and walk); the app keeps the state they write to, never the decision
        val banned = Regex("fun noteKeyFailed|fun markGeminiQuota|fun soonBack|KEY_LIMIT_REST_MS|KEY_REFUSED_REST_MS|QUOTA_PAUSE_MS")
        val offenders = sources().flatMap { f -> code(f).mapNotNull { (n, l) -> if (banned.containsMatchIn(l)) "${f.name}:${n + 1}: ${l.trim()}" else null } }
        assertEquals(emptyList(), offenders)
    }
}
