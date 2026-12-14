package com.kbhatiya999.jarvis.living

import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/*
 * 87/0.1 What the v2 screens read and write (docs/handover/87-v2-screens.md). Screens talk only to [LivingV2.reads] and
 * [LivingV2.actions]; the phone copy is behind them, a stand-in before it is installed.
 */

enum class Pillar(val label: String) { PROJECTS("Projects"), AREAS("Areas"), RESOURCES("Resources"), ARCHIVE("Archive") }

/** One next action as Engage shows it. [priority] is the graph's `criticality`. */
data class EngageRow(
    val id: String, val title: String, val context: String?, val projectId: String?, val project: String?,
    val minutes: Int? = null, val energy: String? = null, val priority: Int = 0, val dueMs: Long? = null,
)

data class WaitingItem(val id: String, val title: String, val who: String?, val sinceMs: Long?)

/** A PARA folder: a project, area or resource. [pending] says a move waits for Gemini. */
data class FolderRow(
    val id: String, val title: String, val pillar: Pillar, val standard: String? = null,
    val notes: Int = 0, val links: Int = 0, val status: String? = null, val pending: String? = null,
)

/** A note or a link inside a folder. */
data class FolderItem(val id: String, val title: String, val body: String? = null, val url: String? = null)

/** H5 purpose, H4 vision, H3 goals: text the owner writes. */
data class HorizonNote(val level: Int, val id: String?, val text: String)

data class AreaReview(val id: String, val title: String, val standard: String?, val stalled: Int, val reviewedMs: Long?)

/** H1. Stalled = no next action, no waiting-for, no coming calendar entry. */
data class ProjectIndexRow(
    val id: String, val title: String, val area: String?, val next: String?, val focus: Boolean, val stalled: Boolean, val hasFolder: Boolean,
)

/** One thing to clarify in the In-Tray. [tickler]: it came back from a tickler today. */
data class TrayItem(val id: String, val title: String, val detail: String? = null, val tickler: Boolean = false)

data class DayInfo(val id: String, val title: String)

enum class ClarifyRoute { DO_NOW, NEXT_ACTION, CALENDAR, WAITING, PROJECT, SOMEDAY, TICKLER, REFERENCE, TRASH }

/** How an In-Tray item was clarified, with what the route needs. A project needs [outcome] and [firstAction]. */
data class Clarified(
    val route: ClarifyRoute, val context: String? = null, val dateMs: Long? = null, val who: String? = null,
    val outcome: String? = null, val firstAction: String? = null, val pillar: Pillar? = null, val folderId: String? = null,
)

interface V2Reads {
    fun contexts(): List<String>
    fun engageRows(): List<EngageRow>
    fun waitingItems(): List<WaitingItem>
    fun folders(pillar: Pillar): List<FolderRow>
    fun folderItems(folderId: String): List<FolderItem>
    fun horizonNotes(): List<HorizonNote>
    fun areaReviews(): List<AreaReview>
    fun projectIndex(): List<ProjectIndexRow>
    fun trayItems(): List<TrayItem>
    fun dayInfo(dateIso: String): List<DayInfo>
    fun ticklers(dateIso: String): List<TrayItem>
}

interface V2Actions {
    fun clarify(itemId: String, title: String, how: Clarified): Outcome
    fun setTickler(id: String, dateIso: String?): Outcome
    fun setFocus(projectId: String, on: Boolean): Outcome
    /** The date comes off and the item becomes a next action in Engage. */
    fun unschedule(id: String): Outcome
    /** Queued for Gemini; Archive for a project goes through [completeAndExtract]. */
    fun moveTo(id: String, to: Pillar): Outcome
    /** [keep]: note or link id to its own destination folder id; the rest of the folder goes to Archive. */
    fun completeAndExtract(projectId: String, keep: Map<String, String>): Outcome
    fun addToFolder(folderId: String, title: String, body: String?, url: String?): Outcome
    fun setHorizon(level: Int, text: String): Outcome
}

object LivingV2 {
    @Volatile var reads: V2Reads = V2StandIn
    @Volatile var actions: V2Actions = V2StandIn
}

