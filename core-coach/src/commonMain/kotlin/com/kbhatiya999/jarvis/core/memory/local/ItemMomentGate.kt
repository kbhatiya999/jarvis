package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.domain.ItemMoment
import com.kbhatiya999.jarvis.domain.KeptWords

/**
 * 145/40.145 Single KMP adapter over [ItemMoment.evaluate] (docs/design-v2/29-when-a-moment-passes.md, slices 1 & 2).
 *
 * Keeps date/hour extraction in one place across screens, reminder cards, alarms, retries, and coach context.
 * Stored data is never rewritten: every check runs on read.
 */
object ItemMomentGate {
    /** Grace window so a reminder set before 3 am firing on time (or a few minutes late) still rings. */
    const val ON_TIME_GRACE_MS = 15 * 60_000L

    /** Linked catalogue metadata passed into [TimedReminders] without coupling [TimedReminders] to [CatalogueEntry]. */
    data class Meta(
        val title: String = "",
        val isFirm: Boolean = false,
        val isBill: Boolean = false,
        val isAppointment: Boolean = false,
    )

    fun metaOf(entry: CatalogueEntry?): Meta? = entry?.let {
        Meta(
            title = it.title,
            isFirm = it.dueKind?.trim()?.lowercase() == "hard",
            isBill = it.isBill,
            isAppointment = "Appointment" in it.kinds,
        )
    }

    /** 148/4.1 Set by the app: the day the person ended by saying they were going to bed. */
    var dayEnded: (() -> ItemMoment.BedMark?)? = null

    fun nowOf(clock: AgentClock, nowMs: Long, bedEndedDayIso: String? = null): ItemMoment.Now =
        ItemMoment.Now(
            dateIso = clock.localDate(nowMs),
            hour = clock.hour(nowMs),
            bedEndedDayIso = bedEndedDayIso,
        )

    fun check(
        title: String,
        dueMs: Long?,
        clock: AgentClock,
        nowMs: Long,
        isFirm: Boolean = false,
        isBill: Boolean = false,
        isFuturePendingAlarm: Boolean = false,
        isAppointment: Boolean = false,
        textHint: String = "",
        isTypedReminder: Boolean = false,
        bedEndedDayIso: String? = null,
        hold: ItemMoment.Hold? = null,
    ): ItemMoment.Decision = ItemMoment.evaluate(
        item = ItemMoment.Item(
            title = title,
            itemDateIso = dueMs?.let(clock::localDate),
            itemHour = dueMs?.let(clock::hour),
            isFirm = isFirm,
            isBill = isBill,
            isFuturePendingAlarm = isFuturePendingAlarm,
            isAppointment = isAppointment,
            textHint = textHint,
            isTypedReminder = isTypedReminder,
            hold = hold,
            itemAtMs = dueMs,
        ),
        // what is timed after "going to bed" (a reminder set for later) is not ended by it
        now = nowOf(clock, nowMs, bedEndedDayIso ?: dayEnded?.invoke()?.takeIf { dueMs == null || dueMs <= it.atMs }?.dayIso),
    )

    fun checkEntry(
        entry: CatalogueEntry,
        clock: AgentClock,
        nowMs: Long,
        overrideDueMs: Long? = null,
        textHint: String = "",
        bedEndedDayIso: String? = null,
        hold: ItemMoment.Hold? = null,
    ): ItemMoment.Decision = check(
        hold = hold,
        title = entry.title,
        dueMs = overrideDueMs ?: entry.dueMs,
        clock = clock,
        nowMs = nowMs,
        isFirm = entry.dueKind?.trim()?.lowercase() == "hard",
        isBill = entry.isBill,
        isAppointment = "Appointment" in entry.kinds,
        textHint = textHint,
        bedEndedDayIso = bedEndedDayIso,
    )

    fun checkDeadline(
        deadline: WorkingSet.Deadline,
        entry: CatalogueEntry?,
        clock: AgentClock,
        nowMs: Long,
        bedEndedDayIso: String? = null,
        hold: ItemMoment.Hold? = null,
    ): ItemMoment.Decision = check(
        hold = hold,
        title = deadline.title,
        dueMs = deadline.dueMs,
        clock = clock,
        nowMs = nowMs,
        isFirm = deadline.hard || deadline.dueKind?.trim()?.lowercase() == "hard" || entry?.dueKind?.trim()?.lowercase() == "hard",
        isBill = entry?.isBill == true,
        isAppointment = entry != null && "Appointment" in entry.kinds,
        textHint = entry?.title.orEmpty(),
        bedEndedDayIso = bedEndedDayIso,
    )

