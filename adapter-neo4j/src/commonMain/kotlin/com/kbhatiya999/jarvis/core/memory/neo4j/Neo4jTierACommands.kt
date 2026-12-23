package com.kbhatiya999.jarvis.core.memory.neo4j

import com.kbhatiya999.jarvis.core.memory.DayMode
import com.kbhatiya999.jarvis.core.memory.DirectKnob
import com.kbhatiya999.jarvis.core.memory.GraphException
import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.core.memory.TieredWall
import com.kbhatiya999.jarvis.core.memory.WalledGraph
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.ItemFieldPatch
import com.kbhatiya999.jarvis.domain.TierACommandPort
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Maps [DirectKnob.Spec] to the dependency-free domain [ItemFieldPatch]. */
fun DirectKnob.Spec.toDomainPatch(): ItemFieldPatch = ItemFieldPatch(
    essential = essential,
    winStartMin = winStartMin,
    winEndMin = winEndMin,
    clearWindowEnd = clearWindowEnd,
    prepLeadMin = prepLeadMin,
    dueAtMs = dueAtMs,
    nextNudgeAtMs = nextNudgeAtMs,
    newHorizon = newHorizon,
    status = status,
    summary = summary,
    fit = fit,
    waitingOn = waitingOn,
    markDoneAt = markDoneAt,
)

/** Maps a domain [ItemFieldPatch] back to [DirectKnob.Spec] for [TieredWall] statement building. */
fun ItemFieldPatch.toDirectKnobSpec(): DirectKnob.Spec = DirectKnob.Spec(
    essential = essential,
    winStartMin = winStartMin,
    winEndMin = winEndMin,
    prepLeadMin = prepLeadMin,
    dueAtMs = dueAtMs,
    nextNudgeAtMs = nextNudgeAtMs,
    clearWindowEnd = clearWindowEnd,
    newHorizon = newHorizon,
    status = status,
    summary = summary,
    fit = fit,
    waitingOn = waitingOn,
    markDoneAt = markDoneAt,
)

/**
 * Neo4j adapter for [TierACommandPort]. Reuses the exact allowlisted statements and parameter
 * builders in [TieredWall] so [WalledGraph.allowed], `:PhoneChange` audit records and outbox
 * entries stay byte-for-byte identical.
 */
