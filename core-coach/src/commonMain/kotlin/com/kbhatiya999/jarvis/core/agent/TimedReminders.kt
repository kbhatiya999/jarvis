package com.kbhatiya999.jarvis.core.agent

import com.kbhatiya999.jarvis.core.KeyValueStore
import com.kbhatiya999.jarvis.core.Prompts
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.ReminderIdentity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Timed reminders: "remind me at 6 to call Mom". When one is due, Jarvis says it (active mode) or, when it can't
 * speak, sends a notification. Not to be confused with the standing reminders (core/Reminders.kt: wellbeing
 * nudges on app open, no time). Goals with plans come next, on the same framework. Main thread only.
 */
class TimedReminders constructor(private val agent: Agent, private val store: KeyValueStore) : Feature {
    enum class Status { PENDING, SAID, CANCELLED, MISSED, QUIET }

    /**
     * [moveId] and [aboutId] (12/4.1) tie a reminder to the memory step the edit lane planned for it, so the wake planner leaves that step to this exact timer.
     * [billFollowUp]..[billLastRangAt] (145/40.130) track the optional one-time next-morning silent bill note.
     * [trackUnanswered] (145/40.130) marks linked (`aboutId != null`) reminders that fired/missed after this change so old pre-update entries do not flood home.
     */
    data class Reminder(
        val id: String,
        val text: String,
        val at: Long,
        val status: Status,
        val moveId: String? = null,
        val aboutId: String? = null,
        val heldUntil: Long? = null,
        val billFollowUp: Boolean = false,
        val billFollowUpSent: Boolean = false,
        val billFollowUpAt: Long? = null,
        val billLastRangAt: Long? = null,
        val trackUnanswered: Boolean = false,
    )

    val items = Watchable(load())

    /** 30/3.2 Called when a timer is about to say its reminder: the memory records it in its ledger of what was raised (the timer is the person's own and is never refused). */
    var onSaid: ((Reminder) -> Unit)? = null

    /** 145/40.57 Optional ring-time containment gate (D-127): fail-open when null. */
    var gate: ((aboutId: String?, text: String, nowMs: Long) -> com.kbhatiya999.jarvis.domain.Containment.Decision)? = null

    /** 145/40.145 Optional linked-item metadata lookup for [com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate]. */
    var momentMeta: ((aboutId: String) -> com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate.Meta?)? = null

    /** 144/1.1 A reminder came due while the phone was off or held: the platform says so. */
    var onMissed: ((Reminder) -> Unit)? = null

    /** 145/40.130 Syncs/cancels the OS morning bill follow-up alarm whenever a bill-marked reminder changes. */
    var onBillFollowUpChanged: ((Reminder) -> Unit)? = null

    /** 145/40.130 Computes the next morning (after quiet hours) following [lastRingAtMs] for a bill follow-up. */
    var nextMorningAfter: ((lastRingAtMs: Long) -> Long)? = null

    override val name = "timed reminders"

    /** Sets a reminder for [whenLocal] ("2026-11-18T18:00", the user's time). Returns it, or an error message. */
    fun add(text: String, whenLocal: String): Result {
        val t = text.trim()
        if (t.isEmpty()) return Result.Error("What should I remind you about?")
        val at = agent.clock.parseLocal(whenLocal) ?: return Result.Error("I couldn't read the time \"$whenLocal\"; use 2026-11-18T18:00.")
        if (at <= agent.now) return Result.Error("${agent.clock.describe(at)} has already passed.")
        if (pending().size >= MAX_PENDING) return Result.Error("You already have $MAX_PENDING timed reminders; cancel one first.")
        val r = Reminder(newId(), t.take(MAX_TEXT), at, Status.PENDING)
        save(items.value + r)
        agent.schedule(timerId(r.id), at)
        return Result.Ok(r)
    }

    /**
     * 12/4.1 A reminder the person asked for in chat or by voice, whose step is also in memory (Today and Gemini see it). This exact timer is the one that speaks; the planner skips the step
     * ([exactMoveIds]). A reminder for the same item replaces the earlier one (a moved reminder). Null when it cannot be armed (in the past, or too many waiting): the memory step then stands alone.
     */
    private fun sameReminder(a: Reminder, text: String, atMs: Long): Boolean =
        a.status == Status.PENDING &&
            ReminderIdentity.minute(a.at) == ReminderIdentity.minute(atMs) &&
            ReminderIdentity.words(a.text) == ReminderIdentity.words(text)

