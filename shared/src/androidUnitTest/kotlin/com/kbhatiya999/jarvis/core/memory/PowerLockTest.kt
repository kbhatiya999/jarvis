package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PowerLockTest {
    @Test fun powerSwitchLocksByDefaultUnlocksWithCodeRelocksOffAndMigratesOldInstallOnce() {
        val s = MemorySettings(Jarvis.setUp(FakePlatform()).platform, { null }) { }
        assertFalse(s.powerUnlocked)
        assertFalse(s.powerful)
        assertFalse(s.unlockPower("0000"))
        assertFalse(s.powerUnlocked)
        assertTrue(s.unlockPower(" $POWER_CODE "))
        assertTrue(s.powerUnlocked)
        s.powerful = true
        assertTrue(s.powerful)
        s.powerful = false
        assertFalse(s.powerful)
        assertFalse(s.powerUnlocked)

        val old = MemorySettings(FakePlatform(), { null }) { }
        old.powerful = true
        old.lockPowerOnce()
        assertFalse(old.powerful, "left on before lock arrived: goes off once")
        old.unlockPower(POWER_CODE)
        old.powerful = true
        old.lockPowerOnce()
        assertTrue(old.powerful, "once only")
    }
}
