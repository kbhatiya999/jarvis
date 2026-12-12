package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 40/6.1 to 40/6.3 What must stay true of the living day: Today's "Your day" is a view (no button, no link, nothing that decides), the pure module reads and writes nothing, the readiness and sentinel raises go
 * through the gate and ask no model, and the phone never picks a date for the deadline sentinel.
 */
class LivingDayGuardTest {
    private val app = AppSources.kotlinDir
    private val core = com.kbhatiya999.jarvis.core.CoachSources.of("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory")

    private fun body(source: String, name: String): String {
        val start = source.indexOf("fun $name(")
        assertTrue(start >= 0, "$name exists")
        val next = Regex("\n(?:@Composable|/\\*\\*)").find(source, start + 10)?.range?.first ?: source.length
        return source.substring(start, next)
    }

    @Test fun yourDayHasNoDecidingButtons() {
        val day = body(AppSources.file("YourDay.kt").readText(), "YourDayBlock")
        for (control in listOf("AppButton(", "Chip(", "ChoiceChip(", "clickable", "onClick", "TickBox(", "OverflowMenu", "PrefSwitch(", "PrefChoice(", "ParaLink(", "memory.tick(", "memory.ack", "vm.open(", "vm.send")) {
            assertFalse(control in day, "Your day is a view: no $control")
        }
        assertTrue("Group(\"Your day\")" in day && "LivingDay.NO_ANCHORS" in day, "it is the kit's Group, and with no anchors it says the one line")
        val nowScreen = AppSources.file("NowScreen.kt").readText()
        assertTrue("memory.nowState(" in nowScreen && "memory.ackReady(it)" in nowScreen, "Now renders the anchor strip + inline prerequisite pill")
    }

    @Test fun theReadyBlockOnlyAnswersLocallyAndOnToday() {
        val ready = AppSources.file("YourDay.kt").readText().substringAfter("fun ReadyBlock(")
        assertTrue("memory.ackReady(s)" in ready, "Ready is the person's own answer")
        for (structural in listOf("memory.tick(", "askGeminiToReorganise", "PhoneChange(", "later(", "memory.postpone")) assertFalse(structural in ready, "Not yet changes nothing: no $structural")
        assertTrue("ButtonKind.Done, compact = true" in ready && "ButtonKind.Text, compact = true" in ready, "compact buttons with a purpose")
    }

    @Test fun theDayModuleIsPureAndTheRaisesAreFixedWordsThroughTheGate() {
        for (name in listOf("LivingDay.kt", "ReadyChecks.kt")) {
            val code = com.kbhatiya999.jarvis.core.CoachSources.file(core, name).readText().lines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("/*") || it.trim().startsWith("//") }.joinToString("\n")
            for (impure in listOf("Memory", "settings", "GraphStore", "Statement(", "write-cypher", "MERGE ", "CREATE (", "runWake", "ChatClient", "PhoneChange(")) assertFalse(impure in code, "$name is pure: no $impure")
        }
        val memory = MemorySources.code()
        assertTrue("derived = derivedRaises(ws)" in memory && "ledger0, derivedRaises(ws))" in memory, "the planner and the wake read the same derived raises")
        assertTrue("readyEntry?.intention?.reason" in memory && "if (replay != null || fixedText != null) null else runWake(" in memory, "the words are fixed: no model for them")
        assertTrue("SpeakPolicy.decide(it.candidate, state" in memory, "every candidate still goes through the gate")
        assertTrue("READINESS(Kind.ITEM" in com.kbhatiya999.jarvis.core.CoachSources.file(core, "SpeakPolicy.kt").readText() && "SENTINEL(Kind.ITEM" in com.kbhatiya999.jarvis.core.CoachSources.file(core, "SpeakPolicy.kt").readText(), "items for the gate, so quiet hours and the ask windows hold them")
    }

    @Test fun thePhoneNeverPicksADateForTheSentinel() {
        val code = com.kbhatiya999.jarvis.core.CoachSources.file(core, "ReadyChecks.kt").readText()
        assertTrue("Never pick or move a date" in code, "the voice is told so")
        assertFalse(Regex("""ChangeKind\.(LATER|MOVE)|until|untilMs""").containsMatchIn(code.lines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n").replace("\"Never pick or move a date", "")), "no date is written")
        val edit = com.kbhatiya999.jarvis.core.CoachSources.file(core, "EditLane.kt").readText()
        assertTrue("EditTools.RIPPLE" in edit && "val ripple = ToolDef(" in edit, "the what-if is a read-only tool of the edit lane")
        assertEquals(1, Regex("is EditPlan.Ripple ->").findAll(MemorySources.code()).count())
        assertTrue("wrote = false" in MemorySources.code().substringAfter("is EditPlan.Ripple ->").substringBefore("\n"), "it reads and says, it never writes")
    }
}
