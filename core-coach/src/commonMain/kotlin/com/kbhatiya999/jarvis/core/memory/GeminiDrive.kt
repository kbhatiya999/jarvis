package com.kbhatiya999.jarvis.core.memory

/**
 * 11/3: what Jarvis may do in the Gemini app after it opens it, and how it says what happened. The Android half (`GeminiAccountWatcher`) looks at one screen at a time and acts; this is the pure half:
 * the order of the steps and the words. Every sentence is about what was actually done: "sent" is only said when the Send button was found and pressed, never from hope.
 */
object GeminiDrive {
    /** How much Jarvis does for the person once the Gemini app is open. */
    enum class Mode { OFF, TYPE, SEND;
        companion object { fun of(s: String?): Mode = entries.firstOrNull { it.name.equals(s, ignoreCase = true) } ?: OFF }
    }

    enum class Step { SWITCH_TASK, FILL, SEND, LIVE, CHECK_ACCOUNT, WAIT_PAGE, WAIT_REPLY, READ_REPLY, NEW_CHAT, SPEAK, MIC, WAIT_SKILLS_PAGE, DELETE_SKILL, OPEN_CREATE_SKILL, FILL_SKILL, SAVE_SKILL, WAIT_AURA_PAGE, AURA_SIGN_IN, CHECK_SKILLS }

    /**
     * The steps for an open of the Gemini app, in order. [hasPrompt]: something would be typed (none for "just open" or "talk"); [live] starts Gemini Live instead of typing; [checkAccount] reads which account it is on.
     * 13/6.1 The account is checked **first**, before anything is typed, sent or spoken; it needs the new-chat screen (the avatar is only there), so a hand-off starts with [Step.NEW_CHAT] and goes into a new
     * chat (this replaces 11/3.4, "a chat already open takes the text"). 13/6.3 [speak]: instead of typing, start Gemini Live and say the request aloud. [readReply]: wait for the answer and read it back.
     */
    fun plan(mode: Mode, hasPrompt: Boolean, live: Boolean, checkAccount: Boolean, readReply: Boolean = false, speak: Boolean = false, mic: Boolean = false): List<Step> = buildList {
        if (live && !speak) { add(Step.LIVE); return@buildList } // "talk in Gemini": Live only, nothing typed or checked
        if (mic) { add(Step.MIC); return@buildList } // 14/9.1 the mic button: the composer's microphone only, nothing typed, checked or sent
        val acts = hasPrompt && (speak || mode != Mode.OFF)
        if (acts) { add(Step.NEW_CHAT); if (checkAccount) add(Step.CHECK_ACCOUNT) }
        when {
            acts && speak -> { add(Step.LIVE); add(Step.SPEAK) }
            acts -> {
                add(Step.SWITCH_TASK); add(Step.FILL)
                if (mode == Mode.SEND) add(Step.SEND)
                if (readReply) { add(Step.WAIT_REPLY); add(Step.READ_REPLY) }
            }
            checkAccount -> add(Step.CHECK_ACCOUNT)
        }
    }

    /**
     * 13/6.3 What "speak for me" says into Gemini Live: the person's request only. The hand-off's "(context: ...)" paragraph (ids, times) is for the skill and would be read out as noise, and the "@jarvis" mention
     * is a typing gesture, so both are dropped.
     */
    fun spokenText(prompt: String): String =
        prompt.substringBefore("(context:").trim().removePrefix("@jarvis").trim().take(SPOKEN_MAX_CHARS)

    const val SPOKEN_MAX_CHARS = 600

    /** [text] is what a step read (only `READ_REPLY`): kept out of the summary, which says only its length. */
    data class Result(val step: Step, val ok: Boolean, val note: String = "", val text: String? = null)

    /** 14/9.1 The mic button on Gemini web: wait for the page, then tap the page's dictate button. */
    fun planMicWeb(): List<Step> = listOf(Step.WAIT_PAGE, Step.MIC)

    /** 103/1.5 Reads Gemini's Skills list and compares it with the skills Jarvis knows: nothing is changed. */
    fun planCheckSkillsWeb(): List<Step> = listOf(Step.WAIT_SKILLS_PAGE, Step.CHECK_SKILLS)

    /**
     * 13/3.1 + 46/1.1 The steps for a hand-off on **Gemini web** in Chrome, in order: wait for the Gemini page, read which account it is on, switch to Task mode, put the prompt in the composer,
     * press send when chosen, then (when the person asked for the answer back) wait for the answer and read it. Nothing to do (no prompt, or typing is off) is an empty list: the page just opens.
     */
    fun planWeb(mode: Mode, hasPrompt: Boolean, checkAccount: Boolean, readReply: Boolean): List<Step> = buildList {
        if (!hasPrompt || mode == Mode.OFF) return@buildList
        add(Step.WAIT_PAGE)
        if (checkAccount) add(Step.CHECK_ACCOUNT)
        add(Step.SWITCH_TASK)
        add(Step.FILL)
        if (mode == Mode.SEND) add(Step.SEND)
        if (readReply) { add(Step.WAIT_REPLY); add(Step.READ_REPLY) }
    }

