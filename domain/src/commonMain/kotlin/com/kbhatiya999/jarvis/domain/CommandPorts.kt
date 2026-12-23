package com.kbhatiya999.jarvis.domain

/**
 * Write-command ports in domain words (D5 / A3).
 *
 * The remote database is replaceable and may be deleted at any time. Callers express what they
 * want done ("update this item", "clarify this entry", "mark this area reviewed", "record this
 * blocker") without Cypher, JSON types or database names. Adapters live in one package
 * (`com.kbhatiya999.jarvis.core.memory.neo4j`) and enforce the same statements, params, queueing
 * and write-wall rules as before.
 */

/** Outcome of one remote write command (or its local outbox enqueue when offline). */
sealed interface CommandResult {
    /** The remote store accepted the write. [syncVersion] is populated when the store returns one. */
    data class Applied(val syncVersion: Long? = null) : CommandResult

    /** The store answered, but no target matched the command. */
    data object NotFound : CommandResult

    /** Refused by the inbox write wall (not retried or queued as a network fault). */
    data object Refused : CommandResult

    /** Stored in the local outbox to be sent later (offline, unready or transient failure). */
    data class Queued(val unreachable: Boolean = false, val errorMessage: String? = null) : CommandResult

    /** Failed without being queued (used only when the caller handles fallback itself). */
    data class Failed(val unreachable: Boolean = false, val errorMessage: String? = null) : CommandResult
}

/** Single-item scalar field patch allowed behind the tiered inbox wall. */
data class ItemFieldPatch(
    val essential: Boolean? = null,
    val winStartMin: Long? = null,
    val winEndMin: Long? = null,
    val clearWindowEnd: Boolean = false,
    val prepLeadMin: Int? = null,
    val dueAtMs: Long? = null,
    val nextNudgeAtMs: Long? = null,
    val newHorizon: String? = null,
    val status: String? = null,
    val summary: String = "",
    val fit: String? = null,
    val waitingOn: String? = null,
    val markDoneAt: Boolean = false,
)

/**
 * Allowlisted Tier-A direct writes permitted behind the inbox wall: scalar item patches,
 * day mode, area review stamps, appointments and checklist bodies.
 */
interface TierACommandPort {
    suspend fun updateItemFields(
        changeId: String,
        itemId: String,
        title: String,
        targetKind: String,
        visibility: String,
        source: String,
        why: String,
        patch: ItemFieldPatch,
        nowMs: Long,
        sendNow: Boolean = true,
        queueOnFailure: Boolean = true,
    ): CommandResult

    suspend fun setDayMode(
        changeId: String,
        modeId: String,
        modeLabel: String,
        dateStr: String,
        source: String,
        reason: String,
        nowMs: Long,
        expiresMs: Long,
    ): CommandResult

    suspend fun markAreaReviewed(
        changeId: String,
        areaId: String,
        title: String,
        visibility: String,
        source: String,
        why: String,
        nowMs: Long,
        sendNow: Boolean = true,
    ): CommandResult

    suspend fun createAppointment(
        changeId: String,
        appointmentId: String,
        title: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        visibility: String,
        source: String,
        nowMs: Long,
        sendNow: Boolean = true,
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): CommandResult

    suspend fun moveAppointment(
        changeId: String,
        appointmentId: String,
        title: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        visibility: String,
        source: String,
        nowMs: Long,
        sendNow: Boolean = true,
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): CommandResult

    suspend fun cancelAppointment(
        changeId: String,
        appointmentId: String,
        title: String,
        visibility: String,
        source: String,
        nowMs: Long,
        sendNow: Boolean = true,
    ): CommandResult

    suspend fun updateChecklistBody(
        changeId: String,
        noteId: String,
        title: String,
        body: String,
        visibility: String,
        source: String,
        why: String,
        nowMs: Long,
        sendNow: Boolean = true,
    ): CommandResult
}

/** GTD write commands used by the v2 In-Tray, lists and horizons flows (all allowlisted behind the wall). */
interface V2GtdCommandPort {
    suspend fun clarifyNode(
        changeId: String,
        itemId: String,
        title: String,
        why: String,
        task: Boolean,
        status: String,
        horizon: String,
        fit: String,
        who: String,
        dueMs: Long,
        file: String,
        tickler: String?,
        trash: Boolean,
        make: Boolean,
        newId: String,
        nowMs: Long,
        sendNow: Boolean = true,
        wakeMs: Long = 0L,
    ): CommandResult

