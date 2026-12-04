package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange

/**
 * 30/7.3 What the speak policy did about an item and how the person reacted, as `spoke` changes for Gemini. The ledger already says it ([LedgerRow]); this picks the rows worth telling (a step or a deadline
 * that was raised by voice or notification and has a known reaction), and makes them [PhoneChange]s of the kind `spoke` that go out through the inbox wall's change-log statement like any other. Gemini's apply
 * script settles the Move's outcome from them ([SkillParts.SHAPE_APPLY_SPOKE]), which is what the skill's check-in rule reads (30/7.3). Pure.
 */
object Spoke {
    /** How many go in one batch. */
    const val MAX_BATCH = 25

    /** The change id of a ledger row: the same row always has the same id, so a resend changes nothing in the graph (the statement merges by id). */
    fun id(r: LedgerRow): String = "spoke:${r.key}:${r.batch}"

    /** A row Gemini should hear about: a raise of an item that is a node in the graph (a step or a deadline, not a routine slot, a look, a notice or the person's own timer), reacted to. */
    fun eligible(r: LedgerRow): Boolean =
        (r.origin == Origin.STEP || r.origin == Origin.DEADLINE) && (r.channel == Channel.VOICE || r.channel == Channel.NOTIFY) &&
            (r.reaction == Reaction.ANSWERED || r.reaction == Reaction.IGNORED || r.reaction == Reaction.DECLINED) && ':' !in r.item && r.item.isNotBlank()

    /** The eligible rows not sent yet, oldest first. */
    fun pending(ledger: Ledger, sent: Set<String>): List<LedgerRow> = ledger.rows.filter { eligible(it) && id(it) !in sent }.sortedBy { it.at }

    /**
     * The lapsed steps Gemini should hear about: not told before ([sent], by [lapseKey]), not the phone's own, and not one that was raised (it has a row in the [ledger], so its `spoke` entry settles the Move: a Move is closed by
     * exactly one path, 30/6.1). Pure.
     */
    fun lapsedToSend(lapses: List<PlanReducer.Lapse>, ledger: Ledger, sent: Set<String>, lapseKey: (PlanReducer.Lapse) -> String): List<PlanReducer.Lapse> =
        lapses.filter { lapseKey(it) !in sent && it.moveId?.startsWith(ChangeTarget.PHONE_PREFIX) != true && !ledger.handled(ReminderIdentity.key(it.aboutId, it.dueMs).toString()) }

    /** The words of a reaction in the change's values (what the script maps to a Move outcome). */
    fun reactionWord(r: Reaction): String = when (r) { Reaction.ANSWERED -> "answered"; Reaction.DECLINED -> "declined"; else -> "ignored" }

    /** The `spoke` changes for [rows], made at [now]. No title is sent: the script needs only the item, the step's time, the channel and the reaction. */
    fun changes(rows: List<LedgerRow>, now: Long): List<PhoneChange> = rows.map { r ->
        PhoneChange(
            id(r), now, ChangeKind.SPOKE, ChangeTarget(r.item, "planned", ""),
            buildMap {
                put(PhoneChange.STEP, r.key); r.dueMs?.let { put(PhoneChange.DUE, it.toString()) }
                put(PhoneChange.CHANNEL, r.channel.name.lowercase()); put(PhoneChange.REACTION, reactionWord(r.reaction)); put(PhoneChange.REASON, r.reason.take(200))
            },
            r.reason.take(200), "wake",
        )
    }
}
