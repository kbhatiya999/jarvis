package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.domain.NudgePolicy

/**
 * 30/3.1 The speak policy gate: one pure function that decides, before any model is paid and before any notification is posted, whether something unprompted may reach the person, and how.
 *
 * `decide(candidate, state, ledger, budget, now)` returns one [Decision]: [Decision.Speak] (a voice talk), [Decision.Notify] (a quiet notification), [Decision.Digest] (kept for the digest, nothing
 * interrupts) or [Decision.Drop] (nothing now; the thing is still in memory and the planner brings it back when it may). Every decision carries a reason for the log and the chat.
 *
 * The rules, in the order they are tried (see [decide]):
 * 1. What the person asked for is never refused here: a timer they set ([Origin.TIMER]) and the consequences of their own request (a late answer, an "Open Gemini" hand-off, a helper notice, a deeper answer
 *    that is ready) only choose their channel.
 * 2. The holds that used to be the planner's `mustStayQuiet` (speaking up off, quiet until, quiet hours, today's cap, the wait between talks, the free-model pause): [hold].
 * 3. A look around never runs in the night window ([HourRange.NIGHT]).
 * 4. The ledger ([Ledger]): the same item is not raised again inside a cooldown that doubles each time it was ignored, nor the same step twice, nor a deadline again today when nothing changed.
 * 5. Only urgency earns a voice ([Budget.voiceFromUrgency], the level of [Urgency]); anything below goes to the digest. A rhythm event the person switched on (morning, evening, a follow-up) earns one.
 * 6. One budget a day counts talks and notifications together ([Budget.perDay]); the most urgent level may use a small reserve on top ([Budget.urgentReserve]). Past it, things go to the digest.
 * 7. The channel ladder ([ladder]) picks the first channel the person's state allows: voice, then a quiet notification, then the digest.
 *
 * 40/4.1 Between rules 5 and 6: the ask windows ([AskWindows]) hold every item and look around that earns an interruption outside the hours the person set (and past their count for the day): a [Decision.Drop], the
 * planner brings it back when a window opens. The person's own reminders ([Candidate.own]), timers, replies, rhythm events and notices are not held; a hard deadline of urgency [Urgency.MAX] passes, as a quiet
 * notification only. 40/4.3 A heavy item that got "not today" is not raised again that day.
 * 30/4.1 [State] carries the free signals about the person ([Presence]: asleep, in use, car, meeting, battery) and [ladder] is the one place that reads them: a voice only when the phone is in use, on headphones or in
 * a car and there is no meeting; a quiet notification when locked; nothing when asleep unless the person set the item. 30/4.2 The climb ([Climb]) is rule 4's second half: an ignored urgent item goes voice again,
 * then a quiet notification, then a card on Today; below urgency 2 it goes to the digest after one ignored raise. A new kind of thing that may interrupt is a new [Origin] with its [Kind]; the rules above do not change.
 */
object SpeakPolicy {
    /** How a thing reaches the person, best first: the ladder is a list of these. */
    enum class Channel { VOICE, NOTIFY, DIGEST }

    /** The rules that apply to an origin. */
    enum class Kind {
        /** A planned step, a routine slot or a deadline: an item of the person's life. */
        ITEM,
        /** A look around with no item (the model finds what to raise). */
        LOOK,
        /** A rhythm event the person switched on (the first look of the day, the evening look-back) or a follow-up they asked for. */
        RHYTHM,
        /** The same talk again, because it could not be delivered. */
        RETRY,
        /** The person's own timer. */
        PERSON,
        /** The consequence of something the person did (a hand-off, a question asked in a talk). */
        REPLY,
        /** Housekeeping the phone reports on its own ("N changes ready"). */
        NOTICE,
        /** 31/3.4 A suggestion by rule ([Suggest]): a Today card or a line of the digest, never an interruption. */
        SUGGESTION,
    }

