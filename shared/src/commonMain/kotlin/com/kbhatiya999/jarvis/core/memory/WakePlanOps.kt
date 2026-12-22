package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.Companion.NIGHT_SORT_PILE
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
 * 76/5.7 Wake planning, day mode and anchors (the wake rules, day mode, the morning wake, bands and the phone's anchors) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder.
 */

// ---- speaking up on its own (docs/v3/03-android-thin-client.md, "Jarvis wakes itself")

/** The rules for speaking up unasked: the person's settings and active mode's quiet hours. */
internal fun Memory.wakeRules() = WakeRules(
    enabled = settings.proactive && settings.neo4jConfigured,
    quietHours = jarvis.active.quietHours,
    quietRanges = jarvis.active.quietRanges,
    // 42/1.1 Morning check-in runs inside the morning band (06:00-12:00) via unlock signals and AlarmManager checkpoints.
    morning = jarvis.active.morningPlan,
    // 30/5.1 and 30/4.3 the evening wrap and the one daily notice about the Gemini backlog share the sort time (default 20:30); the wake runs for either
    eveningHour = if (jarvis.active.eveningLookBack || settings.changesReadyNotice) jarvis.active.eveningHour else null,
    eveningMinute = jarvis.active.eveningMinute,
    floorMs = settings.floorHours * 3_600_000L,
    minGapMs = jarvis.active.cooldownSeconds * 1000L,
    dailyCap = settings.dailyCap,
)

/** With powerful models on, a quiet night with a pile to sort: when (2:30 tonight), or null. */
internal fun Memory.nightSortAt(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): Long? {
    if (!RoutingPolicy.allowsNightSort(routingSnapshot()) || ws == null) return null
    val pile = ws.unsortedRaw + ws.unsortedInbox
    val old = ws.oldestUnsortedMs?.let { now - it > 2 * 86_400_000L } ?: false
    if (pile < NIGHT_SORT_PILE && !old) return null
    val clock = jarvis.agent.clock
    var t = now + 60_000
    repeat(2 * 24 * 4) { if (clock.hour(t) == 2) return t + 30 * 60_000L; t += 15 * 60_000L }
    return null
}

/** Small Win #9: Active Day Mode (`Office`, `WFH`, `Weekend`) for today's calendar date. */
internal fun Memory.currentDayModeImpl(): DayMode {
    val today = jarvis.agent.clock.localDate(now)
    val isoDow = RoutineSchedule.Day.parse(today)?.isoDow ?: 1
    return if (settings.dayModeConfirmedFor(today)) settings.dayModeFor(today, isoDow)
    else currentWorkingSet()?.activeDayMode(now) ?: DayMode.defaultForIsoDow(isoDow)
}

internal fun Memory.isDayModeConfirmedTodayImpl(): Boolean =
    settings.dayModeConfirmedFor(jarvis.agent.clock.localDate(now)) ||
        currentWorkingSet()?.activeDayMode(now) != null

/** 65/1.2 True once morning wake time has arrived (or morning check-in already fired today). */
internal fun Memory.afterMorningWakeImpl(): Boolean {
    val today = jarvis.agent.clock.localDate(now)
    if (settings.morningDay == today) return true
    val startOfDayMs = jarvis.agent.clock.parseLocal("${today}T00:00") ?: return false
    val nowMin = ((now - startOfDayMs) / 60_000L).toInt().coerceIn(0, 1439)
    val isoDow = RoutineSchedule.Day.parse(today)?.isoDow ?: 1
    val wakeMin = effectiveAnchors().filter { it.on(isoDow) && it.kind == "wake" }.minOfOrNull { it.atMin } ?: (Morning.START_HOUR * 60)
    return nowMin >= wakeMin
}

internal suspend fun Memory.persistDirectDayMode(mode: DayMode, today: String, source: String, reason: String): Long? {
    if (!settings.neo4jConfigured || !settings.graphReady) return null
    val t0 = jarvis.platform.nowMillis()
    val expiresMs = (jarvis.agent.clock.parseLocal("${today}T23:59") ?: t0) + 60_000L
    val w = TieredWall.buildDirectDayModeWrite(
        changeId = "tier-a:day_mode:${today}:$t0",
        mode = mode,
        dateStr = today,
        source = source,
        reason = reason,
        nowMs = t0,
        expiresMs = expiresMs,
    )
    return try {
        val res = graph.run(w.statement, w.params, write = true)
        val dt = (jarvis.platform.nowMillis() - t0).coerceAtLeast(1L)
        if (res.rows.isNotEmpty()) {
            val syncVer = (res.rows.firstOrNull()?.getOrNull(1) as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull
            JarvisLog.i("TieredWall", "Tier A DayMode=${mode.id} saved in ${dt}ms (sync=$syncVer) -> :State + :PhoneChange(applied)")
            dt
        } else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is GraphException && !e.unreachable && e.message == WalledGraph.REFUSAL) null
        else {
            queue.add(w)
            JarvisLog.w("TieredWall", "Tier A DayMode=${mode.id} offline; queued direct write", e)
            null
        }
    }
}

internal fun Memory.setDayModeImpl(mode: DayMode): String {
    val today = jarvis.agent.clock.localDate(now)
    settings.setDayMode(mode, today)
    planNextWake()
    scope.launch {
        val dt = persistDirectDayMode(mode, today, "review", "Day Mode switched to ${mode.label} in Review")
        if (dt != null) jarvis.chats.note(Message.ROUTE, "tier A day mode · ${mode.label} (${dt}ms)")
    }
    return "Day mode set to ${mode.label} (syncing directly)."
}

internal fun Memory.voiceSetDayModeImpl(raw: String, done: ((String) -> Unit)? = null): String {
    val parsed = DayMode.parse(raw) ?: run {
        val err = "Could not understand Day Mode \"$raw\". Choose Office, WFH, or Weekend."
        done?.invoke(err)
        return err
    }
    val today = jarvis.agent.clock.localDate(now)
    settings.setDayMode(parsed, today)
    planNextWake()
    val msg = "Done: today's Day Mode is now ${parsed.label}." +
        if (parsed != DayMode.OFFICE) " Office-commute routines are suppressed for today." else ""
    if (done != null) {
        scope.launch {
            val dt = persistDirectDayMode(parsed, today, "voice", raw)
            val suffix = if (dt != null) " (saved directly in ${dt}ms)" else " (queued for direct sync)"
            jarvis.chats.note(Message.ROUTE, "tier A day mode · ${parsed.label}$suffix")
            done("$msg$suffix Confirm briefly aloud to the user and continue.")
        }
    }
    return msg
}

/** 30/2.3 Today's routine slots for the working set [ws] (empty when it is null or was read on another day): derived on the phone from the routines' schedules, never written to the graph. */
internal fun Memory.todaySlots(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): List<RoutineSchedule.Slot> {
    ws ?: return emptyList()
    val clock = jarvis.agent.clock
    val today = clock.localDate(now)
    val start = clock.parseLocal("${today}T00:00") ?: return emptyList()
    return RoutineSchedule.slots(ws, today, start, clock::localDate, effectiveAnchors(), settings.freeFromHour, settings.sleepHours)
}

/** 42/2.1 Effective daily anchors: local phone edits merged over `Person.anchors` and `Basics.payload.anchors`. */
internal fun Memory.effectiveAnchorsImpl(): List<Basics.Anchor> {
    val ws = currentWorkingSet()
    return Basics.mergeAnchors(settings.phoneAnchors(), ws?.anchors.orEmpty(), ws?.personAnchors.orEmpty())
}

/** 42/2.1 Today's resolved approximate time bands from [effectiveAnchors], `sleepHours`, and `freeFromHour`. */
internal fun Memory.resolvedBandsImpl(): List<LivingDay.BandWindow> {
    val isoDow = RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(now))?.isoDow ?: 1
    return LivingDay.bands(
        effectiveAnchors(),
        isoDow,
        settings.sleepHours.takeIf { it > 0 },
        settings.freeFromHour.takeIf { it > 0 },
    )
}

