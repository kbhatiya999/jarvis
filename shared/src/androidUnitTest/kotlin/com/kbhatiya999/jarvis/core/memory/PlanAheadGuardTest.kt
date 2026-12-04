package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Screens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 31/3.1 to 3.4 and 31/6.1 Source guards for what has no pure test: the engine files are pure (no model, no notification, no platform, no write), Plan ahead is reached from Structure and from Today and
 * uses only the UI kit, a draft is sent through [ReorgRequest] and the one inbox path (no model request), and a suggestion reaches the person only through the speak gate's digest. [SpeakGateGuardTest]
 * keeps its list of files that post a notification: neither new screen is on it, and neither may post.
 */
class PlanAheadGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private val core = java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory")
    private fun strip(f: java.io.File) = f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")
    private fun app(name: String) = strip(java.io.File(dir, name))
    private fun shared(name: String) = strip(java.io.File(core, name))
    private val memory get() = shared("Memory.kt")

    @Test fun theEngineFilesArePureNoModelNoNotificationNoWrite() {
        for (name in listOf("Lookahead.kt", "Suggest.kt", "Ladder.kt", "ReorgDraft.kt")) {
            val src = shared(name)
            for (bad in listOf("FreeLlm", "Router", "askModel", "GeminiLive", "LlmProvider", "notify(", "Platform", "writeFile", "graph.run", "GraphStore", "captures.add", "settings.", "HttpClient")) assertFalse(bad in src, "$name names $bad")
        }
        val horizon = strip(java.io.File(core, "local/Horizon.kt"))
        assertFalse("write = true" in horizon || "writeCypher" in horizon, "the read is a read: run() with its default, write false")
        assertTrue("graph.run(QUERY)" in horizon)
    }

    @Test fun planAheadIsAScreenReachedFromStructureAndFromTodayAndUsesOnlyTheKit() {
        val main = app("MainActivity.kt")
        assertTrue("vm.screen == \"plan\" -> PlanScreen(vm)" in main)
        assertFalse("plan" in Screens.ALL, "it is a place, not a tab: the bar stays six slots")
        assertTrue("vm.open(\"plan\", \"para\")" in app("ParaScreen.kt") && "\"Plan ahead\"" in app("ParaScreen.kt"), "Structure")
        assertTrue("vm.open(\"plan\", vm.screen)" in app("TodayScreen.kt") && "\"Plan ahead\"" in app("TodayScreen.kt"), "Today")
        val plan = app("PlanScreen.kt")
        assertTrue("Page(\"Plan ahead\", onBack = { vm.closeScreen() }" in plan, "a page with a way back")
        for (kit in listOf("Group(", "PrefRow(", "AppButton(", "ChoiceChip(", "Block(", "PrefSwitch(", "ChoiceRow(")) assertTrue(kit in plan, kit)
        for (stop in listOf("THREE_DAYS(\"3 days\", 3)", "TWO_WEEKS(\"2 weeks\", 14)", "TWO_MONTHS(\"2 months\", 60)")) assertTrue(stop in plan, "the scale has its three stops: $stop")
        assertFalse(Regex("""(?<![A-Za-z])(Button|TextButton|OutlinedButton|IconButton)\(""").containsMatchIn(plan), "no Material button")
        for (name in listOf("PlanScreen.kt", "SuggestionCards.kt")) assertFalse("notify(" in app(name) || "startForeground(" in app(name), "$name posts nothing")
    }

    @Test fun aDraftIsSentThroughTheRequestPreviewAndTheOneInboxPathWithNoModel() {
        val fn = memory.substringAfter("fun sendWhatIf(").substringBefore("\n    }\n")
        assertTrue("ReorgDraft.previews(" in fn && "askGeminiToReorganise" in fn)
        assertFalse("captureTalk(" in fn || "attempt(" in fn || "followTalkNow" in fn)
        val plan = app("PlanScreen.kt")
        assertTrue("memory.sendWhatIf(draft)" in plan && "memory.whatIf(" in plan, "nothing is sent until the button")
        assertTrue("Nothing is queued until you tap Queue" in plan)
        val card = app("SuggestionCards.kt")
        assertTrue("memory.suggestionPreview(s, o)" in card && "memory.askGeminiToReorganise(p)" in card, "each offer is previewed, then sent as the same request")
    }

    @Test fun aSuggestionAsksTheGateAndIsNeverSpokenOrPosted() {
        val admit = memory.substringAfter("fun admitSuggestions(").substringBefore("\n    }\n")
        assertTrue("SpeakPolicy.decide(" in admit && "SpeakPolicy.Origin.SUGGESTION" in admit && "urgency = 0" in admit, "a candidate of its own origin, urgency 0")
        assertFalse("notify(" in admit || "handOffHost" in admit || "runWake(" in admit || "speak(" in admit, "it posts and speaks nothing")
        val refresh = memory.substringAfter("suspend fun refreshWorkingSet(").substringBefore("\n    }\n")
        assertTrue("refreshHorizonIfStale()" in refresh && "admitSuggestions()" in refresh, "read with the working set, then offered to the gate")
        val gate = shared("SpeakPolicy.kt")
        assertTrue("if (kind == Kind.SUGGESTION) return Decision.Digest(" in gate, "the gate answers the digest before any hold or budget")
        assertTrue(gate.indexOf("Kind.SUGGESTION) return Decision.Digest(") < gate.indexOf("hold(state.limits"), "before the holds")
        assertTrue("Today" in app("TodayScreen.kt") && "memory.suggestions()" in app("TodayScreen.kt") && "SuggestionItem(vm, s)" in app("TodayScreen.kt"), "a card on Today")
        assertTrue("SpeakPolicy.Kind.SUGGESTION" in shared("Rhythm.kt"), "a line of the digest")
        assertTrue("suggestionCardKeys()" in memory.substringAfter("private fun cardIds(").substringBefore("\n"), "a card is not repeated in the digest")
    }

    @Test fun theStructureLadderIsFilledFromTheCopiesAndShownAtTheTopOfTheScreen() {
        val tree = memory.substringAfter("fun paraTree(").substringBefore("\n    }\n")
        assertTrue("Ladder.of(" in tree && "lookaheadPlan(" in tree)
        val para = app("ParaScreen.kt")
        assertTrue(para.indexOf("Group(\"Goals ladder\")") < para.indexOf("Group(\"Projects (") && "tree.goals.forEachIndexed" in para)
        val ladder = shared("Ladder.kt")
        assertFalse(":Goal" in ladder || "CREATE" in ladder || "settings." in ladder, "no new kind: the ladder stores nothing")
    }

    @Test fun theSkillAndThePhonePromptsWereNotTouched() {
        // 31/3 and 31/6.1 changed no skill text; the one version past 12 is 13 (31/1.3, 4, 5), pinned in PromptGoldenTest.
        // 38/3.1 skill 14 (several talks in one request) is the later bump: plan 31 itself made only 13, and its features still start at 13 (Skill13GuardTest, GoalsTest).
        assertEquals("14", SkillText.SKILL_VERSION, "skill 14 is pinned in PromptGoldenTest (38/3.1)")
    }
}
