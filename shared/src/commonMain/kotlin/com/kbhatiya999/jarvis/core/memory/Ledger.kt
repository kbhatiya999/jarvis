package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** What the person did about something Jarvis raised. [PENDING] until the talk ends (or for ever for a notification nobody answered: that counts as ignored). */
enum class Reaction {
    PENDING,
    /** An addressed turn: the person spoke to Jarvis ([com.kbhatiya999.jarvis.core.LiveSession.lastTurnReplied]), or replied to the notification. A TV does not count. */
    ANSWERED,
    IGNORED,
    /** "Not now": the talk ended at the person's word. Weighs as two ignored raises. */
    DECLINED,
    /** It could not be delivered (busy, locked) and was waited on or dropped: neither a raise nor a strike. */
    UNDELIVERED,
    /** Nothing to react to: a digest entry, a timer. */
    NONE,
    /** 40/4.3 A heavy item was asked "is today a good day?" and the answer was no: neither a strike nor a miss, and the step is not "handled" (it is tried again in the next ask window). Counts in the day's budget. */
    NOT_TODAY,
}

/**
 * 30/3.2 One thing Jarvis raised (or kept for the digest), in the phone's own store. [item] is the id the back-off is counted by (the want, the routine, `changes-ready`); [key] names this exact raise
 * ([ReminderIdentity.Key]: `<item>@<minute>`) so the same step is never raised twice; [batch] is the time of the talk or notification it was part of (one talk with three items is one batch, one interruption).
 */
data class LedgerRow(
    val item: String, val key: String, val at: Long, val batch: Long, val channel: Channel, val reaction: Reaction, val origin: Origin,
    val urgency: Int = 0, val dueMs: Long? = null, val title: String = "", val reason: String = "",
    /** 30/6.3 The kind the tuning counts by: the planned step's action (remind, check-in, coach-toward ...), empty for what has none (a look, a notice). */
    val action: String = "",
)

/**
 * 30/3.2 The ledger of what was raised: an immutable list of [LedgerRow]s with the questions the gate and the planner ask of it, and the text form it is stored in (phone prefs, in the style of the wake log;
 * nothing is written to the graph). Step 6 rebuilds it from the graph's outcome history and derives its tuning from the same rows, so the rows say everything: who, when, how, what came of it.
 *
 * The back-off: each item's cooldown after a raise that was not answered is 1 h, 2 h, 4 h, 8 h, 16 h, then a day ([cooldownMs]); one answered raise ends it. It does not look at `cooldownSeconds` (the wait
 * between talks, 0 by default).
 */
class Ledger(val rows: List<LedgerRow> = emptyList()) {
    /** This ledger with [new] rows added, rows older than [KEEP_MS] before the newest and beyond [MAX_ROWS] forgotten. */
    fun with(new: List<LedgerRow>): Ledger {
        if (new.isEmpty()) return this
        val all = (rows + new)
        val newest = all.maxOf { it.at }
        return Ledger(all.filter { it.at >= newest - KEEP_MS }.takeLast(MAX_ROWS))
    }

    fun isEmpty() = rows.isEmpty()

    /** The raises of [item] that count for its back-off, oldest first: voice and notifications of an origin that strikes, not those that were never delivered. */
    private fun raises(item: String) = rows.filter { it.item == item && it.origin.strikes && it.channel != Channel.DIGEST && it.reaction != Reaction.UNDELIVERED && it.reaction != Reaction.NONE && it.reaction != Reaction.NOT_TODAY }.sortedBy { it.at }

    /** How many unanswered raises in a row [item] has (a declined one counts as two): the answer to the last raise ends the count. */
    fun strikes(item: String): Int {
        var n = 0
        for (r in raises(item).asReversed()) {
            if (r.reaction == Reaction.ANSWERED) break
            n += if (r.reaction == Reaction.DECLINED) 2 else 1
        }
        return n
    }

    /** The time before which [item] is not raised again, or null when it has no cooldown (never raised, or the last raise was answered). */
    fun cooldownEnd(item: String): Long? {
        val last = raises(item).lastOrNull() ?: return null
        val s = strikes(item)
        return if (s == 0) null else last.at + cooldownMs(s)
    }

