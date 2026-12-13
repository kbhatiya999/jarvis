package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 36/4.1 evolved by ADR-006 (42/1.3) and ADR-007 (42/3.4): The Gemini tab is the primary UI place that opens Gemini or hands work to it.
 * `handOffPlan` is strictly carved out for `"day-plan"` (`DayPlanFlow.kt`) and `"review"` (`ReviewFlow.kt`) behind an explicit tap.
 * No other non-planning screen, the view model, or a passive notification has a hand-off entry point.
 * Passive/unconfirmed background paths (`offload`, `handOffTalk`, `startReview`, `dailyNotice`) only queue and offer the tab.
 * Voice handover (`Tools.HAND_TO_GEMINI` -> `Memory.handToGeminiFromVoice`) MUST enforce `confirmed` and `host.canAutoLaunch()` before opening Gemini directly, falling back to `offerTab` when locked, DND, or BAL-blocked.
 */
class HandOffOnlyInGeminiTabGuardTest {
    private val dir = AppSources.kotlinDir
    private val memoryDir = java.io.File("../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory")

    /** The mechanism and the one place: everything else is scanned. */
    private val allowed = setOf("HandoverPane.kt", "GeminiHandOff.kt", "GeminiAccountWatcher.kt")
    /** Dedicated setup screens may open Gemini Skills/Connectors directly so copying does not bounce back to GeminiTabScreen. */
    private val skillSetupScreens = setOf("GeminiSetupScreens.kt", "SetupScreen.kt", "GeminiSteps.kt")
    /** 42/3.4 Planning surfaces permitted to call `memory.handOffPlan(...)` from explicit 1-tap `ButtonKind.Open` controls. */
    private val planBridgeScreens = setOf("DayPlanFlow.kt", "ReviewFlow.kt")
    /** 76/4.4 The queue sheet no longer hands over: Process opens the Gemini and Memory tab. Nothing but the tab may name `handOffBacklog`. */

    /** The code of a file: comments dropped (a doc may say what moved). */
    private fun code(f: java.io.File) = f.readLines().filterNot { val t = it.trim(); t.startsWith("*") || t.startsWith("//") || t.startsWith("/*") }
        .joinToString("\n") { it.replace(Regex("""\s//\s.*$"""), "") }
    private fun code(name: String) = code(AppSources.file(name))
    private fun screens() = AppSources.kotlinFiles().sortedBy { it.name }

