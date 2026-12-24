package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ContainmentGate
import com.kbhatiya999.jarvis.core.memory.local.LocalReminderFilter
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText
import com.kbhatiya999.jarvis.core.memory.local.StepOrder
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 131/1.1 Builds the shared Now Brief text for voice, proactive talks, and typed chat.
 * Extracted from `NowBriefOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class NowBriefUseCase(
    private val enabled: () -> Boolean,
    private val currentWorkingSet: () -> WorkingSet?,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val readFile: (String) -> String?,
    private val livingCatalogue: () -> List<CatalogueEntry>,
    private val blockedNowIds: Watchable<Set<String>>,
    private val nowState: () -> NowPicker.State,
    private val resolvedBands: () -> List<LivingDay.BandWindow>,
    private val currentDayMode: () -> DayMode,
    private val dayPlan: () -> LivingDay.Plan?,
    private val changes: PhoneChangeLog,
    private val queueView: () -> QueueView.View,
    private val timedReminders: () -> List<TimedReminders.Reminder> = { emptyList() },
) {
    private data class BriefItem(val title: String, val id: String?, val atMs: Long)

    /** The living screens' snoozes (`{id: untilMs}`): a put-off item is not what to do now. */
    private fun snoozedIds(): Set<String> = runCatching {
        val t = now()
        (Json.parseToJsonElement(readFile("living_snooze.json").orEmpty()) as JsonObject)
            .filterValues { (((it as? JsonPrimitive)?.longOrNull ?: (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull()) ?: 0L) > t }.keys
    }.getOrDefault(emptySet())

    /**
     * 85/2.1 What is true right now, in a few lines, the same for the voice, the talks Jarvis starts and typed chat: time, the fixed things and free
     * time, the one thing to do with its first step, what is overdue, open routines, what is in the way, energy and place. An empty part says so,
     * so nothing has to be guessed.
     *
     * 145/40.74 (W26): Includes local timed reminders for today and upcoming days (filtered by [LocalReminderFilter] and
     * [ContainmentGate] so held/quietened/put-off items do not reappear), and works even when no working set is loaded yet.
     */
    fun build(privateAllowed: Boolean): String? {
        val c = clock()
        val t = now()
        fun ok(visibility: String?) = privateAllowed || (visibility ?: "normal") == "normal"
        fun name(title: String, id: String?) = "\"${title.take(80)}\"" + (id?.let { " (id $it)" } ?: "")
        fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it != "null" }
        fun long(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.longOrNull

        val today = c.localDate(t)
        val dayStart = c.parseLocal("${today}T00:00")
        val minute = dayStart?.let { ((t - it) / 60_000L).toInt() }
        val allCatalogue = livingCatalogue()
        val catalogue = allCatalogue.filter { !it.archived }
        val byId = catalogue.associateBy { it.id }
        val allById = allCatalogue.associateBy { it.id }
        val hidden = blockedNowIds.value + snoozedIds()
        val rawReminders = timedReminders()
        val ws = if (enabled()) currentWorkingSet() else null

        if (ws == null) {
            val localToday = LocalReminderFilter.visible(
                reminders = rawReminders,
                catById = allById,
                clock = c,
                nowMs = t,
                hiddenIds = hidden,
                privateAllowed = privateAllowed,
                dayIso = today,
            )
            val localUpcoming = LocalReminderFilter.visible(
                reminders = rawReminders,
                catById = allById,
                clock = c,
                nowMs = t,
                hiddenIds = hidden,
                privateAllowed = privateAllowed,
                afterDayIso = today,
            )
            if (localToday.isEmpty() && localUpcoming.isEmpty()) return null
            val lines = ArrayList<String>()
            lines += "Time: ${c.nowForPrompt()}."
            lines += "Fixed today: " + if (localToday.isEmpty()) "nothing more." else localToday.take(5).joinToString("; ") { "${name(it.text, it.aboutId)} at ${c.describe(it.at)}" }
            if (localToday.isEmpty() && localUpcoming.isNotEmpty()) {
                val next = localUpcoming.first()
                lines += "Next up: ${name(next.text, next.aboutId)} (${c.describe(next.at)})."
            }
            lines += "Coming up: " + if (localUpcoming.isEmpty()) "nothing scheduled." else localUpcoming.take(5).joinToString("; ") { "${name(it.text, it.aboutId)} (${c.describe(it.at)})" }
            return lines.joinToString("\n")
        }

        val state = nowState()

        val open = ws.deadlines
            .filter {
                val ce = allById[it.id]
                val legacyExc = it.waitingOn == "paused" && ce != null && ContainmentGate.isLegacyPausedException(ce, allById, t, it.title)
                ok(it.visibility) && it.id !in hidden && it.horizon != "future" &&
                    (it.waitingOn != "paused" || legacyExc) &&
                    !NowPicker.isStaleUndatedNudge(it, t) &&
                    ContainmentGate.checkById(it.id, allById, t, it.title).show
            }
            .sortedWith(compareByDescending<WorkingSet.Deadline> { it.slipping(t) }.thenByDescending { it.horizon == "today" }.thenByDescending { it.urgency(t) }.thenBy { it.dueMs ?: Long.MAX_VALUE })
        val primary = state.primary?.takeIf { it.id !in hidden && ok(it.visibility) }
        val pickId = primary?.id ?: open.firstOrNull()?.id
        val pickTitle = primary?.title ?: open.firstOrNull()?.title
        val pickDue = primary?.dueMs ?: open.firstOrNull()?.dueMs

        val lines = ArrayList<String>()
        val band = minute?.let { m -> resolvedBands().firstOrNull { m >= it.startMin && m < it.endMin }?.band?.label }
        lines += "Time: ${c.nowForPrompt()}" + (band?.let { ", ${it.lowercase()}" } ?: "") + "; day mode ${currentDayMode().label}."

        val appointmentsToday = ws.list("appointments")
            .mapNotNull { o ->
                val id = str(o, "id")
                val atMs = long(o, "at_ms") ?: return@mapNotNull null
                val title = str(o, "title").orEmpty()
                if (!ok(str(o, "vis")) || (id != null && id in hidden)) return@mapNotNull null
                if (atMs < t || dayStart == null || atMs >= dayStart + 86_400_000L) return@mapNotNull null
                if (!ContainmentGate.checkById(id, allById, t, title).show) return@mapNotNull null
                BriefItem(title, id, atMs)
            }
        val todayDeadlines = open.filter { d ->
            val due = d.dueMs
            due != null && dayStart != null && due >= dayStart && due < dayStart + 86_400_000L
        }
        val existingTodayIds = (appointmentsToday.mapNotNull { it.id } + todayDeadlines.map { it.id }).toHashSet()
        val existingTodayWords = (appointmentsToday.map { it.title } + todayDeadlines.map { it.title })
            .mapTo(HashSet()) { ReminderIdentity.words(it) }
        val localTodayItems = LocalReminderFilter.visible(
            reminders = rawReminders,
            catById = allById,
            clock = c,
            nowMs = t,
            hiddenIds = hidden,
            privateAllowed = privateAllowed,
            existingIds = existingTodayIds,
            existingWords = existingTodayWords,
            dayIso = today,
        ).map { BriefItem(it.text, it.aboutId, it.at) }
        val fixedToday = (appointmentsToday + localTodayItems).sortedBy { it.atMs }.take(5)
        lines += "Fixed today: " + if (fixedToday.isEmpty()) "nothing more." else fixedToday.joinToString("; ") { "${name(it.title, it.id)} at ${c.describe(it.atMs)}" }
        val free = dayPlan()?.free.orEmpty().filter { minute == null || it.toMin > minute }.take(2)
        lines += "Free: " + if (free.isEmpty()) "not known." else free.joinToString(", ") { LivingDay.freeLine(it) }

        val upcomingAppts = ws.list("appointments")
            .mapNotNull { o ->
                val id = str(o, "id")
                val atMs = long(o, "at_ms") ?: return@mapNotNull null
                val title = str(o, "title").orEmpty()
                if (!ok(str(o, "vis")) || (id != null && id in hidden)) return@mapNotNull null
                if (dayStart == null || atMs < dayStart + 86_400_000L) return@mapNotNull null
                if (!ContainmentGate.checkById(id, allById, t, title).show) return@mapNotNull null
                BriefItem(title, id, atMs)
            }
        val existingUpcomingIds = upcomingAppts.mapNotNull { it.id }.toHashSet()
        val existingUpcomingWords = upcomingAppts.map { it.title }.mapTo(HashSet()) { ReminderIdentity.words(it) }
        val localUpcomingItems = LocalReminderFilter.visible(
            reminders = rawReminders,
            catById = allById,
            clock = c,
            nowMs = t,
            hiddenIds = hidden,
            privateAllowed = privateAllowed,
            existingIds = existingUpcomingIds,
            existingWords = existingUpcomingWords,
            afterDayIso = today,
        ).map { BriefItem(it.text, it.aboutId, it.at) }
        val upcoming = (upcomingAppts + localUpcomingItems).sortedBy { it.atMs }.take(5)

        val entry: CatalogueEntry? = pickId?.let { byId[it] }
        val step = entry?.let { e -> StepOrder.sort(catalogue.filter { it.homeId == e.id && it.id !in hidden && ok(it.visibility) }).firstOrNull { it.status != "done" } }
        lines += if (pickId == null || pickTitle == null) {
            if (upcoming.isNotEmpty()) {
                val next = upcoming.first()
                "Do now: nothing is picked. Next up: ${name(next.title, next.id)} (${c.describe(next.atMs)})."
            } else {
                "Do now: nothing is picked."
            }
        } else buildString {
            append("Do now: ").append(name(pickTitle, pickId))
            pickDue?.let { append(if (it < t) ", was due " else ", due ").append(c.describe(it)) }
            entry?.home?.let { append(", in \"").append(it.take(60)).append('"') }
            append(". First open step: ")
            append(step?.let { name(it.title, it.id) } ?: entry?.nextTask?.let { "\"${it.take(80)}\"" } ?: "none recorded.")
        }
        lines += "Coming up: " + if (upcoming.isEmpty()) "nothing scheduled." else upcoming.joinToString("; ") { "${name(it.title, it.id)} (${c.describe(it.atMs)})" }

        val overdue = open.filter { it.id != pickId && (it.dueMs?.let { d -> d < t } == true || it.slipping(t)) }
        lines += "Overdue or slipping: " + if (overdue.isEmpty()) "none." else overdue.take(3).joinToString("; ") { name(it.title, it.id) } + (if (overdue.size > 3) "; ${overdue.size - 3} more" else "") + "."
        val cutoffs = open.filter { it.hard && it.id != pickId && it.dueMs?.let { d -> d >= t && dayStart != null && d < dayStart + 86_400_000L } == true }.take(3)
        lines += "Hard cutoffs still today: " + if (cutoffs.isEmpty()) "none." else cutoffs.joinToString("; ") { "${name(it.title, it.id)} by ${c.describe(it.dueMs!!)}" }

        fun hhmm(m: Long) = LivingDay.hhmm(m.toInt())
        val routines = state.routines.routines.filter { ok(it.visibility) && it.reported == null && ContainmentGate.checkById(it.id, allById, t, it.title).show }.take(4)
        lines += "Open routines: " + if (routines.isEmpty()) "none." else routines.joinToString("; ") { r ->
            val window = listOfNotNull(r.winStart?.let(::hhmm), r.winEnd?.let(::hhmm)).joinToString(" to ")
            name(r.title, r.id) + (if (r.essential) ", essential" else "") + (if (window.isNotEmpty()) ", $window" else "") +
                (if (minute != null && r.winEnd?.let { it < minute } == true) ", window passed" else "")
        }

        val shown = listOfNotNull(pickId) + overdue.take(3).map { it.id } + routines.map { it.id }
        val hurdles = ws.hurdles.filter { h -> ok(h.visibility) && shown.any { id -> h.matches(id, byId[id]?.title ?: pickTitle.orEmpty()) } }.take(3)
        lines += "In the way: " + if (hurdles.isEmpty()) "nothing recorded." else hurdles.joinToString("; ") { h -> "\"${h.title}\" blocks \"${h.want}\"" + (h.ways.firstOrNull()?.let { ", way through: \"$it\"" } ?: "") }
        val states = ws.list("state").filter { s -> long(s, "until_ms")?.let { it > t } ?: true }
        fun slot(n: String) = states.firstOrNull { str(it, "slot") == n }?.let { str(it, "value") } ?: "unknown"
        lines += "Energy: ${slot("energy")}; place: ${slot("location")}."

        PhoneChangeText.line(changes.all(), c::describe, privateAllowed)?.let { lines += it }
        LocalGraphContext.queueSummary(LocalGraphContext.queueSnapshotOf(queueView()))?.let { lines += it }
        return "(read ${c.describe(ws.readAt)})\n" + lines.joinToString("\n")
    }
}
