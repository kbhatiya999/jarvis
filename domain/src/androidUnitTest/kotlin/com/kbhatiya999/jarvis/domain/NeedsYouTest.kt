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
}