    private val callTokens = listOf(
        "copyWaiting", "handOffBacklog", "handOffPlan", "handOffReady", "openGemini", "openGeminiNow", "askGeminiNow", "askGeminiNowAsync", "talkInGemini", "micInGemini", "sendOnWeb", "reconnectJarvisMemory",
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
                in skillSetupScreens -> callTokens - setOf("GeminiLink(", "GeminiPage.")
                in planBridgeScreens -> callTokens - setOf("handOffPlan")
                else -> callTokens
            }
            for (t in tokens) if (t in text) hits += "${f.name}: $t"
        }
        assertEquals(emptyList(), hits, "36/1.1 a hand-off entry point outside the Gemini tab: move it there")
        assertTrue("handOffPlan(\"day\"" in code("DayPlanFlow.kt"))
        assertTrue("handOffPlan(\"week\"" in code("ReviewFlow.kt") && "handOffPlan(\"audit\"" in code("ReviewFlow.kt"))
        val mem = MemorySources.code()
        val planFn = mem.substringAfter("suspend fun Memory.handOffPlanImpl(").substringBefore("\ninternal fun Memory.result(")
        assertTrue("queueOnce(" in planFn && "handOffBacklog(target, interactive = true)" in planFn, "handOffPlan flushes via queueOnce + handOffBacklog")
    }

    @Test fun theQueueSheetNeverHandsOverAndTheGeminiAndMemoryPresenterOwnsIt() {
        assertFalse("handOffBacklog" in code("QueueSheet.kt") && "GeminiTarget" in code("QueueSheet.kt"), "76/4.4 the sheet only processes, drops and undoes")
        val queue = com.kbhatiya999.jarvis.core.CoachSources.of("../core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/presenter/QueueSheetPresenter.kt").readText()
        val gm = com.kbhatiya999.jarvis.core.CoachSources.of("../core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/presenter/GeminiMemoryPresenter.kt").readText()
        assertFalse("handOverBacklog" in queue || "data object HandOver" in queue, "QueueSheetPresenter has no hand-over")
        assertTrue("data object HandOver" in gm && "actions.handOverBacklog()" in gm, "GeminiMemoryPresenter owns the hand-over")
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
        assertEquals(listOf("HandoverPane.kt"), users, "non-setup links to Gemini stay in the hand-over pane only")
        for (s in skillSetupScreens) assertTrue("GeminiPage.CHAT" !in code(s), "$s must not open Gemini chat")
        assertFalse("GeminiTargetIconButton" in code("UiKit.kt") || "GeminiMicIconButton" in code("UiKit.kt"), "the bar's Gemini icons are gone")
        assertFalse("onGemini" in code("UiKit.kt"), "the message bar has no Gemini button")
    }

    @Test fun theHandOverPaneHoldsTheHandOffAndTest() {
        val pane = code("HandoverPane.kt")
        for (need in listOf("memory.handOffBacklog(", "memory.reconnectJarvisMemory()", "memory.startGeminiTest()", "memory.dropWaiting(", "GeminiLink(GeminiPage.CHAT"))
            assertTrue(need in pane, "the hand-over pane has $need")
        assertFalse("fillMaxWidth().clickable" in pane && "handOffBacklog" !in pane, "the hand-over is a button")
    }


    @Test fun aNotificationOrASpokenRequestOnlyQueuesAndOffersTheTab() {
        val hand = code("GeminiHandOff.kt")
        assertTrue("override fun offerTab(" in hand && "putExtra(MainActivity.EXTRA_OPEN, \"gemini\")" in hand, "the notification's tap opens the Gemini tab")
        assertTrue(hand.count { it == '\n' } > 0 && "tabIntent()" in hand.substringAfter("override fun changesReady("), "N changes ready opens the tab")
        assertFalse("setContentTitle(\"Open Gemini\")" in hand || "\"File with Gemini\"" in hand || "\"Copy for Gemini\"" in hand, "no notification opens or copies Gemini")
        val main = code("MainActivity.kt")
        assertTrue("\"gemini\" -> vm.go(\"gemini\")" in main && "\"gemini\" -> LivingRoute.Handover" in code("LivingShell.kt") && "\"day-plan\" -> vm.open(\"day-plan\", \"now\")" in main, "EXTRA_OPEN routes gemini and day-plan")
        val proactive = code("AndroidProactive.kt")
        assertTrue("putExtra(MainActivity.EXTRA_OPEN, \"gemini\")" in proactive && "GeminiCopyActivity" !in proactive, "the wake's hand-off notification opens the tab")
        assertFalse("GeminiCopyActivity" in AppSources.manifest.readText(), "no copy-and-open activity")
        val memory = MemorySources.code()
        assertTrue("if (!interactive) return host.offerTab(settings.waiting().size)" in memory, "a request that is not from the tab queues and offers the tab")
        assertTrue("host.offerTab(settings.waiting().size)" in memory.substringAfter("private fun handOffTalk("), "a talk waits in the tray and offers the tab")
        assertFalse("host.handOff(prompt, interactive = false)" in memory, "nothing hands off from a talk by itself")
        assertTrue("if (source == Source.TEXT || source == Source.NOTIFICATION) return Answer.HandOffCard(" in memory.substringAfter("private fun offload(") &&
            "copyWaiting(interactive = false)" in memory.substringAfter("private fun offload("), "passive offload only queues or offers the tab")

        // ADR-006 (42/1.3): voice-confirmed auto-launch contract
        val tools = code(java.io.File(memoryDir.parentFile, "Tools.kt"))
        assertTrue("\"confirmed\"" in tools.substringAfter("fn(HAND_TO_GEMINI,").substringBefore("fn(GO_QUIET,"), "Tools.HAND_TO_GEMINI declares required confirmed arg")
        assertTrue("confirmed =" in tools.substringAfter("HAND_TO_GEMINI ->").substringBefore("GO_QUIET ->"), "Tools.HAND_TO_GEMINI passes confirmed flag")
        val fromVoice = memory.substringAfter("fun Memory.handToGeminiFromVoiceImpl(").substringBefore("\n}\n")
        assertTrue("if (!confirmed) return reply(error(" in fromVoice, "Memory.handToGeminiFromVoice rejects unconfirmed calls")
        assertTrue("sendPhoneChanges(); flushQueue()" in fromVoice, "Memory.handToGeminiFromVoice flushes PhoneChanges and Capture queue first")
        assertTrue("host.canAutoLaunch()" in fromVoice && "copyWaiting(interactive = true)" in fromVoice && "copyWaiting(interactive = false)" in fromVoice, "Memory.handToGeminiFromVoice checks canAutoLaunch before interactive launch and falls back to offerTab")
        assertTrue("override fun canAutoLaunch()" in hand && "isKeyguardLocked" in hand && "currentInterruptionFilter" in hand && "MainActivity.inForeground" in hand, "GeminiHandOff.canAutoLaunch checks lock, DND, and BAL/foreground")
        assertTrue("offerTab(0)" in hand.substringAfter("override fun handOff(").substringBefore("override fun offerTab("), "GeminiHandOff.handOffImpl falls back to offerTab if startActivity throws")
    }

    /** 85/1.1 the hard wall: no prompt is assembled from a persona. */
    @Test fun noPromptIsBuiltFromThePersona() {
        val assembly = java.io.File(memoryDir.parentFile, "Jarvis.kt").readText() + com.kbhatiya999.jarvis.core.CoachSources.of("../core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Prompts.kt").readText()
        assertFalse(Regex("personaInjection|styleInstructions|activePersonaPlugin").containsMatchIn(assembly), "the persona is for reveals and the Supercoach beat only")
    }

    @Test fun requestsFromOtherScreensOnlyQueue() {
        val memory = MemorySources.code()
        assertTrue("open: Boolean = true" in memory.substringAfter("fun sortInGemini(") .take(60) && "open: Boolean = true" in memory.substringAfter("fun sortJournalInGemini(").take(60), "sorting can be queued without opening")
        assertTrue("open = false" in memory.substringAfter("fun Memory.startReviewImpl(").substringBefore("\n}\n"), "a review is queued, not opened")
        val screens = code("CalendarPane.kt") + code("ExplorePane.kt") + code("AreasPane.kt") + code("LivingSearchPane.kt") + code("JournalFlow.kt") + code("ItemFlow.kt") + code("MemoryPageScreen.kt")
        assertFalse(Regex("""memory\.\w*Gemini\w*\(""").containsMatchIn(screens.replace("askGeminiToReorganise", "")), "Calendar, Explore, Areas, Search, Journal, Item and Memory call nothing that opens Gemini")
    }
}
