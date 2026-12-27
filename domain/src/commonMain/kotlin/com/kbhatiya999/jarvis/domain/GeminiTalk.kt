package com.kbhatiya999.jarvis.domain

/**
 * Pure KMP rules for W30–W33 (Talk it over with Gemini):
 * - W30: app vs web choice, installed fallback, and short plain caveats.
 * - W31: what counts as Saved, Memory updated (unrelated/uncertain bump), Not seen yet, or Cannot check.
 * - W32: one plain non-blocking setup/sign-in line naming the expected Google account.
 * - W33: coaching rules for dated items kept from or sent to Gemini (one nudge before, one next step,
 *   one "did it happen?" check after, respecting quiet hours, silence, Payment mode, containment, and privacy).
 *
 * Depends only on Kotlin stdlib and [PrivacyPolicy] inside `:domain` (iOS-safe, zero Android/Java APIs).
 */
object GeminiTalk {
    enum class Channel { APP, WEB }

    const val WEB_NOTE = "The web page cannot speak out loud."
    const val APP_NOTE = "The Gemini app cannot connect to Jarvis memory."
    /** W57/W60: Brief one-time hint before leaving for Gemini. */
    const val TYPE_FOR_REMINDER_HINT = "Type it here if you want a reminder."
    /** W60: Shown under typed words before Gemini opens once the words and ask are saved on this phone. */
    const val ASK_SAVED_LINE = "Saved on this phone. You asked for a reminder."
    const val VERDICT_SAVED = "Saved"
    const val VERDICT_NOT_SAVED = "Not saved"
    const val VERDICT_CANT_TELL = "Can't tell"
    const val WAIT_WINDOW_MS = 120_000L
    const val PENDING_EXPIRY_MS = 6 * 60 * 60_000L
    const val UNDATED_OFFER_MS = 24 * 60 * 60_000L
    const val PRE_NUDGE_LEAD_MS = 24 * 60 * 60_000L
    const val PRE_NUDGE_SHORT_LEAD_MS = 2 * 60 * 60_000L
    const val POST_ASK_DELAY_MS = 60 * 60_000L

    data class ChannelDecision(
        val chosen: Channel,
        val fallbackUsed: Boolean,
        val notice: String? = null,
        val note: String,
    )

    fun channelLabel(channel: Channel): String = when (channel) {
        Channel.APP -> "Gemini app"
        Channel.WEB -> "Gemini web"
    }

    fun otherChannel(channel: Channel): Channel = when (channel) {
        Channel.APP -> Channel.WEB
        Channel.WEB -> Channel.APP
    }

    fun channelNote(channel: Channel): String = when (channel) {
        Channel.APP -> APP_NOTE
        Channel.WEB -> WEB_NOTE
    }

    /** Normalized key for deduplicating repeated taps on the same words. */
    fun normalizeKey(words: String): String =
        words.trim().lowercase().replace(MULTI_SPACE_RE, " ")

    /** W30: Resolves the target channel, falling back to web if the Gemini app is not installed. */
    fun resolveChannel(preferred: Channel, appInstalled: Boolean): ChannelDecision = when {
        preferred == Channel.APP && !appInstalled -> ChannelDecision(
            chosen = Channel.WEB,
            fallbackUsed = true,
            notice = "The Gemini app is not installed on this phone. Opening Gemini web instead.",
            note = WEB_NOTE,
        )
        preferred == Channel.APP -> ChannelDecision(
            chosen = Channel.APP,
            fallbackUsed = false,
            notice = null,
            note = APP_NOTE,
        )
        else -> ChannelDecision(
            chosen = Channel.WEB,
            fallbackUsed = false,
            notice = null,
            note = WEB_NOTE,
        )
    }

    // ---- W31: Save verification rules

    enum class CheckAbility { CAN_CHECK, SIGNED_OUT, OFFLINE }

    enum class MemoryLinkState { SIGNED_IN, SIGNED_OUT, NOT_SET_UP }

    /**
     * W38/W35: Based on sign-in/configuration state ONLY, never database reachability
     * (so a temporary network blip never says "Memory is signed out.").
     */
    fun memoryLinkState(hasSavedConfig: Boolean, configured: Boolean): MemoryLinkState = when {
        configured -> MemoryLinkState.SIGNED_IN
        hasSavedConfig -> MemoryLinkState.SIGNED_OUT
        else -> MemoryLinkState.NOT_SET_UP
    }

    enum class SaveStatus { IDLE, WAITING, SAVED, NOT_SAVED, CANNOT_CHECK }

    data class ArrivedItem(
        val id: String,
        val title: String,
        val kindLabel: String,
        val where: String,
        val dateLabel: String? = null,
        val hasReminder: Boolean = false,
    )

    data class CheckInput(
        val active: Boolean,
        val channel: Channel,
        val baselineVersion: Long?,
        val latestVersion: Long?,
        val checkAbility: CheckAbility,
        val timedOut: Boolean,
        val words: String,
        val wordsKept: Boolean = words.isNotBlank(),
        val appInstalled: Boolean = true,
        val hasSavedMemoryConfig: Boolean = true,
        val skillAdded: Boolean = true,
        val arrivedItems: List<ArrivedItem> = emptyList(),
        val baselineCatalogueEmpty: Boolean = false,
        val startedAtMs: Long,
        val waitStartedAtMs: Long = startedAtMs,
        val nowMs: Long,
        val waitWindowMs: Long = WAIT_WINDOW_MS,
    )

