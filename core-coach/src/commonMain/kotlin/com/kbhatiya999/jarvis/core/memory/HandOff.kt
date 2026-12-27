package com.kbhatiya999.jarvis.core.memory

/** Where a hand-off opens Gemini (10/3.1): the web (as the Google user in the link), the Gemini app, or what the person's setting says. */
enum class GeminiTarget { DEFAULT, WEB, APP }

/** The platform's half of a hand-off: the clipboard and opening the Gemini app. Android sets one; iOS does not (iOS is on hold). */
interface HandOffHost {
    /**
     * Puts [prompt] on the clipboard and opens the Gemini app. With [interactive] false (a spoken request, a notification reply) the app is
     * not in front, so it offers an "Open Gemini" notification instead. Returns one line to tell the user.
     */
    fun handOff(prompt: String, interactive: Boolean, target: GeminiTarget = GeminiTarget.DEFAULT): String

    /** 11/3.2: opens the Gemini app and starts Gemini Live (a hands-free talk). Returns one line to tell the person. */
    fun talkInGemini(): String = "This device cannot open Gemini."

    /** 14/9.1 Opens Gemini (the app or the web, as [target] says) and taps its microphone: dictate, not Gemini Live. Returns one line to tell the person. */
    fun micInGemini(target: GeminiTarget = GeminiTarget.DEFAULT): String = "This device cannot open Gemini."

    /**
     * 16/6.2: shows "N changes ready" ([title], [text]) as a notification whose tap brings the app to the front to hand off ([Memory.handOffReady]);
     * one notification, replaced each time. Returns false when it cannot (notifications off, no platform).
     */
    fun changesReady(title: String, text: String): Boolean = false

    /** 16/6.2: takes the "N changes ready" notification away (the talks were handed off). */
    fun clearChangesReady() {}

    /** 34/1.4 Opens Gemini on the web as the chosen account and has the helper type [prompt] and press send, whatever the "Type and send" setting says (the person tapped a button that says so). Chrome, the Gemini page only, the same helper and steps as [handOff] on the web. Returns one line to tell the person. */
    fun sendOnWeb(prompt: String): String = "This device cannot open Gemini."

    /** Small Win #7: Dispatches a prompt to Gemini web with explicit [autoReturn] gating (`true` only for autonomous coach / Readiness chip handoffs). */
    fun dispatchOnWeb(prompt: String, autoReturn: Boolean = false): String = sendOnWeb(prompt)

    /** Small Win #7: Dispatches a prompt via the chosen Gemini target with explicit [autoReturn] gating. */
    fun dispatchHandOff(prompt: String, interactive: Boolean, target: GeminiTarget = GeminiTarget.DEFAULT, autoReturn: Boolean = false): String =
        handOff(prompt, interactive, target)

    /** 54/1.1 Opens Gemini Skills on the web as the chosen account and runs Accessibility automation to delete (if installed) and recreate the skill with [name], [description], and [instructions]. */
    fun recreateSkillOnWeb(name: String, description: String, instructions: String): String = "This device cannot open Gemini."

    /** 103/1.3 Recreates several skills one after another in the same Chrome page; each one's outcome is kept in the settings (`skillRecreate`), so one that fails can be run again alone. */
    fun recreateSkillsOnWeb(items: List<SkillItem>): String = "This device cannot open Gemini."

    /** 103/1.5 Opens Gemini Skills in Chrome and reads which of [names] are installed (MemorySettings.skillInGemini); changes nothing. */
    fun checkSkillsOnWeb(names: List<String>): String = "This device cannot open Gemini."

    data class SkillItem(val name: String, val description: String, val instructions: String)

    /** 36/3.1 Offers the Gemini tab instead of opening Gemini (a notification whose tap opens the tab, where the one hand-off action is); [waiting] is how many requests wait. Returns one line to tell the person. */
    fun offerTab(waiting: Int): String = "This device cannot open Gemini."

    /** Opens Gemini with nothing copied (the "Ask Gemini" button): a new chat, as the chosen Google user. Returns one line to tell the user. */
    fun openGemini(interactive: Boolean, target: GeminiTarget = GeminiTarget.DEFAULT): String = "This device cannot open Gemini."

    /** 46/1.2 Copies [prompt] to the clipboard without launching Gemini so the user can switch and paste manually. */
    fun copyOnly(prompt: String): String = "Copied to clipboard. Switch to Gemini, switch to Task mode, paste and send."

    /** 42/1.3 True when the device can auto-launch Gemini right now (unlocked, not in DND, and foreground or BAL-exempt). */
    fun canAutoLaunch(): Boolean = false

    /** 42/1.3 Releases mic, wake listener, and audio focus cleanly right before auto-launching Gemini. */
    fun prepareForLaunch() {}
}

/**
 * The prompt a hand-off copies (docs/v3/02-jarvis-skill.md section 6): the request, and a time anchor. No data, no secrets. It starts with `@jarvis`
 * because that is how the Gemini app picks a skill; the request itself is in the person's own words. What the phone already saved for this request
 * is listed, so Gemini does not write it again.
 */
object HandOff {
    /** 148/4.2 The button shown when no model here can think about a sentence. */
    const val THINK_LABEL = "Open in Gemini (needs one unlock)"