    fun armForStep(text: String, atMs: Long, moveId: String?, aboutId: String): Reminder? {
        if (atMs <= agent.now || text.isBlank()) return null
        val t = text.trim()
        val dismissOldForAbout = aboutId !in SHARED_SNOOZE_IDS
        val shouldReplace: (Reminder) -> Boolean = { it ->
            (it.status == Status.PENDING && (it.aboutId == aboutId || (it.aboutId == null && sameReminder(it, t, atMs)))) ||
                (dismissOldForAbout && (it.status == Status.SAID || it.status == Status.MISSED) && it.aboutId == aboutId)
        }
        val replaced = items.value.filter(shouldReplace)
        replaced.forEach { agent.cancel(timerId(it.id)) }
        val carryBill = replaced.any { it.billFollowUp }
        val carryBillSent = replaced.any { it.billFollowUpSent }
        val carryBillAt = if (carryBill && !carryBillSent) nextMorningAfter?.invoke(atMs) else null
        val cancelledList = replaced.map { it.copy(status = Status.CANCELLED, heldUntil = null) }
        val kept = items.value.map {
            if (shouldReplace(it)) {
                it.copy(status = Status.CANCELLED, heldUntil = null)
            } else it
        }
        if (kept.count { it.status == Status.PENDING } >= MAX_PENDING) {
            save(kept)
            cancelledList.filter { it.billFollowUp }.forEach { onBillFollowUpChanged?.invoke(it) }
            return null
        }
        val r = Reminder(
            id = newId(),
            text = t.take(MAX_TEXT),
            at = atMs,
            status = Status.PENDING,
            moveId = moveId,
            aboutId = aboutId,
            billFollowUp = carryBill,
            billFollowUpSent = carryBillSent,
            billFollowUpAt = carryBillAt,
        )
        save(kept + r)
        agent.schedule(timerId(r.id), atMs)
        cancelledList.filter { it.billFollowUp }.forEach { onBillFollowUpChanged?.invoke(it) }
        if (r.billFollowUp) onBillFollowUpChanged?.invoke(r)
        com.kbhatiya999.jarvis.core.JarvisLog.i("Reminder", "armed for ${agent.clock.describe(atMs)}: ${r.text.take(60)}")
        return r
    }

    /** The step about [aboutId] ended (done, cancelled): its pending, said, and missed timers end too. */
    fun cancelForAbout(aboutId: String) {
        val mine = items.value.filter {
            it.aboutId == aboutId && (it.status == Status.PENDING || it.status == Status.SAID || it.status == Status.MISSED)
        }
        if (mine.isEmpty()) return
        val mineIds = mine.map { it.id }.toSet()
        mine.forEach { agent.cancel(timerId(it.id)) }
        val cancelledBills = mine.filter { it.billFollowUp }.map { it.copy(status = Status.CANCELLED, heldUntil = null) }
        save(items.value.map { if (it.id in mineIds) it.copy(status = Status.CANCELLED, heldUntil = null) else it })
        cancelledBills.forEach { onBillFollowUpChanged?.invoke(it) }
    }

    /** Quick Win Patch: Cancels stale pending OS alarms for [aboutId] scheduled before a shifted future [minAtMs]. */
    fun cancelBefore(aboutId: String, minAtMs: Long): Int {
        val stale = pending().filter { it.aboutId == aboutId && it.at < minAtMs }
        if (stale.isEmpty()) return 0
        val staleIds = stale.map { it.id }.toSet()
        stale.forEach { agent.cancel(timerId(it.id)) }
        val cancelledBills = stale.filter { it.billFollowUp }.map { it.copy(status = Status.CANCELLED, heldUntil = null) }
        save(items.value.map { if (it.id in staleIds) it.copy(status = Status.CANCELLED, heldUntil = null) else it })
        cancelledBills.forEach { onBillFollowUpChanged?.invoke(it) }
        com.kbhatiya999.jarvis.core.JarvisLog.i("Reminder", "cancelled ${stale.size} stale alarm(s) for $aboutId before ${agent.clock.describe(minAtMs)}")
        return stale.size
    }

    /** The memory steps whose reminder is on an exact timer (waiting, said or missed): the wake planner does not wake for these. */
    fun exactMoveIds(): Set<String> = items.value.filter { it.status != Status.CANCELLED }.mapNotNull { it.moveId }.toSet()

    /**
     * 30/2.4 The reminders on exact timers (waiting, said or missed) as identities ([ReminderIdentity.Timer]: the item, the words and the time): the planner leaves a planned step to a timer when it is the
     * same reminder by item and minute, not only when it shares the Move id (the id changes when Gemini applies the entry). Every reminder with words counts, not only those armed for a step.
     */
    fun exactTimers(): List<ReminderIdentity.Timer> = items.value.filter { it.status != Status.CANCELLED }.map { ReminderIdentity.Timer(it.aboutId, it.text, it.at) }