    /** True when something with this [key] (a step at its minute) was already raised, offered, digested or dropped: it is dealt with. */
    fun handled(key: String): Boolean = rows.any { it.key == key && it.reaction != Reaction.NOT_TODAY }

    /** When [item] was last raised by voice or notification (any origin), or null. */
    fun lastRaiseAt(item: String): Long? = rows.filter { it.item == item && it.channel != Channel.DIGEST && it.reaction != Reaction.UNDELIVERED }.maxOfOrNull { it.at }

    /**
     * True when a deadline found by a look was already dealt with today and nothing about it changed: its last row today was answered or went to the digest (an ignored raise is the back-off's business), at
     * the same or a higher urgency and the same due time. A higher urgency, a moved due time or a new day lets it be raised again.
     */
    fun unchanged(item: String, urgency: Int, dueMs: Long?, dayStartMs: Long): Boolean {
        val last = rows.filter { it.item == item && it.at >= dayStartMs && it.reaction != Reaction.UNDELIVERED }.maxByOrNull { it.at } ?: return false
        if (last.channel != Channel.DIGEST && last.reaction != Reaction.ANSWERED) return false
        return last.urgency >= urgency && last.dueMs == dueMs
    }

    /**
     * 30/7.3 The raises of [item] in the window since [sinceMs] that nobody answered (ignored, or "not now"): the skill's outcome rule counts the same thing from `Move.outcome = 'ignored'`
     * ([OutcomeRule]). Holds are not in the ledger, so none is counted.
     */
    fun ignoredSince(item: String, sinceMs: Long): Int =
        rows.count { it.item == item && it.at >= sinceMs && it.origin.strikes && it.channel != SpeakPolicy.Channel.DIGEST && (it.reaction == Reaction.IGNORED || it.reaction == Reaction.DECLINED) }

    /**
     * 30/6.3 This ledger with the graph's own history laid under it: a row for each closed step the ledger has no row for (same `<item>@<minute>` key), so a reinstalled phone, or a second one, starts
     * with what the person did. A step that was acted on, moved ("snoozed") or dismissed is an answer; an ignored one is ignored. They are of the origin [Origin.HISTORY]: they count for the back-off and
     * the tuning, never for today's budget. Nothing in the ledger is replaced.
     */
    fun withHistory(history: List<com.kbhatiya999.jarvis.core.memory.local.WorkingSet.History>): Ledger {
        val have = rows.mapTo(HashSet()) { it.key }
        val new = history.mapNotNull { h ->
            val at = h.dueMs ?: h.atMs ?: return@mapNotNull null
            val key = ReminderIdentity.key(h.aboutId, at).toString()
            val reaction = when (h.outcome) { "ignored" -> Reaction.IGNORED; "acted", "snoozed", "dismissed" -> Reaction.ANSWERED; else -> return@mapNotNull null }
            if (!have.add(key)) return@mapNotNull null
            LedgerRow(h.aboutId, key, at, at, Channel.VOICE, reaction, Origin.HISTORY, reason = "from the graph: ${h.outcome}", action = h.action)
        }
        return with(new)
    }

    /** True when the person answered [item] (an addressed turn, a reply, or an act on it from Today) at or after [sinceMs]. */
    fun answeredSince(item: String, sinceMs: Long): Boolean = rows.any { it.item == item && it.at >= sinceMs && it.reaction == Reaction.ANSWERED }

    /** The interruptions of the day so far: distinct talks and notifications Jarvis chose to make ([Origin.spends]), not those never delivered. One talk about three items is one. */
    fun spent(dayStartMs: Long): Int = rows.filter { it.at >= dayStartMs && it.origin.spends && it.channel != Channel.DIGEST && it.reaction != Reaction.UNDELIVERED }.map { it.batch }.distinct().size

    /** Today's rows, oldest first. */
    fun today(dayStartMs: Long): List<LedgerRow> = rows.filter { it.at >= dayStartMs }.sortedBy { it.at }

