package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 148/3.1 "Not today, this week" settles itself. 2026-12-28 is a Monday. */
class TurnBookTest {
    private val monday = "2026-12-28"
    private val soup = TurnBook.About("i1", "Make soothing tomato soup in instant pot today", monday)
    private val bill = TurnBook.About("i2", "Pay electricity bill", monday, isProtected = true)
    private var count = 0

    private fun read(words: String, about: TurnBook.About = soup, turns: List<Turn> = emptyList()): TurnBook.Read? {
        count++
        return TurnBook.read(words, about, turns, "turn:$count", count.toLong())
    }

    private fun turn(words: String, about: TurnBook.About = soup, turns: List<Turn> = emptyList()): Turn =
        (read(words, about, turns) as TurnBook.Read.New).turn

    private fun soupAt(date: String, hold: ItemMoment.Hold?) = ItemMoment.evaluate(
        ItemMoment.Item(title = soup.title, itemDateIso = monday, hold = hold),
        ItemMoment.Now(date, 12),
    )

    @Test fun theSoupSentenceHoldsItForTheWeek() {
        val t = turn("Oh, I couldn't make it today, the tomato soup, but all right, let's try to make it within this week.")
        assertEquals(Turn.Kind.WEEK, t.kind)
        assertEquals("Okay, soup stays for this week.", t.reply)
        assertEquals("2027-01-03", t.untilIso)
        assertNull(t.dayIso)
    }

    @Test fun heldIsNeverOverdueNeverPassedAndStaysFindable() {
        val hold = TurnBook.holds(listOf(turn("not today, let's try this week")))["i1"]
        for (date in listOf(monday, "2026-12-30", "2027-01-03")) {
            val dec = soupAt(date, hold)
            assertEquals(ItemMoment.State.QUIET, dec.state)
            assertTrue(dec.showOnTodoList)
            assertTrue(!dec.showOnCard && !dec.allowOverdueLabel && !dec.allowSpeechAndContext)
        }
    }

    @Test fun aHoldEndsAfterItsLastDay() {
        val after = soupAt("2027-01-05", ItemMoment.Hold("2027-01-03"))
        assertEquals(soupAt("2027-01-05", null), after)
    }

    @Test fun otherSubjectsNegationsAndMaybesChangeNothing() {
        val withReminder = soup.copy(reminderId = "r1")
        for (words in listOf(
            "I can't do it Thursday", "Sam can't come Thursday", "Maybe I'll see mum this week",
            "let's have Sam over this week", "work runs later this week", "I'm not going to try this week",
            "I'll try to call the bank this week",
        )) {
            assertNull(read(words), words)
            assertNull(read(words, withReminder), words)
        }
    }

    @Test fun aNewTimeForAReminderIsAskedNeverHeld() {
        val withReminder = soup.copy(reminderId = "r1")
        for (words in listOf("Thursday 6pm", "tomorrow please", "move it to Thursday", "Thursday")) {
            val t = turn(words, withReminder)
            assertEquals(Turn.Kind.MOVE, t.kind, words)
            assertEquals(Turn.State.ASKING, t.state, words)
        }
        assertEquals("thursday at 6 pm", turn("Thursday at 6 p.m.", withReminder).detail)
    }

    @Test fun anItemDatedLaterKeepsItsDate() {
        val t = turn("not today, this week", soup.copy(itemDateIso = "2027-02-01"))
        assertEquals(Turn.Kind.TOLD, t.kind)
        assertEquals("Soup keeps its date, so nothing has changed.", t.reply)
    }

    @Test fun aQuestionIsOnlyOpenThatDay() {
        val q = turn("not today")
        assertNull(read("yes", soup.copy(todayIso = "2026-12-29"), listOf(q)))
        assertNull(TurnBook.open(listOf(q), "2026-12-29"))
    }

    @Test fun noThursdayCorrectsItAndUndoGoesBack() {
        val week = turn("not today, this week")
        val day = turn("No, Thursday", turns = listOf(week))
        assertEquals("2026-12-31", day.dayIso)
        val hold = TurnBook.holds(listOf(week, day))["i1"]
        assertTrue(soupAt("2026-12-31", hold).showOnCard)
        assertTrue(!soupAt("2026-12-30", hold).showOnCard)
        assertNull(TurnBook.holds(listOf(week, day.copy(state = Turn.State.UNDONE)))["i1"]?.dayIso)
        assertTrue(TurnBook.holds(listOf(week.copy(state = Turn.State.UNDONE))).isEmpty())
    }

    @Test fun unsureAsksOnceThenTakesAYes() {
        val q = turn("not today")
        assertEquals(Turn.Kind.QUESTION, q.kind)
        assertEquals(Turn.Kind.WEEK, turn("yes", turns = listOf(q)).kind)
        assertNull(read("maybe later", turns = listOf(q)))
        assertEquals(false, (read("no", turns = listOf(q)) as TurnBook.Read.Answer).yes)
    }

