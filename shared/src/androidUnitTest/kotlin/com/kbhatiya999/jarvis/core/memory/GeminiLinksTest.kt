package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeminiLinksTest {
    @Test fun theAccountNumberGoesAfterU() {
        assertEquals("https://gemini.google.com/u/0/apps", GeminiLinks.connectors(0))
        assertEquals("https://gemini.google.com/u/2/skills", GeminiLinks.skills(2))
        assertEquals("https://gemini.google.com/u/9/app", GeminiLinks.chat(9))
    }

    @Test fun anOutOfRangeNumberIsKeptInRange() {
        assertEquals("https://gemini.google.com/u/0/apps", GeminiLinks.connectors(-3))
        assertEquals("https://gemini.google.com/u/9/apps", GeminiLinks.connectors(40))
    }

    @Test fun theChosenAccountIsKeptAndBounded() {
        val s = Memory(Jarvis.setUp(FakePlatform()), FakeGraph(), FakeChat()).settings
        s.geminiAccount = 0
        assertEquals(0, s.geminiAccount)
        s.geminiAccount = 3; assertEquals(3, s.geminiAccount)
        s.geminiAccount = 99; assertEquals(9, s.geminiAccount)
        s.geminiAccount = -1; assertEquals(0, s.geminiAccount)
        s.geminiAccount = 0
    }

    @Test fun aiStudioCarriesTheAccountToo() {
        assertEquals("https://aistudio.google.com/api-keys?authuser=1", GeminiLinks.studioKeys(1))
        assertEquals("https://aistudio.google.com/projects?authuser=9", GeminiLinks.studioProjects(40))
    }

    @Test fun everyProviderHasAKeyPage() {
        assertEquals("https://aistudio.google.com/api-keys?authuser=2", ProviderLinks.keysPage(Provider.GEMINI, webAccount = 2), "Gemini's key page is opened as the chosen account")
        assertEquals("https://aistudio.google.com/api-keys?authuser=4", ProviderLinks.keysPage(Provider.GEMINI, PageTweak(account = 4), webAccount = 2), "unless the key has its own")
        assertEquals("https://console.groq.com/keys", ProviderLinks.keysPage(Provider.GROQ))
        assertEquals("https://openrouter.ai/settings/keys", ProviderLinks.keysPage(Provider.OPENROUTER))
        assertTrue(Provider.entries.all { ProviderLinks.keysPage(it).startsWith("https://") })
    }

    @Test fun aKeyThatStartsWrongIsRecognisedButNeverRefused() {
        assertTrue(ProviderLinks.looksRight(Provider.GROQ, " gsk_abc") && !ProviderLinks.looksRight(Provider.GROQ, "sk-or-v1-abc"))
        assertTrue(ProviderLinks.looksRight(Provider.OPENROUTER, "sk-or-v1-abc") && ProviderLinks.looksRight(Provider.GEMINI, "AIzaSy"))
        val s = Memory(Jarvis.setUp(FakePlatform()), FakeGraph(), FakeChat()).settings
        s.addKey(Provider.GROQ, "Odd", "not-a-groq-key")
        assertEquals("not-a-groq-key", s.key(Provider.GROQ), "saved anyway: the check is a hint")
    }

    @Test fun theBrowserHandOffChoiceIsKept() {
        val s = Memory(Jarvis.setUp(FakePlatform()), FakeGraph(), FakeChat()).settings
        s.handOffInBrowser = false; kotlin.test.assertFalse(s.handOffInBrowser)
        s.handOffInBrowser = true; kotlin.test.assertTrue(s.handOffInBrowser)
        s.handOffInBrowser = false
    }

    /** The rule is structural: only [GeminiLinks] may write a Gemini or AI Studio address, so none can be opened without the account number. */
    @Test fun noFileWritesAGeminiAiStudioGroqOrOpenRouterKeyAddressExceptTheLinksObjects() {
        val roots = listOf(java.io.File("src/commonMain"), java.io.File("../app/src/main"))
        val offenders = roots.filter { it.exists() }.flatMap { root ->
            root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "xml") && it.name != "GeminiLinks.kt" && it.name != "ProviderLinks.kt" }
                .filter { f -> Regex("""https?://(gemini\.google\.com|aistudio\.google\.com|console\.groq\.com|openrouter\.ai/(settings|keys))""").containsMatchIn(f.readText()) }.map { it.path }.toList()
        }
        assertEquals(emptyList(), offenders, "these build a Gemini or AI Studio address without GeminiLinks (and so without the account number)")
        assertTrue(roots.any { it.exists() }, "the sources were found")
    }
}
