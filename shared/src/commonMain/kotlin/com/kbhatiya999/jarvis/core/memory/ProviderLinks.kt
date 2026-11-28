package com.kbhatiya999.jarvis.core.memory

/**
 * Where a key's "make a key" page opens, when the person changes it. [account] is a Google account number: only Gemini's page (Google AI Studio) takes one,
 * and it opens as that account instead of the one chosen for Gemini links. [url] replaces the whole address, for any provider. Both empty: the default page.
 */
data class PageTweak(val account: Int? = null, val url: String? = null) {
    val isDefault get() = account == null && url.isNullOrBlank()

    /** Keeps only what can be used: an address must start with http:// or https://, and a number must be one Google accepts. */
    fun cleaned() = PageTweak(account?.let(GeminiLinks::clamp), url?.trim()?.takeIf { ProviderLinks.isAddress(it) })
}

/**
 * Where each provider's API key is made, and what a key looks like. Gemini's page is Google AI Studio, opened as the chosen Google account
 * ([GeminiLinks]); Groq and OpenRouter are their own consoles. A test fails if any other file writes one of these addresses by hand.
 */
object ProviderLinks {
    fun isAddress(s: String) = s.startsWith("https://") || s.startsWith("http://")

    /**
     * The page where a key for [p] is created: [tweak]'s address if it has one, else for Gemini AI Studio as [tweak]'s account or, failing that, [webAccount]
     * (the number after `/u/` chosen for Gemini links); Groq and OpenRouter have one page each.
     */
    fun keysPage(p: Provider, tweak: PageTweak = PageTweak(), webAccount: Int = 0, email: String? = null): String {
        tweak.url?.trim()?.takeIf { isAddress(it) }?.let { return it }
        return when (p) {
            Provider.GEMINI -> if (tweak.account == null && !email.isNullOrBlank()) GeminiLinks.studioKeys(GeminiLinks.Who(email, webAccount)) else GeminiLinks.studioKeys(tweak.account ?: webAccount)
            Provider.GROQ -> "https://console.groq.com/keys"
            Provider.OPENROUTER -> "https://openrouter.ai/settings/keys"
        }
    }

    /** The page where an account adds credit, for a provider whose free allowance grows with it (OpenRouter); null for the others. */
    fun creditsPage(p: Provider): String? = if (p == Provider.OPENROUTER) "https://openrouter.ai/settings/credits" else null

    /** How a key for [p] starts, to catch one pasted into the wrong provider. A hint only: it never blocks saving. */
    fun keyStart(p: Provider): String = when (p) {
        Provider.GEMINI -> "AIza"
        Provider.GROQ -> "gsk_"
        Provider.OPENROUTER -> "sk-or-v1-"
    }

    fun looksRight(p: Provider, key: String) = key.trim().startsWith(keyStart(p))

    /**
     * What to do on [p]'s page, in order, as the first-run key screen shows it (without numbers). Groq's and OpenRouter's follow what their pages ask (kb, 2026-11-28). Groq: create a
     * key, name it anything, and pick "No expiration" (a key that expires would stop Jarvis working with no warning). OpenRouter: choose Individual, Next, then copy the key
     * under "Your API key". Gemini's is the plain version. None of these pages was opened by the person who wrote this: kb gave the clicks.
     */
    fun keySteps(p: Provider): List<String> = when (p) {
        Provider.GEMINI -> listOf("Open Google AI Studio and sign in.", "Tap \"Create API key\" and copy it.", "Paste it below.")
        Provider.GROQ -> listOf(
            "Open the Groq keys page and sign in.",
            "Tap \"Create API Key\".",
            "Give it any name, and set the expiration to \"No expiration\".",
            "Create it, then copy the key (Groq shows it once).",
            "Paste it below.",
        )
        Provider.OPENROUTER -> listOf(
            "Open the OpenRouter keys page and sign in.",
            "Choose \"Individual\", then tap \"Next\".",
            "Copy the key shown below \"Your API key\".",
            "Paste it below.",
        )
    }
}
