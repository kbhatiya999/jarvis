package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertTrue

/** 40/4.1 to 4.3 The wiring that is in Memory and the screens, not in a pure function: read from the sources so it cannot be unplugged unseen. */
class AskWiringGuardTest {
    private val core = com.kbhatiya999.jarvis.core.CoachSources.of("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory")
    private val app = AppSources.kotlinDir
    private val memory get() = MemorySources.code()

    @Test fun theGateAndThePlannerAreGivenTheWindows() {
        assertTrue("asks = effectiveAsks()" in memory && "notToday = settings.neglect().notTodayOn(today)" in memory, "the gate's state carries the windows and the not-today set")
        assertTrue("floor = false, morning = false, eveningHour = null" in memory, "86/2.2 the planner arms no regular look, morning or evening talk")
        assertTrue("gateRules()" in memory && "perGo(" in memory, "things in one go follow the windows")
        assertTrue("AskWindows.effective(currentWorkingSet()?.askWindows" in memory && "settings.askFallback()" in memory, "the graph wins over the local fallback")
    }

    @Test fun everyRaiseThatEndsIsCountedAndTheHandOverCarriesTheCounts() {
        assertTrue(memory.split("settleRaised(").size >= 5, "talk end, routine opening and a notification reply all settle through one function")
        assertTrue("settings.ledger().settleLatest(" !in memory, "no raise is settled without counting it")
        assertTrue("Contract.supports(ws?.handshake, Contract.F_NEGLECT)" in memory && "Neglect.handOver(" in memory && "Neglect.REQUEST" in memory, "Hand over sends the counts only to a skill that understands them")
        assertTrue("never drop" in com.kbhatiya999.jarvis.core.CoachSources.file(core, "Wake.kt").readText(), "the wake text tells the voice not to drop or move")
    }

    @Test fun aHeavyItemIsAskedFirstWithNoModelAndOnlyTheGraphMarksIt() {
        assertTrue("HeavyAsk.question(" in memory && "if (replay != null || fixedText != null) null else runWake(" in memory, "the readiness question needs no model")
        assertTrue("HeavyAsk.isHeavy(" in memory && "ws?.heavyIds" in memory, "the marks are the graph's")
        val code = core.walkTopDown().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        assertTrue(Regex("""(?<![.\w])heavy\w* = true""").containsMatchIn(code).not() && "heavyIds + " !in code && "heavyIds.plus" !in code, "nothing on the phone adds a heavy mark")
    }

    @Test fun theSpeakUpPageShowsTheWindowsAndTheFallback() {
        val page = AppSources.file("JarvisScreen.kt").readText()
        for (id in listOf("pace", "my-day")) { // 110/1.2 the ask windows are derived from these two
            assertTrue("SettingRow(\"$id\"" in page, "the page draws $id")
            assertTrue("SettingEntry(\"$id\"" in AppSources.file("SettingControls.kt").readText(), "the catalog has $id")
        }
        assertTrue("askWindows" in page, "the page shows what the graph holds")
    }
}