    suspend fun clarifySaid(
        changeId: String,
        eventId: String,
        title: String,
        why: String,
        task: Boolean,
        status: String,
        horizon: String,
        fit: String,
        who: String,
        dueMs: Long,
        file: String,
        tickler: String?,
        trash: Boolean,
        make: Boolean,
        newId: String,
        nowMs: Long,
        sendNow: Boolean = true,
        wakeMs: Long = 0L,
    ): CommandResult

    suspend fun clarifyProject(
        changeId: String,
        sourceId: String,
        title: String,
        why: String,
        projectId: String,
        taskId: String,
        outcome: String,
        firstAction: String,
        nowMs: Long,
        sendNow: Boolean = true,
    ): CommandResult

    suspend fun setItemProperties(
        changeId: String,
        itemId: String,
        title: String,
        why: String,
        setTickler: Boolean,
        tickler: String?,
        setFocus: Boolean,
        focus: Boolean,
        unschedule: Boolean,
        nowMs: Long,
        sendNow: Boolean = true,
    ): CommandResult

    suspend fun addFolderNote(
        changeId: String,
        noteId: String,
        folderId: String,
        title: String,
        why: String,
        body: String?,
        url: String?,
        nowMs: Long,
        sendNow: Boolean = true,
    ): CommandResult

    suspend fun setHorizonLevel(
        changeId: String,
        noteId: String,
        level: Int,
        text: String,
        nowMs: Long,
        sendNow: Boolean = true,
    ): CommandResult
}

/** Direct item-mutation commands used when the inbox wall is off (every write queues on failure). */
interface ItemMutationCommandPort {
    suspend fun setFit(itemId: String, fit: String, why: String, nowMs: Long): CommandResult

    suspend fun setAppointmentTiming(
        itemId: String,
        startsMs: Long?,
        endsMs: Long?,
        dueKind: String,
        why: String,
        nowMs: Long,
    ): CommandResult

    suspend fun setDue(
        itemId: String,
        dueMs: Long?,
        dueKind: String,
        why: String,
        nowMs: Long,
    ): CommandResult

    suspend fun waitFor(
        itemId: String,
        waitingOn: String,
        wakeMs: Long?,
        why: String,
        nowMs: Long,
    ): CommandResult

    suspend fun pause(itemId: String, wakeMs: Long, why: String, nowMs: Long): CommandResult

    suspend fun resume(itemId: String, nowMs: Long): CommandResult

    suspend fun addProjectNextAction(
        projectId: String,
        taskId: String,
        saidId: String,
        title: String,
        band: String?,
        fit: String,
        why: String,
        nowMs: Long,
    ): CommandResult
}

/** Planning, blocker, daily anchor and code-backfill write commands. */
interface PlanningCommandPort {
    /** Records an active blocker for [itemId]; returns false on failure without queueing. */
    suspend fun recordBlocker(itemId: String, blocker: String, timeZone: String): Boolean

    /** Moves [itemId] to [toHorizon] with optional time band and planned nudge (queues on failure). */
    suspend fun moveHorizonWithBand(
        itemId: String,
        toHorizon: String,
        band: String?,
        atMs: Long?,
        bandEndMs: Long?,
        why: String,
        nowMs: Long,
    ): CommandResult

    /** Saves the user's daily anchors payload directly when the wall is off (queues on failure). */
    suspend fun saveAnchors(anchorsJson: String, nowMs: Long): CommandResult

    /** Runs the idempotent item-code backfill across all execution items; returns count newly assigned. */
    suspend fun backfillItemCodes(timeZone: String): Int
}

/** Low-level memory housekeeping, raw said-words, talk transcript and wake outcome commands. */
interface MemoryWritePort {
    /** Sends the daily keep-awake heartbeat; returns true when the store answered with a row. */
    suspend fun sendHeartbeat(): Boolean

    /** Queues the phone-observed outcome for a wake talk's move. */
    fun recordTalkOutcome(moveId: String, outcome: String, nowMs: Long)

    /** Writes raw user words immediately, or queues them on empty response / error. */
    suspend fun recordSaidWords(id: String, text: String, atMs: Long, channel: String): CommandResult

    /** Queues a completed talk transcript record for later flush. */
    fun recordTalkTranscript(
        id: String,
        timeZone: String,
        startedMs: Long,
        endedMs: Long,
        source: String,
        summary: String,
        lines: List<String>,
        aboutIds: List<String>,
        nowMs: Long,
    )
}
