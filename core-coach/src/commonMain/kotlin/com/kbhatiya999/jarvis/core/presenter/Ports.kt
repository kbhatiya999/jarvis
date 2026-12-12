package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.GtdContext
import com.kbhatiya999.jarvis.core.memory.ItemDetail
import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.NowPicker
import com.kbhatiya999.jarvis.core.memory.ParaTree
import com.kbhatiya999.jarvis.core.memory.QueueView
import com.kbhatiya999.jarvis.core.memory.WeeklyReviewPack
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.persona.PersonaPlugin

/** What the presenters read. `:shared` backs it with `Memory`'s existing read calls; tests back it with plain values. Reads only: nothing here changes anything. */
interface CoachReads {
    fun nowState(gtd: GtdContext): NowPicker.State
    fun dayPlan(): LivingDay.Plan?
    fun queueView(): QueueView.View
    fun paraTree(privateAllowed: Boolean): ParaTree.Tree
    fun journal(): List<JournalEntry>
    fun weeklyReviewSteps(): List<WeeklyReviewPack.Step>
    fun itemDetail(id: String): ItemDetail?
    fun personas(): List<PersonaPlugin>
    fun activePersonaId(): String

    /** The small number a Settings group shows (a failed write, a sign-in to renew). Plan 78 fills it; empty until then. */
    fun settingsBadges(): Map<SettingsGroup, Int> = emptyMap()
}

/** What the presenters may do. Deliberately narrow: [handOverBacklog] is the only way a presenter reaches the Gemini app, and only from the queue sheet. */
interface CoachActions {
    fun blockItem(id: String, title: String, blocker: String, done: (String) -> Unit)

    /** Hands the queued requests to the Gemini app (the Gemini-tab-only rule: `HandOffOnlyInGeminiTabGuardTest`). Returns the line to show. */
    suspend fun handOverBacklog(): String

    /** Drops a waiting request / undoes a queued phone change; both are local and touch nothing of Gemini. */
    fun dropQueued(id: String)
    fun undoQueued(id: String)

    fun selectPersona(id: String)

    /** Marks an area as reviewed now; returns the line to show. */
    suspend fun markAreaReviewed(areaId: String): String
}
