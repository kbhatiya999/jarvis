package com.kbhatiya999.jarvis.living

import com.kbhatiya999.jarvis.core.memory.local.KeptWordsStore
import com.kbhatiya999.jarvis.domain.KeptWords
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.AreaHealth
import com.kbhatiya999.jarvis.core.memory.AttentionKind
import com.kbhatiya999.jarvis.core.memory.CalendarSchedule
import com.kbhatiya999.jarvis.core.memory.ChecklistLines
import com.kbhatiya999.jarvis.core.memory.Contract
import com.kbhatiya999.jarvis.core.memory.DirectKnob
import com.kbhatiya999.jarvis.core.memory.NowPicker
import com.kbhatiya999.jarvis.core.memory.ParaTree
import com.kbhatiya999.jarvis.core.memory.ReorgRequest
import com.kbhatiya999.jarvis.core.memory.Reviews
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import com.kbhatiya999.jarvis.core.memory.StalledProjects
import com.kbhatiya999.jarvis.core.memory.TieredWall
import com.kbhatiya999.jarvis.domain.HardRules
import com.kbhatiya999.jarvis.core.memory.Urgency
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.StepOrder
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.bool
import com.kbhatiya999.jarvis.core.memory.local.long
import com.kbhatiya999.jarvis.core.memory.local.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 84/6.1 Real data & direct-write bridge backing the Living UI ([LivingReads], [LivingActions]).
 * Reads from the phone's cached WorkingSet + Catalogue + local overlay and writes via Tier A
 * [com.kbhatiya999.jarvis.core.memory.TieredWall] direct writes, falling back to queue / Gemini backlog.
 */
class LivingPhoneData(private val jarvis: Jarvis) : LivingReads, LivingActions {
    private val memory get() = jarvis.memory
    private val clock get() = jarvis.agent.clock
    private val lock = Any()

    private var snoozeLoaded = false
    private val snoozedUntil = LinkedHashMap<String, Long>()
    private val doneTodayLocal = LinkedHashMap<String, Long>()
    private val checklistBodyCache = LinkedHashMap<String, String>()

    /** 86/1.3 What the calendar is made of, read once from the phone copy. Expanding it into days is pure, so it can run off the main thread. */
    internal class CalendarSources(
        val nowMs: Long,
        val today: RoutineSchedule.Day,
        val nowMin: Int,
        val appointments: kotlin.collections.List<CalendarSchedule.SourceAppointment>,
        val deadlines: kotlin.collections.List<CalendarSchedule.SourceDeadline>,
    )

    internal fun calendarSources(): CalendarSources {
        val nowMs = jarvis.platform.nowMillis()
        val todayIso = clock.localDate(nowMs)
        val todayDay = RoutineSchedule.Day.parse(todayIso) ?: RoutineSchedule.Day(2026, 1, 1)
        val startOfTodayMs = clock.parseLocal("${todayIso}T00:00") ?: (nowMs - DAY_MS)
        val nowMin = localMinuteOfDay(nowMs)

        val ws = memory.currentWorkingSet()
        val allCat = memory.livingCatalogue()
        val allCatById = allCat.associateBy { it.id }
        val cat = allCat.filter { !it.archived }
        val catById = cat.associateBy { it.id }
        val doneLocal = activeDoneTodayIds(startOfTodayMs)

        val closedApptIds = allCat
            .filter {
                "Appointment" in it.kinds &&
                    (it.archived || it.visibility == "vault" || it.status in setOf("dropped", "done", "declined", "lapsed"))
            }
            .mapTo(HashSet()) { it.id }

        val apptsById = LinkedHashMap<String, CalendarSchedule.SourceAppointment>()
        ws?.appointments.orEmpty().forEach { a ->
            val id = a.id ?: return@forEach
            val ms = a.atMs ?: return@forEach
            if (id in closedApptIds || a.visibility == "vault") return@forEach
            if (!com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.checkById(id, allCatById, nowMs, a.title).show) return@forEach
            val cEntry = catById[id]
            val doneDay = (a.doneAtMs ?: cEntry?.doneAtMs)?.let { RoutineSchedule.Day.parse(clock.localDate(it)) }
            apptsById[id] = CalendarSchedule.SourceAppointment(
                id = id,
                title = a.title,
                startsMs = ms,
                endsMs = a.endMs ?: cEntry?.endsMs,
                repeat = a.repeat ?: cEntry?.repeat,
                prepLeadMin = a.prepLeadMin ?: cEntry?.prepLeadMin,
                visibility = a.visibility,
                code = a.code ?: cEntry?.code,
                leadDays = a.leadDays ?: cEntry?.leadDays,
                countFromDone = a.countFromDone || cEntry?.countFromDone == true,
                lastDoneDay = doneDay,
                isBill = a.isBill || cEntry?.isBill == true,
                amount = a.amount ?: cEntry?.amount,
                amountOverrides = a.amountOverrides ?: cEntry?.amountOverrides,
            )
        }
        cat.forEach { e ->
            if ("Appointment" !in e.kinds || e.id in closedApptIds || e.id in apptsById) return@forEach
            if (e.visibility == "vault" || e.status !in listOf(null, "active", "waiting")) return@forEach
            if (!com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.check(e, allCatById, nowMs).show) return@forEach
            val starts = e.startsMs ?: e.dueMs ?: return@forEach
            val doneDay = e.doneAtMs?.let { RoutineSchedule.Day.parse(clock.localDate(it)) }
            apptsById[e.id] = CalendarSchedule.SourceAppointment(
                id = e.id,
                title = e.title,
                startsMs = starts,
                endsMs = e.endsMs,
                repeat = e.repeat,
                prepLeadMin = e.prepLeadMin,
                visibility = e.visibility,
                code = e.code,
                leadDays = e.leadDays,
                countFromDone = e.countFromDone,
                lastDoneDay = doneDay,
                isBill = e.isBill,
                amount = e.amount,
                amountOverrides = e.amountOverrides,
            )
        }
        memory.horizon.value.appointments.forEach { h ->
            if (h.id in closedApptIds || h.id in apptsById || h.visibility == "vault") return@forEach
            val doneDay = h.doneAtMs?.let { RoutineSchedule.Day.parse(clock.localDate(it)) }
            apptsById[h.id] = CalendarSchedule.SourceAppointment(
                id = h.id,
                title = h.title,
                startsMs = h.atMs,
                endsMs = h.endMs,
                repeat = h.repeat,
                prepLeadMin = h.prepLeadMin,
                visibility = h.visibility,
                leadDays = h.leadDays,
                countFromDone = h.countFromDone,
                lastDoneDay = doneDay,
                isBill = h.isBill,
                amount = h.amount,
                amountOverrides = h.amountOverrides,
            )
        }

        val closedWantIds = allCat
            .filter {
                ("Task" in it.kinds || "Project" in it.kinds) &&
                    (it.archived || it.visibility == "vault" || it.status in setOf("done", "dropped", "declined", "lapsed") ||
                        (it.waitingOn == "paused" && !com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.isLegacyPausedException(it, allCatById, nowMs)))
            }
            .mapTo(HashSet()) { it.id }

        val deadlinesById = LinkedHashMap<String, CalendarSchedule.SourceDeadline>()
        ws?.deadlines.orEmpty().forEach { d ->
            val due = d.dueMs ?: return@forEach
            val cEntry = catById[d.id]
            val legacyException = d.waitingOn == "paused" && cEntry != null &&
                com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.isLegacyPausedException(cEntry, allCatById, nowMs, d.title)
            if (d.id in doneLocal || d.id in closedWantIds || (d.waitingOn == "paused" && !legacyException) || d.visibility == "vault") return@forEach
            if (!com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.checkById(d.id, allCatById, nowMs, d.title).show) return@forEach
            val isTask = cEntry?.let { "Project" !in it.kinds } ?: true
            val doneDay = (d.doneAtMs ?: cEntry?.doneAtMs)?.let { RoutineSchedule.Day.parse(clock.localDate(it)) }
            deadlinesById[d.id] = CalendarSchedule.SourceDeadline(
                id = d.id,
                title = d.title,
                dueMs = due,
                hard = d.hard,
                repeat = d.repeat ?: cEntry?.repeat,
                isTask = isTask,
                visibility = d.visibility,
                code = d.code ?: cEntry?.code,
                homeId = cEntry?.let(::projectIdFor),
                homeTitle = cEntry?.home,
                leadDays = d.leadDays ?: cEntry?.leadDays,
                countFromDone = d.countFromDone || cEntry?.countFromDone == true,
                lastDoneDay = doneDay,
            )
        }
        cat.forEach { e ->
            if (e.id in doneLocal || e.id in closedWantIds || e.id in deadlinesById) return@forEach
            if (("Task" !in e.kinds && "Project" !in e.kinds) || "Appointment" in e.kinds) return@forEach
            if (e.visibility == "vault" || e.status !in listOf(null, "active", "waiting")) return@forEach
            if (!com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.check(e, allCatById, nowMs).show) return@forEach
            val due = e.dueMs ?: return@forEach
            val doneDay = e.doneAtMs?.let { RoutineSchedule.Day.parse(clock.localDate(it)) }
            deadlinesById[e.id] = CalendarSchedule.SourceDeadline(
                id = e.id,
                title = e.title,
                dueMs = due,
                hard = e.dueKind == "hard",
                repeat = e.repeat,
                isTask = "Project" !in e.kinds,
                visibility = e.visibility,
                code = e.code,
                homeId = projectIdFor(e),
                homeTitle = e.home,
                leadDays = e.leadDays,
                countFromDone = e.countFromDone,
                lastDoneDay = doneDay,
                isBill = e.isBill,
                amount = e.amount,
                amountOverrides = e.amountOverrides,
            )
        }

        return CalendarSources(nowMs, todayDay, nowMin, apptsById.values.toList(), deadlinesById.values.toList())
    }