    /** Sets a reminder at an explicit epoch time [atMs] without needing a model or network. Dedupes same words+minute without cancelling unrelated reminders. */
    fun addAt(
        text: String,
        atMs: Long,
        aboutId: String? = null,
        billFollowUp: Boolean = false,
        billFollowUpSent: Boolean = false,
        billFollowUpAt: Long? = null,
    ): Result {
        val t = text.trim()
        if (t.isEmpty()) return Result.Error("What should I remind you about?")
        if (atMs <= agent.now) return Result.Error("${agent.clock.describe(atMs)} has already passed.")
        items.value.firstOrNull { sameReminder(it, t, atMs) }?.let { existing ->
            val needBill = billFollowUp && !existing.billFollowUp && !existing.billFollowUpSent && !billFollowUpSent
            val needSent = billFollowUpSent && !existing.billFollowUpSent
            if (needBill || needSent) {
                val merged = existing.copy(
                    billFollowUp = existing.billFollowUp || billFollowUp,
                    billFollowUpSent = existing.billFollowUpSent || billFollowUpSent,
                    billFollowUpAt = if (existing.billFollowUpSent || billFollowUpSent) null else (billFollowUpAt ?: existing.billFollowUpAt ?: nextMorningAfter?.invoke(existing.at)),
                )
                save(items.value.map { if (it.id == existing.id) merged else it })
                onBillFollowUpChanged?.invoke(merged)
                return Result.Ok(merged)
            }
            return Result.Ok(existing)
        }
        if (pending().size >= MAX_PENDING) return Result.Error("You already have $MAX_PENDING timed reminders; cancel one first.")
        val targetBillAt = if (billFollowUp && !billFollowUpSent) billFollowUpAt ?: nextMorningAfter?.invoke(atMs) else null
        val r = Reminder(
            id = newId(),
            text = t.take(MAX_TEXT),
            at = atMs,
            status = Status.PENDING,
            aboutId = aboutId,
            billFollowUp = billFollowUp,
            billFollowUpSent = billFollowUpSent,
            billFollowUpAt = targetBillAt,
        )
        save(items.value + r)
        agent.schedule(timerId(r.id), atMs)
        if (r.billFollowUp) onBillFollowUpChanged?.invoke(r)
        return Result.Ok(r)
    }

    /** 145/40.130 Opts in/out of the single next-morning bill follow-up on reminder [id]. Never re-arms if already sent. */
    fun setBillFollowUp(id: String, enabled: Boolean, followUpAtMs: Long? = null): Reminder? {
        val r = items.value.firstOrNull { it.id == id && it.status != Status.CANCELLED } ?: return null
        if (r.billFollowUpSent) return r
        val updated = if (enabled) {
            r.copy(
                billFollowUp = true,
                billFollowUpAt = followUpAtMs ?: nextMorningAfter?.invoke(r.billLastRangAt ?: r.at),
            )
        } else {
            r.copy(billFollowUp = false, billFollowUpAt = null)
        }
        save(items.value.map { if (it.id == id) updated else it })
        onBillFollowUpChanged?.invoke(updated)
        return updated
    }

    /** 145/40.130 Marks the single bill follow-up notice as posted so it can never fire twice. */
    fun markBillFollowUpSent(id: String): Boolean {
        val r = items.value.firstOrNull { it.id == id } ?: return false
        if (r.billFollowUpSent) return false
        val updated = r.copy(billFollowUpSent = true, billFollowUpAt = null)
        save(items.value.map { if (it.id == id) updated else it })
        onBillFollowUpChanged?.invoke(updated)
        return true
    }

    /** 145/40.130 Updates the scheduled morning bill follow-up time (e.g. after quiet/heavy-pause deferral). */
    fun updateBillFollowUpAt(id: String, nextAtMs: Long): Reminder? {
        val r = items.value.firstOrNull { it.id == id && it.status != Status.CANCELLED } ?: return null
        if (!r.billFollowUp || r.billFollowUpSent) return r
        val updated = r.copy(billFollowUpAt = nextAtMs)
        save(items.value.map { if (it.id == id) updated else it })
        return updated
    }