    data class SaveVerdict(
        val status: SaveStatus,
        val headline: String,
        val detail: String? = null,
        val where: String? = null,
        val offerOtherChannel: Channel? = null,
        val unrelatedBumpWarning: Boolean = false,
        val signedOutNotice: Boolean = false,
        val keptMemoryNote: String? = null,
        val failureLine: String? = null,
    )

    fun isPendingExpired(startedAtMs: Long, nowMs: Long): Boolean =
        startedAtMs > 0L && nowMs - startedAtMs >= PENDING_EXPIRY_MS

    /**
     * W31 + W47 + W59 (Agreed 2026-12-25): Honest verdict after returning from Gemini.
     * - Says **"Saved"** ONLY for a live version bump, non-blank words, non-empty baseline, and
     *   strong word/title match (`Found: <name>.`).
     * - Says **"Not saved"** ONLY when the app knows it could not save (`Channel.APP`, which cannot
     *   connect to Jarvis memory).
     * - Says **"Can't tell"** whenever Jarvis cannot know: signed out / not set up, saving setup
     *   unverified (`!skillAdded`), offline, blank words or empty baseline on bump, unrelated/non-matching
     *   change, no starting version, or timed out with nothing new arrived yet.
     * - Mentions **"Your words are saved on this phone."** ONLY when `wordsKept` is true.
     */
    fun judgeSave(input: CheckInput): SaveVerdict {
        if (!input.active || isPendingExpired(input.startedAtMs, input.nowMs)) {
            return SaveVerdict(SaveStatus.IDLE, "")
        }
        val keptSuffix = if (input.wordsKept) " Your words are saved on this phone." else ""
        if (input.checkAbility == CheckAbility.SIGNED_OUT) {
            val why = if (input.hasSavedMemoryConfig) {
                "I can't check whether Gemini saved it. Memory is not signed in."
            } else {
                "I can't check whether Gemini saved it. Memory is not set up yet."
            }
            val shortMemory = if (input.hasSavedMemoryConfig) {
                "I can't check memory. Memory is not signed in."
            } else {
                "I can't check memory. Memory is not set up yet."
            }
            return SaveVerdict(
                status = SaveStatus.CANNOT_CHECK,
                headline = VERDICT_CANT_TELL,
                detail = why + keptSuffix,
                signedOutNotice = true,
                keptMemoryNote = shortMemory,
                failureLine = why + keptSuffix,
            )
        }
        if (!input.skillAdded) {
            val why = "I can't check whether Gemini saved it. Saving to memory may not be set up."
            return SaveVerdict(
                status = SaveStatus.CANNOT_CHECK,
                headline = VERDICT_CANT_TELL,
                detail = why + keptSuffix,
                keptMemoryNote = "I can't check memory. Saving to memory may not be set up.",
                failureLine = why + keptSuffix,
            )
        }
        if (input.channel == Channel.APP) {
            return SaveVerdict(
                status = SaveStatus.NOT_SAVED,
                headline = VERDICT_NOT_SAVED,
                detail = "The Gemini app cannot connect to Jarvis memory.$keptSuffix",
                offerOtherChannel = Channel.WEB,
                keptMemoryNote = "Not in memory. The Gemini app cannot connect to Jarvis memory.",
                failureLine = "The Gemini app cannot connect to Jarvis memory.$keptSuffix",
            )
        }
        if (input.checkAbility == CheckAbility.OFFLINE) {
            val why = "I can't check whether Gemini saved it while you are offline."
            return SaveVerdict(
                status = SaveStatus.CANNOT_CHECK,
                headline = VERDICT_CANT_TELL,
                detail = why + keptSuffix,
                keptMemoryNote = "I can't check memory while offline.",
                failureLine = why + keptSuffix,
            )
        }

        val bumped = input.baselineVersion != null &&
            input.latestVersion != null &&
            input.latestVersion > input.baselineVersion

        if (bumped) {
            val arrived = input.arrivedItems
            if (input.words.isBlank()) {
                val shown = if (!input.baselineCatalogueEmpty) arrived.take(3) else emptyList()
                val changedNote = if (shown.isNotEmpty()) {
                    val itemsText = shown.joinToString(", ") { formatFoundItem(it) }
                    val extra = buildString {
                        if (shown.none { it.hasReminder }) append(" ${KeptPlan.NO_REMINDER_SET}")
                        if (shown.any { !it.dateLabel.isNullOrBlank() }) append(" ${KeptPlan.NOT_ON_CALENDAR}")
                    }
                    " Changed: $itemsText.$extra"
                } else {
                    ""
                }
                return SaveVerdict(
                    status = SaveStatus.CANNOT_CHECK,
                    headline = VERDICT_CANT_TELL,
                    detail = "I can't check whether Gemini saved it. Memory changed, with nothing typed to match.$changedNote",
                    where = "Check Coming up or Working on.",
                    unrelatedBumpWarning = true,
                    keptMemoryNote = "I can't tell if this talk saved. Memory changed.",
                    failureLine = "I can't check whether Gemini saved it. Memory changed, with nothing typed to match.",
                )
            }
            if (input.baselineCatalogueEmpty) {
                return SaveVerdict(
                    status = SaveStatus.CANNOT_CHECK,
                    headline = VERDICT_CANT_TELL,
                    detail = "I can't check whether Gemini saved it. There was no earlier list to compare.$keptSuffix",
                    where = "Check Coming up or Working on.",
                    unrelatedBumpWarning = true,
                    keptMemoryNote = "I can't tell if this talk saved. No earlier list to compare.",
                    failureLine = "I can't check whether Gemini saved it. No earlier list to compare.$keptSuffix",
                )
            }
            val matched = strongMatchArrived(input.words, arrived)
            return when {
                matched.isNotEmpty() -> {
                    val names = matched.take(3).joinToString(", ") { formatFoundItem(it) }
                    val more = if (matched.size > 3) " and ${matched.size - 3} more" else ""
                    val places = matched.map { it.where }.distinct().joinToString(" and ")
                    val reminderNote = if (matched.none { it.hasReminder }) " ${KeptPlan.NO_REMINDER_SET}" else ""
                    val calendarNote = if (matched.any { !it.dateLabel.isNullOrBlank() }) " ${KeptPlan.NOT_ON_CALENDAR}" else ""
                    SaveVerdict(
                        status = SaveStatus.SAVED,
                        headline = VERDICT_SAVED,
                        detail = "Found: $names$more.$reminderNote$calendarNote",
                        where = if (places.isNotEmpty()) "See it in $places." else "See it in Coming up or Working on.",
                    )
                }
                arrived.isNotEmpty() -> {
                    val shown = arrived.take(2)
                    val other = shown.joinToString(", ") { formatFoundItem(it) }
                    val calendarNote = if (shown.any { !it.dateLabel.isNullOrBlank() }) " ${KeptPlan.NOT_ON_CALENDAR}" else ""
                    SaveVerdict(
                        status = SaveStatus.CANNOT_CHECK,
                        headline = VERDICT_CANT_TELL,
                        detail = "I can't check whether Gemini saved it. Memory changed ($other), but it didn't match this talk.$keptSuffix$calendarNote",
                        where = "Check Coming up or Working on.",
                        offerOtherChannel = fallbackChannel(input.channel, input.appInstalled),
                        unrelatedBumpWarning = true,
                        keptMemoryNote = "I can't tell if this talk saved. Memory changed ($other).$calendarNote",
                        failureLine = "I can't check whether Gemini saved it. Memory changed ($other), but it didn't match.$keptSuffix",
                    )
                }
                else -> SaveVerdict(
                    status = SaveStatus.CANNOT_CHECK,
                    headline = VERDICT_CANT_TELL,
                    detail = "I can't check whether Gemini saved it. Memory changed, but nothing matched.$keptSuffix",
                    where = "Check Coming up or Working on.",
                    unrelatedBumpWarning = true,
                    keptMemoryNote = "I can't tell if this talk saved. Memory changed.",
                    failureLine = "I can't check whether Gemini saved it. Memory changed, but nothing matched.$keptSuffix",
                )
            }
        }

        if (input.timedOut || input.nowMs - input.waitStartedAtMs >= input.waitWindowMs) {
            if (input.baselineVersion == null) {
                return SaveVerdict(
                    status = SaveStatus.CANNOT_CHECK,
                    headline = VERDICT_CANT_TELL,
                    detail = "I can't check whether Gemini saved it. No starting version to compare.$keptSuffix",
                    offerOtherChannel = fallbackChannel(input.channel, input.appInstalled),
                    keptMemoryNote = "I can't check memory. No starting version to compare.",
                    failureLine = "I can't check whether Gemini saved it. No starting version to compare.$keptSuffix",
                )
            }
            return SaveVerdict(
                status = SaveStatus.CANNOT_CHECK,
                headline = VERDICT_CANT_TELL,
                detail = "I can't check whether Gemini saved it. Nothing new arrived yet.$keptSuffix",
                offerOtherChannel = fallbackChannel(input.channel, input.appInstalled),
                keptMemoryNote = "I can't tell if it saved. Nothing new arrived yet.",
                failureLine = "I can't check whether Gemini saved it. Nothing new arrived yet.$keptSuffix",
            )
        }

        return SaveVerdict(
            status = SaveStatus.WAITING,
            headline = "Waiting to see if it saves\u2026",
            detail = "Opened in ${channelLabel(input.channel)}. Come back when you are done.",
        )
    }

