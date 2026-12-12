package com.kbhatiya999.jarvis.core.stage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StagePendingTest {
    @Test fun aMomentWorthShowingWaitsForTheStageAndIsTakenOnce() {
        StageEvents.takePending()
        StageEvents.emit(CoachStageEvent.Tap)
        assertNull(StageEvents.takePending())
        StageEvents.emit(CoachStageEvent.TaskDone)
        assertEquals(CoachStageEvent.TaskDone, StageEvents.takePending())
        assertNull(StageEvents.takePending())
    }
}
