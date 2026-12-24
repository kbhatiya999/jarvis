package com.kbhatiya999.jarvis

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.GeminiTarget
import com.kbhatiya999.jarvis.core.memory.HandOff
import com.kbhatiya999.jarvis.core.memory.Source
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ContainmentGate
import com.kbhatiya999.jarvis.domain.Faint
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Persistence and state for W30–W33 ("Talk it over with Gemini").
 * Stores only the chosen channel (app/web), the latest active hand-off snapshot for save verification,
 * and coaching items (encoded via pure [GeminiTalk.encodeCoachItems]).
 */
object GeminiTalkStore {
    private const val PREFS = "jarvis_gemini_talk"
    private const val KEY_CHANNEL = "preferred_channel"
    private const val KEY_PENDING_ACTIVE = "pending_active"
    private const val KEY_PENDING_ATTEMPT_ID = "pending_attempt_id"
    private const val KEY_PENDING_WORDS = "pending_words"
    private const val KEY_PENDING_CHANNEL = "pending_channel"
    private const val KEY_PENDING_BASE_VER = "pending_base_ver"
    private const val KEY_PENDING_BASE_IDS = "pending_base_ids"
    private const val KEY_PENDING_BASE_UPD = "pending_base_upd"
    private const val KEY_PENDING_BASE_CAT_EMPTY = "pending_base_cat_empty"
    private const val KEY_PENDING_STARTED = "pending_started"
    private const val KEY_PENDING_WAIT_STARTED = "pending_wait_started"
    private const val KEY_PENDING_TIMED_OUT = "pending_timed_out"
    private const val KEY_PENDING_LATEST_VER = "pending_latest_ver"
    private const val KEY_PENDING_NOTICE = "pending_notice"
    private const val KEY_PENDING_ARRIVED = "pending_arrived"
    private const val KEY_PENDING_COACH_DONE = "pending_coach_done"
    private const val KEY_PENDING_WORDS_KEPT = "pending_words_kept"
    private const val KEY_PENDING_DATES_KEPT = "pending_dates_kept"
    private const val KEY_SIGNED_OUT_IGNORED_DAY = "signed_out_home_ignored_day"
    private const val KEY_SIGNED_OUT_RETURNED_DAY = "signed_out_home_returned_day"
    private const val KEY_SIGNED_OUT_IGNORE_COUNT = "signed_out_home_ignore_count"
    private const val KEY_COACH_ITEMS = "coach_items"

    private val lock = Any()

    /** Incremented on every write so Compose screens observing it refresh immediately. */
    val revision = Watchable(0)

