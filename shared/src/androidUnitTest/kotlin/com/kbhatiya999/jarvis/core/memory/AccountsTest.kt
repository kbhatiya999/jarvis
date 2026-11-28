package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Google accounts (the number after /u/, for Gemini's web pages) and keys (named, with a page that opens) are two separate things. */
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

        // the Google accounts are exactly what they were, and the one in use is the same
        assertEquals(listOf("My Google account" to 2, "Work" to 1, "No key" to 3), s.webAccounts().map { it.label to it.number })
        assertEquals(1, s.geminiAccount)
        // the keys are the accounts that held one, by name, still opening AI Studio as the account they were made under
        assertEquals(listOf("Gemini key", "Work"), s.keyEntries(Provider.GEMINI).map { it.label })
        assertEquals(listOf(2, 1), s.keyEntries(Provider.GEMINI).map { it.page.account })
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

    @Test fun theGeminiKeyAndNumberFromTheFirstVersionsSurvive() {
        val h = Harness(appKey = "AIza-old")
        h.store.set("gemini_account", "2")
        val s = h.settings()
        assertEquals(2, s.geminiAccount, "the number kept before is the first Google account's")
        assertEquals("AIza-old", s.key(Provider.GEMINI)); assertEquals(listOf("Gemini key"), s.keyEntries(Provider.GEMINI).map { it.label })
        assertTrue(s.activeKey(Provider.GEMINI)!!.page.isDefault, "a key from before accounts had no account of its own, so it follows the one chosen for Gemini links")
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

    @Test fun aGoogleAccountIsOnlyABrowserNumberAndNeverTouchesAKey() {
        val h = Harness(appKey = "AIza-first")
        val s = h.settings()
        assertEquals(0, s.geminiAccount)
        val second = s.addWebAccount("Work", number = 1)
        assertEquals(1, s.geminiAccount, "every Gemini address now opens as account 1")
        assertEquals("AIza-first", h.appKey, "and the key in use did not change: accounts are not keys")
        assertEquals("AIza-first", s.key(Provider.GEMINI))
        assertEquals(GeminiLinks.chat(1), GeminiLinks.chat(s.geminiAccount))

        s.switchWebAccount(s.webAccounts().first().id)
        assertEquals(0, s.geminiAccount)

        s.geminiAccount = 4
        assertEquals(4, s.activeWebAccount().number, "setting the number edits the account in use")
        assertEquals(1, s.webAccounts().first { it.id == second.id }.number, "and only that one")
        s.geminiAccount = 99; assertEquals(GeminiLinks.MAX_ACCOUNT, s.geminiAccount)
    }

    @Test fun anAddedGoogleAccountTakesTheNextFreeNumber() {
        val s = Harness().settings()
        assertEquals(1, s.addWebAccount("Two").number)
        assertEquals(2, s.addWebAccount("Three").number)
        assertEquals("Account u/3", s.addWebAccount("").label, "a blank name is made from the number")
    }

    @Test fun theLastGoogleAccountCannotBeRemoved() {
        val s = Harness().settings()
        val only = s.activeWebAccount()
        s.removeWebAccount(only.id)
        assertEquals(1, s.webAccounts().size, "there is always one number to open Gemini as")
        val two = s.addWebAccount("Two")
        s.removeWebAccount(two.id)
        assertEquals(only.id, s.activeWebAccount().id)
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

    @Test fun theKeyPageFollowsTheGoogleAccountUnlessTheKeyHasItsOwnTweak() {
        val s = Harness().settings()
        s.geminiAccount = 3
        val plain = s.addKey(Provider.GEMINI, "Plain", "AIza-1")
        assertEquals(GeminiLinks.studioKeys(3), s.keyPage(Provider.GEMINI, plain.id), "no tweak: opens as the account chosen for Gemini links")
        val own = s.addKey(Provider.GEMINI, "Own", "AIza-2", PageTweak(account = 1))
        assertEquals(GeminiLinks.studioKeys(1), s.keyPage(Provider.GEMINI, own.id), "its own account number wins")
        assertEquals(1, s.studioAccount(), "and the key in use decides the account of AI Studio's other pages")
        s.geminiAccount = 5
        assertEquals(GeminiLinks.studioKeys(1), s.keyPage(Provider.GEMINI, own.id), "changing the Google account for links does not move a key that has its own")
        assertEquals(GeminiLinks.studioKeys(5), s.keyPage(Provider.GEMINI, plain.id))

        s.setPageTweak(Provider.GEMINI, own.id, PageTweak(url = "https://example.com/my-keys"))
        assertEquals("https://example.com/my-keys", s.keyPage(Provider.GEMINI, own.id), "an address replaces the page for any provider")
        s.setPageTweak(Provider.GEMINI, own.id, PageTweak(url = "javascript:alert(1)"))
        assertEquals(GeminiLinks.studioKeys(5), s.keyPage(Provider.GEMINI, own.id), "only an http(s) address is ever opened; anything else is dropped")
    }

    @Test fun everyProviderTakesAnAddressTweakAndTheOthersIgnoreAnAccountNumber() {
        val s = Harness().settings()
        val g = s.addKey(Provider.GROQ, "Work", "gsk-1", PageTweak(account = 7, url = "https://console.groq.com/keys?org=acme"))
        assertEquals("https://console.groq.com/keys?org=acme", s.keyPage(Provider.GROQ, g.id))
        s.setPageTweak(Provider.GROQ, g.id, PageTweak(account = 7))
        assertEquals(ProviderLinks.keysPage(Provider.GROQ), s.keyPage(Provider.GROQ, g.id), "a Google account number means nothing to Groq")
        val o = s.addKey(Provider.OPENROUTER, "Mine", "sk-or-v1-1", PageTweak(url = "https://openrouter.ai/settings/keys?team=1"))
        assertEquals("https://openrouter.ai/settings/keys?team=1", s.keyPage(Provider.OPENROUTER, o.id))
        s.setPageTweak(Provider.OPENROUTER, o.id, PageTweak())
        assertEquals(ProviderLinks.keysPage(Provider.OPENROUTER), s.keyPage(Provider.OPENROUTER, o.id), "back to the default")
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
        s.addWebAccount("Work", number = 1)
        val again = h.settings()
        assertEquals(listOf("Personal", "Work"), again.keyEntries(Provider.GROQ).map { it.label })
        assertEquals(w.id, again.activeKey(Provider.GROQ)!!.id); assertEquals("gsk-2", again.key(Provider.GROQ))
        assertEquals("https://console.groq.com/keys?x=1", again.keyPage(Provider.GROQ, w.id))
        assertEquals(1, again.geminiAccount)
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

    @Test fun aQuotaWaitNamesAnotherKeyThatIsSaved() = kotlinx.coroutines.runBlocking {
        val jarvis = com.kbhatiya999.jarvis.core.Jarvis.setUp(FakePlatform())
        val memory = Memory(jarvis, FakeGraph(), FakeChat())
        val s = memory.settings
        s.connectionMode = ConnectionMode.PASSWORD; s.neo4jUrl = "neo4j+s://x.databases.neo4j.io"; s.neo4jPassword = "pw"
        s.setKey(Provider.GEMINI, "AIza-1")
        s.addKey(Provider.GEMINI, "Other", "AIza-2", activate = false)
        s.geminiQuotaUntil = Long.MAX_VALUE
        s.powerful = true // with the toggle off a request out of quota is handed to the Gemini app instead of waiting
        val answer = memory.ask("jarvis today", Source.TEXT)
        val waiting = jarvis.conversation.messages.value.map { it.text }.lastOrNull { it.startsWith("Waiting") } // the conversation is shared by the tests
        assertTrue(waiting != null && "Gemini key \"Other\"" in waiting && "Accounts and keys" in waiting, "answer=$answer texts=${jarvis.conversation.messages.value.map { it.text }}")
        assertEquals("AIza-1", s.key(Provider.GEMINI), "it named the other key but did not switch to it")
    }
}
