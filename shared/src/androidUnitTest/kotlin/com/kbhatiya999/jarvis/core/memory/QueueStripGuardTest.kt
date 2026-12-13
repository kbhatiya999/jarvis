package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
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
 * 76/4.1 The "N queued" pill and its sheet (they replaced the strip above the bottom bar): the pill is drawn above the page, the sheet opens only from it, nothing here hands anything over, it is built
 * from kit pieces, and the count is the Waiting card's count (`Memory.backlog()`), which is what Hand over sends.
 */
class QueueStripGuardTest {
    private val dir = AppSources.kotlinDir
    private fun code(name: String) = AppSources.file(name).readLines().filterNot { val t = it.trim(); t.startsWith("*") || t.startsWith("//") || t.startsWith("/*") }
        .joinToString("\n") { it.replace(Regex("""\s//\s.*$"""), "") }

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
