package com.kbhatiya999.jarvis.domain

/**
 * 145/40.51 Faint items for Piece A (docs/design-v2/17-first-piece.md, A4).
 * Pure KMP rules and storage port; depends only on [PrivacyPolicy] in `:domain`.
 * Items are never deleted by the app: "Not doing it" keeps them so they can be brought back.
 */
object Faint {
    enum class State { FAINT, YES, NOT_DOING }

    data class Item(
        val id: String,
        val words: String,
        val dateMs: Long?,
        val dateLabel: String?,
        val source: String,
        val createdMs: Long,
        val state: State = State.FAINT,
        val keepHere: Boolean = false,
        val unsure: Boolean = false,
        val dateFixed: Boolean = false,
        val armError: String? = null,
    )

    interface Store {
        fun all(): List<Item>
        fun save(items: List<Item>)
    }

    /** Creates a new faint item. Unsure or sensitive text is marked [Item.keepHere]. */
    fun create(
        id: String,
        words: String,
        dateMs: Long?,
        dateLabel: String?,
        source: String,
        nowMs: Long,
        unsure: Boolean = false,
    ): Item {
        val clean = words.trim()
        val sensitive = PrivacyPolicy.isSensitive(null, clean)
        return Item(
            id = id,
            words = clean,
            dateMs = dateMs,
            dateLabel = dateLabel?.takeIf { it.isNotBlank() },
            source = source.ifBlank { "typed" },
            createdMs = nowMs,
            state = State.FAINT,
            keepHere = unsure || sensitive,
            unsure = unsure,
        )
    }

    /** Turns a faint item dark (confirmed by the person). */
    fun confirm(item: Item): Item = item.copy(state = State.YES)

    /** Marks an item "Not doing it". Never deletes it. */
    fun notDoing(item: Item): Item = item.copy(state = State.NOT_DOING)

    /** Brings a kept "Not doing it" item back as faint. */
    fun bringBack(item: Item): Item = item.copy(state = State.FAINT)

    /** Fixes only the words, recomputing [Item.keepHere]. */
    fun fixWords(item: Item, newWords: String): Item {
        val clean = newWords.trim()
        return item.copy(
            words = clean,
            keepHere = item.unsure || PrivacyPolicy.isSensitive(null, clean),
        )
    }

    /** Fixes only the date without touching the words or source. */
    fun fixDate(item: Item, dateMs: Long?, dateLabel: String?): Item = item.copy(
        dateMs = dateMs,
        dateLabel = dateLabel?.takeIf { it.isNotBlank() },
        dateFixed = true,
        armError = null,
    )

    fun unconfirmed(items: List<Item>): List<Item> = items.filter { it.state == State.FAINT }

    fun unconfirmedCount(items: List<Item>): Int = items.count { it.state == State.FAINT }

    /** Sunday line: "N still not confirmed" when [dayOfWeekIso] is 7 (Sunday) and at least one is faint. */
    fun sundayLine(dayOfWeekIso: Int, items: List<Item>): String? {
        if (dayOfWeekIso != 7) return null
        val n = unconfirmedCount(items)
        return if (n > 0) "$n still not confirmed" else null
    }

    /** Pure stdlib line encoding so `:domain` needs no serialization dependency. */
    fun encode(items: List<Item>): String = items.joinToString("\n") { item ->
        listOf(
            esc(item.id),
            esc(item.words),
            item.dateMs?.toString().orEmpty(),
            esc(item.dateLabel.orEmpty()),
            esc(item.source),
            item.createdMs.toString(),
            item.state.name,
            if (item.keepHere) "1" else "0",
            if (item.unsure) "1" else "0",
            if (item.dateFixed) "1" else "0",
            esc(item.armError.orEmpty()),
        ).joinToString("\t")
    }

    fun decode(raw: String): List<Item> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val parts = line.split('\t')
            if (parts.size < 10) return@mapNotNull null
            val id = unesc(parts[0])
            if (id.isEmpty()) return@mapNotNull null
            val state = runCatching { State.valueOf(parts[6]) }.getOrDefault(State.FAINT)
            val createdMs = parts[5].toLongOrNull() ?: 0L
            Item(
                id = id,
                words = unesc(parts[1]),
                dateMs = parts[2].toLongOrNull(),
                dateLabel = unesc(parts[3]).takeIf { it.isNotEmpty() },
                source = unesc(parts[4]).ifEmpty { "typed" },
                createdMs = createdMs,
                state = state,
                keepHere = parts[7] == "1",
                unsure = parts[8] == "1",
                dateFixed = parts[9] == "1",
                armError = parts.getOrNull(10)?.let(::unesc)?.takeIf { it.isNotEmpty() },
            )
        }.toList()
    }

    private fun esc(s: String): String =
        s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")

    private fun unesc(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> append('\t')
                    'n' -> append('\n')
                    '\\' -> append('\\')
                    else -> append(s[i + 1])
                }
                i += 2
            } else {
                append(c)
                i += 1
            }
        }
    }
}
