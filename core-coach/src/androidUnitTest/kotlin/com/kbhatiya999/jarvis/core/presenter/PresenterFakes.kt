package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.GtdContext
import com.kbhatiya999.jarvis.core.memory.ItemDetail
import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.NowPicker
import com.kbhatiya999.jarvis.core.memory.ParaHealth
import com.kbhatiya999.jarvis.core.memory.ParaTree
import com.kbhatiya999.jarvis.core.memory.QueueView
import com.kbhatiya999.jarvis.core.memory.WeeklyReviewPack
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.persona.PersonaPlugin
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry

fun pick(id: String, title: String) = NowPicker.ActionPick(id, title, null, false, null, "normal", 0, null)

fun nowState(primary: NowPicker.ActionPick? = null, clear: String = "Nothing is left today.") = NowPicker.State(
    anchors = NowPicker.AnchorStrip("", null, null), primary = primary, alternates = emptyList(),
    routines = NowPicker.RoutinesLeft(0, emptyList()), clearLine = clear,
)

fun emptyTree() = ParaTree.Tree(
    emptyList(), emptyList(), emptyList(), ParaTree.Archive(0, emptyMap(), emptyList()), emptyList(), emptyList(),
    ParaTree.Counts(0, false, emptyMap(), 0, 0, 0, 0, 0, 0, 0), emptyMap(), ParaHealth.Report(),
)

fun detail(id: String, title: String, homeId: String? = null) = ItemDetail(
    id = id, title = title, kind = "Task", code = null, altCodes = emptyList(), pendingSync = false, status = "active", paused = false, archived = false,
    visibility = "normal", homeId = homeId, homeTitle = null, servesId = null, paraAnchor = null, horizon = null, band = null, fit = null, dueMs = null,
    dueKind = null, startsMs = null, endsMs = null, nudgeMs = null, winStart = null, winEnd = null, waitingOn = null, wakeAtMs = null, heavy = false,
    outcome = null, openTasks = null, doneTasks = null, childTasks = emptyList(), hurdles = emptyList(), protocols = emptyList(), dependsOn = emptyList(),
)

class FakeReads : CoachReads {
    var now = nowState()
    var queue = QueueView.View(emptyList())
    var tree = emptyTree()
    var entries: List<JournalEntry> = emptyList()
    var items: Map<String, ItemDetail> = emptyMap()
    var active = PersonaPluginRegistry.DEFAULT_ID
    var badges: Map<SettingsGroup, Int> = emptyMap()
    val nowAsked = ArrayList<GtdContext>()

    override fun nowState(gtd: GtdContext): NowPicker.State { nowAsked += gtd; return now }
    override fun dayPlan(): LivingDay.Plan? = null
    override fun queueView() = queue
    override fun paraTree(privateAllowed: Boolean) = tree
    override fun journal() = entries
    override fun weeklyReviewSteps(): List<WeeklyReviewPack.Step> = emptyList()
    override fun itemDetail(id: String) = items[id]
    override fun personas(): List<PersonaPlugin> = PersonaPluginRegistry.builtIn
    override fun activePersonaId() = active
    override fun settingsBadges() = badges
}

class FakeActions(private val reads: FakeReads) : CoachActions {
    val blocked = ArrayList<Triple<String, String, String>>()
    var handOvers = 0
    var handOverLine = "Handed over."
    var failHandOver = false

    override fun blockItem(id: String, title: String, blocker: String, done: (String) -> Unit) { blocked += Triple(id, title, blocker); done("Blocked $title.") }
    override suspend fun handOverBacklog(): String { handOvers++; if (failHandOver) error("offline"); return handOverLine }
    val dropped = ArrayList<String>()
    val undone = ArrayList<String>()
    override fun dropQueued(id: String) { dropped += id }
    override fun undoQueued(id: String) { undone += id }
    override fun selectPersona(id: String) { reads.active = id }
    val reviewed = ArrayList<String>()
    override suspend fun markAreaReviewed(areaId: String): String { reviewed += areaId; return "Reviewed." }
}
