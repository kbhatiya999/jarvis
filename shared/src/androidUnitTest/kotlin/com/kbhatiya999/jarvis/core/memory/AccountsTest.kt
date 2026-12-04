package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.Account
import dev.freellm.DailyLimit
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.PingKind
import dev.freellm.Provider

/** Keys (named, up to five per provider, with a page that opens as a Google user) and the Google users (emails, used only to open Google's websites) are two separate things. */
class AccountsTest {
    /** The app's own Gemini key, as `Jarvis.apiKey` holds it: [settings] reads it and writes it when a Gemini key is switched to. */
    private class Harness(val platform: FakePlatform = FakePlatform(), var appKey: String? = null) {
        fun settings() = MemorySettings(platform, { appKey }) { appKey = it }
        val store get() = platform.store("jarvis_memory")
    }

    @Test fun whatWasThereBeforeKeysHadNamesBecomesNamedKeysAndNothingIsLost() {
        // The layout the previous version saved: a Gemini account is a number and may hold a key; Groq's accounts are labelled keys; OpenRouter has the single slot.
        val h = Harness(appKey = "AIza-work")
        h.store.set("accounts_GEMINI", """[{"id":"a1","label":"My Google account","number":2},{"id":"a2","label":"Work","number":1},{"id":"a5","label":"No key","number":3}]""")
        h.store.set("active_GEMINI", "a2")
        h.platform.secrets.set("acct_key_GEMINI_a1", "AIza-old"); h.platform.secrets.set("acct_key_GEMINI_a2", "AIza-work")
        h.store.set("accounts_GROQ", """[{"id":"a3","label":"Personal"},{"id":"a4","label":"Work"}]""")
        h.store.set("active_GROQ", "a4")
        h.platform.secrets.set("acct_key_GROQ_a3", "gsk-personal"); h.platform.secrets.set("acct_key_GROQ_a4", "gsk-work")
        h.platform.secrets.set("openrouter_key", "or-old")
        h.store.set("acct_seq", "5")
        val s = h.settings()

        // the keys are the accounts that held one, by name; the browser numbers they carried are dropped (a Google user is an email now)
        assertEquals(listOf("Gemini key", "Work"), s.keyEntries(Provider.GEMINI).map { it.label })
        assertTrue(s.keyEntries(Provider.GEMINI).all { it.page.isDefault }, "no number is kept on a key")
        assertEquals("AIza-work", s.key(Provider.GEMINI)); assertEquals("Work", s.activeKey(Provider.GEMINI)!!.label)
        assertEquals("AIza-old", s.keyValue(Provider.GEMINI, "a1"))
        assertEquals(listOf("Personal", "Work"), s.keyEntries(Provider.GROQ).map { it.label }); assertEquals("gsk-work", s.key(Provider.GROQ))
        assertEquals(listOf("Key 1"), s.keyEntries(Provider.OPENROUTER).map { it.label }); assertEquals("or-old", s.key(Provider.OPENROUTER))
        assertNull(h.platform.secrets.get("openrouter_key"), "the old single slot is emptied: the key lives on a named key now")
        assertNull(h.store.get("accounts_GROQ"), "and the old list is gone, not read twice")
        assertEquals(setOf(Provider.GEMINI, Provider.GROQ, Provider.OPENROUTER), s.keys)
        // reading again, and from a fresh object, changes nothing
        val again = h.settings()
        assertEquals(s.keyEntries(Provider.GROQ), again.keyEntries(Provider.GROQ)); assertEquals("gsk-work", again.key(Provider.GROQ))
    }

    @Test fun theGeminiKeyFromTheFirstVersionsSurvivesAndTheOldNumberIsIgnored() {
        val h = Harness(appKey = "AIza-old")
        h.store.set("gemini_account", "2")
        h.store.set("google_email", "me@x.io")
        val s = h.settings()
        assertEquals("AIza-old", s.key(Provider.GEMINI)); assertEquals(listOf("Gemini key"), s.keyEntries(Provider.GEMINI).map { it.label })
        assertTrue(s.activeKey(Provider.GEMINI)!!.page.isDefault, "a key from before has no Google user of its own, so it follows the default")
        assertEquals("https://aistudio.google.com/api-keys?authuser=me%40x.io", s.keyPage(Provider.GEMINI), "the email that was given still opens the page; the number never does")
        assertEquals(listOf("me@x.io"), s.googleEmails())
    }

