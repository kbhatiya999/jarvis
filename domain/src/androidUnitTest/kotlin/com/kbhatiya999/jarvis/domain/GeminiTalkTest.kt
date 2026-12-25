package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W59 (145/40.108): Pure rules for GeminiTalk.judgeSave, verdictHeadline, and cantTellAction. */
class GeminiTalkTest {
    private fun baseInput(
        channel: GeminiTalk.Channel = GeminiTalk.Channel.WEB,
        checkAbility: GeminiTalk.CheckAbility = GeminiTalk.CheckAbility.CAN_CHECK,
        hasSavedMemoryConfig: Boolean = true,
        skillAdded: Boolean = true,
        words: String = "dentist appointment Friday 5pm",
        wordsKept: Boolean = true,
        baselineVersion: Long? = 10L,
        latestVersion: Long? = 10L,
        timedOut: Boolean = false,
        arrivedItems: List<GeminiTalk.ArrivedItem> = emptyList(),
        baselineCatalogueEmpty: Boolean = false,
    ) = GeminiTalk.CheckInput(
        active = true,
        channel = channel,
        baselineVersion = baselineVersion,
        latestVersion = latestVersion,
        checkAbility = checkAbility,
        timedOut = timedOut,
        words = words,
        wordsKept = wordsKept,
        hasSavedMemoryConfig = hasSavedMemoryConfig,
        skillAdded = skillAdded,
        arrivedItems = arrivedItems,
        baselineCatalogueEmpty = baselineCatalogueEmpty,
        startedAtMs = 1_000L,
        waitStartedAtMs = 1_000L,
        nowMs = 5_000L,
    )

    @Test fun signedOutAndNotSetUpReturnCantTellNeverNotSaved() {
        val signedOut = GeminiTalk.judgeSave(
            baseInput(checkAbility = GeminiTalk.CheckAbility.SIGNED_OUT, hasSavedMemoryConfig = true),
        )
        assertEquals(GeminiTalk.SaveStatus.CANNOT_CHECK, signedOut.status)
        assertEquals("Can't tell", signedOut.headline)
        assertTrue(signedOut.signedOutNotice)
        assertFalse(signedOut.detail.orEmpty().contains("did not save", ignoreCase = true))
        assertTrue(signedOut.detail.orEmpty().contains("Your words are saved on this phone."))

        val notSetUp = GeminiTalk.judgeSave(
            baseInput(checkAbility = GeminiTalk.CheckAbility.SIGNED_OUT, hasSavedMemoryConfig = false, wordsKept = false),
        )
        assertEquals(GeminiTalk.SaveStatus.CANNOT_CHECK, notSetUp.status)
        assertEquals("Can't tell", notSetUp.headline)
        assertFalse(notSetUp.detail.orEmpty().contains("did not save", ignoreCase = true))
        assertFalse(notSetUp.detail.orEmpty().contains("Your words"))
    }

    @Test fun skillNotAddedOfflineAndTimeoutReturnCantTell() {
        val noSkill = GeminiTalk.judgeSave(baseInput(skillAdded = false))
        assertEquals(GeminiTalk.SaveStatus.CANNOT_CHECK, noSkill.status)
        assertEquals("Can't tell", noSkill.headline)

        val offline = GeminiTalk.judgeSave(baseInput(checkAbility = GeminiTalk.CheckAbility.OFFLINE))
        assertEquals(GeminiTalk.SaveStatus.CANNOT_CHECK, offline.status)
        assertEquals("Can't tell", offline.headline)

        val timedOut = GeminiTalk.judgeSave(baseInput(timedOut = true, baselineVersion = 10L))
        assertEquals(GeminiTalk.SaveStatus.CANNOT_CHECK, timedOut.status)
        assertEquals("Can't tell", timedOut.headline)
        assertTrue(timedOut.detail.orEmpty().contains("Nothing new arrived yet."))
    }

    @Test fun appChannelIsOnlyKnownNotSavedCase() {
        val app = GeminiTalk.judgeSave(baseInput(channel = GeminiTalk.Channel.APP))
        assertEquals(GeminiTalk.SaveStatus.NOT_SAVED, app.status)
        assertEquals("Not saved", app.headline)
        assertEquals(GeminiTalk.Channel.WEB, app.offerOtherChannel)
    }

