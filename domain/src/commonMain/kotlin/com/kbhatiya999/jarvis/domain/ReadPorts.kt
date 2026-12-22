package com.kbhatiya999.jarvis.domain

/**
 * Read ports in domain words (D5 / A3).
 *
 * The remote database is replaceable and may be deleted at any time. Callers ask for the domain
 * facts they need without Cypher, JSON types or database names. Adapters live in one package
 * (`com.kbhatiya999.jarvis.core.memory.neo4j`) and run every statement through the walled graph.
 */

/** Facts about the item a planned talk is about (whether it is still active and its context). */
data class PlanCheckRecord(
    val gone: String?,
    val title: String?,
    val words: String?,
    val repeatEveryMin: Int?,
    val repeatLeft: Int?,
    val talk: String? = null,
)

/** Summary of entries written by Gemini since a hand-off. */
data class HandOffReplyResult(
    val rowCount: Int,
    val titles: List<String>,
) {
    val hasRows: Boolean get() = rowCount > 0
}

/** One historical event record for an item timeline (never raw rollback snapshots). */
data class ItemHistoryRecord(
    val id: String,
    val atMs: Long,
    val kind: String,
    val title: String,
    val detail: String? = null,
)

/** Remote read port for feature queries used by shared use cases and the skill runtime. */
interface MemoryReadPort {
    /** Current phone-sync version from the store, or null if absent. */
    suspend fun readPhoneSyncVersion(): Long?

    /** User profile key-value pairs stored in memory. */
    suspend fun readProfile(): Map<String, String>

    /** Current state and context for the item a planned talk is about, or null when missing/unrecognized. */
    suspend fun readPlanFacts(aboutId: String): PlanCheckRecord?

    /** Entries written since [sinceMs] that answer a hand-off. */
    suspend fun readHandOffReplies(sinceMs: Long): HandOffReplyResult

    /** Identifier of the most recent non-hold talk move logged by the phone skill since [sinceMs]. */
    suspend fun readLastTalkMoveId(sinceMs: Long): String?

    /** Non-vault, non-archived checklist note bodies keyed by note id. */
    suspend fun readChecklistBodies(ids: List<String>): Map<String, String>

    /** Recent event history for item [id], excluding rollback blobs and respecting [privateAllowed]. */
    suspend fun readItemHistory(id: String, privateAllowed: Boolean): List<ItemHistoryRecord>

    /** Ids of held `'review'` captures written by the phone that ended at or before [olderThanMs]. */
    suspend fun readReviewCaptureIds(olderThanMs: Long): List<String>
}

/** Remote read port for setup verification and conversion review queries. */
interface SetupReadPort {
    /** Count of events whose title or text contains [token]. */
    suspend fun countMatchingEvents(token: String): Int

    /** Counts of drafted items still carrying a `convert_review` mark, grouped by reason code. */
    suspend fun countConvertReviewMarks(): Map<String, Int>
}