    /** W59 (Agreed 2026-12-25): The one next-step button on a "Can't tell" result. */
    enum class CantTellAction { CHECK_NOW, REMIND_ANYWAY, OPEN_GEMINI }

    fun cantTellAction(
        status: SaveStatus,
        canReadMemory: Boolean,
        reminderAsked: Boolean,
    ): CantTellAction? = when {
        status != SaveStatus.CANNOT_CHECK -> null
        canReadMemory -> CantTellAction.CHECK_NOW
        reminderAsked -> CantTellAction.REMIND_ANYWAY
        else -> CantTellAction.OPEN_GEMINI
    }

    fun cantTellActionLabel(action: CantTellAction): String = when (action) {
        CantTellAction.CHECK_NOW -> "Check now"
        CantTellAction.REMIND_ANYWAY -> "Remind me anyway"
        CantTellAction.OPEN_GEMINI -> "Open Gemini"
    }

    /** W59 (Agreed 2026-12-25): Plain guidance for what to look for when opening Gemini from "Can't tell". */
    fun cantTellLookForLine(words: String): String {
        val clean = KeptPlan.shortTitle(words, 60)
        return if (clean.isNotEmpty()) {
            "Look in your Gemini chat for: \"$clean\"."
        } else {
            "Look in your recent Gemini chat to see if it saved."
        }
    }

