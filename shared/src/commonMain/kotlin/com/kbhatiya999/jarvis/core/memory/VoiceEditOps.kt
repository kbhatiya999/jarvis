package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.Companion.WAKE_SOURCE
import com.kbhatiya999.jarvis.core.memory.neo4j.toDomainPatch
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.ThreadIds
import com.kbhatiya999.jarvis.core.ThreadKind
import com.kbhatiya999.jarvis.core.agent.UtcClock
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.kbhatiya999.jarvis.core.Screens
import com.kbhatiya999.jarvis.core.ScreenRequest
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.JournalReader
import com.kbhatiya999.jarvis.core.memory.local.JournalStore
import com.kbhatiya999.jarvis.core.memory.local.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import dev.freellm.Account
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.FreeRouter
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.Connection
import dev.freellm.LlmEvent
import dev.freellm.LlmExhausted
import dev.freellm.LlmRequest
import dev.freellm.RunPolicy
import dev.freellm.RunState
import dev.freellm.FreeLlm
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.ToolCall
import com.kbhatiya999.jarvis.core.memory.Memory.EditNowResult

/**
 * 76/5.13 Voice item edits (voiceSetItemField, applyDirectKnobUpdate, pitchAttentionByVoice) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder.
 */

/** Large Win #1: Executes allowlisted single-node scalar updates via Tier A direct Cypher (`<1s`, zero Chrome), falling back to Tier B Chrome handover when needed. */
internal fun Memory.voiceSetItemFieldImpl(
    itemQuery: String,
    essentialStr: String,
    winStartStr: String,
    winEndStr: String,
    prepLeadStr: String,
    dueAtStr: String,
    horizonStr: String = "",
    statusStr: String = "",
    done: (String) -> Unit,
) {
    scope.launch {
        val active = resolveActiveAttention()
        val q = itemQuery.trim()
        val cat = projectedCatalogue()
        val match = if (q.isNotEmpty()) {
            val upper = q.uppercase()
            cat.firstOrNull { it.id == q || it.code?.equals(upper, ignoreCase = true) == true }
                ?: cat.firstOrNull { it.title.equals(q, ignoreCase = true) }
                ?: cat.firstOrNull { it.title.contains(q, ignoreCase = true) }
        } else null
        val targetId = match?.id ?: active?.itemId
        if (targetId.isNullOrBlank()) {
            done("Could not match item \"$itemQuery\"; ask which item they meant.")
            return@launch
        }
        val ess = when (essentialStr.trim().lowercase()) {
            "true", "yes", "essential" -> true
            "false", "no", "flexible" -> false
            "" -> null
            else -> { done("Invalid essential value \"$essentialStr\" (use true or false)."); return@launch }
        }
        val wsMin = if (winStartStr.isBlank()) null else DirectKnob.parseTimeMin(winStartStr) ?: run {
            done("Could not parse win_start \"$winStartStr\" (use HH:MM)."); return@launch
        }
        val weMin = if (winEndStr.isBlank()) null else DirectKnob.parseTimeMin(winEndStr) ?: run {
            done("Could not parse win_end \"$winEndStr\" (use HH:MM)."); return@launch
        }
        val prep = if (prepLeadStr.isBlank()) null else prepLeadStr.trim().toIntOrNull()?.coerceAtLeast(0) ?: run {
            done("Invalid prep_lead_min \"$prepLeadStr\"."); return@launch
        }
        val dueMs = if (dueAtStr.isBlank()) null else DirectKnob.parseDueMs(dueAtStr, jarvis.agent.clock, now) ?: run {
            done("Could not parse due_at \"$dueAtStr\" (use YYYY-MM-DDTHH:MM)."); return@launch
        }
        val hzNorm = horizonStr.trim().lowercase()
        val horizonVal = if (hzNorm.isEmpty()) null else hzNorm.takeIf { it in TieredWall.ALLOWED_HORIZONS } ?: run {
            done("Invalid horizon \"$horizonStr\" (use today, week, month, or future)."); return@launch
        }
        val stNorm = statusStr.trim().lowercase()
        val statusVal = if (stNorm.isEmpty()) null else stNorm.takeIf { it in TieredWall.ALLOWED_STATUSES } ?: run {
            done("Invalid status \"$statusStr\" (use done, active, or waiting)."); return@launch
        }
        val (autoNextNudge, clearWinEnd, autoHorizon) = if (dueMs != null) {
            DirectKnob.dueMoveCleanup(dueMs, jarvis.agent.clock, now)
        } else {
            Triple(null, false, null)
        }
        val effectiveHorizon = horizonVal ?: autoHorizon
        val summary = listOfNotNull(
            ess?.let { "essential=$it" },
            wsMin?.let { "win_start=${it / 60}:${(it % 60).toString().padStart(2, '0')}" },
            weMin?.let { "win_end=${it / 60}:${(it % 60).toString().padStart(2, '0')}" },
            prep?.let { "prep_lead_min=$it" },
            dueMs?.let { "due_at=${jarvis.agent.clock.describe(it)}" },
            autoNextNudge?.let { "next_nudge_at=${jarvis.agent.clock.describe(it)}" },
            if (clearWinEnd) "window_end=null" else null,
            effectiveHorizon?.let { "horizon=$it" },
            statusVal?.let { "status=$it" },
        ).joinToString(", ")
        val spec = DirectKnob.Spec(ess, wsMin, weMin, prep, dueMs, autoNextNudge, clearWinEnd, effectiveHorizon, statusVal, summary)
        if (!spec.hasAny) {
            done("No field change supplied; ask for the exact value.")
            return@launch
        }
        val pacerKey = if (active != null && active.itemId == targetId) active.key else null
        val targetCode = match?.code ?: active?.code
        val targetKind = active?.kind?.name.orEmpty()
        if (pacerKey != null) {
            attentionActionTaken = true
            activeAttentionItem = null
            val curLog = settings.wakeLog()
            if (curLog.pendingAttentionKey != null || curLog.pendingAttentionKind != null) {
                settings.saveWakeLog(curLog.copy(pendingAttentionKey = null, pendingAttentionKind = null))
            }
        }
        val res = applyDirectKnobUpdate(
            itemId = targetId,
            title = match?.title ?: active?.title.orEmpty(),
            code = targetCode,
            kind = targetKind,
            pacerKey = pacerKey,
            spec = spec,
            fromVoice = true,
            onVoiceReady = done,
        )
        if (handOffHost == null) done(res)
    }
}