/** Made-up rows so the screens draw before the phone copy is installed (and in previews). */
object V2StandIn : V2Reads, V2Actions {
    override fun contexts() = listOf("desk", "home", "calls", "errands", "anywhere")
    override fun engageRows() = listOf(
        EngageRow("t1", "Fill the passport form", "desk", "p1", "Passport renewal", 15, null, 2),
        EngageRow("t2", "Reply to the team note", "desk", null, null),
        EngageRow("t3", "Draft the meetup talk", "home", "p3", "Talk at the meetup", null, "low"),
    )
    override fun waitingItems() = listOf(WaitingItem("w1", "Invoice from the plumber", "Ravi", null))
    override fun folders(pillar: Pillar) = when (pillar) {
        Pillar.PROJECTS -> listOf(FolderRow("p1", "Passport renewal", pillar, notes = 3, links = 1))
        Pillar.AREAS -> listOf(FolderRow("a1", "Health", pillar, "Sleep 7 h, walk daily", notes = 4))
        Pillar.RESOURCES -> listOf(FolderRow("r1", "Recipes", pillar, notes = 12))
        Pillar.ARCHIVE -> listOf(FolderRow("x1", "Old flat move", pillar, status = "done", notes = 9))
    }
    override fun folderItems(folderId: String) = listOf(FolderItem("n1", "Form checklist", "Photo, old passport, fee"), FolderItem("n2", "Passport office", url = "https://example.com"))
    override fun horizonNotes() = listOf(HorizonNote(5, null, ""), HorizonNote(4, null, ""), HorizonNote(3, null, ""))
    override fun areaReviews() = listOf(AreaReview("a1", "Health", "Sleep 7 h, walk daily", 1, null))
    override fun projectIndex() = listOf(
        ProjectIndexRow("p1", "Passport renewal", "Home", "Fill the passport form", focus = true, stalled = false, hasFolder = true),
        ProjectIndexRow("p2", "Balcony garden", "Home", null, focus = true, stalled = true, hasFolder = false),
    )
    override fun trayItems() = listOf(TrayItem("c1", "Garage stuff, sell the old bike?"), TrayItem("c2", "Ask Ravi about the invoice"))
    override fun dayInfo(dateIso: String) = emptyList<DayInfo>()
    override fun ticklers(dateIso: String) = emptyList<TrayItem>()
    override fun clarify(itemId: String, title: String, how: Clarified) = Outcome.SAVED_WILL_SYNC
    override fun setTickler(id: String, dateIso: String?) = Outcome.SAVED_WILL_SYNC
    override fun setFocus(projectId: String, on: Boolean) = Outcome.SAVED_WILL_SYNC
    override fun unschedule(id: String) = Outcome.SAVED_WILL_SYNC
    override fun moveTo(id: String, to: Pillar) = Outcome.QUEUED_FOR_GEMINI
    override fun completeAndExtract(projectId: String, keep: Map<String, String>) = Outcome.QUEUED_FOR_GEMINI
    override fun addToFolder(folderId: String, title: String, body: String?, url: String?) = Outcome.SAVED_WILL_SYNC
    override fun setHorizon(level: Int, text: String) = Outcome.SAVED_WILL_SYNC
}

/** 87/0.1 The v2 reads over the phone copy. Writes arrive with 87/0.2 and 87/0.3; until then they are the stand-in's. */
class V2Phone(private val jarvis: Jarvis) : V2Reads, V2Actions by V2StandIn {
    private val memory get() = jarvis.memory
    private val clock get() = jarvis.agent.clock
    private fun cat(): List<CatalogueEntry> = memory.livingCatalogue().filter { it.visibility != "vault" }
    private fun today() = clock.localDate(jarvis.platform.nowMillis())
    private fun hiddenByTickler(e: CatalogueEntry) = e.ticklerDate != null && e.ticklerDate!! > today()
    /** Plain notes and links: not a checklist, day information or horizon note. */
    private fun isSupport(e: CatalogueEntry) = e.kinds.isEmpty() && e.noteKind !in setOf("checklist", "day_info", "horizon", "journal")

    override fun contexts(): List<String> {
        val seen = engageRows().mapNotNull { it.context }
        return (listOf("desk", "home", "calls", "errands", "anywhere") + seen).distinct()
    }

    override fun engageRows(): List<EngageRow> {
        val byId = cat().associateBy { it.id }
        return LivingData.reads.list(ListKind.NEXT_ACTIONS).sections.flatMap { s -> s.rows.map { s.title to it } }
            .filter { (_, r) -> r.actionable }
            .mapNotNull { (section, r) ->
                val e = byId[r.id]
                if (e != null && hiddenByTickler(e)) return@mapNotNull null
                val home = e?.homeId?.let(byId::get)?.takeIf { "Project" in it.kinds }
                EngageRow(r.id, r.title, e?.fit ?: section, home?.id, home?.title, e?.minutes, e?.energy, e?.criticality ?: 0, e?.dueMs)
            }
    }