class Neo4jTierACommands(
    private val graph: GraphStore,
    private val queue: WriteQueue,
) : TierACommandPort {
    override suspend fun updateItemFields(
        changeId: String,
        itemId: String,
        title: String,
        targetKind: String,
        visibility: String,
        source: String,
        why: String,
        patch: ItemFieldPatch,
        nowMs: Long,
        sendNow: Boolean,
        queueOnFailure: Boolean,
    ): CommandResult = execute(
        w = TieredWall.buildDirectNodeWrite(
            changeId = changeId,
            itemId = itemId,
            title = title,
            targetKind = targetKind,
            visibility = visibility,
            source = source,
            why = why,
            spec = patch.toDirectKnobSpec(),
            nowMs = nowMs,
        ),
        sendNow = sendNow,
        queueOnFailure = queueOnFailure,
    )

    override suspend fun setDayMode(
        changeId: String,
        modeId: String,
        modeLabel: String,
        dateStr: String,
        source: String,
        reason: String,
        nowMs: Long,
        expiresMs: Long,
    ): CommandResult {
        val known = DayMode.entries.firstOrNull { it.id == modeId }
        val w = if (known != null) {
            TieredWall.buildDirectDayModeWrite(
                changeId = changeId,
                mode = known,
                dateStr = dateStr,
                source = source,
                reason = reason,
                nowMs = nowMs,
                expiresMs = expiresMs,
            )
        } else {
            val valuesJson = buildJsonObject {
                put("op", "day_mode")
                put("mode", modeId)
                put("date", dateStr)
            }.toString()
            val params = buildJsonObject {
                put("mode", modeId)
                put("expires_ms", expiresMs)
                put("now_ms", nowMs)
                put("change_id", changeId)
                put("change_values", valuesJson)
                put("change_why", reason.ifBlank { "Day Mode set to $modeLabel" }.take(300))
                put("change_source", source.ifBlank { "app" })
                put("change_note", "Tier A direct State {slot:'day_mode'}=$modeId ($dateStr)".take(200))
            }
            QueuedWrite(changeId, TieredWall.KIND, TieredWall.DIRECT_DAY_MODE_STATEMENT, params, nowMs)
        }
        return execute(w, sendNow = true, queueOnFailure = true)
    }

    override suspend fun markAreaReviewed(
        changeId: String,
        areaId: String,
        title: String,
        visibility: String,
        source: String,
        why: String,
        nowMs: Long,
        sendNow: Boolean,
    ): CommandResult = execute(
        w = TieredWall.buildDirectAreaReviewedWrite(
            changeId = changeId,
            areaId = areaId,
            title = title,
            visibility = visibility,
            source = source,
            why = why,
            nowMs = nowMs,
        ),
        sendNow = sendNow,
        queueOnFailure = true,
    )

    override suspend fun createAppointment(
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
        sendNow: Boolean,
        leadDays: Int?,
        countFromDone: Boolean,
        isBill: Boolean,
        amount: Double?,
        amountOverrides: String?,
    ): CommandResult = execute(
        w = TieredWall.buildCreateAppointmentWrite(
            changeId = changeId,
            appointmentId = appointmentId,
            title = title,
            startsMs = startsMs,
            endsMs = endsMs,
            repeat = repeat,
            prepLeadMin = prepLeadMin,
            visibility = visibility,
            source = source,
            nowMs = nowMs,
            leadDays = leadDays,
            countFromDone = countFromDone,
            isBill = isBill,
            amount = amount,
            amountOverrides = amountOverrides,
        ),
        sendNow = sendNow,
        queueOnFailure = true,
    )

    override suspend fun moveAppointment(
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
        sendNow: Boolean,
        leadDays: Int?,
        countFromDone: Boolean,
        isBill: Boolean,
        amount: Double?,
        amountOverrides: String?,
    ): CommandResult = execute(
        w = TieredWall.buildMoveAppointmentWrite(
            changeId = changeId,
            appointmentId = appointmentId,
            title = title,
            startsMs = startsMs,
            endsMs = endsMs,
            repeat = repeat,
            prepLeadMin = prepLeadMin,
            visibility = visibility,
            source = source,
            nowMs = nowMs,
            leadDays = leadDays,
            countFromDone = countFromDone,
            isBill = isBill,
            amount = amount,
            amountOverrides = amountOverrides,
        ),
        sendNow = sendNow,
        queueOnFailure = true,
    )

    override suspend fun cancelAppointment(
        changeId: String,
        appointmentId: String,
        title: String,
        visibility: String,
        source: String,
        nowMs: Long,
        sendNow: Boolean,
    ): CommandResult = execute(
        w = TieredWall.buildCancelAppointmentWrite(
            changeId = changeId,
            appointmentId = appointmentId,
            title = title,
            visibility = visibility,
            source = source,
            nowMs = nowMs,
        ),
        sendNow = sendNow,
        queueOnFailure = true,
    )

    override suspend fun updateChecklistBody(
        changeId: String,
        noteId: String,
        title: String,
        body: String,
        visibility: String,
        source: String,
        why: String,
        nowMs: Long,
        sendNow: Boolean,
    ): CommandResult = execute(
        w = TieredWall.buildDirectChecklistBodyWrite(
            changeId = changeId,
            noteId = noteId,
            title = title,
            body = body,
            visibility = visibility,
            source = source,
            why = why,
            nowMs = nowMs,
        ),
        sendNow = sendNow,
        queueOnFailure = true,
    )

    private suspend fun execute(
        w: QueuedWrite,
        sendNow: Boolean,
        queueOnFailure: Boolean,
    ): CommandResult {
        if (!sendNow) {
            return if (queueOnFailure) {
                queue.add(w)
                CommandResult.Queued()
            } else {
                CommandResult.Failed()
            }
        }
        return try {
            val res = graph.run(w.statement, w.params, write = true)
            if (res.rows.isNotEmpty()) {
                val syncVer = (res.rows.firstOrNull()?.getOrNull(1) as? JsonPrimitive)?.longOrNull
                CommandResult.Applied(syncVersion = syncVer)
            } else {
                CommandResult.NotFound
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val unreachable = e is GraphException && e.unreachable
            if (e is GraphException && !e.unreachable && e.message == WalledGraph.REFUSAL) {
                CommandResult.Refused
            } else if (queueOnFailure) {
                queue.add(w)
                CommandResult.Queued(unreachable = unreachable, errorMessage = e.message)
            } else {
                CommandResult.Failed(unreachable = unreachable, errorMessage = e.message)
            }
        }
    }
}