    /**
     * 54/1.1 The steps for recreating the Jarvis skill on **Gemini Skills** in Chrome: wait for the Skills page, check account when readable, delete the existing skill if installed,
     * open Create manually, fill Name, Description, and Instructions, then tap Create / Save and wait for completion.
     */
    fun planRecreateSkillWeb(checkAccount: Boolean): List<Step> = buildList {
        add(Step.WAIT_SKILLS_PAGE)
        if (checkAccount) add(Step.CHECK_ACCOUNT)
        add(Step.DELETE_SKILL)
        add(Step.OPEN_CREATE_SKILL)
        add(Step.FILL_SKILL)
        add(Step.SAVE_SKILL)
    }

    /** 55/1.1 The steps for signing into Aura Memory in Chrome via Google using the saved email. */
    fun planAuraLoginWeb(): List<Step> = listOf(Step.WAIT_AURA_PAGE, Step.AURA_SIGN_IN)

    /** What to do after the account was read. [sends]: the next steps press send (or speak), which cannot be taken back. [strict]: an unreadable account stops those (the app); on the web it does not, the address asked Google for the account. */
    sealed interface Next {
        data class Continue(val note: String? = null) : Next
        data class Stop(val line: String) : Next
        data object Switch : Next

        /** 14/10.2 The account could not be read and the person did not allow sending then: type it, never press send or speak, and say so. */
        data class TypeOnly(val line: String) : Next
    }

    /** [sendUnreadable] (14/10.2, the setting "Send even if I cannot read the account", off by default): when false an unreadable account in the app is typed into but never sent to. [canSwitch] (13/6.2, the app, the person turned switching on, not tried yet): a wrong account is switched to the right one and checked again instead of stopping. */
    fun afterCheck(verdict: GeminiAccountCheck.Verdict, sends: Boolean, strict: Boolean, web: Boolean = false, canSwitch: Boolean = false, sendUnreadable: Boolean = true): Next = when (verdict) {
        is GeminiAccountCheck.Match -> Next.Continue()
        is GeminiAccountCheck.NotSet -> Next.Continue()
        is GeminiAccountCheck.Mismatch -> if (canSwitch) Next.Switch else Next.Stop(GeminiAccountCheck.lineFor(verdict, web) + " I did not " + (if (sends) "type or send anything." else "type anything."))
        GeminiAccountCheck.Unknown ->
            if (sends && strict) Next.Stop(GeminiAccountCheck.lineFor(verdict, web) + " Because the next step sends, I did not type or send anything.")
            // 14/10.2 in the app an unreadable account is never sent to unless the person said so: it is typed, and they check the account and tap send themselves
            else if (sends && !web && !sendUnreadable) Next.TypeOnly(GeminiAccountCheck.lineFor(verdict, web) + " I did not press send or speak: check the account at the top of Gemini, then send it yourself.")
            else Next.Continue(GeminiAccountCheck.lineFor(verdict, web))
    }

    /** 13/3.2 The line the chat shows for what Gemini answered (the text is capped at [REPLY_MAX_CHARS]). */
    fun replyLine(text: String): String = "Gemini answered:\n" + text.trim().take(REPLY_MAX_CHARS)

    const val REPLY_MAX_CHARS = 6_000