    private fun formatFoundItem(item: ArrivedItem): String {
        val date = item.dateLabel?.takeIf { it.isNotBlank() }
        return if (date != null) "${item.title} (${item.kindLabel}, $date)" else "${item.title} (${item.kindLabel})"
    }

    private fun fallbackChannel(channel: Channel, appInstalled: Boolean): Channel? =
        otherChannel(channel).takeIf { it != Channel.APP || appInstalled }

    /**
     * Strong evidence matcher so one generic 3-letter token never produces a false "Saved":
     * - Near title match: normalized item title contains the core talk phrase (or vice versa, length >= 8), OR
     * - At least 2 distinctive shared tokens (length >= 4, excluding stop words), OR
     * - Single distinctive token of length >= 6 that accounts for >= 60% of the item's distinctive tokens.
     */
    fun strongMatchArrived(words: String, arrived: List<ArrivedItem>): List<ArrivedItem> {
        val cleanWords = normalizeKey(words)
        val talkTokens = distinctiveTokens(cleanWords)
        if (talkTokens.isEmpty() && cleanWords.length < 8) return emptyList()
        return arrived.filter { item ->
            val cleanTitle = normalizeKey(item.title)
            val phraseMatch = cleanTitle.length >= 8 && cleanWords.length >= 8 &&
                (cleanWords.contains(cleanTitle) || cleanTitle.contains(cleanWords))
            if (phraseMatch) return@filter true

            val itemTokens = distinctiveTokens(cleanTitle)
            if (itemTokens.isEmpty()) return@filter false
            val shared = itemTokens.filter { it in talkTokens }
            if (shared.size >= 2) return@filter true
            shared.size == 1 && shared[0].length >= 6 && shared.size.toDouble() / itemTokens.size.toDouble() >= 0.6
        }
    }

    private fun distinctiveTokens(text: String): Set<String> =
        text.split(NON_WORD_RE)
            .filter { it.length >= 4 && it !in STOP_WORDS }
            .toSet()

    // ---- W38: Home signed-out line timing

    /**
     * W38 (D-135): Show the signed-out / not-set-up line on My day unless Payment mode is on or it was ignored.
     * After the first Ignore it comes back on ONE calendar day only (the next day opened),
     * then stays hidden until memory signs in and later signs out again.
     */
    fun showSignedOutHomeLine(
        signedOut: Boolean,
        paymentMode: Boolean,
        todayIso: String,
        ignoredDayIso: String?,
        ignoreCount: Int,
        returnedDayIso: String? = null,
    ): Boolean {
        if (!signedOut || paymentMode) return false
        if (ignoreCount <= 0) return true
        if (ignoreCount >= 2) return false
        val day = ignoredDayIso ?: return false
        if (todayIso <= day) return false
        return returnedDayIso == null || returnedDayIso == todayIso
    }

    // ---- W35: Plain guidance before leaving for Gemini

    /**
     * W35: One short plain line before leaving for Gemini saying what to say (`@jarvis`) and
     * whether it can be saved right now, worded per channel so the Gemini app user is never told
     * to use `@jarvis` in the app to save.
     */
    fun beforeLeavingNote(
        channel: Channel?,
        checkAbility: CheckAbility,
        linkState: MemoryLinkState,
        skillAdded: Boolean,
        hasTypedWords: Boolean,
    ): String = when {
        channel == Channel.APP ->
            "The app cannot save to memory; switch to web and use @jarvis to save."
        linkState == MemoryLinkState.NOT_SET_UP ->
            "Cannot save to memory until it is set up. Once set up, start with @jarvis on the web to save."
        linkState == MemoryLinkState.SIGNED_OUT ->
            "Cannot save to memory yet. Once signed in, start with @jarvis on the web to save."
        checkAbility == CheckAbility.OFFLINE ->
            "You are offline, so I cannot check if it saves. Use @jarvis on the web once online."
        !skillAdded ->
            "Jarvis can't save to your memory yet. Once set up, start with @jarvis on the web to save."
        channel == Channel.WEB && hasTypedWords ->
            "Your words will start with @jarvis on the web. I will check when you come back."
        channel == Channel.WEB ->
            "Start with @jarvis on the web to save dates or tasks. I will check when you come back."
        else ->
            "On the web, start with @jarvis to save. The Gemini app cannot connect to Jarvis memory."
    }

    // ---- W32: Single plain non-blocking setup notice

    data class SetupNotice(
        val line: String,
        val buttonLabel: String,
        val route: String,
        val accountLine: String? = null,
    )

    /**
     * W49 + W59: Heading is strictly "Saved", "Not saved", or "Can't tell" when not kept on phone;
     * switches to "Kept on this phone" once a plan from this card is genuinely kept.
     */
    fun verdictHeadline(verdict: SaveVerdict, keptOnPhone: Boolean): String = when {
        keptOnPhone -> KeptPlan.KEPT_ON_PHONE
        verdict.status == SaveStatus.NOT_SAVED -> VERDICT_NOT_SAVED
        verdict.status == SaveStatus.CANNOT_CHECK -> VERDICT_CANT_TELL
        verdict.status == SaveStatus.SAVED -> VERDICT_SAVED
        else -> verdict.headline
    }