    data class PendingTalk(
        val active: Boolean = false,
        val attemptId: String = "",
        val words: String = "",
        val channel: GeminiTalk.Channel = GeminiTalk.Channel.WEB,
        val baselineVersion: Long? = null,
        val baselineIds: Set<String> = emptySet(),
        val baselineUpdatedMs: Long = 0L,
        val baselineCatalogueEmpty: Boolean = false,
        val startedAtMs: Long = 0L,
        val waitStartedAtMs: Long = 0L,
        val timedOut: Boolean = false,
        val latestVersion: Long? = null,
        val notice: String? = null,
        val arrived: List<GeminiTalk.ArrivedItem> = emptyList(),
        val coachProcessed: Boolean = false,
        val wordsKept: Boolean = false,
        val datesKept: Boolean = false,
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun bump() {
        revision.value = revision.value + 1
    }

    fun preferredChannel(context: Context): GeminiTalk.Channel? = when (prefs(context).getString(KEY_CHANNEL, null)) {
        GeminiTalk.Channel.APP.name -> GeminiTalk.Channel.APP
        GeminiTalk.Channel.WEB.name -> GeminiTalk.Channel.WEB
        else -> null
    }

    fun setPreferredChannel(context: Context, channel: GeminiTalk.Channel) {
        prefs(context).edit().putString(KEY_CHANNEL, channel.name).apply()
        bump()
    }

    /** W38 (D-135): Whether the signed-out / not-set-up home line should show today. */
    fun shouldShowSignedOutLine(
        context: Context,
        signedOut: Boolean,
        paymentMode: Boolean,
        todayIso: String,
    ): Boolean = synchronized(lock) {
        val p = prefs(context)
        GeminiTalk.showSignedOutHomeLine(
            signedOut = signedOut,
            paymentMode = paymentMode,
            todayIso = todayIso,
            ignoredDayIso = p.getString(KEY_SIGNED_OUT_IGNORED_DAY, null),
            ignoreCount = p.getInt(KEY_SIGNED_OUT_IGNORE_COUNT, 0),
            returnedDayIso = p.getString(KEY_SIGNED_OUT_RETURNED_DAY, null),
        )
    }

    /**
     * W38 (D-135): Records the single calendar day the line returned after Ignore #1, so the next
     * calendar day hides it automatically even if Ignore is not tapped a second time.
     */
    fun markSignedOutLineShown(context: Context, todayIso: String) {
        synchronized(lock) {
            val p = prefs(context)
            val count = p.getInt(KEY_SIGNED_OUT_IGNORE_COUNT, 0)
            val ignoredDay = p.getString(KEY_SIGNED_OUT_IGNORED_DAY, null)
            val returnedDay = p.getString(KEY_SIGNED_OUT_RETURNED_DAY, null)
            if (count == 1 && ignoredDay != null && todayIso > ignoredDay && returnedDay == null) {
                p.edit().putString(KEY_SIGNED_OUT_RETURNED_DAY, todayIso).apply()
            }
        }
    }

    /**
     * W38 (D-135): First Ignore hides the line for the rest of [todayIso] and lets it return on
     * ONE calendar day after that if still signed out. Second Ignore keeps it hidden until sign-in then sign-out.
     */
    fun ignoreSignedOutLine(context: Context, todayIso: String) {
        synchronized(lock) {
            val p = prefs(context)
            val nextCount = (p.getInt(KEY_SIGNED_OUT_IGNORE_COUNT, 0) + 1).coerceAtMost(2)
            p.edit()
                .putString(KEY_SIGNED_OUT_IGNORED_DAY, todayIso)
                .remove(KEY_SIGNED_OUT_RETURNED_DAY)
                .putInt(KEY_SIGNED_OUT_IGNORE_COUNT, nextCount)
                .apply()
        }
        bump()
    }

    /** W38: Clears ignore state once memory is signed in so a future sign-out starts fresh. */
    fun onMemorySignedOutObserved(context: Context, signedOut: Boolean) {
        if (signedOut) return
        val cleared = synchronized(lock) {
            val p = prefs(context)
            val hasState = p.getInt(KEY_SIGNED_OUT_IGNORE_COUNT, 0) != 0 ||
                p.contains(KEY_SIGNED_OUT_IGNORED_DAY) ||
                p.contains(KEY_SIGNED_OUT_RETURNED_DAY)
            if (!hasState) {
                false
            } else {
                p.edit()
                    .remove(KEY_SIGNED_OUT_IGNORED_DAY)
                    .remove(KEY_SIGNED_OUT_RETURNED_DAY)
                    .putInt(KEY_SIGNED_OUT_IGNORE_COUNT, 0)
                    .apply()
                true
            }
        }
        if (cleared) bump()
    }

    fun pending(context: Context): PendingTalk = synchronized(lock) {
        val p = prefs(context)
        val active = p.getBoolean(KEY_PENDING_ACTIVE, false)
        if (!active) return@synchronized PendingTalk(active = false)
        val started = p.getLong(KEY_PENDING_STARTED, 0L)
        if (GeminiTalk.isPendingExpired(started, System.currentTimeMillis())) {
            p.edit().putBoolean(KEY_PENDING_ACTIVE, false).apply()
            return@synchronized PendingTalk(active = false)
        }
        val ch = when (p.getString(KEY_PENDING_CHANNEL, null)) {
            GeminiTalk.Channel.APP.name -> GeminiTalk.Channel.APP
            else -> GeminiTalk.Channel.WEB
        }
        val baseVer = if (p.contains(KEY_PENDING_BASE_VER)) p.getLong(KEY_PENDING_BASE_VER, -1L).takeIf { it >= 0L } else null
        val latestVer = if (p.contains(KEY_PENDING_LATEST_VER)) p.getLong(KEY_PENDING_LATEST_VER, -1L).takeIf { it >= 0L } else null
        val ids = p.getString(KEY_PENDING_BASE_IDS, null)
            ?.split('\n')
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()
        PendingTalk(
            active = true,
            attemptId = p.getString(KEY_PENDING_ATTEMPT_ID, "").orEmpty(),
            words = p.getString(KEY_PENDING_WORDS, "").orEmpty(),
            channel = ch,
            baselineVersion = baseVer,
            baselineIds = ids,
            baselineUpdatedMs = p.getLong(KEY_PENDING_BASE_UPD, 0L),
            baselineCatalogueEmpty = p.getBoolean(KEY_PENDING_BASE_CAT_EMPTY, false),
            startedAtMs = started,
            waitStartedAtMs = p.getLong(KEY_PENDING_WAIT_STARTED, started),
            timedOut = p.getBoolean(KEY_PENDING_TIMED_OUT, false),
            latestVersion = latestVer,
            notice = p.getString(KEY_PENDING_NOTICE, null)?.takeIf { it.isNotBlank() },
            arrived = decodeArrived(p.getString(KEY_PENDING_ARRIVED, "").orEmpty()),
            coachProcessed = p.getBoolean(KEY_PENDING_COACH_DONE, false),
            wordsKept = p.getBoolean(KEY_PENDING_WORDS_KEPT, false),
            datesKept = p.getBoolean(KEY_PENDING_DATES_KEPT, false),
        )
    }

    fun savePending(context: Context, state: PendingTalk) {
        synchronized(lock) {
            val edit = prefs(context).edit()
                .putBoolean(KEY_PENDING_ACTIVE, state.active)
                .putString(KEY_PENDING_ATTEMPT_ID, state.attemptId)
                .putString(KEY_PENDING_WORDS, state.words)
                .putString(KEY_PENDING_CHANNEL, state.channel.name)
                .putString(KEY_PENDING_BASE_IDS, state.baselineIds.joinToString("\n"))
                .putLong(KEY_PENDING_BASE_UPD, state.baselineUpdatedMs)
                .putBoolean(KEY_PENDING_BASE_CAT_EMPTY, state.baselineCatalogueEmpty)
                .putLong(KEY_PENDING_STARTED, state.startedAtMs)
                .putLong(KEY_PENDING_WAIT_STARTED, state.waitStartedAtMs)
                .putBoolean(KEY_PENDING_TIMED_OUT, state.timedOut)
                .putString(KEY_PENDING_NOTICE, state.notice.orEmpty())
                .putString(KEY_PENDING_ARRIVED, encodeArrived(state.arrived))
                .putBoolean(KEY_PENDING_COACH_DONE, state.coachProcessed)
                .putBoolean(KEY_PENDING_WORDS_KEPT, state.wordsKept)
                .putBoolean(KEY_PENDING_DATES_KEPT, state.datesKept)
            if (state.baselineVersion != null) edit.putLong(KEY_PENDING_BASE_VER, state.baselineVersion)
            else edit.remove(KEY_PENDING_BASE_VER)
            if (state.latestVersion != null) edit.putLong(KEY_PENDING_LATEST_VER, state.latestVersion)
            else edit.remove(KEY_PENDING_LATEST_VER)
            edit.apply()
        }
        bump()
    }

    /** Fix #1: updates pending only when [attemptId] still matches the currently active attempt. */
    fun updatePendingIfMatch(
        context: Context,
        attemptId: String,
        transform: (PendingTalk) -> PendingTalk,
    ): Boolean {
        val current = pending(context)
        if (!current.active || current.attemptId != attemptId) return false
        savePending(context, transform(current))
        return true
    }

    fun clearPending(context: Context) {
        synchronized(lock) {
            prefs(context).edit()
                .putBoolean(KEY_PENDING_ACTIVE, false)
                .putString(KEY_PENDING_ATTEMPT_ID, "")
                .putBoolean(KEY_PENDING_TIMED_OUT, false)
                .putBoolean(KEY_PENDING_COACH_DONE, false)
                .putBoolean(KEY_PENDING_WORDS_KEPT, false)
                .putBoolean(KEY_PENDING_DATES_KEPT, false)
                .remove(KEY_PENDING_LATEST_VER)
                .remove(KEY_PENDING_NOTICE)
                .remove(KEY_PENDING_ARRIVED)
                .apply()
        }
        bump()
    }

    fun coachItems(context: Context): List<GeminiTalk.CoachItem> = synchronized(lock) {
        GeminiTalk.decodeCoachItems(prefs(context).getString(KEY_COACH_ITEMS, "").orEmpty())
    }

    fun saveCoachItems(context: Context, items: List<GeminiTalk.CoachItem>) {
        synchronized(lock) {
            val kept = items.sortedByDescending { it.createdMs }.take(30)
            prefs(context).edit().putString(KEY_COACH_ITEMS, GeminiTalk.encodeCoachItems(kept)).apply()
        }
        bump()
    }

    fun upsertCoachItem(context: Context, item: GeminiTalk.CoachItem) {
        val current = coachItems(context)
        val idx = current.indexOfFirst { it.id == item.id || (!item.aboutId.isNullOrBlank() && it.aboutId == item.aboutId) }
        val next = if (idx >= 0) {
            current.mapIndexed { i, old -> if (i == idx) item.copy(id = old.id) else old }
        } else {
            listOf(item) + current
        }
        saveCoachItems(context, next)
    }

    fun updateCoachItem(context: Context, id: String, transform: (GeminiTalk.CoachItem) -> GeminiTalk.CoachItem): GeminiTalk.CoachItem? {
        val current = coachItems(context)
        var updated: GeminiTalk.CoachItem? = null
        val next = current.map { item ->
            if (item.id == id) {
                transform(item).also { updated = it }
            } else {
                item
            }
        }
        if (updated != null) saveCoachItems(context, next)
        return updated
    }

    fun markPreNudgeSent(context: Context, id: String) {
        updateCoachItem(context, id) { it.copy(preNudgeSent = true) }
    }

    fun markPostAskSent(context: Context, id: String) {
        updateCoachItem(context, id) { it.copy(postAskSent = true) }
    }

    fun removeCoachItem(context: Context, id: String): Boolean {
        val current = coachItems(context)
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return false
        saveCoachItems(context, next)
        return true
    }

    private fun encodeArrived(items: List<GeminiTalk.ArrivedItem>): String =
        items.joinToString("\n") { item ->
            val date = item.dateLabel.orEmpty()
            listOf(esc(item.id), esc(item.title), esc(item.kindLabel), esc(item.where), esc(date)).joinToString("\t")
        }

    private fun decodeArrived(raw: String): List<GeminiTalk.ArrivedItem> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 4) return@mapNotNull null
            val date = p.getOrNull(4)?.let(::unesc)?.takeIf { it.isNotEmpty() }
            GeminiTalk.ArrivedItem(unesc(p[0]), unesc(p[1]), unesc(p[2]), unesc(p[3]), dateLabel = date)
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
}