    /** One honest line for what the steps came to ([results] in the order they ran; a step that never ran is absent). */
    fun summary(results: List<Result>, accountLine: String?): String {
        val by = results.associateBy { it.step }
        val parts = ArrayList<String>()
        by[Step.FILL]?.let { r ->
            val task = by[Step.SWITCH_TASK]
            parts += when {
                !r.ok -> "I could not type into Gemini (${r.note.ifBlank { "no text field found" }}): paste it yourself, it is copied."
                by[Step.SEND]?.ok == true -> "Typed it into Gemini and pressed send."
                by[Step.SEND] != null -> "Typed it into Gemini, but I could not press send (${by.getValue(Step.SEND).note.ifBlank { "no Send button found" }}): tap send yourself."
                else -> "Typed it into Gemini: read it and tap send."
            }
            if (task != null && !task.ok && r.ok) parts += "I could not switch to Task (${task.note.ifBlank { "not found" }}), so it is in the chat as it was."
            if (task != null && task.ok && task.note.isNotBlank()) parts += task.note
        }
        by[Step.WAIT_PAGE]?.takeIf { !it.ok }?.let { parts += "I could not find the Gemini page (${it.note.ifBlank { "it did not show up" }}), so I typed nothing: paste it yourself, it is copied." }
        by[Step.WAIT_REPLY]?.takeIf { !it.ok }?.let { parts += "I stopped waiting for Gemini's answer (${it.note.ifBlank { "it did not finish" }})." }
        by[Step.READ_REPLY]?.let { parts += if (it.ok) "Read Gemini's answer (${it.text.orEmpty().length} characters)." else "I could not read Gemini's answer (${it.note.ifBlank { "nothing found" }})." }
        by[Step.NEW_CHAT]?.takeIf { !it.ok }?.let { parts += "I could not open a new Gemini chat (${it.note.ifBlank { "button not found" }})." }
        by[Step.MIC]?.let { parts += if (it.ok) "Tapped the microphone: talk now." else "I could not tap the microphone (${it.note.ifBlank { "button not found" }}): tap it yourself." }
        by[Step.LIVE]?.let { parts += if (it.ok) "Started Gemini Live." else "I could not start Gemini Live (${it.note.ifBlank { "button not found" }}): tap it yourself." }
        by[Step.SPEAK]?.let { parts += if (it.ok) "Said your request into it (${it.note.ifBlank { "done" }})." else "I could not say it into Gemini Live (${it.note.ifBlank { "no voice" }}): say it yourself, it is copied." }
        by[Step.WAIT_SKILLS_PAGE]?.takeIf { !it.ok }?.let { parts += "I could not reach the Gemini Skills page (${it.note.ifBlank { "it did not show up" }})." }
        by[Step.DELETE_SKILL]?.let { parts += if (it.ok) { if (it.note.isNotBlank()) "The old skill was not installed (${it.note})." else "Deleted the old skill." } else "I could not delete the old skill (${it.note.ifBlank { "button not found" }})." }
        by[Step.OPEN_CREATE_SKILL]?.takeIf { !it.ok }?.let { parts += "I could not open Create manually (${it.note.ifBlank { "menu not found" }})." }
        by[Step.FILL_SKILL]?.let { r ->
            parts += when {
                !r.ok -> "I could not fill the skill fields (${r.note.ifBlank { "fields not found" }}): instructions are copied to paste yourself."
                by[Step.SAVE_SKILL]?.ok == true -> "Filled Name, Description, and Instructions and saved the recreated skill."
                by[Step.SAVE_SKILL] != null -> "Filled Name, Description, and Instructions, but could not save (${by.getValue(Step.SAVE_SKILL).note.ifBlank { "Save button did not finish" }}): tap Create or Save yourself."
                else -> "Filled Name, Description, and Instructions: review and tap Create or Save."
            }
        }
        by[Step.CHECK_SKILLS]?.let { parts += it.note.ifBlank { if (it.ok) "Gemini has the skills." else "I could not read Gemini's skills." } }
        by[Step.WAIT_AURA_PAGE]?.takeIf { !it.ok }?.let { parts += "I could not reach Aura's sign-in page (${it.note.ifBlank { "it did not show up" }})." }
        by[Step.AURA_SIGN_IN]?.let { parts += if (it.ok) "Finished Aura sign-in in Chrome." else "Could not finish Aura sign-in automatically (${it.note.ifBlank { "finish in Chrome" }})." }
        accountLine?.let { parts += it }
        return parts.joinToString(" ")
    }

    /** The one place to say a handed-over text is cut: the Gemini chat box takes plenty, but a share into Jarvis keeps this many characters. */
    const val SHARED_MAX_CHARS = 6_000

    /**
     * 13/4.1 The page guard: the helper acts in a browser only while the page is Gemini: the address bar says `gemini.google.com`; when the bar is hidden (full screen, scrolled away) the Gemini composer being on
     * screen stands in for it. Anything else is ignored and never read.
     */
    fun isGeminiPage(urlBarText: String?, hasComposer: Boolean): Boolean {
        val u = urlBarText?.trim()?.lowercase()?.removePrefix("https://")?.removePrefix("http://")?.removePrefix("www.")
        if (u.isNullOrEmpty()) return hasComposer
        val host = u.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        return host == "gemini.google.com" // the whole host: "gemini.google.com.evil.com" is not it
    }

    /**
     * 55/1.1 Host guard for Aura Memory OAuth automation in Chrome: allows only Aura's Auth0 host (`*.auth0.com`), Neo4j Aura login (`login.neo4j.com` / `auth.neo4j.com`),
     * or Google Sign-In (`accounts.google.com`). Any other host is ignored.
     */
    fun isAuraLoginPage(urlBarText: String?, hasAuraUi: Boolean = false): Boolean {
        val u = urlBarText?.trim()?.lowercase()?.removePrefix("https://")?.removePrefix("http://")?.removePrefix("www.")
        if (u.isNullOrEmpty()) return hasAuraUi
        val host = u.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        return host == "login.neo4j.com" || host == "auth.neo4j.com" || host == "accounts.google.com" ||
            (host.endsWith(".auth0.com") && host.length > ".auth0.com".length)
    }

    /**
     * 13/3.1 Knows when an answer is finished: there is text, Gemini is not still writing (its stop control is gone) and the text has not changed for [settleMs]. Feed it a snapshot every tick; it returns the
     * finished text once, else null.
     */
    class ReplyWatch(private val settleMs: Long = 3_000L) {
        private var last: String? = null
        private var since = 0L
        fun update(nowMs: Long, text: String?, busy: Boolean): String? {
            val t = text?.trim().orEmpty()
            if (t.isEmpty() || busy) { last = null; return null }
            if (t != last) { last = t; since = nowMs; return null }
            return if (nowMs - since >= settleMs) t else null
        }
    }
}