    @Test fun unrelatedMemoryChangesNeverCountAsSaved() {
        val blankWords = GeminiTalk.judgeSave(
            baseInput(words = "", wordsKept = false, latestVersion = 11L),
        )
        assertEquals(GeminiTalk.SaveStatus.CANNOT_CHECK, blankWords.status)
        assertEquals("Can't tell", blankWords.headline)

        val emptyBase = GeminiTalk.judgeSave(
            baseInput(latestVersion = 11L, baselineCatalogueEmpty = true),
        )
        assertEquals(GeminiTalk.SaveStatus.CANNOT_CHECK, emptyBase.status)
        assertEquals("Can't tell", emptyBase.headline)

        val mismatched = GeminiTalk.judgeSave(
            baseInput(
                latestVersion = 11L,
                arrivedItems = listOf(
                    GeminiTalk.ArrivedItem("1", "Buy groceries", "to-do", "To do"),
                ),
            ),
        )
        assertEquals(GeminiTalk.SaveStatus.CANNOT_CHECK, mismatched.status)
        assertEquals("Can't tell", mismatched.headline)

        val emptyArrived = GeminiTalk.judgeSave(
            baseInput(latestVersion = 11L, arrivedItems = emptyList()),
        )
        assertEquals(GeminiTalk.SaveStatus.CANNOT_CHECK, emptyArrived.status)
        assertEquals("Can't tell", emptyArrived.headline)
    }

    @Test fun strongMatchReturnsSaved() {
        val saved = GeminiTalk.judgeSave(
            baseInput(
                latestVersion = 11L,
                arrivedItems = listOf(
                    GeminiTalk.ArrivedItem("1", "Dentist appointment", "appointment", "Coming up", dateLabel = "Fri 26 Dec, 5:00 PM"),
                ),
            ),
        )
        assertEquals(GeminiTalk.SaveStatus.SAVED, saved.status)
        assertEquals("Saved", saved.headline)
        assertTrue(saved.detail.orEmpty().startsWith("Found: Dentist appointment"))
    }

    @Test fun cantTellActionFollowsPriorityRule() {
        assertNull(GeminiTalk.cantTellAction(GeminiTalk.SaveStatus.SAVED, canReadMemory = true, reminderAsked = true))
        assertEquals(
            GeminiTalk.CantTellAction.CHECK_NOW,
            GeminiTalk.cantTellAction(GeminiTalk.SaveStatus.CANNOT_CHECK, canReadMemory = true, reminderAsked = true),
        )
        assertEquals(
            GeminiTalk.CantTellAction.REMIND_ANYWAY,
            GeminiTalk.cantTellAction(GeminiTalk.SaveStatus.CANNOT_CHECK, canReadMemory = false, reminderAsked = true),
        )
        assertEquals(
            GeminiTalk.CantTellAction.OPEN_GEMINI,
            GeminiTalk.cantTellAction(GeminiTalk.SaveStatus.CANNOT_CHECK, canReadMemory = false, reminderAsked = false),
        )
    }

    @Test fun freeWordsDetectsReminderAsks() {
        assertTrue(FreeWords.asksForReminder("remind me about the dentist Friday 5pm"))
        assertTrue(FreeWords.asksForReminder("I need a reminder for the rent"))
        assertTrue(FreeWords.asksForReminder("dentist Friday 5pm, remind me"))
        assertFalse(FreeWords.asksForReminder("dentist Friday 5pm"))
        assertFalse(FreeWords.asksForReminder(""))
    }

    @Test fun coachItemAnsweredAtMsRoundTrips() {
        val item = GeminiTalk.CoachItem(
            id = "c1",
            title = "Dentist",
            dueMs = 100_000L,
            answer = "no_remind",
            createdMs = 50_000L,
            answeredAtMs = 75_000L,
        )
        val decoded = GeminiTalk.decodeCoachItems(GeminiTalk.encodeCoachItems(listOf(item))).single()
        assertEquals(75_000L, decoded.answeredAtMs)
        assertEquals("no_remind", decoded.answer)
    }
}