/**
 * Coordinates W30–W33 on Android by reusing existing infrastructure:
 * - [GeminiHandOff] / [GeminiLinks] / [GeminiAccountWatcher] / [HandOff.prompt] for launching app or web.
 * - [com.kbhatiya999.jarvis.core.memory.LivingDayUseCase.awaitSyncBumpAndRefresh] for standby polling.
 * - [PhoneFaint] + [com.kbhatiya999.jarvis.core.memory.DateWords] for offline keeping & date parsing (zero model calls).
 * - [GeminiCoachAlarms] + [ContainmentGate] + [QuietMode] + [VoiceSnapshot] for W33 coaching.
 */
object GeminiTalkController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var watchJob: Job? = null
    @Volatile private var launchJob: Job? = null

    data class LaunchResult(val ok: Boolean, val message: String?)

    fun hasNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun checkAbility(context: Context): GeminiTalk.CheckAbility {
        val memory = AndroidPlatform.jarvis(context).memory
        return when {
            !memory.settings.neo4jConfigured -> GeminiTalk.CheckAbility.SIGNED_OUT
            !hasNetwork(context) -> GeminiTalk.CheckAbility.OFFLINE
            else -> GeminiTalk.CheckAbility.CAN_CHECK
        }
    }

    /** Fix #9: true only when [HandOffHost] actually opened Gemini. */
    private fun isLaunchSuccess(message: String): Boolean {
        val m = message.trim()
        return m.startsWith("Opening Gemini") ||
            m.startsWith("Gemini is open") ||
            m.startsWith("Copied.")
    }

    /**
     * W30 + W31 + W32 + W33 entry point.
     * Fix #2: reads live `PhoneSync.version` before opening Gemini (with a short 2 s timeout on IO so offline stays fast).
     * Fix #4: wraps typed words with [HandOff.prompt]; for blank words opens Gemini without falsely claiming it will save.
     * Fix #5: reuses existing kept/coach item for repeated taps with the same words.
     * Fix #9: calls [onResult] with the exact launch message and starts NO pending talk if launching failed.
     */
    fun startTalk(
        context: Context,
        rawWords: String,
        preferred: GeminiTalk.Channel,
        rememberChoice: Boolean,
        reuseKeptItem: Boolean = false,
        onResult: (LaunchResult) -> Unit = {},
    ) {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) {
            onResult(LaunchResult(ok = false, message = "Payment mode is on. Exit it to talk with Gemini."))
            return
        }
        if (rememberChoice) GeminiTalkStore.setPreferredChannel(app, preferred)
        launchJob?.cancel()
        watchJob?.cancel()

        launchJob = scope.launch {
            try {
                if (AndroidPlatform.paymentOn(app)) {
                    withContext(Dispatchers.Main) {
                        onResult(LaunchResult(ok = false, message = "Payment mode is on. Exit it to talk with Gemini."))
                    }
                    return@launch
                }
                val jarvis = AndroidPlatform.jarvis(app)
                val memory = jarvis.memory
                val decision = GeminiTalk.resolveChannel(preferred, GeminiHandOff.installed(app))
                val target = if (decision.chosen == GeminiTalk.Channel.APP) GeminiTarget.APP else GeminiTarget.WEB
                val words = rawWords.trim()
                val now = System.currentTimeMillis()
                val existingPending = GeminiTalkStore.pending(app)

                // Fix #2: read live PhoneSync.version BEFORE leaving Jarvis so baseline is never stale.
                val ability = checkAbility(app)
                val canCheckNow = ability == GeminiTalk.CheckAbility.CAN_CHECK
                val canSaveNow = canCheckNow && memory.settings.skillAdded
                val liveVersion = if (canCheckNow && !AndroidPlatform.paymentOn(app)) {
                    withTimeoutOrNull(2_000L) {
                        try {
                            memory.readPhoneSyncVersion()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                } else {
                    null
                }
                if (AndroidPlatform.paymentOn(app)) return@launch

                val catalogue = runCatching { memory.livingCatalogue() }.getOrDefault(emptyList())
                val baseIds = if (reuseKeptItem && existingPending.baselineIds.isNotEmpty()) {
                    existingPending.baselineIds
                } else {
                    catalogue.filter { !it.archived }.map { it.id }.toSet()
                }
                val baseUpd = if (reuseKeptItem && existingPending.baselineUpdatedMs > 0L) {
                    existingPending.baselineUpdatedMs
                } else {
                    catalogue.maxOfOrNull { it.updatedMs } ?: now
                }
                val baseCatEmpty = if (reuseKeptItem && existingPending.active) {
                    existingPending.baselineCatalogueEmpty
                } else {
                    catalogue.isEmpty()
                }
                val baseVersion = if (reuseKeptItem && existingPending.baselineVersion != null) {
                    existingPending.baselineVersion
                } else {
                    liveVersion
                }

                // Fix #4: wrap typed words with existing HandOff.prompt so Gemini knows to use @jarvis and save.
                // Blank words keep openGemini without touching the clipboard or typing anything unseen.
                val promptToSend = if (words.isNotBlank()) {
                    HandOff.prompt(
                        request = words,
                        nowLocal = jarvis.agent.clock.nowForPrompt(),
                        source = Source.TEXT,
                        why = "talk over a project and save any dates or tasks to memory",
                    )
                } else {
                    ""
                }

                // Launch Gemini on the Main thread right after baseline capture.
                val host = memory.handOffHost
                val rawLaunchMsg = withContext(Dispatchers.Main) {
                    if (AndroidPlatform.paymentOn(app)) {
                        "Payment mode is on. Exit it to talk with Gemini."
                    } else if (host == null) {
                        "This device cannot open Gemini."
                    } else {
                        try {
                            if (words.isNotBlank()) {
                                host.dispatchHandOff(promptToSend, interactive = true, target = target, autoReturn = true)
                            } else {
                                host.openGemini(interactive = true, target = target)
                            }
                        } catch (e: Exception) {
                            JarvisLog.w("GeminiTalk", "could not open Gemini", e)
                            "Gemini would not open."
                        }
                    }
                }
                val canTrack = canCheckNow && decision.chosen == GeminiTalk.Channel.WEB
                val launchMsg = if (!canTrack) {
                    rawLaunchMsg.replace(" I will keep track of it here and tell you what changed.", "")
                } else {
                    rawLaunchMsg
                }

                val ok = isLaunchSuccess(launchMsg)
                val fullMessage = buildList {
                    decision.notice?.let { add(it) }
                    if (launchMsg.isNotBlank()) add(launchMsg)
                    if (ok && words.isBlank() && canSaveNow && decision.chosen == GeminiTalk.Channel.WEB) {
                        add("Start with @jarvis if you want Gemini to save to memory.")
                    }
                }.joinToString(" ").takeIf { it.isNotBlank() }

                if (!ok) {
                    // Fix #9: failed launch shows the real error and starts NO pending talk or watch.
                    withContext(Dispatchers.Main) { onResult(LaunchResult(ok = false, message = fullMessage)) }
                    return@launch
                }

                // W32 + W33 + W34 + Fix #5: keep typed words locally (reusing recent matching coach item on repeat taps).
                var wordsKept = reuseKeptItem && existingPending.active && existingPending.wordsKept
                var datesKept = reuseKeptItem && existingPending.active && existingPending.datesKept
                if (words.isNotBlank() && !reuseKeptItem) {
                    // The stored title is only the first line, so compare the full kept words.
                    val keptWords = PhoneFaint.list(app).associate { it.id to it.words }
                    val duplicate = GeminiTalkStore.coachItems(app).firstOrNull { item ->
                        !item.fromMemory &&
                            item.answer == null &&
                            !item.remindersUndone &&
                            now - item.createdMs < GeminiTalk.UNDATED_OFFER_MS &&
                            KeptPlan.isDuplicatePlan(keptWords[item.id] ?: item.title, words)
                    }
                    if (duplicate != null) {
                        wordsKept = duplicate.id in keptWords
                        datesKept = wordsKept && duplicate.dueMs != null
                    } else {
                        val parsed = PhoneFaint.parseDateWords(words)
                        val dueMs = parsed.first
                        val kept = PhoneFaint.keepPlan(app, words, dueMs, parsed.second, source = KeptPlan.SOURCE_GEMINI)
                        wordsKept = kept != null
                        datesKept = kept != null && dueMs != null
                        val title = KeptPlan.shortTitle(words)
                        val adjustQuiet: (Long) -> Long = { ms -> VoiceSnapshot.nextQuietEndMs(app, ms) }
                        // W44: propose ONE reminder time and ask before arming — never silently arm on hand-off.
                        val preAt = if (dueMs != null) GeminiTalk.singleReminderTimeMs(dueMs, now, adjustOutOfQuiet = adjustQuiet) else null
                        val coachItem = GeminiTalk.CoachItem(
                            id = kept?.id ?: ("gcoach-" + UUID.randomUUID().toString().take(8)),
                            title = title,
                            dueMs = dueMs,
                            nextStep = GeminiTalk.extractNextStep(words, title),
                            fromMemory = false,
                            aboutId = null,
                            visibility = if (PrivacyPolicy.isSensitive(null, words)) "private" else "normal",
                            preNudgeAtMs = preAt,
                            postAskAtMs = null,
                            remindersAnnounced = false,
                            remindersUndone = false,
                            createdMs = now,
                            preNudgeDismissed = false,
                            needsConfirm = dueMs != null,
                        )
                        GeminiTalkStore.upsertCoachItem(app, coachItem)
                    }
                }

                memory.handOffStarted()

                val attemptId = "gt-" + UUID.randomUUID().toString().take(10)
                val pending = GeminiTalkStore.PendingTalk(
                    active = true,
                    attemptId = attemptId,
                    words = words,
                    channel = decision.chosen,
                    baselineVersion = baseVersion,
                    baselineIds = baseIds,
                    baselineUpdatedMs = baseUpd,
                    baselineCatalogueEmpty = baseCatEmpty,
                    startedAtMs = now,
                    waitStartedAtMs = now,
                    timedOut = false,
                    latestVersion = null,
                    notice = fullMessage,
                    arrived = emptyList(),
                    coachProcessed = false,
                    wordsKept = wordsKept,
                    datesKept = datesKept,
                )
                GeminiTalkStore.savePending(app, pending)
                JarvisLog.i("GeminiTalk", "launched attempt=$attemptId channel=${decision.chosen} hasWords=${words.isNotBlank()} baseVer=$baseVersion")

                withContext(Dispatchers.Main) { onResult(LaunchResult(ok = true, message = fullMessage)) }
                startStandbyWatch(app, attemptId, remainingMs = GeminiTalk.WAIT_WINDOW_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("GeminiTalk", "startTalk failed", e)
                withContext(Dispatchers.Main) { onResult(LaunchResult(ok = false, message = "Could not open Gemini.")) }
            }
        }
    }

    /** W31: Retry using the opposite channel (app <-> web), keeping the exact words already written. */
    fun retryOtherWay(context: Context, onResult: (LaunchResult) -> Unit = {}) {
        val app = context.applicationContext
        val p = GeminiTalkStore.pending(app)
        if (!p.active) return
        val other = GeminiTalk.otherChannel(p.channel)
        if (other == GeminiTalk.Channel.APP && !GeminiHandOff.installed(app)) return
        startTalk(
            context = app,
            rawWords = p.words,
            preferred = other,
            rememberChoice = false,
            reuseKeptItem = true,
            onResult = onResult,
        )
    }

    /** W31 + Fix #10: Called from MainActivity.onResume() so returning later starts a fresh wait and checks honestly. */
    fun onReturnedToJarvis(context: Context) {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return
        // W38: Reset ignore state when returning with memory signed in (based on sign-in state only, not reachability).
        val currentSettings = AndroidPlatform.jarvis(app).memory.settings
        val memoryNotReady = GeminiTalk.memoryLinkState(
            hasSavedConfig = currentSettings.hasSavedMemoryConfig,
            configured = currentSettings.neo4jConfigured,
        ) != GeminiTalk.MemoryLinkState.SIGNED_IN
        GeminiTalkStore.onMemorySignedOutObserved(app, memoryNotReady)
        // Fix #7: keep memory-backed coach alarms in sync even when no hand-off is currently pending.
        runCatching {
            val cat = AndroidPlatform.jarvis(app).memory.livingCatalogue()
            if (cat.isNotEmpty()) syncMemoryDates(app, cat)
        }
        val p = GeminiTalkStore.pending(app)
        if (!p.active) return
        // W48: Remove "Gemini is open." / "Opening Gemini…" once back in Jarvis.
        val cleanedNotice = GeminiTalk.cleanReturnNotice(p.notice)
        if (cleanedNotice != p.notice) {
            GeminiTalkStore.updatePendingIfMatch(app, p.attemptId) { it.copy(notice = cleanedNotice) }
        }
        val ability = checkAbility(app)
        if (ability != GeminiTalk.CheckAbility.CAN_CHECK) {
            GeminiTalkStore.revision.value = GeminiTalkStore.revision.value + 1
            return
        }
        val attemptId = p.attemptId
        watchJob?.cancel()
        watchJob = scope.launch {
            try {
                if (AndroidPlatform.paymentOn(app)) return@launch
                val memory = AndroidPlatform.jarvis(app).memory
                val fresh = GeminiTalkStore.pending(app)
                if (!fresh.active || fresh.attemptId != attemptId) return@launch
                val baseline = fresh.baselineVersion
                if (baseline == null) {
                    GeminiTalkStore.updatePendingIfMatch(app, attemptId) { it.copy(timedOut = true) }
                    return@launch
                }
                if (AndroidPlatform.paymentOn(app)) return@launch
                val latest = try {
                    memory.readPhoneSyncVersion()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (AndroidPlatform.paymentOn(app)) return@launch
                if (latest != null && latest > baseline) {
                    handleBump(app, attemptId, baseline, latest)
                    return@launch
                }
                // Fix #10: start a fresh 2-minute wait when the person returns, unless already finished with a bump.
                val now = System.currentTimeMillis()
                val alreadyBumped = fresh.latestVersion != null && fresh.latestVersion > baseline
                if (!alreadyBumped) {
                    GeminiTalkStore.updatePendingIfMatch(app, attemptId) {
                        it.copy(waitStartedAtMs = now, timedOut = false)
                    }
                    startStandbyWatch(app, attemptId, remainingMs = GeminiTalk.WAIT_WINDOW_MS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("GeminiTalk", "onReturnedToJarvis failed", e)
            }
        }
    }

    private fun startStandbyWatch(context: Context, attemptId: String, remainingMs: Long) {
        watchJob?.cancel()
        val app = context.applicationContext
        watchJob = scope.launch {
            try {
                if (AndroidPlatform.paymentOn(app)) return@launch
                val ability = checkAbility(app)
                if (ability != GeminiTalk.CheckAbility.CAN_CHECK) {
                    GeminiTalkStore.revision.value = GeminiTalkStore.revision.value + 1
                    return@launch
                }
                val memory = AndroidPlatform.jarvis(app).memory
                val initial = GeminiTalkStore.pending(app)
                if (!initial.active || initial.attemptId != attemptId) return@launch
                val baseline = initial.baselineVersion
                if (baseline == null) {
                    GeminiTalkStore.updatePendingIfMatch(app, attemptId) { it.copy(timedOut = true) }
                    return@launch
                }
                val bumped = try {
                    memory.awaitSyncBumpAndRefresh(
                        timeoutMs = remainingMs,
                        pollEveryMs = 2_000L,
                        baselineOverride = baseline,
                        shouldStop = {
                            AndroidPlatform.paymentOn(app) ||
                                GeminiTalkStore.pending(app).let { !it.active || it.attemptId != attemptId }
                        },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                if (AndroidPlatform.paymentOn(app)) return@launch
                val current = GeminiTalkStore.pending(app)
                if (!current.active || current.attemptId != attemptId) return@launch
                if (bumped) {
                    val latest = memory.currentWorkingSet()?.sync?.version
                        ?: try {
                            memory.readPhoneSyncVersion()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        ?: (baseline + 1L)
                    if (AndroidPlatform.paymentOn(app)) return@launch
                    handleBump(app, attemptId, baseline, latest)
                } else {
                    GeminiTalkStore.updatePendingIfMatch(app, attemptId) { it.copy(timedOut = true) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("GeminiTalk", "standby watch failed", e)
            }
        }
    }

    private suspend fun handleBump(context: Context, attemptId: String, baseline: Long, latestVersion: Long) {
        if (AndroidPlatform.paymentOn(context)) return
        val memory = AndroidPlatform.jarvis(context).memory
        try {
            memory.refreshWorkingSet()
            memory.refreshCatalogueIfStale(force = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        if (AndroidPlatform.paymentOn(context)) return
        val pending = GeminiTalkStore.pending(context)
        if (!pending.active || pending.attemptId != attemptId) return

        val entries = runCatching { memory.livingCatalogue() }.getOrDefault(emptyList())
        val arrivedEntries = if (pending.baselineCatalogueEmpty) {
            // Fix #2: empty baseline snapshot must not make everything look newly arrived.
            emptyList()
        } else {
            entries.filter { e ->
                val created = e.createdMs
                !e.archived && (
                    e.id !in pending.baselineIds ||
                        e.updatedMs > pending.baselineUpdatedMs ||
                        (created != null && created >= pending.startedAtMs - 60_000L)
                    )
            }
        }
        val arrived = arrivedEntries.map { toArrivedItem(it) }

        val alreadyProcessed = pending.coachProcessed
        val updatedOk = GeminiTalkStore.updatePendingIfMatch(context, attemptId) {
            it.copy(
                baselineVersion = baseline,
                latestVersion = latestVersion,
                timedOut = false,
                arrived = arrived,
            )
        }
        if (!updatedOk) return

        // Fix #7: re-arm or cancel existing memory-backed coach items if their graph date/status changed.
        syncMemoryDates(context, entries)

        // Fix #3: only process coaching suggestions ONCE per talk, and ask "Remind me?" for memory items (never auto-arm).
        if (!alreadyProcessed && pending.words.isNotBlank() && arrived.isNotEmpty()) {
            val matchedIds = GeminiTalk.strongMatchArrived(pending.words, arrived).map { it.id }.toSet()
            // An unrelated sync must not use up this talk's one chance to offer reminders.
            if (matchedIds.isNotEmpty()) GeminiTalkStore.updatePendingIfMatch(context, attemptId) { it.copy(coachProcessed = true) }
            val now = System.currentTimeMillis()
            val existingCoach = GeminiTalkStore.coachItems(context)
            for (e in arrivedEntries) {
                if (e.id !in matchedIds) continue
                val dueMs = e.startsMs ?: e.dueMs ?: continue
                if (dueMs <= now) continue
                val arrivedRef = toArrivedItem(e)
                val existing = existingCoach.firstOrNull { c ->
                    c.aboutId == e.id || (
                        !c.fromMemory && (
                            KeptPlan.isDuplicatePlan(c.title, e.title) ||
                                GeminiTalk.strongMatchArrived(c.title, listOf(arrivedRef)).isNotEmpty()
                            )
                        )
                }
                if (existing != null) {
                    val wasUndated = existing.dueMs == null && !existing.remindersUndone && existing.answer == null
                    GeminiTalkStore.updateCoachItem(context, existing.id) { c ->
                        if (wasUndated) {
                            c.copy(
                                fromMemory = true,
                                aboutId = e.id,
                                visibility = e.visibility,
                                dueMs = dueMs,
                                needsConfirm = true,
                                remindersAnnounced = false,
                            )
                        } else {
                            c.copy(fromMemory = true, aboutId = e.id, visibility = e.visibility)
                        }
                    }
                    continue
                }
                val coach = GeminiTalk.CoachItem(
                    id = "mem-" + e.id,
                    title = e.title,
                    dueMs = dueMs,
                    nextStep = e.nextTask?.takeIf { it.isNotBlank() } ?: GeminiTalk.extractNextStep(e.title, e.title),
                    fromMemory = true,
                    aboutId = e.id,
                    visibility = e.visibility,
                    preNudgeAtMs = null,
                    postAskAtMs = null,
                    remindersAnnounced = false,
                    remindersUndone = false,
                    createdMs = now,
                    preNudgeDismissed = false,
                    needsConfirm = true,
                )
                GeminiTalkStore.upsertCoachItem(context, coach)
            }
        }
    }

    /** Fix #7: keep memory-backed coach alarms in sync when an item's date changes or it is closed/archived. */
    fun syncMemoryDates(context: Context, entries: List<CatalogueEntry>) {
        val app = context.applicationContext
        val byId = entries.associateBy { it.id }
        val now = System.currentTimeMillis()
        val adjustQuiet: (Long) -> Long = { ms -> VoiceSnapshot.nextQuietEndMs(app, ms) }
        for (item in GeminiTalkStore.coachItems(app)) {
            val aboutId = item.aboutId ?: continue
            if (!item.fromMemory || item.answer != null || item.remindersUndone) continue
            val entry = byId[aboutId] ?: continue
            val closed = entry.archived || entry.status?.trim()?.lowercase() in setOf("done", "dropped", "declined", "lapsed")
            if (closed) {
                GeminiCoachAlarms.cancel(app, item.id)
                GeminiTalkStore.updateCoachItem(app, item.id) {
                    it.copy(answer = "closed", remindersAnnounced = false)
                }
                continue
            }
            val newDue = entry.startsMs ?: entry.dueMs
            if (newDue != null && newDue != item.dueMs && !item.needsConfirm) {
                val updated = GeminiTalkStore.updateCoachItem(app, item.id) { c ->
                    c.copy(
                        dueMs = newDue,
                        preNudgeAtMs = GeminiTalk.singleReminderTimeMs(newDue, now, adjustOutOfQuiet = adjustQuiet),
                        postAskAtMs = null,
                        preNudgeSent = false,
                        postAskSent = false,
                        preNudgeDismissed = false,
                        remindersAnnounced = true,
                        armError = null,
                    )
                }
                if (updated != null) GeminiCoachAlarms.arm(app, updated)
            }
        }
    }

    private fun toArrivedItem(e: CatalogueEntry): GeminiTalk.ArrivedItem {
        val kindLabel = when {
            "Appointment" in e.kinds -> "appointment"
            "Project" in e.kinds -> "project"
            "Task" in e.kinds -> "to-do"
            "Note" in e.kinds -> "note"
            "Resource" in e.kinds -> "resource"
            "Area" in e.kinds -> "area"
            else -> "item"
        }
        val where = when {
            "Appointment" in e.kinds || e.dueMs != null || e.startsMs != null -> "Coming up"
            "Project" in e.kinds -> "Working on"
            "Task" in e.kinds -> "To do"
            else -> "My things"
        }
        val whenMs = e.startsMs ?: e.dueMs
        val dateLabel = whenMs?.let { PhoneFaint.formatDateLabel(it) }
        return GeminiTalk.ArrivedItem(e.id, e.title, kindLabel, where, dateLabel = dateLabel)
    }

    fun verdict(context: Context): GeminiTalk.SaveVerdict {
        val p = GeminiTalkStore.pending(context)
        if (!p.active) return GeminiTalk.SaveVerdict(GeminiTalk.SaveStatus.IDLE, "")
        val coachItems = GeminiTalkStore.coachItems(context)
        val arrivedWithReminders = p.arrived.map { item ->
            val coach = coachItems.firstOrNull { it.aboutId == item.id || it.id == item.id }
            val active = coach != null && KeptPlan.hasActiveReminder(
                preNudgeAtMs = coach.preNudgeAtMs,
                preNudgeSent = coach.preNudgeSent,
                remindersUndone = coach.remindersUndone,
                needsConfirm = coach.needsConfirm,
                answer = coach.answer,
                armError = coach.armError,
            )
            item.copy(hasReminder = active)
        }
        return GeminiTalk.judgeSave(
            GeminiTalk.CheckInput(
                active = true,
                channel = p.channel,
                baselineVersion = p.baselineVersion,
                latestVersion = p.latestVersion,
                checkAbility = checkAbility(context),
                timedOut = p.timedOut,
                words = p.words,
                wordsKept = p.wordsKept,
                appInstalled = GeminiHandOff.installed(context),
                hasSavedMemoryConfig = AndroidPlatform.jarvis(context).memory.settings.hasSavedMemoryConfig,
                skillAdded = AndroidPlatform.jarvis(context).memory.settings.skillAdded,
                arrivedItems = arrivedWithReminders,
                baselineCatalogueEmpty = p.baselineCatalogueEmpty,
                startedAtMs = p.startedAtMs,
                waitStartedAtMs = p.waitStartedAtMs,
                nowMs = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * W46 + W44: Keeps or updates a plan on this phone using the existing `PhoneFaint` + `GeminiTalkStore`
     * + `GeminiCoachAlarms` (no database, key, email, or model call).
     * Arms at most ONE reminder, and ONLY when [remindAtMs] was explicitly chosen/stated before calling.
     */
    fun keepPlan(
        context: Context,
        rawWords: String,
        selectedDateMs: Long?,
        remindAtMs: Long?,
        source: String = KeptPlan.SOURCE_PLAN,
        existingId: String? = null,
    ): Faint.Item? {
        val app = context.applicationContext
        val clean = rawWords.trim()
        if (clean.isEmpty()) return null
        val now = System.currentTimeMillis()
        val dateLabel = selectedDateMs?.let { PhoneFaint.formatDateLabel(it) }
        val saved = if (existingId != null) {
            val wordsOk = PhoneFaint.fixWords(app, existingId, clean)
            PhoneFaint.fixDate(app, existingId, selectedDateMs, dateLabel, syncAlarms = false)
            if (wordsOk) PhoneFaint.list(app).firstOrNull { it.id == existingId } else null
        } else {
            PhoneFaint.keepPlan(app, clean, selectedDateMs, dateLabel, source = source)
        } ?: return null

        val adjustQuiet: (Long) -> Long = { ms -> VoiceSnapshot.nextQuietEndMs(app, ms) }
        val safeRemindMs = if (remindAtMs != null && selectedDateMs != null) {
            GeminiTalk.singleReminderTimeMs(
                dueMs = selectedDateMs,
                nowMs = now,
                chosenAtMs = remindAtMs,
                adjustOutOfQuiet = adjustQuiet,
            )
        } else {
            null
        }
        val title = KeptPlan.shortTitle(clean)
        val existingCoach = GeminiTalkStore.coachItems(app).firstOrNull { it.id == saved.id }
        val coachItem = GeminiTalk.CoachItem(
            id = saved.id,
            title = title,
            dueMs = selectedDateMs,
            nextStep = GeminiTalk.extractNextStep(clean, title),
            fromMemory = existingCoach?.fromMemory ?: false,
            aboutId = existingCoach?.aboutId,
            visibility = if (PrivacyPolicy.isSensitive(null, clean)) "private" else "normal",
            preNudgeAtMs = safeRemindMs,
            preNudgeSent = false,
            postAskAtMs = null,
            postAskSent = false,
            answer = null,
            remindersAnnounced = safeRemindMs != null,
            remindersUndone = false,
            createdMs = existingCoach?.createdMs ?: now,
            preNudgeDismissed = false,
            needsConfirm = false,
            armError = null,
        )
        GeminiTalkStore.upsertCoachItem(app, coachItem)
        if (safeRemindMs != null) {
            GeminiCoachAlarms.arm(app, coachItem)
        } else {
            GeminiCoachAlarms.cancel(app, coachItem.id)
        }
        return saved
    }

    /** W44: Explicitly sets/changes the single reminder on a kept plan (after the person saw the time stated). */
    fun setPlanReminder(context: Context, itemId: String, dueMs: Long, remindAtMs: Long) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val adjustQuiet: (Long) -> Long = { ms -> VoiceSnapshot.nextQuietEndMs(app, ms) }
        val safeRemind = GeminiTalk.singleReminderTimeMs(dueMs, now, chosenAtMs = remindAtMs, adjustOutOfQuiet = adjustQuiet)
            ?: return
        val existing = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId }
        val faint = PhoneFaint.list(app).firstOrNull { it.id == itemId }
        val updated = if (existing != null) {
            GeminiTalkStore.updateCoachItem(app, itemId) { c ->
                c.copy(
                    dueMs = dueMs,
                    preNudgeAtMs = safeRemind,
                    postAskAtMs = null,
                    preNudgeSent = false,
                    postAskSent = false,
                    preNudgeDismissed = false,
                    needsConfirm = false,
                    answer = null,
                    remindersAnnounced = true,
                    remindersUndone = false,
                    armError = null,
                )
            }
        } else if (faint != null) {
            val title = KeptPlan.shortTitle(faint.words)
            GeminiTalk.CoachItem(
                id = faint.id,
                title = title,
                dueMs = dueMs,
                nextStep = GeminiTalk.extractNextStep(faint.words, title),
                fromMemory = false,
                aboutId = null,
                visibility = if (PrivacyPolicy.isSensitive(null, faint.words)) "private" else "normal",
                preNudgeAtMs = safeRemind,
                postAskAtMs = null,
                remindersAnnounced = true,
                remindersUndone = false,
                createdMs = faint.createdMs,
                preNudgeDismissed = false,
                needsConfirm = false,
            ).also { GeminiTalkStore.upsertCoachItem(app, it) }
        } else {
            null
        } ?: return
        GeminiCoachAlarms.arm(app, updated ?: return)
    }

    /** W44: One-tap "Stop this" — cancels the alarm and marks the reminder stopped while keeping the plan itself. */
    fun stopReminder(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiCoachAlarms.cancel(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(remindersUndone = true, remindersAnnounced = false, armError = null)
        }
    }

    /** W46: Explicitly deletes a kept plan from `PhoneFaint`, `GeminiTalkStore`, and cancels its alarm. */
    fun deleteKeptPlan(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiCoachAlarms.cancel(app, itemId)
        GeminiTalkStore.removeCoachItem(app, itemId)
        PhoneFaint.delete(app, itemId)
    }

    /** Fix #3: person explicitly confirmed "Yes, remind me" for an arrived memory item or kept hand-off. */
    fun confirmMemoryRemind(context: Context, itemId: String) {
        val app = context.applicationContext
        val item = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId } ?: return
        val due = item.dueMs ?: return
        val now = System.currentTimeMillis()
        val adjustQuiet: (Long) -> Long = { ms -> VoiceSnapshot.nextQuietEndMs(app, ms) }
        val chosen = item.preNudgeAtMs?.takeIf { it > now }
        val singleAt = GeminiTalk.singleReminderTimeMs(due, now, chosenAtMs = chosen, adjustOutOfQuiet = adjustQuiet)
        val updated = GeminiTalkStore.updateCoachItem(app, itemId) { c ->
            c.copy(
                needsConfirm = false,
                preNudgeAtMs = singleAt,
                postAskAtMs = null,
                preNudgeSent = false,
                postAskSent = false,
                preNudgeDismissed = false,
                remindersAnnounced = singleAt != null,
                remindersUndone = false,
                armError = null,
            )
        } ?: return
        GeminiCoachAlarms.arm(app, updated)
    }

    /** Fix #3: person tapped "No thanks" on "Remind me?". */
    fun declineMemoryRemind(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiCoachAlarms.cancel(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) {
            it.copy(needsConfirm = false, remindersAnnounced = false, answer = "no_remind")
        }
    }

    fun setItemDate(context: Context, itemId: String, dueMs: Long) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val adjustQuiet: (Long) -> Long = { ms -> VoiceSnapshot.nextQuietEndMs(app, ms) }
        val singleAt = GeminiTalk.singleReminderTimeMs(dueMs, now, adjustOutOfQuiet = adjustQuiet)
        val updated = GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(
                dueMs = dueMs,
                preNudgeAtMs = singleAt,
                postAskAtMs = null,
                preNudgeSent = false,
                postAskSent = false,
                preNudgeDismissed = false,
                needsConfirm = false,
                answer = null,
                remindersAnnounced = singleAt != null,
                remindersUndone = false,
                armError = null,
            )
        } ?: return
        GeminiCoachAlarms.arm(app, updated)
    }

    /** Fix #7: called from PhoneFaint when a "gemini"-sourced item is marked "Not doing it". */
    fun onKeptNotDoing(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiCoachAlarms.cancel(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) {
            it.copy(remindersUndone = true, remindersAnnounced = false, answer = "not_doing")
        }
    }

    /** Fix #7: called from PhoneFaint when a "gemini"-sourced item is brought back. */
    fun onKeptBroughtBack(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiTalkStore.updateCoachItem(app, itemId) {
            it.copy(remindersUndone = false, answer = null)
        }
    }

    fun undoReminders(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiCoachAlarms.cancel(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(remindersUndone = true, remindersAnnounced = false, armError = null)
        }
    }

    fun dismissReminderNotice(context: Context, itemId: String) {
        GeminiTalkStore.updateCoachItem(context.applicationContext, itemId) { it.copy(remindersAnnounced = false) }
    }

    /** Fix #8: dismissing the pre-nudge card sets `preNudgeDismissed` (distinct from notification-sent). */
    fun dismissPreNudge(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiTalkStore.updateCoachItem(app, itemId) { it.copy(preNudgeDismissed = true) }
    }

    fun answerItem(context: Context, itemId: String, happened: Boolean) {
        val app = context.applicationContext
        GeminiCoachAlarms.cancel(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(
                preNudgeSent = true,
                preNudgeDismissed = true,
                postAskSent = true,
                answer = if (happened) "yes" else "not_yet",
                remindersAnnounced = false,
            )
        }
    }

    fun isContainedNow(context: Context, item: GeminiTalk.CoachItem): Boolean {
        if (item.aboutId.isNullOrBlank()) return false
        val catById = runCatching {
            AndroidPlatform.jarvis(context).memory.livingCatalogue().associateBy { it.id }
        }.getOrDefault(emptyMap())
        return !ContainmentGate.checkById(item.aboutId, catById, System.currentTimeMillis(), item.title).show
    }

    /** True when the active result card already tells the person memory is signed out / not set up. */
    fun isShowingSignedOutVerdict(context: Context, paymentMode: Boolean): Boolean {
        if (paymentMode) return false
        val p = GeminiTalkStore.pending(context)
        if (!p.active) return false
        val v = verdict(context)
        return v.status != GeminiTalk.SaveStatus.IDLE && v.signedOutNotice
    }

    /** W44: honest single-reminder summary — never says "Reminder set" when notifications are off or scheduling failed. */
    fun formatRemindersSummary(item: GeminiTalk.CoachItem): String? {
        if (item.remindersUndone || item.needsConfirm || item.dueMs == null) return null
        val err = item.armError
        val preAt = item.preNudgeAtMs?.takeIf { !item.preNudgeSent && !item.preNudgeDismissed }
        val whenLabel = preAt?.let { PhoneFaint.formatDateLabel(it) }
        return when {
            err != null && whenLabel == null -> "${item.title}: $err"
            err != null -> "${item.title}: $err ($whenLabel)"
            whenLabel == null -> null
            else -> "Reminder set for ${item.title}: $whenLabel."
        }
    }

    fun dismissPending(context: Context) {
        launchJob?.cancel()
        watchJob?.cancel()
        GeminiTalkStore.clearPending(context.applicationContext)
    }
}