    /**
     * Where a candidate comes from. [strikes]: an ignored raise of it makes the next wait longer. [spends]: it counts in the day's budget. [voice]: it may be spoken at all.
     */
    enum class Origin(val kind: Kind, val strikes: Boolean = false, val spends: Boolean = false, val voice: Boolean = true) {
        STEP(Kind.ITEM, strikes = true, spends = true),
        SLOT(Kind.ITEM, strikes = true, spends = true),
        DEADLINE(Kind.ITEM, strikes = true, spends = true),
        /** 40/6.2 A short readiness check before something with open prerequisites or blockers ([ReadyChecks.readiness]): an item for the gate, like a slot, spoken in fixed words. */
        READINESS(Kind.ITEM, strikes = true, spends = true),
        /** 40/6.3 The deadline sentinel ([ReadyChecks.before] and [ReadyChecks.after]): a warning ahead of a hard deadline with no step, or a guilt-free renegotiation after a miss; fixed words, the phone queues the answer. */
        SENTINEL(Kind.ITEM, strikes = true, spends = true),
        LOOK(Kind.LOOK, spends = true),
        /** 42/1.2 A rhythm event the person switched on (morning check-in, evening wrap, follow-up): exempt from item budget spend and cooldown/quota holds. */
        RHYTHM(Kind.RHYTHM, spends = false),
        RETRY(Kind.RETRY, strikes = true, spends = true),
        TIMER(Kind.PERSON),
        ANSWER_READY(Kind.REPLY),
        OPEN_GEMINI(Kind.REPLY, voice = false),
        HELPER_NOTICE(Kind.REPLY, voice = false),
        LATE_RESULT(Kind.REPLY, voice = false),
        CHANGES_READY(Kind.NOTICE, spends = true, voice = false),
        /** 30/4.3 The one quiet notification a day at the sort time: what waits for Gemini and what was kept for the digest. */
        DAILY_NOTICE(Kind.NOTICE, spends = true, voice = false),
        /** 30/4.2 Not a raise: the person acted on an item (done, later, skipped), written to the ledger so the item's back-off and climb end. Never decided by the gate. */
        ACTED(Kind.PERSON, strikes = true),
        /** 30/6.3 A closed step read back from the graph's `Move.outcome` history ([Ledger.withHistory]): counts for the back-off and the tuning, never for the budget, never decided. */
        HISTORY(Kind.ITEM, strikes = true),
        /** 31/3.4 A suggestion by rule: urgency 0, answered by the gate with the digest whatever the state, so it is a card and a digest line and never a voice or a notification. */
        SUGGESTION(Kind.SUGGESTION, voice = false),
        /** 31/6.4 A review ritual ([Reviews]): a rhythm item at urgency 0, answered by the gate with the digest whatever the state: one card on Today and one line of the evening wrap, never a voice or a notification. */
        REVIEW(Kind.SUGGESTION, voice = false),
    }

    /**
     * One thing that wants to reach the person. [id] is the item (or the notice, `changes-ready`); [urgency] is the level of [Urgency] (0 to 3); [dueMs] the time it is about (a step's time, a deadline's
     * due time); [title] the words for the log; [own] the person set this item themselves (a reminder they asked for): even asleep it may reach them, quietly (30/4.1).
     */
    data class Candidate(
        val id: String, val origin: Origin, val urgency: Int = 0, val dueMs: Long? = null, val title: String = "", val own: Boolean = false,
        /** 30/6.3 The planned step's action (what the tuning counts by); empty for a deadline, a look, a notice. */
        val action: String = "",
        /** 30/7.2 Where the step fits (`desk`, `home`, `calls`, `anywhere`; empty = not said). */
        val fit: String = "",
        /** 70/3 Hard / "ready by" cutoff within 45 min: bypasses multi-hour ledger cooldown & non-essential AskWindow throttle. */
        val fastLane: Boolean = false,
        /** T16: Dated reminder, bill, parent's medicine, or item marked important: never backs off and is exempt from nudge daily caps. */
        val neverBacksOff: Boolean = false,
    ) {
        /** What names this raise in the ledger: the reminder identity (`<item>@<minute>`) when it has a time, else the id. */
        val key: String get() = if (dueMs != null) ReminderIdentity.key(id, dueMs).toString() else id
    }