    @Test fun twoKeysForAProviderAreKeptApartAndSwitched() {
        val s = Harness().settings()
        assertNull(s.key(Provider.GROQ)); assertTrue(s.keyEntries(Provider.GROQ).isEmpty())
        val personal = s.addKey(Provider.GROQ, "Personal", "gsk-personal")
        val work = s.addKey(Provider.GROQ, "Work", "gsk-work")
        assertEquals("gsk-work", s.key(Provider.GROQ), "the one just added is in use")
        s.useKey(Provider.GROQ, personal.id)
        assertEquals("gsk-personal", s.key(Provider.GROQ))
        assertEquals(listOf("Personal", "Work"), s.keyEntries(Provider.GROQ).map { it.label })
        assertTrue(s.keyEntries(Provider.GROQ).all { it.hasKey })
        assertNull(s.key(Provider.OPENROUTER), "the other provider is untouched by any of it")

        s.setKeySecret(Provider.GROQ, work.id, "gsk-work-2")
        assertEquals("gsk-personal", s.key(Provider.GROQ), "replacing the other key's secret does not change the one in use")
        s.useKey(Provider.GROQ, work.id); assertEquals("gsk-work-2", s.key(Provider.GROQ))
        s.renameKey(Provider.GROQ, work.id, "Office"); assertEquals("Office", s.activeKey(Provider.GROQ)!!.label)
        assertEquals("Key 3", s.addKey(Provider.GROQ, "", "gsk-3", activate = false).label, "a blank name is made from the count")
    }

    @Test fun removingTheKeyInUseMovesToAnotherAndRemovingTheLastLeavesNone() {
        val s = Harness().settings()
        val a = s.addKey(Provider.OPENROUTER, "A", "k-a"); val b = s.addKey(Provider.OPENROUTER, "B", "k-b")
        s.removeKey(Provider.OPENROUTER, b.id)
        assertEquals(a.id, s.activeKey(Provider.OPENROUTER)!!.id); assertEquals("k-a", s.key(Provider.OPENROUTER))
        s.removeKey(Provider.OPENROUTER, a.id)
        assertNull(s.activeKey(Provider.OPENROUTER)); assertNull(s.key(Provider.OPENROUTER)); assertFalse(Provider.OPENROUTER in s.keys)
    }

    @Test fun googleUsersAreEmailsAndNeverTouchAKey() {
        val h = Harness(appKey = "AIza-first")
        val s = h.settings()
        assertEquals(emptyList(), s.googleEmails()); assertNull(s.webEmail())
        assertFalse(s.addGoogleEmail("not an email")); assertEquals(emptyList(), s.googleEmails())
        assertTrue(s.addGoogleEmail("Me@X.io")); assertEquals("me@x.io", s.webEmail(), "the first one is the default, lower-cased")
        assertTrue(s.addGoogleEmail("work@x.io")); assertEquals("me@x.io", s.webEmail(), "a second does not take the default")
        assertEquals(listOf("me@x.io", "work@x.io"), s.googleEmails())
        s.googleEmail = "work@x.io"; assertEquals(listOf("work@x.io", "me@x.io"), s.googleEmails(), "the default is first")
        assertEquals("AIza-first", h.appKey, "and the key in use did not change: a Google user is not a key")
        assertEquals(GeminiLinks.chat("work@x.io"), GeminiLinks.chat(s.webEmail()))
        s.googleEmail = "typed@x.io"; assertTrue("typed@x.io" in s.googleEmails(), "an email typed anywhere joins the list")
    }

