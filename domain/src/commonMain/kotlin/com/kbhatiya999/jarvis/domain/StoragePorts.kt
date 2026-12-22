package com.kbhatiya999.jarvis.domain

/**
 * Storage ports in domain words for the local caches and outbox.
 *
 * The remote database is replaceable and may be deleted at any time; these ports expose only
 * what callers read or manage locally without Cypher, JSON types or database names.
 */

// ---- Journal cache

/** One journal entry as domain data (the person's own words, mood tags, visibility and sort state). */
data class JournalRecord(
    val id: String,
    val text: String,
    val atMs: Long,
    val mood: List<String> = emptyList(),
    val visibility: String = "private",
    val sorted: Boolean = false,
    val filedAs: List<String> = emptyList(),
    val reading: String? = null,
    val pending: Boolean = false,
)

/** Local cache of journal entries read from the active [sourceKey]. */
interface JournalCachePort {
    fun loadEntries(sourceKey: String): List<JournalRecord>
    fun readAt(): Long
    fun saveEntries(entries: List<JournalRecord>, readAt: Long, sourceKey: String)
    fun clear()
}

// ---- Catalogue cache

/** Minimal summary of one filed item (title, kind, home, status, visibility and last update). */
data class CatalogueSummary(
    val id: String,
    val kinds: List<String>,
    val title: String,
    val home: String?,
    val status: String?,
    val visibility: String = "normal",
    val updatedMs: Long = 0L,
    val archived: Boolean = false,
)

/** Cached catalogue summary snapshot with the time and [sourceKey] it was read from. */
data class CatalogueSnapshot(
    val items: List<CatalogueSummary> = emptyList(),
    val readAt: Long = 0L,
    val sourceKey: String = "",
)

/** Read-only local cache port over the catalogue summary. */
interface CatalogueCachePort {
    fun loadSnapshot(): CatalogueSnapshot
    fun summaries(): List<CatalogueSummary>
    fun readAt(): Long
    fun sourceKey(): String
}

// ---- Horizon cache

/** Summary of an active routine in the lookahead horizon. */
data class HorizonRoutineSummary(
    val id: String,
    val title: String,
    val essential: Boolean,
    val winStart: Long?,
    val winEnd: Long?,
    val visibility: String = "normal",
    val done60: Int = 0,
    val lastDoneMs: Long? = null,
)

/** A pending timed step or reminder in the lookahead horizon. */
data class HorizonStepRecord(
    val id: String,
    val action: String,
    val aboutId: String,
    val about: String,
    val dueMs: Long,
    val visibility: String = "normal",
) {
    val isReminder: Boolean get() = action == "remind"
}

/** A fixed-time appointment in the lookahead horizon. */
data class HorizonAppointmentRecord(
    val id: String,
    val title: String,
    val atMs: Long,
    val endMs: Long?,
    val visibility: String = "normal",
    val repeat: String? = null,
    val prepLeadMin: Int? = null,
)

/** Cached lookahead snapshot (routines, upcoming steps and appointments). */
data class HorizonSnapshot(
    val readAt: Long = 0L,
    val sourceKey: String = "",
    val routines: List<HorizonRoutineSummary> = emptyList(),
    val steps: List<HorizonStepRecord> = emptyList(),
    val appointments: List<HorizonAppointmentRecord> = emptyList(),
)

/** Read-only local cache port over the lookahead horizon. */
interface HorizonCachePort {
    fun loadSnapshot(): HorizonSnapshot
}

// ---- Working set cache

/** Summary of the cached working set (no raw storage payload, no query types). */
data class WorkingSetSummary(
    val readAt: Long,
    val sourceKey: String,
    val timeZone: String,
    val ready: Boolean,
    val profile: Map<String, String>,
    val unsortedRaw: Int,
    val unsortedInbox: Int,
    val unsortedJournal: Int,
    val lastJournalMs: Long?,
    val maxUpdatedMs: Long?,
)

/** Read/clear local cache port over the working set summary. */
interface WorkingSetCachePort {
    fun loadSummary(): WorkingSetSummary?
    fun clear()
}

// ---- Write outbox

/** Summary of one queued local write waiting to be sent (no query statement or JSON payload). */
data class PendingWriteSummary(
    val id: String,
    val kind: String,
    val atMs: Long,
    val attempts: Int = 0,
)

/** Outcome summary of one outbox flush attempt. */
data class WriteFlushSummary(
    val sent: Int,
    val left: Int,
    val stoppedBecause: String? = null,
)

/** Local outbox port for inspecting counts/items and managing queued or failed writes. */
interface WriteOutboxPort {
    fun pendingCount(): Int
    fun failedCount(): Int
    fun pendingWrites(): List<PendingWriteSummary>
    fun failedWrites(): List<PendingWriteSummary>
    fun remove(id: String): Boolean
    suspend fun retryFailed(): Int
    suspend fun dismissFailed(): Int
    suspend fun dropKind(kind: String): Int
}

// ---- Remote repository & flush ports (no Cypher, no JSON, no database names)

/** Remote repository port for reading recent journal entries. */
interface JournalRepositoryPort {
    suspend fun readRecent(): List<JournalRecord>
}

/** Remote repository port for reading filed catalogue summaries. */
interface CatalogueRepositoryPort {
    suspend fun readSummaries(): List<CatalogueSummary>
}

/** Remote repository port for reading the lookahead horizon snapshot. */
interface HorizonRepositoryPort {
    suspend fun readSnapshot(nowMs: Long, sourceKey: String): HorizonSnapshot
}

/** Remote repository port for reading the working set summary. */
interface WorkingSetRepositoryPort {
    suspend fun readSummary(
        timeZone: String,
        trackedCaptureIds: List<String> = emptyList(),
        sentChangeIds: List<String> = emptyList(),
        nowMs: Long,
        sourceKey: String,
    ): WorkingSetSummary?
}

/** Port for flushing pending local writes to the remote store without exposing statements or JSON. */
interface WriteOutboxFlusherPort {
    /** Sends queued writes (all, or only those whose kind is in [only]), oldest first. Never throws. */
    suspend fun flushPending(only: Set<String>? = null): WriteFlushSummary
}
