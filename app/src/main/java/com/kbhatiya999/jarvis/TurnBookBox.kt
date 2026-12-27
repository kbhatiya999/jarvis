package com.kbhatiya999.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.kbhatiya999.jarvis.core.memory.local.TurnBookStore
import com.kbhatiya999.jarvis.domain.ItemMoment
import com.kbhatiya999.jarvis.domain.KeptWords
import com.kbhatiya999.jarvis.domain.Turn
import com.kbhatiya999.jarvis.domain.TurnBook
import java.time.LocalDateTime
import java.util.UUID

/**
 * 148/3.1 Android side of the book of turns: one lock around [TurnBookStore] and what [TurnBook] needs to know about a thing.
 * No key and no network are used. Callers save the words first ([KeptWordsBox]); neither words nor names are logged.
 */
object TurnBookBox {
    private val lock = Any()

    /** Bumped on every change so cards redraw. */
    var revision by mutableIntStateOf(0)
        private set

    private fun store(context: Context) = TurnBookStore(AndroidPlatform.filesOnly(context))

    private fun all(context: Context): List<Turn> = synchronized(lock) { store(context).all() }

    fun holds(context: Context): Map<String, ItemMoment.Hold> {
        revision // read so a screen redraws after a change
        val holds = TurnBook.holds(all(context))
        if (holds.isEmpty()) return holds
        // a reminder about a held item is held with it, under its own card id too
        val reminders = runCatching { AndroidPlatform.jarvis(context).agent.timedReminders.items.value }.getOrDefault(emptyList())
        return holds + reminders.mapNotNull { r -> r.aboutId?.let(holds::get)?.let { "local-rem:${r.id}" to it } }
    }

    /** The message still to be shown, with its buttons. */
    fun open(context: Context): Turn? {
        revision
        return TurnBook.open(all(context))
    }

    /**
     * Settles [words] said about [thing] (null: not about one item). Returns the entry whose reply is to be shown or spoken,
     * or null when the words are not understood here or could not be written. With [only], nothing but a new entry of those kinds is taken.
     */
    fun say(context: Context, words: String, thing: String?, only: Set<Turn.Kind>? = null): Turn? {
        val turn = synchronized(lock) {
            val book = store(context)
            val about = about(context, thing)
            val read = TurnBook.read(words, about, book.all(), TurnBook.ID_PREFIX + UUID.randomUUID(), System.currentTimeMillis())
            if (only != null && (read as? TurnBook.Read.New)?.turn?.kind !in only) return@synchronized null
            when (read) {
                null -> null
                is TurnBook.Read.New -> read.turn.takeIf { book.put(it) }
                is TurnBook.Read.Answer -> answered(context, book, read.turn, read.yes)
            }
        }
        if (turn != null) changed()
        return turn
    }

    /** Yes or no to the entry that is asking. */
    fun answer(context: Context, id: String, yes: Boolean): Turn? {
        val turn = synchronized(lock) {
            val book = store(context)
            val asking = book.all().firstOrNull { it.id == id && it.state == Turn.State.ASKING } ?: return@synchronized null
            answered(context, book, asking, yes)
        }
        if (turn != null) changed()
        return turn
    }

    private fun answered(context: Context, book: TurnBookStore, asking: Turn, yes: Boolean): Turn? {
        val next = if (!yes) {
            asking.copy(state = Turn.State.DECLINED, reply = "Okay, nothing changed.")
        } else {
            when (asking.kind) {
                Turn.Kind.WAITING_FOR -> asking.copy(
                    state = Turn.State.APPLIED,
                    reply = "Noted: you're waiting for ${asking.detail} since today. It stays open.",
                )
                Turn.Kind.NEW_TASK -> {
                    val added = KeptWordsBox.keep(context, KeptWordsBox.newId(), asking.detail.orEmpty(), about = null)
                        ?: return null
                    asking.copy(state = Turn.State.APPLIED, addedId = added.id, reply = "Added to To sort: ${asking.detail}.")
                }
                // yes to the one question means "this week"
                Turn.Kind.QUESTION -> {
                    val read = TurnBook.read(
                        "this week", about(context, asking.thing), book.all(),
                        TurnBook.ID_PREFIX + UUID.randomUUID(), System.currentTimeMillis(),
                    )
                    (read as? TurnBook.Read.New)?.turn ?: return null
                }
                else -> return null
            }
        }
        return next.takeIf { book.put(it) }
    }

    /** Reverses everything the entry's sentence did. False when there was nothing to reverse. */
    fun undo(context: Context, id: String): Boolean {
        val done = synchronized(lock) {
            val book = store(context)
            val turn = book.all().firstOrNull { it.id == id && it.state == Turn.State.APPLIED && it.kind != Turn.Kind.TOLD }
                ?: return@synchronized false
            turn.addedId?.let { KeptWordsBox.remove(context, it) }
            book.put(turn.copy(state = Turn.State.UNDONE))
        }
        if (done) changed()
        return done
    }

    fun seen(context: Context, id: String) {
        val done = synchronized(lock) {
            val book = store(context)
            book.all().firstOrNull { it.id == id }?.let { book.put(it.copy(seen = true)) } == true
        }
        if (done) changed()
    }

    private fun about(context: Context, thing: String?): TurnBook.About {
        val now = LocalDateTime.now()
        val today = ItemMoment.effectiveDayIso(now.toLocalDate().toString(), now.hour)
        val none = TurnBook.About(thing = null, todayIso = today)
        if (thing.isNullOrBlank()) return none
        return runCatching {
            val jarvis = AndroidPlatform.jarvis(context)
            val reminders = jarvis.agent.timedReminders.items.value
            val rid = thing.removePrefix("local-rem:").takeIf { thing.startsWith("local-rem:") }
            val own = rid?.let { id -> reminders.firstOrNull { it.id == id } }
            val itemId = own?.aboutId ?: thing.takeIf { rid == null }
            val entry = itemId?.let { id -> jarvis.memory.livingCatalogue().firstOrNull { it.id == id } }
            val deadline = itemId?.let { id -> jarvis.memory.currentWorkingSet()?.deadlines?.firstOrNull { it.id == id } }
            val title = entry?.title ?: deadline?.title ?: own?.text ?: return none
            val isProtected = ItemMoment.isProtected(
                ItemMoment.Item(
                    title = title,
                    isFirm = deadline?.hard == true || entry?.dueKind?.trim()?.lowercase() == "hard",
                    isBill = own?.billFollowUp == true || entry?.isBill == true,
                    isAppointment = entry != null && "Appointment" in entry.kinds,
                    textHint = own?.text.orEmpty(),
                ),
            )
            val nowMs = System.currentTimeMillis()
            TurnBook.About(
                thing = thing,
                title = title,
                todayIso = today,
                sensitive = LockScreenNotifications.isItemSensitive(context, itemId, title),
                isProtected = isProtected,
                willRing = reminders.any {
                    it.at > nowMs && it.status == com.kbhatiya999.jarvis.core.agent.TimedReminders.Status.PENDING &&
                        KeptWords.thingOfReminder(it.id, it.aboutId) == thing
                },
            )
        }.getOrDefault(none)
    }

    private fun changed() {
        if (Looper.myLooper() == Looper.getMainLooper()) revision++ else Handler(Looper.getMainLooper()).post { revision++ }
    }
}