    /**
     * The phone's own rules and holds on speaking up: what the planner's `mustStayQuiet` took as separate arguments (it is gone: [hold] is its replacement). [quietHoursNow] is whether the current hour is in a quiet range that is switched on;
     * [spokenToday] is today's count (0 when the log is of another day); [gapMs] is the wait after the last talk, already lengthened for ignored talks ([WakePlanner.gap]).
     */
    data class Limits(
        val enabled: Boolean = true, val quietUntilMs: Long = 0, val quietHoursNow: Boolean = false, val dailyCap: Int = 0, val spokenToday: Int = 0,
        val gapMs: Long = 0, val lastSpokeAt: Long = 0, val ignoredInARow: Int = 0, val quotaUntilMs: Long = 0,
    )

    /**
     * What the phone knows about the person and the day right now. Today it is what [Senses] says and the clock; Step 4 adds the free signals (asleep, in use, car, meeting, battery) here as fields with
     * defaults, and [ladder] reads them. [dayStartMs] is local midnight today (the budget and the ledger count from it).
     */
    data class State(
        val dayStartMs: Long, val hour: Int, val limits: Limits = Limits(),
        val canSpeak: Boolean = true, val whyNot: String? = null, val headphones: Boolean = false,
        /** The hour is inside the night window ([HourRange.NIGHT]). */
        val night: Boolean = HourRange.NIGHT.contains(hour),
        /** 30/4.1 The free signals ([Presence]). The defaults mean "not known" and leave the ladder as it was before Step 4. */
        val asleep: Boolean = false, val nextAlarmMs: Long? = null,
        /** The screen is on and the phone unlocked; null = not known (voice then follows [canSpeak] alone). */
        val inUse: Boolean? = null, val car: Boolean = false, val meeting: Boolean = false, val batteryLow: Boolean = false,
        /** 30/4.3 The person's own hand-off to Gemini is under way: its "Open Gemini" and helper notices are the consequence of what they did and are posted; otherwise they join the Gemini card. */
        val handOffUnderWay: Boolean = false,
        /** 30/6.3 What the person did lately, per kind and part of the day ([Tuning.from]); empty means no band is tuned. */
        val tuning: Tuning.Table = Tuning.Table.EMPTY,
        /** 40/4.1 The ask windows in force ([AskWindows.effective]: the graph's, else the local fallback) and the ISO weekday and minutes after local midnight now. Empty windows change nothing. */
        val asks: AskWindows.Windows = AskWindows.Windows.EMPTY, val dayOfWeek: Int = 1, val minute: Int = hour * 60,
        /** 40/4.3 The heavy items that got "not today" on the local date of now ([Neglect.Store.notTodayOn]): not raised again today. */
        val notToday: Set<String> = emptySet(),
    )

    /**
     * The day's budget and the voice threshold: [perDay] raises (talks and notifications together; 0 = no budget), [urgentReserve] more for urgency 3 only, [voiceFromUrgency] the lowest urgency that earns a
     * voice (0 = everything may speak, as before the gate), [noticeGapMs] the least time between two notices of the same kind.
     */
    data class Budget(
        val perDay: Int = DEFAULT_PER_DAY, val urgentReserve: Int = DEFAULT_URGENT_RESERVE, val voiceFromUrgency: Int = DEFAULT_VOICE_FROM, val noticeGapMs: Long = NOTICE_GAP_MS,
    )

    const val DEFAULT_PER_DAY = 6
    const val DEFAULT_URGENT_RESERVE = 2
    const val DEFAULT_VOICE_FROM = 2
    const val NOTICE_GAP_MS = 60 * 60_000L

