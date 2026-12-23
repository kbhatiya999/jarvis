package com.kbhatiya999.jarvis.domain

/**
 * T20: Pure multiplatform item matching rule.
 * Never guesses with first-match-wins when multiple items match a query:
 * returns at most [MAX_CHOICES] distinct candidates so the caller can ask "which one?"
 * and change nothing until the person picks one, says none, or types it.
 */
data class MatchCandidate<T>(
    val id: String,
    val title: String,
    val code: String? = null,
    val altCodes: List<String> = emptyList(),
    val value: T,
)

sealed class MatchResult<out T> {
    data class Exact<T>(val candidate: MatchCandidate<T>) : MatchResult<T>() {
        val value: T get() = candidate.value
    }

    data class Ambiguous<T>(
        val options: List<MatchCandidate<T>>,
        val totalMatches: Int,
    ) : MatchResult<T>()

    data object None : MatchResult<Nothing>()
}

object ItemMatch {
    const val MAX_CHOICES = 3
    const val DEFAULT_EXPIRE_MS = 2 * 60_000L

    fun <T> match(
        query: String,
        candidates: List<MatchCandidate<T>>,
        parsedCode: String? = null,
    ): MatchResult<T> {
        val q = query.trim()
        if (q.isEmpty()) return MatchResult.None
        val unique = candidates.distinctBy { it.id }

        if (parsedCode != null) {
            val codeHits = unique.filter { c ->
                c.code.equals(parsedCode, ignoreCase = true) ||
                    c.altCodes.any { it.equals(parsedCode, ignoreCase = true) }
            }
            if (codeHits.isNotEmpty()) return resolveHits(codeHits)
        }

        val idHits = unique.filter { it.id == q }
        if (idHits.isNotEmpty()) return resolveHits(idHits)

        val exactTitleHits = unique.filter { it.title.equals(q, ignoreCase = true) }
        if (exactTitleHits.isNotEmpty()) return resolveHits(exactTitleHits)

        val containsHits = unique.filter { it.title.contains(q, ignoreCase = true) }
        if (containsHits.isNotEmpty()) return resolveHits(containsHits)

        return MatchResult.None
    }

    private fun <T> resolveHits(hits: List<MatchCandidate<T>>): MatchResult<T> =
        if (hits.size == 1) MatchResult.Exact(hits.first())
        else MatchResult.Ambiguous(hits.take(MAX_CHOICES), hits.size)

    fun question(query: String): String {
        val q = query.trim()
        return if (q.isEmpty()) "Which one?" else "Which one for “$q”?"
    }

    fun errorReply(query: String, options: List<String>, totalMatches: Int = options.size): String {
        val shown = options.take(MAX_CHOICES)
        val extra = (totalMatches - shown.size).coerceAtLeast(0)
        val listText = shown.joinToString(", ") { "“$it”" } +
            if (extra > 0) " (+$extra more)" else ""
        val q = query.trim()
        val head = if (q.isEmpty()) "Which one?" else "“$q” matches more than one item:"
        return "$head $listText. Ask which one (or none / type it). Nothing changed."
    }
}
