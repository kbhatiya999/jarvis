package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals

/** 129/1.1 Table-driven core behaviour test for [NeedsYou.decide]. */
class NeedsYouTest {
    private val mic = NeedsYou.StepRef("MICROPHONE", "Microphone", "Needed to talk", "Turn on")
    private val notif = NeedsYou.StepRef("NOTIFICATIONS", "Notifications", "Needed for alerts", "Turn on")
    private val home = NeedsYou.StepRef("GOOGLE_HOME", "Google Home app", "Needed for wake", "Turn on")
    private val routine = NeedsYou.StepRef("HEY_GOOGLE_ROUTINE", "Wake routine", "Not seen working", "Set up")

    @Test fun decideCoversAllSignalsAndOrdersOneStepAtATime() {
        data class Case(val name: String, val signals: NeedsYou.Signals, val expectedKeys: List<String>)

        val cases = listOf(
            Case("all clear", NeedsYou.Signals(), emptyList()),
            Case(
                "only first permission shown",
                NeedsYou.Signals(permissionsOff = listOf(mic, notif)),
                listOf("MICROPHONE"),
            ),
            Case(
                "only first setup step shown",
                NeedsYou.Signals(setupUnfinished = listOf(home, routine)),
                listOf("GOOGLE_HOME"),
            ),
            Case(
                "model limit only",
                NeedsYou.Signals(modelLimitReached = true),
                listOf("model_limit"),
            ),
            Case(
                "question waiting only",
                NeedsYou.Signals(needsAskingCount = 1),
                listOf("question_waiting"),
            ),
            Case(
                "handover waiting only",
                NeedsYou.Signals(queueWaitingCount = 3),
                listOf("handover_waiting"),
            ),
            Case(
                "all five in priority order",
                NeedsYou.Signals(
                    permissionsOff = listOf(mic, notif),
                    setupUnfinished = listOf(home, routine),
                    queueWaitingCount = 2,
                    needsAskingCount = 2,
                    modelLimitReached = true,
                ),
                listOf("MICROPHONE", "model_limit", "question_waiting", "handover_waiting", "GOOGLE_HOME"),
            ),
        )

        for (c in cases) {
            assertEquals(c.expectedKeys, NeedsYou.decide(c.signals).map { it.key }, c.name)
        }
    }

    @Test fun w65OrdersAheadSaveUnconfirmedPassedThenExisting() {
        val ahead1 = NeedsYou.StepRef("ask:1", "No reminder is set for this", "dentist", "Remind me", canNotNow = true)
        val ahead2 = NeedsYou.StepRef("ask:2", "No reminder is set for this", "rent", "Pick time", canNotNow = true)
        val unconf = NeedsYou.StepRef("save_unconfirmed", "Can't tell", "I can't check.", "Open Gemini", canNotNow = true)
        val passed = NeedsYou.StepRef("ask_passed:3", "Still need it?", "milk", "New time", canNotNow = true)
        val cantAlert = NeedsYou.StepRef("cant_alert:4", "Can't alert you", "dentist · Notifications are off", "Fix", canNotNow = true)
        val mem = NeedsYou.StepRef("memory_signed_out", "Memory is signed out.", "Plans stay here.", "Sign in", "memory", canNotNow = true)

        val decided = NeedsYou.decide(
            NeedsYou.Signals(
                remindersAhead = listOf(ahead1, ahead2),
                saveUnconfirmed = unconf,
                remindersPassed = listOf(passed),
                cantAlert = listOf(cantAlert),
                permissionsOff = listOf(mic),
                memoryNotice = mem,
                setupUnfinished = listOf(home),
            ),
        )
        assertEquals(
            listOf("ask:1", "ask:2", "save_unconfirmed", "ask_passed:3", "cant_alert:4", "MICROPHONE", "memory_signed_out", "GOOGLE_HOME"),
            decided.map { it.key },
        )
        // W65 Agreed: "Not now" never hides a reminder past its time.
        assertEquals(false, decided.first { it.key == "ask_passed:3" }.canNotNow)
        // Blocker 4: future armError shows as CANT_ALERT with no Done/Drop secondary actions.
        val alertItem = decided.first { it.key == "cant_alert:4" }
        assertEquals(NeedsYou.Kind.CANT_ALERT, alertItem.kind)
        assertEquals(emptyList(), alertItem.secondaryActions)
    }

    @Test fun w72MoreLabelUsesPlainSingularAndPlural() {
        assertEquals("", NeedsYou.moreLabel(0))
        assertEquals("1 other thing needs you", NeedsYou.moreLabel(1))
        assertEquals("3 other things need you", NeedsYou.moreLabel(3))
    }
}