/**
 * 42/2.1 Persists phone-edited daily [anchors] locally, refreshes wake timers, and syncs to Neo4j respecting the inbox wall:
 * behind the wall it records a `NOTE` + `Capture` for Gemini to set `Person {id: 'me'}.anchors`; when the wall is off it writes `Person {id: 'me'}.anchors` directly.
 */
internal fun Memory.savePhoneAnchorsImpl(anchors: List<Basics.Anchor>): String {
    settings.savePhoneAnchors(anchors)
    planNextWake()
    if (!enabled || !settings.neo4jConfigured || !settings.graphReady) {
        return "Saved ${anchors.size} daily anchor(s) on this phone."
    }
    val json = if (anchors.isEmpty()) "[]" else Basics.anchorsToJson(anchors)
    if (!wall) {
        val cypher = "MERGE (p:Person {id: 'me'}) SET p.anchors = \$anchors, p.updated_at = datetime({epochMillis: \$at}) RETURN p.id AS id"
        val params = kotlinx.serialization.json.buildJsonObject {
            put("anchors", JsonPrimitive(json))
            put("at", JsonPrimitive(now))
        }
        scope.launch {
            try {
                graph.run(cypher, params, write = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                queue.add(com.kbhatiya999.jarvis.core.memory.local.QueuedWrite("person-anchors", "person-anchors", cypher, params, now))
            }
        }
        return "Saved ${anchors.size} daily anchor(s) and updated memory."
    }
    val msg = "Set daily anchors on Person {id: 'me'}.anchors to $json (preserve in Basics.payload.anchors)."
    val proposal = Proposals.Proposal(
        Proposals.Action.EDIT,
        "Update daily anchors",
        "Person: me",
        null,
        null,
        msg,
        sure = true,
        why = "daily anchors edited on phone",
        confirmed = msg,
    )
    val talk = com.kbhatiya999.jarvis.core.Talk(now).apply {
        where = "day plan"
        proposals = listOf(proposal)
        endTurn(now, msg, "")
    }
    recordCapture(talk, ChangeKind.NOTE, "day_plan", ChangeTarget("me", "Person", "Daily anchors"), msg, mapOf("anchors" to json))
    val endedAt = now
    scope.launch {
        val c = Inbox.of(talk, endedAt) ?: return@launch
        captures.add(c)
        changesReady(ChangesReady.of(c, Questions.mark(talk.proposals), endedAt))
    }
    return "Saved ${anchors.size} daily anchor(s) on this phone; queued to sync to Gemini."
}