    @Test fun aKeyPicksItsGoogleUserAndTheWebsiteOpensAsThem() {
        val s = Harness().settings()
        s.addGoogleEmail("me@x.io"); s.addGoogleEmail("work@x.io")
        val plain = s.addKey(Provider.GEMINI, "Plain", "AIza-1")
        assertEquals(GeminiLinks.studioKeys("me@x.io"), s.keyPage(Provider.GEMINI, plain.id), "no choice: the default user")
        val own = s.addKey(Provider.GEMINI, "Own", "AIza-2", PageTweak(email = "work@x.io"))
        assertEquals(GeminiLinks.studioKeys("work@x.io"), s.keyPage(Provider.GEMINI, own.id), "its own user wins")
        assertEquals("work@x.io", s.studioEmail(), "and the key in use decides who AI Studio's other pages open as")
        assertEquals("work@x.io", s.keyEmail(Provider.GEMINI, own.id)); assertEquals("me@x.io", s.keyEmail(Provider.GEMINI, plain.id))
        s.setPageTweak(Provider.GEMINI, plain.id, PageTweak(email = "work@x.io")); assertEquals("work@x.io", s.keyEmail(Provider.GEMINI, plain.id), "chosen from the dropdown")
        s.setPageTweak(Provider.GEMINI, plain.id, PageTweak(email = "not-an-email")); assertEquals("me@x.io", s.keyEmail(Provider.GEMINI, plain.id), "a bad one is dropped")

        s.setPageTweak(Provider.GEMINI, own.id, PageTweak(url = "https://example.com/my-keys"))
        assertEquals("https://example.com/my-keys", s.keyPage(Provider.GEMINI, own.id), "an address replaces the page for any provider")
        s.setPageTweak(Provider.GEMINI, own.id, PageTweak(email = "work@x.io", url = "javascript:alert(1)"))
        assertEquals(GeminiLinks.studioKeys("work@x.io"), s.keyPage(Provider.GEMINI, own.id), "only an http(s) address is ever opened; anything else is dropped")
    }

    @Test fun removingAGoogleUserReturnsItsKeysToTheDefault() {
        val s = Harness().settings()
        s.addGoogleEmail("me@x.io"); s.addGoogleEmail("work@x.io")
        val k = s.addKey(Provider.GEMINI, "Work", "AIza-1", PageTweak(email = "work@x.io", url = "https://example.com/k"))
        s.removeGoogleEmail("work@x.io")
        assertEquals(listOf("me@x.io"), s.googleEmails())
        assertNull(s.keyEntries(Provider.GEMINI).single { it.id == k.id }.page.email, "the key follows the default again")
        assertEquals("https://example.com/k", s.keyEntries(Provider.GEMINI).single().page.url, "its address is kept")
        s.removeGoogleEmail("me@x.io")
        assertEquals(emptyList(), s.googleEmails()); assertNull(s.webEmail())
    }

    @Test fun onlyGeminisPageTakesAGoogleUser() {
        val s = Harness().settings()
        s.addGoogleEmail("me@x.io")
        val g = s.addKey(Provider.GROQ, "Work", "gsk-1", PageTweak(email = "work@x.io", url = "https://console.groq.com/keys?org=acme"))
        assertEquals("https://console.groq.com/keys?org=acme", s.keyPage(Provider.GROQ, g.id))
        s.setPageTweak(Provider.GROQ, g.id, PageTweak(email = "work@x.io"))
        assertEquals(ProviderLinks.keysPage(Provider.GROQ), s.keyPage(Provider.GROQ, g.id), "a Google user means nothing to Groq")
        val o = s.addKey(Provider.OPENROUTER, "Mine", "sk-or-v1-1", PageTweak(url = "https://openrouter.ai/settings/keys?team=1"))
        assertEquals("https://openrouter.ai/settings/keys?team=1", s.keyPage(Provider.OPENROUTER, o.id))
        s.setPageTweak(Provider.OPENROUTER, o.id, PageTweak())
        assertEquals(ProviderLinks.keysPage(Provider.OPENROUTER), s.keyPage(Provider.OPENROUTER, o.id), "back to the default")
    }

    @Test fun atMostFiveKeysPerProvider() {
        val s = Harness().settings()
        repeat(MAX_KEYS) { assertTrue(s.canAddKey(Provider.GROQ), "key ${it + 1}"); s.addKey(Provider.GROQ, "Account ${it + 1}", "gsk-$it", activate = false) }
        assertFalse(s.canAddKey(Provider.GROQ)); assertEquals(5, s.keyEntries(Provider.GROQ).size)
        assertTrue(runCatching { s.addKey(Provider.GROQ, "Sixth", "gsk-6") }.isFailure, "a sixth is refused")
        assertTrue(s.canAddKey(Provider.GEMINI), "the cap is per provider")
        s.removeKey(Provider.GROQ, s.keyEntries(Provider.GROQ).last().id); assertTrue(s.canAddKey(Provider.GROQ))
    }

