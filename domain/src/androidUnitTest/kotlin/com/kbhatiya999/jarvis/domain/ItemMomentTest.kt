package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 145/40.145 Unit tests for [ItemMoment] and [MorningScreen] greeting/night rules. */
class ItemMomentTest {
    private val soup = ItemMoment.Item(
        title = "Make soup today",
        itemDateIso = "2026-12-27",
        itemHour = 19,
        isFirm = false,
        isBill = false,
    )

    @Test fun aLongDishNameAt0045IsGoneToo() {
        for (title in listOf("Make soothing tomato soup in instant pot today", "Make tomato soup", "Tomato soup for dinner")) {
            val d = ItemMoment.evaluate(soup.copy(title = title), ItemMoment.Now(dateIso = "2026-12-28", hour = 0, minute = 45))
            assertEquals(ItemMoment.State.PASSED, d.state, title)
            assertFalse(d.allowSpeechAndContext, title)
        }
    }

    @Test fun soupAt0045ShowsAndSpeaksNothing() {
        val d = ItemMoment.evaluate(soup, ItemMoment.Now(dateIso = "2026-12-28", hour = 0, minute = 45))
        assertEquals(ItemMoment.State.PASSED, d.state)
        assertFalse(d.showOnCard)
        assertFalse(d.showOnTodoList)
        assertFalse(d.showOnReminderCard)
        assertFalse(d.countInGreeting)
        assertFalse(d.allowSpeechAndContext)
        assertFalse(d.allowOverdueLabel)

        // With the passed soup filtered out (as screens do), the screen greets late night honestly.
        val screen = MorningScreen.of(
            MorningScreen.Input(
                hour = 0,
                fix = null,
                questions = 0,
                timed = emptyList(),
                todos = listOfNotNull(
                    if (d.showOnCard) NextStep.Todo("s1", soup.title, d.allowOverdueLabel, d.isDueToday) else null,
                ),
                waitingLate = emptyList(),
                toSend = 0,
            ),
        )
        assertEquals("Late one. Nothing needs you now.", screen.say)
        assertEquals(NextStep.Kind.ADD, screen.card.kind)
    }

    @Test fun soupSameEveningIsLiveAndNextMorningIsPassed() {
        val evening = ItemMoment.evaluate(soup, ItemMoment.Now(dateIso = "2026-12-27", hour = 19, minute = 15))
        assertEquals(ItemMoment.State.LIVE, evening.state)
        assertTrue(evening.showOnCard)
        assertTrue(evening.showOnReminderCard)
        assertTrue(evening.isDueToday)
        assertFalse(evening.allowOverdueLabel)

        val morning = ItemMoment.evaluate(soup, ItemMoment.Now(dateIso = "2026-12-28", hour = 9, minute = 0))
        assertEquals(ItemMoment.State.PASSED, morning.state)
        assertFalse(morning.showOnCard)
        assertFalse(morning.allowSpeechAndContext)
    }

