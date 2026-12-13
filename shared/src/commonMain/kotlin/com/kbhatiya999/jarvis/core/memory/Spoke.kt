package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget

/**
 * 86/0.4 Nudge outcomes live on the phone (`SPOKE` is no longer queued or sent to the graph); only [lapsedToSend] remains here so unraised planned steps still close in Neo4j. Pure.
 */
object Spoke {
    /**
     * The lapsed steps Gemini should hear about: not told before ([sent], by [lapseKey]), not the phone's own, and not one that was raised (handled in the [ledger]). Pure.
     */
    fun lapsedToSend(lapses: List<PlanReducer.Lapse>, ledger: Ledger, sent: Set<String>, lapseKey: (PlanReducer.Lapse) -> String): List<PlanReducer.Lapse> =
        lapses.filter { lapseKey(it) !in sent && it.moveId?.startsWith(ChangeTarget.PHONE_PREFIX) != true && !ledger.handled(ReminderIdentity.key(it.aboutId, it.dueMs).toString()) }
}
