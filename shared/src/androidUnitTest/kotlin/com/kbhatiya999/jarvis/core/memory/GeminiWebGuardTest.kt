package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertTrue

/** 13/4.1: the helper reaches Chrome only, acts there only on the Gemini page, and says so in its description; the web steps are in the hand-off. */
class GeminiWebGuardTest {
    private val app = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private fun code(name: String) = java.io.File(app, name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n")

    @Test fun onlyChromeAndOnlyTheGeminiPage() {
        val w = code("GeminiAccountWatcher.kt")
        assertTrue("private val WEB_PACKAGES = setOf(\"com.android.chrome\")" in w, "Chrome is the only browser")
        val guard = w.indexOf("GeminiDrive.isGeminiPage(")
        val firstStep = w.indexOf("val next = r.steps.firstOrNull()")
        assertTrue(guard in 0 until firstStep, "the page guard runs before any step")
        val xml = java.io.File("../app/src/main/res/xml/gemini_account_watcher.xml").readText()
        assertTrue("com.android.chrome" in xml && "firefox" !in xml && "brave" !in xml, "the service config names Chrome and no other browser")
        val strings = java.io.File("../app/src/main/res/values/strings.xml").readText()
        assertTrue("Chrome on the Gemini page" in strings, "the Accessibility description says plainly where it works")
        val manifest = java.io.File("../app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.split("BIND_ACCESSIBILITY_SERVICE").size - 1 == 1, "exactly one AccessibilityService is declared")
        assertTrue("android:name=\".AppWatcher\"" !in manifest, "AppWatcher is merged into GeminiAccountWatcher")
        assertTrue("android:name=\".AccessibilityTileService\"" in manifest, "AccessibilityTileService is declared")
    }

    @Test fun theHandOffArmsTheWebSequence() {
        val h = code("GeminiHandOff.kt")
        assertTrue("GeminiDrive.planWeb(" in h && "web = true" in h && "readReply()" in h)
        assertTrue("SettingEntry(\"gemini-read-reply\"" in code("SettingControls.kt") && "SettingRow(\"gemini-read-reply\", vm" in code("GeminiAutomationScreen.kt"))
    }
}