    internal fun expandCalendar(sources: CalendarSources, day: RoutineSchedule.Day) = CalendarSchedule.expandDay(
        day = day,
        today = sources.today,
        nowMin = sources.nowMin,
        appointments = sources.appointments,
        deadlines = sources.deadlines,
        localDate = clock::localDate,
        localMinuteOfDay = ::localMinuteOfDay,
        toEpochMs = ::toEpochMs,
    )

    override fun calendarDay(dateIso: String): CalendarDaySnapshot {
        val sources = calendarSources()
        val todayDay = sources.today
        val expanded = expandCalendar(sources, RoutineSchedule.Day.parse(dateIso) ?: todayDay)

        // 86/1.9 what is already picked for today
        val focus = memory.livingCatalogue().filter { it.horizon == "today" }.mapTo(HashSet()) { it.id }

        val reviewDue = if (expanded.day == todayDay) {
            memory.reviewsVisible().firstOrNull { it.kind == Reviews.Kind.WEEK }?.let { due ->
                ReviewDueBanner(key = due.key, label = due.title, detail = due.why)
            }
        } else null

        val threshold = memory.settings.bigBillThreshold
        val bigWeeks = CalendarSchedule.bigPaymentsWeekWarnings(
            day = expanded.day,
            appointments = sources.appointments,
            localDate = clock::localDate,
            threshold = threshold,
        ).map { w ->
            BigBillWeekBanner(
                weekStartIso = w.weekStart.toString(),
                weekEndIso = w.weekEnd.toString(),
                count = w.count,
                total = w.total,
                threshold = w.threshold,
                titles = w.items.map { it.title },
            )
        }

        val existingWords = (expanded.appointments.map { it.title } + expanded.hardDeadlines.map { it.title } + expanded.dueTasks.map { it.title })
            .mapTo(HashSet()) { com.kbhatiya999.jarvis.core.memory.ReminderIdentity.words(it) }
        val existingIds = (expanded.appointments.map { it.id } + expanded.hardDeadlines.map { it.id } + expanded.dueTasks.map { it.id }).toHashSet()
        val nowMs = System.currentTimeMillis()
        val catById = memory.livingCatalogue().associateBy { it.id }
        val localReminderRows = com.kbhatiya999.jarvis.core.memory.local.LocalReminderFilter.visible(
            reminders = jarvis.agent.timedReminders.pending(),
            catById = catById,
            clock = clock,
            nowMs = nowMs,
            existingIds = existingIds,
            existingWords = existingWords,
            dayIso = expanded.day.toString(),
        )
            .map { r ->
                val min = localMinuteOfDay(r.at)
                CalendarAppointmentRow(
                    id = "local-rem:${r.id}",
                    title = r.text,
                    occurrenceStartMs = r.at,
                    occurrenceEndMs = null,
                    startMin = min,
                    endMin = null,
                    leaveMin = null,
                    repeat = null,
                    prepLeadMin = null,
                    seriesStartsMs = r.at,
                    seriesEndsMs = null,
                    occurrenceDay = expanded.day.toString(),
                )
            }

        return CalendarDaySnapshot(
            dateIso = expanded.day.toString(),
            isToday = expanded.day == todayDay,
            appointments = (expanded.appointments.map { a ->
                CalendarAppointmentRow(
                    id = a.id,
                    title = a.title,
                    occurrenceStartMs = a.occurrenceStartMs,
                    occurrenceEndMs = a.occurrenceEndMs,
                    startMin = a.startMin,
                    endMin = a.endMin,
                    leaveMin = a.leaveMin,
                    repeat = a.repeat,
                    prepLeadMin = a.prepLeadMin,
                    seriesStartsMs = a.seriesStartsMs,
                    seriesEndsMs = a.seriesEndsMs,
                    leadDays = a.leadDays,
                    countFromDone = a.countFromDone,
                    isBill = a.isBill,
                    amount = a.amount,
                    defaultAmount = a.defaultAmount,
                    hasAmountOverride = a.hasAmountOverride,
                    amountOverrides = a.amountOverrides,
                    occurrenceDay = a.occurrenceDay,
                )
            } + localReminderRows).sortedBy { it.startMin },
            hardDeadlines = expanded.hardDeadlines.map { it.toRow() },
            dueTasks = expanded.dueTasks.map { it.toRow() },
            missedHardDeadlines = expanded.missedHardDeadlines.map { it.toRow().copy(inFocus = it.id in focus) },
            gaps = expanded.gaps.map { CalendarGapRow(it.startMin, it.endMin, it.label) },
            reviewDue = reviewDue,
            status = currentSyncStatus(),
            warnings = expanded.warnings.map { w ->
                CalendarWarningRow(
                    id = w.id,
                    title = w.title,
                    dueDateIso = w.dueDay.toString(),
                    daysUntil = w.daysUntil,
                    repeat = w.repeat,
                    isAppointment = w.isAppointment,
                    isBill = w.isBill,
                    amount = w.amount,
                )
            },
            bigWeekWarnings = bigWeeks,
            bigBillThreshold = threshold,
        )
    }

    override fun todayDoneCount(): Int {
        val nowMs = jarvis.platform.nowMillis()
        val ws = memory.currentWorkingSet()
        val dayStr = clock.localDate(nowMs)
        val startOfDayMs = clock.parseLocal("${dayStr}T00:00") ?: (nowMs - DAY_MS)
        val catById = memory.livingCatalogue().filter { !it.archived }.associateBy { it.id }
        val doneLocal = activeDoneTodayIds(startOfDayMs)
        return countDoneToday(ws, startOfDayMs, catById, doneLocal)
    }

    override fun areas(): List<AreaPlaceholderRow> {
        val nowMs = jarvis.platform.nowMillis()
        val cat = memory.livingCatalogue().filter { !it.archived && it.visibility != "vault" }
        val projects = cat.filter { "Project" in it.kinds && it.status in listOf(null, "active", "waiting") }
        return cat
            .filter { "Area" in it.kinds }
            .sortedBy { it.title.lowercase() }
            .map { area ->
                AreaPlaceholderRow(
                    id = area.id,
                    title = area.title,
                    projectCount = projects.count { it.servesId == area.id || it.homeId == area.id },
                    reviewedAgo = area.reviewedMs?.let { ageWords(nowMs - it) },
                )
            }
    }

    override fun areaStatuses(): List<AreaRow> {
        val nowMs = jarvis.platform.nowMillis()
        val todayIso = clock.localDate(nowMs)
        val startOfTodayMs = clock.parseLocal("${todayIso}T00:00") ?: (nowMs - DAY_MS)
        val ws = memory.currentWorkingSet()
        val cat = memory.livingCatalogue()
        val localActivity = buildLocalActivityMap(startOfTodayMs)
        return AreaHealth.evaluateStatuses(cat, ws, nowMs, startOfTodayMs, localActivity).map { s ->
            AreaRow(
                id = s.id,
                title = s.title,
                tone = s.tone,
                reason = s.reason,
                projectCount = s.projectCount,
                nextActionCount = s.nextActionCount,
                quietOk = s.quietOk,
                standard = s.standard,
            )
        }
    }

