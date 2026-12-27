package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 148/8.2 */
class LookBackTest {
    private val today = "2027-01-04" // a Monday

    private fun old(
        title: String,
        date: String,
        state: ItemMoment.State = ItemMoment.State.QUIET,
        isProtected: Boolean = false,
        ringsAhead: Boolean = false,
    ) = LookBack.Old(title, title, date, state, isProtected, ringsAhead)

    @Test
    fun lastWeekNamesTheSoupAndNothingProtectedOrRinging() {
        val things = listOf(
            old("Make tomato soup", "2027-01-02", ItemMoment.State.PASSED),
            old("Pay rent", "2027-01-02", isProtected = true),
            old("Yoga", "2027-01-01", ringsAhead = true),
            old("Sort the shed", "2026-12-01"),
        )
        val passed = LookBack.passedLastWeek(things, emptyList(), emptyMap(), today)
        assertEquals("In the last seven days these went by: soup. I didn't hear either way.", LookBack.line(passed))
    }

    @Test
    fun theLineIsWrittenOnceAWeek() {
        val passed = listOf(old("Sort the shed", "2027-01-02"))
        val first = LookBack.looked("turn:1", 1L, today, passed, emptyList())!!
        assertNull(LookBack.looked("turn:2", 2L, "2027-01-06", passed, listOf(first)))
        assertEquals(first, LookBack.weekLine(listOf(first), today))
        assertNull(LookBack.weekLine(listOf(first), "2027-01-05"))
        // it has no message, so a later "yes" or "undo" cannot reach it
        assertNull(TurnBook.open(listOf(first), today))
    }

    @Test
    fun aLateWishIsOfferedOnOneDayOnly() {
        val things = listOf(old("Wish Sam happy birthday", "2027-01-02"), old("Buy a birthday present", "2027-01-02"))
        val pick = LookBack.lateBirthday(things, emptyList(), emptyMap(), today)!!
        assertEquals("Wish Sam happy birthday", pick.title)
        val offer = LookBack.lateOffer("turn:1", 1L, today, pick)
        assertEquals(pick, LookBack.lateBirthday(things, listOf(offer), emptyMap(), today))
        assertNull(LookBack.lateBirthday(things, listOf(offer), emptyMap(), "2027-01-05"))
        assertNull(TurnBook.open(listOf(offer), today))
    }

    @Test
    fun oldThingsComeAFewAtATimeAndGoOnlyOnAYes() {
        val things = (1..5).map { old("Old $it", "2026-12-0$it") }
        val offered = LookBack.toOffer(things, emptyList(), emptyMap(), today)
        assertEquals(listOf("Old 1", "Old 2", "Old 3"), offered.map { it.title })
        assertTrue(TurnBook.holds(emptyList()).isEmpty())
        val book = offered.mapIndexed { i, o -> LookBack.answer("turn:$i", i.toLong(), today, o, go = i == 0) }
        assertEquals(setOf("Old 1"), TurnBook.holds(book).keys)
        assertTrue(LookBack.toOffer(things, book, TurnBook.holds(book), today).isEmpty())
        assertEquals("Old 4", LookBack.toOffer(things, book, TurnBook.holds(book), "2027-01-11").first().title)
    }

    @Test
    fun letGoStaysListedAndANewDateCountsAgain() {
        val hold = ItemMoment.Hold("2027-01-04", letGoAtMs = 1_000L)
        fun at(date: String, now: String) = ItemMoment.evaluate(
            ItemMoment.Item(title = "Sort the shed", itemDateIso = date, hold = hold, isTypedReminder = true),
            ItemMoment.Now(now, 12),
        )
        val gone = at("2026-12-01", "2027-03-01")
        assertEquals(false, gone.showOnReminderCard)
        assertEquals(true, gone.showOnTodoList)
        assertEquals(ItemMoment.State.LIVE, at("2027-03-01", "2027-03-01").state)
    }

    @Test
    fun howOftenIsCountedFromTheBook() {
        val rhythm = Turn(
            "turn:1", 1L, "rhythm:1", Turn.Kind.RHYTHM, Turn.State.APPLIED, "",
            detail = "6|||0||false|2026-12-12|Health|gym",
        )
        val went = listOf("2026-12-14", "2026-12-15", "2027-01-02").mapIndexed { i, day ->
            Turn("turn:w$i", 2L + i, "rhythm:1", Turn.Kind.WENT, Turn.State.APPLIED, "", dayIso = day, onIso = day)
        }
        val read = TurnBook.read(
            "How often did I go in the last month?", TurnBook.About(null, todayIso = today), listOf(rhythm) + went, "turn:q", 99L,
        )
        assertEquals("Gym: 2 days noted last month. I started counting on 12 December.", (read as TurnBook.Read.New).turn.reply)
    }

    @Test
    fun letGoCoversOnlyWhatWasDueAtTheYes() {
        val hold = ItemMoment.Hold("2027-01-04", letGoAtMs = 1_000L)
        fun reason(date: String?, at: Long?) = ItemMoment.evaluate(
            ItemMoment.Item(title = "Sort the shed", itemDateIso = date, hold = hold, itemAtMs = at),
            ItemMoment.Now("2027-01-04", 12),
        ).reason
        assertEquals(ItemMoment.HELD_REASON, reason("2027-01-04", 900L))
        assertTrue(reason("2027-01-04", 2_000L) != ItemMoment.HELD_REASON)
        assertEquals("undated", reason(null, null))
    }

    @Test
    fun amountsAndAppointmentsAreProtected() {
        listOf("Give Sam ₹500", "Interview at the office", "Flight to Pune").forEach {
            assertTrue(ItemMoment.isProtected(ItemMoment.Item(title = it)), it)
        }
    }

    @Test
    fun anOfferIsMadeOnOneDayOnly() {
        val things = listOf(old("Sort the shed", "2026-12-01"))
        val book = listOf(LookBack.offered("turn:1", 1L, today, things.first()))
        assertEquals(things, LookBack.toOffer(things, book, emptyMap(), today))
        assertTrue(LookBack.toOffer(things, book, emptyMap(), "2027-01-20").isEmpty())
        assertNull(TurnBook.open(book, today))
    }

    @Test
    fun aThingWithALateWishOfferIsNeverOfferedToLetGo() {
        val wish = old("Wish Sam happy birthday", "2027-01-02")
        val book = listOf(LookBack.lateOffer("turn:1", 1L, today, wish))
        assertTrue(LookBack.toOffer(listOf(wish), book, emptyMap(), "2027-01-20").isEmpty())
    }

    @Test
    fun aPutOffSaidOnTheDayWasHeard() {
        val things = listOf(old("Sort the shed", "2027-01-02"))
        val said = Turn(
            "turn:1", 1L, "Sort the shed", Turn.Kind.WEEK, Turn.State.APPLIED, "", untilIso = "2027-01-03", onIso = "2027-01-02",
        )
        assertTrue(LookBack.passedLastWeek(things, listOf(said), TurnBook.holds(listOf(said)), today).isEmpty())
    }

    @Test
    fun letGoThingsAreListedAndAPrivateNameIsNotSaid() {
        val gone = LookBack.answer("turn:1", 1L, today, old("Call mum", "2026-12-01"), go = true)
        assertEquals(listOf("Call mum"), LookBack.letGoList(listOf(gone)).map { it.name })
        assertTrue(LookBack.letGoList(listOf(gone.copy(state = Turn.State.UNDONE))).isEmpty())
        assertEquals("In the last day: stopped bringing up that.", TurnBook.whatChanged(listOf(gone)))
    }
}