    /** Moves the reminder with exact [id] to [atMs]. */
    fun moveById(id: String, atMs: Long, includeRung: Boolean = false): Result {
        // 145/40.135 [includeRung]: one that already rang and was not answered is armed again.
        val r = items.value.firstOrNull {
            it.id == id && (it.status == Status.PENDING || (includeRung && (it.status == Status.SAID || it.status == Status.MISSED)))
        } ?: return Result.Error("That reminder is no longer waiting.")
        if (atMs <= agent.now) return Result.Error("${agent.clock.describe(atMs)} has already passed.")
        val nextBillAt = if (r.billFollowUp && !r.billFollowUpSent) nextMorningAfter?.invoke(atMs) else r.billFollowUpAt
        val moved = r.copy(
            at = atMs,
            status = Status.PENDING,
            heldUntil = if (r.status == Status.PENDING) r.heldUntil else null,
            billFollowUpAt = nextBillAt,
            billLastRangAt = if (r.billFollowUp && !r.billFollowUpSent) null else r.billLastRangAt,
        )
        save(items.value.map { if (it.id == r.id) moved else it })
        agent.schedule(timerId(r.id), atMs)
        if (moved.billFollowUp) onBillFollowUpChanged?.invoke(moved)
        return Result.Ok(moved)
    }

    /** Cancels the reminder with exact [id]. Returns true if a pending reminder was cancelled. */
    fun cancelById(id: String): Boolean {
        val r = items.value.firstOrNull { it.id == id && it.status == Status.PENDING } ?: return false
        val cancelled = r.copy(status = Status.CANCELLED)
        save(items.value.map { if (it.id == id) cancelled else it })
        agent.cancel(timerId(r.id))
        if (cancelled.billFollowUp) onBillFollowUpChanged?.invoke(cancelled)
        return true
    }

    /** 145/40.124 Unanswered typed reminders split at 7 days: recent (newest first) and older (newest first). */
    data class Unanswered(val recent: List<Reminder>, val older: List<Reminder>)

    /** 145/40.123 Ends a [Status.PENDING], [Status.SAID], or [Status.MISSED] reminder as [Status.CANCELLED] and cancels its timer. Returns false otherwise. */
    fun dismiss(id: String): Boolean {
        val r = items.value.firstOrNull {
            it.id == id && (it.status == Status.PENDING || it.status == Status.SAID || it.status == Status.MISSED)
        } ?: return false
        val cancelled = r.copy(status = Status.CANCELLED, heldUntil = null)
        save(items.value.map { if (it.id == id) cancelled else it })
        agent.cancel(timerId(r.id))
        if (cancelled.billFollowUp) onBillFollowUpChanged?.invoke(cancelled)
        return true
    }

    /** 145/40.124 Ends every matching [Status.PENDING], [Status.SAID], or [Status.MISSED] reminder in [ids] as [Status.CANCELLED] in one save. Returns the snapshots that changed. */
    fun dismissAll(ids: Set<String>): List<Reminder> {
        if (ids.isEmpty()) return emptyList()
        val changed = items.value.filter {
            it.id in ids && (it.status == Status.PENDING || it.status == Status.SAID || it.status == Status.MISSED)
        }
        if (changed.isEmpty()) return emptyList()
        val changedIds = changed.map { it.id }.toSet()
        save(items.value.map { if (it.id in changedIds) it.copy(status = Status.CANCELLED, heldUntil = null) else it })
        changed.forEach {
            agent.cancel(timerId(it.id))
            if (it.billFollowUp) onBillFollowUpChanged?.invoke(it.copy(status = Status.CANCELLED, heldUntil = null))
        }
        return changed
    }

    /** 145/40.124 Restores a previously dismissed [Status.SAID] or [Status.MISSED] reminder without re-scheduling or re-posting. */
    fun restore(reminder: Reminder): Boolean {
        if (reminder.status != Status.SAID && reminder.status != Status.MISSED) return false
        val current = items.value.firstOrNull { it.id == reminder.id }
        if (current != null && current.status != Status.CANCELLED) return false
        val restored = reminder.copy(heldUntil = null)
        val updated = if (current != null) {
            items.value.map { if (it.id == reminder.id) restored else it }
        } else {
            items.value + restored
        }
        save(updated)
        if (restored.billFollowUp) onBillFollowUpChanged?.invoke(restored)
        return true
    }

    /** 145/40.127 Outcome of restoring a stopped [Status.PENDING] reminder. */
    enum class RestoreResult {
        /** Restored as [Status.PENDING] and re-scheduled for its original time. */
        RESTORED,
        /** Time already passed: restored as [Status.MISSED] with no timer and no post so it stays on home. */
        RESTORED_AS_MISSED,
        /** Not eligible to restore (wrong status or already active). */
        NOT_RESTORED,
    }

