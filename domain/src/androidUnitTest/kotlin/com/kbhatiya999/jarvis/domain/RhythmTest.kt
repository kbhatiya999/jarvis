package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 148/5.1 */
class RhythmTest {
    private val monday = "2026-12-28"
    private val book = mutableListOf<Turn>()
    private var n = 0

    private fun say(words: String, thing: String? = null, today: String = monday, title: String = ""): TurnBook.Read? {
        n++
        val read = TurnBook.read(words, TurnBook.About(thing, title, today), book, "turn:$n", n * 1_000L)
        if (read is TurnBook.Read.New) book += read.turn
        if (read is TurnBook.Read.Answer) {
            val i = book.indexOfFirst { it.id == read.turn.id }
            book[i] = book[i].copy(state = if (read.yes) Turn.State.APPLIED else Turn.State.DECLINED)
        }
        return read
    }

    private fun reply(read: TurnBook.Read?) = (read as TurnBook.Read.New).turn.reply

    private fun gym(): Rhythm {
        say("Gym six days a week")
        say("yes")
        return Rhythms.all(book).single()
    }

    private fun card(today: String = monday, reminders: List<Rhythms.Reminder> = emptyList()) =
        Rhythms.card(Rhythms.all(book).single(), book, today, reminders)

    @Test
    fun readBackWithItsAreaBeforeSaving() {
        assertEquals("Gym, six days a week, under Health. Shall I save it?", reply(say("Gym six days a week")))
        assertTrue(Rhythms.all(book).isEmpty())
        say("yes")
        assertEquals("Health", Rhythms.all(book).single().area)
    }

    @Test
    fun undoOfTheFirstEntryRemovesIt() {
        gym()
        book[0] = book[0].copy(state = Turn.State.UNDONE)
        assertTrue(Rhythms.all(book).isEmpty())
    }

    @Test
    fun longerSentencesMakeNothing() {
        assertNull(say("I was thinking gym six days a week might be nice"))
        assertNull(say("not gym six days a week"))
        assertNull(say("pause the music"))
    }

    @Test
    fun dayOffThenPushIsAskedAndUnclearIsNotAYes() {
        val r = gym()
        assertEquals(Rhythms.Question.DAY_OFF, card().question)
        say("sunday", r.id)
        assertTrue(card().askHow)
        assertNull(card().question)
        say("not today", r.id)
        assertEquals(Rhythms.Question.PUSH, card().question)
        say("maybe", r.id)
        assertEquals(Rhythms.Question.PUSH, card().question)
        say("dunno", r.id)
        assertNull(card().question)
        assertNull(Rhythms.all(book).single().push)
    }

    @Test
    fun silenceIsAskedOnceMoreOnly() {
        val r = gym()
        say("sunday", r.id)
        say("i went", r.id, today = "2026-12-29")
        assertEquals(Rhythms.Question.PUSH, card("2026-12-29").question)
        assertNull(card("2026-12-30").question)
    }

    @Test
    fun asksFromTheFirstDayAndAnyDaysCount() {
        val r = gym()
        assertTrue(card().askHow)
        say("i went", r.id)
        assertEquals(1, card().done)
        assertFalse(card().askHow)
        say("I went to the gym yesterday", today = "2026-12-30")
        assertEquals(2, card("2026-12-30").done)
    }

    @Test
    fun anOldGymReminderAsksInsteadAndItsDoneCounts() {
        gym()
        val old = Rhythms.Reminder("local-rem:1", "Go to the gym", monday, open = true)
        assertTrue(card(reminders = listOf(old)).reminderAsks)
        assertFalse(card(reminders = listOf(old)).askHow)
        book += TurnBook.done("d", 99_000_000L, "local-rem:1", "\"Go to the gym\"", monday, keeps = false)
        assertEquals(1, card(reminders = listOf(old)).done)
        assertFalse(Rhythms.isSame("gym", "Buy gym shoes"))
    }

    @Test
    fun threeDaysNowAndPause() {
        gym()
        assertEquals("Okay, gym is three days a week now.", reply(say("Three days now")))
        assertEquals("Gym is paused.", reply(say("pause gym")))
        assertFalse(card().askHow)
        say("gym back on")
        assertTrue(card().askHow)
    }

    @Test
    fun aMidWeekStartCountsOnlyTheDaysLeft() {
        say("gym six days a week", today = "2027-01-01")
        say("yes", today = "2027-01-01")
        assertEquals(3, card("2027-01-01").target)
        assertEquals(6, card("2027-01-04").target)
    }

    @Test
    fun aLaterYesDoesNotSaveIt() {
        say("gym six days a week")
        n += 200
        assertNull(say("yes"))
        assertNull(say("yes", thing = "local-rem:9"))
        assertTrue(Rhythms.all(book).isEmpty())
    }

    @Test
    fun sameNameRemindersAreNotAskedAfterGoingButYesterdayChangesNothing() {
        gym()
        val old = Rhythms.Reminder("local-rem:1", "Gym", monday, open = true)
        say("i went to the gym yesterday")
        assertTrue(Rhythms.answered(book, listOf(old)).isEmpty())
        say("i went to the gym")
        assertEquals(monday, Rhythms.holds(book, listOf(old))["local-rem:1"]?.untilIso)
    }

    @Test
    fun aMovedOrAnsweredReminderHasAsked() {
        gym()
        val moved = Rhythms.Reminder("local-rem:1", "Gym", "2026-12-29", open = true, movedFromIso = monday)
        assertFalse(card(reminders = listOf(moved)).askHow)
        val answered = Rhythms.Reminder("local-rem:1", "Gym", monday, open = false)
        assertFalse(card(reminders = listOf(answered)).askHow)
    }

    @Test
    fun aLateDoneCountsOnItsOwnDay() {
        gym()
        book += TurnBook.done("d", 99_000_000L, "local-rem:1", "\"Gym\"", "2026-12-30", keeps = false, dayIso = monday)
        assertEquals(setOf(monday), Rhythms.daysThisWeek(Rhythms.all(book).single(), book, "2026-12-30"))
    }

    @Test
    fun otherWordsDoNotCountAsUnsure() {
        val r = gym()
        say("sunday", r.id)
        assertNull(say("remember my shoes", r.id))
        assertEquals(0, Rhythms.all(book).single().tries)
    }

    @Test
    fun theAndMyAreNotPartOfTheName() {
        say("my run three times a week")
        say("yes")
        assertEquals("run", Rhythms.all(book).single().name)
        assertEquals("Run is paused.", reply(say("pause the run")))
    }

    @Test
    fun makeItWithoutANameAsksFirst() {
        gym()
        assertEquals("Shall I make gym two days a week?", reply(say("make it two days")))
        assertEquals(6, Rhythms.all(book).single().perWeek)
        say("yes")
        assertEquals(2, Rhythms.all(book).single().perWeek)
    }

    @Test
    fun noOrCancelAtTheDayOffQuestion() {
        val r = gym()
        assertEquals("Okay, no day off.", reply(say("no", r.id)))
        book.removeAt(book.lastIndex)
        assertEquals("Okay, I'll skip that. Any days count.", reply(say("cancel", r.id)))
        assertEquals(Rhythms.VARIES, Rhythms.all(book).single().dayOff)
    }

    @Test
    fun aReminderTimedAfterTheAnswerIsNotHeld() {
        val r = gym()
        say("i went", r.id)
        val old = Rhythms.Reminder("local-rem:1", "Gym", monday, open = true)
        val answeredAt = Rhythms.answered(book, listOf(old))["local-rem:1"]?.doneAtMs
        assertEquals(book.last().atMs, answeredAt)
    }
}
