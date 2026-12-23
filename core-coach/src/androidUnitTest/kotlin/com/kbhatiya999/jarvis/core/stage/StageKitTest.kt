package com.kbhatiya999.jarvis.core.stage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StageKitTest {
    private val full = StageContext(tier = MotionTier.FULL, soundEnabled = true)

    @Test fun motionTierAndEffectiveSafety() {
        assertEquals(MotionTier.REDUCED, MotionTier.DEFAULT)
        assertEquals(MotionTier.REDUCED, MotionTier.parse("nonsense"))
        assertEquals(MotionTier.STILL, MotionTier.effective(MotionTier.FULL, systemAnimationsOff = true, batterySaver = false))
        assertEquals(MotionTier.REDUCED, MotionTier.effective(MotionTier.FULL, systemAnimationsOff = false, batterySaver = true))
        assertEquals(MotionTier.STILL, MotionTier.effective(MotionTier.STILL, systemAnimationsOff = false, batterySaver = true))
        val still = StageKit.cue(CoachStageEvent.Urgent, full.copy(tier = MotionTier.STILL))
        assertEquals(MotionKind.NONE, still.motion)
        assertEquals(0, still.durationMs)
        assertFalse(still.sound)
        assertFalse(StageKit.ambient(StageContext()))
        assertFalse(StageKit.ambient(StageContext(ambientEnabled = true, tier = MotionTier.STILL)))
    }

    @Test fun soundRespectsDefaultQuietAndCoachSpeech() {
        assertFalse(StageKit.cue(CoachStageEvent.TaskDone, StageContext(tier = MotionTier.FULL)).sound)
        assertTrue(StageKit.cue(CoachStageEvent.TaskDone, full).sound)
        assertFalse(StageKit.cue(CoachStageEvent.TaskDone, full.copy(quiet = true)).sound)
        assertFalse(StageKit.cue(CoachStageEvent.Speak, full).sound)
    }

    @Test fun pendingMomentIsTakenOnce() {
        StageEvents.takePending()
        StageEvents.emit(CoachStageEvent.Tap)
        assertNull(StageEvents.takePending())
        StageEvents.emit(CoachStageEvent.TaskDone)
        assertEquals(CoachStageEvent.TaskDone, StageEvents.takePending())
        assertNull(StageEvents.takePending())
    }
}