    /**
     * 145/40.127 Restores a cancelled [Status.PENDING] reminder with its exact words, time and links.
     * If its time is still in the future, re-schedules it as [Status.PENDING]; if its time has passed,
     * restores it as [Status.MISSED] (no timer, no post) so it stays visible on home.
     */
    fun restorePending(reminder: Reminder): RestoreResult {
        if (reminder.status != Status.PENDING) return RestoreResult.NOT_RESTORED
        val current = items.value.firstOrNull { it.id == reminder.id }
        if (current != null && current.status != Status.CANCELLED) return RestoreResult.NOT_RESTORED
        val passed = reminder.at <= agent.now
        val restored = reminder.copy(
            status = if (passed) Status.MISSED else Status.PENDING,
            heldUntil = null,
        )
        val updated = if (current != null) {
            items.value.map { if (it.id == reminder.id) restored else it }
        } else {
            items.value + restored
        }
        save(updated)
        if (restored.billFollowUp) onBillFollowUpChanged?.invoke(restored)
        if (!passed) {
            agent.schedule(timerId(restored.id), restored.at)
            return RestoreResult.RESTORED
        }
        return RestoreResult.RESTORED_AS_MISSED
    }

    /**
     * 145/40.137 Restores a reminder to the exact snapshot saved before a coach voice action
     * ("done", "later", "not today", "drop for good"). Cancels any newly armed alarm first.
     * If [snapshot] was [Status.PENDING] and still in the future, re-arms it; otherwise restores
     * it as [Status.SAID] (or [Status.MISSED] if it was missed) with no new alarm and no double ring.
     */
    fun restoreSnapshot(snapshot: Reminder): RestoreResult {
        val current = items.value.firstOrNull { it.id == snapshot.id }
        agent.cancel(timerId(snapshot.id))
        val futurePending = snapshot.status == Status.PENDING && snapshot.at > agent.now
        val targetStatus = when {
            futurePending -> Status.PENDING
            snapshot.status == Status.MISSED -> Status.MISSED
            snapshot.status == Status.PENDING -> Status.SAID
            else -> snapshot.status
        }
        val restored = snapshot.copy(status = targetStatus, heldUntil = null)
        val updated = if (current != null) {
            items.value.map { if (it.id == snapshot.id) restored else it }
        } else {
            items.value + restored
        }
        save(updated)
        if (restored.billFollowUp) onBillFollowUpChanged?.invoke(restored)
        return if (futurePending) {
            agent.schedule(timerId(restored.id), restored.at)
            RestoreResult.RESTORED
        } else {
            RestoreResult.RESTORED_AS_MISSED
        }
    }

    /** 145/40.124 Restores multiple previously dismissed [Status.SAID] or [Status.MISSED] reminders in one save without re-scheduling or re-posting. */
    fun restoreAll(reminders: List<Reminder>): Int {
        val valid = reminders.filter { it.status == Status.SAID || it.status == Status.MISSED }
        if (valid.isEmpty()) return 0
        val byId = items.value.associateBy { it.id }
        val toApply = valid.filter { r ->
            val cur = byId[r.id]
            cur == null || cur.status == Status.CANCELLED
        }.map { it.copy(heldUntil = null) }
        if (toApply.isEmpty()) return 0
        val applyById = toApply.associateBy { it.id }
        val existingIds = items.value.map { it.id }.toSet()
        val replaced = items.value.map { applyById[it.id] ?: it }
        val added = toApply.filter { it.id !in existingIds }
        save(replaced + added)
        toApply.filter { it.billFollowUp }.forEach { onBillFollowUpChanged?.invoke(it) }
        return toApply.size
    }

    /** 145/40.124 Typed reminders (`aboutId == null`) with status [Status.SAID] or [Status.MISSED], newest first, split at 7 days, excluding passed/quiet moments. */
    fun unansweredTyped(nowMs: Long = agent.now): Unanswered {
        val all = items.value.filter { isUnansweredTyped(it) && allowsReminderCard(it, nowMs) }
            .sortedWith(compareByDescending<Reminder> { it.at }.thenBy { it.id })
        val cutoff = nowMs - SEVEN_DAYS_MS
        val (recent, older) = all.partition { it.at >= cutoff }
        return Unanswered(recent = recent, older = older)
    }

    /** 145/40.130 All unanswered reminders (typed and linked to a saved plan/item) with status [Status.SAID] or [Status.MISSED], newest first, split at 7 days, excluding passed/quiet moments. */
    fun unanswered(nowMs: Long = agent.now): Unanswered {
        val all = items.value.filter { isUnanswered(it) && allowsReminderCard(it, nowMs) }
            .sortedWith(compareByDescending<Reminder> { it.at }.thenBy { it.id })
        val cutoff = nowMs - SEVEN_DAYS_MS
        val (recent, older) = all.partition { it.at >= cutoff }
        return Unanswered(recent = recent, older = older)
    }