    /**
     * 148/1.2 Evaluate a planned step against its item's date (deadline or catalogue entry) instead of the step's time,
     * falling back to the step's time only when the item has no date of its own.
     * Routine slots use their own slot time so a stale catalogue date never hides a daily routine.
     */
    fun checkStep(
        intention: Intention,
        deadline: WorkingSet.Deadline?,
        entry: CatalogueEntry?,
        clock: AgentClock,
        nowMs: Long,
        isSlot: Boolean = false,
        bedEndedDayIso: String? = null,
        hold: ItemMoment.Hold? = null,
    ): ItemMoment.Decision {
        val title = deadline?.title ?: entry?.title ?: intention.about
        val hint = if (title != intention.about) intention.about else ""
        val dueMs = if (isSlot) intention.dueMs else (deadline?.dueMs ?: entry?.dueMs ?: intention.dueMs)
        return check(
            hold = hold,
            title = title,
            dueMs = dueMs,
            clock = clock,
            nowMs = nowMs,
            isFirm = deadline?.hard == true || deadline?.dueKind?.trim()?.lowercase() == "hard" || entry?.dueKind?.trim()?.lowercase() == "hard",
            isBill = entry?.isBill == true,
            isAppointment = entry != null && "Appointment" in entry.kinds,
            textHint = hint,
            bedEndedDayIso = bedEndedDayIso,
        )
    }

    /**
     * 148/1.2 Gate a planned step against its item's date:
     * drop only on [ItemMoment.State.PASSED]; on [ItemMoment.State.QUIET] keep when [isOwn]
     * or when the step's local date is after the item's local date.
     */
    fun allowsStep(
        intention: Intention,
        deadline: WorkingSet.Deadline?,
        entry: CatalogueEntry?,
        clock: AgentClock,
        nowMs: Long,
        isOwn: Boolean,
        isSlot: Boolean = false,
        bedEndedDayIso: String? = null,
        hold: ItemMoment.Hold? = null,
    ): Boolean {
        val itemDueMs = if (isSlot) intention.dueMs else (deadline?.dueMs ?: entry?.dueMs ?: intention.dueMs)
        // a done does not reach a later day's step, nor the person's own step timed after it
        val standing = hold?.takeUnless { h ->
            // 148/8.2 a step timed after the yes was never let go
            h.letGoAtMs?.let { intention.dueMs > it } == true ||
            h.doneAtMs?.let { clock.localDate(intention.dueMs) > h.untilIso || (isOwn && intention.dueMs > it) } == true
        }
        val dec = checkStep(intention, deadline, entry, clock, nowMs, isSlot = isSlot, bedEndedDayIso = bedEndedDayIso, hold = standing)
        if (dec.reason == ItemMoment.DONE_REASON || (!isOwn && dec.reason == ItemMoment.HELD_REASON)) return false
        return when (dec.state) {
            ItemMoment.State.PASSED -> false
            ItemMoment.State.QUIET -> isOwn || clock.localDate(intention.dueMs) > clock.localDate(itemDueMs)
            ItemMoment.State.LIVE, ItemMoment.State.OWED -> true
        }
    }

    fun checkReminder(
        reminder: TimedReminders.Reminder,
        meta: Meta?,
        clock: AgentClock,
        nowMs: Long,
        treatOnTimeAsLive: Boolean = false,
        bedEndedDayIso: String? = null,
        hold: ItemMoment.Hold? = null,
    ): ItemMoment.Decision {
        val isPendingFuture = reminder.status == TimedReminders.Status.PENDING &&
            (reminder.at > nowMs || (treatOnTimeAsLive && reminder.at >= nowMs - ON_TIME_GRACE_MS))
        return check(
            // 148/4.1 "done" answers what had already rung; a reminder timed after it still rings and shows
            hold = hold?.takeUnless { h -> h.doneAtMs?.let { reminder.at > it } == true },
            title = reminder.text,
            dueMs = reminder.at,
            clock = clock,
            nowMs = nowMs,
            isFirm = meta?.isFirm == true,
            isBill = reminder.billFollowUp || meta?.isBill == true,
            isFuturePendingAlarm = isPendingFuture,
            isAppointment = meta?.isAppointment == true,
            textHint = meta?.title.orEmpty(),
            isTypedReminder = reminder.aboutId == null,
            bedEndedDayIso = bedEndedDayIso,
        )
    }

    fun checkReminder(
        reminder: TimedReminders.Reminder,
        catById: Map<String, CatalogueEntry>,
        clock: AgentClock,
        nowMs: Long,
        treatOnTimeAsLive: Boolean = false,
        bedEndedDayIso: String? = null,
        holds: Map<String, ItemMoment.Hold> = emptyMap(),
    ): ItemMoment.Decision {
        val entry = reminder.aboutId?.takeIf { it.isNotBlank() }?.let(catById::get)
        val hold = holds[KeptWords.thingOfReminder(reminder.id, reminder.aboutId)]
        return checkReminder(reminder, metaOf(entry), clock, nowMs, treatOnTimeAsLive, bedEndedDayIso, hold)
    }
}
