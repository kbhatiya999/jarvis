package com.kbhatiya999.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate
import com.kbhatiya999.jarvis.core.memory.local.TurnBookStore
import com.kbhatiya999.jarvis.domain.CoachTurn
import com.kbhatiya999.jarvis.domain.ItemMoment
import com.kbhatiya999.jarvis.domain.KeptWords
import com.kbhatiya999.jarvis.domain.LookBack
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import com.kbhatiya999.jarvis.domain.Rhythms
import com.kbhatiya999.jarvis.domain.Turn
import com.kbhatiya999.jarvis.domain.TurnBook
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 148/3.1 Android side of the book of turns: one lock around [TurnBookStore] and what [TurnBook] needs to know about a thing.
 * No key and no network are used. Callers save the words first ([KeptWordsBox]); neither words nor names are logged.
 */
object TurnBookBox {
    private const val MOVE_FAILED = "I couldn't read that time. Say a time like 6 pm."
    private val lock = Any()

    /** Bumped on every change so cards redraw. */
    var revision by mutableIntStateOf(0)
        private set

    private fun store(context: Context) = TurnBookStore(AndroidPlatform.filesOnly(context))

    /** The book as last read; dropped on every write. This box is the only writer. */
    private var cached: List<Turn>? = null

    /** Reminders as they were before a move made here, so its Undo can put them back while the app runs. */
    private val beforeMove = ConcurrentHashMap<String, TimedReminders.Reminder>()

    private fun all(context: Context): List<Turn> = synchronized(lock) {
        val turns = cached ?: store(context).all().also { cached = it }
        withoutStaleMoves(context, turns)
    }

    /** A move question is declined once its reminder was moved or ended any other way. */
    private fun withoutStaleMoves(context: Context, turns: List<Turn>): List<Turn> {
        val asking = turns.filter { it.kind == Turn.Kind.MOVE && it.state == Turn.State.ASKING }
        if (asking.isEmpty()) return turns
        val reminders = runCatching { AndroidPlatform.jarvis(context).agent.timedReminders.items.value }.getOrNull() ?: return turns
        val stale = asking.filter { turn ->
            val now = reminders.firstOrNull { it.id == turn.reminderId }
            now == null || now.status == TimedReminders.Status.CANCELLED || now.at != turn.reminderAtMs
        }
        if (stale.isEmpty()) return turns
        stale.forEach { put(context, it.copy(state = Turn.State.DECLINED, seen = true)) }
        // posted, as a screen may be reading the book right now
        Handler(Looper.getMainLooper()).post { revision++ }
        return store(context).all().also { cached = it }
    }

    private fun put(context: Context, turn: Turn): Boolean = synchronized(lock) {
        cached = null
        store(context).put(turn)
    }

    /** 148/4.1 What a "done" on a reminder is about: its item, else the reminder itself. */
    private fun thingOf(reminderId: String, aboutId: String?): String =
        KeptWords.thingOfReminder(reminderId, aboutId?.takeUnless { it in TimedReminders.SHARED_SNOOZE_IDS })

    /** 148/4.1 Records a done on the item [id]. Call only once it was really carried out. */
    fun done(context: Context, id: String, title: String = "") = record(context, id, title, null, null)

    /** 148/4.1 Records a done on a reminder, or on the item it is about. */
    fun doneReminder(context: Context, reminder: TimedReminders.Reminder) =
        record(context, thingOf(reminder.id, reminder.aboutId), reminder.text, reminder.id, reminder.at)

