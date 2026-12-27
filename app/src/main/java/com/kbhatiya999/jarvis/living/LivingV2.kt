package com.kbhatiya999.jarvis.living

import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.Contract
import com.kbhatiya999.jarvis.core.memory.StalledProjects
import com.kbhatiya999.jarvis.core.memory.TrayContext
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/*
 * 87/0.1 What the v2 screens read and write (docs/handover/87-v2-screens.md). Screens talk only to [LivingV2.reads] and
 * [LivingV2.actions]; the phone copy is behind them, a stand-in before it is installed.
 */

/** [label] is the page's name in code and speech; [plain] is what is shown (T82a). */
enum class Pillar(val label: String, val plain: String) {
    PROJECTS("Projects", "Working on"), AREAS("Areas", "Parts of life"), RESOURCES("Resources", "Kept"), ARCHIVE("Archive", "Finished and old")
}

/** One next action as Engage shows it. [priority] is the graph's `criticality`. */
data class EngageRow(
    val id: String, val title: String, val context: String?, val projectId: String?, val project: String?,
    val minutes: Int? = null, val energy: String? = null, val priority: Int = 0, val dueMs: Long? = null,
    val dueKind: String? = null, val isBill: Boolean = false, val kinds: Set<String> = emptySet(),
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
    /** 87/6.1 What the capture names and is attached to (offline). */
    fun trayContext(text: String): TrayContext.Result
    /** 87/6.1 The AI button: a short summary of the capture from that context. */
    suspend fun summariseTray(text: String): Result<String>
    /** 87/6.1 An item opened from the attached list, and its summary. */
    fun trayDetail(id: String): TrayContext.Detail?
    suspend fun summariseItem(id: String): Result<String>
}

interface V2Actions {
    fun clarify(itemId: String, title: String, how: Clarified): Outcome
    fun setTickler(id: String, dateIso: String?): Outcome
    fun setFocus(projectId: String, on: Boolean): Outcome
    suspend fun addProjectNextAction(projectId: String, projectTitle: String, title: String): Outcome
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
    override fun trayContext(text: String) = TrayContext.Result(
        listOf(TrayContext.Row("t1", "Photograph the bike", "Task", "mentioned", "Garage cleared", "active", null)),
        listOf(TrayContext.Row("p1", "Garage cleared and sold", "Project", "lives in", "Home", "active", null)),
    )
    override fun trayDetail(id: String) = TrayContext.Detail(TrayContext.Row(id, "Garage cleared and sold", "Project", "opened", "Home", "active", null), listOf("Outcome: Garage cleared and sold"), listOf(TrayContext.Row("t1", "Photograph the bike", "Task", "part of it", "Garage cleared", "active", null)))
    override suspend fun summariseItem(id: String) = Result.success("A project to clear the garage; the next step is photographing the bike.")
    override suspend fun summariseTray(text: String) = Result.success("This is about selling the old bike as part of clearing the garage. Nothing is scheduled yet; decide if it is a next action.")
    override fun clarify(itemId: String, title: String, how: Clarified) = Outcome.SAVED_WILL_SYNC
    override fun setTickler(id: String, dateIso: String?) = Outcome.SAVED_WILL_SYNC
    override fun setFocus(projectId: String, on: Boolean) = Outcome.SAVED_WILL_SYNC
    override suspend fun addProjectNextAction(projectId: String, projectTitle: String, title: String) = Outcome.SAVED_WILL_SYNC
    override fun unschedule(id: String) = Outcome.SAVED_WILL_SYNC
    override fun moveTo(id: String, to: Pillar) = Outcome.QUEUED_FOR_GEMINI
    override fun completeAndExtract(projectId: String, keep: Map<String, String>) = Outcome.QUEUED_FOR_GEMINI
    override fun addToFolder(folderId: String, title: String, body: String?, url: String?) = Outcome.SAVED_WILL_SYNC
    override fun setHorizon(level: Int, text: String) = Outcome.SAVED_WILL_SYNC
}

