package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.domain.WorkingSetRepositoryPort
import com.kbhatiya999.jarvis.domain.WorkingSetSummary

/** One working-set read bundled with its [PhoneCopy] so callers never handle raw JSON row maps. */
data class WorkingSetRead(val copy: PhoneCopy, val workingSet: WorkingSet)

/** [WorkingSetRepositoryPort] backed by [WorkingSetReader.readRow] on [graph]. */
class GraphWorkingSetRepository(private val graph: GraphStore) : WorkingSetRepositoryPort {
    override suspend fun readSummary(
        timeZone: String,
        trackedCaptureIds: List<String>,
        sentChangeIds: List<String>,
        nowMs: Long,
        sourceKey: String,
    ): WorkingSetSummary? = readCopy(timeZone, trackedCaptureIds, sentChangeIds, nowMs, sourceKey)?.workingSet?.toDomainSummary()

    /** Lossless read returning both the parsed [WorkingSet] and the raw [PhoneCopy] for local persistence. */
    suspend fun readCopy(
        timeZone: String,
        trackedCaptureIds: List<String> = emptyList(),
        sentChangeIds: List<String> = emptyList(),
        nowMs: Long,
        sourceKey: String,
    ): WorkingSetRead? {
        val row = WorkingSetReader.readRow(graph, timeZone, trackedCaptureIds, sentChangeIds) ?: return null
        val fresh = WorkingSetReader.fromRow(row, nowMs, sourceKey, timeZone)
        val copy = PhoneCopy(row, fresh.readAt, fresh.connection, fresh.tz, fresh.sync?.version, fresh.maxUpdatedMs)
        return WorkingSetRead(copy, fresh)
    }
}