    override fun waitingItems(): List<WaitingItem> {
        val byId = cat().associateBy { it.id }
        return LivingData.reads.list(ListKind.WAITING).sections.flatMap { it.rows }.map { r ->
            val e = byId[r.id]
            WaitingItem(r.id, r.title, e?.waitingOn ?: r.detail, e?.waitingSinceMs)
        }
    }

    override fun folders(pillar: Pillar): List<FolderRow> {
        val all = cat()
        val support = all.filter { isSupport(it) && !it.archived }.groupBy { it.homeId }
        fun row(e: CatalogueEntry, p: Pillar): FolderRow {
            val items = support[e.id].orEmpty()
            return FolderRow(e.id, e.title, p, e.standard, items.count { it.url == null }, items.count { it.url != null }, e.status)
        }
        return when (pillar) {
            // just in time: only projects that hold notes or links have a folder
            Pillar.PROJECTS -> all.filter { "Project" in it.kinds && !it.archived && it.status in listOf(null, "active", "waiting") && support[it.id].orEmpty().isNotEmpty() }.map { row(it, pillar) }
            Pillar.AREAS -> all.filter { "Area" in it.kinds && !it.archived }.map { row(it, pillar) }
            Pillar.RESOURCES -> all.filter { "Resource" in it.kinds && !it.archived }.map { row(it, pillar) }
            Pillar.ARCHIVE -> all.filter { it.archived && it.kinds.any { k -> k in setOf("Project", "Area", "Resource") } }.map { row(it, pillar) }
        }.sortedBy { it.title.lowercase() }
    }

    override fun folderItems(folderId: String): List<FolderItem> =
        cat().filter { it.homeId == folderId && isSupport(it) }.map { FolderItem(it.id, it.title, it.body, it.url) }

    override fun horizonNotes(): List<HorizonNote> {
        val notes = cat().filter { it.noteKind == "horizon" }
        return listOf(5, 4, 3).map { level -> notes.firstOrNull { it.level == level }.let { HorizonNote(level, it?.id, it?.body ?: it?.title.orEmpty()) } }
    }

    override fun projectIndex(): List<ProjectIndexRow> {
        val all = cat()
        val now = jarvis.platform.nowMillis()
        val supportHomes = all.filter { isSupport(it) }.mapNotNull { it.homeId }.toSet()
        val dated = all.filter { "Appointment" in it.kinds && (it.startsMs ?: 0) > now }.mapNotNull { it.homeId }.toSet()
        return all.filter { "Project" in it.kinds && !it.archived && it.status in listOf(null, "active", "waiting") }.map { p ->
            val stalled = (p.nextActions ?: p.openTasks ?: 0) == 0 && p.waitingOn == null && p.id !in dated
            ProjectIndexRow(p.id, p.title, p.home, p.nextTask, p.focus, stalled, p.id in supportHomes)
        }.sortedWith(compareByDescending<ProjectIndexRow> { it.focus }.thenByDescending { it.stalled }.thenBy { it.title.lowercase() })
    }

    override fun areaReviews(): List<AreaReview> {
        val stalledByArea = projectIndex().filter { it.stalled }.groupingBy { it.area }.eachCount()
        return cat().filter { "Area" in it.kinds && !it.archived }.map { AreaReview(it.id, it.title, it.standard, stalledByArea[it.title] ?: 0, it.reviewedMs) }
    }

    override fun trayItems(): List<TrayItem> {
        val back = ticklers(today()).map { it.copy(tickler = true) }
        val inbox = LivingData.reads.list(ListKind.INBOX).sections.flatMap { it.rows }.filter { !it.id.startsWith("inbox:") }.map { TrayItem(it.id, it.title, it.detail) }
        return back + inbox
    }

    override fun dayInfo(dateIso: String): List<DayInfo> = cat().filter { it.noteKind == "day_info" && it.onDate == dateIso }.map { DayInfo(it.id, it.title) }

    override fun ticklers(dateIso: String): List<TrayItem> =
        cat().filter { it.ticklerDate == dateIso && it.status in listOf(null, "active") }.map { TrayItem(it.id, it.title, "Back from a tickler") }
}

fun installV2(jarvis: Jarvis) = V2Phone(jarvis).also { LivingV2.reads = it; LivingV2.actions = it }