    @Test fun aBillSomeoneMayHavePaidStaysOpenAndOffersWaitingFor() {
        val t = turn("Partner may have paid", bill)
        assertEquals(Turn.Kind.WAITING_FOR, t.kind)
        assertEquals(Turn.State.ASKING, t.state)
        assertEquals("your partner", t.detail)
        assertEquals(monday, t.sinceIso)
        assertTrue(TurnBook.holds(listOf(t)).isEmpty())
    }

    @Test fun wordsNeverTakeABillOffTheScreen() {
        assertEquals(Turn.Kind.TOLD, turn("not today, this week", bill).kind)
        val item = ItemMoment.Item(title = bill.title, itemDateIso = monday, hold = ItemMoment.Hold("2027-01-03"))
        assertTrue(ItemMoment.evaluate(item, ItemMoment.Now("2026-12-30", 12)).showOnCard)
    }

    @Test fun aNewTaskWaitsForYesAndDeleteWaitsForUnlock() {
        assertEquals(Turn.State.ASKING, turn("I need to buy tomatoes").state)
        assertEquals(Turn.Kind.TOLD, turn("delete it").kind)
        assertEquals(ChangeRule.Gate.UNLOCK, ChangeRule.gate(ChangeRule.Change.PAY))
    }

    @Test fun whatChangedReadsItBack() {
        val week = turn("this week")
        assertEquals("In the last day: soup stays for this week.", turn("What did you change?", turns = listOf(week)).reply)
    }

    @Test fun otherSentencesAreOnlyKept() {
        assertNull(read("the pot was lovely"))
        assertNull(read("I couldn't do the report this week"))
    }

    private fun done(thing: String = "i1", keeps: Boolean = false, at: Long = 100L) =
        TurnBook.done("turn:done", at, thing, "soup", monday, keeps)

    @Test fun doneStopsTheAsksForTodayOnly() {
        val hold = TurnBook.holds(listOf(done()))["i1"]
        val today = soupAt(monday, hold)
        assertEquals(ItemMoment.DONE_REASON, today.reason)
        assertTrue(!today.showOnCard && !today.showOnReminderCard && !today.allowSpeechAndContext && !today.allowOverdueLabel)
        assertEquals(soupAt("2026-12-29", null), soupAt("2026-12-29", hold))
    }

    @Test fun aDoneOnMoneyOrMedicineIsOnlyRecorded() {
        assertNull(TurnBook.holds(listOf(done(keeps = true)))["i1"])
    }

    @Test fun anUndoneDoneNoLongerCountsAndADoneShowsNoMessage() {
        assertNull(TurnBook.holds(listOf(done().copy(state = Turn.State.UNDONE)))["i1"])
        val asked = turn("not today")
        assertEquals(asked.id, TurnBook.open(listOf(asked, done()), monday)?.id)
    }

    @Test fun bringBackPutsAPutOffThingOnTodayAgain() {
        val week = turn("not today, let's try this week")
        val back = turn("bring back the soup", TurnBook.About(null, todayIso = "2026-12-30"), listOf(week))
        assertEquals(Turn.Kind.BACK, back.kind)
        assertEquals("i1", back.thing)
        val hold = TurnBook.holds(listOf(week, back))["i1"]
        assertTrue(soupAt("2026-12-30", hold).showOnCard)
    }

    @Test fun bringingBackWhatWasNeverPutOffIsLeftToBeCaptured() {
        assertNull(read("bring back milk"))
        assertNull(read("bring it back"))
        assertTrue(!TurnBook.isBookSentence("bring back milk", emptyList(), monday))
        val week = turn("not today, let's try this week")
        assertTrue(TurnBook.isBookSentence("bring back the soup", listOf(week), monday))
        assertTrue(!TurnBook.isBookSentence("bring back milk", listOf(week), monday))
    }

    @Test fun aDoneAlsoStopsAsksAboutAnItemDatedLater() {
        val dec = ItemMoment.evaluate(
            ItemMoment.Item(title = "Water the plants", itemDateIso = "2027-01-01", hold = TurnBook.holds(listOf(done()))["i1"]),
            ItemMoment.Now(monday, 12),
        )
        assertEquals(ItemMoment.DONE_REASON, dec.reason)
    }

    @Test fun goingToBedEndsTheDayOnlyInTheEvening() {
        val night = turn("I'm going to bed", soup.copy(hour = 22))
        assertEquals(Turn.Kind.BED, night.kind)
        assertEquals(monday, TurnBook.bedMark(listOf(night))?.dayIso)
        assertEquals(Turn.Kind.TOLD, turn("going to bed", soup.copy(hour = 14)).kind)
    }

    @Test fun goingToBedMakesNoBillOverdue() {
        val dec = ItemMoment.evaluate(
            ItemMoment.Item(title = "Pay electricity bill", itemDateIso = monday),
            ItemMoment.Now(monday, 22, bedEndedDayIso = monday),
        )
        assertTrue(dec.showOnCard && !dec.allowOverdueLabel)
    }
}
