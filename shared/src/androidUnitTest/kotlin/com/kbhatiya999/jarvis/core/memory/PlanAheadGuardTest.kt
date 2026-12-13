package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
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
    private val dir = AppSources.kotlinDir
    private val core = com.kbhatiya999.jarvis.core.CoachSources.of("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory")
    private fun strip(f: java.io.File) = f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")
    private fun app(name: String) = strip(AppSources.file(name))
    private fun shared(name: String) = strip(com.kbhatiya999.jarvis.core.CoachSources.file(core, name))
    private val memory get() = MemorySources.code()

    @Test fun theEngineFilesArePureNoModelNoNotificationNoWrite() {
        for (name in listOf("Lookahead.kt", "Suggest.kt", "NowPicker.kt", "ReorgDraft.kt")) {
            val src = shared(name)
            for (bad in listOf("FreeLlm", "Router", "askModel", "GeminiLive", "LlmProvider", "notify(", "Platform", "writeFile", "graph.run", "GraphStore", "captures.add", "settings.", "HttpClient")) assertFalse(bad in src, "$name names $bad")
        }
        val horizon = strip(com.kbhatiya999.jarvis.core.CoachSources.file(core, "local/Horizon.kt"))
        assertFalse("write = true" in horizon || "writeCypher" in horizon, "the read is a read: run() with its default, write false")
        assertTrue("graph.run(QUERY)" in horizon)
    }

    @Test fun reviewAndNowUseOnlyTheKitAndKeepPointMathOut() {
        val main = app("MainActivity.kt")
        assertTrue("vm.screen == \"now\" || vm.screen == \"today\" || vm.screen == \"mind\" -> NowStageBackdrop(vm) { NowScreen(vm) }" in main)
        assertTrue("vm.screen == \"day-plan\" -> DayPlanScreen(vm)" in main)
        assertTrue("vm.screen == \"review\" || vm.screen == \"plan\" -> ReviewScreen(vm)" in main)
        val review = app("ReviewScreen.kt")
        val nowSrc = app("NowScreen.kt")
        val dayPlan = app("DayPlanScreen.kt")
        val speakUp = app("JarvisScreen.kt")
        val controls = app("SettingControls.kt")
        for (kit in listOf("Group(", "PrefRow(", "AppButton(", "Block(", "PrefChoice(")) assertTrue(kit in review, kit)
        for (kit in listOf("Page(", "\"Day plan\"", "Block(", "AppButton(", "ChoiceChip(")) assertTrue(kit in dayPlan, "DayPlanScreen uses $kit")
        assertTrue("\"suggest-rules\"" in speakUp && "\"review-rituals\"" in speakUp, "Suggestion & review switches live in CoachingLimitsScreen (JarvisScreen.kt)")
        assertTrue("PrefSwitch(" in controls && "ChoiceRow(" in controls, "Switch and choice controls render via SettingControls")
        for (s in listOf(review, nowSrc, dayPlan, app("SuggestionCards.kt"))) {
            assertFalse(Regex("""(?<![A-Za-z])(Button|TextButton|OutlinedButton|IconButton)\(""").containsMatchIn(s), "no Material button")
            assertFalse("notify(" in s || "startForeground(" in s, "posts nothing")
            assertFalse("1/2/3-pt" in s, "zero arbitrary point-load bars")
        }
    }

    @Test fun reviewNowAndSuggestionCardsHaveNoStructuralDecideButtons() {
        for (name in listOf("NowScreen.kt", "DayPlanScreen.kt", "ReviewScreen.kt", "SuggestionCards.kt")) {
            val src = app(name)
            for (bad in listOf("queueReorg", "suggestionPreview", "askGeminiToReorganise", "sendReorg", "sendWhatIf", "memory.whatIf(", "stuckExit(c, e, at", "reorgPreview", "ReorgRequest", "dateChoices", "askGemini", "sendToGemini", "openGemini"))
                assertFalse(bad in src, "$name has $bad")
            for (label in listOf("Move to a date", "Only a reminder", "\"Drop\"", "\"Pause", "Terminate", "Convert", "Retire", "Move step", "Send to Gemini", "\"Try it\"", "Try without it", "Try +", "Try pausing", "Queue\"")) assertFalse(label in src, "$name still offers $label")
        }
        assertFalse("sendWhatIf" in memory || "fun suggestionPreview" in memory || "fun whatIf(" in memory)
        val card = app("SuggestionCards.kt")
        assertTrue("SayLines(s.sayPhrases)" in card && "You can say" in card)
        assertTrue("Not now" in card && "Stuck.Exit.DONE.label" in app("ReviewScreen.kt") && "Stuck.Exit.KEEP.label" in app("ReviewScreen.kt"))
        assertTrue("memory.startReview(review)" in app("ReviewScreen.kt"))
    }

    @Test fun catalogueReadsKeepNeedsFirstAndInTheWay() {
        val home = shared("ItemHome.kt") + shared("Plain.kt")
        assertFalse(Regex("""graph\.run|writeFile|captures\.add|settings\.""").containsMatchIn(home))
        val q = shared("local/Catalogue.kt").substringAfter("val QUERY").substringBefore("LIMIT 5000")
        assertFalse(Regex("""\b(CREATE|MERGE|SET|DELETE|REMOVE)\b""").containsMatchIn(q))
        assertTrue("DEPENDS_ON" in q && "BLOCKS" in q)
    }

    @Test fun aSuggestionAsksTheGateAndIsNeverSpokenOrPosted() {
        val admit = memory.substringAfter("fun Memory.admitSuggestionsImpl(").substringBefore("\n}\n")
        assertTrue("SpeakPolicy.decide(" in admit && "SpeakPolicy.Origin.SUGGESTION" in admit && "urgency = 0" in admit)
        assertFalse("notify(" in admit || "handOffHost" in admit || "runWake(" in admit || "speak(" in admit)
        val refresh = memory.substringAfter("suspend fun Memory.refreshWorkingSetImpl(").substringBefore("\n}\n")
        assertTrue("refreshHorizonIfStale(" in refresh && "admitSuggestions()" in refresh)
        val gate = shared("SpeakPolicy.kt")
        assertTrue("if (kind == Kind.SUGGESTION) return Decision.Digest(" in gate)
        assertTrue(gate.indexOf("Kind.SUGGESTION) return Decision.Digest(") < gate.indexOf("hold(state.limits"))
        assertTrue("memory.decideCards()" in app("ReviewScreen.kt") && "SuggestionItem(vm, s" in app("ReviewScreen.kt"))
        assertTrue("SpeakPolicy.Kind.SUGGESTION" in shared("Rhythm.kt"))
        assertTrue("suggestionCardKeys()" in memory.substringAfter("fun Memory.cardIds(").substringBefore("\n"))
    }

    @Test fun structureHasOnlyPureFourBucketsAndSkillIsVersion17() {
        val para = app("ParaScreen.kt")
        assertTrue("ParaOutline.top(tree)" in para && "ParaOutline.extras(" !in para && "Group(\"Health\")" !in para)
        assertEquals("24", SkillText.SKILL_VERSION)
        val wsQuery = shared("local/WorkingSet.kt").substringAfter("val QUERY =").substringBefore("const val DEADLINE_DEFAULT_LEAD_DAYS")
        assertTrue("NOT coalesce(o.status, 'active') IN ['resolved', 'dropped', 'done']" in wsQuery)
        assertTrue("prep_lead_min: n.prep_lead_min" in wsQuery && "upd_ms:" in wsQuery && "max_upd_ms" in wsQuery)
    }
}