    private val QUESTION_STARTS = setOf("what", "how", "why", "should", "shall", "can", "could", "which", "when", "where", "who", "help")

    /** 148/4.2 A question, or a sentence long enough to hold more than one thought. */
    fun needsThought(words: String): Boolean {
        val said = words.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return said.size >= 6 || (said.size >= 3 && (said.first() in QUESTION_STARTS || words.trim().endsWith("?")))
    }

    /** 148/4.2 The person's words for a Gemini chat: no skill tag, so Gemini only proposes. */
    fun thinkPrompt(words: String): String =
        "Help me think this through. Only suggest: do not save, file or change anything unless I say yes.\n\n${words.trim()}"

    fun prompt(request: String, nowLocal: String, source: Source, why: String, saved: List<String> = emptyList(), captured: String? = null, talk: String? = null): String =
        "@jarvis ${withoutName(request)}\n(context: now=$nowLocal, source=${source.name.lowercase()}" +
            (if (captured == null) "" else ", captured=$captured") + (if (talk == null) "" else ", talk=$talk") + ", why handed off: $why" +
            (if (saved.isEmpty()) "" else ", already saved on the phone: ${saved.joinToString("; ")}") + ")"

    /**
     * Everything waiting for Gemini as one prompt. One item is exactly [prompt] (so a single hand-off is unchanged). Several are a numbered list in the order they were said, each
     * with its own context (what the phone captured and saved), under one `@jarvis` tag, and a context line for the whole. At most [Offload.BUNDLE_MAX_ITEMS] items and
     * [Offload.BUNDLE_MAX_CHARS] characters: [bundledCount] says how many made it, the rest wait for the next copy.
     */
    fun bundle(items: List<TrayItem>, nowLocal: String, talk: String? = null, maxItems: Int = Offload.BUNDLE_MAX_ITEMS): String {
        if (items.isEmpty()) return ""
        if (items.size == 1) items.single().let { return prompt(it.text, nowLocal, it.source, it.why, it.saved, it.captured, talk) }
        val taken = bundled(items, nowLocal, maxItems)
        return buildString {
            append("@jarvis sync my Jarvis Memory (Neo4j) via the Jarvis Memory connector (:Capture, :PhoneChange, :Event, :Note), in the order listed. Do each one in turn, and say what you did for each.\n")
            taken.forEachIndexed { i, it ->
                append("\n${i + 1}. ${withoutName(it.text)}\n   (${compactMeta(it)})")
            }
            append("\n(context: now=$nowLocal, source=bundle, items=${taken.size}" + (if (talk == null) "" else ", talk=$talk") + ")")
        }
    }

    /** Compact per-item metadata line for multi-item bundles, omitting absent fields and verbose prose. */
    private fun compactMeta(it: TrayItem): String = buildList {
        it.captured?.let { add("capture=$it") }
        add("src=${it.source.name.lowercase()}")
        val why = it.why.trim().take(80)
        if (why.isNotEmpty()) add("why=$why")
        if (it.saved.isNotEmpty()) add("saved=${it.saved.joinToString("; ")}")
    }.joinToString(", ")

    /** The items [bundle] carries: as many from the front as fit. */
    fun bundled(items: List<TrayItem>, nowLocal: String, maxItems: Int = Offload.BUNDLE_MAX_ITEMS): List<TrayItem> {
        var size = 180
        val out = ArrayList<TrayItem>()
        for (it in items) {
            val metaCost = compactMeta(it).length
            val cost = it.text.length + metaCost + 24
            if (out.size >= maxItems || (out.isNotEmpty() && size + cost > Offload.BUNDLE_MAX_CHARS)) break
            out += it; size += cost
        }
        return out
    }

    /** The request without a leading "@jarvis" or "jarvis": the prompt adds the tag itself ("jarvis brief" gives "@jarvis brief"). */
    private fun withoutName(request: String): String {
        val t = request.trim().removePrefix("@jarvis").trim()
        return if (t.startsWith("jarvis ", ignoreCase = true)) t.substring(7).trim() else t
    }

    /** The user's request inside a prompt made by [prompt] (the card only keeps the prompt). */
    fun requestOf(prompt: String): String = prompt.substringBeforeLast("\n(context:").trim().removePrefix("@jarvis").trim()

    /** Why it was handed off, from the context line of a prompt made by [prompt], or null. */
    fun whyOf(prompt: String): String? = Regex("why handed off: (.*?)(, already saved on the phone: .*)?\\)\\s*$", RegexOption.DOT_MATCHES_ALL).find(prompt)?.groupValues?.get(1)?.trim()

    /** What to tell the user after the prompt is copied. */
    const val INSTRUCTION = "Copied. In Gemini, switch to Task mode, pick @jarvis from the @ menu if needed, paste and send, then carry on there. I will keep track of it here and tell you what changed."
}

/** 38/1.1 The words of the "?" at the top of the Gemini tab: short, three lines. */
object HandOverHelp {
    const val TITLE = "How this tab works"
    val LINES = listOf(
        "Waiting is what Gemini has to sort: your talks, changes made on this phone, unsorted notes and your requests.",
        "Queue adds one more request to it, once.",
        "Hand over sends everything that waits in one go. You do not have to queue first.",
    )
}