/**
 * Large Win #1 (Tiered inboxWall): Patches local phone caches immediately (`< 5 ms`), cancels stale alarms on deadline moves,
 * executes allowlisted scalar writes directly against Neo4j (`Tier A`: node + `:PhoneChange {status:'applied'}` + `PhoneSync` bump in ~300–500 ms),
 * and falls back to `Tier B` (`GeminiPromptComposer` + Chrome `autoReturn = true`) only when the target is ineligible or not yet in Neo4j.
 */
internal suspend fun Memory.applyDirectKnobUpdateImpl(
    itemId: String,
    title: String,
    code: String? = null,
    kind: String = "",
    pacerKey: String?,
    spec: DirectKnob.Spec,
    fromVoice: Boolean = false,
    onVoiceReady: ((String) -> Unit)? = null,
): String {
    val catEntry = projectedCatalogue().firstOrNull { it.id == itemId }
    val started = now
    patchCatalogue { cur ->
        cur.map { c ->
            if (c.id != itemId) c
            else c.copy(
                essential = spec.essential ?: c.essential,
                essentialSet = if (spec.essential != null) true else c.essentialSet,
                winStart = spec.winStartMin ?: c.winStart,
                winEnd = if (spec.clearWindowEnd) null else (spec.winEndMin ?: c.winEnd),
                prepLeadMin = spec.prepLeadMin ?: c.prepLeadMin,
                dueMs = spec.dueAtMs ?: c.dueMs,
                nudgeMs = spec.nextNudgeAtMs ?: c.nudgeMs,
                horizon = spec.newHorizon ?: c.horizon,
                fit = spec.fit ?: c.fit,
                status = spec.status ?: c.status,
                nudgeAction = null,
                nudgeReason = null,
                updatedMs = started,
            )
        }
    }
    patchWs { cur ->
        fun patchRow(o: JsonObject): JsonObject {
            if (o.str("id") != itemId) return o
            return JsonObject(o + buildMap {
                spec.essential?.let { put("essential", JsonPrimitive(it)) }
                spec.winStartMin?.let { put("win_start", JsonPrimitive(it)) }
                spec.winEndMin?.let { put("win_end", JsonPrimitive(it)) }
                spec.prepLeadMin?.let { put("prep_lead_min", JsonPrimitive(it)) }
                spec.dueAtMs?.let { put("due_ms", JsonPrimitive(it)) }
                spec.nextNudgeAtMs?.let { put("nudge_ms", JsonPrimitive(it)) }
                if (spec.clearWindowEnd) {
                    put("win_ms", kotlinx.serialization.json.JsonNull)
                    put("win_end", kotlinx.serialization.json.JsonNull)
                }
                spec.newHorizon?.let { put("horizon", JsonPrimitive(it)) }
                spec.fit?.let { put("fit", JsonPrimitive(it)) }
                spec.status?.let { put("status", JsonPrimitive(it)) }
                put("nudge_action", kotlinx.serialization.json.JsonNull)
                put("nudge_reason", kotlinx.serialization.json.JsonNull)
                put("upd_ms", JsonPrimitive(started))
            })
        }
        cur.copy(
            sections = JsonObject(
                cur.sections + mapOf(
                    "routines" to JsonArray(cur.list("routines").map(::patchRow)),
                    "routine_rules" to JsonArray(cur.list("routine_rules").map(::patchRow)),
                    "deadlines" to JsonArray(cur.list("deadlines").map(::patchRow)),
                ),
            ),
        )
    }
    if (spec.dueAtMs != null) {
        val cutoff = spec.nextNudgeAtMs ?: spec.dueAtMs!!
        if (cutoff > now) jarvis.agent.timedReminders.cancelBefore(itemId, cutoff)
        currentWorkingSet()?.let { curWs ->
            val curPacer = settings.attentionPacer()
            val synced = AttentionPacer.syncDeadlines(curPacer, curWs.deadlines, now)
            if (synced !== curPacer) settings.saveAttentionPacer(synced)
        }
    }
    val keyToConvert = pacerKey ?: readinessItems().firstOrNull {
        it.itemId == itemId && (
            (spec.essential != null && it.kind == AttentionKind.ESSENTIAL_UNSET) ||
                ((spec.winStartMin != null || spec.winEndMin != null) && (it.kind == AttentionKind.WINDOW_BROKEN || it.kind == AttentionKind.WINDOW_MISSING)) ||
                it.kind == AttentionKind.NUANCE_FOLLOWUP
            )
    }?.key
    if (keyToConvert != null) {
        settings.saveAttentionPacer(AttentionPacer.onConverted(settings.attentionPacer(), keyToConvert, now))
    }
    recomputeView()
    planNextWake()

    val label = title.ifBlank { itemId }
    val targetKind = catEntry?.let { ParaTree.kindOf(it) } ?: kind.ifBlank { "Routine" }
    val vis = catEntry?.visibility ?: "normal"
    if (TieredWall.canApplyDirectNode(itemId, spec, catEntry) && settings.neo4jConfigured && settings.graphReady) {
        val t0 = jarvis.platform.nowMillis()
        var fallbackToTierB = false
        when (
            val res = tierACommands.updateItemFields(
                changeId = "tier-a:${itemId}:$t0",
                itemId = itemId,
                title = label,
                targetKind = targetKind,
                visibility = vis,
                source = if (fromVoice) "voice" else "review",
                why = spec.summary,
                patch = spec.toDomainPatch(),
                nowMs = t0,
                sendNow = true,
                queueOnFailure = true,
            )
        ) {
            is CommandResult.Applied -> {
                val elapsedMs = (jarvis.platform.nowMillis() - t0).coerceAtLeast(1L)
                JarvisLog.i("TieredWall", "Tier A direct write $itemId (${spec.summary}) in ${elapsedMs}ms (sync=${res.syncVersion}) -> :PhoneChange(applied)")
                jarvis.chats.note(Message.ROUTE, "tier A direct write · ${code ?: label} · ${spec.summary} (${elapsedMs}ms)")
                val okMsg = "Saved ${spec.summary} directly in ${elapsedMs}ms."
                if (fromVoice) {
                    onVoiceReady?.invoke("Updated ${spec.summary} directly in Neo4j (${elapsedMs}ms). Confirm briefly aloud to the user and continue.")
                }
                return okMsg
            }
            CommandResult.NotFound -> {
                fallbackToTierB = true
                JarvisLog.w("TieredWall", "Tier A target $itemId not found in Neo4j; falling back to Tier B Chrome dispatch")
            }
            CommandResult.Refused -> {
                fallbackToTierB = true
                JarvisLog.w("TieredWall", "Tier A blocked by wall for $itemId; falling back to Tier B")
            }
            is CommandResult.Queued -> {
                val dt = (jarvis.platform.nowMillis() - t0).coerceAtLeast(1L)
                JarvisLog.w("TieredWall", "Tier A offline for $itemId after ${dt}ms; queued direct write (${res.errorMessage})")
                jarvis.chats.note(Message.ROUTE, "tier A queued offline · ${code ?: label} · ${spec.summary}")
                val offlineMsg = "Saved locally and queued ${spec.summary} for direct Neo4j sync."
                if (fromVoice) {
                    onVoiceReady?.invoke("Updated ${spec.summary} locally and queued for direct sync (offline). Confirm briefly aloud.")
                }
                return offlineMsg
            }
            is CommandResult.Failed -> {
                fallbackToTierB = true
            }
        }
        if (!fallbackToTierB) return "Saved ${spec.summary}."
    } else if (TieredWall.canApplyDirectNode(itemId, spec, catEntry)) {
        val t0 = jarvis.platform.nowMillis()
        tierACommands.updateItemFields(
            changeId = "tier-a:${itemId}:$t0",
            itemId = itemId,
            title = label,
            targetKind = targetKind,
            visibility = vis,
            source = if (fromVoice) "voice" else "review",
            why = spec.summary,
            patch = spec.toDomainPatch(),
            nowMs = t0,
            sendNow = false,
            queueOnFailure = true,
        )
        JarvisLog.i("TieredWall", "Tier A queued locally (Neo4j unready) for $itemId (${spec.summary})")
        val queuedLocalMsg = "Saved locally and queued ${spec.summary} for direct Neo4j sync."
        if (fromVoice) onVoiceReady?.invoke("Updated ${spec.summary} locally for direct sync. Confirm briefly aloud.")
        return queuedLocalMsg
    }

    // Tier B fallback: Gemini Web handover (`GeminiPromptComposer` + Chrome `autoReturn = true`)
    val composed = GeminiPromptComposer.compose(
        GeminiPromptComposer.Intent(
            itemId = itemId,
            code = code,
            title = title,
            kind = kind,
            userDecision = "Set ${spec.summary}",
            rescue = false,
        ),
        jarvis.agent.clock.nowForPrompt(),
    )
    val host = handOffHost
    if (host == null) {
        val msg = "This device cannot open Gemini (${spec.summary})."
        onVoiceReady?.invoke(msg)
        return msg
    }
    handOffStarted()
    settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), now))
    jarvis.chats.note(Message.ROUTE, "tier B knob dispatch · $label · ${spec.summary}")
    scheduleFollowUp()
    JarvisLog.i("Attention", "Tier B knob dispatch on $itemId (${spec.summary}) via GeminiPromptComposer (${composed.length} chars)")
    return if (!fromVoice || host.canAutoLaunch()) {
        if (fromVoice) {
            onVoiceReady?.invoke("Opening Gemini now (${spec.summary}). Say briefly: \"Got it, opening Gemini now to update that.\" and call end_conversation.")
            val t0 = now
            val liveSync = kotlinx.coroutines.withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
            if (liveSync != null) lastHandOffSyncVersion = liveSync
            val waitLeft = (t0 + 1_500L - now).coerceAtLeast(0L)
            if (waitLeft > 0L) kotlinx.coroutines.delay(waitLeft)
        } else {
            val liveSync = kotlinx.coroutines.withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
            if (liveSync != null) lastHandOffSyncVersion = liveSync
        }
        onPrepareGeminiLaunch?.invoke()
        host.prepareForLaunch()
        host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
    } else {
        addToTray(composed, Source.VOICE, "knob update queued", emptyList(), null)
        copyWaiting(interactive = false)
        val queuedMsg = "Phone is locked or busy, so I queued ${spec.summary} for Gemini in a notification."
        onVoiceReady?.invoke(queuedMsg)
        queuedMsg
    }
}

