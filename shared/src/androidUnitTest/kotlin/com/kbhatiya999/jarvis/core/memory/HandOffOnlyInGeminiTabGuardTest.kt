package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 36/4.1 The Gemini tab is the one place that opens Gemini or hands work to it. No other screen, the view model, the activity or a notification has a hand-off entry point: no button, menu item, card,
 * link or call that copies for Gemini, opens it, sends what waits or asks it something. A notification (or a spoken request, or a talk) only queues and opens the Gemini tab. The files that are the
 * mechanism itself (GeminiHandOff, GeminiAccountWatcher, the tab, the kit's link definition) are the only ones allowed to name these.
 */
class HandOffOnlyInGeminiTabGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private val memoryDir = java.io.File("../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory")

    /** The mechanism and the one place: everything else is scanned. */
    private val allowed = setOf("GeminiTabScreen.kt", "GeminiHandOff.kt", "GeminiAccountWatcher.kt")
    /** Setup screens (plus dedicated Gemini setup page) may open Gemini setup pages / run the setup test directly without bouncing back to GeminiTabScreen. */
    private val skillSetupScreens = setOf("GeminiSetupScreens.kt", "SetupScreen.kt", "GeminiSteps.kt", "GeminiAppScreen.kt")

    /** The code of a file: comments dropped (a doc may say what moved). */
    private fun code(f: java.io.File) = f.readLines().filterNot { val t = it.trim(); t.startsWith("*") || t.startsWith("//") || t.startsWith("/*") }
        .joinToString("\n") { it.replace(Regex("""\s//\s.*$"""), "") }
    private fun code(name: String) = code(java.io.File(dir, name))
    private fun screens() = dir.listFiles { f -> f.name.endsWith(".kt") }!!.sortedBy { it.name }

    private val callTokens = listOf(
        "copyWaiting", "handOffBacklog", "handOffReady", "openGemini", "openGeminiNow", "askGeminiNow", "askGeminiNowAsync", "talkInGemini", "micInGemini", "sendOnWeb", "reconnectJarvisMemory",
        "handToGemini", "refreshBasicsFromGemini", "sortInGemini", "sortJournalInGemini", "checkWhatThePhoneDid", "startGeminiTest", "GeminiLink(", "GeminiPage.", "GeminiTargetIconButton",
        "GeminiMicIconButton", "gemini.google", "GeminiCopyActivity", "EXTRA_CHANGES_READY",
    )

    /** The words on the buttons, menu items and cards that used to be on other screens (whole string literals). */
    private val labels = listOf(
        "Hand to Gemini", "Hand over to Gemini", "Ask Gemini", "Copy for Gemini", "Open Gemini", "Copy and open Gemini", "Copy again and open Gemini", "Waiting for Gemini", "Sort in Gemini",
        "Send to Gemini", "Organise with Gemini", "Refresh from Gemini", "Refresh basics from Gemini", "Gemini Live", "Check what the phone did", "Offload this to Gemini", "Test in Gemini",
        "Copy a message for Gemini", "Set up Gemini first",
    ).map { "\"$it\"" }

    @Test fun noScreenButFeedTheTabNamesAHandOffCallOrLink() {
        val hits = ArrayList<String>()
        for (f in screens()) {
            if (f.name in allowed) continue
            val text = code(f)
            // the kit defines GeminiLink and the generic link button (which opens any site) and may name them; setup screens may open GeminiPage.SKILLS directly; nothing else
            val tokens = when (f.name) {
                "UiKit.kt" -> callTokens - setOf("GeminiLink(", "GeminiPage.", "gemini.google")
                "GeminiAppScreen.kt" -> callTokens - setOf("GeminiLink(", "GeminiPage.", "startGeminiTest")
                in skillSetupScreens -> callTokens - setOf("GeminiLink(", "GeminiPage.")
                else -> callTokens
            }
            for (t in tokens) if (t in text) hits += "${f.name}: $t"
        }
        assertEquals(emptyList(), hits, "36/1.1 a hand-off entry point outside the Gemini tab: move it there")
    }

    @Test fun noScreenButTheTabHasAHandOffLabel() {
        val hits = ArrayList<String>()
        for (f in screens()) {
            if (f.name in allowed) continue
            val text = code(f)
            for (l in labels) if (l in text) hits += "${f.name}: $l"
        }
        assertEquals(emptyList(), hits, "36/1.1 a hand-off button or card outside the Gemini tab")
    }

    @Test fun theGeminiLinkIsDefinedOnlyInTheKitAndHandOffChatStaysInTheTab() {
        val users = screens().filter { it.name != "UiKit.kt" && it.name !in skillSetupScreens && "GeminiLink(" in code(it) }.map { it.name }
        assertTrue(users.isEmpty() || users == listOf("GeminiTabScreen.kt"), "non-setup links to Gemini only live on GeminiTabScreen/GeminiAppScreen: $users")
        for (s in skillSetupScreens - "GeminiAppScreen.kt") assertTrue("GeminiPage.CHAT" !in code(s), "$s must not open Gemini chat")
        assertFalse("GeminiTargetIconButton" in code("UiKit.kt") || "GeminiMicIconButton" in code("UiKit.kt"), "the bar's Gemini icons are gone")
        assertFalse("onGemini" in code("UiKit.kt"), "the message bar has no Gemini button")
    }

    @Test fun theTabHoldsTheHandOffAndGeminiSetupHoldsTheSetupLinksAndTest() {
        val tab = code("GeminiTabScreen.kt")
        for (need in listOf("memory.handOffBacklog()", "memory.reconnectJarvisMemory()", "memory.dropWaiting(", "fun geminiTabBadge("))
            assertTrue(need in tab, "the Gemini tab has $need")
        val setup = code("GeminiAppScreen.kt")
        for (need in listOf("memory.startGeminiTest()", "GeminiLink(GeminiPage.CONNECTORS", "GeminiLink(GeminiPage.SKILLS", "GeminiLink(GeminiPage.CHAT"))
            assertTrue(need in setup, "Gemini setup has $need")
        assertFalse("fillMaxWidth" in tab, "no full-width button on the tab")
        assertTrue("geminiBadge = geminiTabBadge(vm)" in code("MainActivity.kt"), "the bar's dot also says something waits")
    }

    @Test fun aNotificationOrASpokenRequestOnlyQueuesAndOffersTheTab() {
        val hand = code("GeminiHandOff.kt")
        assertTrue("override fun offerTab(" in hand && "putExtra(MainActivity.EXTRA_OPEN, \"gemini\")" in hand, "the notification's tap opens the Gemini tab")
        assertTrue(hand.count { it == '\n' } > 0 && "tabIntent()" in hand.substringAfter("override fun changesReady("), "N changes ready opens the tab")
        assertFalse("setContentTitle(\"Open Gemini\")" in hand || "\"File with Gemini\"" in hand || "\"Copy for Gemini\"" in hand, "no notification opens or copies Gemini")
        val main = code("MainActivity.kt")
        assertTrue("it == \"gemini\") vm.go(\"gemini\")" in main, "EXTRA_OPEN gemini routes to the tab")
        val proactive = code("AndroidProactive.kt")
        assertTrue("putExtra(MainActivity.EXTRA_OPEN, \"gemini\")" in proactive && "GeminiCopyActivity" !in proactive, "the wake's hand-off notification opens the tab")
        assertFalse("GeminiCopyActivity" in java.io.File("../app/src/main/AndroidManifest.xml").readText(), "no copy-and-open activity")
        val memory = code(java.io.File(memoryDir, "Memory.kt"))
        assertTrue("if (!interactive) return host.offerTab(settings.waiting().size)" in memory, "a request that is not from the tab queues and offers the tab")
        assertTrue("host.offerTab(settings.waiting().size)" in memory.substringAfter("private fun handOffTalk("), "a talk waits in the tray and offers the tab")
        assertFalse("host.handOff(prompt, interactive = false)" in memory, "nothing hands off from a talk by itself")
    }

    @Test fun requestsFromOtherScreensOnlyQueue() {
        val memory = code(java.io.File(memoryDir, "Memory.kt"))
        assertTrue("open: Boolean = true" in memory.substringAfter("fun sortInGemini(") .take(60) && "open: Boolean = true" in memory.substringAfter("fun sortJournalInGemini(").take(60), "sorting can be queued without opening")
        assertTrue("open = false" in memory.substringAfter("fun startReview(").substringBefore("\n    }\n"), "a review is queued, not opened")
        val screens = code("NowScreen.kt") + code("ParaScreen.kt") + code("JournalScreen.kt") + code("ReviewScreen.kt") + code("MemoryPageScreen.kt")
        assertFalse(Regex("""memory\.\w*Gemini\w*\(""").containsMatchIn(screens.replace("askGeminiToReorganise", "")), "Now, Structure, Journal, Review and Memory call nothing that opens Gemini")
    }
}