    /** 30/3.5 A talk Jarvis opened ends after this long unless the person speaks (the phone's timer; the prompt says the same to the voice). */
    const val OPENED_TALK_MAX_MS = 45_000L

    sealed interface Decision {
        val reason: String
        /** The channel it was given, or null for a drop. */
        val channel: Channel?

        data class Speak(override val reason: String) : Decision { override val channel get() = Channel.VOICE }
        data class Notify(override val reason: String) : Decision { override val channel get() = Channel.NOTIFY }
        data class Digest(override val reason: String) : Decision { override val channel get() = Channel.DIGEST }
        data class Drop(override val reason: String) : Decision { override val channel: Channel? get() = null }

        /** True when the person is reached now: a voice talk or a notification. */
        val interrupts: Boolean get() = this is Speak || this is Notify
    }

    /**
     * Why nothing unprompted may happen now, or null: what the planner's old `mustStayQuiet` said. A notice ([Kind.NOTICE]) only waits for a requested quiet and quiet hours; it is not a talk, so the cap, the wait
     * between talks and the model pause do not hold it, and it does not need "speaking up on its own" to be on.
     */
    fun hold(l: Limits, now: Long, kind: Kind, describe: (Long) -> String): String? = when {
        kind == Kind.PERSON || kind == Kind.REPLY -> null
        now < l.quietUntilMs -> "you asked for quiet until ${describe(l.quietUntilMs)}"
        l.quietHoursNow -> "quiet hours"
        kind == Kind.NOTICE -> null
        !l.enabled -> "speaking up on its own is off"
        l.dailyCap > 0 && l.spokenToday >= l.dailyCap -> "today's ${l.dailyCap} talks are done"
        // 42/1.2 User-enabled rhythm events (morning/evening/follow-up) still obey quiet hours/quietUntil/enabled/dailyCap, but are exempt from gapMs cooldown and free-model quota holds.
        kind == Kind.RHYTHM -> null
        l.lastSpokeAt > 0 && now - l.lastSpokeAt < l.gapMs -> "it spoke up ${(now - l.lastSpokeAt) / 60_000} min ago" + if (l.ignoredInARow >= 2) " and the last talks were ignored" else ""
        now < l.quotaUntilMs -> "the free model limit is used up for now"
        else -> null
    }

    /** Whether [c] may use a voice at all: the person's own and the answers to them, the rhythm they switched on, and anything urgent enough. A notice never does. */
    fun earnsVoice(c: Candidate, b: Budget): Boolean = when (c.origin.kind) {
        Kind.PERSON, Kind.REPLY, Kind.RHYTHM, Kind.RETRY -> c.origin.voice
        Kind.NOTICE, Kind.SUGGESTION -> false
        Kind.ITEM, Kind.LOOK -> c.urgency >= b.voiceFromUrgency && c.origin.voice
    }

    /** 30/6.3 [earnsVoice], and also an item one level below the threshold (but with something asked of the person) in a band where they usually answer this kind ([Tuning.Verdict.MAY_SPEAK]). */
    private fun earns(c: Candidate, state: State, b: Budget): Boolean =
        earnsVoice(c, b) || (c.origin.kind == Kind.ITEM && c.origin.voice && c.urgency >= 1 && state.tuning.verdict(Tuning.kindOf(c), IdleLook.dayPart(state.hour)) == Tuning.Verdict.MAY_SPEAK)

    /** 30/7.2 The call hours (local) a `calls` step fits in. */
    val CALL_HOURS = 9..18

    /**
     * 30/7.2 Why [c]'s fit says now is not the moment, or null. A step that needs a phone call (`calls`) does not fit a meeting or the hours outside [CALL_HOURS]; `desk` and `home` have no free signal
     * (the phone does not know where the person is), so they never block, and `anywhere` or no fit never does. Only for an item whose step said so; the skill's plan record ([SkillParts]) writes `fit`.
     */
    fun fitBlock(c: Candidate, state: State): String? = when {
        c.fit != "calls" -> null
        state.meeting -> "it needs a phone call and they are in a meeting"
        state.hour !in CALL_HOURS -> "it needs a phone call and it is outside call hours"
        else -> null
    }