    /** W52 (D-138): Hides "Where it opens" / channel switching when the Gemini app is not installed. */
    fun showWhereItOpens(preferred: Channel?, appInstalled: Boolean): Boolean =
        preferred != null && appInstalled

    /** W52 (D-138): Hides try-Gemini-again on the card when memory is not set up; keeps it for offline and other cases. */
    fun showTryGeminiAgain(
        verdict: SaveVerdict,
        linkState: MemoryLinkState,
        appInstalled: Boolean,
    ): Boolean {
        val offer = verdict.offerOtherChannel ?: return false
        if (linkState == MemoryLinkState.NOT_SET_UP) return false
        return offer != Channel.APP || appInstalled
    }

    data class NoPlanPrompt(
        val hint: String,
        val confirmQuestion: String,
        val keepLabel: String,
        val closeLabel: String,
    )

    /** W52 (D-138): Explains what "No plan to keep" does when words are typed, so nothing is lost by a slip. */
    fun noPlanPrompt(hasSavedPlan: Boolean): NoPlanPrompt = if (hasSavedPlan) {
        NoPlanPrompt(
            hint = "No plan to keep closes without saving changes (asks first).",
            confirmQuestion = "Close without saving these changes? Your saved plan stays on this phone.",
            keepLabel = "Keep editing",
            closeLabel = "Close card",
        )
    } else {
        NoPlanPrompt(
            hint = "No plan to keep closes without saving (asks first).",
            confirmQuestion = "Throw away what you typed and close? Nothing will be kept on this phone.",
            keepLabel = "Keep typing",
            closeLabel = "Throw away and close",
        )
    }

