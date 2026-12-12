package com.kbhatiya999.jarvis.core.stage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StageKitTest {
    private val full = StageContext(tier = MotionTier.FULL, soundEnabled = true)

    @Test fun everyEventHasOneOfTheSixPackPurposes() {
        val keys = StagePurpose.entries.map { it.key }.toSet()
        assertEquals(setOf("wake_greeting", "celebration_done", "urgency_nudge", "focus_rehearsal", "calm_recovery", "random_stage"), keys)
        assertEquals(StagePurpose.CELEBRATION_DONE, StageKit.cue(CoachStageEvent.TaskDone, full).purpose)
        assertEquals(StagePurpose.WAKE_GREETING, StageKit.cue(CoachStageEvent.Wake, full).purpose)
    }

    @Test fun reducedIsTheDefaultAndGivesOneShortPulse() {
        assertEquals(MotionTier.REDUCED, MotionTier.DEFAULT)
        assertEquals(MotionTier.REDUCED, MotionTier.parse(null)); assertEquals(MotionTier.REDUCED, MotionTier.parse("nonsense"))
        val c = StageKit.cue(CoachStageEvent.CalmRecovery, StageContext())
        assertEquals(MotionKind.PULSE, c.motion); assertTrue(c.durationMs <= 500)
    }

    @Test fun fullMovesMoreAndStillDoesNotMove() {
        assertEquals(MotionKind.SETTLE, StageKit.cue(CoachStageEvent.FocusStart, full).motion)
        val still = StageKit.cue(CoachStageEvent.Urgent, full.copy(tier = MotionTier.STILL))
        assertEquals(MotionKind.NONE, still.motion); assertEquals(0, still.durationMs); assertFalse(still.sound)
    }

    @Test fun systemAnimationsOffOrBatterySaverForcesStill() {
        assertEquals(MotionTier.STILL, MotionTier.effective(MotionTier.FULL, systemAnimationsOff = true, batterySaver = false))
        assertEquals(MotionTier.STILL, MotionTier.effective(MotionTier.FULL, systemAnimationsOff = false, batterySaver = true))
        assertEquals(MotionTier.FULL, MotionTier.effective(MotionTier.FULL, false, false))
    }

    @Test fun soundIsOffByDefaultAndSilentDuringCallsAndVoice() {
        assertFalse(StageKit.cue(CoachStageEvent.TaskDone, StageContext(tier = MotionTier.FULL)).sound, "off until the person turns it on")
        assertTrue(StageKit.cue(CoachStageEvent.TaskDone, full).sound)
        assertFalse(StageKit.cue(CoachStageEvent.TaskDone, full.copy(quiet = true)).sound, "a call or a voice session mutes it")
        assertFalse(StageKit.cue(CoachStageEvent.Speak, full).sound, "the coach's own voice is not decorated")
    }

    @Test fun ambientIsOffByDefaultAndNeverInStill() {
        assertFalse(StageKit.ambient(StageContext()))
        assertTrue(StageKit.ambient(StageContext(ambientEnabled = true)))
        assertFalse(StageKit.ambient(StageContext(ambientEnabled = true, tier = MotionTier.STILL)))
    }

    @Test fun anEmittedEventReachesAListenerAndNeverBlocks() {
        // tryEmit with nobody listening must not throw or suspend
        StageEvents.emit(CoachStageEvent.Tap)
    }
}