    /** The rows kept for the digest (channel digest) since [dayStartMs], newest first. Step 4.3 shows them on Today. */
    fun digest(dayStartMs: Long): List<LedgerRow> = rows.filter { it.channel == Channel.DIGEST && it.title.isNotBlank() && it.at >= dayStartMs }.sortedByDescending { it.at }

    /** One line per item raised today for the wake's situation text: what was raised, when, how it went. Digest entries and the person's own timers are not listed (nothing was said). */
    fun raisedToday(dayStartMs: Long, describeTime: (Long) -> String): List<String> =
        today(dayStartMs).filter { it.channel != Channel.DIGEST && it.reaction != Reaction.UNDELIVERED && it.title.isNotBlank() }.groupBy { it.item }.map { (_, rs) ->
            val r = rs.last()
            "\"${r.title}\" at ${describeTime(r.at)} (${reactionWords(r.reaction)})"
        }

    /** 40/4.2 The rows of the latest pending batch that are items (a planned step, a routine slot, a deadline: the things a miss is counted for), before they are settled. */
    fun latestPendingItems(): List<LedgerRow> {
        val batch = latestPendingBatch() ?: return emptyList()
        return rows.filter { it.batch == batch && it.reaction == Reaction.PENDING && it.channel != Channel.DIGEST && it.origin.kind == SpeakPolicy.Kind.ITEM && it.origin.strikes && it.origin != Origin.HISTORY }
    }

    /** 40/4.3 The latest pending batch was a heavy item's "is today a good day?" and the answer was no: settled as [Reaction.NOT_TODAY]. */
    fun settleLatestNotToday(): Ledger = settleLatest(Reaction.NOT_TODAY)

    /**
     * 40/4.2 A quiet notification nobody answered for [afterMs] counts as ignored: those rows become [Reaction.IGNORED] and are returned (their items get one miss each). A talk is settled when it ends, so only
     * notifications wait this way.
     */
    fun settleStaleNotifications(now: Long, afterMs: Long): Pair<Ledger, List<LedgerRow>> {
        val stale = rows.filter { it.reaction == Reaction.PENDING && it.channel == Channel.NOTIFY && it.origin.kind != SpeakPolicy.Kind.PERSON && now - it.at >= afterMs }
        if (stale.isEmpty()) return this to emptyList()
        val keys = stale.mapTo(HashSet()) { it.key to it.at }
        return Ledger(rows.map { if ((it.key to it.at) in keys && it.reaction == Reaction.PENDING && it.channel == Channel.NOTIFY) it.copy(reaction = Reaction.IGNORED) else it }) to stale
    }

    /** The batch of the latest talk or notification whose reaction is not known yet, or null. A person's own timer is never in it. */
    fun latestPendingBatch(): Long? = rows.filter { it.reaction == Reaction.PENDING && it.channel != Channel.DIGEST && it.origin.kind != SpeakPolicy.Kind.PERSON }.maxOfOrNull { it.batch }

    /** The latest pending batch got [reaction] (an answer, no answer, a "not now"). No pending batch: nothing changes. */
    fun settleLatest(reaction: Reaction): Ledger {
        val batch = latestPendingBatch() ?: return this
        return Ledger(rows.map { if (it.batch == batch && it.reaction == Reaction.PENDING && it.channel != Channel.DIGEST) it.copy(reaction = reaction) else it })
    }

    /**
     * The latest pending batch could not be spoken ([notified] false: it waits or is dropped: [Reaction.UNDELIVERED]) or went to a quiet notification instead ([notified]: it stays pending, now on the
     * notification channel).
     */
    fun undelivered(notified: Boolean): Ledger {
        val batch = latestPendingBatch() ?: return this
        return Ledger(rows.map {
            if (it.batch != batch || it.reaction != Reaction.PENDING || it.channel == Channel.DIGEST) it
            else if (notified) it.copy(channel = Channel.NOTIFY) else it.copy(reaction = Reaction.UNDELIVERED)
        })
    }

    // ---- the stored text

