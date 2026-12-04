package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Decision
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import kotlin.test.Test
import kotlin.test.assertTrue

/** 30/7.2 The gate reads a step's `fit`: a calls item is not spoken in a meeting or outside call hours. */
class SpeakFitTest {
    private val hour = 3_600_000L
    private val budget = SpeakPolicy.Budget()
    private fun decide(fit: String, urgency: Int, h: Int, meeting: Boolean): Decision {
        val now = h * hour
        val c = SpeakPolicy.Candidate("w", Origin.STEP, urgency, now, "call", action = "remind", fit = fit)
        return SpeakPolicy.decide(c, SpeakPolicy.State(0, h, meeting = meeting), Ledger.EMPTY, budget, now)
    }

    @Test fun aCallsItemWaitsInAMeetingAndAnEveningButAnythingSpeaks() {
        assertTrue(decide("calls", 2, 11, meeting = true) is Decision.Digest, "in a meeting")
        assertTrue(decide("calls", 2, 21, meeting = false) is Decision.Digest, "outside call hours")
        assertTrue(decide("calls", 2, 11, meeting = false) !is Decision.Digest, "in call hours, free")
        assertTrue(decide("", 2, 21, meeting = false) !is Decision.Digest, "no fit said: as before")
    }

    @Test fun anUrgentCallsItemGetsAQuietNotification() {
        assertTrue(decide("calls", 3, 11, meeting = true) is Decision.Notify)
    }
}