    private fun record(context: Context, thing: String, title: String, reminderId: String?, dueMs: Long?) {
        if (thing.isBlank()) return
        val about = about(context, thing, reminderId)
        val known = about.thing != null
        val words = if (known) about.title else title
        val sensitive = if (known) {
            about.sensitive
        } else {
            runCatching { LockScreenNotifications.isItemSensitive(context, thing, title) }.getOrDefault(true)
        }
        val keeps = if (known) about.isProtected else words.isBlank() || ItemMoment.isProtected(ItemMoment.Item(title = words))
        val turn = TurnBook.done(
            TurnBook.ID_PREFIX + UUID.randomUUID(), System.currentTimeMillis(), thing,
            TurnBook.shortName(words, sensitive), today(), keeps,
            // 148/5.1 a late done counts on the reminder's own day
            dueMs?.let(::dayOf)?.takeIf { it < today() },
        )
        if (put(context, turn)) changed()
    }

    /** 148/4.1 The Undo of a done: its record no longer counts. */
    fun notDone(context: Context, id: String) {
        val mine = all(context).filter { it.thing == id && it.kind == Turn.Kind.DONE && it.state == Turn.State.APPLIED }
        val newest = mine.maxByOrNull { it.atMs } ?: return
        if (put(context, newest.copy(state = Turn.State.UNDONE))) changed()
    }

    fun notDoneReminder(context: Context, reminder: TimedReminders.Reminder) =
        notDone(context, thingOf(reminder.id, reminder.aboutId))

    /** 148/4.1 Read from the cache only: this is asked from inside every moment check. */
    fun bedMark(context: Context): ItemMoment.BedMark? =
        TurnBook.bedMark(synchronized(lock) { cached ?: store(context).all().also { cached = it } })

