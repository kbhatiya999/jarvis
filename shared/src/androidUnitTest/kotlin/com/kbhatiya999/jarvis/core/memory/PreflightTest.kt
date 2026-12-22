package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals

class PreflightTest {
    private fun base() = Preflight.Snapshot(
        micGranted = true,
        notificationsEnabled = true,
        batteryUnrestricted = true,
        accessibilityEnabled = true,
        wakeModelReady = true,
        activeRunning = true,
        proactiveEnabled = true,
        geminiAppInstalled = true,
        hasGoogleEmail = true,
        connectorAdded = true,
        skillAdded = true,
    )

    @Test fun hardGatesAndSoftWarningsTable() {
        data class Case(val target: Preflight.Target, val snap: Preflight.Snapshot, val hard: List<Preflight.Fix>, val soft: List<Preflight.Fix>)
        val cases = listOf(
            Case(
                Preflight.Target.HYPER_MODE,
                base().copy(micGranted = false, notificationsEnabled = false, wakeModelReady = false, batteryUnrestricted = false),
                listOf(Preflight.Fix.MIC, Preflight.Fix.NOTIFICATIONS, Preflight.Fix.SPEECH_MODEL),
                listOf(Preflight.Fix.BATTERY),
            ),
            Case(
                Preflight.Target.WAKE_ALWAYS,
                base().copy(wakeModelReady = false, activeRunning = false),
                listOf(Preflight.Fix.SPEECH_MODEL, Preflight.Fix.ACTIVE_MODE),
                emptyList(),
            ),
            Case(Preflight.Target.WAKE_ALWAYS, base(), emptyList(), emptyList()),
            Case(
                Preflight.Target.GEMINI_FILL,
                base().copy(accessibilityEnabled = false, geminiAppInstalled = false, hasGoogleEmail = false),
                listOf(Preflight.Fix.ACCESSIBILITY),
                listOf(Preflight.Fix.GOOGLE_EMAIL),
            ),
            Case(
                Preflight.Target.ACTIVE_MODE,
                base().copy(batteryUnrestricted = false, accessibilityEnabled = false),
                emptyList(),
                listOf(Preflight.Fix.BATTERY, Preflight.Fix.ACCESSIBILITY),
            ),
            Case(
                Preflight.Target.GEMINI_FILL,
                base().copy(connectorAdded = false, skillAdded = false),
                emptyList(),
                listOf(Preflight.Fix.GEMINI_CONNECTOR, Preflight.Fix.GEMINI_SKILL),
            ),
        )
        for (c in cases) {
            assertEquals(c.hard, Preflight.hardMissing(c.target, c.snap).map { it.fix }, "${c.target} hard")
            assertEquals(c.soft, Preflight.softMissing(c.target, c.snap).map { it.fix }, "${c.target} soft")
        }
    }
}
