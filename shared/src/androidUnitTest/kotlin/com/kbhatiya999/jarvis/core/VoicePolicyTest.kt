package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Core pure VoicePolicy rules (table-driven). */
class VoicePolicyTest {
    private fun ok(
        paymentMode: Boolean = false,
        quietUntilActive: Boolean = false,
        activeRunning: Boolean = true,
        aloudAtAll: Boolean = true,
        speakerOk: Boolean = true,
        speakWhenLocked: Boolean = false,
        quietHoursNow: Boolean = false,
        chimesEnabled: Boolean = true,
        dnd: Boolean = false,
        silentRinger: Boolean = false,
        notOnRing: Boolean = false,
        mediaPlaying: Boolean = false,
        screenOn: Boolean = true,
        locked: Boolean = false,
        headphones: Boolean = false,
    ) = VoiceContext(
        paymentMode = paymentMode, hasApiKey = true, quietUntilActive = quietUntilActive,
        activeRunning = activeRunning, aloudAtAll = aloudAtAll, speakerOk = speakerOk,
        speakWhenLocked = speakWhenLocked, speakOnCalls = false, privateAloud = ActiveMode.PRIVATE_HEADPHONES,
        quietHoursNow = quietHoursNow, cooldownOk = true, chimesEnabled = chimesEnabled,
        ringing = false, inCall = false, dnd = dnd, silentRinger = silentRinger,
        notOnRing = notOnRing, mediaPlaying = mediaPlaying, screenOn = screenOn,
        locked = locked, headphones = headphones, dialerOpen = false,
    )

    @Test fun paymentModeBlocksEverythingAndTappedOverridesQuiet() {
        val pay = ok(paymentMode = true)
        for (kind in listOf(VoiceKind.TAPPED, VoiceKind.AGENT_REPLY, VoiceKind.A11Y_HEADS_UP)) {
            assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(kind), pay), kind.name)
        }
        val quiet = ok(quietUntilActive = true, aloudAtAll = false, speakerOk = false, headphones = false, dnd = true, silentRinger = true)
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.TAPPED), quiet))
    }

    @Test fun privateVoiceOkTable() {
        val cases = listOf(
            Triple(true, ActiveMode.PRIVATE_NEVER, true) to false,
            Triple(true, ActiveMode.PRIVATE_HEADPHONES, true) to true,
            Triple(true, ActiveMode.PRIVATE_HEADPHONES, false) to false,
            // T14 (145/5.1, BEHAVIOR_SPEC §3, ADR-028 #10): private items are never spoken aloud without headphones.
            Triple(true, ActiveMode.PRIVATE_ALWAYS, false) to false,
            Triple(true, ActiveMode.PRIVATE_ALWAYS, true) to true,
            Triple(false, ActiveMode.PRIVATE_NEVER, false) to true,
        )
        for ((input, expected) in cases) {
            assertEquals(expected, VoicePolicy.privateVoiceOk(input.first, input.second, input.third), input.toString())
        }
    }

    @Test fun askFirstHeadphonesAndLockScreenRoutingTable() {
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.PROACTIVE_TALK), ok()))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.TIMED_REMINDER), ok()))

        val noPhones = ok(speakerOk = false, headphones = false)
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.APP_OPENED), noPhones))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.INCOMING_MESSAGE), noPhones))

        val withPhones = ok(speakerOk = false, headphones = true)
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.APP_OPENED), withPhones))
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.INCOMING_MESSAGE), withPhones))

        val lockedAllowed = ok(locked = true, speakWhenLocked = true)
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.APP_OPENED), lockedAllowed))
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.INCOMING_MESSAGE), lockedAllowed))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.INCOMING_MESSAGE), ok(locked = true, speakWhenLocked = false)))
    }

    @Test fun a11yHeadsUpCardSoundAndChimeRules() {
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.A11Y_HEADS_UP), ok()))
        for (blocked in listOf(ok(quietHoursNow = true), ok(dnd = true), ok(locked = true), ok(screenOn = false))) {
            assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.A11Y_HEADS_UP), blocked))
        }
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.CARD_SOUND), ok()))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.CARD_SOUND), ok(notOnRing = true)))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.CARD_SOUND), ok(mediaPlaying = true)))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.CARD_SOUND), ok(speakerOk = false, headphones = false)))
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.CHIME), ok()))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.CHIME), ok(chimesEnabled = false)))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.CHIME), ok(quietUntilActive = true)))
    }

    @Test fun agentReplyAndSenseCheckRules() {
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.AGENT_REPLY), ok(silentRinger = true)))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.AGENT_REPLY, voiceOk = false), ok()))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.AGENT_REPLY), ok(aloudAtAll = false)))
        val off = VoicePolicy.decide(VoiceRequest(VoiceKind.SENSE_CHECK, needActive = true), ok(activeRunning = false))
        assertIs<VoiceDecision.Notify>(off)
        assertEquals("active mode is off", off.reason)
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.SENSE_CHECK, needActive = false), ok(activeRunning = false)))
    }
}