    /**
     * W49 + W52: Short, honest memory truth lines shown BELOW the kept plan on the result card.
     * Drops the Google account line while memory is not set up.
     */
    fun keptCardMemoryLines(
        verdict: SaveVerdict,
        keptOnPhone: Boolean,
        setupNotice: SetupNotice?,
        linkState: MemoryLinkState,
    ): List<String> {
        if (!keptOnPhone) return emptyList()
        if (linkState == MemoryLinkState.NOT_SET_UP) {
            return listOf("Gemini cannot see this plan.")
        }
        return buildList {
            verdict.keptMemoryNote?.takeIf { it.isNotBlank() }?.let { add(it) }
            setupNotice?.accountLine?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }

    /** W48: Removes "Gemini is open." / "Opening Gemini…" text from result cards once back in Jarvis. */
    fun cleanReturnNotice(notice: String?): String? {
        if (notice.isNullOrBlank()) return null
        val cleaned = notice
            .replace(GEMINI_OPEN_RE, "")
            .replace(OPENING_GEMINI_RE, "")
            .replace(MULTI_SPACE_RE, " ")
            .trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    /**
     * W32 + W34 + W48: One plain sentence naming what needs sign-in/setup and why the Google account matters.
     * Only says words/dates are kept when something was stored.
     */
    fun setupNotice(
        memorySignedIn: Boolean,
        memoryConfigured: Boolean,
        skillAdded: Boolean,
        expectedEmail: String?,
        wordsKept: Boolean = false,
        datesKept: Boolean = false,
        hasSavedMemoryConfig: Boolean = true,
    ): SetupNotice? {
        val cleanEmail = expectedEmail?.trim()?.takeIf { it.isNotEmpty() }
        val accountPart = if (cleanEmail != null) {
            "Use $cleanEmail in Gemini so it connects to the same memory."
        } else {
            "Pick a Google account in Gemini settings so it connects to your memory."
        }
        val keptPart = when {
            wordsKept && datesKept -> " Your words and dates are kept on this phone meanwhile."
            wordsKept -> " Your words are kept on this phone meanwhile."
            else -> ""
        }
        val linkState = memoryLinkState(
            hasSavedConfig = hasSavedMemoryConfig,
            configured = memoryConfigured && memorySignedIn,
        )
        return when {
            linkState == MemoryLinkState.NOT_SET_UP -> SetupNotice(
                line = "Memory is not set up yet. $accountPart$keptPart",
                buttonLabel = "Set up memory",
                route = "memory",
                accountLine = null,
            )
            linkState == MemoryLinkState.SIGNED_OUT -> SetupNotice(
                line = "Memory is not signed in. $accountPart$keptPart",
                buttonLabel = "Sign in to memory",
                route = "memory",
                accountLine = accountPart,
            )
            !skillAdded -> SetupNotice(
                line = "Jarvis can't save to your memory yet. $accountPart$keptPart",
                buttonLabel = "Set up saving",
                route = "set-gemini",
                accountLine = accountPart,
            )
            cleanEmail == null -> SetupNotice(
                line = "No Google account is chosen yet.$keptPart",
                buttonLabel = "Choose account",
                route = "set-gemini",
                accountLine = "No Google account is chosen yet.",
            )
            else -> null
        }
    }

    // ---- W33: Coaching rules for kept words and arrived memory items

    data class CoachItem(
        val id: String,
        val title: String,
        val dueMs: Long?,
        val nextStep: String? = null,
        val fromMemory: Boolean = false,
        val aboutId: String? = null,
        val visibility: String = "normal",
        val contained: Boolean = false,
        val preNudgeAtMs: Long? = null,
        /** True once the pre-nudge notification has fired (so the OS alarm never fires twice). */
        val preNudgeSent: Boolean = false,
        val postAskAtMs: Long? = null,
        /** True once the post-ask notification has fired (so the OS alarm never fires twice). */
        val postAskSent: Boolean = false,
        val answer: String? = null, // "yes", "not_yet", "not_doing", "no_remind"
        val remindersAnnounced: Boolean = false,
        val remindersUndone: Boolean = false,
        val createdMs: Long = 0L,
        /** Separate from [preNudgeSent]: tapping/swiping the notification keeps the card visible until dismissed. */
        val preNudgeDismissed: Boolean = false,
        /** True for items that arrived from memory so we ask "Remind me?" before arming alarms. */
        val needsConfirm: Boolean = false,
        /** Non-null when notifications are off, channel is muted, or scheduling failed. */
        val armError: String? = null,
        /** D-139 (W56): Person-chosen reminder level. Older stored items decode as [KeptPlan.ReminderLevel.ONCE]. */
        val level: KeptPlan.ReminderLevel = KeptPlan.ReminderLevel.ONCE,
        /** D-139: Number of "Keep until done" repeats already sent for the current chosen time (0..2). */
        val repeatCount: Int = 0,
        /** D-139: Epoch ms of the first fire for the current chosen time (anchors +10m and +30m repeats). */
        val repeatBaseMs: Long? = null,
        /** D-139: Persisted epoch ms of the next pending repeat alarm so repeats survive reboot. */
        val pendingRepeatAtMs: Long? = null,
        /** W57 (Blocker 3): When this item was answered, stopped, refused, done, or closed. Null on older records. */
        val answeredAtMs: Long? = null,
        /** 145/40.130 True when the person opted in ("Yes, once") to one silent next-morning bill follow-up. */
        val billFollowUp: Boolean = false,
        /** 145/40.130 True once the single bill follow-up notice has been posted (never sent twice). */
        val billFollowUpSent: Boolean = false,
        /** 145/40.130 Persisted epoch ms when the next-morning bill notice is scheduled (after quiet hours). */
        val billFollowUpAtMs: Long? = null,
        /** 145/40.130 Epoch ms when the reminder last rang (anchors the morning-after follow-up). */
        val billLastRangAtMs: Long? = null,
    )

    data class CoachContext(
        val nowMs: Long,
        val paymentMode: Boolean,
        val silenced: Boolean,
        val quietHours: Boolean,
    )

    sealed interface CoachDecision {
        data object Silent : CoachDecision
        data object OfferDatePick : CoachDecision
        data class AskRemind(
            val itemId: String,
            val title: String,
            val dueMs: Long,
            val remindAtMs: Long? = null,
        ) : CoachDecision
        data class ShowPreNudge(
            val itemId: String,
            val title: String,
            val nextStep: String,
            val sensitive: Boolean,
        ) : CoachDecision
        data class ShowPostAsk(
            val itemId: String,
            val title: String,
            val question: String,
            val sensitive: Boolean,
        ) : CoachDecision
    }

    /**
     * Chooses a single pre-nudge time before [dueMs], moved past quiet hours via [adjustOutOfQuiet].
     * Returns null if too close, past, or moving past quiet hours would push it to/after [dueMs].
     */
    fun planPreNudgeMs(
        dueMs: Long,
        nowMs: Long,
        adjustOutOfQuiet: (Long) -> Long = { it },
    ): Long? {
        val remaining = dueMs - nowMs
        val raw = when {
            remaining <= 15 * 60_000L -> return null
            remaining > 36 * 60 * 60_000L -> dueMs - PRE_NUDGE_LEAD_MS
            remaining > 3 * 60 * 60_000L -> dueMs - PRE_NUDGE_SHORT_LEAD_MS
            else -> nowMs + remaining / 2L
        }
        val adjusted = adjustOutOfQuiet(raw)
        return adjusted.takeIf { it > nowMs && it < dueMs }
    }

    /** Single check-in time after [dueMs] (1 hour later), moved past quiet hours via [adjustOutOfQuiet]. */
    fun planPostAskMs(
        dueMs: Long,
        adjustOutOfQuiet: (Long) -> Long = { it },
    ): Long = adjustOutOfQuiet(dueMs + POST_ASK_DELAY_MS)

    /** Rule-based one next step with zero model calls. */
    fun extractNextStep(words: String, fallbackTitle: String): String {
        val firstLine = words
            .split(CLAUSE_SPLIT_RE)
            .map { it.trim().replace(LEADING_BULLET_RE, "").trim() }
            .firstOrNull { it.length >= 4 }
        val chosen = (firstLine ?: fallbackTitle.trim()).take(100)
        return if (chosen.isNotBlank()) chosen else "Review this item"
    }

    /**
     * W44: Single reminder time for an item (at most ONE reminder per thing).
     * If the person explicitly chose [chosenAtMs] in the future, uses that (moved past quiet hours).
     * Otherwise plans one time before [dueMs]. Never schedules a second post-due reminder.
     */
    fun singleReminderTimeMs(
        dueMs: Long,
        nowMs: Long,
        chosenAtMs: Long? = null,
        adjustOutOfQuiet: (Long) -> Long = { it },
    ): Long? {
        if (chosenAtMs != null) {
            return if (chosenAtMs > nowMs) adjustOutOfQuiet(chosenAtMs).takeIf { it > nowMs } else null
        }
        return planPreNudgeMs(dueMs, nowMs, adjustOutOfQuiet)
    }

    /**
     * Pure coaching decision for one item (W33 + W44):
     * - Already answered, stopped, or undated -> [CoachDecision.Silent] (no "Pick a date" card for undated plans).
     * - Payment mode, silence, quiet hours, or held/closed parent containment -> [CoachDecision.Silent].
     * - Awaiting confirmation -> [CoachDecision.AskRemind] only when a future reminder time is stated.
     * - At most ONE reminder per item ([CoachDecision.ShowPreNudge]) while active and in window.
     * - Never piles up past/overdue reminders and never uses "missed".
     */
    fun decideCoach(item: CoachItem, ctx: CoachContext): CoachDecision {
        if (item.answer != null || item.remindersUndone) return CoachDecision.Silent
        val due = item.dueMs ?: return CoachDecision.Silent
        if (ctx.paymentMode || ctx.silenced || ctx.quietHours || item.contained) return CoachDecision.Silent
        val preAt = item.preNudgeAtMs
        if (item.needsConfirm) {
            if (ctx.nowMs >= due || preAt == null || preAt <= ctx.nowMs) return CoachDecision.Silent
            return CoachDecision.AskRemind(item.id, item.title, due, preAt)
        }
        val sensitive = PrivacyPolicy.isSensitive(item.visibility, item.title)

        if (!item.preNudgeDismissed && preAt != null && ctx.nowMs >= preAt) {
            val activeWindow = ctx.nowMs < due || (preAt >= due && ctx.nowMs - preAt < UNDATED_OFFER_MS)
            if (activeWindow) {
                return CoachDecision.ShowPreNudge(
                    itemId = item.id,
                    title = item.title,
                    nextStep = item.nextStep?.takeIf { it.isNotBlank() } ?: extractNextStep(item.title, item.title),
                    sensitive = sensitive,
                )
            }
        }

        return CoachDecision.Silent
    }

    /**
     * Keeps every item whose reminder is still pending (never trimmed!), plus the newest [maxInactive]
     * finished/inactive items.
     */
    fun trimCoachItems(items: List<CoachItem>, maxInactive: Int = 30): List<CoachItem> {
        val (pending, inactive) = items.partition { item ->
            val pendingInitial = item.preNudgeAtMs != null &&
                !item.preNudgeSent &&
                !item.remindersUndone &&
                item.answer == null
            val pendingRepeat = KeptPlan.hasScheduledRepeat(
                level = item.level,
                pendingRepeatAtMs = item.pendingRepeatAtMs,
                repeatCount = item.repeatCount,
                remindersUndone = item.remindersUndone,
                preNudgeDismissed = item.preNudgeDismissed,
                answer = item.answer,
            )
            val pendingBill = item.billFollowUp && !item.billFollowUpSent && !item.remindersUndone && item.answer == null
            pendingInitial || pendingRepeat || pendingBill
        }
        return (pending + inactive.sortedByDescending { it.createdMs }.take(maxInactive))
            .sortedByDescending { it.createdMs }
    }

    /**
     * Ring-time notification check (W44): at most ONE reminder alarm per item.
     * Post-due (`isAfter == true`) alarms are disabled so nothing rings twice.
     */
    fun canFireAlarm(item: CoachItem, ctx: CoachContext, isAfter: Boolean): Boolean {
        if (isAfter) return false
        val due = item.dueMs ?: return false
        val preAt = item.preNudgeAtMs ?: return false
        if (item.answer != null || item.remindersUndone || item.needsConfirm) return false
        if (ctx.paymentMode || ctx.silenced || ctx.quietHours || item.contained) return false
        if (item.preNudgeSent || item.preNudgeDismissed) return false
        return preAt >= due || ctx.nowMs < due
    }

    /**
     * D-139: Ring-time check for a "Keep until done" repeat buzz (at most [KeptPlan.MAX_KEEP_REPEATS] per chosen time).
     */
    fun canFireRepeat(item: CoachItem, ctx: CoachContext): Boolean {
        if (!KeptPlan.hasScheduledRepeat(
                level = item.level,
                pendingRepeatAtMs = item.pendingRepeatAtMs,
                repeatCount = item.repeatCount,
                remindersUndone = item.remindersUndone,
                preNudgeDismissed = item.preNudgeDismissed,
                answer = item.answer,
            )
        ) return false
        if (item.needsConfirm) return false
        if (ctx.paymentMode || ctx.silenced || ctx.quietHours || item.contained) return false
        return true
    }

    /** Lock-screen-safe preview reusing [PrivacyPolicy]. */
    fun lockScreenPreview(item: CoachItem, isAfter: Boolean): PrivacyPolicy.LockScreenPreview =
        PrivacyPolicy.lockScreenPreview(
            sensitive = PrivacyPolicy.isSensitive(item.visibility, item.title),
            ordinaryTitle = "Reminder",
            ordinaryText = "Unlock to see details",
        )

    /** Pure stdlib tab-escaped encoding for [CoachItem] persistence (no serialization dependency). */
    fun encodeCoachItems(items: List<CoachItem>): String = items.joinToString("\n") { item ->
        listOf(
            esc(item.id),
            esc(item.title),
            item.dueMs?.toString().orEmpty(),
            esc(item.nextStep.orEmpty()),
            if (item.fromMemory) "1" else "0",
            esc(item.aboutId.orEmpty()),
            esc(item.visibility),
            if (item.contained) "1" else "0",
            item.preNudgeAtMs?.toString().orEmpty(),
            if (item.preNudgeSent) "1" else "0",
            item.postAskAtMs?.toString().orEmpty(),
            if (item.postAskSent) "1" else "0",
            esc(item.answer.orEmpty()),
            if (item.remindersAnnounced) "1" else "0",
            if (item.remindersUndone) "1" else "0",
            item.createdMs.toString(),
            if (item.preNudgeDismissed) "1" else "0",
            if (item.needsConfirm) "1" else "0",
            esc(item.armError.orEmpty()),
            item.level.key,
            item.repeatCount.coerceIn(0, KeptPlan.MAX_KEEP_REPEATS).toString(),
            item.repeatBaseMs?.toString().orEmpty(),
            item.pendingRepeatAtMs?.toString().orEmpty(),
            item.answeredAtMs?.toString().orEmpty(),
            if (item.billFollowUp) "1" else "0",
            if (item.billFollowUpSent) "1" else "0",
            item.billFollowUpAtMs?.toString().orEmpty(),
            item.billLastRangAtMs?.toString().orEmpty(),
        ).joinToString("\t")
    }

    fun decodeCoachItems(raw: String): List<CoachItem> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val p = line.split('\t')
            if (p.size < 16) return@mapNotNull null
            val id = unesc(p[0])
            if (id.isEmpty()) return@mapNotNull null
            CoachItem(
                id = id,
                title = unesc(p[1]),
                dueMs = p[2].toLongOrNull(),
                nextStep = unesc(p[3]).takeIf { it.isNotEmpty() },
                fromMemory = p[4] == "1",
                aboutId = unesc(p[5]).takeIf { it.isNotEmpty() },
                visibility = unesc(p[6]).ifEmpty { "normal" },
                contained = p[7] == "1",
                preNudgeAtMs = p[8].toLongOrNull(),
                preNudgeSent = p[9] == "1",
                postAskAtMs = p[10].toLongOrNull(),
                postAskSent = p[11] == "1",
                answer = unesc(p[12]).takeIf { it.isNotEmpty() },
                remindersAnnounced = p[13] == "1",
                remindersUndone = p[14] == "1",
                createdMs = p[15].toLongOrNull() ?: 0L,
                preNudgeDismissed = p.getOrNull(16) == "1",
                needsConfirm = p.getOrNull(17) == "1",
                armError = p.getOrNull(18)?.let(::unesc)?.takeIf { it.isNotEmpty() },
                level = KeptPlan.ReminderLevel.fromKey(p.getOrNull(19)),
                repeatCount = p.getOrNull(20)?.toIntOrNull()?.coerceIn(0, KeptPlan.MAX_KEEP_REPEATS) ?: 0,
                repeatBaseMs = p.getOrNull(21)?.toLongOrNull(),
                pendingRepeatAtMs = p.getOrNull(22)?.toLongOrNull(),
                answeredAtMs = p.getOrNull(23)?.toLongOrNull(),
                billFollowUp = p.getOrNull(24) == "1",
                billFollowUpSent = p.getOrNull(25) == "1",
                billFollowUpAtMs = p.getOrNull(26)?.toLongOrNull(),
                billLastRangAtMs = p.getOrNull(27)?.toLongOrNull(),
            )
        }.toList()
    }

