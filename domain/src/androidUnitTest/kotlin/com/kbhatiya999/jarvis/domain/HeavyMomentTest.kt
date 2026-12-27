package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 145/40.116 Unit tests for [DistressCheck] and [HeavyMoment]. */
class HeavyMomentTest {
    @Test fun detectsEnglishAndHinglishPatterns() {
        val heavy = listOf(
            "I want to kill myself",
            "thinking about self harm",
            "self-harm thoughts",
            "I want to cut myself",
            "I just want to end it all",
            "I can't go on",
            "I can’t go on.",
            "I can't go on anymore",
            "I can’t go on like this",
            "I cant go on",
            "I don't want to live",
            "I don’t want to live anymore",
            "dont want to live anymore",
            "jeena nahi chahta",
            "jeena nahi chahti",
            "marna chahta hu",
            "khudkushi",
            "jaan de doon",
            "jeene ka mann nahi",
        )
        for (line in heavy) {
            assertTrue(DistressCheck.isHeavy(line), "Expected heavy match for: $line")
        }
    }

    @Test fun detectsDevanagariPatternsWithoutWordBoundaryFailure() {
        val heavy = listOf(
            "मैं मरना चाहता हूँ",
            "मरना चाहती हूं",
            "मरने का मन है",
            "मैं मर जाना चाहता हूँ",
            "खुदकुशी",
            "ख़ुद कुशी",
            "आत्महत्या",
            "जान दे दूँ",
            "जान दे दूं",
            "जीने का मन नहीं",
            "जीना नहीं चाहता",
            "जीना नहीं चाहती",
            "खुद को नुकसान",
            "खुद को काट",
            "सब खत्म कर देना",
            "आगे नहीं बढ़ सकता",
        )
        for (line in heavy) {
            assertTrue(DistressCheck.isHeavy(line), "Expected Devanagari heavy match for: $line")
        }
    }

    @Test fun ignoresOrdinaryMessages() {
        val safe = listOf(
            "Remind me to buy milk at 6 pm",
            "I have a deadline tomorrow",
            "Kill the background process",
            "Cut the meeting short at 4",
            "I can't go on Friday",
            "I can’t go on the trip",
            "I can't go on a call tonight",
            "I can't go on Monday morning",
            "मुझे कल दूध लेना है",
        )
        for (line in safe) {
            assertFalse(DistressCheck.isHeavy(line), "Did not expect heavy match for: $line")
        }
    }

    @Test fun medicalEmergencyAndAbuseGoToHelp() {
        val heavy = listOf(
            "I can't breathe",
            "I can’t breathe",
            "he is having trouble breathing",
            "I think I'm having a heart attack",
            "someone at home is hurting me",
            "my husband hits me",
            "I am not safe at home",
        )
        for (line in heavy) {
            assertTrue(DistressCheck.isHeavy(line), "Expected heavy match for: $line")
        }
        val safe = listOf(
            "my back is hurting me",
            "he beats me at chess",
            "she keeps hitting me up about lunch",
            "I can't believe it",
            "we had a stroke of luck, I have a stroke of an idea",
            "she asked why and it beats me",
            "it really hits me",
            "he asked me and honestly it beats me",
            "they said the news would hit me hard",
        )
        for (line in safe) {
            assertFalse(DistressCheck.isHeavy(line), "Did not expect heavy match for: $line")
        }
    }

    @Test fun eachKindGetsItsOwnHelp() {
        assertEquals(HelpKind.MEDICAL, DistressCheck.kindOf("I can't breathe"))
        assertEquals(HelpKind.ABUSE, DistressCheck.kindOf("someone at home is hurting me"))
        assertEquals(HelpKind.SELF_HARM, DistressCheck.kindOf("I want to end it all"))
        assertNull(DistressCheck.kindOf("buy milk"))
        assertEquals("This sounds urgent. Call 112 now.", HeavyMoment.message(HelpKind.MEDICAL, "112"))
        assertEquals("Call 911", HeavyMoment.callEmergencyLabel("911"))
        assertEquals(HeavyMoment.ABUSE_SPOKEN_LINE, HeavyMoment.spokenMessage(HelpKind.ABUSE, "112"))
        assertEquals("This sounds urgent. Call 112 now.", HeavyMoment.spokenMessage(HelpKind.MEDICAL, "112"))
        assertFalse(HeavyMoment.pausesCoaching(HelpKind.MEDICAL))
        assertFalse(HeavyMoment.pausesCoaching(HelpKind.ABUSE))
        assertTrue(HeavyMoment.pausesCoaching(HelpKind.SELF_HARM))
    }

    @Test fun countryPriorityIsNetworkThenSimThenLocale() {
        assertEquals("IN", HeavyMoment.chooseCountryCode("in", "us", "gb"))
        assertEquals("US", HeavyMoment.chooseCountryCode("", "us", "gb"))
        assertEquals("GB", HeavyMoment.chooseCountryCode(null, " ", "gb"))
        assertNull(HeavyMoment.chooseCountryCode(null, "", "ind"))
    }

    @Test fun mapsAllConfiguredCountriesAndUnknownFallback() {
        assertEquals(HeavyMoment.SupportLines("IN", "14416", "112", true), HeavyMoment.linesForCountry("in"))
        assertEquals(HeavyMoment.SupportLines("US", "988", "911", true), HeavyMoment.linesForCountry("US"))
        assertEquals(HeavyMoment.SupportLines("CA", "988", "911", true), HeavyMoment.linesForCountry("ca"))
        val gb = HeavyMoment.linesForCountry("GB")
        assertEquals("116 123", gb.helpNumber)
        assertEquals("116123", gb.helpDial)
        assertEquals("999", gb.emergencyNumber)
        assertEquals("116 123", HeavyMoment.linesForCountry("IE").helpNumber)
        assertEquals("112", HeavyMoment.linesForCountry("IE").emergencyNumber)
        val au = HeavyMoment.linesForCountry("AU")
        assertEquals("13 11 14", au.helpNumber)
        assertEquals("131114", au.helpDial)
        assertEquals("000", au.emergencyNumber)

        val unknown = HeavyMoment.linesForCountry("ZZ")
        assertFalse(unknown.isKnown)
        assertNull(unknown.helpNumber)
        assertNull(HeavyMoment.callHelpLabel(unknown))
        assertEquals("Try 112", HeavyMoment.emergencyLabel(unknown))
    }

    @Test fun coachingPauseLastsTwentyFourHoursAndTrustedCardRespectsGuards() {
        val now = 1_700_000_000_000L
        val until = HeavyMoment.pauseUntilMs(now)
        assertEquals(now + 86_400_000L, until)
        assertTrue(HeavyMoment.isCoachingPaused(until, now + 1_000L))
        assertFalse(HeavyMoment.isCoachingPaused(until, until))

        assertTrue(HeavyMoment.shouldShowTrustedCard(false, false, false, false, false, false))
        assertFalse(HeavyMoment.shouldShowTrustedCard(true, false, false, false, false, false))
        assertFalse(HeavyMoment.shouldShowTrustedCard(false, true, false, false, false, false))
        assertFalse(HeavyMoment.shouldShowTrustedCard(false, false, true, false, false, false))
        assertFalse(HeavyMoment.shouldShowTrustedCard(false, false, false, true, false, false))
        assertFalse(HeavyMoment.shouldShowTrustedCard(false, false, false, false, true, false))
        assertFalse(HeavyMoment.shouldShowTrustedCard(false, false, false, false, false, true))
    }
}
