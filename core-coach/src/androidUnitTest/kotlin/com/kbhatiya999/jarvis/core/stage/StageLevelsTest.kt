package com.kbhatiya999.jarvis.core.stage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StageLevelsTest {
    private fun pcm(vararg s: Int): ByteArray = ByteArray(s.size * 2).also { b -> s.forEachIndexed { i, v -> b[2 * i] = (v and 0xFF).toByte(); b[2 * i + 1] = ((v shr 8) and 0xFF).toByte() } }

    @Test fun silenceIsZeroAndFullScaleIsOne() {
        assertEquals(0f, StageLevels.rms(pcm(0, 0, 0, 0)))
        assertEquals(0f, StageLevels.rms(ByteArray(0)))
        assertTrue(StageLevels.rms(pcm(-32768, 32767, -32768, 32767)) > 0.99f)
    }

    @Test fun halfScaleIsAboutHalf() {
        val r = StageLevels.rms(pcm(16384, -16384, 16384, -16384))
        assertTrue(r in 0.49f..0.51f, "was $r")
    }

    @Test fun smoothingRisesFastAndFallsSlowly() {
        val up = StageLevels.smooth(0f, 1f); val down = StageLevels.smooth(1f, 0f)
        assertTrue(up > 1f - down, "attack is faster than release: up=$up down=$down")
    }

    @Test fun feedingMovesTheLevelsAndSilenceResetsThem() {
        StageLevels.feedInput(pcm(20000, -20000, 20000, -20000))
        StageLevels.feedOutput(pcm(10000, -10000))
        assertTrue(StageLevels.input.value > 0f && StageLevels.output.value > 0f)
        StageLevels.silence()
        assertEquals(0f, StageLevels.input.value); assertEquals(0f, StageLevels.output.value)
    }
}