    private fun esc(s: String): String =
        s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")

    private fun unesc(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> append('\t')
                    'n' -> append('\n')
                    '\\' -> append('\\')
                    else -> append(s[i + 1])
                }
                i += 2
            } else {
                append(c)
                i += 1
            }
        }
    }

    private val NON_WORD_RE = Regex("""[^a-z0-9]+""")
    private val MULTI_SPACE_RE = Regex("""\s+""")
    private val GEMINI_OPEN_RE = Regex("""\bGemini is open\.?\s*""")
    private val OPENING_GEMINI_RE = Regex("""\bOpening Gemini(?:\s+(?:app|web))?(?:\u2026|\.\.\.|\.)?\s*""")
    private val CLAUSE_SPLIT_RE = Regex("""[\n;]+|\.\s+""")
    private val LEADING_BULLET_RE = Regex("""^(?:[-*\u2022]+|\d+[.)])\s*""")
    private val STOP_WORDS = setOf(
        "with", "that", "this", "from", "into", "about", "want", "need", "have",
        "will", "would", "could", "should", "plan", "talk", "project", "gemini",
        "jarvis", "make", "some", "more", "very", "just", "then", "than", "when",
        "what", "your", "were", "been", "also", "like", "after", "before", "next",
        "week", "month", "today", "tomorrow", "reminder", "remind", "notes", "note",
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "january", "february", "march", "april", "june", "july", "august", "september",
        "october", "november", "december", "morning", "afternoon", "evening", "tonight",
    )
}