    @Test fun firmBillAndUnmarkedMoneyAndMedicineStillShow() {
        val firmBill = ItemMoment.Item(
            title = "Quarterly tax filing",
            itemDateIso = "2026-12-26",
            isFirm = true,
        )
        val atNight = ItemMoment.evaluate(firmBill, ItemMoment.Now(dateIso = "2026-12-28", hour = 0, minute = 45))
        assertEquals(ItemMoment.State.OWED, atNight.state)
        assertTrue(atNight.showOnCard)
        assertTrue(atNight.showOnReminderCard)
        assertTrue(atNight.countInGreeting)
        assertTrue(atNight.allowSpeechAndContext)
        assertTrue(atNight.allowOverdueLabel)

        val screen = MorningScreen.of(
            MorningScreen.Input(
                hour = 0,
                fix = null,
                questions = 0,
                timed = emptyList(),
                todos = listOf(NextStep.Todo("b1", firmBill.title, atNight.allowOverdueLabel, atNight.isDueToday, movable = false)),
                waitingLate = emptyList(),
                toSend = 0,
            ),
        )
        assertFalse(screen.say.contains("Nothing needs you now"))
        assertEquals(NextStep.Kind.TODO, screen.card.kind)
        assertEquals("Overdue", screen.card.why)

        val softBill = ItemMoment.Item(
            title = "Pay electricity bill",
            itemDateIso = "2026-12-26",
            isFirm = false,
            isBill = false,
        )
        val softBillDec = ItemMoment.evaluate(softBill, ItemMoment.Now(dateIso = "2026-12-28", hour = 9, minute = 0))
        assertEquals(ItemMoment.State.OWED, softBillDec.state)
        assertTrue(softBillDec.showOnCard)
        assertTrue(softBillDec.allowSpeechAndContext)

        val medicineWithDinner = ItemMoment.Item(
            title = "Take medicine after dinner",
            itemDateIso = "2026-12-27",
            itemHour = 20,
            isFirm = false,
        )
        val medNight = ItemMoment.evaluate(medicineWithDinner, ItemMoment.Now(dateIso = "2026-12-28", hour = 0, minute = 45))
        assertEquals(ItemMoment.State.LIVE, medNight.state)
        assertTrue(medNight.showOnCard)
        assertTrue(medNight.showOnReminderCard)
        assertTrue(medNight.allowSpeechAndContext)

        val medMorning = ItemMoment.evaluate(medicineWithDinner, ItemMoment.Now(dateIso = "2026-12-28", hour = 9, minute = 0))
        assertEquals(ItemMoment.State.OWED, medMorning.state)
        assertTrue(medMorning.showOnCard)
        assertTrue(medMorning.showOnReminderCard)
        assertTrue(medMorning.allowSpeechAndContext)
    }

    @Test fun threeAmBoundaryAndBedEndAndPendingAlarm() {
        val chosen = ItemMoment.Item(
            title = "Sort photos",
            itemDateIso = "2026-12-27",
            isFirm = false,
        )
        val before3 = ItemMoment.evaluate(chosen, ItemMoment.Now(dateIso = "2026-12-28", hour = 2, minute = 59))
        assertEquals(ItemMoment.State.LIVE, before3.state)
        assertTrue(before3.showOnCard)
        assertTrue(before3.isDueToday)
        assertFalse(before3.allowOverdueLabel)

        val at3 = ItemMoment.evaluate(chosen, ItemMoment.Now(dateIso = "2026-12-28", hour = 3, minute = 0))
        assertEquals(ItemMoment.State.QUIET, at3.state)
        assertFalse(at3.showOnCard)
        assertFalse(at3.showOnReminderCard)
        assertFalse(at3.countInGreeting)
        assertFalse(at3.allowSpeechAndContext)
        assertFalse(at3.allowOverdueLabel)
        assertTrue(at3.showOnTodoList)

        val afterBed = ItemMoment.evaluate(
            chosen,
            ItemMoment.Now(dateIso = "2026-12-27", hour = 23, minute = 30, bedEndedDayIso = "2026-12-27"),
        )
        assertEquals(ItemMoment.State.QUIET, afterBed.state)
        assertFalse(afterBed.showOnCard)
        assertTrue(afterBed.showOnTodoList)

        val lateAlarm = ItemMoment.Item(
            title = "Turn off oven",
            itemDateIso = "2026-12-28",
            itemHour = 1,
            isFuturePendingAlarm = true,
        )
        val alarmDec = ItemMoment.evaluate(
            lateAlarm,
            ItemMoment.Now(dateIso = "2026-12-28", hour = 0, minute = 45, bedEndedDayIso = "2026-12-27"),
        )
        assertEquals(ItemMoment.State.LIVE, alarmDec.state)
        assertTrue(alarmDec.allowSpeechAndContext)
    }

