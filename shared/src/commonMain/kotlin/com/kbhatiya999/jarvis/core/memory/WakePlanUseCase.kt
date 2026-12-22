package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.NIGHT_SORT_PILE
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.PlanningCommandPort
import com.kbhatiya999.jarvis.domain.TierACommandPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 131/1.1 Wake planning rules, day mode, daily anchors, and routine slots.
 * Extracted from `WakePlanOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class WakePlanUseCase(
    private val settings: MemorySettings,
    private val tierACommands: TierACommandPort,
    private val planningCommands: PlanningCommandPort,
    private val captures: CaptureWriter,
    private val enabled: () -> Boolean,
    private val wall: () -> Boolean,
    private val isGraphReady: () -> Boolean,
    private val now: () -> Long,
    private val clock: () -> AgentClock,
    private val scope: () -> CoroutineScope,
    private val quietHours: () -> Boolean,
    private val quietRanges: () -> List<HourRange>,
    private val morningPlan: () -> Boolean,
    private val eveningLookBack: () -> Boolean,
    private val eveningHour: () -> Int,
    private val eveningMinute: () -> Int,
    private val cooldownSeconds: () -> Int,
    private val routingSnapshot: () -> RoutingSnapshot,
    private val currentWorkingSet: () -> WorkingSet?,
    private val planNextWake: () -> Unit,
    private val noteRoute: (String) -> Unit,
    private val recordCapture: (Talk, ChangeKind, String, ChangeTarget, String, Map<String, String>) -> Unit,
    private val changesReady: (ChangesReady.Ready) -> Unit,
) {
    /** The rules for speaking up unasked: the person's settings and active mode's quiet hours. */
    fun wakeRules() = WakeRules(
        enabled = settings.proactive && settings.neo4jConfigured,
        quietHours = quietHours(),
        quietRanges = quietRanges(),
        // 42/1.1 Morning check-in runs inside the morning band (06:00-12:00) via unlock signals and AlarmManager checkpoints.
        morning = morningPlan(),
        // 30/5.1 and 30/4.3 the evening wrap and the one daily notice about the Gemini backlog share the sort time (default 20:30); the wake runs for either
        eveningHour = if (eveningLookBack() || settings.changesReadyNotice) eveningHour() else null,
        eveningMinute = eveningMinute(),
        floorMs = settings.floorHours * 3_600_000L,
        minGapMs = cooldownSeconds() * 1000L,
        dailyCap = settings.dailyCap,
    )

    /** With powerful models on, a quiet night with a pile to sort: when (2:30 tonight), or null. */
    fun nightSortAt(ws: WorkingSet?): Long? {
        if (!RoutingPolicy.allowsNightSort(routingSnapshot()) || ws == null) return null
        val at = now()
        val pile = ws.unsortedRaw + ws.unsortedInbox
        val old = ws.oldestUnsortedMs?.let { at - it > 2 * 86_400_000L } ?: false
        if (pile < NIGHT_SORT_PILE && !old) return null
        val c = clock()
        var t = at + 60_000
        repeat(2 * 24 * 4) { if (c.hour(t) == 2) return t + 30 * 60_000L; t += 15 * 60_000L }
        return null
    }

    /** Small Win #9: Active Day Mode (`Office`, `WFH`, `Weekend`) for today's calendar date. */
    fun currentDayMode(): DayMode {
        val at = now()
        val today = clock().localDate(at)
        val isoDow = RoutineSchedule.Day.parse(today)?.isoDow ?: 1
        return if (settings.dayModeConfirmedFor(today)) settings.dayModeFor(today, isoDow)
        else currentWorkingSet()?.activeDayMode(at) ?: DayMode.defaultForIsoDow(isoDow)
    }

    fun isDayModeConfirmedToday(): Boolean {
        val at = now()
        return settings.dayModeConfirmedFor(clock().localDate(at)) ||
            currentWorkingSet()?.activeDayMode(at) != null
    }

    /** 65/1.2 True once morning wake time has arrived (or morning check-in already fired today). */
    fun afterMorningWake(): Boolean {
        val at = now()
        val c = clock()
        val today = c.localDate(at)
        if (settings.morningDay == today) return true
        val startOfDayMs = c.parseLocal("${today}T00:00") ?: return false
        val nowMin = ((at - startOfDayMs) / 60_000L).toInt().coerceIn(0, 1439)
        val isoDow = RoutineSchedule.Day.parse(today)?.isoDow ?: 1
        val wakeMin = effectiveAnchors().filter { it.on(isoDow) && it.kind == "wake" }.minOfOrNull { it.atMin } ?: (Morning.START_HOUR * 60)
        return nowMin >= wakeMin
    }

    suspend fun persistDirectDayMode(mode: DayMode, today: String, source: String, reason: String): Long? {
        if (!isGraphReady()) return null
        val t0 = now()
        val expiresMs = (clock().parseLocal("${today}T23:59") ?: t0) + 60_000L
        return when (
            val res = tierACommands.setDayMode(
                changeId = "tier-a:day_mode:${today}:$t0",
                modeId = mode.id,
                modeLabel = mode.label,
                dateStr = today,
                source = source,
                reason = reason,
                nowMs = t0,
                expiresMs = expiresMs,
            )
        ) {
            is CommandResult.Applied -> {
                val dt = (now() - t0).coerceAtLeast(1L)
                JarvisLog.i("TieredWall", "Tier A DayMode=${mode.id} saved in ${dt}ms (sync=${res.syncVersion}) -> :State + :PhoneChange(applied)")
                dt
            }
            is CommandResult.Queued -> {
                JarvisLog.w("TieredWall", "Tier A DayMode=${mode.id} offline; queued direct write (${res.errorMessage})")
                null
            }
            CommandResult.NotFound,
            CommandResult.Refused,
            is CommandResult.Failed,
            -> null
        }
    }

    fun setDayMode(mode: DayMode): String {
        val today = clock().localDate(now())
        settings.setDayMode(mode, today)
        planNextWake()
        scope().launch {
            val dt = persistDirectDayMode(mode, today, "review", "Day Mode switched to ${mode.label} in Review")
            if (dt != null) noteRoute("tier A day mode · ${mode.label} (${dt}ms)")
        }
        return "Day mode set to ${mode.label} (syncing directly)."
    }

    fun voiceSetDayMode(raw: String, done: ((String) -> Unit)? = null): String {
        val parsed = DayMode.parse(raw) ?: run {
            val err = "Could not understand Day Mode \"$raw\". Choose Office, WFH, or Weekend."
            done?.invoke(err)
            return err
        }
        val today = clock().localDate(now())
        settings.setDayMode(parsed, today)
        planNextWake()
        val msg = "Done: today's Day Mode is now ${parsed.label}." +
            if (parsed != DayMode.OFFICE) " Office-commute routines are suppressed for today." else ""
        if (done != null) {
            scope().launch {
                val dt = persistDirectDayMode(parsed, today, "voice", raw)
                val suffix = if (dt != null) " (saved directly in ${dt}ms)" else " (queued for direct sync)"
                noteRoute("tier A day mode · ${parsed.label}$suffix")
                done("$msg$suffix Confirm briefly aloud to the user and continue.")
            }
        }
        return msg
    }

    /** 30/2.3 Today's routine slots for the working set [ws] (empty when it is null or was read on another day): derived on the phone from the routines' schedules, never written to the graph. */
    fun todaySlots(ws: WorkingSet?): List<RoutineSchedule.Slot> {
        ws ?: return emptyList()
        val c = clock()
        val today = c.localDate(now())
        val start = c.parseLocal("${today}T00:00") ?: return emptyList()
        return RoutineSchedule.slots(ws, today, start, c::localDate, effectiveAnchors(), settings.freeFromHour, settings.sleepHours)
    }

    /** 42/2.1 Effective daily anchors: local phone edits merged over `Person.anchors` and `Basics.payload.anchors`. */
    fun effectiveAnchors(): List<Basics.Anchor> {
        val ws = currentWorkingSet()
        return Basics.mergeAnchors(settings.phoneAnchors(), ws?.anchors.orEmpty(), ws?.personAnchors.orEmpty())
    }

    /** 42/2.1 Today's resolved approximate time bands from [effectiveAnchors], `sleepHours`, and `freeFromHour`. */
    fun resolvedBands(): List<LivingDay.BandWindow> {
        val isoDow = RoutineSchedule.Day.parse(clock().localDate(now()))?.isoDow ?: 1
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
    fun savePhoneAnchors(anchors: List<Basics.Anchor>): String {
        settings.savePhoneAnchors(anchors)
        planNextWake()
        if (!enabled() || !isGraphReady()) {
            return "Saved ${anchors.size} daily anchor(s) on this phone."
        }
        val json = if (anchors.isEmpty()) "[]" else Basics.anchorsToJson(anchors)
        if (!wall()) {
            val at = now()
            scope().launch {
                planningCommands.saveAnchors(json, at)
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
        val at = now()
        val talk = Talk(at).apply {
            where = "day plan"
            proposals = listOf(proposal)
            endTurn(at, msg, "")
        }
        recordCapture(talk, ChangeKind.NOTE, "day_plan", ChangeTarget("me", "Person", "Daily anchors"), msg, mapOf("anchors" to json))
        val endedAt = now()
        scope().launch {
            val c = Inbox.of(talk, endedAt) ?: return@launch
            captures.add(c)
            changesReady(ChangesReady.of(c, Questions.mark(talk.proposals), endedAt))
        }
        return "Saved ${anchors.size} daily anchor(s) on this phone; queued to sync to Gemini."
    }
}
