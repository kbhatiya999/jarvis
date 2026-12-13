package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText
import com.kbhatiya999.jarvis.core.memory.local.StepOrder
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** The living screens' snoozes (`{id: untilMs}`): a put-off item is not what to do now. */
private fun Memory.snoozedIds(): Set<String> = runCatching {
    (Json.parseToJsonElement(jarvis.platform.readFile("living_snooze.json").orEmpty()) as JsonObject)
        .filterValues { (((it as? JsonPrimitive)?.longOrNull ?: (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull()) ?: 0L) > now }.keys
}.getOrDefault(emptySet())

/**
 * 85/2.1 What is true right now, in a few lines, the same for the voice, the talks Jarvis starts and typed chat: time, the fixed things and free
 * time, the one thing to do with its first step, what is overdue, open routines, what is in the way, energy and place. An empty part says so,
 * so nothing has to be guessed. While Stealth is on no title or free text is in it, only ids.
 */
internal fun Memory.nowBriefImpl(privateAllowed: Boolean): String? {
    if (!enabled) return null
    val ws = currentWorkingSet() ?: return null
    val clock = jarvis.agent.clock
    val stealth = settings.stealthMode
    fun ok(visibility: String?) = privateAllowed || (visibility ?: "normal") == "normal"
    fun name(title: String, id: String?) = (if (stealth) StealthMask.TITLE else "\"${title.take(80)}\"") + (id?.let { " (id $it)" } ?: "")
    fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it != "null" }
    fun long(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.longOrNull

    val today = clock.localDate(now)
    val dayStart = clock.parseLocal("${today}T00:00")
    val minute = dayStart?.let { ((now - it) / 60_000L).toInt() }
    val catalogue = livingCatalogue().filter { !it.archived }
    val byId = catalogue.associateBy { it.id }
    val hidden = blockedNowIds.value + snoozedIds()
    val state = nowState()

    val open = ws.deadlines
        .filter { ok(it.visibility) && it.id !in hidden && it.horizon != "future" && it.waitingOn != "paused" && !NowPicker.isStaleUndatedNudge(it, now) }
        .sortedWith(compareByDescending<WorkingSet.Deadline> { it.slipping(now) }.thenByDescending { it.horizon == "today" }.thenByDescending { it.urgency(now) }.thenBy { it.dueMs ?: Long.MAX_VALUE })
    val primary = state.primary?.takeIf { it.id !in hidden && ok(it.visibility) }
    val pickId = primary?.id ?: open.firstOrNull()?.id
    val pickTitle = primary?.title ?: open.firstOrNull()?.title
    val pickDue = primary?.dueMs ?: open.firstOrNull()?.dueMs

    val lines = ArrayList<String>()
    val band = minute?.let { m -> resolvedBands().firstOrNull { m >= it.startMin && m < it.endMin }?.band?.label }
    lines += "Time: ${clock.nowForPrompt()}" + (band?.let { ", ${it.lowercase()}" } ?: "") + "; day mode ${currentDayMode().label}."

    val appointments = ws.list("appointments")
        .filter { ok(str(it, "vis")) && (long(it, "at_ms") ?: 0L) >= now && dayStart != null && (long(it, "at_ms") ?: 0L) < dayStart + 86_400_000L }
        .sortedBy { long(it, "at_ms") }.take(3)
    lines += "Fixed today: " + if (appointments.isEmpty()) "nothing more." else appointments.joinToString("; ") { "${name(str(it, "title").orEmpty(), str(it, "id"))} at ${clock.describe(long(it, "at_ms")!!)}" }
    val free = dayPlan()?.free.orEmpty().filter { minute == null || it.toMin > minute }.take(2)
    lines += "Free: " + if (free.isEmpty()) "not known." else free.joinToString(", ") { LivingDay.freeLine(it) }

    val entry: CatalogueEntry? = pickId?.let { byId[it] }
    val step = entry?.let { e -> StepOrder.sort(catalogue.filter { it.homeId == e.id && it.id !in hidden && ok(it.visibility) }).firstOrNull { it.status != "done" } }
    lines += if (pickId == null || pickTitle == null) "Do now: nothing is picked." else buildString {
        append("Do now: ").append(name(pickTitle, pickId))
        pickDue?.let { append(if (it < now) ", was due " else ", due ").append(clock.describe(it)) }
        entry?.home?.takeIf { !stealth }?.let { append(", in \"").append(it.take(60)).append('"') }
        append(". First open step: ")
        append(step?.let { name(it.title, it.id) } ?: entry?.nextTask?.takeIf { !stealth }?.let { "\"${it.take(80)}\"" } ?: "none recorded.")
    }

    val overdue = open.filter { it.id != pickId && (it.dueMs?.let { d -> d < now } == true || it.slipping(now)) }
    lines += "Overdue or slipping: " + if (overdue.isEmpty()) "none." else overdue.take(3).joinToString("; ") { name(it.title, it.id) } + (if (overdue.size > 3) "; ${overdue.size - 3} more" else "") + "."
    val cutoffs = open.filter { it.hard && it.id != pickId && it.dueMs?.let { d -> d >= now && dayStart != null && d < dayStart + 86_400_000L } == true }.take(3)
    lines += "Hard cutoffs still today: " + if (cutoffs.isEmpty()) "none." else cutoffs.joinToString("; ") { "${name(it.title, it.id)} by ${clock.describe(it.dueMs!!)}" }

    fun hhmm(m: Long) = LivingDay.hhmm(m.toInt())
    val routines = state.routines.routines.filter { ok(it.visibility) && it.reported == null }.take(4)
    lines += "Open routines: " + if (routines.isEmpty()) "none." else routines.joinToString("; ") { r ->
        val window = listOfNotNull(r.winStart?.let(::hhmm), r.winEnd?.let(::hhmm)).joinToString(" to ")
        name(r.title, r.id) + (if (r.essential) ", essential" else "") + (if (window.isNotEmpty()) ", $window" else "") +
            (if (minute != null && r.winEnd?.let { it < minute } == true) ", window passed" else "")
    }

    val shown = listOfNotNull(pickId) + overdue.take(3).map { it.id } + routines.map { it.id }
    val hurdles = ws.hurdles.filter { h -> ok(h.visibility) && shown.any { id -> h.matches(id, byId[id]?.title ?: pickTitle.orEmpty()) } }.take(3)
    lines += "In the way: " + when {
        hurdles.isEmpty() -> "nothing recorded."
        stealth -> "${hurdles.size} recorded blocker(s)."
        else -> hurdles.joinToString("; ") { h -> "\"${h.title}\" blocks \"${h.want}\"" + (h.ways.firstOrNull()?.let { ", way through: \"$it\"" } ?: "") }
    }
    val states = ws.list("state").filter { s -> long(s, "until_ms")?.let { it > now } ?: true }
    fun slot(n: String) = states.firstOrNull { str(it, "slot") == n }?.let { str(it, "value") }?.takeIf { !stealth } ?: "unknown"
    lines += "Energy: ${slot("energy")}; place: ${slot("location")}."

    if (!stealth) {
        PhoneChangeText.line(changes.all(), clock::describe, privateAllowed)?.let { lines += it }
        LocalGraphContext.queueSummary(LocalGraphContext.queueSnapshotOf(queueView()))?.let { lines += it }
    } else lines += "Stealth is on: never say a title aloud; say \"that task\"."
    return "(read ${clock.describe(ws.readAt)})\n" + lines.joinToString("\n")
}