    @Test fun greetingNeverSaysMorningAtNightAndMomentGuardsHold() {
        assertEquals("Late one.", ItemMoment.greeting(0))
        assertEquals("Late one.", ItemMoment.greeting(2))
        assertEquals("Late night.", ItemMoment.greeting(3))
        assertEquals("Late night.", ItemMoment.greeting(4))
        assertEquals("Morning.", ItemMoment.greeting(5))
        assertEquals("Afternoon.", ItemMoment.greeting(12))
        assertEquals("Evening.", ItemMoment.greeting(17))

        val buySoup = ItemMoment.Item(title = "Buy soup ingredients", itemDateIso = "2026-12-27")
        val buyAt0045 = ItemMoment.evaluate(buySoup, ItemMoment.Now(dateIso = "2026-12-28", hour = 0, minute = 45))
        assertEquals(ItemMoment.State.LIVE, buyAt0045.state)
        val buyAt0900 = ItemMoment.evaluate(buySoup, ItemMoment.Now(dateIso = "2026-12-28", hour = 9, minute = 0))
        assertEquals(ItemMoment.State.QUIET, buyAt0900.state)
        assertTrue(buyAt0900.showOnTodoList)

        val recipe = ItemMoment.Item(title = "Soup recipe", itemDateIso = null)
        assertEquals(ItemMoment.State.LIVE, ItemMoment.evaluate(recipe, ItemMoment.Now(dateIso = "2026-12-28", hour = 9)).state)

        val gym = ItemMoment.Item(title = "Gym session", itemDateIso = "2026-12-27", itemHour = 18)
        assertEquals(ItemMoment.State.PASSED, ItemMoment.evaluate(gym, ItemMoment.Now(dateIso = "2026-12-28", hour = 9)).state)
    }

    @Test fun previousDayIsoHandlesMonthYearAndLeapBoundaries() {
        assertEquals("2026-12-31", ItemMoment.previousDayIso("2027-01-01"))
        assertEquals("2024-02-29", ItemMoment.previousDayIso("2024-03-01"))
        assertEquals("2026-02-28", ItemMoment.previousDayIso("2026-03-01"))
        assertEquals("2026-04-30", ItemMoment.previousDayIso("2026-05-01"))
    }

    @Test fun ironWithDinnerAndMedicineAndMoneyNeverDropped() {
        val nextDay = ItemMoment.Now(dateIso = "2026-12-28", hour = 9, minute = 0)
        val protectedTitles = listOf(
            "Iron with dinner",
            "Take vitamin after lunch",
            "Eye drops before breakfast",
            "Thyroxine",
            "Take tab after dinner",
            "Take calcium with meal",
            "Split dinner with friends",
            "Transfer rent",
            "Loan due",
            "Credit card",
            "Tax",
        )
        for (title in protectedTitles) {
            val dec = ItemMoment.evaluate(
                ItemMoment.Item(title = title, itemDateIso = "2026-12-27", itemHour = 20),
                nextDay,
            )
            assertEquals(ItemMoment.State.OWED, dec.state, "$title must stay OWED")
            assertTrue(dec.showOnCard, "$title must stay on card")
            assertTrue(dec.showOnReminderCard, "$title must stay on reminder card")
            assertTrue(dec.allowSpeechAndContext, "$title must stay allowed in context")
        }
    }

    @Test fun mealWordReminderWithoutCookMakeEatDoesNotExpireAtMealtime() {
        val packLunch = ItemMoment.Item(
            title = "Pack lunch for tomorrow",
            itemDateIso = "2026-12-27",
            itemHour = 21,
        )
        val at2100 = ItemMoment.evaluate(packLunch, ItemMoment.Now(dateIso = "2026-12-27", hour = 21, minute = 0))
        assertEquals(ItemMoment.State.LIVE, at2100.state)
        assertTrue(at2100.showOnCard)
        assertTrue(at2100.allowSpeechAndContext)

        val dayOldTyped = ItemMoment.Item(
            title = "Call Alex",
            itemDateIso = "2026-12-27",
            itemHour = 19,
            isTypedReminder = true,
        )
        val nextMorning = ItemMoment.evaluate(dayOldTyped, ItemMoment.Now(dateIso = "2026-12-28", hour = 9, minute = 0))
        assertEquals(ItemMoment.State.QUIET, nextMorning.state)
        assertTrue(nextMorning.showOnReminderCard)
        assertFalse(nextMorning.allowOverdueLabel)
        assertFalse(nextMorning.allowSpeechAndContext)
        assertFalse(nextMorning.showOnCard)
    }

