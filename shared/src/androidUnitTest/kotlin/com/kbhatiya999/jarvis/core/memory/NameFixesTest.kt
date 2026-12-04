package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 16/5.3: a correction pass that only swaps in known names, keeping what was heard beside it. */
class NameFixesTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private val names = listOf("Priya Sharma", "Kubernetes", "Anand", "Jarvis app")
    private fun talk(vararg user: String) = Talk(0).apply { user.forEachIndexed { i, u -> endTurn(i.toLong(), u, "ok") } }

    @Test fun onlyAKnownNameThatSoundsLikeWordsTheOwnerSaidIsAccepted() {
        val t = talk("the kuber netties migration is late", "ask pria sharma about it, and the other thing")
        assertEquals(NameFixes.Fix("kuber netties", "Kubernetes"), NameFixes.accept("kuber netties", "kubernetes", t, names), "spelled as memory spells it")
        assertNotNull(NameFixes.accept("pria sharma", "Priya Sharma", t, names))
        assertNull(NameFixes.accept("kuber netties", "Kubectl", t, names), "not a known name")
        assertNull(NameFixes.accept("cuber nettie", "Kubernetes", t, names), "words the owner did not say")
        assertNull(NameFixes.accept("other thing", "Anand", t, names), "does not sound alike")
        assertNull(NameFixes.accept("Anand", "Priya Sharma", talk("Anand said so"), names), "a known name is never swapped for another")
        assertNull(NameFixes.accept("the", "Theo", talk("the end"), listOf("Theo")), "too short to be sure of")
        assertTrue(NameFixes.close("and and", "Anand"))
        assertFalse(NameFixes.close("Kubernetes", "Kubernetes"))
    }

    @Test fun theTranscriptKeepsWhatWasHeardBesideTheNameAndChangesNothingElse() {
        val fixes = listOf(NameFixes.Fix("kuber netties", "Kubernetes"), NameFixes.Fix("pria", "Priya Sharma"))
        assertEquals(
            "The Kubernetes [heard: Kuber-Netties] work, ask Priya Sharma [heard: Pria]. Priyanka stays.",
            NameFixes.apply("The Kuber-Netties work, ask Pria. Priyanka stays.", fixes),
        )
        assertEquals("nothing to fix", NameFixes.apply("nothing to fix", fixes))
        val merged = NameFixes.merge(fixes, listOf(NameFixes.Fix("Kuber Netties", "Kubernetes"), NameFixes.Fix("and and", "Anand")))
        assertEquals(3, merged.size, "one fix per heard words")
    }

    @Test fun privateNamesAndContactsAreNotShownToAThirdPartyMind() {
        val cat = listOf(
            CatalogueEntry("x1", listOf("Person"), "Priya Sharma", null, "active", "normal", 1, false),
            CatalogueEntry("x2", listOf("Person"), "Dr Mehta", null, "active", "private", 2, false),
        )
        val known = NameFixes.known(cat, listOf("Anand"))
        assertEquals(listOf("Anand", "Dr Mehta", "Priya Sharma"), NameFixes.shown(known, privateAllowed = true))
        assertEquals(listOf("Priya Sharma"), NameFixes.shown(known, privateAllowed = false))
        val t = Talk(0).apply { names = known; endTurn(1, "hi", "") }
        assertTrue("NAMES (from memory" in Mind.request(t, "", "Monday", privateWithheld = false))
        val withheld = Mind.request(t, "", "Monday", privateWithheld = true)
        assertTrue("Priya Sharma" in withheld && "Mehta" !in withheld && "Anand" !in withheld, withheld)
        assertFalse("NAMES (" in Mind.request(Talk(0), "", "Monday", privateWithheld = false), "no names: no section")
    }

    @Test fun theMindsNamesReachTheCaptureCheckedAndPlacedBesideWhatWasHeard() = runBlocking<Unit> {
        val reply = """{"notes": "n", "proposals": [], "names": [{"heard": "pria sharma", "name": "Priya Sharma"}, {"heard": "bank", "name": "Kubectl"}]}"""
        val m = Memory(jarvis, FakeGraph(), FakeChat(say(reply))).also { m ->
            m.settings.apply {
                inboxWall = true
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
                skillAdded = true; geminiQuotaUntil = 0L
                for (p in ModelPool.PROVIDERS) activeKey(p)?.let { wakeKey(p, it.id) }
                ModelPool.MIND.forEach { clearModelStats(it) }
            }
            jarvis.saveApiKey("gemini-test-key")
        }
        val t = talk("call pria sharma about the bank").apply { this.names = listOf(NameFixes.Known("Priya Sharma", false), NameFixes.Known("Kubectl", false)) }
        assertTrue(m.followTalkNow(t, force = true))
        assertEquals(listOf(NameFixes.Fix("pria sharma", "Priya Sharma")), t.nameFixes, "the made-up one is refused")
        val c = assertNotNull(Inbox.of(t, 10))
        assertTrue("User: call Priya Sharma [heard: pria sharma] about the bank" in c.transcript, c.transcript)
        assertEquals("call pria sharma about the bank", t.turns.first().user, "the talk itself keeps what was heard")
    }
}
