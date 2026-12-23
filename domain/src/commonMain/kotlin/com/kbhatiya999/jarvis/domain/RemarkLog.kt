package com.kbhatiya999.jarvis.domain

/**
 * One line the person said in an open talk or typed chat, kept in the append-only [RemarkLog] (T62).
 *
 * Pure `commonMain` domain type: no Cypher, JSON, or platform types.
 */
data class Remark(
    val id: String,
    val saidAtMs: Long,
    val words: String,
    val itemsMentioned: List<String> = emptyList(),
    val visibility: String = HardRules.VISIBILITY_PRIVATE,
    val sourceTalk: String = "",
    val forgotten: Boolean = false,
    /** When unsure, a remark is treated as a fact (`false`), not chatter (T62). */
    val isChatter: Boolean = false,
    /** T61: ID of the newer remark that replaced this statement, if superseded. */
    val supersededBy: String? = null,
    /** T61: ID of the older remark that this statement replaced, if any. */
    val supersedes: String? = null,
)

/**
 * T62 retention rules and the two plain lines shown once to the person.
 * Nothing is deleted or pruned automatically until after T66.
 */
object RemarkLogPolicy {
    /** Decided: 6 to 12 months; letting chatter go happens later, after T66. */
    const val CHATTER_RETENTION_MONTHS: Int = 9

    const val NOTICE_LINE_1: String =
        "What you say or type is kept privately on this phone, with a copy in your database."
    const val NOTICE_LINE_2: String =
        "Facts and where papers are stay until you say; chatter is kept for now and later let go after $CHATTER_RETENTION_MONTHS months."

    val TWO_LINE_NOTICE: String = "$NOTICE_LINE_1\n$NOTICE_LINE_2"
}

/**
 * Hexagonal port for the append-only talk log of the person's own lines (T62).
 *
 * The phone file is the primary store (outside 30-day chat pruning); the database holds a
 * replaceable copy. T62 does not delete or prune anything.
 */
interface RemarkLog {
    /** Monotonic change counter so in-memory search indexes rebuild on append/forget/erase (T58). */
    val revision: Long get() = 0L

    fun append(remark: Remark)

    fun appendAll(remarks: List<Remark>) {
        for (r in remarks) append(r)
    }

    fun all(): List<Remark>

    fun search(query: String, includeForgotten: Boolean = false): List<Remark>

    fun forget(id: String)

    fun erase(id: String)

    /** T61: marks [olderId] replaced by [newerId] so it stays marked and searchable but is never quoted as fact. */
    fun supersede(olderId: String, newerId: String) {}
}