    @Test fun whenAKeyIsOutOfLimitTheNextAccountIsUsedAndTheFirstComesBackWhenItsTimeIsUp() {
        val h = Harness()
        val s = h.settings()
        val a = s.addKey(Provider.GROQ, "A", "gsk-a"); val b = s.addKey(Provider.GROQ, "B", "gsk-b", activate = false); val c = s.addKey(Provider.GROQ, "C", "gsk-c", activate = false)
        s.useKey(Provider.GROQ, a.id)
        val now = 1_000_000L
        s.restKey(Provider.GROQ, a.id, now + 60_000)
        assertEquals(b.id, s.rotateKey(Provider.GROQ, now)!!.id); assertEquals("gsk-b", s.key(Provider.GROQ))
        s.restKey(Provider.GROQ, b.id, now + 120_000)
        assertEquals(c.id, s.rotateKey(Provider.GROQ, now)!!.id, "skips the key that is resting")
        s.restKey(Provider.GROQ, c.id, now + 180_000)
        assertNull(s.rotateKey(Provider.GROQ, now), "every key is resting: nothing to switch to")
        assertEquals("gsk-c", s.key(Provider.GROQ), "and the one in use is left alone")
        assertEquals(a.id, s.rotateKey(Provider.GROQ, now + 61_000)!!.id, "the first is back once its time is up")
        s.wakeKey(Provider.GROQ, b.id); assertEquals(0L, s.keyRestUntil(Provider.GROQ, b.id, now))
        val only = Harness().settings(); only.addKey(Provider.GEMINI, "Only", "AIza-1")
        assertNull(only.rotateKey(Provider.GEMINI, now), "one key: nothing to rotate to")
    }

    @Test fun aNewKeyStartsFreshAndSwitchingLiftsWhatTheOldOneHeld() {
        val s = Harness().settings()
        val a = s.addKey(Provider.OPENROUTER, "A", "sk-or-v1-a"); s.addKey(Provider.OPENROUTER, "B", "sk-or-v1-b", activate = false)
        val m = ModelRef(Provider.OPENROUTER, "nvidia/nemotron-3-ultra-550b-a55b:free")
        s.noteModelOutcome(m, ModelOutcome(1_000L, false, PingKind.QUOTA, 100))
        s.noteFreeLimit(1_000L, DailyLimit(86_400_000L, 50))
        assertTrue(s.modelStats(m).restUntil != 0L && s.freeHeldUntil(2_000L) > 0)
        s.useKey(Provider.OPENROUTER, a.id)
        assertEquals("sk-or-v1-b", s.rotateKey(Provider.OPENROUTER, 2_000L)?.let { s.key(Provider.OPENROUTER) })
        assertEquals(0L, s.modelStats(m).restUntil, "the model that rested on the old account's limit is tried again at once")
        assertEquals(0L, s.freeHeldUntil(2_000L), "and the old account's daily hold is lifted")
    }

    @Test fun switchingTheGeminiKeyBringsItsSecretToTheAppAndLiftsTheQuotaPause() {
        val h = Harness(appKey = "AIza-1")
        val s = h.settings()
        val first = s.activeKey(Provider.GEMINI)!!
        val other = s.addKey(Provider.GEMINI, "Other", "AIza-2", activate = false)
        assertEquals("AIza-1", h.appKey, "adding a key without using it leaves the one in use alone")
        s.geminiQuotaUntil = Long.MAX_VALUE
        s.useKey(Provider.GEMINI, other.id)
        assertEquals("AIza-2", h.appKey, "the key in use is the app's key, for voice and the local models")
        assertEquals(0L, s.geminiQuotaUntil, "a different key has its own free quota")
        s.useKey(Provider.GEMINI, first.id); assertEquals("AIza-1", h.appKey)
    }

    @Test fun theFirstScreenSavesTheKeyOnTheKeyInUse() {
        val h = Harness()
        val s = h.settings()
        s.setKey(Provider.GEMINI, "AIza-typed")
        assertEquals("AIza-typed", h.appKey)
        assertEquals("AIza-typed", s.keyValue(Provider.GEMINI, s.activeKey(Provider.GEMINI)!!.id))
        s.setKey(Provider.GEMINI, "AIza-typed-2")
        assertEquals(1, s.keyEntries(Provider.GEMINI).size, "a second save replaces the key in use, it does not add one")
    }

