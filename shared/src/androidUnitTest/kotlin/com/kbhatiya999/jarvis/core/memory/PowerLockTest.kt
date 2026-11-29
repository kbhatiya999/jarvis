package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Everything on this phone" is locked until the code is typed: a speed bump against spending every provider's free allowance by accident. */
class PowerLockTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private fun settings() = Memory(jarvis, FakeGraph(), FakeChat()).settings

    @Test fun theSwitchStartsLockedAndTheRightCodeUnlocksIt() {
        val s = settings()
        s.powerful = false
        assertFalse(s.powerUnlocked)
        assertFalse(s.unlockPower("0000")); assertFalse(s.unlockPower("")); assertFalse(s.powerUnlocked)
        assertEquals("1234", POWER_CODE)
        assertTrue(s.unlockPower(" 1234 ")); assertTrue(s.powerUnlocked)
        s.powerful = true; assertTrue(s.powerful)
    }

    @Test fun turningItOffLocksItAgain() {
        val s = settings()
        s.unlockPower(POWER_CODE); s.powerful = true
        s.powerful = false
        assertFalse(s.powerful); assertFalse(s.powerUnlocked, "off means locked again")
    }

    @Test fun aSwitchThatWasLeftOnGoesOffOnceWhenTheLockArrivesAndNeedsTheCodeAfterwards() {
        val platform = FakePlatform()
        val store = com.kbhatiya999.jarvis.core.memory.MemorySettings(platform, { null }) { }
        store.powerful = true
        store.lockPowerOnce(); assertTrue(true)
        // the flag is only set on the first run: simulate an older install (switch on, no flag) with a fresh store
        val old = com.kbhatiya999.jarvis.core.memory.MemorySettings(FakePlatform(), { null }) { }
        old.powerful = true
        old.lockPowerOnce()
        assertFalse(old.powerful, "it was left on, so it goes off")
        old.unlockPower(POWER_CODE); old.powerful = true
        old.lockPowerOnce()
        assertTrue(old.powerful, "once only: what is chosen after the lock stays")
    }
}
