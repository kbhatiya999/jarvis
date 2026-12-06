package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 27/1.1–1.3: a routine wake that finds active mode stopped is said out loud and recoverable, and a refused start never switches active mode off. */
class AsleepWakeTest {
    private val app = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private fun src(name: String) = app.resolve(name).readText()

    @Test fun jarvisTalkStartsAStoppedServiceWhenActiveModeIsOn() { // 27/1.2
        assertEquals(TalkOpen.TALK, AsleepWake.talkOpen(running = true, activeEnabled = true, micGranted = true))
        assertEquals(TalkOpen.TALK, AsleepWake.talkOpen(running = true, activeEnabled = false, micGranted = false))
        assertEquals(TalkOpen.START_THEN_TALK, AsleepWake.talkOpen(running = false, activeEnabled = true, micGranted = true))
        assertEquals(TalkOpen.OPEN_APP, AsleepWake.talkOpen(running = false, activeEnabled = false, micGranted = true))
        assertEquals(TalkOpen.OPEN_APP, AsleepWake.talkOpen(running = false, activeEnabled = true, micGranted = false))
    }

    @Test fun theAsleepNotificationSaysWhyAndWhatATapDoes() { // 27/1.1
        val (t1, x1) = AsleepWake.note(activeEnabled = true)
        assertEquals("Jarvis was asleep", t1)
        assertTrue("Tap to wake" in x1)
        val (t2, x2) = AsleepWake.note(activeEnabled = false)
        assertEquals("Jarvis is not listening", t2)
        assertTrue("Tap to open Jarvis" in x2)
        assertEquals(WakeOutcome.ACTIVE_OFF, RoutineWake.classify("com.google.android.apps.chromecast.app", "hey jarvis", running = false))
    }

    @Test fun theRoutineListenerPostsTheNotificationInsteadOfDroppingTheWake() { // 27/1.1
        val listener = src("RoutineListener.kt")
        assertTrue("ActiveModeService.notifyAsleep(this)" in listener)
        val service = src("ActiveModeService.kt")
        val notify = service.substringAfter("fun notifyAsleep(").substringBefore("private const val ASLEEP_CHANNEL")
        assertTrue("TalkActivity::class.java" in notify, "the tap opens Jarvis Talk, which may start the mic")
    }

    @Test fun jarvisTalkUsesTheRuleAndFallsBackWhenTheStartIsRefused() { // 27/1.2
        val talk = src("TalkActivity.kt")
        assertTrue("AsleepWake.talkOpen(" in talk)
        assertTrue("TalkOpen.START_THEN_TALK -> ActiveModeService.start(this)" in talk)
    }

    @Test fun aRefusedStartKeepsTheOwnersChoice() { // 27/1.3
        val service = src("ActiveModeService.kt")
        val create = service.substringAfter("override fun onCreate()").substringBefore("instance = this")
        assertFalse("activeEnabled = false" in create, "a failed start must not switch active mode off")
        assertTrue("noteStartFailed(this)" in create)
        val start = service.substringAfter("fun start(context: Context): Boolean").substringBefore("fun lastStartFailedAt")
        assertTrue("catch (e: Exception)" in start, "a refused startForegroundService is caught, not a crash")
    }

    @Test fun morningUnlockAndNotificationFallbackWorkWithoutActiveMode() { // 42/1.1
        val watcher = src("AppWatcher.kt")
        assertTrue("isKeyguardLocked" in watcher && "isInteractive" in watcher && "memory.onUnlocked()" in watcher,
            "AppWatcher checks unlocked interactive state and calls memory.onUnlocked()")
        val main = src("MainActivity.kt")
        assertTrue("memory.onAppOpened()" in main && "memory.onUnlocked()" in main,
            "MainActivity.onResume triggers morning check-in alongside onAppOpened()")
        assertTrue("EXTRA_TALK" in main && "talkNow()" in main, "MainActivity handles EXTRA_TALK into Live Voice")
        val proactive = src("AndroidProactive.kt")
        assertTrue("ActiveModeService.running && !screenOn" in proactive,
            "senses() ignores stale screenOffSince when ActiveModeService is off")
        assertTrue("TalkActivity::class.java" in proactive && "TalkActivity.EXTRA_CONTEXT" in proactive && "replyAction()" in proactive && "MainActivity.EXTRA_OPEN" in proactive,
            "offerTalk offers Talk into TalkActivity, inline Reply, and optional openScreen deep-link")
        assertTrue("AgentAndroid.onWakeAlarm(applicationContext, id)" in proactive,
            "WakeWorker runs wake alarms via AgentAndroid.onWakeAlarm so cold-start jobs are joined")
        val agentAndroid = src("AgentAndroid.kt")
        assertTrue("deferRearm" in agentAndroid && "fun onWakeAlarm(" in agentAndroid && "class AgentRearmReceiver" in agentAndroid,
            "AgentAndroid preserves the WakeWorker job on cold start and re-arms on boot/time changes")
        val service = src("ActiveModeService.kt")
        val destroy = service.substringAfter("override fun onDestroy()").substringBefore("super.onDestroy()")
        assertTrue("screenOffSince = null" in destroy, "stopping ActiveModeService clears screenOffSince")
    }
}
