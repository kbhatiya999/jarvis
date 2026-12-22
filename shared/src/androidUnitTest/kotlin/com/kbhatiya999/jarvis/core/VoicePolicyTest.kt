package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** 116/1.1 Unit tests for the pure [VoicePolicy] rules and the holes closed in D1a/D1b/D1c. */
class VoicePolicyTest {
    private fun ok(
        paymentMode: Boolean = false,
        hasApiKey: Boolean = true,
        quietUntilActive: Boolean = false,
        activeRunning: Boolean = true,
        aloudAtAll: Boolean = true,
        speakerOk: Boolean = true,
        speakWhenLocked: Boolean = false,
        speakOnCalls: Boolean = false,
        privateAloud: String = ActiveMode.PRIVATE_HEADPHONES,
        quietHoursNow: Boolean = false,
        cooldownOk: Boolean = true,
        chimesEnabled: Boolean = true,
        ringing: Boolean = false,
        inCall: Boolean = false,
        dnd: Boolean = false,
        silentRinger: Boolean = false,
        notOnRing: Boolean = false,
        mediaPlaying: Boolean = false,
        screenOn: Boolean = true,
        locked: Boolean = false,
        headphones: Boolean = false,
        dialerOpen: Boolean = false,
    ) = VoiceContext(
        paymentMode = paymentMode,
        hasApiKey = hasApiKey,
        quietUntilActive = quietUntilActive,
        activeRunning = activeRunning,
        aloudAtAll = aloudAtAll,
        speakerOk = speakerOk,
        speakWhenLocked = speakWhenLocked,
        speakOnCalls = speakOnCalls,
        privateAloud = privateAloud,
        quietHoursNow = quietHoursNow,
        cooldownOk = cooldownOk,
        chimesEnabled = chimesEnabled,
        ringing = ringing,
        inCall = inCall,
        dnd = dnd,
        silentRinger = silentRinger,
        notOnRing = notOnRing,
        mediaPlaying = mediaPlaying,
        screenOn = screenOn,
        locked = locked,
        headphones = headphones,
        dialerOpen = dialerOpen,
    )

    @Test fun paymentModeBlocksEverythingIncludingTapped() {
        val ctx = ok(paymentMode = true)
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.TAPPED), ctx))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.AGENT_REPLY), ctx))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.A11Y_HEADS_UP), ctx))
    }

    @Test fun tappedPlaysEvenUnderQuietNotificationsOnlyAndHeadphonesOnly() {
        val ctx = ok(quietUntilActive = true, aloudAtAll = false, speakerOk = false, headphones = false, dnd = true, silentRinger = true)
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.TAPPED), ctx))
    }

    @Test fun askFirstHoldsProactiveAndTimedReminders() {
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.PROACTIVE_TALK), ok()))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.TIMED_REMINDER), ok()))
    }

    @Test fun privateNeverBlocksEvenWithHeadphones() {
        assertFalse(VoicePolicy.privateVoiceOk(isPrivate = true, privateAloud = ActiveMode.PRIVATE_NEVER, headphones = true))
        assertTrue(VoicePolicy.privateVoiceOk(isPrivate = true, privateAloud = ActiveMode.PRIVATE_HEADPHONES, headphones = true))
        assertFalse(VoicePolicy.privateVoiceOk(isPrivate = true, privateAloud = ActiveMode.PRIVATE_HEADPHONES, headphones = false))
        assertTrue(VoicePolicy.privateVoiceOk(isPrivate = true, privateAloud = ActiveMode.PRIVATE_ALWAYS, headphones = false))
        assertTrue(VoicePolicy.privateVoiceOk(isPrivate = false, privateAloud = ActiveMode.PRIVATE_NEVER, headphones = false))
    }

    @Test fun appOpenedAndIncomingMessageRespectHeadphonesOnly() {
        val noPhones = ok(speakerOk = false, headphones = false)
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.APP_OPENED), noPhones))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.INCOMING_MESSAGE), noPhones))

        val withPhones = ok(speakerOk = false, headphones = true)
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.APP_OPENED), withPhones))
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.INCOMING_MESSAGE), withPhones))
    }

    @Test fun incomingMessageFollowsSpeakWhenLockedWhileAppOpenedBlocksLocked() {
        val lockedAllowed = ok(locked = true, speakWhenLocked = true)
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.APP_OPENED), lockedAllowed))
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.INCOMING_MESSAGE), lockedAllowed))

        val lockedBlocked = ok(locked = true, speakWhenLocked = false)
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.INCOMING_MESSAGE), lockedBlocked))
    }

    @Test fun a11yHeadsUpUsesConfiguredQuietHoursAndDnd() {
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.A11Y_HEADS_UP), ok()))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.A11Y_HEADS_UP), ok(quietHoursNow = true)))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.A11Y_HEADS_UP), ok(dnd = true)))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.A11Y_HEADS_UP), ok(locked = true)))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.A11Y_HEADS_UP), ok(screenOn = false)))
    }

    @Test fun cardSoundBlocksWhenNotOnRingOrMediaPlaying() {
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.CARD_SOUND), ok()))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.CARD_SOUND), ok(notOnRing = true)))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.CARD_SOUND), ok(mediaPlaying = true)))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.CARD_SOUND), ok(speakerOk = false, headphones = false)))
    }

    @Test fun chimeRespectsChimesEnabledAndQuietMode() {
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.CHIME), ok()))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.CHIME), ok(chimesEnabled = false)))
        assertIs<VoiceDecision.Silent>(VoicePolicy.decide(VoiceRequest(VoiceKind.CHIME), ok(quietUntilActive = true)))
    }

    @Test fun agentReplyChecksVoiceOkAndNotificationsOnly() {
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.AGENT_REPLY), ok()))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.AGENT_REPLY, voiceOk = false), ok()))
        assertIs<VoiceDecision.Notify>(VoicePolicy.decide(VoiceRequest(VoiceKind.AGENT_REPLY), ok(aloudAtAll = false)))
        assertIs<VoiceDecision.Allow>(VoicePolicy.decide(VoiceRequest(VoiceKind.AGENT_REPLY), ok(silentRinger = true)))
    }

    @Test fun senseCheckReportsActiveOffAndReason() {
        val off = VoicePolicy.decide(VoiceRequest(VoiceKind.SENSE_CHECK, needActive = true), ok(activeRunning = false))
        assertIs<VoiceDecision.Notify>(off)
        assertEquals("active mode is off", off.reason)

        val card = VoicePolicy.decide(VoiceRequest(VoiceKind.SENSE_CHECK, needActive = false), ok(activeRunning = false))
        assertIs<VoiceDecision.Allow>(card)
    }
}