    @Test fun whatHappenedToAKeyIsKeptByItsNameAndForgottenWithItsSecret() {
        val h = Harness()
        val s = h.settings()
        val work = s.addKey(Provider.GROQ, "Work", "gsk-1")
        assertNull(s.keyHealth(Provider.GROQ, work.id), "never used: nothing is claimed")
        s.noteKeyHealth(Provider.GROQ, work.id, false, "the key was rejected (HTTP 401)")
        assertEquals(false, s.keyHealth(Provider.GROQ, work.id)!!.ok); assertEquals("the key was rejected (HTTP 401)", s.keyHealth(Provider.GROQ, work.id)!!.note)
        val results = listOf(PingResult("m1", true, PingKind.OK, "ok", 800, 5), PingResult("m2", false, PingKind.MODEL, "gone", 90, 6))
        s.setPingResults(Provider.GROQ, work.id, results)
        assertEquals(results, h.settings().pingResults(Provider.GROQ, work.id), "the last test survives a restart")
        s.setKeySecret(Provider.GROQ, work.id, "gsk-new")
        assertNull(s.keyHealth(Provider.GROQ, work.id), "a new secret starts afresh: the old one's failure is not held against it")
        assertTrue(s.pingResults(Provider.GROQ, work.id).isEmpty())
    }

    @Test fun keysAndHealthSurviveARestart() {
        val h = Harness()
        val s = h.settings()
        s.addKey(Provider.GROQ, "Personal", "gsk-1"); val w = s.addKey(Provider.GROQ, "Work", "gsk-2", PageTweak(url = "https://console.groq.com/keys?x=1"))
        s.addGoogleEmail("work@x.io"); s.addKey(Provider.GEMINI, "Mine", "AIza-1", PageTweak(email = "work@x.io"))
        val again = h.settings()
        assertEquals(listOf("Personal", "Work"), again.keyEntries(Provider.GROQ).map { it.label })
        assertEquals(w.id, again.activeKey(Provider.GROQ)!!.id); assertEquals("gsk-2", again.key(Provider.GROQ))
        assertEquals("https://console.groq.com/keys?x=1", again.keyPage(Provider.GROQ, w.id))
        assertEquals(listOf("work@x.io"), again.googleEmails()); assertEquals("work@x.io", again.keyEntries(Provider.GEMINI).single().page.email)
        assertNotEquals(again.keyEntries(Provider.GROQ)[0].id, again.keyEntries(Provider.GROQ)[1].id)
    }

    @Test fun noKeyIsEverInTheKeyObjectsOrThePlainStore() {
        val h = Harness()
        val s = h.settings()
        s.addKey(Provider.GROQ, "Personal", "gsk-secret-123")
        assertTrue(s.keyEntries(Provider.GROQ).none { it.toString().contains("gsk-secret-123") })
        val plain = listOf("keys_GROQ", "activekey_GROQ", "health_GROQ_a1").mapNotNull { h.store.get(it) }.joinToString()
        assertFalse("gsk-secret-123" in plain, "the key is a secret, kept apart from the list of names")
    }


    /** The whole way through: a request hits a key's limit, the other account's key takes over, and the same model answers at once. */
    @Test fun aRequestThatHitsALimitIsAnsweredByTheNextAccountsKey() = kotlinx.coroutines.runBlocking {
        val jarvis = com.kbhatiya999.jarvis.core.Jarvis.setUp(FakePlatform())
        val chat = FakeChat(LlmException("Gemini: quota", status = 429, quota = true), say("Nothing today."))
        val memory = Memory(jarvis, FakeGraph(), chat).also { it.settings.inboxWall = false }
        memory.settings.offloadFirst = false; memory.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        val s = memory.settings
        s.connectionMode = ConnectionMode.PASSWORD; s.neo4jUrl = "neo4j+s://x.databases.neo4j.io"; s.neo4jPassword = "pw"
        s.setKey(Provider.GEMINI, "AIza-1")
        s.addKey(Provider.GEMINI, "Other", "AIza-2", activate = false)
        val first = s.activeKey(Provider.GEMINI)!!
        val answer = memory.ask("jarvis today", Source.TEXT)
        assertTrue(answer is Answer.Replied, "answer=$answer models=${chat.models}")
        assertEquals("Other", s.activeKey(Provider.GEMINI)!!.label, "the second account's key is in use now")
        assertEquals("AIza-2", s.key(Provider.GEMINI))
        assertTrue(s.keyRestUntil(Provider.GEMINI, first.id) > 0, "the first is put aside until its limit lifts")
        assertEquals(2, chat.models.size); assertEquals(chat.models[0], chat.models[1], "the same model was asked again, not a worse one")
        assertTrue(jarvis.conversation.messages.value.any { "out of limit for now; using \"Other\"" in it.text })
    }
}
