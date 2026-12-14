package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/**
 * 87/6.1 (issue 001) What an In-Tray item is attached to, read from the phone copy only (offline, titles never long text).
 * A capture often names another item by code ("TASK-32"); [build] resolves each code to the item and lists what is connected to it.
 * [Row.why] says how it is connected in plain words ("mentioned", "lives in", "serves", "needs first", "in the way", "part of"); a later embedding
 * match adds rows with why = "looks similar" into the same list, so the screen needs no change.
 */
object TrayContext {
    data class Row(val id: String, val title: String, val kind: String, val why: String, val where: String?, val status: String?, val dueMs: Long?)
    data class Result(val mentioned: List<Row>, val attached: List<Row>) {
        val isEmpty get() = mentioned.isEmpty() && attached.isEmpty()
    }

    private val CODE = Regex("\\b([A-Z][A-Z0-9]{1,11})-(\\d{1,6})\\b")

    /** Every item code in [text], in order, upper-case, once. */
    fun codes(text: String): List<String> = CODE.findAll(text).map { it.value }.distinct().toList()

    fun kindOf(e: CatalogueEntry): String = when {
        "Project" in e.kinds -> "Project"
        "Area" in e.kinds -> "Area"
        "Resource" in e.kinds -> "Resource"
        "Appointment" in e.kinds -> "Appointment"
        "Routine" in e.kinds -> "Routine"
        "Task" in e.kinds -> "Task"
        "Goal" in e.kinds -> "Goal"
        e.url != null -> "Link"
        e.noteKind != null || "Note" in e.kinds -> "Note"
        else -> e.kinds.firstOrNull() ?: "Item"
    }

    private fun row(e: CatalogueEntry, why: String) = Row(e.id, e.title, kindOf(e), why, e.home, e.status, e.dueMs)

    fun build(text: String, catalogue: List<CatalogueEntry>): Result {
        val byCode = HashMap<String, CatalogueEntry>()
        for (e in catalogue) { e.code?.let { byCode[it.uppercase()] = e }; e.altCodes.forEach { byCode.putIfAbsent(it.uppercase(), e) } }
        val byId = catalogue.associateBy { it.id }
        val titles = catalogue.groupBy { it.title.trim().lowercase() }
        val mentioned = codes(text).mapNotNull { byCode[it] }.distinctBy { it.id }
        val seen = mentioned.map { it.id }.toMutableSet()
        val attached = ArrayList<Row>()
        fun add(e: CatalogueEntry?, why: String) { if (e != null && seen.add(e.id)) attached += row(e, why) }
        for (m in mentioned) {
            add(m.homeId?.let(byId::get), "lives in")
            add(m.servesId?.let(byId::get), "serves")
            m.needsIds.forEach { add(byId[it], "needs first") }
            m.advancesIds.forEach { add(byId[it], "moves forward") }
            m.blockedBy.forEach { b -> titles[b.trim().lowercase()]?.forEach { add(it, "in the way") } }
            catalogue.filter { it.homeId == m.id || it.servesId == m.id }.take(8).forEach { add(it, "part of it") }
            catalogue.filter { m.id in it.needsIds }.take(5).forEach { add(it, "waits on it") }
        }
        return Result(mentioned.map { row(it, "mentioned") }, attached)
    }

    /** The one prompt for the summary: the capture and the facts above, nothing else, never invented. */
    fun prompt(text: String, ctx: Result, nowIso: String): String = buildString {
        append("Today is ").append(nowIso).append(". Summarise this In-Tray capture for its owner in at most 3 short sentences: what it is about, ")
        append("what state it is in, and what decision is needed. Use only the facts below. If something is not listed, say it is unknown; do not guess.\n\n")
        append("Capture: ").append(text.trim()).append('\n')
        fun line(r: Row) = append("- ").append(r.kind).append(": ").append(r.title).append(" (").append(r.why)
            .append(r.where?.let { "; in $it" } ?: "").append(r.status?.let { "; $it" } ?: "").append(")\n")
        if (ctx.mentioned.isNotEmpty()) { append("Items it names:\n"); ctx.mentioned.forEach(::line) }
        if (ctx.attached.isNotEmpty()) { append("Connected to them:\n"); ctx.attached.forEach(::line) }
        if (ctx.isEmpty) append("Nothing in memory is connected to it.\n")
    }
}