/** 87/0.1 to 87/0.3 The v2 reads and writes over the phone copy. */
class V2Phone(private val jarvis: Jarvis) : V2Reads, V2Actions {
    private val tray get() = jarvis.app.tray
    private val clock get() = jarvis.agent.clock
    private fun cat(): List<CatalogueEntry> = tray.livingCatalogue().filter { it.visibility != "vault" }
    private fun today() = clock.localDate(jarvis.platform.nowMillis())
    private fun hiddenByTickler(e: CatalogueEntry) = e.ticklerDate != null && e.ticklerDate!! > today()
    /** Support notes and links: plain notes plus typed reference notes (not checklists, day info, horizon or journal notes). */
    private val supportNoteKinds = setOf("Principle", "Protocol", "Lesson", "Dynamic", "Price")
    private fun isSupport(e: CatalogueEntry) =
        (e.kinds.isEmpty() || (e.visibility == "normal" && e.kinds.all { it in supportNoteKinds })) &&
            e.noteKind !in setOf("checklist", "day_info", "horizon", "journal")
    /** A project paused by the owner (`status = "paused"` or `waiting_on = "paused"` while not ended). */
    private fun isPausedProject(e: CatalogueEntry) =
        "Project" in e.kinds && (e.status == "paused" || (e.waitingOn == "paused" && e.status in listOf(null, "active", "waiting")))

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
                EngageRow(
                    r.id, r.title, e?.fit ?: section, home?.id, home?.title,
                    e?.minutes, e?.energy, e?.criticality ?: 0, e?.dueMs,
                    dueKind = e?.dueKind, isBill = e?.isBill == true, kinds = e?.kinds?.toSet().orEmpty(),
                )
            }
    }

    override fun waitingItems(): List<WaitingItem> {
        val byId = cat().associateBy { it.id }
        val wfById = tray.currentWorkingSet()?.waitingFor.orEmpty().associateBy { it.id }
        return LivingData.reads.list(ListKind.WAITING).sections.flatMap { it.rows }.map { r ->
            val e = byId[r.id]
            val wf = wfById[r.id]
            // 92/3.24 pull person/waitingOn and sinceMs from WorkingSet.waitingFor too so Engage -> Waiting shows "since <date>"
            val who = wf?.person?.ifBlank { null }
                ?: wf?.waitingOn?.ifBlank { null }
                ?: e?.waitingOn?.ifBlank { null }
                ?: r.detail?.removePrefix("Waiting on ")?.substringBefore(" · ")?.ifBlank { null }
            WaitingItem(r.id, r.title, who, wf?.sinceMs ?: e?.waitingSinceMs)
        }
    }

    override fun folders(pillar: Pillar): List<FolderRow> {
        val all = cat()
        // 92/3.31 Archive folders include archived support notes/links in their counts
        val support = all.filter { isSupport(it) && (pillar == Pillar.ARCHIVE || !it.archived) }.groupBy { it.homeId }
        fun row(e: CatalogueEntry, p: Pillar): FolderRow {
            val items = support[e.id].orEmpty()
            // 92/3.24 + 92/3.31 Archive folders use only paused / done / dropped / archived
            val status = if (p == Pillar.ARCHIVE) when (e.status) {
                "waiting", "paused" -> "paused"
                "done" -> "done"
                "dropped", "declined", "lapsed" -> "dropped"
                else -> if (isPausedProject(e)) "paused" else "archived"
            } else e.status
            return FolderRow(e.id, e.title, p, e.standard, items.count { it.url == null }, items.count { it.url != null }, status, tray.pending(e.id))
        }
        return when (pillar) {
            // just in time: only projects that hold notes or links have a folder
            Pillar.PROJECTS -> all.filter { "Project" in it.kinds && !it.archived && it.status in listOf(null, "active", "waiting") && !isPausedProject(it) && support[it.id].orEmpty().isNotEmpty() }.map { row(it, pillar) }
            Pillar.AREAS -> all.filter { "Area" in it.kinds && !it.archived }.map { row(it, pillar) }
            Pillar.RESOURCES -> all.filter { "Resource" in it.kinds && !it.archived }.map { row(it, pillar) }
            Pillar.ARCHIVE -> all.filter { (it.archived || isPausedProject(it)) && it.kinds.any { k -> k in setOf("Project", "Area", "Resource") } }.map { row(it, pillar) }
        }.sortedBy { it.title.lowercase() }
    }

    override fun folderItems(folderId: String): List<FolderItem> =
        cat().filter { it.homeId == folderId && isSupport(it) }.map { FolderItem(it.id, it.title, it.body, it.url) }

    override fun horizonNotes(): List<HorizonNote> {
        val notes = cat().filter { it.noteKind == "horizon" }
        return listOf(5, 4, 3).map { level -> notes.firstOrNull { it.level == level }.let { HorizonNote(level, it?.id, it?.body ?: it?.title.orEmpty()) } }
    }

    // 92/3.24 single source for H1 project rows and H2 area stalled counts (Projects link to Areas via SERVES, not p.home)
    private fun projectIndexAndStalledByArea(): Pair<List<ProjectIndexRow>, Map<String, Int>> {
        val all = cat()
        val now = jarvis.platform.nowMillis()
        val areas = all.filter { "Area" in it.kinds && !it.archived }
        val areaTitleById = areas.associate { it.id to it.title }
        val areaIdByTitle = areas.associate { it.title to it.id }
        val supportHomes = all.filter { isSupport(it) }.mapNotNull { it.homeId }.toSet()
        val openChildIds = StalledProjects.openChildProjectIds(all, now)
        val datedIds = StalledProjects.upcomingAppointmentProjectIds(all, now)
        val stalledByArea = HashMap<String, Int>()
        val rows = all.filter { "Project" in it.kinds && !it.archived && it.status in listOf(null, "active", "waiting") && !isPausedProject(it) }.map { p ->
            val areaId = p.servesId ?: p.homeId ?: p.home?.let(areaIdByTitle::get)
            val areaTitle = areaId?.let(areaTitleById::get) ?: p.home
            val stalled = StalledProjects.isStalled(p, openChildIds, datedIds)
            if (stalled && areaId != null) stalledByArea[areaId] = (stalledByArea[areaId] ?: 0) + 1
            ProjectIndexRow(p.id, p.title, areaTitle, p.nextTask, p.focus, stalled, p.id in supportHomes)
        }.sortedWith(compareByDescending<ProjectIndexRow> { it.focus }.thenByDescending { it.stalled }.thenBy { it.title.lowercase() })
        return rows to stalledByArea
    }

    override fun projectIndex(): List<ProjectIndexRow> = projectIndexAndStalledByArea().first

    override fun areaReviews(): List<AreaReview> {
        val stalledByArea = projectIndexAndStalledByArea().second
        return cat().filter { "Area" in it.kinds && !it.archived }.map { AreaReview(it.id, it.title, it.standard, stalledByArea[it.id] ?: 0, it.reviewedMs) }
    }

    override fun trayItems(): List<TrayItem> {
        // every tickler that has come due, not only today's: a missed morning must not lose it
        val due = today()
        val back = cat().filter { e -> e.ticklerDate?.let { it <= due } == true && e.status in listOf(null, "active") }.map { TrayItem(it.id, it.title, "Back from a tickler", tickler = true) }
        val inbox = LivingData.reads.list(ListKind.INBOX).sections.flatMap { it.rows }.filter { !it.id.startsWith("inbox:") }.map { TrayItem(it.id, it.title, it.detail) }
        return (back + inbox).distinctBy { it.id }
    }

    override fun trayContext(text: String) = tray.trayContext(text)
    override suspend fun summariseTray(text: String) = tray.summariseTray(text)
    override fun trayDetail(id: String) = tray.trayDetail(id)
    override suspend fun summariseItem(id: String) = tray.summariseItem(id)

    override fun dayInfo(dateIso: String): List<DayInfo> = cat().filter { it.noteKind == "day_info" && it.onDate == dateIso }.map { DayInfo(it.id, it.title) }

    override fun ticklers(dateIso: String): List<TrayItem> =
        cat().filter { it.ticklerDate == dateIso && it.status in listOf(null, "active") }.map { TrayItem(it.id, it.title, "Back from a tickler") }

    // ---- 87/0.2 GTD writes (direct) and 87/0.3 PARA (queued for Gemini) ----
    private fun titleOf(id: String) = cat().firstOrNull { it.id == id }?.title ?: id
    private fun saidIds() = tray.currentWorkingSet()?.list("fresh").orEmpty().mapNotNull { (it["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content }.toSet()
    private fun result(ok: Boolean) = if (ok && tray.livingCanWriteDirect()) Outcome.APPLIED else Outcome.SAVED_WILL_SYNC

    override fun clarify(itemId: String, title: String, how: Clarified): Outcome {
        val file = how.pillar?.name?.lowercase()
        val ok = tray.clarify(itemId, title, com.kbhatiya999.jarvis.core.memory.V2Clarify(how.route.name.lowercase(), how.context, how.dateMs, how.who, how.outcome, how.firstAction, file), itemId in saidIds())
        return if (file != null) Outcome.QUEUED_FOR_GEMINI else result(ok)
    }
    override fun setTickler(id: String, dateIso: String?) = result(true).also { tray.setTickler(id, titleOf(id), dateIso) }
    override fun setFocus(projectId: String, on: Boolean) = result(true).also { tray.setFocus(projectId, titleOf(projectId), on) }
    override suspend fun addProjectNextAction(projectId: String, projectTitle: String, title: String): Outcome {
        val clean = title.trim()
        if (clean.isEmpty()) return Outcome.APPLIED
        val wall = jarvis.memory.wall
        val supportsAddTask = Contract.supports(tray.currentWorkingSet()?.handshake, Contract.F_ITEM_CODES)
        val hasItem = jarvis.app.items.itemDetail(projectId) != null
        val canDirect = tray.livingCanWriteDirect()
        val canUseAddTask = hasItem && (if (wall) supportsAddTask else canDirect)
        // 144/6.2 the in-tray fallback stores words as normal, so a private project's step is not put there
        fun keepInTray(): Outcome {
            if (!jarvis.memory.enabled || cat().firstOrNull { it.id == projectId }?.visibility != "normal") return Outcome.NOT_SAVED
            jarvis.memory.livingCapture("$projectTitle: next action: $clean")
            return Outcome.KEPT_NOT_ADDED
        }
        if (!canUseAddTask) return keepInTray()
        val res = jarvis.app.items.addProjectNextAction(projectId, clean)
        if (!res.ok) return keepInTray()
        return Outcome.SAVED_WILL_SYNC // 144/6.2 a direct write may only be queued: never "Done"
    }
    override fun unschedule(id: String) = result(true).also { tray.unschedule(id, titleOf(id)) }
    override fun moveTo(id: String, to: Pillar): Outcome {
        val e = cat().firstOrNull { it.id == id }
        tray.para(id, e?.title ?: id, e?.kinds?.firstOrNull() ?: "Note", "para_move", mapOf(com.kbhatiya999.jarvis.core.memory.local.PhoneChange.TO to to.label), "Move to ${to.label}")
        return Outcome.QUEUED_FOR_GEMINI
    }
    override fun completeAndExtract(projectId: String, keep: Map<String, String>): Outcome {
        val values = mapOf(com.kbhatiya999.jarvis.core.memory.local.PhoneChange.TO to "Archive", "keep" to keep.entries.joinToString(";") { "${it.key}>${it.value}" })
        tray.para(projectId, titleOf(projectId), "Project", "complete_extract", values, "Complete and extract: ${keep.size} kept")
        return Outcome.QUEUED_FOR_GEMINI
    }
    override fun addToFolder(folderId: String, title: String, body: String?, url: String?) = result(true).also { tray.addNote(folderId, title, body, url) }
    override fun setHorizon(level: Int, text: String) = result(true).also { tray.setHorizon(level, text) }

}

fun installV2(jarvis: Jarvis) = V2Phone(jarvis).also { LivingV2.reads = it; LivingV2.actions = it }
