package com.kbhatiya999.jarvis.core.memory

/**
 * 41/2.1 (design 32/1.2F) One unified Decide (Clarify) stack on Today, replacing the five separate card lists (Needs you, Keeps coming back, Review, Suggestions, Waiting for a good moment).
 * Pure, no Android API, no model call. Shows [VISIBLE] items first and folds the rest under "N more".
 */
object Decide {
    const val VISIBLE = 3

    enum class Kind(val label: String, val priority: Int) {
        NEEDS_YOU("Needs you", 0),
        STUCK("Keeps coming back", 1),
        MIGRATE("Needs a call", 2),
        REVIEW("Review", 3),
        SUGGESTION("Suggestion", 4),
        KEPT("Waiting for a good moment", 5),
    }

    /** 41/6.1 BuJo migration choices when an item was pushed back repeatedly. */
    enum class MigrationChoice { KEEP, FUTURE, DROP }

    data class Card(
        val key: String,
        val kind: Kind,
        val itemId: String?,
        val title: String,
        val why: String,
        val sayPhrases: List<String> = emptyList(),
        val dueMs: Long? = null,
        val climbCard: Climb.Card? = null,
        val stuckCard: Stuck.Card? = null,
        val migrating: Basics.Migrating? = null,
        val reviewDue: Reviews.Due? = null,
        val suggestion: Suggest.Suggestion? = null,
        val digestItem: Digest.Item? = null,
        val skipNote: String? = null,
    )

    fun build(
        needsYou: List<Climb.Card>,
        stuck: List<Stuck.Card>,
        review: Reviews.Due?,
        suggestions: List<Suggest.Suggestion>,
        kept: List<Digest.Item>,
        stuckPhrases: (id: String, title: String) -> List<String>,
        reviewSkipNote: (Reviews.Due) -> String?,
        describe: (Long) -> String,
        migrating: List<Basics.Migrating> = emptyList(),
    ): List<Card> = buildList {
        val seenItems = HashSet<String>()
        needsYou.forEach { c ->
            seenItems += c.id
            add(Card("need:${c.id}", Kind.NEEDS_YOU, c.id, c.title, c.line(describe), dueMs = c.dueMs, climbCard = c))
        }
        stuck.forEach { c ->
            seenItems += c.id
            add(Card("stuck:${c.id}", Kind.STUCK, c.id, c.title, c.line(describe), sayPhrases = stuckPhrases(c.id, c.title), dueMs = c.dueMs, stuckCard = c))
        }
        migrating.forEach { m ->
            if (m.id in seenItems) return@forEach
            seenItems += m.id
            val last = m.lastMigratedAt?.takeIf { it.isNotBlank() }?.let { " · last $it" }.orEmpty()
            add(Card("migrate:${m.id}", Kind.MIGRATE, m.id, m.title, "Pushed back ${m.count} times$last — keep it, move to Future log, or drop it.", migrating = m))
        }
        if (review != null) {
            add(Card("review:${review.key}", Kind.REVIEW, null, review.title, review.why, reviewDue = review, skipNote = reviewSkipNote(review)))
        }
        suggestions.filter { it.rule != Suggest.Rule.STUCK }.forEach { s ->
            if (!s.itemId.startsWith("day:") && s.itemId in seenItems) return@forEach
            if (!s.itemId.startsWith("day:")) seenItems += s.itemId
            add(Card("suggest:${s.key}", Kind.SUGGESTION, s.itemId.takeUnless { it.startsWith("day:") }, s.title, s.evidence, sayPhrases = s.sayPhrases, suggestion = s))
        }
        kept.forEach { d ->
            val id = Digest.itemIdOf(d.id)
            if (id != null && id in seenItems) return@forEach
            if (id != null) seenItems += id
            add(Card("kept:${d.id}", Kind.KEPT, id, d.title, d.dueMs?.let { Plain.due(it, false, describe) } ?: "Kept aside for the digest", dueMs = d.dueMs, digestItem = d))
        }
    }
}