    @Test fun breakfastAndLunchAllowDescribingWordsAndKeepSocialMeals() {
        val afterBreakfast = ItemMoment.Now(dateIso = "2026-12-28", hour = 11, minute = 0)
        val beforeBreakfast = ItemMoment.Now(dateIso = "2026-12-28", hour = 9, minute = 0)
        for (title in listOf("Make warm masala oats breakfast", "Prep quick protein breakfast", "Making light brunch")) {
            val item = ItemMoment.Item(title = title, itemDateIso = "2026-12-28", itemHour = 8)
            assertEquals(ItemMoment.State.LIVE, ItemMoment.evaluate(item, beforeBreakfast).state, title)
            assertEquals(ItemMoment.State.PASSED, ItemMoment.evaluate(item, afterBreakfast).state, title)
        }

        val afterLunch = ItemMoment.Now(dateIso = "2026-12-28", hour = 16, minute = 0)
        val beforeLunch = ItemMoment.Now(dateIso = "2026-12-28", hour = 13, minute = 0)
        for (title in listOf("Cook light veggie lunch today", "Make quick spicy lunch", "Make lunch with leftover dal")) {
            val item = ItemMoment.Item(title = title, itemDateIso = "2026-12-28", itemHour = 13)
            assertEquals(ItemMoment.State.LIVE, ItemMoment.evaluate(item, beforeLunch).state, title)
            assertEquals(ItemMoment.State.PASSED, ItemMoment.evaluate(item, afterLunch).state, title)
        }

        val nextMorning = ItemMoment.Now(dateIso = "2026-12-29", hour = 9, minute = 0)
        for (title in listOf(
            "Have lunch with Sam",
            "Have quick lunch with Sam",
            "Grab breakfast with Mom",
            "Eat dinner with friends",
            "Prep team lunch presentation",
            "Make farewell lunch booking",
            "Grab charger from lunch room",
            "Have the car serviced over lunch",
            "Serve eviction notice on lunch",
        )) {
            val item = ItemMoment.Item(title = title, itemDateIso = "2026-12-28", itemHour = 13)
            assertEquals(ItemMoment.State.LIVE, ItemMoment.evaluate(item, afterLunch).state, "$title must not expire as a meal")
            assertEquals(ItemMoment.State.QUIET, ItemMoment.evaluate(item, nextMorning).state, "$title must stay QUIET, not PASSED")
            assertTrue(ItemMoment.evaluate(item, nextMorning).showOnTodoList, "$title must stay on To do")
        }

        val soupInstantPot = ItemMoment.Item(
            title = "Make soothing tomato soup in instant pot today",
            itemDateIso = "2026-12-28",
            itemHour = 19,
        )
        assertEquals(ItemMoment.State.PASSED, ItemMoment.evaluate(soupInstantPot, nextMorning).state)
    }

    @Test fun cardLabelsNameDinnerAndBillActionsClearly() {
        val dinner = ItemMoment.cardLabels("Make soothing tomato soup in instant pot today")
        assertEquals("Made it", dinner.done)
        assertEquals("Another day", dinner.later)
        assertEquals("Not making it", dinner.drop)
        assertEquals("Not making it", dinner.dropLocal)
        assertEquals("Drop this for good?", dinner.dropPrompt)
        assertEquals("Yes, drop it", dinner.dropConfirm)
        assertTrue(dinner.isMeal)

        for (title in listOf("Pay electricity bill", "Pay school fee", "Recharge phone bill")) {
            val bill = ItemMoment.cardLabels(title)
            assertEquals("Paid", bill.done, title)
            assertEquals("Not now", bill.later, title)
            assertFalse(bill.isMeal, title)
        }

        val flaggedBill = ItemMoment.cardLabels("Power co", isBill = true)
        assertEquals("Paid", flaggedBill.done)

        for (title in listOf(
            "Renew passport",
            "File tax return",
            "Collect rent",
            "Cancel premium subscription",
            "Pay a visit to grandma",
            "Take medicine after dinner",
            "Iron with dinner",
            "Split dinner with friends",
            "Have lunch with Sam",
            "Prep team lunch presentation",
            "Call Alex",
        )) {
            val labels = ItemMoment.cardLabels(title)
            assertEquals("Done", labels.done, title)
            assertEquals("Not now", labels.later, title)
            assertEquals("Drop", labels.drop, title)
            assertFalse(labels.isMeal, title)
        }
    }
}