    /**
     * 30/4.1 Why [c] may not be spoken to now, or null when a voice is fine: asleep, in a meeting, the battery low (urgency 3 excepted), the phone cannot speak (a call, Do Not Disturb, silent, no headphones when the
     * speaker is off) or it is locked with no headphones and no car (a voice is for a phone in use). The words are the reason in the log and the chat.
     */
    fun voiceBlock(c: Candidate, state: State, now: Long = 0L, describe: (Long) -> String = { it.toString() }): String? = when {
        state.asleep -> Presence.asleepWords(state.nextAlarmMs, now, describe)
        state.meeting -> "in a meeting"
        state.batteryLow && c.urgency < Urgency.MAX -> "the battery is low"
        !state.canSpeak -> state.whyNot ?: "the phone cannot speak now"
        state.inUse == false && !state.headphones && !state.car -> "the phone is locked and no headphones are on"
        else -> null
    }

    /**
     * The channels [c] may reach the person by now, best first. The first is the decision. A voice only when the phone is in use, on headphones or in a car, and there is no meeting ([voiceBlock]); a quiet
     * notification when the thing earns a voice but a voice is not right (locked, a meeting); nothing but the digest when the person is asleep, unless they set the item themselves ([Candidate.own]), which
     * is then a quiet notification. Not earning a voice at all is the digest. A notice is a quiet notification, or nothing when asleep.
     */
    fun ladder(c: Candidate, state: State, b: Budget): List<Channel> = channels(c, state, b)

    private fun channels(c: Candidate, state: State, b: Budget): List<Channel> = when (c.origin.kind) {
        Kind.PERSON -> listOf(Channel.VOICE, Channel.NOTIFY)
        Kind.REPLY -> if (c.origin.voice && voiceBlock(c, state) == null) listOf(Channel.VOICE, Channel.NOTIFY) else listOf(Channel.NOTIFY)
        Kind.NOTICE -> if (state.asleep) listOf(Channel.DIGEST) else listOf(Channel.NOTIFY, Channel.DIGEST)
        Kind.SUGGESTION -> listOf(Channel.DIGEST)
        else -> when {
            !earns(c, state, b) -> listOf(Channel.DIGEST)
            state.asleep -> if (c.own) listOf(Channel.NOTIFY, Channel.DIGEST) else listOf(Channel.DIGEST)
            else -> listOfNotNull(Channel.VOICE.takeIf { voiceBlock(c, state) == null }, Channel.NOTIFY, Channel.DIGEST)
        }
    }

    private fun on(channel: Channel, reason: String): Decision = when (channel) {
        Channel.VOICE -> Decision.Speak(reason)
        Channel.NOTIFY -> Decision.Notify(reason)
        Channel.DIGEST -> Decision.Digest(reason)
    }

    private fun minutes(ms: Long) = (ms.coerceAtLeast(0) + 59_999) / 60_000

    private fun isProtected(c: Candidate): Boolean =
        c.neverBacksOff || NudgePolicy.isProtectedTopic(c.title)

