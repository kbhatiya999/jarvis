package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlinx.coroutines.runBlocking
import com.kbhatiya999.jarvis.core.memory.GeminiDrive as D
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 11/3: the order of the steps in the Gemini app, the words about what was done, the fill setting and text shared into Jarvis. */
class GeminiDriveTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    @Test fun theStepsAlwaysTypeAndSendAndCheckTheAccountFirst() {
        assertEquals(listOf(D.Step.CHECK_ACCOUNT), D.plan(hasPrompt = false, live = false, checkAccount = true), "no prompt: only the check")
        assertEquals(emptyList(), D.plan(hasPrompt = false, live = false, checkAccount = false))
        // 13/6.1 the account is checked first, on a new chat (the avatar is only there), before anything is typed
        assertEquals(listOf(D.Step.NEW_CHAT, D.Step.CHECK_ACCOUNT, D.Step.SWITCH_TASK, D.Step.FILL, D.Step.SEND), D.plan(hasPrompt = true, live = false, checkAccount = true))
        assertEquals(listOf(D.Step.NEW_CHAT, D.Step.SWITCH_TASK, D.Step.FILL, D.Step.SEND), D.plan(hasPrompt = true, live = false, checkAccount = false))
        assertEquals(listOf(D.Step.LIVE), D.plan(hasPrompt = true, live = true, checkAccount = false), "talk: no typing")
    }

    @Test fun theSummaryNeverSaysSentUnlessSendWasPressed() {
        val typed = D.summary(listOf(D.Result(D.Step.SWITCH_TASK, true), D.Result(D.Step.FILL, true)), null)
        assertTrue("tap send" in typed && "pressed send" !in typed, typed)
        val sent = D.summary(listOf(D.Result(D.Step.FILL, true), D.Result(D.Step.SEND, true)), null)
        assertTrue("pressed send" in sent, sent)
        val noSend = D.summary(listOf(D.Result(D.Step.FILL, true), D.Result(D.Step.SEND, false, "no Send button found")), null)
        assertTrue("could not press send" in noSend && "pressed send" !in noSend.replace("could not press send", ""), noSend)
        val noFill = D.summary(listOf(D.Result(D.Step.FILL, false, "no text field")), null)
        assertTrue("could not type" in noFill && "paste it yourself" in noFill && "Typed it" !in noFill, noFill)
        val noTask = D.summary(listOf(D.Result(D.Step.SWITCH_TASK, false, "not found"), D.Result(D.Step.FILL, true)), "The Gemini app is on a@b.com, as you set.")
        assertTrue("could not switch to Task" in noTask && noTask.endsWith("as you set."), noTask)
        assertTrue("could not start Gemini Live" in D.summary(listOf(D.Result(D.Step.LIVE, false)), null))
    }

    @Test fun textSharedIntoJarvisIsKeptAsSaidAndQueuedForGemini() = runBlocking<Unit> {
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("row-1")) else qr(emptyList()) }
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = false }; m.settings.clearWaiting()
        // Connected on its own account (this test used to pass only when another test had configured the database first), then ready: changing the login clears the ready flag.
        m.settings.apply { connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw" }
        m.settings.graphReady = true; m.settings.skillAdded = true
        assertEquals("There was nothing to keep.", m.keepShared("   "))
        val line = m.keepShared("Gemini said: try the 20-minute plan. " + "x".repeat(8_000))
        assertTrue(line.startsWith("Kept, and queued for Gemini"), line)
        assertEquals(1, graph.calls.count { it.third && "type = 'said'" in it.first }, "saved as said")
        val item = m.settings.waiting().single()
        assertTrue(item.text.length <= D.SHARED_MAX_CHARS, "cut to the limit: ${item.text.length}")
        assertTrue("shared from another app" in item.why, item.why)
        assertFalse(m.settings.waiting().isEmpty())
    }

    // ---- 13/3: Gemini web

    @Test fun theWebStepsGoPageAccountTaskTypeAndSend() {
        assertEquals(emptyList(), D.planWeb(hasPrompt = false, checkAccount = true), "nothing to type")
        assertEquals(listOf(D.Step.WAIT_PAGE, D.Step.CHECK_ACCOUNT, D.Step.SWITCH_TASK, D.Step.FILL, D.Step.SEND), D.planWeb(hasPrompt = true, checkAccount = true))
        assertEquals(listOf(D.Step.WAIT_PAGE, D.Step.SWITCH_TASK, D.Step.FILL, D.Step.SEND), D.planWeb(hasPrompt = true, checkAccount = false))
        val p = D.planWeb(hasPrompt = true, checkAccount = true)
        assertTrue(p.indexOf(D.Step.CHECK_ACCOUNT) < p.indexOf(D.Step.SWITCH_TASK) && p.indexOf(D.Step.SWITCH_TASK) < p.indexOf(D.Step.FILL) && p.indexOf(D.Step.WAIT_PAGE) < p.indexOf(D.Step.CHECK_ACCOUNT), "page, then account, then Task, then type")
    }

    @Test fun aWrongAccountStopsAndAnUnreadableOneStopsOnlyWhereItIsStrictAndSends() {
        val wrong = GeminiAccountCheck.verdict("me@x.com", "other@x.com")
        assertTrue(D.afterCheck(wrong, sends = false, strict = false) is D.Next.Stop, "wrong: stop, even on the web and for plain typing")
        assertTrue("did not type or send" in (D.afterCheck(wrong, true, false) as D.Next.Stop).line)
        assertTrue(D.afterCheck(GeminiAccountCheck.verdict("Me@X.com", "me@x.com"), true, true) is D.Next.Continue)
        assertTrue(D.afterCheck(GeminiAccountCheck.verdict(null, "other@x.com"), true, true) is D.Next.Continue, "no email set: nothing to compare")
        assertTrue(D.afterCheck(GeminiAccountCheck.Unknown, sends = true, strict = true) is D.Next.Stop, "strict: unreadable and sending: stop")
        assertTrue(D.afterCheck(GeminiAccountCheck.Unknown, sends = true, strict = false, web = true) is D.Next.Continue, "the web: unreadable, go on, with a note")
        assertTrue(D.afterCheck(GeminiAccountCheck.Unknown, sends = false, strict = true) is D.Next.Continue, "typing only: go on")
    }

    @Test fun theWebSummarySaysOnlyWhatWasDone() {
        val noPage = D.summary(listOf(D.Result(D.Step.WAIT_PAGE, false, "timed out")), null)
        assertTrue("could not find the Gemini page" in noPage && "typed nothing" in noPage, noPage)
        val sent = D.summary(listOf(D.Result(D.Step.FILL, true), D.Result(D.Step.SEND, true)), null)
        assertTrue("pressed send" in sent, sent)
    }

    @Test fun theHelperActsOnlyOnTheGeminiPage() {
        assertTrue(D.isGeminiPage("gemini.google.com/app", hasComposer = false))
        assertTrue(D.isGeminiPage("https://gemini.google.com/u/1/app?authuser=a%40b.com", false))
        assertFalse(D.isGeminiPage("bank.example.com", hasComposer = true), "another address, even with a box that looks like a composer")
        assertFalse(D.isGeminiPage("gemini.google.com.evil.com/app", hasComposer = true), "the whole host must match")
        assertFalse(D.isGeminiPage("evil.com/gemini.google.com", true))
        assertTrue(D.isGeminiPage(null, hasComposer = true), "address bar hidden: the composer stands in")
        assertFalse(D.isGeminiPage(null, hasComposer = false))
        assertFalse(D.isGeminiPage("   ", hasComposer = false))
    }

    // 13/6.1, 13/6.2
    @Test
    fun theAppChecksTheAccountFirstThenTypesAndSends() {
        assertEquals(
            listOf(D.Step.NEW_CHAT, D.Step.CHECK_ACCOUNT, D.Step.SWITCH_TASK, D.Step.FILL, D.Step.SEND),
            D.plan(hasPrompt = true, live = false, checkAccount = true),
        )
        assertEquals(listOf(D.Step.LIVE), D.plan(hasPrompt = true, live = true, checkAccount = true), "talk in Gemini: Live only")
    }

    @Test
    fun aWrongAccountIsSwitchedOnlyWhenAllowedAndOnlyOnce() {
        val wrong = GeminiAccountCheck.verdict("me@x.com", "other@x.com")
        assertEquals(D.Next.Switch, D.afterCheck(wrong, sends = true, strict = true, canSwitch = true))
        assertTrue(D.afterCheck(wrong, sends = true, strict = true, canSwitch = false) is D.Next.Stop, "switching off, or already tried: stop")
        assertTrue(D.afterCheck(GeminiAccountCheck.verdict("me@x.com", "me@x.com"), true, true, canSwitch = true) is D.Next.Continue)
        assertTrue(D.afterCheck(GeminiAccountCheck.Unknown, true, true, canSwitch = true) is D.Next.Stop, "unreadable is never switched blind")
    }

    // ---- 14/9.1 the mic button

    @Test fun theMicButtonOnlyTapsTheMicrophoneAndTypesNothing() {
        assertEquals(listOf(D.Step.MIC), D.plan(hasPrompt = false, live = false, checkAccount = true, mic = true), "the app: just the microphone")
        assertEquals(listOf(D.Step.LIVE), D.plan(hasPrompt = false, live = true, checkAccount = false, mic = true), "Live still means Live")
        assertEquals(listOf(D.Step.WAIT_PAGE, D.Step.MIC), D.planMicWeb(), "the web: wait for the page, then the page's dictate button")
        assertEquals(emptyList<D.Step>(), D.plan(hasPrompt = false, live = false, checkAccount = false), "without mic nothing changed for a plain open")
    }

    @Test fun theMicSummarySaysOnlyWhatWasDone() {
        assertEquals("Tapped the microphone: talk now.", D.summary(listOf(D.Result(D.Step.MIC, true)), null))
        assertEquals("I could not tap the microphone (no microphone button found): tap it yourself.", D.summary(listOf(D.Result(D.Step.MIC, false, "no microphone button found")), null))
    }


    // ---- 14/10.2 a wrong or unreadable account sends nothing

    @Test fun anUnreadableAccountInTheAppIsTypedButNeverSentTo() {
        val unknown = GeminiAccountCheck.Unknown
        val held = D.afterCheck(unknown, sends = true, strict = false)
        assertTrue(held is D.Next.TypeOnly && "I did not press send" in held.line && "send it yourself" in held.line, held.toString())
        assertTrue(D.afterCheck(unknown, sends = false, strict = false) is D.Next.Continue, "nothing sends: nothing to hold back")
        assertTrue(D.afterCheck(unknown, sends = true, strict = false, web = true) is D.Next.Continue, "on the web the address asked Google for the account")
        assertTrue(D.afterCheck(unknown, sends = true, strict = true) is D.Next.Stop, "strict still stops before typing")
        // a readable wrong account stops; a right one goes on
        val wrong = GeminiAccountCheck.verdict("me@x.com", "other@x.com")
        assertTrue(D.afterCheck(wrong, true, false) is D.Next.Stop)
        assertTrue(D.afterCheck(GeminiAccountCheck.verdict("me@x.com", "me@x.com"), true, false) is D.Next.Continue)
    }

    // ---- 54/1.1 recreate skill plan & summary

    @Test fun theSkillRecreatePlanWaitsChecksDeletesOpensFillsAndSaves() {
        assertEquals(
            listOf(D.Step.WAIT_SKILLS_PAGE, D.Step.CHECK_ACCOUNT, D.Step.DELETE_SKILL, D.Step.OPEN_CREATE_SKILL, D.Step.FILL_SKILL, D.Step.SAVE_SKILL),
            D.planRecreateSkillWeb(checkAccount = true),
        )
        assertEquals(
            listOf(D.Step.WAIT_SKILLS_PAGE, D.Step.DELETE_SKILL, D.Step.OPEN_CREATE_SKILL, D.Step.FILL_SKILL, D.Step.SAVE_SKILL),
            D.planRecreateSkillWeb(checkAccount = false),
        )
        val saved = D.summary(
            listOf(
                D.Result(D.Step.WAIT_SKILLS_PAGE, true),
                D.Result(D.Step.DELETE_SKILL, true),
                D.Result(D.Step.OPEN_CREATE_SKILL, true),
                D.Result(D.Step.FILL_SKILL, true),
                D.Result(D.Step.SAVE_SKILL, true),
            ),
            null,
        )
        assertTrue("Deleted the old skill." in saved && "saved the recreated skill" in saved, saved)

        val saveFailed = D.summary(
            listOf(
                D.Result(D.Step.DELETE_SKILL, true, "not installed"),
                D.Result(D.Step.FILL_SKILL, true),
                D.Result(D.Step.SAVE_SKILL, false, "timed out"),
            ),
            null,
        )
        assertTrue("not installed" in saveFailed && "could not save" in saveFailed && "saved the recreated skill" !in saveFailed, saveFailed)
    }

    // ---- 55/1.1 Aura Google login guard & plan

    @Test fun theAuraLoginHelperStaysStrictlyOnAuraAndGoogleAuthHosts() {
        assertEquals(listOf(D.Step.WAIT_AURA_PAGE, D.Step.AURA_SIGN_IN), D.planAuraLoginWeb())
        assertTrue(D.isAuraLoginPage("aura-mcp.eu.auth0.com/u/login?state=abc"))
        assertTrue(D.isAuraLoginPage("https://login.neo4j.com/u/login/identifier?state=xyz"))
        assertTrue(D.isAuraLoginPage("https://accounts.google.com/o/oauth2/v2/auth"))
        assertFalse(D.isAuraLoginPage("bank.example.com/login"))
        assertFalse(D.isAuraLoginPage("login.neo4j.com.evil.com"))
        assertFalse(D.isAuraLoginPage("gemini.google.com/app"))
        assertFalse(D.isAuraLoginPage(null, hasAuraUi = false))
        assertTrue(D.isAuraLoginPage(null, hasAuraUi = true))
        val done = D.summary(listOf(D.Result(D.Step.WAIT_AURA_PAGE, true), D.Result(D.Step.AURA_SIGN_IN, true)), null)
        assertEquals("Finished Aura sign-in in Chrome.", done)
    }

}
