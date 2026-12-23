package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Prompts
import com.kbhatiya999.jarvis.core.VoicePolicy
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.WAKE_SOURCE
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.str
import com.kbhatiya999.jarvis.core.memory.neo4j.toDomainPatch
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.ItemMatch
import com.kbhatiya999.jarvis.domain.MatchCandidate
import com.kbhatiya999.jarvis.domain.MatchResult
import com.kbhatiya999.jarvis.domain.TierACommandPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 131/1.1 Voice item edits (Tier A direct scalar writes with Tier B Gemini handover fallback) and Review voice-coach pitching.
 * Extracted from `VoiceEditOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class VoiceEditUseCase(
    private val settings: MemorySettings,
    private val tierACommands: TierACommandPort,
    private val chats: Chats,
    private val scope: () -> CoroutineScope,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val isGraphReady: () -> Boolean,
    private val handOffHost: () -> HandOffHost?,
    private val onPrepareGeminiLaunch: () -> (() -> Unit)?,
    private val speak: () -> ((Outcome.Speak) -> Boolean)?,
    private val privateAloud: () -> String,
    private val headphones: () -> Boolean,
    private val resolveActiveAttention: () -> AttentionItem?,
    private val activeAttentionItem: () -> AttentionItem?,
    private val setActiveAttentionItem: (AttentionItem?) -> Unit,
    private val setAttentionActionTaken: (Boolean) -> Unit,
    private val projectedCatalogue: () -> List<CatalogueEntry>,
    private val currentWorkingSet: () -> WorkingSet?,
    private val patchCatalogue: ((List<CatalogueEntry>) -> List<CatalogueEntry>) -> Unit,
    private val patchWs: ((WorkingSet) -> WorkingSet) -> Unit,
    private val cancelAlarmBefore: (itemId: String, cutoffMs: Long) -> Unit,
    private val readinessItems: () -> List<AttentionItem>,
    private val recomputeView: () -> Unit,
    private val planNextWake: () -> Unit,
    private val handOffStarted: () -> Unit,
    private val scheduleFollowUp: () -> Unit,
    private val readPhoneSyncVersion: suspend () -> Long?,
    private val setLastHandOffSyncVersion: (Long) -> Unit,
    private val addToTray: (text: String, source: Source, why: String, saved: List<String>, captured: String?) -> Unit,
    private val copyWaiting: (interactive: Boolean) -> String,
    private val showChoices: (VoiceChoices) -> Unit = {},
) {
    /** Large Win #1: Executes allowlisted single-node scalar updates via Tier A direct Cypher (`<1s`, zero Chrome), falling back to Tier B Chrome handover when needed. */
    fun voiceSetItemField(
        itemQuery: String,
        essentialStr: String,
        winStartStr: String,
        winEndStr: String,
        prepLeadStr: String,
        dueAtStr: String,
        horizonStr: String = "",
        statusStr: String = "",
        failed: ((String) -> Unit)? = null,
        done: (String) -> Unit,
    ) {
        val fail = failed ?: done
        scope().launch {
            val active = resolveActiveAttention()
            val q = itemQuery.trim()
            val cat = projectedCatalogue().filter { !it.archived }
            val match: CatalogueEntry? = if (q.isNotEmpty()) {
                val pool = cat.map { MatchCandidate(it.id, it.title, it.code, it.altCodes, value = it) }
                when (val m = ItemMatch.match(q, pool, parsedCode = WantCode.parse(q))) {
                    is MatchResult.Exact -> m.value
                    is MatchResult.Ambiguous -> {
                        val shown = m.options.map { it.title }
                        val values = m.options.map { it.code?.takeIf { c -> c.isNotBlank() } ?: it.id }
                        val kept = "edit \"$q\""
                        addToTray(kept, Source.VOICE, "waiting for which one", listOf("nothing changed; words kept"), null)
                        showChoices(
                            VoiceChoices(
                                question = ItemMatch.question(q),
                                options = shown,
                                recommended = -1,
                                why = "No change yet. Pick one, tap None, or type it.",
                                allowNone = true,
                                allowType = true,
                                expiresAtMs = now() + ItemMatch.DEFAULT_EXPIRE_MS,
                                keptWords = kept,
                                optionValues = values,
                            ),
                        )
                        fail(ItemMatch.errorReply(q, shown, m.totalMatches))
                        return@launch
                    }
                    MatchResult.None -> {
                        fail("Could not match item \"$itemQuery\", so nothing changed; ask which item they meant.")
                        return@launch
                    }
                }
            } else null
            val targetId = if (q.isNotEmpty()) match?.id else active?.itemId
            if (targetId.isNullOrBlank()) {
                fail("Could not match item \"$itemQuery\"; ask which item they meant.")
                return@launch
            }
            val ess = when (essentialStr.trim().lowercase()) {
                "true", "yes", "essential" -> true
                "false", "no", "flexible" -> false
                "" -> null
                else -> { fail("Invalid essential value \"$essentialStr\" (use true or false)."); return@launch }
            }
            val wsMin = if (winStartStr.isBlank()) null else DirectKnob.parseTimeMin(winStartStr) ?: run {
                fail("Could not parse win_start \"$winStartStr\" (use HH:MM)."); return@launch
            }
            val weMin = if (winEndStr.isBlank()) null else DirectKnob.parseTimeMin(winEndStr) ?: run {
                fail("Could not parse win_end \"$winEndStr\" (use HH:MM)."); return@launch
            }
            val prep = if (prepLeadStr.isBlank()) null else prepLeadStr.trim().toIntOrNull()?.coerceAtLeast(0) ?: run {
                fail("Invalid prep_lead_min \"$prepLeadStr\"."); return@launch
            }
            val c = clock()
            val at = now()
            val dueMs = if (dueAtStr.isBlank()) null else DirectKnob.parseDueMs(dueAtStr, c, at) ?: run {
                fail("Could not parse due_at \"$dueAtStr\" (use YYYY-MM-DDTHH:MM)."); return@launch
            }
            val hzNorm = horizonStr.trim().lowercase()
            val horizonVal = if (hzNorm.isEmpty()) null else hzNorm.takeIf { it in TieredWall.ALLOWED_HORIZONS } ?: run {
                fail("Invalid horizon \"$horizonStr\" (use today, week, month, or future)."); return@launch
            }
            val stNorm = statusStr.trim().lowercase()
            val statusVal = if (stNorm.isEmpty()) null else stNorm.takeIf { it in TieredWall.ALLOWED_STATUSES } ?: run {
                fail("Invalid status \"$statusStr\" (use done, active, or waiting)."); return@launch
            }
            val (autoNextNudge, clearWinEnd, autoHorizon) = if (dueMs != null) {
                DirectKnob.dueMoveCleanup(dueMs, c, at)
            } else {
                Triple(null, false, null)
            }
            val effectiveHorizon = horizonVal ?: autoHorizon
            val summary = listOfNotNull(
                ess?.let { "essential=$it" },
                wsMin?.let { "win_start=${it / 60}:${(it % 60).toString().padStart(2, '0')}" },
                weMin?.let { "win_end=${it / 60}:${(it % 60).toString().padStart(2, '0')}" },
                prep?.let { "prep_lead_min=$it" },
                dueMs?.let { "due_at=${c.describe(it)}" },
                autoNextNudge?.let { "next_nudge_at=${c.describe(it)}" },
                if (clearWinEnd) "window_end=null" else null,
                effectiveHorizon?.let { "horizon=$it" },
                statusVal?.let { "status=$it" },
            ).joinToString(", ")
            val spec = DirectKnob.Spec(ess, wsMin, weMin, prep, dueMs, autoNextNudge, clearWinEnd, effectiveHorizon, statusVal, summary)
            if (!spec.hasAny) {
                fail("No field change supplied; ask for the exact value.")
                return@launch
            }
            val pacerKey = if (active != null && active.itemId == targetId) active.key else null
            val targetCode = match?.code ?: active?.code
            val targetKind = active?.kind?.name.orEmpty()
            if (pacerKey != null) {
                setAttentionActionTaken(true)
                setActiveAttentionItem(null)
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
            if (handOffHost() == null) done(res)
        }
    }

    /**
     * Large Win #1 (Tiered inboxWall): Patches local phone caches immediately (`< 5 ms`), cancels stale alarms on deadline moves,
     * executes allowlisted scalar writes directly against Neo4j (`Tier A`: node + `:PhoneChange {status:'applied'}` + `PhoneSync` bump in ~300–500 ms),
     * and falls back to `Tier B` (`GeminiPromptComposer` + Chrome `autoReturn = true`) only when the target is ineligible or not yet in Neo4j.
     */
    suspend fun applyDirectKnobUpdate(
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
        val started = now()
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
                        put("win_ms", JsonNull)
                        put("win_end", JsonNull)
                    }
                    spec.newHorizon?.let { put("horizon", JsonPrimitive(it)) }
                    spec.fit?.let { put("fit", JsonPrimitive(it)) }
                    spec.status?.let { put("status", JsonPrimitive(it)) }
                    put("nudge_action", JsonNull)
                    put("nudge_reason", JsonNull)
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
            val at = now()
            if (cutoff > at) cancelAlarmBefore(itemId, cutoff)
            currentWorkingSet()?.let { curWs ->
                val curPacer = settings.attentionPacer()
                val synced = AttentionPacer.syncDeadlines(curPacer, curWs.deadlines, at)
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
            settings.saveAttentionPacer(AttentionPacer.onConverted(settings.attentionPacer(), keyToConvert, now()))
        }
        recomputeView()
        planNextWake()

        val label = title.ifBlank { itemId }
        val targetKind = catEntry?.let { ParaTree.kindOf(it) } ?: kind.ifBlank { "Routine" }
        val vis = catEntry?.visibility ?: "normal"
        if (TieredWall.canApplyDirectNode(itemId, spec, catEntry) && isGraphReady()) {
            val t0 = now()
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
                    val elapsedMs = (now() - t0).coerceAtLeast(1L)
                    JarvisLog.i("TieredWall", "Tier A direct write $itemId (${spec.summary}) in ${elapsedMs}ms (sync=${res.syncVersion}) -> :PhoneChange(applied)")
                    chats.note(Message.ROUTE, "tier A direct write · ${code ?: label} · ${spec.summary} (${elapsedMs}ms)")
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
                    val dt = (now() - t0).coerceAtLeast(1L)
                    JarvisLog.w("TieredWall", "Tier A offline for $itemId after ${dt}ms; queued direct write (${res.errorMessage})")
                    chats.note(Message.ROUTE, "tier A queued offline · ${code ?: label} · ${spec.summary}")
                    val offlineMsg = "Saved locally and queued ${spec.summary} for direct Neo4j sync."
                    if (fromVoice) {
                        onVoiceReady?.invoke("${spec.summary} is kept on the phone, not filed yet (offline). Say exactly that, briefly.")
                    }
                    return offlineMsg
                }
                is CommandResult.Failed -> {
                    fallbackToTierB = true
                }
            }
            if (!fallbackToTierB) return "Saved ${spec.summary}."
        } else if (TieredWall.canApplyDirectNode(itemId, spec, catEntry)) {
            val t0 = now()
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
            if (fromVoice) onVoiceReady?.invoke("${spec.summary} is kept on the phone, not filed yet. Say exactly that, briefly.")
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
            clock().nowForPrompt(),
        )
        val host = handOffHost()
        if (host == null) {
            val msg = "This device cannot open Gemini (${spec.summary})."
            onVoiceReady?.invoke(msg)
            return msg
        }
        val at = now()
        handOffStarted()
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), at))
        chats.note(Message.ROUTE, "tier B knob dispatch · $label · ${spec.summary}")
        scheduleFollowUp()
        JarvisLog.i("Attention", "Tier B knob dispatch on $itemId (${spec.summary}) via GeminiPromptComposer (${composed.length} chars)")
        return if (!fromVoice || host.canAutoLaunch()) {
            if (fromVoice) {
                onVoiceReady?.invoke("Opening Gemini now (${spec.summary}). Say briefly: \"Got it, opening Gemini now to update that.\" and call end_conversation.")
                val t0 = now()
                val liveSync = withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
                if (liveSync != null) setLastHandOffSyncVersion(liveSync)
                val waitLeft = (t0 + 1_500L - now()).coerceAtLeast(0L)
                if (waitLeft > 0L) delay(waitLeft)
            } else {
                val liveSync = withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
                if (liveSync != null) setLastHandOffSyncVersion(liveSync)
            }
            onPrepareGeminiLaunch()?.invoke()
            host.prepareForLaunch()
            host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
        } else {
            addToTray(composed, Source.VOICE, "knob update queued", emptyList(), null)
            copyWaiting(false)
            val queuedMsg = "Phone is locked or busy, so I queued ${spec.summary} for Gemini in a notification."
            onVoiceReady?.invoke(queuedMsg)
            queuedMsg
        }
    }

    /** Small Win #5: Launches a live voice coaching turn directly on [item] when tapped from `ReviewScreen`. */
    fun pitchAttentionByVoice(item: AttentionItem): String {
        val output = speak() ?: return "Active voice mode is off; turn it on or tap Fix in Gemini."
        val c = clock()
        val at = now()
        val day = c.localDate(at)
        val curLog = settings.wakeLog().let { if (it.day != day) it.copy(day = day, spokenToday = 0) else it }
        setActiveAttentionItem(item)
        setAttentionActionTaken(false)
        settings.saveAttentionPacer(AttentionPacer.onShown(settings.attentionPacer(), item, at))
        settings.saveWakeLog(
            curLog.copy(
                spokenToday = curLog.spokenToday + 1,
                lastSpokeAt = at,
                pendingTalkAbout = item.itemId,
                raisedAbout = item.itemId,
                raisedAt = at,
                pendingTalk = item.openingLine,
                pendingTalkAt = at,
                pendingAttentionKey = item.key,
                pendingAttentionKind = item.kind.name,
            ),
        )
        val talk = Outcome.Speak(
            prompt = Prompts.wakeTalk(item.openingLine, c.nowForPrompt(), "${Prompts.ATTENTION_PITCH_RULE} ${item.contextHint}"),
            cue = "(You are starting this conversation: say it now.)",
            fallbackTitle = "Jarvis",
            fallbackText = item.openingLine,
            source = WAKE_SOURCE,
            why = "attention: ${item.kind.name.lowercase()}",
            proactive = true,
            voiceOk = VoicePolicy.privateVoiceOk(
                isPrivate = PrivacyPolicy.isSensitive(item.visibility, item.title, item.openingLine),
                privateAloud = privateAloud(),
                headphones = headphones(),
                text = "${item.title}. ${item.openingLine}",
            ),
            sensitive = PrivacyPolicy.isSensitive(item.visibility, item.title, item.openingLine),
            aboutId = item.itemId,
        )
        return if (output(talk)) {
            JarvisLog.i("Attention", "voice-coach launched from Review for ${item.key}")
            "Coaching by voice on “${item.title.ifBlank { item.itemId }}”…"
        } else {
            setActiveAttentionItem(null)
            "Voice is busy or quiet right now; try Fix in Gemini instead."
        }
    }
}