    private fun allowsReminderCard(r: Reminder, nowMs: Long): Boolean {
        val meta = r.aboutId?.takeIf { it.isNotBlank() }?.let { momentMeta?.invoke(it) }
        return com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate
            .checkReminder(r, meta, agent.clock, nowMs)
            .showOnReminderCard
    }

    private fun isUnansweredTyped(r: Reminder): Boolean =
        r.aboutId == null && isUnanswered(r)

    private fun isUnanswered(r: Reminder): Boolean =
        (r.status == Status.SAID || r.status == Status.MISSED) &&
            (r.aboutId == null || r.trackUnanswered)

    /** Moves the reminder matching [what] to [whenLocal]. */
    fun move(what: String, whenLocal: String): Result {
        val r = find(what) ?: return notFound(what)
        val at = agent.clock.parseLocal(whenLocal) ?: return Result.Error("I couldn't read the time \"$whenLocal\".")
        if (at <= agent.now) return Result.Error("${agent.clock.describe(at)} has already passed.")
        val nextBillAt = if (r.billFollowUp && !r.billFollowUpSent) nextMorningAfter?.invoke(at) else r.billFollowUpAt
        val moved = r.copy(
            at = at,
            billFollowUpAt = nextBillAt,
            billLastRangAt = if (r.billFollowUp && !r.billFollowUpSent) null else r.billLastRangAt,
        )
        save(items.value.map { if (it.id == r.id) moved else it })
        agent.schedule(timerId(r.id), at)
        if (moved.billFollowUp) onBillFollowUpChanged?.invoke(moved)
        return Result.Ok(moved)
    }

    fun cancel(what: String): Result {
        val r = find(what) ?: return notFound(what)
        val cancelled = r.copy(status = Status.CANCELLED)
        save(items.value.map { if (it.id == r.id) cancelled else it })
        agent.cancel(timerId(r.id))
        if (cancelled.billFollowUp) onBillFollowUpChanged?.invoke(cancelled)
        return Result.Ok(cancelled)
    }

    /** Waiting reminders, soonest first. */
    fun pending(): List<Reminder> = items.value.filter { it.status == Status.PENDING }.sortedBy { it.at }

    /** For the prompt and list_timed_reminders: "call Mom at Wed 18 Nov, 6:00 pm; …" */
    fun describePending(): String =
        pending().joinToString("; ") { "\"${it.text}\" at ${agent.clock.describe(it.at)}" }.ifEmpty { "none" }

    // ------------------------------------------------------------------ Feature

    override fun owns(id: String) = id.startsWith(PREFIX)

    override fun handles(trigger: Trigger) = trigger is Trigger.Timer && owns(trigger.id)

    override suspend fun handle(trigger: Trigger): Outcome {
        val id = (trigger as Trigger.Timer).id.removePrefix(PREFIX)
        val r = items.value.firstOrNull { it.id == id } ?: return Outcome.Silent("reminder $id no longer exists")
        if (r.status != Status.PENDING) return Outcome.Silent("reminder $id is ${r.status.name.lowercase()}")
        val meta = r.aboutId?.takeIf { it.isNotBlank() }?.let { momentMeta?.invoke(it) }
        val momentDecision = com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate
            .checkReminder(r, meta, agent.clock, agent.now, treatOnTimeAsLive = true)
        if (!momentDecision.allowSpeechAndContext) {
            // 145/40.145 Never speak or rewrite a stored reminder whose moment has passed.
            return Outcome.Silent("reminder $id ${momentDecision.reason}")
        }
        val decision = gate?.invoke(r.aboutId, r.text, agent.now)
        if (decision != null && !decision.show) {
            val wakeAt = (decision.state as? com.kbhatiya999.jarvis.domain.Containment.State.Held)?.untilMs
            return if (wakeAt != null && wakeAt > agent.now) {
                save(items.value.map { if (it.id == id) it.copy(heldUntil = wakeAt) else it })
                agent.schedule(timerId(r.id), wakeAt)
                Outcome.Silent("reminder $id re-armed for parent wake")
            } else {
                save(items.value.map { if (it.id == id) it.copy(status = Status.QUIET, heldUntil = null) else it })
                Outcome.Silent("reminder $id quiet: inside put-off or closed parent")
            }
        }
        val spokenText = if (decision != null && decision.ringSuffix.isNotEmpty()) {
            com.kbhatiya999.jarvis.domain.Containment.withContext(r.text, decision.state)
        } else {
            r.text
        }
        val rangAt = agent.now
        val saidReminder = r.copy(
            status = Status.SAID,
            heldUntil = null,
            trackUnanswered = if (r.aboutId != null) true else r.trackUnanswered,
            billLastRangAt = rangAt,
            billFollowUpAt = if (r.billFollowUp && !r.billFollowUpSent) {
                nextMorningAfter?.invoke(rangAt) ?: r.billFollowUpAt
            } else {
                r.billFollowUpAt
            },
        )
        save(items.value.map { if (it.id == id) saidReminder else it })
        if (saidReminder.billFollowUp) onBillFollowUpChanged?.invoke(saidReminder)
        onSaid?.invoke(saidReminder) // 30/3.2 the memory writes a ledger row for it
        val late = rangAt - r.at
        return Outcome.Speak(
            prompt = Prompts.timedReminder(spokenText, agent.clock.nowForPrompt()),
            cue = "(The reminder is due now. Say it.)",
            fallbackTitle = "Reminder",
            fallbackText = spokenText,
            source = SOURCE,
            why = "due ${agent.clock.describe(r.at)}" + if (late > 60_000) " (${late / 60_000} min late)" else "",
            aboutId = r.aboutId,
            tag = TAG_PREFIX + r.id,
        )
    }

