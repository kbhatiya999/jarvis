package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.GeminiDrive as D
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core GeminiDrive safety rules: account check verdicts, host allowlists, truthful send summary, and walled shared-text capture. */
class GeminiDriveTest {
    @Test fun theSummaryNeverSaysSentUnlessSendWasPressed() {
        val typed = D.summary(listOf(D.Result(D.Step.SWITCH_TASK, true), D.Result(D.Step.FILL, true)), null)
        assertTrue("tap send" in typed && "pressed send" !in typed, typed)
        val sent = D.summary(listOf(D.Result(D.Step.FILL, true), D.Result(D.Step.SEND, true)), null)
        assertTrue("pressed send" in sent, sent)
        val noSend = D.summary(listOf(D.Result(D.Step.FILL, true), D.Result(D.Step.SEND, false, "no Send button found")), null)
        assertTrue("could not press send" in noSend && "pressed send" !in noSend.replace("could not press send", ""), noSend)
        val noFill = D.summary(listOf(D.Result(D.Step.FILL, false, "no text field")), null)
        assertTrue("could not type" in noFill && "paste it yourself" in noFill && "Typed it" !in noFill, noFill)
    }

    @Test fun textSharedIntoJarvisIsCapturedBehindTheWallAndTrimmed() = runBlocking<Unit> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("cap-1")) else qr(emptyList()) }
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = true }
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            clearWaiting()
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            graphReady = true; skillAdded = true
        }
        assertEquals("There was nothing to keep.", m.keepShared("   "))
        val line = m.keepShared("Gemini said: try the 20-minute plan. " + "x".repeat(8_000))
        assertEquals("Kept in your inbox: Gemini files it.", line)
        val write = graph.calls.single { it.third && it.first == Inbox.STATEMENT }
        val transcript = (write.second["transcript"] as JsonPrimitive).content
        assertTrue(transcript.count { it == 'x' } < D.SHARED_MAX_CHARS, "trimmed to the limit, plus only the capture's own heading: ${transcript.length}")
        assertTrue(m.settings.waiting().isEmpty())
    }

    @Test fun accountCheckStopsWrongAccountsSwitchesOnlyWhenAllowedAndHoldsUnreadableSends() {
        val wrong = GeminiAccountCheck.verdict("me@x.com", "other@x.com")
        val right = GeminiAccountCheck.verdict("Me@X.com", "me@x.com")
        val unknown = GeminiAccountCheck.Unknown

        assertTrue(D.afterCheck(wrong, sends = false, strict = false) is D.Next.Stop)
        assertEquals(D.Next.Switch, D.afterCheck(wrong, sends = true, strict = true, canSwitch = true))
        assertTrue(D.afterCheck(wrong, sends = true, strict = true, canSwitch = false) is D.Next.Stop)
        assertTrue(D.afterCheck(right, sends = true, strict = true) is D.Next.Continue)
        assertTrue(D.afterCheck(GeminiAccountCheck.verdict(null, "other@x.com"), sends = true, strict = true) is D.Next.Continue)

        assertTrue(D.afterCheck(unknown, sends = true, strict = true, canSwitch = true) is D.Next.Stop)
        assertTrue(D.afterCheck(unknown, sends = true, strict = false, web = false) is D.Next.TypeOnly)
        assertTrue(D.afterCheck(unknown, sends = true, strict = false, web = true) is D.Next.Continue)
        assertTrue(D.afterCheck(unknown, sends = false, strict = true) is D.Next.Continue)
    }

    @Test fun geminiAndAuraHelpersStayStrictlyOnAllowedHosts() {
        assertTrue(D.isGeminiPage("gemini.google.com/app", hasComposer = false))
        assertTrue(D.isGeminiPage("https://gemini.google.com/u/1/app?authuser=a%40b.com", false))
        assertFalse(D.isGeminiPage("bank.example.com", hasComposer = true))
        assertFalse(D.isGeminiPage("gemini.google.com.evil.com/app", hasComposer = true))
        assertFalse(D.isGeminiPage("evil.com/gemini.google.com", true))
        assertTrue(D.isGeminiPage(null, hasComposer = true))
        assertFalse(D.isGeminiPage(null, hasComposer = false))

        assertTrue(D.isAuraLoginPage("aura-mcp.eu.auth0.com/u/login?state=abc"))
        assertTrue(D.isAuraLoginPage("https://login.neo4j.com/u/login/identifier?state=xyz"))
        assertTrue(D.isAuraLoginPage("https://accounts.google.com/o/oauth2/v2/auth"))
        assertFalse(D.isAuraLoginPage("bank.example.com/login"))
        assertFalse(D.isAuraLoginPage("login.neo4j.com.evil.com"))
        assertFalse(D.isAuraLoginPage("gemini.google.com/app"))
        assertFalse(D.isAuraLoginPage(null, hasAuraUi = false))
        assertTrue(D.isAuraLoginPage(null, hasAuraUi = true))
    }
}
