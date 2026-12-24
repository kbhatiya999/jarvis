package com.kbhatiya999.jarvis.domain

/**
 * Pure KMP rules for W30–W33 (Talk it over with Gemini):
 * - W30: app vs web choice, installed fallback, and short plain caveats.
 * - W31: what counts as Saved, Memory updated (unrelated/uncertain bump), Not saved, or Cannot check.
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
    const val WAIT_WINDOW_MS = 120_000L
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

    enum class SaveStatus { IDLE, WAITING, SAVED, NOT_SAVED, CANNOT_CHECK }

    data class ArrivedItem(
        val id: String,
        val title: String,
        val kindLabel: String,
        val where: String,
    )

    data class CheckInput(
        val active: Boolean,
        val channel: Channel,
        val baselineVersion: Long?,
        val latestVersion: Long?,
        val checkAbility: CheckAbility,
        val timedOut: Boolean,
        val words: String,
        val arrivedItems: List<ArrivedItem> = emptyList(),
        val startedAtMs: Long,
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
    )

    /**
     * W31: Never claims "Saved" without a real memory-version bump ([CheckInput.latestVersion] > [CheckInput.baselineVersion]).
     * When a bump occurs, checks whether arrived items match the handed-off words so an unrelated sync bump
     * is never falsely reported as this talk being saved.
     */
    fun judgeSave(input: CheckInput): SaveVerdict {
        if (!input.active) return SaveVerdict(SaveStatus.IDLE, "")
        when (input.checkAbility) {
            CheckAbility.SIGNED_OUT -> return SaveVerdict(
                status = SaveStatus.CANNOT_CHECK,
                headline = "Cannot check if it saved",
                detail = buildString {
                    append("Memory is not signed in.")
                    if (input.words.isNotBlank()) append(" Your words are kept on this phone.")
                },
            )
            CheckAbility.OFFLINE -> return SaveVerdict(
                status = SaveStatus.CANNOT_CHECK,
                headline = "Cannot check if it saved",
                detail = buildString {
                    append("You are offline. Jarvis will check when you are back online.")
                    if (input.words.isNotBlank()) append(" Your words are kept on this phone.")
                },
            )
            CheckAbility.CAN_CHECK -> Unit
        }

        val bumped = input.baselineVersion != null &&
            input.latestVersion != null &&
            input.latestVersion > input.baselineVersion

        if (bumped) {
            val arrived = input.arrivedItems
            val matched = if (input.words.isBlank()) arrived else matchArrived(input.words, arrived)
            return when {
                matched.isNotEmpty() -> {
                    val names = matched.take(3).joinToString(", ") { "${it.title} (${it.kindLabel})" }
                    val more = if (matched.size > 3) " and ${matched.size - 3} more" else ""
                    val places = matched.map { it.where }.distinct().joinToString(" and ")
                    SaveVerdict(
                        status = SaveStatus.SAVED,
                        headline = "Saved",
                        detail = "Arrived: $names$more.",
                        where = if (places.isNotEmpty()) "See it in $places." else "See it in Coming up or Working on.",
                    )
                }
                arrived.isNotEmpty() -> {
                    val other = arrived.take(2).joinToString(", ") { it.title }
                    SaveVerdict(
                        status = SaveStatus.NOT_SAVED,
                        headline = "Not confirmed saved",
                        detail = "Memory changed ($other), but it does not look like this talk." +
                            if (input.words.isNotBlank()) " Your words are still kept on this phone." else "",
                        where = "Check Coming up or Working on.",
                        offerOtherChannel = otherChannel(input.channel),
                        unrelatedBumpWarning = true,
                    )
                }
                else -> SaveVerdict(
                    status = SaveStatus.SAVED,
                    headline = "Memory updated",
                    detail = "Memory changed, but I cannot tell for sure if this talk caused it.",
                    where = "Check Coming up or Working on.",
                    unrelatedBumpWarning = true,
                )
            }
        }

        if (input.timedOut || input.nowMs - input.startedAtMs >= input.waitWindowMs) {
            val reason = when {
                input.baselineVersion == null -> "No starting memory version was available to compare."
                else -> "No memory change seen yet."
            }
            return SaveVerdict(
                status = SaveStatus.NOT_SAVED,
                headline = "Not saved",
                detail = reason + if (input.words.isNotBlank()) " Your words are still kept on this phone." else "",
                offerOtherChannel = otherChannel(input.channel),
            )
        }

        return SaveVerdict(
            status = SaveStatus.WAITING,
            headline = "Waiting to see if it saves\u2026",
            detail = "Opened in ${channelLabel(input.channel)}. Come back when you are done.",
        )
    }

    /** Word-overlap matcher so unrelated sync bumps are not mislabelled as this talk. */
    fun matchArrived(words: String, arrived: List<ArrivedItem>): List<ArrivedItem> {
        val talkTokens = significantTokens(words)
        if (talkTokens.isEmpty()) return emptyList()
        return arrived.filter { item ->
            val itemTokens = significantTokens(item.title)
            itemTokens.any { it in talkTokens }
        }
    }

    private fun significantTokens(text: String): Set<String> =
        text.lowercase()
            .split(NON_WORD_RE)
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()

    // ---- W32: Single plain non-blocking setup notice

    data class SetupNotice(
        val line: String,
        val buttonLabel: String,
        val route: String,
    )

    /**
     * W32: One plain sentence naming what needs sign-in/setup and which Google account is expected
     * (or explicitly saying none is chosen yet). Never blocks the flow.
     */
    fun setupNotice(
        memorySignedIn: Boolean,
        memoryConfigured: Boolean,
        skillAdded: Boolean,
        expectedEmail: String?,
    ): SetupNotice? {
        val cleanEmail = expectedEmail?.trim()?.takeIf { it.isNotEmpty() }
        val accountPart = if (cleanEmail != null) {
            "Expected Google account: $cleanEmail."
        } else {
            "No Google account is chosen yet."
        }
        return when {
            !memoryConfigured || !memorySignedIn -> SetupNotice(
                line = "Memory is not signed in. $accountPart Your words and dates are kept on this phone meanwhile.",
                buttonLabel = "Sign in to memory",
                route = "memory",
            )
            !skillAdded -> SetupNotice(
                line = "The Gemini skill is not set up yet. $accountPart Your words and dates are kept on this phone meanwhile.",
                buttonLabel = "Set up Gemini",
                route = "set-gemini",
            )
            cleanEmail == null -> SetupNotice(
                line = "No Google account is chosen yet. Your words and dates are kept on this phone meanwhile.",
                buttonLabel = "Choose account",
                route = "set-gemini",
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
        val preNudgeSent: Boolean = false,
        val postAskAtMs: Long? = null,
        val postAskSent: Boolean = false,
        val answer: String? = null, // "yes" or "not_yet"
        val remindersAnnounced: Boolean = false,
        val remindersUndone: Boolean = false,
        val createdMs: Long = 0L,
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

    /** Chooses a single sensible pre-nudge time before [dueMs], or null if too close / already past. */
    fun planPreNudgeMs(dueMs: Long, nowMs: Long): Long? {
        val remaining = dueMs - nowMs
        return when {
            remaining <= 15 * 60_000L -> null
            remaining > 36 * 60 * 60_000L -> dueMs - PRE_NUDGE_LEAD_MS
            remaining > 3 * 60 * 60_000L -> dueMs - PRE_NUDGE_SHORT_LEAD_MS
            else -> nowMs + remaining / 2L
        }
    }

    /** Single check-in time after [dueMs]: 1 hour later. */
    fun planPostAskMs(dueMs: Long): Long = dueMs + POST_ASK_DELAY_MS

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
     * Pure coaching decision for one item:
     * - Already answered -> [CoachDecision.Silent].
     * - No date -> [CoachDecision.OfferDatePick] (never invent a date).
     * - Payment mode, silence, quiet hours, or held/closed parent containment -> [CoachDecision.Silent].
     * - At most ONE pre-nudge before due, and ONE "Did it happen?" question after due.
     */
    fun decideCoach(item: CoachItem, ctx: CoachContext): CoachDecision {
        if (item.answer != null) return CoachDecision.Silent
        val due = item.dueMs ?: return CoachDecision.OfferDatePick
        if (ctx.paymentMode || ctx.silenced || ctx.quietHours || item.contained) return CoachDecision.Silent
        val sensitive = PrivacyPolicy.isSensitive(item.visibility, item.title)

        val preAt = item.preNudgeAtMs
        if (!item.remindersUndone && !item.preNudgeSent && preAt != null && ctx.nowMs >= preAt && ctx.nowMs < due) {
            return CoachDecision.ShowPreNudge(
                itemId = item.id,
                title = item.title,
                nextStep = item.nextStep?.takeIf { it.isNotBlank() } ?: extractNextStep(item.title, item.title),
                sensitive = sensitive,
            )
        }

        val postAt = item.postAskAtMs ?: planPostAskMs(due)
        if (!item.remindersUndone && !item.postAskSent && ctx.nowMs >= postAt) {
            return CoachDecision.ShowPostAsk(
                itemId = item.id,
                title = item.title,
                question = "Did it happen?",
                sensitive = sensitive,
            )
        }

        return CoachDecision.Silent
    }

    /** Ring-time notification check for a pre-nudge or post-ask alarm. */
    fun canFireAlarm(item: CoachItem, ctx: CoachContext, isAfter: Boolean): Boolean {
        val due = item.dueMs ?: return false
        if (item.answer != null || item.remindersUndone) return false
        if (ctx.paymentMode || ctx.silenced || ctx.quietHours || item.contained) return false
        return if (isAfter) !item.postAskSent else !item.preNudgeSent && ctx.nowMs < due
    }

    /** Lock-screen-safe preview reusing [PrivacyPolicy]. */
    fun lockScreenPreview(item: CoachItem, isAfter: Boolean): PrivacyPolicy.LockScreenPreview =
        PrivacyPolicy.lockScreenPreview(
            sensitive = PrivacyPolicy.isSensitive(item.visibility, item.title),
            ordinaryTitle = if (isAfter) "Did it happen?" else "Coming up",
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
    private val CLAUSE_SPLIT_RE = Regex("""[\n;]+|\.\s+""")
    private val LEADING_BULLET_RE = Regex("""^(?:[-*\u2022]+|\d+[.)])\s*""")
    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "into", "about",
        "want", "need", "have", "has", "will", "would", "could", "should",
        "plan", "talk", "project", "gemini", "jarvis", "make", "some", "more",
        "very", "just", "then", "than", "when", "what", "your", "our", "you",
        "are", "was", "were", "been", "not", "but", "can", "all", "any",
    )
}