    private fun dayOf(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime()
        .let { ItemMoment.effectiveDayIso(it.toLocalDate().toString(), it.hour) }

    private fun today(): String = LocalDateTime.now().let { ItemMoment.effectiveDayIso(it.toLocalDate().toString(), it.hour) }

    /** Said or shown when the book could not be written; it is in no book and claims nothing. */
    private fun notSaved(thing: String) =
        Turn("", 0L, thing, Turn.Kind.TOLD, Turn.State.APPLIED, KeptWords.NOT_SAVED_LINE)

    fun holds(context: Context): Map<String, ItemMoment.Hold> {
        revision // read so a screen redraws after a change
        val holds = Rhythms.holds(all(context), rhythmReminders(context))
        if (holds.isEmpty()) return holds
        // a reminder about a held item is held with it, under its own card id too
        val reminders = runCatching { AndroidPlatform.jarvis(context).agent.timedReminders.items.value }.getOrDefault(emptyList())
        return holds + reminders.mapNotNull { r -> r.aboutId?.let(holds::get)?.let { "local-rem:${r.id}" to it } }
    }

    /** 148/4.1 See [TurnBook.isBookSentence]. */
    fun isBookSentence(context: Context, words: String): Boolean =
        TurnBook.isBookSentence(words, all(context), today(), System.currentTimeMillis())

    /** 148/5.1 The repeating thing was already answered today, so a ring of this reminder asks nothing. */
    fun rhythmAnswered(context: Context, reminderId: String, aboutId: String?, reminderAtMs: Long): Boolean {
        val hold = Rhythms.answered(all(context), rhythmReminders(context))[thingOf(reminderId, aboutId)] ?: return false
        // one timed after the answer still speaks and retries
        return hold.untilIso == today() && reminderAtMs <= (hold.doneAtMs ?: return false)
    }

    /** 148/5.1 What a question just asked aloud was about, so a voice talk can take its answer. */
    fun askedAloud(context: Context): String? = TurnBook.open(all(context), today())
        ?.takeIf { Rhythms.askedAloud(it) && System.currentTimeMillis() - it.atMs < CoachTurn.UNDO_MEMORY_MS }
        ?.thing

    /** The message still to be shown, with its buttons. */
    fun open(context: Context): Turn? {
        revision
        return TurnBook.open(all(context), today())
    }

    /** The newest change the book made, if it is recent enough for a spoken "undo". */
    fun newestChange(context: Context): Turn? = all(context)
        .filter { it.state == Turn.State.APPLIED && it.kind != Turn.Kind.TOLD && it.kind != Turn.Kind.DONE &&
            it.kind != Turn.Kind.LOOKED && canUndo(it)
        }
        .maxByOrNull { it.atMs }
        ?.takeIf { System.currentTimeMillis() - it.atMs <= CoachTurn.UNDO_MEMORY_MS }

    fun canUndo(turn: Turn): Boolean = turn.kind != Turn.Kind.MOVE || beforeMove.containsKey(turn.id)

    /**
     * Settles [words] said about [thing] (null: not about one item); [reminderId] is the reminder being talked about. Returns this
     * sentence's own entry, whose reply is to be shown or spoken, or null when the words are not understood here.
     * With [only], nothing but a new entry of those kinds is taken.
     */
    fun say(context: Context, words: String, thing: String?, only: Set<Turn.Kind>? = null, reminderId: String? = null): Turn? {
        var toAnswer: TurnBook.Read.Answer? = null
        val turn = synchronized(lock) {
            val turns = all(context)
            val about = about(context, thing, reminderId)
            val read = TurnBook.read(words, about, turns, TurnBook.ID_PREFIX + UUID.randomUUID(), System.currentTimeMillis())
            val kind = when (read) {
                is TurnBook.Read.New -> read.turn.kind
                is TurnBook.Read.Answer -> read.turn.kind
                null -> null
            }
            if (only != null && kind !in only) return@synchronized null
            when (read) {
                null -> null
                is TurnBook.Read.New -> written(context, read.turn, turns)
                is TurnBook.Read.Answer -> {
                    toAnswer = read
                    null
                }
            }
        }
        // answered outside the lock: moving a reminder waits for the main thread
        toAnswer?.let { return answer(context, it.turn.id, it.yes) }
        if (turn != null) changed()
        return turn
    }

    /** Writes a new entry; the same hold said twice stays one entry, so one Undo still reverses it. */
    private fun written(context: Context, turn: Turn, turns: List<Turn>): Turn {
        val held = setOf(Turn.Kind.WEEK, Turn.Kind.DAY)
        val same = turns
            .filter { it.thing == turn.thing && it.state == Turn.State.APPLIED && it.kind in held }
            .maxByOrNull { it.atMs }
            ?.takeIf { it.kind == turn.kind && it.untilIso == turn.untilIso && it.dayIso == turn.dayIso }
        val asked = turn.reminderId?.let { rid ->
            AndroidPlatform.jarvis(context).agent.timedReminders.items.value.firstOrNull { it.id == rid }?.at
        }
        val next = turn.copy(id = same?.id ?: turn.id, reminderAtMs = asked)
        return if (put(context, next)) next else notSaved(turn.thing)
    }

    /** Yes or no to the entry that is asking; an old question takes no answer. */
    fun answer(context: Context, id: String, yes: Boolean): Turn? {
        val asking = all(context).firstOrNull { it.id == id && it.state == Turn.State.ASKING && it.onIso == today() } ?: return null
        val next = if (!yes) {
            asking.copy(state = Turn.State.DECLINED, reply = "Okay, nothing changed.")
        } else {
            when (asking.kind) {
                Turn.Kind.RHYTHM -> asking.copy(state = Turn.State.APPLIED, reply = Rhythms.savedReply(all(context), asking))
                Turn.Kind.WAITING_FOR -> asking.copy(
                    state = Turn.State.APPLIED,
                    reply = "Noted: you're waiting for ${asking.detail} since today. It stays open.",
                )
                Turn.Kind.NEW_TASK -> {
                    val added = KeptWordsBox.keep(context, KeptWordsBox.newId(), asking.detail.orEmpty(), about = null)
                    if (added == null) {
                        notSaved(asking.thing)
                    } else {
                        asking.copy(state = Turn.State.APPLIED, addedId = added.id, reply = "Added to To sort: ${asking.detail}.")
                    }
                }
                Turn.Kind.MOVE -> moved(context, asking)
                Turn.Kind.LATE -> asking.copy(state = Turn.State.APPLIED, reply = "Okay, noted as wished: ${asking.name}.")
                // yes to the one question means "this week"
                Turn.Kind.QUESTION -> {
                    val read = TurnBook.read(
                        "this week", about(context, asking.thing, null), all(context),
                        TurnBook.ID_PREFIX + UUID.randomUUID(), System.currentTimeMillis(),
                    )
                    (read as? TurnBook.Read.New)?.turn ?: return null
                }
                else -> return null
            }
        }
        // "undo" takes the newest change, so an entry counts from when it was carried out
        val stamped = next.copy(atMs = System.currentTimeMillis())
        val result = if (next.id.isEmpty() || put(context, stamped)) next else notSaved(asking.thing)
        changed()
        return result
    }

    private fun moved(context: Context, asking: Turn): Turn {
        val rid = asking.reminderId.orEmpty()
        val before = runCatching {
            AndroidPlatform.jarvis(context).agent.timedReminders.items.value.firstOrNull { it.id == rid }
        }.getOrNull()
        val out = CoachVoiceRunner.applyMove(context, rid, asking.detail.orEmpty())
        // the failure text of applyMove is written for the model, so it is never said
        if (!out.applied || before == null) return asking.copy(state = Turn.State.DECLINED, reply = MOVE_FAILED)
        beforeMove[asking.id] = before
        return asking.copy(state = Turn.State.APPLIED, reply = out.reply)
    }

    /** Reverses everything the entry's sentence did. False when there was nothing to reverse. */
    fun undo(context: Context, id: String): Boolean {
        val turn = all(context).firstOrNull { it.id == id && it.state == Turn.State.APPLIED && it.kind != Turn.Kind.TOLD }
            ?: return false
        if (turn.kind == Turn.Kind.MOVE) {
            val before = beforeMove[id] ?: return false
            if (!CoachVoiceRunner.restoreMoved(context, before)) return false
            beforeMove.remove(id)
        }
        turn.addedId?.let { KeptWordsBox.remove(context, it) }
        val done = put(context, turn.copy(state = Turn.State.UNDONE))
        if (done) changed()
        return done
    }

    fun seen(context: Context, id: String) {
        val done = all(context).firstOrNull { it.id == id }?.let { put(context, it.copy(seen = true)) } == true
        if (done) changed()
    }

    private fun about(context: Context, thing: String?, talking: String?): TurnBook.About {
        val today = today()
        val hour = LocalDateTime.now().hour
        val areas = areas(context)
        val rhythmReminders = rhythmReminders(context)
        val none = TurnBook.About(thing = null, todayIso = today, hour = hour, areas = areas, reminders = rhythmReminders)
        if (thing.isNullOrBlank()) return none
        // 148/5.1 a repeating thing is its own thing, with no item or reminder behind it
        if (thing.startsWith(Rhythms.THING_PREFIX)) {
            // one not saved yet has no name, but its own question is still about it
            val name = Rhythms.all(all(context)).firstOrNull { it.id == thing }?.name.orEmpty()
            return none.copy(thing = thing, title = name)
        }
        return runCatching {
            val jarvis = AndroidPlatform.jarvis(context)
            val reminders = jarvis.agent.timedReminders.items.value
            val rid = talking ?: thing.removePrefix("local-rem:").takeIf { thing.startsWith("local-rem:") }
            val own = rid?.let { id -> reminders.firstOrNull { it.id == id } }
            val itemId = own?.aboutId ?: thing.takeUnless { it.startsWith("local-rem:") }
            val entry = itemId?.let { id -> jarvis.memory.livingCatalogue().firstOrNull { it.id == id } }
            val deadline = itemId?.let { id -> jarvis.memory.currentWorkingSet()?.deadlines?.firstOrNull { it.id == id } }
            val title = entry?.title ?: deadline?.title ?: own?.text ?: return none
            // every reminder about the item may be the one that says money or medicine
            val linked = listOfNotNull(own) + reminders.filter { itemId != null && it.aboutId == itemId }
            val isProtected = ItemMoment.isProtected(
                ItemMoment.Item(
                    title = title,
                    isFirm = deadline?.hard == true || entry?.dueKind?.trim()?.lowercase() == "hard",
                    isBill = linked.any { it.billFollowUp } || entry?.isBill == true,
                    isAppointment = entry != null && "Appointment" in entry.kinds,
                    textHint = linked.joinToString(" ") { it.text },
                ),
            )
            val nowMs = System.currentTimeMillis()
            val open = setOf(TimedReminders.Status.PENDING, TimedReminders.Status.SAID, TimedReminders.Status.MISSED)
            val mine = reminders.filter { KeptWords.thingOfReminder(it.id, it.aboutId) == thing && it.status in open }
            TurnBook.About(
                thing = thing,
                title = title,
                todayIso = today,
                hour = hour,
                areas = areas,
                reminders = rhythmReminders,
                sensitive = LockScreenNotifications.isItemSensitive(context, itemId, title),
                isProtected = isProtected,
                willRing = mine.any { it.at > nowMs && it.status == TimedReminders.Status.PENDING },
                reminderId = talking ?: rid?.takeIf { own != null && own.status in open }
                    ?: mine.minByOrNull { kotlin.math.abs(it.at - nowMs) }?.id,
                itemDateIso = (deadline?.dueMs ?: entry?.dueMs)?.let {
                    Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString()
                },
            )
        }.getOrDefault(none)
    }

    /** 148/5.1 What the home screen shows for each repeating thing. */
    fun rhythmCards(context: Context): List<Rhythms.Card> {
        revision
        val turns = all(context)
        val rhythms = Rhythms.all(turns)
        if (rhythms.isEmpty()) return emptyList()
        val reminders = rhythmReminders(context)
        val today = today()
        return rhythms.map { Rhythms.card(it, turns, today, reminders) }
    }

    /**
     * 148/8.2 The dated things in the old stores that rang with no answer or whose date went by. Read only: nothing is moved,
     * closed or deleted here. Items marked private are left out altogether.
     */
    fun oldThings(context: Context): List<LookBack.Old> = runCatching {
        val jarvis = AndroidPlatform.jarvis(context)
        val clock = jarvis.agent.clock
        val now = System.currentTimeMillis()
        val catById = jarvis.memory.livingCatalogue().associateBy { it.id }
        val all = jarvis.agent.timedReminders.items.value
        val byThing = all.groupBy { thingOf(it.id, it.aboutId) }
        val ringing = all.filter { it.status == TimedReminders.Status.PENDING && it.at > now }
            .mapTo(HashSet()) { thingOf(it.id, it.aboutId) }
        val ws = jarvis.memory.currentWorkingSet()
        val plans = ws?.deadlines.orEmpty().associateBy { it.id }
        val routines = (ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty()).mapTo(HashSet()) { it.id }
        // a repeating or waiting thing is not an old day plan
        fun standing(id: String?): Boolean {
            if (id == null) return false
            val entry = catById[id]
            val plan = plans[id]
            return id in routines || plan?.repeat != null || plan?.waitingOn != null ||
                entry != null && ("Routine" in entry.kinds || entry.repeat != null || entry.waitingOn != null)
        }
        val out = LinkedHashMap<String, LookBack.Old>()
        byThing.forEach { (thing, mine) ->
            val rang = mine.filter {
                (it.status == TimedReminders.Status.SAID || it.status == TimedReminders.Status.MISSED) &&
                    (it.aboutId == null || it.trackUnanswered) && it.at <= now
            }.maxByOrNull { it.at } ?: return@forEach
            if (standing(rang.aboutId)) return@forEach
            val entry = rang.aboutId?.let(catById::get)
            if (entry != null && (PrivacyPolicy.isPrivateVisibility(entry.visibility) || entry.archived || entry.doneAtMs != null)) {
                return@forEach
            }
            val isProtected = ItemMoment.isProtected(
                ItemMoment.Item(
                    title = entry?.title ?: rang.text,
                    isFirm = entry?.dueKind?.trim()?.lowercase() == "hard",
                    isBill = entry?.isBill == true || mine.any { it.billFollowUp },
                    isAppointment = entry != null && "Appointment" in entry.kinds,
                    textHint = mine.joinToString(" ") { it.text },
                ),
            )
            out[thing] = LookBack.Old(
                thing, entry?.title ?: rang.text, dayOf(rang.at),
                ItemMomentGate.checkReminder(rang, ItemMomentGate.metaOf(entry), clock, now).state,
                isProtected, thing in ringing,
            )
        }
        ws?.deadlines.orEmpty().forEach { d ->
            val due = d.dueMs ?: return@forEach
            val entry = catById[d.id]
            if (due > now || d.doneAtMs != null || standing(d.id)) return@forEach
            if (PrivacyPolicy.isPrivateVisibility(d.visibility) || entry?.doneAtMs != null || entry?.archived == true) return@forEach
            val linked = byThing[d.id].orEmpty()
            val isProtected = ItemMoment.isProtected(
                ItemMoment.Item(
                    title = d.title,
                    isFirm = d.hard || d.dueKind?.trim()?.lowercase() == "hard" || entry?.dueKind?.trim()?.lowercase() == "hard",
                    isBill = entry?.isBill == true || linked.any { it.billFollowUp },
                    isAppointment = entry != null && "Appointment" in entry.kinds,
                    textHint = linked.joinToString(" ") { it.text },
                ),
            )
            val rang = out[d.id]
            val day = dayOf(due)
            val later = rang != null && rang.dateIso > day
            out[d.id] = LookBack.Old(
                d.id, d.title, if (later) rang!!.dateIso else day,
                if (later) rang!!.state else ItemMomentGate.checkDeadline(d, entry, clock, now).state,
                isProtected || rang?.isProtected == true, d.id in ringing,
            )
        }
        out.values.toList()
    }.getOrDefault(emptyList())

    /** 148/8.2 Writes the week's "these went by" line, once. */
    fun lookBack(context: Context, old: List<LookBack.Old>) {
        val written = synchronized(lock) {
            val turns = all(context)
            val passed = LookBack.passedLastWeek(old, turns, holds(context), today())
            LookBack.looked(TurnBook.ID_PREFIX + UUID.randomUUID(), System.currentTimeMillis(), today(), passed, turns)
                ?.let { put(context, it) } == true
        }
        if (written) changed()
    }

    /** 148/8.2 The week's line, while it is still to be shown. */
    fun weekLine(context: Context): Turn? {
        revision
        return LookBack.weekLine(all(context), today())
    }

    fun toOffer(context: Context, old: List<LookBack.Old>): List<LookBack.Old> =
        LookBack.toOffer(old, all(context), holds(context), today())

    /** 148/8.2 A tap on "Let it go" or "Keep" under an offered thing. */
    fun answerOld(context: Context, old: LookBack.Old, go: Boolean) {
        val turn = LookBack.answer(
            TurnBook.ID_PREFIX + UUID.randomUUID(), System.currentTimeMillis(), today(), old, go,
        )
        if (put(context, turn)) changed()
    }

    /** 148/8.2 Offers a late birthday wish, writing the offer the first time so it is not made on a second day. */
    fun offerWish(context: Context, old: List<LookBack.Old>) {
        val written = synchronized(lock) {
            val turns = all(context)
            val pick = LookBack.lateBirthday(old, turns, holds(context), today())
            if (pick == null || turns.any { it.kind == Turn.Kind.LATE && it.thing == pick.thing && it.onIso == today() }) {
                false
            } else {
                put(context, LookBack.lateOffer(TurnBook.ID_PREFIX + UUID.randomUUID(), System.currentTimeMillis(), today(), pick))
            }
        }
        if (written) changed()
    }

    /** 148/8.2 The wish being offered now, if its thing is still unanswered. */
    fun lateWish(context: Context, old: List<LookBack.Old>): Turn? {
        revision
        val turns = all(context)
        val pick = LookBack.lateBirthday(old, turns, holds(context), today()) ?: return null
        return turns.lastOrNull {
            it.kind == Turn.Kind.LATE && it.thing == pick.thing && it.state == Turn.State.ASKING && it.onIso == today()
        }
    }

    /** 148/8.2 Whether this reminder had rung when its thing was let go. A protected one is never hidden. */
    fun letGo(context: Context, reminder: TimedReminders.Reminder, holds: Map<String, ItemMoment.Hold>): Boolean {
        val at = holds[KeptWords.thingOfReminder(reminder.id, reminder.aboutId)]?.letGoAtMs ?: return false
        if (reminder.at > at) return false
        val entry = reminder.aboutId?.let { id ->
            runCatching { AndroidPlatform.jarvis(context).memory.livingCatalogue().firstOrNull { it.id == id } }.getOrNull()
        }
        return !ItemMoment.isProtected(
            ItemMoment.Item(
                title = reminder.text,
                isFirm = entry?.dueKind?.trim()?.lowercase() == "hard",
                isBill = reminder.billFollowUp || entry?.isBill == true,
                isAppointment = entry != null && "Appointment" in entry.kinds,
                textHint = entry?.title.orEmpty(),
            ),
        )
    }

    /** 148/8.2 Records what was just shown, so it is offered on this day only. */
    fun offered(context: Context, shown: List<LookBack.Old>) {
        val written = synchronized(lock) {
            val day = today()
            val had = all(context).filter { it.kind == Turn.Kind.OFFERED && it.onIso == day }.mapTo(HashSet()) { it.thing }
            val fresh = shown.filterNot { it.thing in had }
            fresh.forEach {
                put(context, LookBack.offered(TurnBook.ID_PREFIX + UUID.randomUUID(), System.currentTimeMillis(), day, it))
            }
            fresh.isNotEmpty()
        }
        if (written) changed()
    }

    fun letGoList(context: Context): List<Turn> {
        revision
        return LookBack.letGoList(all(context))
    }

    /** 148/8.2 "Bring back" in the Let go fold. */
    fun bringBack(context: Context, thing: String) {
        val mine = all(context).filter { it.thing == thing && it.kind == Turn.Kind.LETGO && it.state == Turn.State.APPLIED }
        var done = false
        mine.forEach { done = put(context, it.copy(state = Turn.State.UNDONE)) || done }
        if (done) changed()
    }

    private fun areas(context: Context): List<String> = runCatching {
        AndroidPlatform.jarvis(context).memory.livingCatalogue().filter { "Area" in it.kinds && !it.archived }.map { it.title }
    }.getOrDefault(emptyList())

    private fun rhythmReminders(context: Context): List<Rhythms.Reminder> = runCatching {
        val open = setOf(TimedReminders.Status.PENDING, TimedReminders.Status.SAID, TimedReminders.Status.MISSED)
        AndroidPlatform.jarvis(context).agent.timedReminders.items.value.filterNot { it.billFollowUp }.map { r ->
            Rhythms.Reminder(
                thing = thingOf(r.id, r.aboutId),
                text = r.text,
                dueIso = dayOf(r.at),
                open = r.status in open,
                movedFromIso = r.movedFrom?.let(::dayOf),
            )
        }
    }.getOrDefault(emptyList())

    private fun changed() {
        if (Looper.myLooper() == Looper.getMainLooper()) revision++ else Handler(Looper.getMainLooper()).post { revision++ }
    }
}
