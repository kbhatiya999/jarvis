package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 31 Fixtures shared by the tests of the Stuck card, the structure tree and the reorganise requests: shapes of the owner's graph of 2 Dec 2026 (7 Areas, 17 Projects, 23 Routines, 3 orphans, the DKB case). */
internal object StructureTestKit {
    const val HOUR = 3_600_000L
    const val DAY = 86_400_000L

    /** 2 Dec 2026 10:00 UTC. */
    const val NOW = 1_796_205_600_000L

    fun ws(deadlines: List<JsonObject> = emptyList(), history: List<WorkingSet.History> = emptyList(), intentions: List<com.kbhatiya999.jarvis.core.memory.local.Intention> = emptyList()) = WorkingSet(
        readAt = NOW, connection = "c", tz = "UTC", ready = true, profile = emptyMap(), intentions = intentions,
        sections = JsonObject(mapOf("deadlines" to JsonArray(deadlines))), unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null, history = history,
    )

    fun deadline(id: String, title: String, dueMs: Long, hard: Boolean = true, crit: Int = 0) = JsonObject(mapOf(
        "id" to JsonPrimitive(id), "title" to JsonPrimitive(title), "due_ms" to JsonPrimitive(dueMs), "hard" to JsonPrimitive(hard), "crit" to JsonPrimitive(crit),
        "essential" to JsonPrimitive(false), "vis" to JsonPrimitive("normal"),
    ))

    /** The "call DKB" Task of the graph: a hard due_at the minute of a two-minute reminder (28 Nov 2026 19:01 IST = 13:31 UTC), criticality 1, four days of snoozed and ignored raises since. */
    val DKB_DUE = NOW - 4 * DAY + 3 * HOUR + 31 * 60_000L // 28 Nov 13:31 UTC
    fun dkbDeadline() = deadline("dkb", "Call DKB", DKB_DUE, hard = true, crit = 1)
    fun dkbHistory() = listOf(
        WorkingSet.History("remind", "snoozed", "dkb", DKB_DUE, NOW - 4 * DAY),
        WorkingSet.History("coach-toward", "snoozed", "dkb", DKB_DUE, NOW - 3 * DAY),
        WorkingSet.History("coach-toward", "snoozed", "dkb", DKB_DUE, NOW - 2 * DAY),
        WorkingSet.History("coach-toward", "ignored", "dkb", DKB_DUE, NOW - 1 * DAY),
    )

    private fun e(id: String, kind: String, title: String, homeId: String? = null, homeKind: String? = null, servesId: String? = null, status: String? = "active", archived: Boolean = false, f: (CatalogueEntry) -> CatalogueEntry = { it }) =
        f(CatalogueEntry(id, if (kind == "Note") emptyList() else listOf(kind), title, null, status, archived = archived, homeId = homeId, homeKind = homeKind, servesId = servesId))

    /**
     * The catalogue copy of this graph's shapes: 7 Areas, 17 Projects (each SERVES an Area; 15 with no Task, one with 17 open Tasks, one with 1; none dated), 23 Routines in Areas (9 forming with no schedule),
     * 42 Tasks in Areas, the two DKB Tasks (one archived but active), 3 items with no PARA home (a Task with none, a Task and a Protocol in a Task), 0 Resources, 1 Appointment and 25 archived notes.
     */
    fun graph(): List<CatalogueEntry> = buildList {
        val areas = listOf("home", "work", "money", "health", "people", "learning", "life")
        areas.forEach { add(e("a-$it", "Area", it.replaceFirstChar { c -> c.uppercase() })) }
        for (i in 1..17) add(e("p$i", "Project", "Project $i", servesId = "a-${areas[i % 7]}", f = { it.copy(openTasks = if (i == 1) 17 else if (i == 2) 1 else 0, doneTasks = 0, nextTask = if (i == 1) "Task 1" else null) }))
        for (i in 1..17) add(e("pt$i", "Task", "Project 1 task $i", "p1", "Project", f = { it.copy(dueMs = null) }))
        add(e("pt-p2", "Task", "Project 2 task", "p2", "Project"))
        for (i in 1..23) add(e("r$i", "Routine", "Routine $i", "a-${areas[i % 7]}", "Area", status = if (i <= 9) "forming" else "active", f = { it.copy(hasSchedule = i > 9) }))
        for (i in 1..42 - 5) add(e("t$i", "Task", "Task $i", "a-${areas[i % 7]}", "Area"))
        add(e("dkb", "Task", "Call DKB", "a-money", "Area", f = { it.copy(dueKind = "hard", createdMs = DKB_DUE - 3 * 60_000L, dueMs = DKB_DUE, criticality = 1) }))
        add(e("dkb0", "Task", "Call DKB", null, null, archived = true, f = { it.copy(dueKind = "hard", createdMs = DKB_DUE - 3 * 60_000L, dueMs = DKB_DUE) }))
        add(e("orphan1", "Task", "A task with no home"))
        add(e("orphan2", "Task", "A task in a task", "t1", "Task"))
        add(e("orphan3", "Protocol", "A protocol in a task", "t1", "Task"))
        add(e("appt", "Appointment", "Dentist", "a-health", "Area"))
        for (i in 1..25) add(e("arch$i", if (i <= 8) "Obstacle" else if (i <= 13) "Task" else "Principle", "Archived $i", null, null, archived = true))
        add(e("pr1", "Principle", "A value", "a-life", "Area"))
        add(e("person", "Person", "Someone"))
    }
}