/** Small Win #5: Launches a live voice coaching turn directly on [item] when tapped from `ReviewScreen`. */
internal fun Memory.pitchAttentionByVoiceImpl(item: AttentionItem): String {
    val output = jarvis.agent.output ?: return "Active voice mode is off; turn it on or tap Fix in Gemini."
    val clock = jarvis.agent.clock
    val day = clock.localDate(now)
    val curLog = settings.wakeLog().let { if (it.day != day) it.copy(day = day, spokenToday = 0) else it }
    activeAttentionItem = item
    attentionActionTaken = false
    settings.saveAttentionPacer(AttentionPacer.onShown(settings.attentionPacer(), item, now))
    settings.saveWakeLog(
        curLog.copy(
            spokenToday = curLog.spokenToday + 1,
            lastSpokeAt = now,
            pendingTalkAbout = item.itemId,
            raisedAbout = item.itemId,
            raisedAt = now,
            pendingTalk = item.openingLine,
            pendingTalkAt = now,
            pendingAttentionKey = item.key,
            pendingAttentionKind = item.kind.name,
        ),
    )
    val talk = com.kbhatiya999.jarvis.core.agent.Outcome.Speak(
        prompt = com.kbhatiya999.jarvis.core.Prompts.wakeTalk(item.openingLine, clock.nowForPrompt(), "${com.kbhatiya999.jarvis.core.Prompts.ATTENTION_PITCH_RULE} ${item.contextHint}"),
        cue = "(You are starting this conversation: say it now.)",
        fallbackTitle = "Jarvis",
        fallbackText = item.openingLine,
        source = WAKE_SOURCE,
        why = "attention: ${item.kind.name.lowercase()}",
        proactive = true,
        voiceOk = com.kbhatiya999.jarvis.core.VoicePolicy.privateVoiceOk(
            isPrivate = item.visibility != "normal",
            privateAloud = jarvis.active.privateAloud,
            headphones = proactiveHost?.senses()?.headphones == true,
        ),
        aboutId = item.itemId,
    )
    return if (output.speak(talk)) {
        JarvisLog.i("Attention", "voice-coach launched from Review for ${item.key}")
        "Coaching by voice on “${item.title.ifBlank { item.itemId }}”…"
    } else {
        activeAttentionItem = null
        "Voice is busy or quiet right now; try Fix in Gemini instead."
    }
}
