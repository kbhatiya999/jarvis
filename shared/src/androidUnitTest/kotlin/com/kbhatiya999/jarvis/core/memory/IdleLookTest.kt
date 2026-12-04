package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** 30/3.4 A look around at a state that is the same as the last silent look finds nothing new: the fingerprint says whether it is. */
class IdleLookTest {
    private val t0 = 1_800_000_000_000L
    private fun ws(readAt: Long = t0, vararg i: Intention) = WorkingSetReader.fromRow(mapOf("ready" to JsonPrimitive(1)), readAt, "c", "UTC").copy(intentions = i.toList())
    private val cand = listOf(Candidate("w-hard", Origin.DEADLINE, 2, t0 + 86_400_000L, "Milestone"))
    private fun fp(w: com.kbhatiya999.jarvis.core.memory.local.WorkingSet? = ws(), c: List<Candidate> = cand, senses: String = "speaker", part: String = "afternoon", ledger: Ledger = Ledger.EMPTY) = IdleLook.fingerprint(w, c, senses, part, ledger, t0 - 3_600_000)

    @Test fun theSameStateHasTheSameFingerprintWhateverTheReadTime() {
        assertEquals(fp(), fp(ws(readAt = t0 + 10_000_000)), "reading the graph again is not a change")
        assertEquals(16, fp().length)
        assertTrue(IdleLook.unchanged(IdleLook.Seen(fp(), t0), fp()))
        assertTrue(!IdleLook.unchanged(null, fp()))
    }

    @Test fun anythingARealLookCouldActOnChangesIt() {
        val base = fp()
        assertNotEquals(base, fp(w = ws(i = arrayOf(Intention("w-new", "New step", t0)))), "a new planned step")
        assertNotEquals(base, fp(c = cand + Candidate("w-2", Origin.DEADLINE, 1, null, "Other")), "a new candidate")
        assertNotEquals(base, fp(c = listOf(cand[0].copy(urgency = 3))), "a candidate more urgent")
        assertNotEquals(base, fp(senses = IdleLook.sensesClass(canSpeak = false, headphones = false)), "the phone can no longer speak")
        assertNotEquals(base, fp(part = IdleLook.dayPart(19)), "the part of the day")
        val raised = Ledger.EMPTY.with(listOf(Ledger.row(cand[0], t0, t0, SpeakPolicy.Channel.VOICE, Reaction.PENDING)))
        assertNotEquals(base, fp(ledger = raised), "something was raised since")
    }

    @Test fun thePartsOfTheDayAndTheSensesAreCoarse() {
        assertEquals(listOf("night", "night", "morning", "morning", "afternoon", "afternoon", "evening", "evening", "night"), listOf(0, 4, 5, 11, 12, 16, 17, 21, 22).map(IdleLook::dayPart))
        assertEquals(listOf("silent", "headphones", "speaker"), listOf(IdleLook.sensesClass(false, true), IdleLook.sensesClass(true, true), IdleLook.sensesClass(true, false)))
    }

    @Test fun theHashIsStableAndShort() {
        assertEquals("af63dc4c8601ec8c", IdleLook.hash("a"), "FNV-1a 64 of \"a\", the same on every platform")
        assertEquals(IdleLook.hash("x"), IdleLook.hash("x")); assertNotEquals(IdleLook.hash("x"), IdleLook.hash("y"))
    }
}