    /** 145/40.57 Re-arm any [Status.QUIET] or parent-deferred reminders now allowed by [gate] (e.g. after a parent resumes). */
    fun wakeQuiet() {
        val g = gate ?: return
        val now = agent.now
        var changed = false
        val updated = items.value.map { r ->
            val deferred = r.status == Status.PENDING && r.heldUntil != null
            if (r.status != Status.QUIET && !deferred) return@map r
            if (!g(r.aboutId, r.text, now).show) return@map r
            val at = if (r.at > now) r.at else now + 2_000L
            agent.schedule(timerId(r.id), at)
            changed = true
            r.copy(status = Status.PENDING, heldUntil = null)
        }
        if (changed) save(updated)
    }

    /** 57/1.2 Reverts [Status.SAID] to [Status.PENDING] when opening speech was interrupted by audio focus before playing out. */
    fun revertInterrupted(id: String): Reminder? {
        val current = items.value.firstOrNull { it.id == id } ?: return null
        if (current.status != Status.SAID) return null
        val reverted = current.copy(status = Status.PENDING)
        save(items.value.map { if (it.id == id) reverted else it })
        return reverted
    }

    /** 145/40.124 Puts an interrupted typed reminder (`aboutId == null`) back to [Status.SAID] when no retry timer is armed. */
    fun markTypedSaid(id: String): Boolean {
        val current = items.value.firstOrNull { it.id == id } ?: return false
        if (current.aboutId != null || current.status != Status.PENDING) return false
        val rangAt = agent.now
        val updated = current.copy(
            status = Status.SAID,
            heldUntil = null,
            billLastRangAt = current.billLastRangAt ?: rangAt,
            billFollowUpAt = if (current.billFollowUp && !current.billFollowUpSent) {
                nextMorningAfter?.invoke(current.billLastRangAt ?: rangAt) ?: current.billFollowUpAt
            } else {
                current.billFollowUpAt
            },
        )
        save(items.value.map { if (it.id == id) updated else it })
        if (updated.billFollowUp) onBillFollowUpChanged?.invoke(updated)
        return true
    }

    /** 145/40.130 Puts any interrupted reminder (typed or linked) back to [Status.SAID] so it stays on home. */
    fun markSaid(id: String): Boolean {
        val current = items.value.firstOrNull { it.id == id } ?: return false
        if (current.status != Status.PENDING) return false
        val rangAt = agent.now
        val updated = current.copy(
            status = Status.SAID,
            heldUntil = null,
            trackUnanswered = if (current.aboutId != null) true else current.trackUnanswered,
            billLastRangAt = current.billLastRangAt ?: rangAt,
            billFollowUpAt = if (current.billFollowUp && !current.billFollowUpSent) {
                nextMorningAfter?.invoke(current.billLastRangAt ?: rangAt) ?: current.billFollowUpAt
            } else {
                current.billFollowUpAt
            },
        )
        save(items.value.map { if (it.id == id) updated else it })
        if (updated.billFollowUp) onBillFollowUpChanged?.invoke(updated)
        return true
    }