    /** The gate. Pure: everything it needs is passed in; it writes nothing (the caller records what it did in the [Ledger]). [describe] turns a time into words (the clock's `describe`). */
    fun decide(c: Candidate, state: State, ledger: Ledger, budget: Budget, now: Long, describe: (Long) -> String = { it.toString() }): Decision {
        val kind = c.origin.kind
        val protectedItem = isProtected(c)
        // 1. the person's own, and the consequence of what they did: only the channel is chosen
        // 30/4.3 except an "Open Gemini" or helper notice with no hand-off of the person's under way: it joins the Waiting for Gemini card
        if ((c.origin == Origin.OPEN_GEMINI || c.origin == Origin.HELPER_NOTICE) && !state.handOffUnderWay) return Decision.Digest("no hand-off is under way: it joins the Waiting for Gemini card")
        // 31/3.4 a suggestion never interrupts: it is a card on Today and a line of the digest, whatever the budget, the hour or the person's state
        if (kind == Kind.SUGGESTION) return Decision.Digest("a suggestion: a card on Today and a line of the digest, never an interruption")
        if (kind == Kind.PERSON || kind == Kind.REPLY) return on(ladder(c, state, budget).first(), if (kind == Kind.PERSON) "the person set it" else "an answer to the person")
        // 2. the holds (T16: quiet hours and quiet-until still wait; dailyCap and gapMs are for nudges only, not protected items)
        val effectiveLimits = when {
            protectedItem -> state.limits.copy(dailyCap = 0)
            c.fastLane -> state.limits.copy(lastSpokeAt = 0L)
            else -> state.limits
        }
        hold(effectiveLimits, now, kind, describe)?.let { why ->
            // a notice does not come back by itself: it waits in the digest. A talk stays where it is and the planner brings it back when the hold ends.
            return if (kind == Kind.NOTICE) Decision.Digest(why) else Decision.Drop(why)
        }
        // the same talk again is already admitted
        if (kind == Kind.RETRY) return on(ladder(c, state, budget).first(), "the same talk, tried again")
        // 3. no look around in the night window
        if (kind == Kind.LOOK && state.night) return Decision.Drop("night: no looks around")
        // 40/4.3 a heavy item the person said "not today" to is not raised again today (the next ask window brings it back)
        if (kind == Kind.ITEM && c.id in state.notToday) return Decision.Drop("they said today is not a good day for it: the next ask window")
        // 4. the ledger (T16: protected items never back off, climb down to digest, or get skipped by outcome rules)
        if (kind == Kind.NOTICE) {
            ledger.lastRaiseAt(c.id)?.takeIf { now - it < budget.noticeGapMs }?.let { return Decision.Digest("the same notice was posted ${minutes(now - it)} min ago") }
        } else {
            val strikes = ledger.strikes(c.id)
            // 30/4.2 below urgency 2 an item raised once without an answer is not raised again: it goes to the digest
            if (!protectedItem && kind == Kind.ITEM && Climb.rung(strikes, c.urgency) == Climb.Rung.DIGEST) return Decision.Digest("urgency ${c.urgency}, raised once with no answer: it goes to the digest")
            if (!c.fastLane && !protectedItem) {
                ledger.cooldownEnd(c.id)?.takeIf { it > now }?.let { until ->
                    return Decision.Drop("raised and ignored $strikes time(s): not again for ${minutes(until - now)} min")
                }
            }
            if (c.origin == Origin.STEP || c.origin == Origin.SLOT || c.origin == Origin.READINESS) {
                if (ledger.handled(c.key)) return Decision.Drop("this step was already dealt with (${c.key})")
            }
            // 30/7.3 the skill's outcome rule: two ignored raises in 3 days and not a hard deadline in its lead: kept for the digest (the check-in query skips it the same way)
            if (!protectedItem && kind == Kind.ITEM && OutcomeRule.skip(ledger.ignoredSince(c.id, now - OutcomeRule.WINDOW_MS), c.urgency >= Climb.FROM_URGENCY)) return Decision.Digest("raised and ignored ${OutcomeRule.IGNORED_MIN} times in ${OutcomeRule.WINDOW_DAYS} days: it goes to the digest")
            if (c.origin == Origin.DEADLINE && ledger.unchanged(c.id, c.urgency, c.dueMs, state.dayStartMs)) return Decision.Drop("raised today already and nothing changed")
            // 30/4.2 the climb: a third ignored raise of an urgent item is a card on Today, not another interruption
            if (!protectedItem && kind == Kind.ITEM && Climb.rung(strikes, c.urgency) == Climb.Rung.CARD) return Decision.Digest("raised $strikes times with no answer: it is a card at the top of Today now")
        }
        // 30/6.3 a kind the person answers rarely in this part of the day goes to the digest there (never an urgency 3 or protected item)
        if (!protectedItem && kind == Kind.ITEM && c.urgency < Urgency.MAX) {
            val cell = state.tuning.cell(Tuning.kindOf(c), IdleLook.dayPart(state.hour))
            if (cell != null && cell.verdict == Tuning.Verdict.TO_DIGEST) return Decision.Digest("${Tuning.kindOf(c)} is answered ${cell.percent}% of the time in the ${cell.band} (${cell.answered} of ${cell.total}): it goes to the digest")
        }
        // 5. only urgency earns a voice
        if (!earns(c, state, budget) && kind != Kind.NOTICE) {
            return if (c.id.startsWith(LOOK_PREFIX)) Decision.Drop("nothing urgent to raise") else Decision.Digest("urgency ${c.urgency} is below ${budget.voiceFromUrgency}: it goes to the digest")
        }
        // 40/4.1 the ask windows: what earns an interruption is raised only inside them. The person's own reminder is not held; a hard deadline at urgency 3 passes, as a quiet notification (never a voice).
        var outsideAsks = false
        if ((kind == Kind.ITEM || kind == Kind.LOOK) && !c.own && !c.fastLane && !protectedItem) {
            AskWindows.closed(c, state.asks, state.dayOfWeek, state.minute, ledger, state.dayStartMs)?.let { why ->
                if (kind == Kind.ITEM && c.urgency >= Urgency.MAX) outsideAsks = true else return Decision.Drop(why)
            }
        }
        // 6. one budget for talks and notifications together (42/1.2: user-enabled rhythm beats and T16 protected items are exempt)
        if (budget.perDay > 0 && kind != Kind.RHYTHM && !protectedItem) {
            val limit = budget.perDay + if (c.urgency >= Urgency.MAX) budget.urgentReserve else 0
            val spent = ledger.spent(state.dayStartMs)
            if (spent >= limit) return Decision.Digest("today's budget of $limit is spent ($spent so far)")
        }
        // 30/7.2 a step whose fit is not now (a call in a meeting): kept for later, except an urgency 3 item, which gets a quiet notification
        fitBlock(c, state)?.let { why -> return if (c.urgency >= Urgency.MAX) Decision.Notify("$why: a quiet notification") else Decision.Digest("$why: kept for later") }
        // 7. the channel the person's state allows (30/4.2: on the second climb step the voice is skipped, a quiet notification is the next thing)
        val quietStep = !protectedItem && kind == Kind.ITEM && Climb.rung(ledger.strikes(c.id), c.urgency) == Climb.Rung.QUIET_NOTE
        val channel = ladder(c, state, budget).firstOrNull { !((quietStep || outsideAsks) && it == Channel.VOICE) } ?: Channel.DIGEST
        val block = voiceBlock(c, state, now, describe)
        return on(channel, when (channel) {
            Channel.VOICE -> if (kind == Kind.RHYTHM) "the rhythm they switched on" else "urgency ${c.urgency}"
            Channel.NOTIFY -> when {
                kind == Kind.NOTICE -> "a notice, quietly"
                state.asleep -> "asleep, but the person set it: quietly"
                outsideAsks -> "urgency ${c.urgency} is a hard deadline outside your ask windows: a quiet notification, never a voice"
                quietStep -> "urgency ${c.urgency}, raised ${ledger.strikes(c.id)} times with no answer: a quiet notification"
                else -> "urgency ${c.urgency}, but a voice is not right now" + (block?.let { " ($it)" } ?: "")
            }
            Channel.DIGEST -> if (state.asleep) Presence.asleepWords(state.nextAlarmMs, now, describe) + ": kept for the digest" else "nothing earns an interruption now"
        })
    }

    /** The id prefix of a candidate that is not an item (the look around, a rhythm event): nothing to put in a digest when it is refused. */
    const val LOOK_PREFIX = "look:"
}
