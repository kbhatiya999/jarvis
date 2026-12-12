package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.Provider

/** Google's websites open as the person's email (`authuser=<email>`), never as an account number (`/u/N`); the email is used for that and nothing else. */
class GeminiLinksTest {
    private val me = "you+jarvis@gmail.com"
    private val enc = "you%2Bjarvis%40gmail.com"

    @Test fun linksOpenAsTheEmail() {
        assertEquals("https://gemini.google.com/skills?authuser=$enc", GeminiLinks.skills(me))
        assertEquals("https://gemini.google.com/apps?authuser=$enc", GeminiLinks.connectors(me))
        assertEquals("https://gemini.google.com/app?authuser=$enc", GeminiLinks.chat(me))
        assertEquals("https://aistudio.google.com/api-keys?authuser=$enc", GeminiLinks.studioKeys(me))
        assertEquals("https://aistudio.google.com/projects?authuser=$enc", GeminiLinks.studioProjects(me))
    }

    @Test fun noEmailOpensTheBrowsersOwnAccountAndNeverANumber() {
        for (none in listOf(null, "", "   ", "not-an-email")) {
            assertEquals("https://gemini.google.com/app", GeminiLinks.chat(none), "$none")
            assertEquals("https://gemini.google.com/skills", GeminiLinks.skills(none))
            assertEquals("https://aistudio.google.com/api-keys", GeminiLinks.studioKeys(none))
        }
        val all = listOf(GeminiLinks.chat(me), GeminiLinks.connectors(me), GeminiLinks.skills(me), GeminiLinks.studioKeys(me), GeminiLinks.studioProjects(me), GeminiLinks.chat(null), GeminiLinks.studioKeys(null))
        assertTrue(all.none { "/u/" in it || Regex("""authuser=\d""").containsMatchIn(it) }, "no account numbers: $all")
    }

    @Test fun anEmailIsCheckedForShapeOnly() {
        for (ok in listOf("a@b.co", "you@gmail.com", "first.last+tag@work.example.org")) assertTrue(GeminiLinks.isEmail(ok), ok)
        for (bad in listOf("", "you", "you@", "@gmail.com", "you@gmail", "you@@gmail.com", "you @gmail.com", "you@gmail.")) assertTrue(!GeminiLinks.isEmail(bad), bad)
    }

    @Test fun everyProviderHasAKeyPageAndGeminisOpensAsTheKeysUser() {
        assertEquals("https://aistudio.google.com/api-keys?authuser=me%40x.io", ProviderLinks.keysPage(Provider.GEMINI, PageTweak(), "me@x.io"), "the default user")
        assertEquals("https://aistudio.google.com/api-keys?authuser=work%40x.io", ProviderLinks.keysPage(Provider.GEMINI, PageTweak(email = "work@x.io"), "me@x.io"), "unless the key has its own")
        assertEquals("https://aistudio.google.com/api-keys", ProviderLinks.keysPage(Provider.GEMINI))
        assertEquals("https://console.groq.com/keys", ProviderLinks.keysPage(Provider.GROQ, PageTweak(), "me@x.io"), "only Google's website takes the email")
        assertEquals("https://openrouter.ai/settings/keys", ProviderLinks.keysPage(Provider.OPENROUTER))
        assertTrue(Provider.entries.all { ProviderLinks.keysPage(it).startsWith("https://") })
    }

    @Test fun aKeyThatStartsWrongIsRecognisedButNeverRefused() {
        assertTrue(ProviderLinks.looksRight(Provider.GROQ, " gsk_abc") && !ProviderLinks.looksRight(Provider.GROQ, "sk-or-v1-abc"))
        assertTrue(ProviderLinks.looksRight(Provider.OPENROUTER, "sk-or-v1-abc") && ProviderLinks.looksRight(Provider.GEMINI, "AIzaSy") && ProviderLinks.looksRight(Provider.GEMINI, "AQ.Abc"))
        val s = Memory(Jarvis.setUp(FakePlatform()), FakeGraph(), FakeChat()).settings
        s.addKey(Provider.GROQ, "Odd", "not-a-groq-key")
        assertEquals("not-a-groq-key", s.key(Provider.GROQ), "saved anyway: the check is a hint")
    }

    @Test fun theBrowserHandOffChoiceIsKept() {
        val s = Memory(Jarvis.setUp(FakePlatform()), FakeGraph(), FakeChat()).settings
        assertTrue(s.handOffInBrowser, "Gemini opens in the browser unless the person chose the app")
        s.handOffInBrowser = false; assertFalse(s.handOffInBrowser)
        s.handOffInBrowser = true; assertTrue(s.handOffInBrowser)
    }

    /** The rule is structural: only [GeminiLinks] may write a Gemini or AI Studio address, so none can be opened without the Google user's email. */
    @Test fun noFileWritesAGeminiAiStudioGroqOrOpenRouterKeyAddressExceptTheLinksObjects() {
        val roots = listOf(java.io.File("src/commonMain"), AppSources.main)
        val offenders = roots.filter { it.exists() }.flatMap { root ->
            root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "xml") && it.name != "GeminiLinks.kt" && it.name != "ProviderLinks.kt" }
                .filter { f -> Regex("""https?://(gemini\.google\.com|aistudio\.google\.com|console\.groq\.com|openrouter\.ai/(settings|keys)|build\.nvidia\.com)""").containsMatchIn(f.readText()) }.map { it.path }.toList()
        }
        assertEquals(emptyList(), offenders, "these build a Gemini or AI Studio address without GeminiLinks (and so without the Google user's email)")
        assertTrue(roots.any { it.exists() }, "the sources were found")
    }

    /** The account number concept is gone from the code: no `/u/` address, no number-valued account, no `Who`. */
    @Test fun noAccountNumberIsLeftInTheCode() {
        val roots = listOf(java.io.File("src/commonMain"), AppSources.javaRoot)
        val offenders = roots.filter { it.exists() }.flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
                f.readLines().withIndex().mapNotNull { (n, line) ->
                    val t = line.trim()
                    if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")) return@mapNotNull null
                    if (Regex("""/u/\$|/u/\d|geminiAccount|WebAccount|webAccount|GeminiLinks\.Who|MAX_ACCOUNT|\bu/\$""").containsMatchIn(line)) "${f.name}:${n + 1}: $t" else null
                }
            }.toList()
        }
        assertEquals(emptyList(), offenders)
    }
}
