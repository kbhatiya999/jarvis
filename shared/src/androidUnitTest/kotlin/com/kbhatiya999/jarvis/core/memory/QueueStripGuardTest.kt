package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneSyncInfo
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 40/3.1 The queue strip above the bottom bar: it is drawn where the bar is (and not on the Gemini tab), it never hands anything over, it is built from kit pieces, and its count is the
 * Waiting card's count (`Memory.backlog()`), which is what Hand over sends.
 */
class QueueStripGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private fun code(name: String) = java.io.File(dir, name).readLines().filterNot { val t = it.trim(); t.startsWith("*") || t.startsWith("//") || t.startsWith("/*") }
        .joinToString("\n") { it.replace(Regex("""\s//\s.*$"""), "") }

    @Test fun theStripIsDrawnAboveTheBottomBarOnEveryTopLevelScreenButTheGeminiTab() {
        val main = code("MainActivity.kt")
        val strip = main.lines().indexOfFirst { "QueueStrip(vm)" in it }
        val bar = main.lines().indexOfFirst { "BottomBar(" in it }
        assertTrue(strip >= 0 && bar == strip + 1, "QueueStrip(vm) is the line right above BottomBar( in the same column")
        val line = main.lines()[strip]
        assertTrue("topLevel" in line && "!imeUp" in line, "the same condition as the bar: top-level screens, hidden while the keyboard is up")
        assertFalse("vm.screen == \"gemini\"" in main.substringAfter("val topLevel =").substringBefore("\n"), "Gemini tab is under Settings, not topLevel")
        assertFalse("QueueStrip(" in main.lines().take(strip).joinToString("\n"), "drawn once")
    }

    @Test fun theStripAllowsExplicitHandoverButtonsAndNeverAutoOpens() {
        val s = code("QueueStrip.kt")
        for (t in listOf(
            "copyWaiting", "handOffReady", "openGemini", "askGeminiNow", "talkInGemini", "micInGemini", "sendOnWeb", "handToGemini", "refreshBasicsFromGemini", "sortInGemini", "sortJournalInGemini",
            "checkWhatThePhoneDid", "startGeminiTest", "GeminiLink(", "GeminiPage.", "gemini.google", "open = true", "handOff(",
        )) assertFalse(t in s, "the strip never runs unconfirmed/passive handoffs: $t")
        assertTrue("GeminiTarget.APP" in s && "GeminiTarget.WEB" in s && "copyOnly = copyOnly" in s && "launch(GeminiTarget.DEFAULT, true)" in s, "explicit App, Web, and Copy handover buttons")
        assertTrue("\"Open App\"" in s && "\"Open Web\"" in s && "\"Copy\"" in s, "labels for explicit handover actions")
        assertTrue("vm.open(\"gemini\", vm.screen)" in s && "ButtonKind.Open" in s && "\"Open Gemini sync\"" in s, "opens Sync screen under Settings")
        assertTrue("vm.open(\"gemini-skill\", vm.screen)" in s, "48/1.2 tapping skillWarning opens Skill setup directly")
        assertTrue("memory.dropWaiting(e.id)" in s && "memory.undoChange(e.id)" in s, "Drop for a tray request, Undo for a phone change")
        assertTrue("memory.queueView()" in s, "the model is QueueView")
        assertTrue("memory.queue.failed.observe()" in s, "observes failed local writes")
        assertTrue("view.splitNotice" in s && "view.failedWrites" in s && "view.skillWarning" in s && "view.memoryWarning" in s, "shows split, failed, skill, and memory warnings")
        assertTrue("0.4f" in s, "the list is at most 40% of the screen")
        assertFalse(Regex("""AppButton\([^\n]*(fillMaxWidth|fillMaxSize)""").containsMatchIn(s), "no full-width button")
        assertFalse(Regex("""Color\(|Color\.[A-Z]""").containsMatchIn(s), "colours come from Ui")
        assertFalse("Popup" in s || "Dialog" in s || "zIndex" in s || "Alignment.BottomCenter" in s, "it sits in the column above the bar, it does not float")
    }

    @Test fun theStripCountIsTheCardsCountAndWhatHandOverCounts() {
        val jarvis = Jarvis.fresh(FakePlatform())
        val platform = jarvis.platform as FakePlatform
        platform.files.clear()
        val m = Memory(jarvis, FakeGraph { _, _, _ -> qr(emptyList()) }, FakeChat())
        m.settings.apply {
            clearChangesReady(); clearPendingHandOffs(); clearWaiting()
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
        }
        val t0 = platform.now
        m.setBase(WorkingSet(
            readAt = t0, connection = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", tz = "UTC", ready = true, profile = emptyMap(), intentions = emptyList(), sections = JsonObject(emptyMap()), unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null,
            geminiBy = null, sync = PhoneSyncInfo(null, emptyList(), emptyMap(), capturesWaiting = 4, capturesOldestMs = t0 - 1000L),
        ))
        assertEquals(4, m.queueView().count, "the graph holds 4 talks the phone cannot name")
        m.changesReady(ChangesReady.Ready("talk-1", 2, 0, t0 - 500L))
        m.changes.add(PhoneChange("a", t0, ChangeKind.ACK_STEP, ChangeTarget("w", "planned", "Device"), emptyMap(), "w", "today"))
        m.changes.add(PhoneChange("j", t0, ChangeKind.JOURNAL, ChangeTarget("w", "planned", "Device"), emptyMap(), "w", "today", transport = Transport.CAPTURE))
        m.settings.addWaiting(TrayItem("t1", "plan my week", t0, Source.TEXT, "deep", emptyList(), null))
        val b = m.backlog()
        val view = m.queueView()
        assertEquals(b.talks + m.phoneChangesWaiting() + b.requests, view.count)
        assertEquals(4 + 1 + 1, view.count)
        assertEquals(listOf(QueueView.Action.UNDO, QueueView.Action.DROP), view.entries.map { it.action }.filter { it != QueueView.Action.NONE })
        m.dropWaiting("t1")
        assertEquals(5, m.queueView().count, "Drop takes the request off the strip")

        // After handover clears changesReady, handedOverReady keeps talk titles while graph capturesWaiting > 0, and splitNotice/failedWrites flow through
        m.settings.addHandedOverReady(listOf(ChangesReady.Ready("talk-1", 2, 0, t0 - 500L)))
        m.settings.clearChangesReady()
        m.settings.lastSplitNotice = "Sent 50 of 51 — 1 still queued."
        val afterHandOver = m.queueView()
        assertEquals(5, afterHandOver.count)
        assertEquals("Sent 50 of 51 — 1 still queued.", afterHandOver.splitNotice)
        assertTrue(afterHandOver.entries.any { it.id == "talk-1" && it.text == "A talk, 2 changes drafted" })
        assertTrue(afterHandOver.entries.any { it.id == "graph" && it.n == 3 })
        assertTrue(afterHandOver.skillWarning != null && "v${SkillText.SKILL_VERSION}" in afterHandOver.skillWarning!!, "missing Contract surfaces skill warning")
    }
}
