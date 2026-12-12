package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.persona.PersonaPlugin
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import com.kbhatiya999.jarvis.core.presenter.CoachActions
import com.kbhatiya999.jarvis.core.presenter.CoachReads

/** 76/3.1 The presenters of `:core-coach` run on `Memory` through these two adapters and nothing else: each line is an existing `Memory` call. */
class MemoryCoachReads(private val memory: Memory) : CoachReads {
    override fun nowState(gtd: GtdContext): NowPicker.State = memory.nowState(gtd)
    override fun dayPlan(): LivingDay.Plan? = memory.dayPlan()
    override fun queueView(): QueueView.View = memory.queueView()
    override fun paraTree(privateAllowed: Boolean): ParaTree.Tree = memory.paraTree(privateAllowed)
    override fun journal(): List<JournalEntry> = memory.journalEntries.value
    override fun weeklyReviewSteps(): List<WeeklyReviewPack.Step> = memory.weeklyReviewSteps()
    override fun settingsBadges(): Map<com.kbhatiya999.jarvis.core.presenter.SettingsGroup, Int> = com.kbhatiya999.jarvis.core.setup.SetupEngine.badges(memory.setupExpired())
    override fun itemDetail(id: String): ItemDetail? = memory.itemDetail(id)
    override fun personas(): List<PersonaPlugin> = PersonaPluginRegistry.all(memory.settings.personaPluginPacks())
    override fun activePersonaId(): String = memory.settings.activePersonaPluginId
}

class MemoryCoachActions(private val memory: Memory) : CoachActions {
    override fun blockItem(id: String, title: String, blocker: String, done: (String) -> Unit) = memory.blockItem(id, title, blocker, done)
    override suspend fun handOverBacklog(): String = memory.handOffBacklog()
    override fun dropQueued(id: String) { memory.dropWaiting(id) }
    override fun undoQueued(id: String) { memory.undoChange(id) }
    override fun selectPersona(id: String) { memory.settings.activePersonaPluginId = id }
    override suspend fun markAreaReviewed(areaId: String): String = memory.markAreaReviewed(areaId).text
}