    override fun missed(id: String, at: Long): Boolean {
        val rid = id.removePrefix(PREFIX)
        val gone = items.value.firstOrNull { it.id == rid && it.status == Status.PENDING }
        val missedAt = agent.now
        val missedItem = gone?.let { r ->
            r.copy(
                status = Status.MISSED,
                trackUnanswered = if (r.aboutId != null) true else r.trackUnanswered,
                billLastRangAt = missedAt,
                billFollowUpAt = if (r.billFollowUp && !r.billFollowUpSent) {
                    nextMorningAfter?.invoke(missedAt) ?: r.billFollowUpAt
                } else {
                    r.billFollowUpAt
                },
            )
        }
        save(items.value.map { if (it.id == rid && it.status == Status.PENDING) missedItem ?: it.copy(status = Status.MISSED) else it })
        if (missedItem != null && missedItem.billFollowUp) onBillFollowUpChanged?.invoke(missedItem)
        gone?.let { onMissed?.invoke(it) }
        return false // the user set it: they should hear it was missed
    }

    // ------------------------------------------------------------------ helpers

    sealed interface Result {
        data class Ok(val reminder: Reminder) : Result
        data class Error(val message: String) : Result
    }

    /** Exact text first, then a reminder containing [what] (or contained in it). Pending ones only. */
    private fun find(what: String): Reminder? {
        val w = what.trim().lowercase()
        if (w.isEmpty()) return null
        val p = pending()
        return p.firstOrNull { it.text.lowercase() == w } ?: p.firstOrNull { it.text.lowercase().contains(w) || w.contains(it.text.lowercase()) }
    }

    private fun notFound(what: String) = Result.Error("No waiting reminder matches \"$what\". Waiting: ${describePending()}.")

    fun timerId(id: String) = Companion.timerId(id)

    private fun newId() = agent.now.toString(36) + (0..2).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")

    private fun save(list: List<Reminder>) {
        // Keep every waiting, quiet, and unanswered reminder (typed and linked, SAID or MISSED), and only the latest finished ones.
        val (keptAlways, done) = list.partition {
            it.status == Status.PENDING || it.status == Status.QUIET || isUnanswered(it)
        }
        val kept = keptAlways + done.sortedBy { it.at }.takeLast(KEEP_DONE)
        items.value = kept
        store.set(KEY, JsonArray(kept.map {
            val fields = mutableMapOf(
                "id" to JsonPrimitive(it.id), "text" to JsonPrimitive(it.text),
                "at" to JsonPrimitive(it.at), "status" to JsonPrimitive(it.status.name),
                "move" to JsonPrimitive(it.moveId.orEmpty()), "about" to JsonPrimitive(it.aboutId.orEmpty()),
            )
            it.heldUntil?.let { h -> fields["held"] = JsonPrimitive(h) }
            if (it.billFollowUp) fields["bill"] = JsonPrimitive(true)
            if (it.billFollowUpSent) fields["billSent"] = JsonPrimitive(true)
            it.billFollowUpAt?.let { b -> fields["billAt"] = JsonPrimitive(b) }
            it.billLastRangAt?.let { l -> fields["billRang"] = JsonPrimitive(l) }
            if (it.trackUnanswered) fields["track"] = JsonPrimitive(true)
            JsonObject(fields)
        }).toString())
    }

    private fun load(): List<Reminder> = try {
        (Json.parseToJsonElement(store.get(KEY) ?: "[]") as JsonArray).map {
            val o = it.jsonObject
            Reminder(
                o["id"]!!.jsonPrimitive.content, o["text"]!!.jsonPrimitive.content, o["at"]!!.jsonPrimitive.long,
                Status.valueOf(o["status"]!!.jsonPrimitive.content),
                o["move"]?.jsonPrimitive?.content?.ifEmpty { null }, o["about"]?.jsonPrimitive?.content?.ifEmpty { null },
                o["held"]?.jsonPrimitive?.long,
                billFollowUp = o["bill"]?.jsonPrimitive?.content == "true",
                billFollowUpSent = o["billSent"]?.jsonPrimitive?.content == "true",
                billFollowUpAt = o["billAt"]?.jsonPrimitive?.long,
                billLastRangAt = o["billRang"]?.jsonPrimitive?.long,
                trackUnanswered = o["track"]?.jsonPrimitive?.content == "true",
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    companion object {
        const val SOURCE = "timed reminder"
        const val TAG_PREFIX = "timer:"
        private const val KEY = "items"
        private const val PREFIX = "reminder:"
        const val MAX_PENDING = 30
        const val MAX_TEXT = 300
        private const val KEEP_DONE = 20
        const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L

        /** Shared placeholder aboutIds reused across multiple unrelated snoozes/nudges. */
        val SHARED_SNOOZE_IDS = setOf("card-snooze", "stage-snooze", "notice-snooze", "waiting-nudge")

        fun timerId(id: String) = PREFIX + id
    }
}