    override fun areaDetail(id: String): AreaDetail? {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return null
        val area = areaStatuses().firstOrNull { it.id == cleanId } ?: return null
        val nowMs = jarvis.platform.nowMillis()
        val snoozed = activeSnoozeIds(nowMs)
        val cat = memory.livingCatalogue().filter { !it.archived && it.visibility != "vault" }
        val areaProjects = cat.filter { "Project" in it.kinds && (it.servesId == cleanId || it.homeId == cleanId) }
        val projectIds = areaProjects.mapTo(HashSet()) { it.id }
        val openChildIds = StalledProjects.openChildProjectIds(cat, nowMs)
        val datedIds = StalledProjects.upcomingAppointmentProjectIds(cat, nowMs)
        val openProjects = areaProjects
            .filter { it.status in listOf(null, "active", "waiting") && it.waitingOn != "paused" }
            .sortedWith(compareByDescending<CatalogueEntry> { it.criticality }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
            .map { p ->
                val open = p.nextActions ?: p.openTasks ?: 0
                val stalled = StalledProjects.isStalled(p, openChildIds, datedIds)
                val trailing = when {
                    stalled -> "No next step · ${HardRules.STALLED_REASON}"
                    open > 0 -> "$open open"
                    else -> null
                }
                ListRow(
                    id = p.id,
                    title = p.title,
                    detail = p.outcome?.take(60),
                    trailing = trailing,
                    opensProject = true,
                )
            }
        val nextActions = activeNextActionEntries(cat, snoozed, nowMs)
            .filter { it.homeId == cleanId || it.homeId in projectIds }
            .map { e ->
                val ctx = e.fit?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: "anywhere"
                ListRow(
                    id = e.id,
                    title = e.title,
                    detail = listOfNotNull(e.home?.takeIf { e.homeId != cleanId }, ctx).joinToString(" · ").ifBlank { null },
                    trailing = e.dueMs?.let { shortWhen(it, nowMs) },
                    opensProject = false,
                )
            }
        val waiting = cat
            .filter { it.status == "waiting" && it.waitingOn != "paused" && (it.homeId == cleanId || it.homeId in projectIds) }
            .map { e -> ListRow(id = e.id, title = e.title, detail = e.waitingOn?.takeIf { it.isNotBlank() }?.let { "Waiting on $it" }) }
        return AreaDetail(area = area, projects = openProjects, nextActions = nextActions, waiting = waiting)
    }

    override fun resources(): List<ResourceRow> {
        val cat = memory.livingCatalogue().filter { !it.archived && it.visibility != "vault" }
        return cat
            .filter { "Resource" in it.kinds && it.status !in setOf("done", "dropped", "archived") }
            .sortedBy { it.title.lowercase() }
            .map { res ->
                val notes = cat
                    .filter { it.homeId == res.id && "Checklist" !in it.kinds }
                    .sortedBy { it.title.lowercase() }
                    .map { n ->
                        ListRow(
                            id = n.id,
                            title = n.title,
                            detail = (n.body ?: n.originQuote)?.lineSequence()?.firstOrNull()?.take(80),
                            trailing = ParaTree.kindOf(n),
                            actionable = false,
                            body = n.body,
                        )
                    }
                ResourceRow(
                    id = res.id,
                    title = res.title,
                    topic = res.home,
                    notes = notes,
                )
            }
    }

    override fun archiveItems(): List<ListRow> = memory.livingCatalogue()
        .filter { it.archived && it.visibility != "vault" && "Person" !in it.kinds }
        .sortedByDescending { it.updatedMs }
        .map { a ->
            ListRow(
                id = a.id,
                title = a.title,
                detail = a.home,
                trailing = ParaTree.kindOf(a),
                actionable = false,
                body = a.body,
                archived = true,
            )
        }

    override fun listsAttention(): ListsAttention {
        val qv = memory.queueView()
        return ListsAttention(
            signedOut = memory.isMemorySignedOut(),
            failedWrites = qv.failedWrites,
            needsAsking = qv.needsAskingCount,
            skillWarning = qv.skillWarning,
            authIssues = qv.authIssues.map { it.line },
            skillAdded = memory.settings.skillAdded,
        )
    }

    // 92/3.24 single source for In-Tray count across InTrayPane, TopBar, Arc Clarify badge, Coach and ReviewStepper
    override fun inboxCount(): Int =
        (LivingV2.reads as? V2Phone)?.trayItems()?.size
            ?: inboxRows(memory.currentWorkingSet()).count { !it.id.startsWith("inbox:") }

    // 92/3.24 single source for the Stage 1 ("Get Clear") summary shown on Coach and Review lists
    private fun clearSummary(nowMs: Long): String {
        val trayCount = inboxCount()
        val overdueCount = calendarDay(clock.localDate(nowMs)).missedHardDeadlines.size
        val staleCount = memory.staleClarifyItems().size
        return if (trayCount == 0 && overdueCount == 0 && staleCount == 0) {
            "Nothing to sort"
        } else {
            listOfNotNull(
                "$trayCount to sort",
                "some still open".takeIf { overdueCount > 0 },
                "$staleCount stale".takeIf { staleCount > 0 },
            ).joinToString(" · ")
        }
    }

    override fun projectsList(): List<ListRow> {
        val nowMs = jarvis.platform.nowMillis()
        val cat = memory.livingCatalogue().filter { !it.archived && it.visibility != "vault" }
        val openChildIds = StalledProjects.openChildProjectIds(cat, nowMs)
        val datedIds = StalledProjects.upcomingAppointmentProjectIds(cat, nowMs)
        return cat
            .filter { "Project" in it.kinds && it.status in listOf(null, "active", "waiting") && it.waitingOn != "paused" }
            .sortedWith(compareByDescending<CatalogueEntry> { it.criticality }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
            .map { p ->
                val open = p.nextActions ?: p.openTasks ?: 0
                val stalled = StalledProjects.isStalled(p, openChildIds, datedIds)
                val trailing = when {
                    stalled -> "No next step · ${HardRules.STALLED_REASON}"
                    p.dueMs != null -> if (open > 0) "$open open · ${shortWhen(p.dueMs!!, nowMs)}" else shortWhen(p.dueMs!!, nowMs)
                    open > 0 -> "$open open"
                    else -> null
                }
                ListRow(
                    id = p.id,
                    title = p.title,
                    detail = listOfNotNull(p.home, p.outcome?.take(60)).joinToString(" · ").ifBlank { null },
                    trailing = trailing,
                    opensProject = true,
                )
            }
    }

    override fun somedayItems(): List<ListRow> {
        val cat = memory.livingCatalogue().filter { !it.archived && it.visibility != "vault" }
        return cat
            .filter {
                it.horizon == "future" &&
                    "Area" !in it.kinds &&
                    "Checklist" !in it.kinds &&
                    it.status in listOf(null, "active", "waiting") &&
                    it.waitingOn != "paused"
            }
            .sortedBy { it.title.lowercase() }
            .map { f ->
                ListRow(
                    id = f.id,
                    title = f.title,
                    detail = f.home,
                    trailing = if ("Project" in f.kinds) "Project" else null,
                    opensProject = "Project" in f.kinds,
                )
            }
    }

    override fun checklists(): List<ChecklistRow> {
        val cat = memory.livingCatalogue().filter { !it.archived && it.visibility != "vault" }
        return cat
            .filter { "Checklist" in it.kinds && it.status !in listOf("done", "dropped", "archived") }
            .sortedBy { it.title.lowercase() }
            .map { c ->
                ChecklistRow(
                    id = c.id,
                    title = c.title,
                    home = c.home,
                    body = resolvedChecklistBody(c),
                )
            }
    }

    override suspend fun fetchChecklistBodies(ids: List<String>): Map<String, String> {
        val cleanIds = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanIds.isEmpty()) return emptyMap()
        val fetched = memory.livingFetchChecklistBodies(cleanIds)
        val out = LinkedHashMap<String, String>()
        synchronized(lock) {
            for (id in cleanIds) {
                val pending = pendingChecklistBody(id)
                val body = pending ?: fetched[id]?.also { checklistBodyCache[id] = it } ?: checklistBodyCache[id]
                if (body != null) out[id] = body
            }
        }
        return out
    }

    override fun hub(): List<HubRow> {
        val nowMs = jarvis.platform.nowMillis()
        val ws = memory.currentWorkingSet()
        val cat = memory.livingCatalogue().filter { !it.archived }
        val snoozed = activeSnoozeIds(nowMs)

        val inboxCount = inboxCount()

        val activeTasks = activeNextActionEntries(cat, snoozed, nowMs)
        val deskCount = activeTasks.count { it.fit == "desk" }
        val homeCount = activeTasks.count { it.fit == "home" }
        val callsCount = activeTasks.count { it.fit == "calls" }
        val errandsCount = activeTasks.count { it.fit == "errands" }
        val contextSummary = listOfNotNull(
            deskCount.takeIf { it > 0 }?.let { "$it desk" },
            homeCount.takeIf { it > 0 }?.let { "$it home" },
            callsCount.takeIf { it > 0 }?.let { "$it calls" },
            errandsCount.takeIf { it > 0 }?.let { "$it errands" },
        ).joinToString(" · ").ifBlank { if (activeTasks.isEmpty()) "All clear" else "${activeTasks.size} anywhere" }

        val datedCount = datedCalendarItems(cat, ws).size

        val waitingCount = waitingItems(ws, cat).size

        val projects = cat.filter { "Project" in it.kinds && it.status in listOf(null, "active", "waiting") }
        val areas = cat.filter { "Area" in it.kinds }

        val clearDetail = clearSummary(nowMs)
        val reviewAttention = memory.readinessItems().size + memory.decideCards().size

        val nextDetail = when {
            activeTasks.isEmpty() -> "Nothing waiting"
            else -> contextSummary
        }
        val calDetail = if (datedCount == 0) "No dates" else "$datedCount dated"

        // 92/3.24 Reference omitted from normal hub navigation; In-Tray and overdue counts use one source each
        return listOf(
            HubRow(ListKind.INBOX, inboxCount, if (inboxCount == 0) "Clear" else "$inboxCount to sort"),
            HubRow(ListKind.NEXT_ACTIONS, activeTasks.size, nextDetail),
            HubRow(ListKind.CALENDAR, datedCount, calDetail),
            HubRow(ListKind.WAITING, waitingCount, if (waitingCount == 0) "Nothing waiting" else "$waitingCount waiting"),
            HubRow(ListKind.HORIZONS, projects.size, "${projects.size} projects · ${areas.size} areas"),
            HubRow(
                ListKind.REVIEW,
                reviewAttention.takeIf { it > 0 },
                clearDetail,
            ),
        )
    }

    override fun list(kind: ListKind): ListPage {
        val nowMs = jarvis.platform.nowMillis()
        val ws = memory.currentWorkingSet()
        val allCat = memory.livingCatalogue()
        val cat = allCat.filter { !it.archived }
        val snoozed = activeSnoozeIds(nowMs)
        val dayStr = clock.localDate(nowMs)

        return when (kind) {
            ListKind.INBOX -> {
                val rows = inboxRows(ws)
                val fallbackRaw = (ws?.unsortedRaw ?: 0) + (ws?.unsortedInbox ?: 0)
                val finalRows = if (rows.isEmpty() && fallbackRaw > 0) {
                    listOf(
                        ListRow(
                            id = "inbox:summary",
                            title = "$fallbackRaw unsorted item(s) in Neo4j",
                            detail = "Open Gemini to sort raw captures",
                            actionable = false,
                            trailing = null,
                        ),
                    )
                } else rows
                ListPage(
                    kind = ListKind.INBOX,
                    sections = if (finalRows.isEmpty()) emptyList() else listOf(ListSection(null, finalRows)),
                    empty = "Nothing waiting in your inbox.",
                )
            }

            ListKind.NEXT_ACTIONS -> {
                val tasks = activeNextActionEntries(cat, snoozed, nowMs)
                fun fitOf(e: CatalogueEntry): String = when (e.fit?.trim()?.lowercase()) {
                    "desk" -> "desk"
                    "home" -> "home"
                    "calls" -> "calls"
                    "errands" -> "errands"
                    else -> "anywhere"
                }
                val groups = listOf(
                    "desk" to tasks.filter { fitOf(it) == "desk" },
                    "home" to tasks.filter { fitOf(it) == "home" },
                    "calls" to tasks.filter { fitOf(it) == "calls" },
                    "errands" to tasks.filter { fitOf(it) == "errands" },
                    "anywhere" to tasks.filter { fitOf(it) == "anywhere" },
                ).mapNotNull { (title, entries) ->
                    if (entries.isEmpty()) null
                    else ListSection(
                        title = title,
                        rows = entries.map { e ->
                            ListRow(
                                id = e.id,
                                title = e.title,
                                detail = listOfNotNull(e.home, e.horizon).joinToString(" · ").ifBlank { null },
                                trailing = e.dueMs?.let { shortWhen(it, nowMs) },
                                opensProject = false,
                            )
                        },
                    )
                }
                ListPage(
                    kind = ListKind.NEXT_ACTIONS,
                    sections = groups,
                    empty = "No active next actions right now.",
                )
            }

            ListKind.CALENDAR -> {
                val datedRows = datedCalendarItems(cat, ws).map { item ->
                    ListRow(
                        id = item.id,
                        title = item.title,
                        detail = item.detail,
                        trailing = shortWhen(item.atMs, nowMs),
                        opensProject = item.isProject,
                    )
                }
                val sections = if (datedRows.isEmpty()) emptyList() else listOf(ListSection("Appointments & dates", datedRows))
                ListPage(
                    kind = ListKind.CALENDAR,
                    sections = sections,
                    empty = "Nothing scheduled on your calendar.",
                )
            }

            ListKind.WAITING -> {
                val rows = waitingItems(ws, cat).map { w ->
                    val onText = w.on.ifBlank { "Someone" }
                    val ageText = w.sinceMs?.let { ageWords(nowMs - it) }
                    val detail = listOfNotNull("Waiting on $onText", ageText).joinToString(" · ")
                    ListRow(
                        id = w.id,
                        title = w.title,
                        detail = detail,
                        trailing = w.wakeMs?.let { shortWhen(it, nowMs) } ?: ageText,
                        opensProject = w.isProject,
                    )
                }
                ListPage(
                    kind = ListKind.WAITING,
                    sections = if (rows.isEmpty()) emptyList() else listOf(ListSection(null, rows)),
                    empty = "Nothing you are waiting on.",
                )
            }

            ListKind.HORIZONS -> {
                val projects = cat
                    .filter { "Project" in it.kinds && it.status in listOf(null, "active", "waiting") }
                    .sortedWith(compareByDescending<CatalogueEntry> { it.criticality }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
                    .map { p ->
                        val open = p.openTasks ?: 0
                        ListRow(
                            id = p.id,
                            title = p.title,
                            detail = listOfNotNull(p.home, p.outcome?.take(60)).joinToString(" · ").ifBlank { null },
                            trailing = "$open open",
                            opensProject = true,
                        )
                    }
                val areas = cat
                    .filter { "Area" in it.kinds }
                    .sortedBy { it.title.lowercase() }
                    .map { a ->
                        ListRow(
                            id = a.id,
                            title = a.title,
                            detail = a.standard?.take(80),
                            trailing = a.reviewedMs?.let { ageWords(nowMs - it) },
                            opensProject = false,
                        )
                    }
                val future = cat
                    .filter {
                        it.horizon in listOf("future", "month") &&
                            "Project" !in it.kinds &&
                            "Area" !in it.kinds &&
                            it.status in listOf(null, "active", "waiting")
                    }
                    .sortedBy { it.title.lowercase() }
                    .map { f ->
                        ListRow(
                            id = f.id,
                            title = f.title,
                            detail = f.home,
                            trailing = f.horizon?.replaceFirstChar { it.uppercase() },
                            opensProject = false,
                        )
                    }
                val sections = buildList {
                    if (projects.isNotEmpty()) add(ListSection("Projects", projects))
                    if (areas.isNotEmpty()) add(ListSection("Areas", areas))
                    if (future.isNotEmpty()) add(ListSection("Maybe later", future))
                }
                ListPage(
                    kind = ListKind.HORIZONS,
                    sections = sections,
                    empty = "No projects, areas, or future items synced.",
                )
            }

            ListKind.REVIEW -> {
                val stages = memory.weeklyReviewStages().stages.mapIndexed { idx, s ->
                    ListRow(
                        id = "review:stage:$idx",
                        title = s.title,
                        detail = if (idx == 0) clearSummary(nowMs) else s.summary,
                        trailing = null,
                    )
                }
                val readiness = memory.readinessItems().take(12).map { r ->
                    val kindTag = when (r.kind) {
                        AttentionKind.NUANCE_FOLLOWUP -> "Sort"
                        AttentionKind.ESSENTIAL_UNSET -> "Essential unset"
                        AttentionKind.WINDOW_BROKEN -> "Broken window"
                        AttentionKind.WINDOW_MISSING -> "No window"
                        AttentionKind.ALIGNMENT_DRIFT -> "Off track"
                        AttentionKind.FORMING_STALLED -> "Forming"
                        AttentionKind.HARD_DEADLINE_SLIPPING -> if (r.rescue) "Rescue" else "Slipping"
                        AttentionKind.POST_EVENT -> if (r.rescue) "Rescue" else "Follow-up"
                        AttentionKind.TRANSITION -> "Transition"
                    }
                    ListRow(
                        id = r.itemId,
                        title = r.title.ifBlank { r.itemId },
                        detail = r.openingLine.takeIf { it.isNotBlank() },
                        trailing = kindTag,
                    )
                }
                val stalled = memory.stalledProjects().take(8).map { p ->
                    ListRow(
                        id = p.id,
                        title = p.title,
                        detail = listOfNotNull(p.home, "No next step").joinToString(" · "),
                        trailing = "No next step",
                        opensProject = true,
                    )
                }
                val sections = buildList {
                    if (stages.isNotEmpty()) add(ListSection("Weekly review stages", stages))
                    if (readiness.isNotEmpty()) add(ListSection("Needs clarifying", readiness))
                    if (stalled.isNotEmpty()) add(ListSection("No next step", stalled))
                }
                ListPage(
                    kind = ListKind.REVIEW,
                    sections = sections,
                    empty = "Weekly review is clear right now.",
                )
            }

            ListKind.REFERENCE -> {
                val refs = referenceEntries(cat).map { e ->
                    ListRow(
                        id = e.id,
                        title = e.title,
                        detail = listOfNotNull(e.home, (e.body ?: e.originQuote)?.lineSequence()?.firstOrNull()?.take(60)).joinToString(" · ").ifBlank { null },
                        trailing = ParaTree.kindOf(e),
                        actionable = false,
                        body = e.body,
                    )
                }
                val journals = memory.journalEntries.value.take(15).map { j ->
                    ListRow(
                        id = j.id,
                        title = j.text.lines().firstOrNull().orEmpty().take(90),
                        detail = j.mood.joinToString(", ").ifBlank { null },
                        trailing = clock.localDate(j.atMs),
                        actionable = false,
                        body = j.text,
                    )
                }
                val archived = allCat.filter { it.archived }.sortedByDescending { it.updatedMs }.take(20).map { a ->
                    ListRow(
                        actionable = false,
                        id = a.id,
                        title = a.title,
                        detail = a.home,
                        trailing = "Archived",
                    )
                }
                val sections = buildList {
                    if (refs.isNotEmpty()) add(ListSection("Notes & resources", refs))
                    if (journals.isNotEmpty()) add(ListSection("Journal", journals))
                    if (archived.isNotEmpty()) add(ListSection("Archive", archived))
                }
                ListPage(
                    kind = ListKind.REFERENCE,
                    sections = sections,
                    empty = "No reference notes stored locally yet.",
                )
            }
        }
    }

    override fun project(id: String): ProjectDetail? {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return null
        val ws = memory.currentWorkingSet()
        val allCat = memory.livingCatalogue()
        val catById = allCat.associateBy { it.id }
        val entry = catById[cleanId]
        val detail = if (entry == null) memory.itemDetail(cleanId) else null
        val title = entry?.title ?: detail?.title ?: return null
        val outcome = entry?.outcome ?: detail?.outcome
        val area = entry?.servesId?.let { catById[it]?.title } ?: entry?.home ?: detail?.homeTitle
        val dueMs = entry?.dueMs ?: detail?.dueMs

        val children = StepOrder.sort(allCat.filter {
                it.homeId == cleanId &&
                    !it.archived &&
                    ("Task" in it.kinds || "Routine" in it.kinds) &&
                    it.status != "dropped"
            })

        var pickedNext = false
        val steps = if (children.isNotEmpty()) {
            children.map { child ->
                val isDone = child.status == "done"
                val isNext = !pickedNext && !isDone && child.status != "waiting"
                if (isNext) pickedNext = true
                StepRow(
                    id = child.id,
                    title = child.title,
                    done = isDone,
                    next = isNext,
                )
            }
        } else {
            detail?.childTasks.orEmpty().map { child ->
                val isDone = child.status == "done"
                val isNext = !pickedNext && !isDone && child.status != "waiting"
                if (isNext) pickedNext = true
                StepRow(
                    id = child.id,
                    title = child.title,
                    done = isDone,
                    next = isNext,
                )
            }
        }

        val childIds = children.map { it.id }.toSet()
        val hurdleSeen = HashSet<String>()
        val hurdles = buildList {
            ws?.hurdles.orEmpty()
                .filter { it.matches(cleanId, title) || (it.wantId != null && it.wantId in childIds) }
                .forEach { h ->
                    val key = h.title.lowercase()
                    if (hurdleSeen.add(key)) {
                        add(HurdleRow(id = h.id ?: "h:$key", title = h.title, ifThen = h.ways.firstOrNull()))
                    }
                }
            (entry?.blockedBy.orEmpty() + detail?.hurdles.orEmpty()).forEach { b ->
                val key = b.lowercase()
                if (hurdleSeen.add(key)) {
                    add(HurdleRow(id = "h:$key", title = b, ifThen = null))
                }
            }
        }

        val waitSeen = HashSet<String>()
        val wfById = ws?.waitingFor.orEmpty().associateBy { it.id }
        val waitingRows = buildList {
            children.filter { it.status == "waiting" && it.waitingOn != "paused" }.forEach { child ->
                if (waitSeen.add(child.id)) {
                    val wf = wfById[child.id]
                    val on = (wf?.person ?: wf?.waitingOn ?: child.waitingOn).orEmpty().ifBlank { "Someone" }
                    add(WaitingRow(id = child.id, title = child.title, on = on, sinceMs = child.waitingSinceMs ?: wf?.sinceMs))
                }
            }
            if (entry?.status == "waiting" && entry.waitingOn != "paused" && waitSeen.add(cleanId)) {
                val wf = wfById[cleanId]
                val on = (wf?.person ?: wf?.waitingOn ?: entry.waitingOn).orEmpty().ifBlank { "Someone" }
                add(WaitingRow(id = cleanId, title = title, on = on, sinceMs = entry.waitingSinceMs ?: wf?.sinceMs))
            }
        }

        return ProjectDetail(
            id = cleanId,
            title = title,
            outcome = outcome,
            area = area,
            dueMs = dueMs,
            steps = steps,
            hurdles = hurdles,
            waiting = waitingRows,
        )
    }

    override fun search(query: String): List<ListRow> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val nowMs = jarvis.platform.nowMillis()
        // T58: "what did I say about X?" returns the single best remark with its date (or empty -> "Nothing found").
        com.kbhatiya999.jarvis.core.memory.local.LocalSearch.recallQuery(q)?.let { topic ->
            val hit = memory.recallRemark(topic, privateAllowed = true, includeVault = false) ?: return emptyList()
            val d = hit.doc
            return listOf(
                ListRow(
                    id = d.id ?: "remark:${d.text.hashCode()}",
                    title = d.text.replace('\n', ' ').take(160),
                    detail = buildList {
                        if (d.time > 0L) add(shortWhen(d.time, nowMs))
                        if (d.previousTime > 0L) add("changed from ${shortWhen(d.previousTime, nowMs)}")
                    }.joinToString(" · ").ifBlank { null },
                    trailing = "Remark",
                    opensProject = false,
                    actionable = false,
                    body = d.text,
                    matchedWords = hit.matchedWords,
                    archived = false,
                    isRemark = true,
                    superseded = d.superseded,
                ),
            )
        }
        // T29: "What's pending?" returns the three things that will hurt if missed (or the rest); no counts.
        val isPending = com.kbhatiya999.jarvis.domain.PendingFinder.isPendingQuery(q)
        val isRest = !isPending && com.kbhatiya999.jarvis.domain.PendingFinder.isRestQuery(q)
        if (isPending || isRest) {
            val result = memory.pendingResult()
            val items = if (isRest) result.rest else result.top
            val catById = memory.livingCatalogue().associateBy { it.id }
            return items.map { item ->
                val entry = catById[item.id]
                ListRow(
                    id = item.id,
                    title = com.kbhatiya999.jarvis.domain.PendingFinder.cleanTitle(item.title),
                    detail = item.dueMs?.let { ms -> shortWhen(ms, nowMs) },
                    trailing = entry?.let { ParaTree.kindOf(it) } ?: "Task",
                    opensProject = entry?.let { "Project" in it.kinds } ?: false,
                    actionable = entry?.archived != true,
                    body = entry?.body,
                    matchedWords = emptyList(),
                    archived = entry?.archived == true,
                )
            }
        }
        val catById = memory.livingCatalogue().associateBy { it.id }
        val seen = HashSet<String>()
        // 92/3.31 fetch 50 so many archived hits cannot crowd out active ones before keeping top 25
        return memory.searchHere(q, privateAllowed = true, limit = 50).mapNotNull { hit ->
            val doc = hit.doc
            val id = doc.id ?: "hit:${doc.kind}:${doc.title.hashCode()}"
            if (!seen.add(id)) return@mapNotNull null
            val isRemark = doc.kind == com.kbhatiya999.jarvis.core.memory.local.LocalSearch.KIND_REMARK
            val entry = if (isRemark) null else doc.id?.let { catById[it] }
            val opensProject = entry?.let { "Project" in it.kinds } ?: false
            val trailing = when {
                isRemark && doc.superseded -> "Superseded"
                isRemark -> "Remark"
                entry != null -> ParaTree.kindOf(entry)
                else -> doc.kind.replaceFirstChar { it.uppercase() }
            }
            val title = if (isRemark) doc.text.replace('\n', ' ').take(160) else doc.title
            val detail = when {
                isRemark -> buildList {
                    if (doc.time > 0L) add(shortWhen(doc.time, nowMs))
                    if (doc.previousTime > 0L) add("changed from ${shortWhen(doc.previousTime, nowMs)}")
                }.joinToString(" · ").ifBlank { null }
                entry != null -> listOfNotNull(entry.home, entry.dueMs?.let { ms -> shortWhen(ms, nowMs) }).joinToString(" · ").ifBlank { null }
                else -> doc.text.takeIf { it.isNotBlank() && it != doc.title }?.take(80)
            }
            val isArchived = entry?.archived == true
            val row = ListRow(
                id = id,
                title = title,
                detail = detail,
                trailing = trailing,
                opensProject = opensProject,
                actionable = !isArchived && entry?.kinds?.any { it == "Task" || it == "Routine" || it == "Appointment" } == true,
                body = if (isRemark) doc.text else entry?.body,
                matchedWords = hit.matchedWords,
                archived = isArchived,
                isRemark = isRemark,
                superseded = isRemark && doc.superseded,
            )
            val rank = entry?.let { com.kbhatiya999.jarvis.core.memory.local.LocalSearch.paraRank(it) } ?: doc.rank
            rank to row
        }.sortedBy { it.first }.map { it.second }.take(25)
    }

    // ---- LivingActions ----

    override fun done(id: String): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.SAVED_WILL_SYNC
        val nowMs = jarvis.platform.nowMillis()
        clearSnooze(cleanId)
        markDoneTodayLocal(cleanId, nowMs)

        val ws = memory.currentWorkingSet()
        val entry = memory.livingCatalogue().firstOrNull { it.id == cleanId }
        val isRoutine = (entry != null && "Routine" in entry.kinds) ||
            ws?.routines.orEmpty().any { it.id == cleanId } ||
            ws?.ruleRoutines.orEmpty().any { it.id == cleanId }

        if (isRoutine) {
            memory.livingDoneFallback(cleanId)
            return if (memory.livingCanWriteDirect() && !memory.wall) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
        }

        val wsAppt = ws?.appointments.orEmpty().firstOrNull { it.id == cleanId }
        val wsDeadline = ws?.deadlines.orEmpty().firstOrNull { it.id == cleanId }
        val hAppt = memory.horizon.value.appointments.firstOrNull { it.id == cleanId }
        val repeat = CalendarSchedule.normalizeRepeat(wsAppt?.repeat ?: wsDeadline?.repeat ?: entry?.repeat ?: hAppt?.repeat)
        val countFromDone = (wsAppt?.countFromDone == true) ||
            (wsDeadline?.countFromDone == true) ||
            (entry?.countFromDone == true) ||
            (hAppt?.countFromDone == true)
        val isAppointment = (entry != null && "Appointment" in entry.kinds) || wsAppt != null || hAppt != null
        if (repeat != null && countFromDone) {
            val canOnline = memory.livingCanWriteDirect()
            val spec = DirectKnob.Spec(markDoneAt = true, summary = "done (counts from today)")
            val directApplied = memory.livingApplyDirect(cleanId, spec, op = null, markDone = true, cancelTimer = false)
            if (isAppointment) com.kbhatiya999.jarvis.appointmentsChanged()
            if (!directApplied) {
                memory.livingDoneFallback(cleanId)
                return Outcome.SAVED_WILL_SYNC
            }
            return if (canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
        }

        val canOnline = memory.livingCanWriteDirect()
        val spec = DirectKnob.Spec(status = "done", clearWindowEnd = true, summary = "done")
        val directApplied = memory.livingApplyDirect(cleanId, spec, op = null, markDone = true, cancelTimer = true)
        if (!directApplied) {
            memory.livingDoneFallback(cleanId)
            return Outcome.SAVED_WILL_SYNC
        }
        return if (canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun move(id: String, horizon: String): Outcome {
        val cleanId = id.trim()
        val h = horizon.trim().lowercase()
        if (cleanId.isEmpty() || h !in HORIZONS_SET) return Outcome.SAVED_WILL_SYNC
        clearSnooze(cleanId)
        val canOnline = memory.livingCanWriteDirect()
        val spec = DirectKnob.Spec(newHorizon = h, clearWindowEnd = (h == "future"), summary = "horizon -> $h")
        val direct = memory.livingApplyDirect(
            id = cleanId,
            spec = spec,
            op = ReorgRequest.Op.SET_HORIZON,
            opTo = h,
            cancelTimer = (h == "future"),
        )
        if (!direct) {
            memory.livingMoveFallback(cleanId, h)
            return Outcome.SAVED_WILL_SYNC
        }
        return if (canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun waiting(id: String, waitingOn: String?, wakeMs: Long?): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.SAVED_WILL_SYNC
        clearSnooze(cleanId)
        val canOnline = memory.livingCanWriteDirect()
        val who = waitingOn?.trim()?.takeIf { it.isNotEmpty() }
            ?: memory.livingCatalogue().firstOrNull { it.id == cleanId }?.waitingOn
                ?.takeIf { it.isNotBlank() && it != "paused" }
        val spec = DirectKnob.Spec(
            status = "waiting",
            waitingOn = who,
            nextNudgeAtMs = wakeMs,
            clearWindowEnd = true,
            summary = if (who != null) "waiting on $who" else "waiting",
        )
        val direct = memory.livingApplyDirect(
            id = cleanId,
            spec = spec,
            op = ReorgRequest.Op.WAIT_FOR,
            opTo = who.orEmpty(),
            untilMs = wakeMs,
            cancelTimer = wakeMs == null,
        )
        if (!direct) {
            memory.livingWaitingFallback(cleanId, who ?: "someone", wakeMs)
            return Outcome.SAVED_WILL_SYNC
        }
        return if (direct && canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun snooze(id: String, minutes: Int): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.SAVED_WILL_SYNC
        val nowMs = jarvis.platform.nowMillis()
        val mins = minutes.coerceAtLeast(1)
        val untilMs = nowMs + mins * 60_000L
        setSnoozedUntil(cleanId, untilMs)

        val canOnline = memory.livingCanWriteDirect()
        val spec = DirectKnob.Spec(nextNudgeAtMs = untilMs, summary = "snooze ${mins}m")
        val direct = memory.livingApplyDirect(
            id = cleanId,
            spec = spec,
            op = ReorgRequest.Op.MOVE_STEP,
            opTo = untilMs.toString(),
            untilMs = untilMs,
        )
        return if (direct && canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun pickDate(id: String, dayMs: Long): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.SAVED_WILL_SYNC
        clearSnooze(cleanId)
        val nowMs = jarvis.platform.nowMillis()
        val canOnline = memory.livingCanWriteDirect()
        val dueDate = clock.localDate(dayMs)
        val todayStr = clock.localDate(nowMs)
        val nextNudge = if (dueDate > todayStr) {
            val nineAm = clock.parseLocal("${dueDate}T09:00")
            if (nineAm != null && dayMs >= nineAm) nineAm else nineAm ?: dayMs
        } else null
        val horizon = if (dueDate > todayStr) {
            if (dayMs - nowMs <= 7 * DAY_MS) "week" else "month"
        } else "today"
        val spec = DirectKnob.Spec(
            dueAtMs = dayMs,
            nextNudgeAtMs = nextNudge,
            clearWindowEnd = dueDate > todayStr,
            newHorizon = horizon,
            summary = "due ${clock.describe(dayMs)}",
        )
        val direct = memory.livingApplyDirect(
            id = cleanId,
            spec = spec,
            op = ReorgRequest.Op.MOVE_DATE,
            opTo = dayMs.toString(),
        )
        return if (direct && canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun drop(id: String): Outcome {
        val cleanId = id.trim()
        if (cleanId.isNotEmpty()) {
            clearSnooze(cleanId)
            memory.livingDrop(cleanId)
        }
        return Outcome.QUEUED_FOR_GEMINI
    }

    override fun forgetRemark(id: String): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.NOT_SAVED
        memory.forgetRemark(cleanId)
        return Outcome.APPLIED
    }

    override fun eraseRemark(id: String): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.NOT_SAVED
        memory.eraseRemark(cleanId)
        return Outcome.APPLIED
    }

    override fun capture(text: String, bypassHeavy: Boolean): Outcome {
        if (!memory.enabled) return Outcome.NOT_SAVED // 144/5.2 the words are dropped with memory off: never claim they were kept
        val wroteDirect = memory.livingCapture(text, bypassHeavy = bypassHeavy)
        return if (wroteDirect) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun makeSmaller(id: String, title: String): Outcome {
        val cleanTitle = title.trim().ifEmpty { id.trim() }
        val text = "Make a smaller first step for \"$cleanTitle\" (id ${id.trim()})"
        val wroteDirect = memory.livingCapture(text)
        return if (wroteDirect) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun swapForToday(id: String): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.APPLIED
        val nowMs = jarvis.platform.nowMillis()
        val tomorrow = clock.localDate(nowMs + DAY_MS)
        val untilMs = clock.parseLocal("${tomorrow}T00:00") ?: (nowMs + 12 * 3_600_000L)
        setSnoozedUntil(cleanId, untilMs)
        return Outcome.APPLIED
    }

    override fun bringBack(id: String): Outcome {
        setSnoozedUntil(id.trim(), 0L)
        return Outcome.APPLIED
    }

    override fun block(id: String, title: String, reason: String): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.SAVED_WILL_SYNC
        clearSnooze(cleanId)
        memory.blockItem(cleanId, title, reason)
        return if (memory.livingCanWriteDirect() && !memory.wall) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun toggleChecklistLine(id: String, lineIndex: Int): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.SAVED_WILL_SYNC
        val entry = memory.livingCatalogue().firstOrNull { it.id == cleanId && "Checklist" in it.kinds }
            ?: return Outcome.SAVED_WILL_SYNC
        val curBody = resolvedChecklistBody(entry) ?: return Outcome.SAVED_WILL_SYNC
        val nextBody = ChecklistLines.toggleLine(curBody, lineIndex)
        if (nextBody == curBody) return Outcome.APPLIED
        synchronized(lock) { checklistBodyCache[cleanId] = nextBody }
        val canOnline = memory.livingCanWriteDirect()
        val ok = memory.livingUpdateChecklistBody(cleanId, nextBody, "Checklist line toggled")
        return if (ok && canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun uncheckAllChecklist(id: String): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.SAVED_WILL_SYNC
        val entry = memory.livingCatalogue().firstOrNull { it.id == cleanId && "Checklist" in it.kinds }
            ?: return Outcome.SAVED_WILL_SYNC
        val curBody = resolvedChecklistBody(entry) ?: return Outcome.SAVED_WILL_SYNC
        val nextBody = ChecklistLines.uncheckAll(curBody)
        if (nextBody == curBody) return Outcome.APPLIED
        synchronized(lock) { checklistBodyCache[cleanId] = nextBody }
        val canOnline = memory.livingCanWriteDirect()
        val ok = memory.livingUpdateChecklistBody(cleanId, nextBody, "Unchecked all checklist items")
        return if (ok && canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun createAppointment(
        title: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        leadDays: Int?,
        countFromDone: Boolean,
        isBill: Boolean,
        amount: Double?,
        amountOverrides: String?,
    ): Outcome {
        val canOnline = memory.livingCanWriteDirect()
        val id = memory.livingCreateAppointment(title, startsMs, endsMs, repeat, prepLeadMin, leadDays, countFromDone, isBill, amount, amountOverrides)
        if (id != null) com.kbhatiya999.jarvis.appointmentsChanged()
        return if (id != null && canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun moveAppointment(
        id: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        leadDays: Int?,
        countFromDone: Boolean,
        isBill: Boolean,
        amount: Double?,
        amountOverrides: String?,
    ): Outcome {
        if (id.startsWith("local-rem:")) {
            // A reminder on the phone only has a time: refuse rather than report a repeat or bill change that would not happen.
            if (!repeat.isNullOrBlank() || prepLeadMin != null || leadDays != null || countFromDone || isBill) return Outcome.NOT_SAVED
            val res = jarvis.agent.timedReminders.moveById(id.removePrefix("local-rem:"), startsMs)
            return if (res is com.kbhatiya999.jarvis.core.agent.TimedReminders.Result.Ok) Outcome.APPLIED else Outcome.NOT_SAVED
        }
        val canOnline = memory.livingCanWriteDirect()
        val ok = memory.livingMoveAppointment(id, startsMs, endsMs, repeat, prepLeadMin, leadDays, countFromDone, isBill, amount, amountOverrides)
        if (ok) com.kbhatiya999.jarvis.appointmentsChanged()
        return if (ok && canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun setBillAmountForDay(id: String, dayIso: String, amount: Double?): Outcome {
        val canOnline = memory.livingCanWriteDirect()
        val ok = memory.livingSetBillAmountForDay(id, dayIso, amount)
        if (ok) com.kbhatiya999.jarvis.appointmentsChanged()
        return if (ok && canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    override fun setBigBillThreshold(amount: Double): Outcome {
        memory.settings.bigBillThreshold = amount
        return Outcome.APPLIED
    }

    override fun cancelAppointment(id: String): Outcome {
        if (id.startsWith("local-rem:")) {
            return if (jarvis.agent.timedReminders.cancelById(id.removePrefix("local-rem:"))) Outcome.APPLIED else Outcome.NOT_SAVED
        }
        val canOnline = memory.livingCanWriteDirect()
        val ok = memory.livingCancelAppointment(id)
        if (ok) com.kbhatiya999.jarvis.appointmentsChanged()
        return if (ok && canOnline) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    // ---- Helpers ----

    private fun currentSyncStatus(): SyncStatus {
        // "sign in" only when sign-in is the problem; an unreachable database is "offline"
        val signedOut = memory.isMemorySignedOut() && !memory.settings.neo4jConfigured
        val offline = memory.isMemorySignedOut() || !memory.settings.neo4jConfigured || !memory.settings.graphReady || !memory.livingCanWriteDirect()
        val queued = memory.queueView().count
        return SyncStatus(offline = offline, signedOut = signedOut, queued = queued, changed = memory.settings.changesReady().size)
    }

    private fun projectIdFor(entry: CatalogueEntry?): String? = when {
        entry == null -> null
        "Project" in entry.kinds -> entry.id
        entry.homeKind == "Project" -> entry.homeId
        else -> null
    }

    private fun CalendarSchedule.ScheduledDeadline.toRow(): CalendarDeadlineRow = CalendarDeadlineRow(
        id = id,
        title = title,
        dueMs = occurrenceDueMs,
        hard = hard,
        repeat = repeat,
        isTask = isTask,
        projectId = homeId,
        homeTitle = homeTitle,
        leadDays = leadDays,
        countFromDone = countFromDone,
    )

    private fun localMinuteOfDay(ms: Long): Int {
        val dateStr = clock.localDate(ms)
        val midnight = clock.parseLocal("${dateStr}T00:00") ?: return clock.hour(ms) * 60
        return ((ms - midnight) / 60_000L).toInt().coerceIn(0, 24 * 60 - 1)
    }

    private fun toEpochMs(day: RoutineSchedule.Day, minOfDay: Int): Long? {
        val m = minOfDay.coerceIn(0, 24 * 60 - 1)
        val hh = (m / 60).toString().padStart(2, '0')
        val mm = (m % 60).toString().padStart(2, '0')
        return clock.parseLocal("${day}T$hh:$mm")
    }

    private fun countDoneToday(
        ws: WorkingSet?,
        startOfDayMs: Long,
        catById: Map<String, CatalogueEntry>,
        doneLocal: Set<String>,
    ): Int {
        val doneKeys = HashSet<String>()
        ws?.list("outcomes").orEmpty().forEach { o ->
            if (o.str("type") == "done" && (o.long("at_ms") ?: 0L) >= startOfDayMs) {
                o.str("about")?.trim()?.takeIf { it.isNotEmpty() }?.let { doneKeys += "title:${it.lowercase()}" }
            }
        }
        (ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty()).forEach { r ->
            if (r.reported == "done") doneKeys += "title:${r.title.lowercase()}"
        }
        memory.changes.all().forEach { c ->
            if (c.kind == ChangeKind.DONE && !c.settled && c.status != ChangeStatus.PROPOSED && c.at >= startOfDayMs) {
                val title = c.target.id?.let { catById[it]?.title } ?: c.target.title
                doneKeys += "title:${title.trim().lowercase()}"
            }
        }
        doneLocal.forEach { id ->
            val title = catById[id]?.title
                ?: ws?.routines.orEmpty().firstOrNull { it.id == id }?.title
                ?: ws?.ruleRoutines.orEmpty().firstOrNull { it.id == id }?.title
                ?: ws?.deadlines.orEmpty().firstOrNull { it.id == id }?.title
            if (!title.isNullOrBlank()) doneKeys += "title:${title.trim().lowercase()}"
            else doneKeys += "id:$id"
        }
        return doneKeys.size
    }

    private fun inboxRows(ws: WorkingSet?): List<ListRow> {
        val out = ArrayList<ListRow>()
        val seenIds = HashSet<String>()
        val seenTitles = HashSet<String>()

        // 148/1.1 sentences said to the coach that nothing acted on: phone only, newest first, never folded into another row
        KeptWordsStore(jarvis.platform).all().asReversed().forEach { w ->
            seenIds.add(w.id)
            out += ListRow(
                id = w.id,
                title = KeptWords.title(w),
                detail = KeptWords.detail(w),
                actionable = false,
                trailing = clock.localDate(w.atMs),
            )
        }

        ws?.inbox.orEmpty().forEach { n ->
            if (seenIds.add(n.id)) {
                seenTitles += n.title.trim().lowercase()
                out += ListRow(
                    id = n.id,
                    title = n.title,
                    detail = "Inbox note",
                    actionable = false,
                    trailing = n.createdMs?.let { clock.localDate(it) },
                )
            }
        }
        ws?.list("fresh").orEmpty().forEach { f ->
            if (f.bool("sorted") == true) return@forEach
            val id = f.str("id") ?: return@forEach
            val words = f.str("words")?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            if (seenIds.add(id) && seenTitles.add(words.lowercase())) {
                out += ListRow(
                    id = id,
                    title = words,
                    detail = "Quick capture",
                    actionable = false,
                    trailing = f.long("at_ms")?.let { clock.localDate(it) },
                )
            }
        }
        memory.changes.all().asReversed().forEach { c ->
            if (c.settled || c.status == ChangeStatus.PROPOSED || c.kind != ChangeKind.NOTE || PhoneChange.OP in c.values) return@forEach
            val text = c.values[PhoneChange.TEXT]?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            if (seenTitles.add(text.lowercase())) {
                out += ListRow(
                    id = "inbox:${c.id}",
                    title = text,
                    detail = "Waiting to sort",
                    actionable = false,
                    trailing = clock.localDate(c.at),
                )
            }
        }
        return out
    }

    private fun activeNextActionEntries(
        cat: List<CatalogueEntry>,
        snoozed: Set<String>,
        nowMs: Long,
    ): List<CatalogueEntry> {
        val blocked = memory.blockedNowIds.value
        val todayStr = clock.localDate(nowMs)
        val allCatById = memory.livingCatalogue().associateBy { it.id }
        return cat.asSequence()
            .filter { e ->
                val tickler = e.ticklerDate
                val parked = e.parkedUntilMs
                "Task" in e.kinds &&
                    "Checklist" !in e.kinds &&
                    (e.status == null || e.status == "active") &&
                    e.waitingOn != "paused" &&
                    e.horizon != "future" &&
                    (tickler.isNullOrBlank() || tickler <= todayStr) &&
                    (parked == null || parked <= nowMs)
            }
            .filter { it.id !in snoozed && it.id !in blocked }
            .filter { com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.check(it, allCatById, nowMs).show }
            .sortedWith(
                compareByDescending<CatalogueEntry> { it.horizon == "today" }
                    .thenByDescending { it.essential }
                    .thenBy { it.dueMs ?: Long.MAX_VALUE }
                    .thenBy { it.createdMs ?: Long.MAX_VALUE }
                    .thenBy { it.title.lowercase() },
            )
            .toList()
    }

    private fun pendingChecklistBody(id: String): String? =
        (memory.queue.items() + memory.queue.setAside())
            .lastOrNull { it.statement == TieredWall.DIRECT_CHECKLIST_BODY_STATEMENT && it.params.str("id") == id }
            ?.params?.str("body")

    private fun resolvedChecklistBody(entry: CatalogueEntry): String? =
        pendingChecklistBody(entry.id)
            ?: synchronized(lock) { checklistBodyCache[entry.id] }
            ?: entry.body

    private fun buildLocalActivityMap(startOfTodayMs: Long): Map<String, Long> {
        val out = HashMap<String, Long>()
        fun bump(id: String?, ms: Long) {
            if (id.isNullOrBlank()) return
            val prev = out[id] ?: 0L
            if (ms > prev) out[id] = ms
        }
        synchronized(lock) {
            doneTodayLocal.forEach { (id, ms) ->
                if (ms >= startOfTodayMs) bump(id, ms)
            }
        }
        memory.changes.all().forEach { c ->
            if (!c.settled && c.status != ChangeStatus.PROPOSED) bump(c.target.id, c.at)
        }
        return out
    }

    private data class DatedCalItem(
        val id: String,
        val title: String,
        val atMs: Long,
        val detail: String?,
        val isProject: Boolean,
    )

    private fun datedCalendarItems(cat: List<CatalogueEntry>, ws: WorkingSet?): List<DatedCalItem> {
        val seen = HashSet<String>()
        val list = ArrayList<DatedCalItem>()
        ws?.appointments.orEmpty().forEach { ap ->
            val at = ap.atMs ?: return@forEach
            val id = ap.id ?: "ap:${ap.title.hashCode()}:$at"
            if (seen.add(id)) {
                list += DatedCalItem(id, ap.title, at, "Appointment", isProject = false)
            }
        }
        cat.forEach { e ->
            val isAppt = "Appointment" in e.kinds
            val at = if (isAppt) e.startsMs else e.dueMs
            if (at == null) return@forEach
            if (e.status == "done" || e.status == "dropped") return@forEach
            if (!seen.add(e.id)) return@forEach
            val detail = listOfNotNull(
                if (e.dueKind == "hard" || isAppt) "Hard" else null,
                e.home,
            ).joinToString(" · ").ifBlank { null }
            list += DatedCalItem(e.id, e.title, at, detail, isProject = "Project" in e.kinds)
        }
        return list.sortedWith(compareBy<DatedCalItem> { it.atMs }.thenBy { it.title.lowercase() })
    }

    private data class WaitingEntry(
        val id: String,
        val title: String,
        val on: String,
        val sinceMs: Long?,
        val wakeMs: Long?,
        val isProject: Boolean,
    )

    private fun waitingItems(ws: WorkingSet?, cat: List<CatalogueEntry>): List<WaitingEntry> {
        val catById = cat.associateBy { it.id }
        val allCatById = memory.livingCatalogue().associateBy { it.id }
        val nowMs = jarvis.platform.nowMillis()
        val seen = HashSet<String>()
        val list = ArrayList<WaitingEntry>()
        ws?.waitingFor.orEmpty().forEach { wf ->
            if (!com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.checkById(wf.id, allCatById, nowMs, wf.title).show) return@forEach
            if (seen.add(wf.id)) {
                val entry = catById[wf.id]
                val on = (wf.person ?: wf.waitingOn).ifBlank { entry?.waitingOn.orEmpty() }
                list += WaitingEntry(
                    id = wf.id,
                    title = wf.title,
                    on = on,
                    sinceMs = wf.sinceMs ?: entry?.waitingSinceMs,
                    wakeMs = wf.wakeMs ?: entry?.wakeAtMs,
                    isProject = entry?.let { "Project" in it.kinds } ?: false,
                )
            }
        }
        cat.filter { it.status == "waiting" && it.waitingOn != "paused" }.forEach { e ->
            if (!com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.check(e, allCatById, nowMs).show) return@forEach
            if (seen.add(e.id)) {
                list += WaitingEntry(
                    id = e.id,
                    title = e.title,
                    on = e.waitingOn.orEmpty(),
                    sinceMs = e.waitingSinceMs,
                    wakeMs = e.wakeAtMs,
                    isProject = "Project" in e.kinds,
                )
            }
        }
        return list.sortedWith(compareBy<WaitingEntry> { it.wakeMs ?: Long.MAX_VALUE }.thenBy { it.sinceMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
    }

    private fun referenceEntries(cat: List<CatalogueEntry>): List<CatalogueEntry> =
        cat.filter { e ->
            "Resource" in e.kinds ||
                "Principle" in e.kinds ||
                "Protocol" in e.kinds ||
                "Lesson" in e.kinds ||
                "Checklist" in e.kinds ||
                "Person" in e.kinds ||
                ("Want" !in e.kinds && "Project" !in e.kinds && "Area" !in e.kinds && e.homeId != null)
        }.sortedBy { it.title.lowercase() }

    private fun formatWindow(winStart: Long?, winEnd: Long?): String? {
        if (winStart == null && winEnd == null) return null
        fun hhmm(m: Long) = "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
        return listOfNotNull(winStart?.let(::hhmm), winEnd?.let(::hhmm)).joinToString("–")
    }

    private fun shortWhen(atMs: Long, nowMs: Long): String {
        val targetDay = clock.localDate(atMs)
        val today = clock.localDate(nowMs)
        val tomorrow = clock.localDate(nowMs + DAY_MS)
        return when (targetDay) {
            today -> clock.describe(atMs)
            tomorrow -> "Tomorrow"
            else -> targetDay
        }
    }

    private fun ageWords(elapsedMs: Long): String {
        val mins = (elapsedMs / 60_000L).coerceAtLeast(0L)
        val hours = mins / 60L
        val days = hours / 24L
        return when {
            days >= 1L -> "${days}d"
            hours >= 1L -> "${hours}h"
            else -> "Today"
        }
    }

    private fun ensureSnoozesLoaded() {
        if (snoozeLoaded) return
        snoozeLoaded = true
        val raw = jarvis.platform.readFile(SNOOZE_FILE) ?: return
        runCatching {
            val obj = Json.parseToJsonElement(raw) as? JsonObject ?: return
            obj.forEach { (k, v) ->
                val ms = (v as? JsonPrimitive)?.longOrNull ?: (v as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
                if (ms != null) snoozedUntil[k] = ms
            }
        }
    }

    private fun saveSnoozesLocked() {
        val obj = buildJsonObject {
            snoozedUntil.forEach { (k, v) -> put(k, v) }
        }
        jarvis.platform.writeFile(SNOOZE_FILE, obj.toString())
    }

    private fun activeSnoozeIds(nowMs: Long): Set<String> = synchronized(lock) {
        ensureSnoozesLoaded()
        val expired = snoozedUntil.filterValues { it <= nowMs }.keys.toList()
        if (expired.isNotEmpty()) {
            expired.forEach { snoozedUntil.remove(it) }
            saveSnoozesLocked()
        }
        snoozedUntil.keys.toSet()
    }

    private fun setSnoozedUntil(id: String, untilMs: Long) = synchronized(lock) {
        ensureSnoozesLoaded()
        snoozedUntil[id] = untilMs
        saveSnoozesLocked()
    }

    private fun clearSnooze(id: String) = synchronized(lock) {
        ensureSnoozesLoaded()
        if (snoozedUntil.remove(id) != null) saveSnoozesLocked()
    }

    private fun markDoneTodayLocal(id: String, atMs: Long) = synchronized(lock) {
        doneTodayLocal[id] = atMs
    }

    /** 145/40.137 Clears a local done-today entry when a voice coach "undo" reverts a linked item. */
    fun clearDoneTodayLocal(id: String) = synchronized(lock) {
        doneTodayLocal.remove(id.trim())
    }

    private fun activeDoneTodayIds(startOfDayMs: Long): Set<String> = synchronized(lock) {
        doneTodayLocal.entries.removeAll { it.value < startOfDayMs }
        doneTodayLocal.keys.toSet()
    }

    companion object {
        private const val SNOOZE_FILE = "living_snooze.json"
        private const val DAY_MS = 86_400_000L
        private val HORIZONS_SET = setOf("today", "week", "month", "future")
    }
}

/** Installs real phone data behind [LivingData]; the Step 9 switch-over calls this once at startup. */
fun install(jarvis: Jarvis): LivingPhoneData = LivingPhoneData(jarvis).also {
    LivingData.reads = it
    LivingData.actions = it
    installV2(jarvis) // 87/0.1
}
