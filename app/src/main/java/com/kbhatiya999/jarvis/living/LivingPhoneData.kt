package com.kbhatiya999.jarvis.living

import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.AttentionKind
import com.kbhatiya999.jarvis.core.memory.Contract
import com.kbhatiya999.jarvis.core.memory.DirectKnob
import com.kbhatiya999.jarvis.core.memory.NowPicker
import com.kbhatiya999.jarvis.core.memory.ParaTree
import com.kbhatiya999.jarvis.core.memory.ReorgRequest
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import com.kbhatiya999.jarvis.core.memory.Urgency
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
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

    override fun today(): TodaySnapshot {
        val nowMs = jarvis.platform.nowMillis()
        val ws = memory.currentWorkingSet()
        val dayStr = clock.localDate(nowMs)
        val startOfDayMs = clock.parseLocal("${dayStr}T00:00") ?: (nowMs - DAY_MS)
        val cat = memory.livingCatalogue().filter { !it.archived }
        val catById = cat.associateBy { it.id }

        val snoozed = activeSnoozeIds(nowMs)
        val doneLocal = activeDoneTodayIds(startOfDayMs)
        val hiddenIds = memory.blockedNowIds.value + snoozed + doneLocal

        val hurdles = ws?.hurdles.orEmpty()
        val state = memory.nowState()

        val activeDeadlines = ws?.deadlines.orEmpty()
            .asSequence()
            .filter { it.id !in hiddenIds }
            .filter { it.horizon != "future" }
            .filterNot { it.waitingOn == "paused" }
            .filterNot { NowPicker.isStaleUndatedNudge(it, nowMs) }
            .sortedWith(
                compareByDescending<WorkingSet.Deadline> { it.slipping(nowMs) }
                    .thenByDescending { it.urgency(nowMs) >= Urgency.MAX }
                    .thenByDescending { it.horizon == "today" }
                    .thenByDescending { it.urgency(nowMs) }
                    .thenByDescending { it.hard }
                    .thenByDescending { it.criticality }
                    .thenBy { it.dueMs ?: Long.MAX_VALUE }
                    .thenBy { it.title.lowercase() },
            )
            .toList()

        fun detailFor(id: String, title: String, dueMs: Long?, hard: Boolean, slipping: Boolean): String? {
            val h = hurdles.firstOrNull { it.matches(id, title) }
            if (h != null) {
                val way = h.ways.firstOrNull()?.let { " — $it" }.orEmpty()
                return "Hurdle: ${h.title}$way"
            }
            memory.itemDepends(id)?.let { return it }
            return dueMs?.let {
                val base = shortWhen(it, nowMs)
                when {
                    slipping -> "Slipping · $base"
                    hard -> "Hard · $base"
                    else -> base
                }
            }
        }

        fun taskRowFromPick(p: NowPicker.ActionPick): TaskRow {
            val entry = catById[p.id]
            return TaskRow(
                id = p.id,
                title = p.title,
                detail = p.tip ?: p.dueLine,
                dueMs = p.dueMs,
                hard = p.hard,
                fit = p.fit ?: entry?.fit,
                kind = entry?.let { ParaTree.kindOf(it) } ?: "Task",
                projectId = projectIdFor(entry),
            )
        }

        fun taskRowFromDeadline(d: WorkingSet.Deadline): TaskRow {
            val entry = catById[d.id]
            val slip = d.slipping(nowMs)
            return TaskRow(
                id = d.id,
                title = d.title,
                detail = detailFor(d.id, d.title, d.dueMs, d.hard, slip),
                dueMs = d.dueMs,
                hard = d.hard,
                fit = d.fit ?: entry?.fit,
                kind = entry?.let { ParaTree.kindOf(it) } ?: "Task",
                projectId = projectIdFor(entry),
            )
        }

        fun taskRowFromCatalogue(e: CatalogueEntry): TaskRow = TaskRow(
            id = e.id,
            title = e.title,
            detail = e.home ?: memory.itemDepends(e.id) ?: e.dueMs?.let { shortWhen(it, nowMs) },
            dueMs = e.dueMs,
            hard = e.dueKind == "hard",
            fit = e.fit,
            kind = ParaTree.kindOf(e),
            projectId = projectIdFor(e),
        )

        val fallbackNowEntry = cat.firstOrNull {
            it.id !in hiddenIds &&
                (it.status == null || it.status == "active") &&
                "Task" in it.kinds &&
                it.horizon == "today"
        }

        val primaryPick = state.primary?.takeIf { it.id !in hiddenIds }
        val nowRow: TaskRow? = when {
            primaryPick != null -> taskRowFromPick(primaryPick)
            activeDeadlines.isNotEmpty() -> taskRowFromDeadline(activeDeadlines.first())
            fallbackNowEntry != null -> taskRowFromCatalogue(fallbackNowEntry)
            else -> null
        }

        val usedIds = HashSet<String>()
        nowRow?.id?.let { usedIds += it }

        val slippingRows = activeDeadlines
            .filter { it.id !in usedIds && (it.slipping(nowMs) || (it.dueMs != null && it.dueMs!! < nowMs)) }
            .take(5)
            .map { d ->
                usedIds += d.id
                taskRowFromDeadline(d)
            }

        val laterFromDeadlines = activeDeadlines
            .filter { it.id !in usedIds }
            .map { d ->
                usedIds += d.id
                taskRowFromDeadline(d)
            }

        val laterFromCat = if (laterFromDeadlines.size < 6) {
            cat.asSequence()
                .filter {
                    it.id !in hiddenIds &&
                        it.id !in usedIds &&
                        (it.status == null || it.status == "active") &&
                        "Task" in it.kinds &&
                        it.horizon == "today"
                }
                .sortedWith(compareBy<CatalogueEntry> { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
                .take(6 - laterFromDeadlines.size)
                .map { taskRowFromCatalogue(it) }
                .toList()
        } else emptyList()

        val laterRows = (laterFromDeadlines + laterFromCat).take(6)

        val routines = todayRoutines(ws, dayStr, startOfDayMs, catById, doneLocal)
        val doneToday = countDoneToday(ws, startOfDayMs, catById, doneLocal)
        val openToday = (if (nowRow != null) 1 else 0) + slippingRows.size + laterRows.size + routines.size

        return TodaySnapshot(
            now = nowRow,
            slipping = slippingRows,
            later = laterRows,
            routines = routines,
            doneToday = doneToday,
            plannedToday = doneToday + openToday,
            status = currentSyncStatus(),
        )
    }

    override fun hub(): List<HubRow> {
        val nowMs = jarvis.platform.nowMillis()
        val ws = memory.currentWorkingSet()
        val cat = memory.livingCatalogue().filter { !it.archived }
        val snoozed = activeSnoozeIds(nowMs)

        val inboxRows = inboxRows(ws)
        val inboxCount = maxOf(inboxRows.size, (ws?.unsortedRaw ?: 0) + (ws?.unsortedInbox ?: 0))

        val activeTasks = activeNextActionEntries(cat, snoozed)
        val deskCount = activeTasks.count { it.fit == "desk" }
        val homeCount = activeTasks.count { it.fit == "home" }
        val callsCount = activeTasks.count { it.fit == "calls" }
        val contextSummary = listOfNotNull(
            deskCount.takeIf { it > 0 }?.let { "$it desk" },
            homeCount.takeIf { it > 0 }?.let { "$it home" },
            callsCount.takeIf { it > 0 }?.let { "$it calls" },
        ).joinToString(" · ").ifBlank { if (activeTasks.isEmpty()) "All clear" else "${activeTasks.size} anywhere" }

        val datedCount = datedCalendarItems(cat, ws).size
        val routineCount = (ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty()).distinctBy { it.id }.size

        val waitingCount = waitingItems(ws, cat).size

        val projects = cat.filter { "Project" in it.kinds && it.status in listOf(null, "active", "waiting") }
        val areas = cat.filter { "Area" in it.kinds }

        val reviewStages = memory.weeklyReviewStages()
        val reviewAttention = memory.readinessItems().size + memory.decideCards().size

        val refEntries = referenceEntries(cat)
        val journalCount = memory.journalEntries.value.size

        val nextDetail = when {
            activeTasks.isEmpty() -> "Nothing waiting"
            else -> contextSummary
        }
        val calDetail = when {
            datedCount == 0 && routineCount == 0 -> "No dates or routines"
            routineCount == 0 -> "$datedCount dated"
            datedCount == 0 -> "$routineCount routines"
            else -> "$datedCount dated · $routineCount routines"
        }

        return listOf(
            HubRow(ListKind.INBOX, inboxCount, if (inboxCount == 0) "Clear" else "$inboxCount to sort"),
            HubRow(ListKind.NEXT_ACTIONS, activeTasks.size, nextDetail),
            HubRow(ListKind.CALENDAR, datedCount + routineCount, calDetail),
            HubRow(ListKind.WAITING, waitingCount, if (waitingCount == 0) "Nothing waiting" else "$waitingCount waiting"),
            HubRow(ListKind.HORIZONS, projects.size, "${projects.size} projects · ${areas.size} areas"),
            HubRow(
                ListKind.REVIEW,
                reviewAttention.takeIf { it > 0 },
                reviewStages.stages.firstOrNull()?.summary ?: "3-stage GTD check",
            ),
            HubRow(
                ListKind.REFERENCE,
                refEntries.size + journalCount,
                "${refEntries.size} notes · $journalCount journal",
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
                val tasks = activeNextActionEntries(cat, snoozed)
                val groups = listOf(
                    "At desk" to tasks.filter { it.fit == "desk" },
                    "At home" to tasks.filter { it.fit == "home" },
                    "Calls" to tasks.filter { it.fit == "calls" },
                    "Anywhere" to tasks.filter { it.fit == "anywhere" || it.fit.isNullOrBlank() },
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
                val routineRows = (ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty())
                    .distinctBy { it.id }
                    .sortedWith(compareBy<WorkingSet.Routine> { it.winStart ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
                    .map { r ->
                        val window = formatWindow(r.winStart, r.winEnd) ?: r.timeAnchor
                        val streak = computeStreak(r, dayStr)
                        val detail = listOfNotNull(
                            window,
                            if (r.essential) "Essential" else null,
                            streak.takeIf { it > 0 }?.let { "${it}d streak" },
                        ).joinToString(" · ").ifBlank { null }
                        ListRow(
                            id = r.id,
                            title = r.title,
                            detail = detail,
                            trailing = r.reported?.replaceFirstChar { it.uppercase() } ?: "Today",
                            opensProject = false,
                        )
                    }
                val sections = buildList {
                    if (datedRows.isNotEmpty()) add(ListSection("Appointments & dates", datedRows))
                    if (routineRows.isNotEmpty()) add(ListSection("Routines", routineRows))
                }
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
                    if (future.isNotEmpty()) add(ListSection("Someday / Horizon", future))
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
                        detail = s.summary,
                        trailing = null,
                    )
                }
                val readiness = memory.readinessItems().take(12).map { r ->
                    val kindTag = when (r.kind) {
                        AttentionKind.NUANCE_FOLLOWUP -> "Clarify"
                        AttentionKind.ESSENTIAL_UNSET -> "Essential unset"
                        AttentionKind.WINDOW_BROKEN -> "Broken window"
                        AttentionKind.WINDOW_MISSING -> "No window"
                        AttentionKind.ALIGNMENT_DRIFT -> "Drift"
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
                        trailing = "Stalled",
                        opensProject = true,
                    )
                }
                val sections = buildList {
                    if (stages.isNotEmpty()) add(ListSection("Weekly review stages", stages))
                    if (readiness.isNotEmpty()) add(ListSection("Needs clarifying", readiness))
                    if (stalled.isNotEmpty()) add(ListSection("Stalled projects", stalled))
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
        val catById = memory.livingCatalogue().associateBy { it.id }
        val seen = HashSet<String>()
        return memory.searchHere(q, privateAllowed = true, limit = 25).mapNotNull { hit ->
            val doc = hit.doc
            val id = doc.id ?: "hit:${doc.kind}:${doc.title.hashCode()}"
            if (!seen.add(id)) return@mapNotNull null
            val entry = doc.id?.let { catById[it] }
            val opensProject = entry?.let { "Project" in it.kinds } ?: false
            val trailing = entry?.let { ParaTree.kindOf(it) } ?: doc.kind.replaceFirstChar { it.uppercase() }
            val detail = entry?.let {
                listOfNotNull(it.home, it.dueMs?.let { ms -> shortWhen(ms, nowMs) }).joinToString(" · ").ifBlank { null }
            } ?: doc.text.takeIf { it.isNotBlank() && it != doc.title }?.take(80)
            ListRow(
                id = id,
                title = doc.title,
                detail = detail,
                trailing = trailing,
                opensProject = opensProject,
                actionable = entry?.kinds?.any { it == "Task" || it == "Routine" || it == "Appointment" } == true,
                body = entry?.body,
                matchedWords = hit.matchedWords,
            )
        }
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

    override fun waiting(id: String): Outcome {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return Outcome.SAVED_WILL_SYNC
        clearSnooze(cleanId)
        val canOnline = memory.livingCanWriteDirect()
        val existingWho = memory.livingCatalogue().firstOrNull { it.id == cleanId }?.waitingOn
            ?.takeIf { it.isNotBlank() && it != "paused" }
        val spec = DirectKnob.Spec(
            status = "waiting",
            waitingOn = existingWho,
            clearWindowEnd = true,
            summary = if (existingWho != null) "waiting on $existingWho" else "waiting",
        )
        val direct = memory.livingApplyDirect(
            id = cleanId,
            spec = spec,
            op = ReorgRequest.Op.WAIT_FOR,
            opTo = existingWho.orEmpty(),
            cancelTimer = true,
        )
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

    override fun capture(text: String): Outcome {
        val wroteDirect = memory.livingCapture(text)
        return if (wroteDirect) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC
    }

    // ---- Helpers ----

    private fun currentSyncStatus(): SyncStatus {
        val signedOut = memory.isMemorySignedOut()
        val offline = signedOut || !memory.settings.neo4jConfigured || !memory.settings.graphReady || !memory.livingCanWriteDirect()
        val queued = memory.queueView().count
        return SyncStatus(offline = offline, signedOut = signedOut, queued = queued)
    }

    private fun projectIdFor(entry: CatalogueEntry?): String? = when {
        entry == null -> null
        "Project" in entry.kinds -> entry.id
        entry.homeKind == "Project" -> entry.homeId
        else -> null
    }

    private fun todayRoutines(
        ws: WorkingSet?,
        dayStr: String,
        startOfDayMs: Long,
        catById: Map<String, CatalogueEntry>,
        doneLocal: Set<String>,
    ): List<RoutineRow> {
        if (ws == null) return emptyList()
        val slots = RoutineSchedule.slots(
            ws,
            dayStr,
            startOfDayMs,
            clock::localDate,
            memory.effectiveAnchors(),
            memory.settings.freeFromHour,
            memory.settings.sleepHours,
        )
        val slotById = slots.associateBy { it.routineId }
        val sameDay = clock.localDate(ws.readAt) == dayStr
        return (ws.routines + ws.ruleRoutines)
            .distinctBy { it.id }
            .filter { r ->
                val slot = slotById[r.id] ?: return@filter false
                val reported = if (sameDay) r.reported else slot.reported
                r.id !in doneLocal && (reported == null || reported !in Contract.CLOSING_RESULTS)
            }
            .sortedWith(compareBy<WorkingSet.Routine> { slotById[it.id]?.startMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
            .map { r ->
                val slot = slotById[r.id]
                val winStart = r.winStart?.toInt() ?: slot?.startMs?.let { ((it - startOfDayMs) / 60_000L).toInt() }
                val winEnd = r.winEnd?.toInt() ?: slot?.endMs?.let { ((it - startOfDayMs) / 60_000L).toInt() }
                RoutineRow(
                    id = r.id,
                    title = r.title,
                    winStartMin = winStart,
                    winEndMin = winEnd,
                    streak = computeStreak(r, dayStr),
                    forming = catById[r.id]?.status == "forming",
                )
            }
    }

    private fun computeStreak(r: WorkingSet.Routine, todayStr: String): Int {
        val today = RoutineSchedule.Day.parse(todayStr) ?: return 0
        val doneDays = r.reports
            .asSequence()
            .filter { it.type == "done" }
            .mapNotNull { RoutineSchedule.Day.parse(it.day)?.epochDay }
            .toSet()
        if (doneDays.isEmpty()) return 0
        var cursor = if (today.epochDay in doneDays) today.epochDay else today.epochDay - 1
        var streak = 0
        while (cursor in doneDays) {
            streak++
            cursor--
        }
        return streak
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
            if (c.kind == ChangeKind.DONE && !c.settled && c.at >= startOfDayMs) {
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
            if (c.settled || c.kind != ChangeKind.NOTE || PhoneChange.OP in c.values) return@forEach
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

    private fun activeNextActionEntries(cat: List<CatalogueEntry>, snoozed: Set<String>): List<CatalogueEntry> =
        cat.asSequence()
            .filter { "Task" in it.kinds && (it.status == null || it.status == "active") && it.horizon != "future" }
            .filter { it.id !in snoozed }
            .sortedWith(
                compareByDescending<CatalogueEntry> { it.horizon == "today" }
                    .thenByDescending { it.essential }
                    .thenBy { it.dueMs ?: Long.MAX_VALUE }
                    .thenBy { it.createdMs ?: Long.MAX_VALUE }
                    .thenBy { it.title.lowercase() },
            )
            .toList()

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
        val seen = HashSet<String>()
        val list = ArrayList<WaitingEntry>()
        ws?.waitingFor.orEmpty().forEach { wf ->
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
}
