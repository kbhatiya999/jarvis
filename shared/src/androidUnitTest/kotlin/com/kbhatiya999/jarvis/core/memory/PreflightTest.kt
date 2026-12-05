package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreflightTest {
    private fun base() = Preflight.Snapshot(
        micGranted = true,
        notificationsEnabled = true,
        batteryUnrestricted = true,
        appWatcherEnabled = true,
        geminiHelperEnabled = true,
        assistantDefault = true,
        wakeModelReady = true,
        activeRunning = true,
        proactiveEnabled = true,
        handOffInBrowser = false,
        geminiAppInstalled = true,
        fillMode = "send",
        speakForMe = false,
        hasGoogleEmail = true,
        connectorAdded = true,
        skillAdded = true,
    )

    @Test fun hyperHardGatesMissingSpeechModelMicAndNotifications() {
        val blocked = base().copy(micGranted = false, notificationsEnabled = false, wakeModelReady = false, batteryUnrestricted = false)
        val hard = Preflight.hardMissing(Preflight.Target.HYPER_MODE, blocked).map { it.fix }
        assertEquals(listOf(Preflight.Fix.MIC, Preflight.Fix.NOTIFICATIONS, Preflight.Fix.SPEECH_MODEL), hard)
        val soft = Preflight.softMissing(Preflight.Target.HYPER_MODE, blocked).map { it.fix }
        assertEquals(listOf(Preflight.Fix.BATTERY), soft)
    }

    @Test fun wakeAlwaysHardGatesActiveModeAndModel() {
        val blocked = base().copy(wakeModelReady = false, activeRunning = false)
        val hard = Preflight.hardMissing(Preflight.Target.WAKE_ALWAYS, blocked).map { it.fix }
        assertEquals(listOf(Preflight.Fix.SPEECH_MODEL, Preflight.Fix.ACTIVE_MODE), hard)
        assertEquals(emptyList(), Preflight.evaluate(Preflight.Target.WAKE_ALWAYS, base()))
    }

    @Test fun automationRequiresGeminiHelperAndAppOnlyFlagsRequireApp() {
        val off = base().copy(geminiHelperEnabled = false, handOffInBrowser = true, geminiAppInstalled = false, fillMode = "off", hasGoogleEmail = false)
        assertEquals(listOf(Preflight.Fix.GEMINI_HELPER), Preflight.hardMissing(Preflight.Target.GEMINI_FILL, off).map { it.fix })
        assertEquals(
            listOf(Preflight.Fix.GEMINI_HELPER, Preflight.Fix.ENABLE_TYPING),
            Preflight.hardMissing(Preflight.Target.GEMINI_READ_REPLY, off).map { it.fix },
        )
        assertEquals(
            listOf(
                Preflight.Fix.GEMINI_HELPER,
                Preflight.Fix.USE_GEMINI_APP,
                Preflight.Fix.GEMINI_APP_INSTALL,
                Preflight.Fix.GOOGLE_EMAIL,
                Preflight.Fix.ENABLE_TYPING,
            ),
            Preflight.hardMissing(Preflight.Target.GEMINI_SWITCH_ACCOUNT, off).map { it.fix },
        )
        assertEquals(
            listOf(Preflight.Fix.GEMINI_HELPER, Preflight.Fix.USE_GEMINI_APP, Preflight.Fix.GEMINI_APP_INSTALL),
            Preflight.hardMissing(Preflight.Target.GEMINI_SPEAK_FOR_ME, off).map { it.fix },
        )
        assertEquals(
            listOf(
                Preflight.Fix.GEMINI_HELPER,
                Preflight.Fix.USE_GEMINI_APP,
                Preflight.Fix.GEMINI_APP_INSTALL,
                Preflight.Fix.ENABLE_SEND_OR_SPEAK,
            ),
            Preflight.hardMissing(Preflight.Target.GEMINI_SEND_UNREADABLE, off).map { it.fix },
        )
    }

    @Test fun readReplyHardBlocksWhenSpeakForMeIsOnInAppMode() {
        val live = base().copy(handOffInBrowser = false, speakForMe = true)
        assertTrue(Preflight.Fix.DISABLE_SPEAK_FOR_ME in Preflight.hardMissing(Preflight.Target.GEMINI_READ_REPLY, live).map { it.fix })
        val web = base().copy(handOffInBrowser = true, speakForMe = true)
        assertEquals(emptyList(), Preflight.evaluate(Preflight.Target.GEMINI_READ_REPLY, web))
    }

    @Test fun softWarningsSurfaceConnectorSkillAndBatteryWithoutBlocking() {
        val partial = base().copy(batteryUnrestricted = false, connectorAdded = false, skillAdded = false, appWatcherEnabled = false, assistantDefault = false)
        assertEquals(emptyList(), Preflight.hardMissing(Preflight.Target.ACTIVE_MODE, partial))
        assertEquals(listOf(Preflight.Fix.BATTERY, Preflight.Fix.APP_WATCHER), Preflight.softMissing(Preflight.Target.ACTIVE_MODE, partial).map { it.fix })
        assertEquals(emptyList(), Preflight.hardMissing(Preflight.Target.GEMINI_FILL, partial))
        assertEquals(listOf(Preflight.Fix.GEMINI_CONNECTOR, Preflight.Fix.GEMINI_SKILL), Preflight.softMissing(Preflight.Target.GEMINI_FILL, partial).map { it.fix })
    }
}