    fun encode(): String = JsonArray(rows.map { r ->
        buildJsonObject {
            put("i", r.item); put("k", r.key); put("a", r.at); put("b", r.batch); put("c", r.channel.name); put("r", r.reaction.name); put("o", r.origin.name); put("u", r.urgency)
            r.dueMs?.let { put("d", it) }
            if (r.title.isNotEmpty()) put("t", r.title)
            if (r.reason.isNotEmpty()) put("w", r.reason)
            if (r.action.isNotEmpty()) put("x", r.action)
        }
    }).toString()

    companion object {
        val EMPTY = Ledger()
        /** Rows are kept for 14 days (what the weekly page and the tuning of Step 6 read) and at most this many. */
        const val KEEP_MS = 14 * 86_400_000L
        const val MAX_ROWS = 400
        private const val HOUR_MS = 3_600_000L
        const val MAX_COOLDOWN_MS = 24 * HOUR_MS

        /** 1 h after the first unanswered raise, doubling each time (2, 4, 8, 16 h), up to a day. */
        fun cooldownMs(strikes: Int): Long = if (strikes <= 0) 0L else minOf(MAX_COOLDOWN_MS, HOUR_MS shl (strikes - 1).coerceAtMost(5))

        fun reactionWords(r: Reaction) = when (r) {
            Reaction.PENDING -> "no answer yet"
            Reaction.ANSWERED -> "answered"
            Reaction.IGNORED -> "no answer"
            Reaction.DECLINED -> "they said not now"
            Reaction.UNDELIVERED -> "could not be delivered"
            Reaction.NONE -> "noted"
            Reaction.NOT_TODAY -> "they said not today"
        }

        /** The ledger a stored text says; an unreadable or empty one is an empty ledger (never an error: the phone starts over). */
        fun decode(text: String?): Ledger {
            if (text.isNullOrBlank()) return EMPTY
            return try {
                Ledger((Json.parseToJsonElement(text) as? JsonArray).orEmpty().mapNotNull { e ->
                    val o = e as? JsonObject ?: return@mapNotNull null
                    fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                    fun l(k: String) = (o[k] as? JsonPrimitive)?.longOrNull
                    LedgerRow(
                        item = s("i") ?: return@mapNotNull null, key = s("k") ?: return@mapNotNull null, at = l("a") ?: return@mapNotNull null, batch = l("b") ?: l("a") ?: return@mapNotNull null,
                        channel = Channel.entries.firstOrNull { it.name == s("c") } ?: return@mapNotNull null, reaction = Reaction.entries.firstOrNull { it.name == s("r") } ?: Reaction.NONE,
                        origin = Origin.entries.firstOrNull { it.name == s("o") } ?: return@mapNotNull null, urgency = l("u")?.toInt() ?: 0, dueMs = l("d"), title = s("t").orEmpty(), reason = s("w").orEmpty(), action = s("x").orEmpty(),
                    )
                })
            } catch (e: Exception) {
                EMPTY
            }
        }

        /** 30/4.2 The person acted on [item] (done, later, skipped from Today): an answered row that ends its back-off and its climb. It is not a raise and not counted in the budget. */
        fun acted(item: String, title: String, at: Long) = LedgerRow(item, "acted:$item@${ReminderIdentity.minute(at)}", at, at, Channel.NOTIFY, Reaction.ANSWERED, Origin.ACTED, title = title, reason = "the person acted on it")

        /** 30/5.2 [c] was mentioned in a talk the person started (a Home routine's "Hey Jarvis") and so answered: it keeps the item's key (a step is not raised again) and is not a raise, not a strike, not counted in the budget. */
        fun answeredRow(c: SpeakPolicy.Candidate, at: Long, reason: String) = LedgerRow(c.id, c.key, at, at, Channel.VOICE, Reaction.ANSWERED, Origin.ACTED, c.urgency, c.dueMs, c.title, reason)

        /** A row for [c] raised at [at] as part of the batch [batch] by [channel]. */
        fun row(c: SpeakPolicy.Candidate, at: Long, batch: Long, channel: Channel, reaction: Reaction, reason: String = "") =
            LedgerRow(c.id, c.key, at, batch, channel, reaction, c.origin, c.urgency, c.dueMs, c.title, reason, c.action)
    }
}
