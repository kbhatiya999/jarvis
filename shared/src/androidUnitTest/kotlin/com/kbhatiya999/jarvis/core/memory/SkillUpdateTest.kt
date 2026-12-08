package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 34/1.1 and 34/1.4: is a newer Gemini skill waiting, the words the Gemini tab says, and the text the reconnect button sends. */
class SkillUpdateTest {
    private fun hs(v: Int?) = Contract.Handshake(v, 3, emptySet(), null)

    @Test fun aMissingVersionOnAReadGraphIsNotInstalledAndCountsAsAnUpdateWaiting() {
        assertEquals(SkillUpdate.Status.NOT_INSTALLED, SkillUpdate.status(null, known = true, expected = 13))
        assertEquals(SkillUpdate.Status.NOT_INSTALLED, SkillUpdate.status(hs(null), known = true, expected = 13))
        assertTrue(SkillUpdate.updateWaiting(SkillUpdate.Status.NOT_INSTALLED))
    }

    @Test fun anOlderVersionIsAnUpdateWaitingAndTheSameOrNewerIsNot() {
        assertEquals(SkillUpdate.Status.UPDATE_WAITING, SkillUpdate.status(hs(12), known = true, expected = 13))
        assertEquals(SkillUpdate.Status.CURRENT, SkillUpdate.status(hs(13), known = true, expected = 13))
        assertEquals(SkillUpdate.Status.NEWER, SkillUpdate.status(hs(14), known = true, expected = 13))
        assertTrue(SkillUpdate.updateWaiting(SkillUpdate.Status.UPDATE_WAITING))
        assertFalse(SkillUpdate.updateWaiting(SkillUpdate.Status.CURRENT))
        assertFalse(SkillUpdate.updateWaiting(SkillUpdate.Status.NEWER))
    }

    @Test fun nothingIsSaidBeforeMemoryWasRead() {
        assertEquals(SkillUpdate.Status.UNKNOWN, SkillUpdate.status(null, known = false))
        assertEquals(SkillUpdate.Status.UNKNOWN, SkillUpdate.status(hs(1), known = false))
        assertFalse(SkillUpdate.updateWaiting(SkillUpdate.Status.UNKNOWN), "no badge on a guess")
    }

    @Test fun theDefaultExpectationIsTheVersionTheAppBundles() {
        val bundled = SkillText.SKILL_VERSION.toInt()
        assertEquals(SkillUpdate.Status.CURRENT, SkillUpdate.status(hs(bundled), known = true))
        assertEquals(SkillUpdate.Status.UPDATE_WAITING, SkillUpdate.status(hs(bundled - 1), known = true))
    }

    @Test fun theLineNamesBothVersionsOrSaysNotInstalled() {
        assertEquals("Gemini runs skill v8, this app has v13.", SkillUpdate.line(SkillUpdate.Status.UPDATE_WAITING, hs(8), 13))
        assertTrue("not installed" in SkillUpdate.line(SkillUpdate.Status.NOT_INSTALLED, null, 13))
        assertTrue("v13" in SkillUpdate.line(SkillUpdate.Status.NOT_INSTALLED, null, 13))
        assertTrue("same as this app" in SkillUpdate.line(SkillUpdate.Status.CURRENT, hs(13), 13))
    }

    @Test fun theStepsAreNumberedInOrderAndEndWithReconnecting() {
        for (first in listOf(true, false)) {
            val steps = SkillUpdate.steps(first)
            assertEquals(4, steps.size)
            assertTrue("Skills page" in steps.first())
            assertTrue("Reconnect Jarvis memory" in steps.last())
        }
        assertTrue("Create" in SkillUpdate.steps(true)[1] && "Edit manually" in SkillUpdate.steps(false)[1])
    }

    @Test fun theReconnectTextIsExactlyAtJarvisBrief() {
        assertEquals("@jarvis brief", SkillUpdate.RECONNECT_REQUEST)
        assertEquals("brief", HandOff.requestOf(SkillUpdate.RECONNECT_REQUEST), "remembered as a hand-off so memory is read when the person is back")
    }

    @Test fun unifiedDescribeAlignsSyncSettingsAndSkillScreens() {
        val unadded = SkillUpdate.describe(null, known = false, skillAdded = false, tested = false, expected = 20)
        assertTrue(unadded.warn && unadded.needsPaste && unadded.chipLabel == "To do")
        assertEquals("Add skill", unadded.pillLabel)

        val unaddedOlder = SkillUpdate.describe(hs(19), known = true, skillAdded = false, tested = false, expected = 20)
        assertEquals("Skill v19→20", unaddedOlder.pillLabel)

        val older = SkillUpdate.describe(hs(19), known = true, skillAdded = true, tested = true, expected = 20)
        assertTrue(older.warn && older.needsPaste && older.chipLabel == "Older")
        assertTrue("v19" in older.queueWarning!! && "v20" in older.queueWarning!!)
        assertEquals("Skill v19→20", older.pillLabel)

        val missing = SkillUpdate.describe(null, known = true, skillAdded = true, tested = false, expected = 20)
        assertTrue(missing.warn && missing.needsPaste && missing.chipLabel == "Check")
        assertTrue(missing.queueWarning != null && "v20" in missing.queueWarning!!)
        assertEquals("Skill v20", missing.pillLabel)

        val current = SkillUpdate.describe(hs(20), known = true, skillAdded = true, tested = true, expected = 20)
        assertFalse(current.warn || current.needsPaste)
        assertEquals("Current", current.chipLabel)
        assertEquals(null, current.queueWarning)
        assertEquals(null, current.pillLabel)

        val newer = SkillUpdate.describe(hs(21), known = true, skillAdded = true, tested = false, expected = 20)
        assertFalse(newer.warn || newer.needsPaste)
        assertEquals("Newer", newer.chipLabel)
        assertEquals(null, newer.pillLabel)

        val unknownAdded = SkillUpdate.describe(null, known = false, skillAdded = true, tested = false, expected = 20)
        assertFalse(unknownAdded.warn || unknownAdded.needsPaste)
        assertEquals(null, unknownAdded.pillLabel)
    }
}
