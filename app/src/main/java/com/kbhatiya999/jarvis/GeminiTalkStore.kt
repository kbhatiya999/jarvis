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
import com.kbhatiya999.jarvis.domain.FreeWords
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import com.kbhatiya999.jarvis.domain.ReminderAsk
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
    private const val KEY_PENDING_KEPT_ID = "pending_kept_id"
    private const val KEY_PENDING_KEPT_IN_CARD = "pending_kept_in_card"
    private const val KEY_SIGNED_OUT_IGNORED_DAY = "signed_out_home_ignored_day"
    private const val KEY_SIGNED_OUT_RETURNED_DAY = "signed_out_home_returned_day"
    private const val KEY_SIGNED_OUT_IGNORE_COUNT = "signed_out_home_ignore_count"
    private const val KEY_COACH_ITEMS = "coach_items"
    private const val KEY_REMINDER_ASKS = "reminder_asks"
    private const val KEY_TYPE_HINT_SEEN = "saw_type_for_reminder_hint"
    private const val KEY_SNOOZED_CARD_PREFIX = "needs_you_snoozed_"
    private const val KEY_SAVE_NOTICE_IGNORED_DAY = "save_notice_ignored_day"
    private const val KEY_SAVE_NOTICE_RETURNED_DAY = "save_notice_returned_day"
    private const val KEY_SAVE_NOTICE_IGNORE_COUNT = "save_notice_ignore_count"
    private const val KEY_SAVE_NOTICE_SETUP_ATTEMPT = "save_notice_setup_attempt"
    private const val KEY_PLAN_UNDOS = "plan_undos"
    private const val MAX_NON_DELETE_UNDOS = 20
    private const val DELETED_UNDO_TTL_MS = 24L * 60L * 60L * 1000L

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
        val keptItemId: String? = null,
        val keptInCard: Boolean = false,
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

    /** W65: Undo the most recent "Not now" on the signed-out memory line so it returns immediately. */
    fun undoIgnoreSignedOutLine(context: Context) {
        synchronized(lock) {
            val p = prefs(context)
            val prevCount = (p.getInt(KEY_SIGNED_OUT_IGNORE_COUNT, 0) - 1).coerceAtLeast(0)
            val edit = p.edit().putInt(KEY_SIGNED_OUT_IGNORE_COUNT, prevCount)
            if (prevCount == 0) {
                edit.remove(KEY_SIGNED_OUT_IGNORED_DAY)
                edit.remove(KEY_SIGNED_OUT_RETURNED_DAY)
            }
            edit.apply()
        }
        bump()
    }

    /** W38 (D-135): Clears ignore state once memory is signed in so a future sign-out starts fresh. */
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
            keptItemId = p.getString(KEY_PENDING_KEPT_ID, null)?.takeIf { it.isNotBlank() },
            keptInCard = p.getBoolean(KEY_PENDING_KEPT_IN_CARD, false),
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
            if (!state.keptItemId.isNullOrBlank()) edit.putString(KEY_PENDING_KEPT_ID, state.keptItemId)
            else edit.remove(KEY_PENDING_KEPT_ID)
            edit.putBoolean(KEY_PENDING_KEPT_IN_CARD, state.keptInCard)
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
                .remove(KEY_PENDING_KEPT_ID)
                .remove(KEY_PENDING_KEPT_IN_CARD)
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
            // Review fix #6: never trim items whose reminder is still pending.
            val kept = GeminiTalk.trimCoachItems(items, maxInactive = 30)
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

    // ---- W57/W60: Brief one-time hint & app-private reminder asks

    fun hasSeenTypeForReminderHint(context: Context): Boolean = synchronized(lock) {
        prefs(context).getBoolean(KEY_TYPE_HINT_SEEN, false)
    }

    fun markTypeForReminderHintSeen(context: Context) {
        val changed = synchronized(lock) {
            val p = prefs(context)
            if (p.getBoolean(KEY_TYPE_HINT_SEEN, false)) false
            else {
                p.edit().putBoolean(KEY_TYPE_HINT_SEEN, true).apply()
                true
            }
        }
        if (changed) bump()
    }

    fun reminderAsks(context: Context): List<ReminderAsk.Ask> = synchronized(lock) {
        ReminderAsk.decode(prefs(context).getString(KEY_REMINDER_ASKS, "").orEmpty())
    }

    fun saveReminderAsks(context: Context, asks: List<ReminderAsk.Ask>) {
        synchronized(lock) {
            // Keep every PENDING ask (never trim an unoffered/unanswered ask); cap inactive history at 40.
            val (pending, inactive) = asks.partition { it.status == ReminderAsk.Status.PENDING }
            val kept = (pending + inactive.sortedByDescending { it.createdMs }.take(40))
                .sortedByDescending { it.createdMs }
            prefs(context).edit().putString(KEY_REMINDER_ASKS, ReminderAsk.encode(kept)).apply()
        }
        bump()
    }

    fun upsertReminderAsk(context: Context, ask: ReminderAsk.Ask): ReminderAsk.Ask {
        val current = reminderAsks(context)
        val idx = current.indexOfFirst {
            it.id == ask.id ||
                (it.status == ReminderAsk.Status.PENDING && KeptPlan.isDuplicatePlan(it.words, ask.words))
        }
        val stored = if (idx >= 0) {
            val old = current[idx]
            old.copy(
                attemptId = ask.attemptId.ifBlank { old.attemptId },
                keptItemId = ask.keptItemId ?: old.keptItemId,
                words = ask.words,
                dueMs = ask.dueMs ?: old.dueMs,
                dateLabel = ask.dateLabel ?: old.dateLabel,
                status = if (old.status == ReminderAsk.Status.PENDING) ask.status else old.status,
                explicitAsk = old.explicitAsk || ask.explicitAsk,
                answeredAtMs = if (old.status == ReminderAsk.Status.PENDING) ask.answeredAtMs else old.answeredAtMs,
            )
        } else {
            ask
        }
        val next = if (idx >= 0) {
            current.mapIndexed { i, old -> if (i == idx) stored else old }
        } else {
            listOf(stored) + current
        }
        saveReminderAsks(context, next)
        return stored
    }

    /** W72: Restores an exact previous [ReminderAsk.Ask] snapshot unconditionally (for Undo). */
    fun restoreReminderAsk(context: Context, ask: ReminderAsk.Ask) {
        val current = reminderAsks(context)
        val idx = current.indexOfFirst { it.id == ask.id }
        val next = if (idx >= 0) {
            current.mapIndexed { i, old -> if (i == idx) ask else old }
        } else {
            listOf(ask) + current
        }
        saveReminderAsks(context, next)
    }

    fun updateReminderAsk(
        context: Context,
        id: String,
        transform: (ReminderAsk.Ask) -> ReminderAsk.Ask,
    ): ReminderAsk.Ask? {
        val current = reminderAsks(context)
        var updated: ReminderAsk.Ask? = null
        val next = current.map { a ->
            if (a.id == id) transform(a).also { updated = it } else a
        }
        if (updated != null) saveReminderAsks(context, next)
        return updated
    }

    fun settleReminderAskReturns(context: Context, nowMs: Long) {
        val changed = synchronized(lock) {
            val p = prefs(context)
            val current = ReminderAsk.decode(p.getString(KEY_REMINDER_ASKS, "").orEmpty())
            val (next, dirty) = ReminderAsk.settleReturns(current, nowMs)
            if (dirty) {
                p.edit().putString(KEY_REMINDER_ASKS, ReminderAsk.encode(next)).apply()
            }
            dirty
        }
        if (changed) bump()
    }

    // ---- W65: Per-day "Not now" snooze for non-ask card items

    fun isNeedsYouSnoozed(context: Context, key: String, todayIso: String): Boolean = synchronized(lock) {
        val day = prefs(context).getString(KEY_SNOOZED_CARD_PREFIX + key, null) ?: return@synchronized false
        todayIso <= day
    }

    fun snoozeNeedsYou(context: Context, key: String, todayIso: String) {
        synchronized(lock) {
            prefs(context).edit().putString(KEY_SNOOZED_CARD_PREFIX + key, todayIso).apply()
        }
        bump()
    }

    fun clearNeedsYouSnooze(context: Context, key: String) {
        synchronized(lock) {
            prefs(context).edit().remove(KEY_SNOOZED_CARD_PREFIX + key).apply()
        }
        bump()
    }

    // ---- W72: Separate lower memory-save notice ("Not now" returns once tomorrow, no sound/notification)

    fun shouldShowSaveNotice(context: Context, todayIso: String): Boolean = synchronized(lock) {
        val p = prefs(context)
        ReminderAsk.showSaveNoticeToday(
            todayIso = todayIso,
            ignoredDayIso = p.getString(KEY_SAVE_NOTICE_IGNORED_DAY, null),
            ignoreCount = p.getInt(KEY_SAVE_NOTICE_IGNORE_COUNT, 0),
            returnedDayIso = p.getString(KEY_SAVE_NOTICE_RETURNED_DAY, null),
        )
    }

    fun markSaveNoticeShown(context: Context, todayIso: String) {
        synchronized(lock) {
            val p = prefs(context)
            val count = p.getInt(KEY_SAVE_NOTICE_IGNORE_COUNT, 0)
            val ignoredDay = p.getString(KEY_SAVE_NOTICE_IGNORED_DAY, null)
            val returnedDay = p.getString(KEY_SAVE_NOTICE_RETURNED_DAY, null)
            if (count == 1 && ignoredDay != null && todayIso > ignoredDay && returnedDay == null) {
                p.edit().putString(KEY_SAVE_NOTICE_RETURNED_DAY, todayIso).apply()
            }
        }
    }

    fun snoozeSaveNotice(context: Context, todayIso: String) {
        synchronized(lock) {
            val p = prefs(context)
            val nextCount = (p.getInt(KEY_SAVE_NOTICE_IGNORE_COUNT, 0) + 1).coerceAtMost(2)
            p.edit()
                .putString(KEY_SAVE_NOTICE_IGNORED_DAY, todayIso)
                .remove(KEY_SAVE_NOTICE_RETURNED_DAY)
                .putInt(KEY_SAVE_NOTICE_IGNORE_COUNT, nextCount)
                .apply()
        }
        bump()
    }

    fun resetSaveNotice(context: Context) {
        synchronized(lock) {
            prefs(context).edit()
                .remove(KEY_SAVE_NOTICE_IGNORED_DAY)
                .remove(KEY_SAVE_NOTICE_RETURNED_DAY)
                .putInt(KEY_SAVE_NOTICE_IGNORE_COUNT, 0)
                .remove(KEY_SAVE_NOTICE_SETUP_ATTEMPT)
                .apply()
        }
        bump()
    }

    fun saveNoticeSetupAttempt(context: Context): String? = synchronized(lock) {
        prefs(context).getString(KEY_SAVE_NOTICE_SETUP_ATTEMPT, null)?.takeIf { it.isNotBlank() }
    }

    fun markSaveNoticeSetupStarted(context: Context, attemptId: String) {
        synchronized(lock) {
            prefs(context).edit().putString(KEY_SAVE_NOTICE_SETUP_ATTEMPT, attemptId).apply()
        }
        bump()
    }

    fun clearSaveNoticeSetupStarted(context: Context) {
        synchronized(lock) {
            prefs(context).edit().remove(KEY_SAVE_NOTICE_SETUP_ATTEMPT).apply()
        }
        bump()
    }

    // ---- 145/40.127: Persisted list of Undo snapshots for kept-plan Delete / Stop / Done

    private fun prunePlanUndos(
        items: List<GeminiTalkController.PlanActionSnapshot>,
        nowMs: Long,
    ): List<GeminiTalkController.PlanActionSnapshot> {
        val deletes = items.filter {
            it.kind == GeminiTalkController.PlanActionKind.DELETED &&
                nowMs - it.actionAtMs < DELETED_UNDO_TTL_MS
        }
        val others = items.filter { it.kind != GeminiTalkController.PlanActionKind.DELETED }
            .sortedByDescending { it.actionAtMs }
            .take(MAX_NON_DELETE_UNDOS)
        return (deletes + others).sortedByDescending { it.actionAtMs }
    }

    fun planUndos(context: Context): List<GeminiTalkController.PlanActionSnapshot> = synchronized(lock) {
        val p = prefs(context)
        val decoded = decodePlanUndos(p.getString(KEY_PLAN_UNDOS, "").orEmpty())
        val pruned = prunePlanUndos(decoded, System.currentTimeMillis())
        if (pruned.size != decoded.size) {
            p.edit().putString(KEY_PLAN_UNDOS, encodePlanUndos(pruned)).apply()
        }
        pruned
    }

    fun addPlanUndo(context: Context, snapshot: GeminiTalkController.PlanActionSnapshot) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val p = prefs(context)
            // Drop any earlier non-delete (Stop/Done) entries for this itemId before recording a new action.
            val current = decodePlanUndos(p.getString(KEY_PLAN_UNDOS, "").orEmpty())
                .filterNot {
                    it.id == snapshot.id ||
                        (it.itemId == snapshot.itemId && it.kind != GeminiTalkController.PlanActionKind.DELETED)
                }
            val kept = prunePlanUndos(listOf(snapshot) + current, now)
            p.edit().putString(KEY_PLAN_UNDOS, encodePlanUndos(kept)).apply()
        }
        bump()
    }

    /** 145/40.127 Drops every earlier Stop/Done Undo entry for [itemId] (leaves DELETED entries alone). */
    fun clearNonDeletePlanUndos(context: Context, itemId: String) {
        val now = System.currentTimeMillis()
        val changed = synchronized(lock) {
            val p = prefs(context)
            val current = decodePlanUndos(p.getString(KEY_PLAN_UNDOS, "").orEmpty())
            val next = prunePlanUndos(
                current.filterNot {
                    it.itemId == itemId && it.kind != GeminiTalkController.PlanActionKind.DELETED
                },
                now,
            )
            if (next.size == current.size) {
                false
            } else {
                p.edit().putString(KEY_PLAN_UNDOS, encodePlanUndos(next)).apply()
                true
            }
        }
        if (changed) bump()
    }

    fun removePlanUndo(context: Context, undoId: String) {
        val changed = synchronized(lock) {
            val p = prefs(context)
            val current = decodePlanUndos(p.getString(KEY_PLAN_UNDOS, "").orEmpty())
            val next = current.filterNot { it.id == undoId }
            if (next.size == current.size) {
                false
            } else {
                p.edit().putString(KEY_PLAN_UNDOS, encodePlanUndos(next)).apply()
                true
            }
        }
        if (changed) bump()
    }

    private fun encodePlanUndos(items: List<GeminiTalkController.PlanActionSnapshot>): String =
        items.joinToString("\n") { snap ->
            listOf(
                esc(snap.id),
                snap.kind.name,
                esc(snap.itemId),
                snap.actionAtMs.toString(),
                esc(snap.faintItem?.let { Faint.encode(listOf(it)) }.orEmpty()),
                esc(snap.coachItem?.let { GeminiTalk.encodeCoachItems(listOf(it)) }.orEmpty()),
                esc(if (snap.droppedAsks.isEmpty()) "" else ReminderAsk.encode(snap.droppedAsks)),
                esc(snap.prevPendingAttemptId.orEmpty()),
                esc(snap.prevPendingKeptId.orEmpty()),
                if (snap.prevPendingWordsKept) "1" else "0",
                if (snap.prevPendingDatesKept) "1" else "0",
                if (snap.prevPendingKeptInCard) "1" else "0",
            ).joinToString("\t")
        }

    private fun decodePlanUndos(raw: String): List<GeminiTalkController.PlanActionSnapshot> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val p = line.split('\t')
            if (p.size < 12) return@mapNotNull null
            val id = unesc(p[0]).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val kind = runCatching { GeminiTalkController.PlanActionKind.valueOf(p[1]) }.getOrNull()
                ?: return@mapNotNull null
            val itemId = unesc(p[2]).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val actionAtMs = p[3].toLongOrNull() ?: 0L
            val faintRaw = unesc(p[4])
            val coachRaw = unesc(p[5])
            val asksRaw = unesc(p[6])
            GeminiTalkController.PlanActionSnapshot(
                id = id,
                kind = kind,
                itemId = itemId,
                actionAtMs = actionAtMs,
                faintItem = if (faintRaw.isNotEmpty()) Faint.decode(faintRaw).firstOrNull() else null,
                coachItem = if (coachRaw.isNotEmpty()) GeminiTalk.decodeCoachItems(coachRaw).firstOrNull() else null,
                droppedAsks = if (asksRaw.isNotEmpty()) ReminderAsk.decode(asksRaw) else emptyList(),
                prevPendingAttemptId = unesc(p[7]).takeIf { it.isNotEmpty() },
                prevPendingKeptId = unesc(p[8]).takeIf { it.isNotEmpty() },
                prevPendingWordsKept = p[9] == "1",
                prevPendingDatesKept = p[10] == "1",
                prevPendingKeptInCard = p[11] == "1",
            )
        }.toList()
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

    data class NoteResult(
        val wordsKept: Boolean,
        val datesKept: Boolean,
        val keptItemId: String?,
        val askedReminder: Boolean,
        val askId: String?,
    )

    /**
     * W60: Keeps typed words and any reminder ask (with parsed time if any, reusing [FreeWords.asksForReminder]
     * and [PhoneFaint.parseAllDates]) in app-private storage BEFORE Gemini opens.
     * Works signed out, with empty memory, after restart, and for timed-out talks.
     * NEVER arms an alarm and never overwrites an existing kept plan or active/stopped reminder.
     */
    fun noteWordsBeforeLeaving(
        context: Context,
        rawWords: String,
        attemptId: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): NoteResult {
        val app = context.applicationContext
        val words = rawWords.trim()
        if (words.isEmpty()) {
            return NoteResult(
                wordsKept = false,
                datesKept = false,
                keptItemId = null,
                askedReminder = false,
                askId = null,
            )
        }
        // 145/40.116 Never store heavy-moment words in PhoneFaint or reminder asks.
        if (com.kbhatiya999.jarvis.domain.DistressCheck.isHeavy(words) && !HeavyMomentStore.isCurrentlyBypassed(words)) {
            return NoteResult(
                wordsKept = false,
                datesKept = false,
                keptItemId = null,
                askedReminder = false,
                askId = null,
            )
        }
        val asked = FreeWords.asksForReminder(words)
        val allDates = PhoneFaint.parseAllDates(words)
        val chosenDate = allDates.firstOrNull { it.first > nowMs } ?: allDates.firstOrNull()
        val dueMs = chosenDate?.first
        val dateLabel = chosenDate?.second

        val allFaint = PhoneFaint.list(app)
        val existingFaint = allFaint.firstOrNull {
            KeptPlan.isCoachedSource(it.source) &&
                it.state != Faint.State.NOT_DOING &&
                KeptPlan.isDuplicatePlan(it.words, words)
        }
        val kept = existingFaint ?: PhoneFaint.keepPlan(
            app,
            words,
            dueMs,
            dateLabel,
            source = KeptPlan.SOURCE_GEMINI,
            preserveExistingDate = true,
        )
        val keptId = kept?.id
        val wordsKept = kept != null
        val effectiveDue = dueMs ?: existingFaint?.dateMs
        val effectiveLabel = dateLabel ?: existingFaint?.dateLabel
        val datesKept = kept != null && (kept.dateMs != null || effectiveDue != null)
        // Blocker 1: Offer a reminder for explicit "remind me" asks AND for dated words with no explicit ask.
        val shouldOffer = asked || effectiveDue != null

        var askId: String? = null
        if (shouldOffer) {
            val stored = GeminiTalkStore.upsertReminderAsk(
                app,
                ReminderAsk.Ask(
                    id = "rask-" + UUID.randomUUID().toString().take(8),
                    attemptId = attemptId,
                    keptItemId = keptId,
                    words = words,
                    dueMs = effectiveDue,
                    dateLabel = effectiveLabel,
                    createdMs = nowMs,
                    status = ReminderAsk.Status.PENDING,
                    explicitAsk = asked,
                ),
            )
            askId = stored.id
        }
        return NoteResult(
            wordsKept = wordsKept,
            datesKept = datesKept,
            keptItemId = keptId,
            askedReminder = asked,
            askId = askId,
        )
    }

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
        // 145/40.116 Never launch Gemini or save pending words for a heavy moment.
        if (HeavyMomentStore.triggerIfHeavy(
                context = app,
                rawWords = rawWords,
                onContinue = { continued -> startTalk(app, continued, preferred, rememberChoice, reuseKeptItem, onResult) },
            )
        ) {
            onResult(LaunchResult(ok = false, message = ""))
            return
        }
        if (AndroidPlatform.paymentOn(app)) {
            onResult(LaunchResult(ok = false, message = "Stopped while paying. Start again to talk with Gemini."))
            return
        }
        if (rememberChoice) GeminiTalkStore.setPreferredChannel(app, preferred)
        launchJob?.cancel()
        watchJob?.cancel()

        launchJob = scope.launch {
            try {
                if (AndroidPlatform.paymentOn(app)) {
                    withContext(Dispatchers.Main) {
                        onResult(LaunchResult(ok = false, message = "Stopped while paying. Start again to talk with Gemini."))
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

                // W57/W60: Brief hint is shown only before leaving for Gemini the first time.
                GeminiTalkStore.markTypeForReminderHintSeen(app)

                // W60: Save typed words and any reminder ask BEFORE Gemini opens so signed-out, empty-memory,
                // restarted, or timed-out talks never lose them. Zero alarms are armed here.
                val preSaved: NoteResult? = if (words.isNotBlank() && !reuseKeptItem) {
                    noteWordsBeforeLeaving(app, words, nowMs = now)
                } else {
                    null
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

                // Launch Gemini on the Main thread right after baseline capture & W60 pre-save.
                val host = memory.handOffHost
                val rawLaunchMsg = withContext(Dispatchers.Main) {
                    if (AndroidPlatform.paymentOn(app)) {
                        "Stopped while paying. Start again to talk with Gemini."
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

                val wordsKept = when {
                    preSaved != null -> preSaved.wordsKept
                    reuseKeptItem && existingPending.active -> existingPending.wordsKept
                    else -> false
                }
                val datesKept = when {
                    preSaved != null -> preSaved.datesKept
                    reuseKeptItem && existingPending.active -> existingPending.datesKept
                    else -> false
                }
                val keptItemId: String? = when {
                    preSaved != null -> preSaved.keptItemId
                    reuseKeptItem && existingPending.active -> existingPending.keptItemId
                    else -> null
                }

                memory.handOffStarted()

                val attemptId = "gt-" + UUID.randomUUID().toString().take(10)
                preSaved?.askId?.let { aid ->
                    GeminiTalkStore.updateReminderAsk(app, aid) { it.copy(attemptId = attemptId) }
                }
                if (reuseKeptItem && existingPending.active) {
                    GeminiTalkStore.reminderAsks(app)
                        .firstOrNull { it.status == ReminderAsk.Status.PENDING && it.attemptId == existingPending.attemptId }
                        ?.let { ask ->
                            GeminiTalkStore.updateReminderAsk(app, ask.id) { it.copy(attemptId = attemptId) }
                        }
                }
                // Clear any previous talk's "Not now" snooze for the W65 save-unconfirmed slot & W72 save notice.
                // When re-sending saved words (reuseKeptItem), carry the setup-attempt mark onto the new attemptId
                // so "Working" can show once SaveStatus.SAVED arrives.
                val prevSetupAttempt = GeminiTalkStore.saveNoticeSetupAttempt(app)
                GeminiTalkStore.clearNeedsYouSnooze(app, "save_unconfirmed")
                GeminiTalkStore.resetSaveNotice(app)
                if (reuseKeptItem && existingPending.active && prevSetupAttempt == existingPending.attemptId) {
                    GeminiTalkStore.markSaveNoticeSetupStarted(app, attemptId)
                }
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
                    keptItemId = keptItemId,
                    keptInCard = false,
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
            val adjustQuiet: (Long) -> Long = { ms -> VoiceSnapshot.nextQuietEndMs(context, ms) }
            val existingCoach = GeminiTalkStore.coachItems(context)
            val allAsks = GeminiTalkStore.reminderAsks(context)
            for (e in arrivedEntries) {
                if (e.id !in matchedIds) continue
                val dueMs = e.startsMs ?: e.dueMs ?: continue
                if (dueMs <= now) continue
                val proposedRemindAt = GeminiTalk.singleReminderTimeMs(dueMs, now, adjustOutOfQuiet = adjustQuiet)
                    ?: adjustQuiet(dueMs).takeIf { it > now }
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
                    val coveredByAsk = ReminderAsk.coversCoachOffer(
                        asks = allAsks,
                        itemId = existing.id,
                        itemAboutId = e.id,
                        itemTitle = e.title,
                        itemCreatedMs = existing.createdMs,
                    )
                    GeminiTalkStore.updateCoachItem(context, existing.id) { c ->
                        if (wasUndated && !coveredByAsk) {
                            c.copy(
                                fromMemory = true,
                                aboutId = e.id,
                                visibility = e.visibility,
                                dueMs = dueMs,
                                preNudgeAtMs = proposedRemindAt,
                                needsConfirm = proposedRemindAt != null,
                                remindersAnnounced = false,
                            )
                        } else {
                            c.copy(fromMemory = true, aboutId = e.id, visibility = e.visibility)
                        }
                    }
                    continue
                }
                // Blocker 2: If a ReminderAsk (PENDING, SET, REFUSED, DONE, or DROPPED) already owns this offer,
                // never create a duplicate mem- CoachItem awaiting confirmation.
                val newMemId = "mem-" + e.id
                if (ReminderAsk.coversCoachOffer(allAsks, newMemId, e.id, e.title, now)) {
                    continue
                }
                val coach = GeminiTalk.CoachItem(
                    id = newMemId,
                    title = e.title,
                    dueMs = dueMs,
                    nextStep = e.nextTask?.takeIf { it.isNotBlank() } ?: GeminiTalk.extractNextStep(e.title, e.title),
                    fromMemory = true,
                    aboutId = e.id,
                    visibility = e.visibility,
                    preNudgeAtMs = proposedRemindAt,
                    postAskAtMs = null,
                    remindersAnnounced = false,
                    remindersUndone = false,
                    createdMs = now,
                    preNudgeDismissed = false,
                    needsConfirm = proposedRemindAt != null,
                )
                GeminiTalkStore.upsertCoachItem(context, coach)
            }
        }
    }

    /**
     * Review fix #5: keep memory-backed items in sync without EVER arming a reminder nobody chose,
     * never touching a "No reminder" plan, and never double-ringing an already-reminded item.
     */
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
                BillFollowUps.cancelCoach(app, item.id)
                GeminiTalkStore.updateCoachItem(app, item.id) {
                    it.copy(
                        answer = "closed",
                        remindersAnnounced = false,
                        pendingRepeatAtMs = null,
                        repeatCount = KeptPlan.MAX_KEEP_REPEATS,
                        answeredAtMs = now,
                        billFollowUpAtMs = null,
                        billLastRangAtMs = null,
                    )
                }
                continue
            }
            val newDue = entry.startsMs ?: entry.dueMs
            if (newDue != null && newDue != item.dueMs) {
                val hadScheduledReminder = KeptPlan.hasScheduledReminder(
                    preNudgeAtMs = item.preNudgeAtMs,
                    preNudgeSent = item.preNudgeSent,
                    remindersUndone = item.remindersUndone,
                    needsConfirm = item.needsConfirm,
                    answer = item.answer,
                    nowMs = now,
                )
                if (hadScheduledReminder) {
                    // Cancel old alarm and ask before arming at the new date so no unstated time ever rings.
                    GeminiCoachAlarms.cancel(app, item.id)
                    BillFollowUps.cancelCoach(app, item.id)
                    val proposed = if (newDue > now) {
                        GeminiTalk.singleReminderTimeMs(newDue, now, adjustOutOfQuiet = adjustQuiet)
                            ?: adjustQuiet(newDue).takeIf { it > now }
                    } else {
                        null
                    }
                    GeminiTalkStore.updateCoachItem(app, item.id) { c ->
                        c.copy(
                            dueMs = newDue,
                            preNudgeAtMs = proposed,
                            postAskAtMs = null,
                            preNudgeSent = false,
                            postAskSent = false,
                            preNudgeDismissed = false,
                            needsConfirm = proposed != null,
                            remindersAnnounced = false,
                            repeatCount = 0,
                            repeatBaseMs = null,
                            pendingRepeatAtMs = null,
                            armError = null,
                            billFollowUpAtMs = null,
                            billLastRangAtMs = null,
                        )
                    }
                } else {
                    // "No reminder", already reminded, or awaiting confirm: only update the date, never arm or re-ring.
                    // Keep any promised morning bill note intact if the reminder already rang.
                    val keepBill = item.preNudgeSent && item.billFollowUp && !item.billFollowUpSent
                    if (!keepBill) BillFollowUps.cancelCoach(app, item.id)
                    GeminiTalkStore.updateCoachItem(app, item.id) { c ->
                        if (keepBill) {
                            c.copy(dueMs = newDue)
                        } else {
                            c.copy(
                                dueMs = newDue,
                                billFollowUpAtMs = null,
                                billLastRangAtMs = null,
                            )
                        }
                    }
                }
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
        val now = System.currentTimeMillis()
        val coachItems = GeminiTalkStore.coachItems(context)
        val faintIds = PhoneFaint.list(context).map { it.id }.toSet()
        val keptId = p.keptItemId
        val wordsStillKept = p.wordsKept && (keptId == null || keptId in faintIds)
        val arrivedWithReminders = p.arrived.map { item ->
            val coach = coachItems.firstOrNull { it.aboutId == item.id || it.id == item.id }
            val active = coach != null && KeptPlan.hasActiveReminder(
                preNudgeAtMs = coach.preNudgeAtMs,
                preNudgeSent = coach.preNudgeSent,
                remindersUndone = coach.remindersUndone,
                needsConfirm = coach.needsConfirm,
                answer = coach.answer,
                armError = coach.armError,
                nowMs = now,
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
                wordsKept = wordsStillKept,
                appInstalled = GeminiHandOff.installed(context),
                hasSavedMemoryConfig = AndroidPlatform.jarvis(context).memory.settings.hasSavedMemoryConfig,
                skillAdded = AndroidPlatform.jarvis(context).memory.settings.skillAdded,
                arrivedItems = arrivedWithReminders,
                baselineCatalogueEmpty = p.baselineCatalogueEmpty,
                startedAtMs = p.startedAtMs,
                waitStartedAtMs = p.waitStartedAtMs,
                nowMs = now,
            ),
        )
    }

    /** Explicit reminder choice when saving or editing a kept plan (review fix #3). */
    enum class ReminderMode { KEEP, SET, NONE }

    /** Blocker 4: Keeps a plan and returns both the saved item and any alarm error from [GeminiCoachAlarms.arm]. */
    data class KeepResult(val item: Faint.Item?, val armError: String?)

    /** W72: Full snapshot taken before arming/rescheduling so Undo restores the exact previous state. */
    data class UndoSnapshot(
        val ask: ReminderAsk.Ask? = null,
        val coachItemId: String,
        val prevCoachItem: GeminiTalk.CoachItem? = null,
        val prevFaintDateMs: Long? = null,
        val prevFaintDateLabel: String? = null,
        val hadFaintBefore: Boolean = false,
        val hadScheduledAlarmBefore: Boolean = false,
    )

    /** Blocker 4 + W72: Explicit outcome when arming a reminder from a W57 ask or passed/did-not-ring item. */
    sealed interface ConfirmResult {
        data class Armed(
            val message: String,
            val undo: UndoSnapshot? = null,
            val coachItemId: String? = null,
            val words: String? = null,
        ) : ConfirmResult
        data class CannotAlert(val error: String, val undo: UndoSnapshot? = null) : ConfirmResult
        data object NeedsTime : ConfirmResult
    }

    /**
     * W46 + W44: Keeps or updates a plan on this phone using the existing `PhoneFaint` + `GeminiTalkStore`
     * + `GeminiCoachAlarms` (no database, key, email, or model call).
     */
    fun keepPlan(
        context: Context,
        rawWords: String,
        selectedDateMs: Long?,
        remindAtMs: Long?,
        reminderMode: ReminderMode = if (remindAtMs != null) ReminderMode.SET else ReminderMode.KEEP,
        source: String = KeptPlan.SOURCE_PLAN,
        existingId: String? = null,
        reminderLevel: KeptPlan.ReminderLevel = KeptPlan.ReminderLevel.ONCE,
        levelEdited: Boolean = false,
    ): Faint.Item? = keepPlanWithResult(
        context = context,
        rawWords = rawWords,
        selectedDateMs = selectedDateMs,
        remindAtMs = remindAtMs,
        reminderMode = reminderMode,
        source = source,
        existingId = existingId,
        reminderLevel = reminderLevel,
        levelEdited = levelEdited,
    ).item

    /**
     * W46 + W44 + Blocker 4: Same as [keepPlan], returning any scheduling/permission error from
     * [GeminiCoachAlarms.arm] so callers never claim "Will ring" when the alarm cannot alert.
     */
    fun keepPlanWithResult(
        context: Context,
        rawWords: String,
        selectedDateMs: Long?,
        remindAtMs: Long?,
        reminderMode: ReminderMode = if (remindAtMs != null) ReminderMode.SET else ReminderMode.KEEP,
        source: String = KeptPlan.SOURCE_PLAN,
        existingId: String? = null,
        reminderLevel: KeptPlan.ReminderLevel = KeptPlan.ReminderLevel.ONCE,
        levelEdited: Boolean = false,
    ): KeepResult {
        val app = context.applicationContext
        val clean = rawWords.trim()
        if (clean.isEmpty()) return KeepResult(null, null)
        val now = System.currentTimeMillis()
        val dateLabel = selectedDateMs?.let { PhoneFaint.formatDateLabel(it) }
        val activeExistingId = existingId?.takeIf { id ->
            PhoneFaint.list(app).any { it.id == id && it.state != Faint.State.NOT_DOING }
        }
        val saved = if (activeExistingId != null) {
            val wordsOk = PhoneFaint.fixWords(app, activeExistingId, clean)
            PhoneFaint.fixDate(app, activeExistingId, selectedDateMs, dateLabel, syncAlarms = false)
            if (wordsOk) PhoneFaint.list(app).firstOrNull { it.id == activeExistingId } else null
        } else {
            PhoneFaint.keepPlan(
                app,
                clean,
                selectedDateMs,
                dateLabel,
                source = source,
                preserveExistingDate = reminderMode == ReminderMode.KEEP,
            )
        } ?: return KeepResult(null, null)

        val savedDateMs = saved.dateMs
        val title = KeptPlan.shortTitle(clean)
        val existingCoach = GeminiTalkStore.coachItems(app).firstOrNull { it.id == saved.id }
        val adjustQuiet: (Long) -> Long = { ms -> VoiceSnapshot.nextQuietEndMs(app, ms) }
        val effectiveLevel = if (reminderMode == ReminderMode.KEEP && !levelEdited && existingCoach != null) {
            existingCoach.level
        } else {
            reminderLevel
        }
        val planChanged = existingCoach != null && (
            title != existingCoach.title ||
                savedDateMs != existingCoach.dueMs ||
                effectiveLevel != existingCoach.level
            )
        val levelChangedWhilePending = existingCoach != null &&
            reminderMode == ReminderMode.KEEP &&
            levelEdited &&
            effectiveLevel != existingCoach.level &&
            !existingCoach.preNudgeSent &&
            !existingCoach.remindersUndone &&
            existingCoach.preNudgeAtMs != null

        val coachItem = when (reminderMode) {
            ReminderMode.KEEP -> {
                if (existingCoach != null) {
                    val cancelRepeats = planChanged && existingCoach.pendingRepeatAtMs != null
                    existingCoach.copy(
                        title = title,
                        dueMs = savedDateMs ?: existingCoach.dueMs,
                        nextStep = GeminiTalk.extractNextStep(clean, title),
                        visibility = if (PrivacyPolicy.isSensitive(null, clean)) "private" else "normal",
                        level = effectiveLevel,
                        repeatCount = if (cancelRepeats) KeptPlan.MAX_KEEP_REPEATS else if (planChanged) 0 else existingCoach.repeatCount,
                        repeatBaseMs = if (planChanged) null else existingCoach.repeatBaseMs,
                        pendingRepeatAtMs = if (planChanged) null else existingCoach.pendingRepeatAtMs,
                    )
                } else {
                    GeminiTalk.CoachItem(
                        id = saved.id,
                        title = title,
                        dueMs = savedDateMs,
                        nextStep = GeminiTalk.extractNextStep(clean, title),
                        fromMemory = false,
                        aboutId = null,
                        visibility = if (PrivacyPolicy.isSensitive(null, clean)) "private" else "normal",
                        preNudgeAtMs = null,
                        postAskAtMs = null,
                        remindersAnnounced = false,
                        remindersUndone = false,
                        createdMs = now,
                        preNudgeDismissed = false,
                        needsConfirm = false,
                        level = KeptPlan.ReminderLevel.ONCE,
                    )
                }
            }
            ReminderMode.NONE -> {
                GeminiTalk.CoachItem(
                    id = saved.id,
                    title = title,
                    dueMs = savedDateMs,
                    nextStep = GeminiTalk.extractNextStep(clean, title),
                    fromMemory = existingCoach?.fromMemory ?: false,
                    aboutId = existingCoach?.aboutId,
                    visibility = if (PrivacyPolicy.isSensitive(null, clean)) "private" else "normal",
                    preNudgeAtMs = null,
                    preNudgeSent = false,
                    postAskAtMs = null,
                    postAskSent = false,
                    answer = null,
                    remindersAnnounced = false,
                    remindersUndone = false,
                    createdMs = existingCoach?.createdMs ?: now,
                    preNudgeDismissed = false,
                    needsConfirm = false,
                    armError = null,
                    level = KeptPlan.ReminderLevel.ONCE,
                    repeatCount = 0,
                    repeatBaseMs = null,
                    pendingRepeatAtMs = null,
                    answeredAtMs = null,
                    billFollowUp = existingCoach?.billFollowUp ?: false,
                    billFollowUpSent = existingCoach?.billFollowUpSent ?: false,
                    billFollowUpAtMs = null,
                    billLastRangAtMs = existingCoach?.billLastRangAtMs,
                )
            }
            ReminderMode.SET -> {
                val safeRemindMs = if (remindAtMs != null && savedDateMs != null) {
                    GeminiTalk.singleReminderTimeMs(
                        dueMs = savedDateMs,
                        nowMs = now,
                        chosenAtMs = remindAtMs,
                        adjustOutOfQuiet = adjustQuiet,
                    )
                } else {
                    null
                }
                val carryBill = existingCoach?.billFollowUp ?: false
                val carryBillSent = existingCoach?.billFollowUpSent ?: false
                val nextBillAt = if (carryBill && !carryBillSent && safeRemindMs != null) {
                    BillFollowUps.nextMorningAfter(app, safeRemindMs)
                } else {
                    null
                }
                GeminiTalk.CoachItem(
                    id = saved.id,
                    title = title,
                    dueMs = savedDateMs,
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
                    level = reminderLevel,
                    repeatCount = 0,
                    repeatBaseMs = null,
                    pendingRepeatAtMs = null,
                    answeredAtMs = null,
                    billFollowUp = carryBill,
                    billFollowUpSent = carryBillSent,
                    billFollowUpAtMs = nextBillAt,
                    billLastRangAtMs = null,
                )
            }
        }
        GeminiTalkStore.upsertCoachItem(app, coachItem)
        if (reminderMode == ReminderMode.SET || reminderMode == ReminderMode.NONE || planChanged || levelChangedWhilePending) {
            GeminiTalkStore.clearNonDeletePlanUndos(app, saved.id)
        }
        val armError: String? = when (reminderMode) {
            ReminderMode.SET -> {
                val targetPre = coachItem.preNudgeAtMs
                val err = if (targetPre != null) GeminiCoachAlarms.arm(app, coachItem)
                else {
                    GeminiCoachAlarms.cancel(app, coachItem.id, cancelNotification = true)
                    "Did not schedule: chosen time has passed."
                }
                if (coachItem.billFollowUp) BillFollowUps.syncCoachItem(app, coachItem)
                err
            }
            ReminderMode.NONE -> {
                GeminiCoachAlarms.cancel(app, coachItem.id, cancelNotification = true)
                BillFollowUps.cancelCoach(app, coachItem.id)
                null
            }
            ReminderMode.KEEP -> {
                // D-139: Changing the plan cancels pending repeats; changing only the level re-arms the pending reminder.
                if (planChanged) GeminiCoachAlarms.cancelRepeats(app, coachItem.id)
                if (coachItem.billFollowUp) BillFollowUps.syncCoachItem(app, coachItem)
                if (levelChangedWhilePending) GeminiCoachAlarms.arm(app, coachItem) else null
            }
        }
        return KeepResult(saved, armError)
    }

    /** W44 + D-139: Explicitly sets/changes the single reminder (and level) on a kept plan. */
    fun setPlanReminder(
        context: Context,
        itemId: String,
        dueMs: Long,
        remindAtMs: Long,
        level: KeptPlan.ReminderLevel = KeptPlan.ReminderLevel.ONCE,
    ) {
        setPlanReminderWithResult(context, itemId, dueMs, remindAtMs, level)
    }

    /** Blocker 4: Same as [setPlanReminder], returning any error from [GeminiCoachAlarms.arm]. */
    fun setPlanReminderWithResult(
        context: Context,
        itemId: String,
        dueMs: Long,
        remindAtMs: Long,
        level: KeptPlan.ReminderLevel = KeptPlan.ReminderLevel.ONCE,
    ): String? {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val adjustQuiet: (Long) -> Long = { ms -> VoiceSnapshot.nextQuietEndMs(app, ms) }
        val safeRemind = GeminiTalk.singleReminderTimeMs(dueMs, now, chosenAtMs = remindAtMs, adjustOutOfQuiet = adjustQuiet)
            ?: return "Did not schedule: chosen time has passed."
        val existing = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId }
        val faint = PhoneFaint.list(app).firstOrNull { it.id == itemId }
        val updated: GeminiTalk.CoachItem = (if (existing != null) {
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
                    level = level,
                    repeatCount = 0,
                    repeatBaseMs = null,
                    pendingRepeatAtMs = null,
                    answeredAtMs = null,
                    billFollowUpAtMs = if (c.billFollowUp && !c.billFollowUpSent) {
                        BillFollowUps.nextMorningAfter(app, safeRemind)
                    } else {
                        null
                    },
                    billLastRangAtMs = null,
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
                level = level,
                repeatCount = 0,
                repeatBaseMs = null,
                pendingRepeatAtMs = null,
                answeredAtMs = null,
            ).also { GeminiTalkStore.upsertCoachItem(app, it) }
        } else {
            null
        }) ?: return "Could not find that reminder."
        GeminiCoachAlarms.cancel(app, itemId, cancelNotification = true)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        val err = GeminiCoachAlarms.arm(app, updated)
        if (updated.billFollowUp) BillFollowUps.syncCoachItem(app, updated)
        return err
    }

    /** 145/40.127 Action kind recorded so Undo restores the exact pre-action state. */
    enum class PlanActionKind { DELETED, STOPPED, DONE }

    /** 145/40.127 Full snapshot taken before deleting a plan or stopping/finishing its reminder (persisted in [GeminiTalkStore]). */
    data class PlanActionSnapshot(
        val id: String = "undo-" + UUID.randomUUID().toString().take(8),
        val kind: PlanActionKind,
        val itemId: String,
        val actionAtMs: Long = System.currentTimeMillis(),
        val faintItem: Faint.Item? = null,
        val coachItem: GeminiTalk.CoachItem? = null,
        val droppedAsks: List<ReminderAsk.Ask> = emptyList(),
        val prevPendingAttemptId: String? = null,
        val prevPendingKeptId: String? = null,
        val prevPendingWordsKept: Boolean = false,
        val prevPendingDatesKept: Boolean = false,
        val prevPendingKeptInCard: Boolean = false,
    )

    /** 145/40.127 Outcome of undoing a delete, stop, or done action on a kept plan. */
    data class UndoPlanResult(
        val restored: Boolean,
        val message: String? = null,
        val armError: String? = null,
    )

    /** D-139: Notification/card "Done" — cancels all pending alarms & repeats and clears the notification. */
    fun doneReminder(context: Context, itemId: String) {
        doneReminderInternal(context, itemId, recordUndo = false)
    }

    /** 145/40.127 Same as [doneReminder], persisting an Undo snapshot so multiple actions and restarts never lose it. */
    fun doneReminderWithSnapshot(context: Context, itemId: String): PlanActionSnapshot =
        doneReminderInternal(context, itemId, recordUndo = true)

    /** 145/40.129 Same as [doneReminder], returning an Undo snapshot for inline card Undo without duplicating a plan row. */
    fun doneReminderForCard(context: Context, itemId: String): PlanActionSnapshot =
        doneReminderInternal(context, itemId, recordUndo = false)

    private fun doneReminderInternal(context: Context, itemId: String, recordUndo: Boolean): PlanActionSnapshot {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val prevCoach = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId }
        val prevFaint = PhoneFaint.list(app).firstOrNull { it.id == itemId }
        GeminiCoachAlarms.cancel(app, itemId, cancelNotification = true)
        BillFollowUps.cancelCoach(app, itemId)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(
                preNudgeSent = true,
                preNudgeDismissed = true,
                postAskSent = true,
                answer = "yes",
                remindersAnnounced = false,
                pendingRepeatAtMs = null,
                armError = null,
                answeredAtMs = now,
            )
        }
        return PlanActionSnapshot(
            kind = PlanActionKind.DONE,
            itemId = itemId,
            actionAtMs = now,
            faintItem = prevFaint,
            coachItem = prevCoach,
        ).also { if (recordUndo) GeminiTalkStore.addPlanUndo(app, it) }
    }

    /**
     * D-139: Notification/card "Later" (30 minutes, moved out of quiet hours).
     * Cancels pending repeats, resets repeat count to 0 for the new chosen time, and re-arms.
     */
    fun laterReminder(context: Context, itemId: String) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val laterAt = VoiceSnapshot.nextQuietEndMs(app, now + KeptPlan.LATER_MS)
        GeminiCoachAlarms.cancel(app, itemId, cancelNotification = true)
        BillFollowUps.cancelCoach(app, itemId)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        val updated = GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(
                preNudgeAtMs = laterAt,
                postAskAtMs = null,
                preNudgeSent = false,
                postAskSent = false,
                preNudgeDismissed = false,
                needsConfirm = false,
                answer = null,
                remindersAnnounced = true,
                remindersUndone = false,
                armError = null,
                repeatCount = 0,
                repeatBaseMs = null,
                pendingRepeatAtMs = null,
                answeredAtMs = null,
                billFollowUpAtMs = if (item.billFollowUp && !item.billFollowUpSent) {
                    BillFollowUps.nextMorningAfter(app, laterAt)
                } else {
                    null
                },
                billLastRangAtMs = null,
            )
        } ?: return
        GeminiCoachAlarms.arm(app, updated)
        if (updated.billFollowUp) BillFollowUps.syncCoachItem(app, updated)
        val label = if (laterAt - now > 12 * 60 * 60_000L) {
            PhoneFaint.formatDateLabel(laterAt)
        } else {
            PhoneFaint.formatTimeLabel(laterAt)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(app, "Reminder moved to $label.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** W44/W50/D-139: One-tap "Stop reminder" — cancels the alarm, repeats, and notification while keeping the plan. */
    fun stopReminder(context: Context, itemId: String) {
        stopReminderInternal(context, itemId, recordUndo = false)
    }

    /** 145/40.127 Same as [stopReminder], persisting an Undo snapshot so multiple actions and restarts never lose it. */
    fun stopReminderWithSnapshot(context: Context, itemId: String): PlanActionSnapshot =
        stopReminderInternal(context, itemId, recordUndo = true)

    /** 145/40.129 Same as [stopReminder], returning an Undo snapshot for inline card Undo without duplicating a plan row. */
    fun stopReminderForCard(context: Context, itemId: String): PlanActionSnapshot =
        stopReminderInternal(context, itemId, recordUndo = false)

    private fun stopReminderInternal(context: Context, itemId: String, recordUndo: Boolean): PlanActionSnapshot {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val prevCoach = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId }
        val prevFaint = PhoneFaint.list(app).firstOrNull { it.id == itemId }
        GeminiCoachAlarms.cancel(app, itemId, cancelNotification = true)
        BillFollowUps.cancelCoach(app, itemId)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(
                remindersUndone = true,
                remindersAnnounced = false,
                pendingRepeatAtMs = null,
                armError = null,
                answeredAtMs = now,
            )
        }
        return PlanActionSnapshot(
            kind = PlanActionKind.STOPPED,
            itemId = itemId,
            actionAtMs = now,
            faintItem = prevFaint,
            coachItem = prevCoach,
        ).also { if (recordUndo) GeminiTalkStore.addPlanUndo(app, it) }
    }

    /** W49 (145/40.94): Persists the plan kept from the result card's box on its pending hand-off so it survives restarts. */
    fun markPendingKept(context: Context, attemptId: String, item: Faint.Item) {
        val app = context.applicationContext
        if (attemptId.isBlank()) return
        GeminiTalkStore.updatePendingIfMatch(app, attemptId) { p ->
            p.copy(
                keptItemId = item.id,
                wordsKept = true,
                datesKept = item.dateMs != null,
                keptInCard = true,
            )
        }
    }

    /** W46: Explicitly deletes a kept plan from `PhoneFaint`, `GeminiTalkStore`, cancels its alarm, and clears `wordsKept` if pending referred to it. */
    fun deleteKeptPlan(context: Context, itemId: String) {
        deleteKeptPlanInternal(context, itemId, recordUndo = false)
    }

    /** 145/40.127 Deletes a kept plan immediately and persists an Undo snapshot so multiple deletes and restarts never lose it. */
    fun deleteKeptPlanWithSnapshot(context: Context, itemId: String): PlanActionSnapshot =
        deleteKeptPlanInternal(context, itemId, recordUndo = true)

    private fun deleteKeptPlanInternal(context: Context, itemId: String, recordUndo: Boolean): PlanActionSnapshot {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val prevFaint = PhoneFaint.list(app).firstOrNull { it.id == itemId }
        val prevCoach = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId }
        val deletedWords = prevFaint?.words
        val droppedAsks = GeminiTalkStore.reminderAsks(app)
            .filter { it.status == ReminderAsk.Status.PENDING && it.keptItemId == itemId }
        val p = GeminiTalkStore.pending(app)
        val sameKept = p.active && (
            p.keptItemId == itemId || (
                p.keptItemId == null &&
                    p.wordsKept &&
                    deletedWords != null &&
                    KeptPlan.isDuplicatePlan(p.words, deletedWords)
                )
            )
        GeminiCoachAlarms.cancel(app, itemId, cancelNotification = true)
        BillFollowUps.cancelCoach(app, itemId)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        GeminiTalkStore.removeCoachItem(app, itemId)
        PhoneFaint.delete(app, itemId)
        droppedAsks.forEach { ask ->
            GeminiTalkStore.updateReminderAsk(app, ask.id) {
                it.copy(status = ReminderAsk.Status.DROPPED, snoozedDayIso = null, snoozeReturnAtMs = null)
            }
        }
        if (sameKept) {
            GeminiTalkStore.updatePendingIfMatch(app, p.attemptId) {
                it.copy(wordsKept = false, datesKept = false, keptItemId = null, keptInCard = false)
            }
        }
        return PlanActionSnapshot(
            kind = PlanActionKind.DELETED,
            itemId = itemId,
            actionAtMs = now,
            faintItem = prevFaint,
            coachItem = prevCoach,
            droppedAsks = droppedAsks,
            prevPendingAttemptId = if (sameKept) p.attemptId else null,
            prevPendingKeptId = if (sameKept) p.keptItemId else null,
            prevPendingWordsKept = if (sameKept) p.wordsKept else false,
            prevPendingDatesKept = if (sameKept) p.datesKept else false,
            prevPendingKeptInCard = if (sameKept) p.keptInCard else false,
        ).also { if (recordUndo) GeminiTalkStore.addPlanUndo(app, it) }
    }

    /**
     * 145/40.127 Restores words, date, time and level from [snapshot] and removes it from persisted Undo list.
     * If the reminder time has passed, restores the plan with NO reminder and returns [KeptPlan.BACK_NO_REMINDER_PASSED].
     */
    fun undoPlanAction(context: Context, snapshot: PlanActionSnapshot): UndoPlanResult {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val faint = snapshot.faintItem
        val prevCoach = snapshot.coachItem
        var timePassed = false
        var armError: String? = null

        if (snapshot.kind != PlanActionKind.DELETED) {
            val exists = if (snapshot.faintItem != null) {
                PhoneFaint.list(app).any { it.id == snapshot.itemId && it.state != Faint.State.NOT_DOING }
            } else {
                GeminiTalkStore.coachItems(app).any { it.id == snapshot.itemId }
            }
            if (!exists) {
                GeminiTalkStore.removePlanUndo(app, snapshot.id)
                return UndoPlanResult(restored = false)
            }
        }

        if (snapshot.kind == PlanActionKind.DELETED && faint != null) {
            PhoneFaint.restorePlan(app, faint)
        }

        if (prevCoach != null) {
            val state = KeptPlan.restoreReminderState(
                preNudgeAtMs = prevCoach.preNudgeAtMs,
                preNudgeSent = prevCoach.preNudgeSent,
                preNudgeDismissed = prevCoach.preNudgeDismissed,
                remindersUndone = prevCoach.remindersUndone,
                needsConfirm = prevCoach.needsConfirm,
                answer = prevCoach.answer,
                level = prevCoach.level,
                pendingRepeatAtMs = prevCoach.pendingRepeatAtMs,
                repeatCount = prevCoach.repeatCount,
                nowMs = now,
            )
            when (state) {
                KeptPlan.RestoreReminderState.REARM_INITIAL,
                KeptPlan.RestoreReminderState.REARM_REPEAT,
                -> {
                    GeminiTalkStore.upsertCoachItem(app, prevCoach)
                    armError = GeminiCoachAlarms.arm(app, prevCoach)
                    if (prevCoach.billFollowUp) BillFollowUps.syncCoachItem(app, prevCoach)
                }
                KeptPlan.RestoreReminderState.PASSED -> {
                    timePassed = true
                    val cleared = prevCoach.copy(
                        preNudgeAtMs = null,
                        pendingRepeatAtMs = null,
                        remindersUndone = false,
                        remindersAnnounced = false,
                        armError = null,
                        billFollowUpAtMs = null,
                    )
                    GeminiTalkStore.upsertCoachItem(app, cleared)
                    BillFollowUps.cancelCoach(app, cleared.id)
                }
                KeptPlan.RestoreReminderState.NONE -> {
                    GeminiTalkStore.upsertCoachItem(app, prevCoach)
                    if (prevCoach.billFollowUp) BillFollowUps.syncCoachItem(app, prevCoach)
                }
            }
        }

        if (snapshot.kind == PlanActionKind.DELETED) {
            snapshot.droppedAsks.forEach { ask ->
                GeminiTalkStore.restoreReminderAsk(app, ask)
            }
            val attempt = snapshot.prevPendingAttemptId
            if (!attempt.isNullOrBlank()) {
                GeminiTalkStore.updatePendingIfMatch(app, attempt) { p ->
                    p.copy(
                        keptItemId = snapshot.prevPendingKeptId,
                        wordsKept = snapshot.prevPendingWordsKept,
                        datesKept = snapshot.prevPendingDatesKept,
                        keptInCard = snapshot.prevPendingKeptInCard,
                    )
                }
            }
        }

        GeminiTalkStore.removePlanUndo(app, snapshot.id)

        val message = when {
            timePassed -> KeptPlan.BACK_NO_REMINDER_PASSED
            !armError.isNullOrBlank() -> armError
            else -> null
        }
        return UndoPlanResult(restored = true, message = message, armError = armError)
    }

    /** Fix #3: person explicitly confirmed "Yes, remind me" for the stated reminder time. */
    fun confirmMemoryRemind(context: Context, itemId: String) {
        val app = context.applicationContext
        val item = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId } ?: return
        val now = System.currentTimeMillis()
        val statedPreAt = item.preNudgeAtMs ?: return
        if (statedPreAt <= now) return
        val updated = GeminiTalkStore.updateCoachItem(app, itemId) { c ->
            c.copy(
                needsConfirm = false,
                preNudgeAtMs = statedPreAt,
                postAskAtMs = null,
                preNudgeSent = false,
                postAskSent = false,
                preNudgeDismissed = false,
                remindersAnnounced = true,
                remindersUndone = false,
                armError = null,
                answeredAtMs = null,
                billFollowUpAtMs = null,
                billLastRangAtMs = null,
            )
        } ?: return
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        GeminiCoachAlarms.arm(app, updated)
        if (updated.billFollowUp) {
            BillFollowUps.syncCoachItem(app, updated)
        }
    }

    /** Fix #3: person tapped "No thanks" on "Remind me?". */
    fun declineMemoryRemind(context: Context, itemId: String) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        GeminiCoachAlarms.cancel(app, itemId)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) {
            it.copy(needsConfirm = false, remindersAnnounced = false, answer = "no_remind", answeredAtMs = now)
        }
    }

    /**
     * Review fix #5: changes the stored date ONLY — never arms an alarm nobody chose or at an unstated time.
     * If a reminder was already scheduled, cancels it and sets `needsConfirm = true` with the proposed new time.
     */
    fun setItemDate(context: Context, itemId: String, dueMs: Long) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val existing = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId } ?: return
        val hadScheduled = KeptPlan.hasScheduledReminder(
            preNudgeAtMs = existing.preNudgeAtMs,
            preNudgeSent = existing.preNudgeSent,
            remindersUndone = existing.remindersUndone,
            needsConfirm = existing.needsConfirm,
            answer = existing.answer,
            nowMs = now,
        )
        GeminiCoachAlarms.cancel(app, itemId)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        if (hadScheduled) {
            BillFollowUps.cancelCoach(app, itemId)
            val adjustQuiet: (Long) -> Long = { ms -> VoiceSnapshot.nextQuietEndMs(app, ms) }
            val proposed = if (dueMs > now) {
                GeminiTalk.singleReminderTimeMs(dueMs, now, adjustOutOfQuiet = adjustQuiet)
                    ?: adjustQuiet(dueMs).takeIf { it > now }
            } else {
                null
            }
            GeminiTalkStore.updateCoachItem(app, itemId) { item ->
                item.copy(
                    dueMs = dueMs,
                    preNudgeAtMs = proposed,
                    postAskAtMs = null,
                    preNudgeSent = false,
                    postAskSent = false,
                    preNudgeDismissed = false,
                    needsConfirm = proposed != null,
                    answer = null,
                    remindersAnnounced = false,
                    remindersUndone = false,
                    repeatCount = 0,
                    repeatBaseMs = null,
                    pendingRepeatAtMs = null,
                    armError = null,
                    answeredAtMs = null,
                    billFollowUpAtMs = null,
                    billLastRangAtMs = null,
                )
            }
        } else {
            val keepBill = existing.preNudgeSent && existing.billFollowUp && !existing.billFollowUpSent
            if (!keepBill) BillFollowUps.cancelCoach(app, itemId)
            GeminiTalkStore.updateCoachItem(app, itemId) { item ->
                if (keepBill) {
                    item.copy(
                        dueMs = dueMs,
                        postAskAtMs = null,
                        remindersAnnounced = false,
                    )
                } else {
                    item.copy(
                        dueMs = dueMs,
                        postAskAtMs = null,
                        remindersAnnounced = false,
                        billFollowUpAtMs = null,
                        billLastRangAtMs = null,
                    )
                }
            }
        }
    }

    /** Fix #7: called from PhoneFaint when a "gemini"/"plan"-sourced item is marked "Not doing it". */
    fun onKeptNotDoing(context: Context, itemId: String) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        GeminiCoachAlarms.cancel(app, itemId, cancelNotification = true)
        BillFollowUps.cancelCoach(app, itemId)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) {
            it.copy(
                remindersUndone = true,
                remindersAnnounced = false,
                pendingRepeatAtMs = null,
                answer = "not_doing",
                answeredAtMs = now,
            )
        }
    }

    /** Cheap fix: "Bring back" clears any stale reminder time so it never claims a reminder it did not re-arm. */
    fun onKeptBroughtBack(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiCoachAlarms.cancel(app, itemId, cancelNotification = true)
        BillFollowUps.cancelCoach(app, itemId)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) {
            it.copy(
                remindersUndone = false,
                answer = null,
                preNudgeAtMs = null,
                remindersAnnounced = false,
                needsConfirm = false,
                repeatCount = 0,
                repeatBaseMs = null,
                pendingRepeatAtMs = null,
                armError = null,
                answeredAtMs = null,
                billFollowUpAtMs = null,
            )
        }
    }

    fun undoReminders(context: Context, itemId: String) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        GeminiCoachAlarms.cancel(app, itemId, cancelNotification = true)
        BillFollowUps.cancelCoach(app, itemId)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(
                remindersUndone = true,
                remindersAnnounced = false,
                pendingRepeatAtMs = null,
                armError = null,
                answeredAtMs = now,
            )
        }
    }

    fun dismissReminderNotice(context: Context, itemId: String) {
        GeminiTalkStore.updateCoachItem(context.applicationContext, itemId) { it.copy(remindersAnnounced = false) }
    }

    /** Fix #8: dismissing the pre-nudge card sets `preNudgeDismissed` (distinct from notification-sent). */
    fun dismissPreNudge(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiCoachAlarms.cancelRepeats(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) {
            it.copy(preNudgeDismissed = true, pendingRepeatAtMs = null)
        }
    }

    fun answerItem(context: Context, itemId: String, happened: Boolean) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        GeminiCoachAlarms.cancel(app, itemId, cancelNotification = true)
        BillFollowUps.cancelCoach(app, itemId)
        GeminiTalkStore.clearNonDeletePlanUndos(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(
                preNudgeSent = true,
                preNudgeDismissed = true,
                postAskSent = true,
                answer = if (happened) "yes" else "not_yet",
                remindersAnnounced = false,
                pendingRepeatAtMs = null,
                answeredAtMs = now,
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

    /** W44 + review fix #8: never says "Reminder set" for a past time, error, or notifications-off state. */
    fun formatRemindersSummary(item: GeminiTalk.CoachItem): String? {
        if (item.remindersUndone || item.needsConfirm || item.dueMs == null) return null
        val err = item.armError
        val now = System.currentTimeMillis()
        val rawPre = item.preNudgeAtMs?.takeIf { !item.preNudgeSent && !item.preNudgeDismissed }
        val preFuture = rawPre?.takeIf { it > now }
        val whenLabel = rawPre?.let { PhoneFaint.formatDateLabel(it) }
        val name = ReminderAsk.displayName(item.title)
        return when {
            err != null && whenLabel == null -> "$name: $err"
            err != null -> "$name: $err ($whenLabel)"
            preFuture != null && whenLabel != null -> "Reminder set for $name: $whenLabel (${item.level.label})."
            whenLabel != null -> "$name: Did not ring ($whenLabel)."
            else -> null
        }
    }

    /** W59 (Agreed): Manually re-checks memory right now when Jarvis can read memory. */
    fun checkNow(context: Context, onDone: (String?) -> Unit = {}) {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return
        val p = GeminiTalkStore.pending(app)
        if (!p.active) return
        if (checkAbility(app) != GeminiTalk.CheckAbility.CAN_CHECK) {
            onDone("I can't read memory right now.")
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
                    runCatching { memory.refreshCatalogueIfStale(force = true) }
                    withContext(Dispatchers.Main) {
                        onDone("No starting version to compare.")
                    }
                    return@launch
                }
                val latest = try {
                    memory.readPhoneSyncVersion()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (latest != null && latest > baseline) {
                    handleBump(app, attemptId, baseline, latest)
                    withContext(Dispatchers.Main) { onDone(null) }
                } else {
                    runCatching {
                        memory.refreshWorkingSet()
                        memory.refreshCatalogueIfStale(force = true)
                    }
                    val postVer = runCatching { memory.readPhoneSyncVersion() }.getOrNull()
                    if (postVer != null && postVer > baseline) {
                        handleBump(app, attemptId, baseline, postVer)
                        withContext(Dispatchers.Main) { onDone(null) }
                    } else {
                        GeminiTalkStore.revision.value = GeminiTalkStore.revision.value + 1
                        withContext(Dispatchers.Main) { onDone("Nothing new arrived yet.") }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("GeminiTalk", "checkNow failed", e)
                withContext(Dispatchers.Main) { onDone("Could not check memory right now.") }
            }
        }
    }

    /** W59 (Agreed): Opens Gemini directly from "Can't tell" without losing the saved words or pending talk. */
    fun openGeminiOnly(context: Context): String {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return "Stopped while paying. Start again to open Gemini."
        val preferred = GeminiTalkStore.preferredChannel(app) ?: GeminiTalkStore.pending(app).channel
        val decision = GeminiTalk.resolveChannel(preferred, GeminiHandOff.installed(app))
        val target = if (decision.chosen == GeminiTalk.Channel.APP) GeminiTarget.APP else GeminiTarget.WEB
        val host = AndroidPlatform.jarvis(app).memory.handOffHost ?: return "This device cannot open Gemini."
        return runCatching { host.openGemini(interactive = true, target = target) }
            .getOrElse { "Gemini would not open." }
    }

    // ---- W57/W65: Reminder asks & did-not-ring coach reminders

    private fun buildExistingRefs(
        context: Context,
        nowMs: Long,
    ): Pair<List<ReminderAsk.ExistingPlanRef>, List<ReminderAsk.ExistingMemoryRef>> {
        val faintItems = PhoneFaint.list(context)
        val coachItems = GeminiTalkStore.coachItems(context)
        val coachById = coachItems.associateBy { it.id }

        val planRefs = faintItems.filter { KeptPlan.isCoachedSource(it.source) }.map { f ->
            val c = coachById[f.id]
            val scheduled = c != null && KeptPlan.hasScheduledReminder(
                preNudgeAtMs = c.preNudgeAtMs,
                preNudgeSent = c.preNudgeSent,
                remindersUndone = c.remindersUndone,
                needsConfirm = c.needsConfirm,
                answer = c.answer,
                nowMs = nowMs,
            )
            val stoppedOrRefused = c != null && (
                c.remindersUndone ||
                    c.answer in setOf("no_remind", "not_doing", "yes", "closed")
                )
            ReminderAsk.ExistingPlanRef(
                id = f.id,
                words = f.words,
                hasActiveOrScheduledReminder = scheduled,
                refusedOrStopped = stoppedOrRefused,
                deletedOrNotDoing = f.state == Faint.State.NOT_DOING,
                answeredAtMs = if (stoppedOrRefused && c != null) (c.answeredAtMs ?: c.createdMs) else null,
            )
        }

        val memoryRefs = coachItems.filter { it.fromMemory }.map { c ->
            val hasRem = KeptPlan.hasScheduledReminder(
                preNudgeAtMs = c.preNudgeAtMs,
                preNudgeSent = c.preNudgeSent,
                remindersUndone = c.remindersUndone,
                needsConfirm = c.needsConfirm,
                answer = c.answer,
                nowMs = nowMs,
            )
            val closed = c.remindersUndone || c.answer in setOf("no_remind", "not_doing", "yes", "closed")
            ReminderAsk.ExistingMemoryRef(
                id = c.aboutId ?: c.id,
                title = c.title,
                hasReminder = hasRem,
                closedOrRefused = closed,
                answeredAtMs = if (closed) (c.answeredAtMs ?: c.createdMs) else null,
            )
        }
        return planRefs to memoryRefs
    }

    /** Blocker 2: Clears pending confirmation on any matching `mem-` or plan CoachItem so it never reappears or arms twice. */
    private fun clearMatchingCoachOffers(
        context: Context,
        ask: ReminderAsk.Ask,
        answer: String,
        nowMs: Long,
        excludeId: String? = null,
    ) {
        val askAsArrived = listOf(
            GeminiTalk.ArrivedItem(
                id = ask.id,
                title = ask.words,
                kindLabel = "plan",
                where = "",
            ),
        )
        GeminiTalkStore.coachItems(context).forEach { c ->
            if (c.id == excludeId) return@forEach
            val samePlan = ask.keptItemId != null && c.id == ask.keptItemId
            val wordsMatch = samePlan ||
                KeptPlan.isDuplicatePlan(c.title, ask.words) ||
                GeminiTalk.strongMatchArrived(c.title, askAsArrived).isNotEmpty()
            if (!wordsMatch) return@forEach
            if (!c.needsConfirm && !samePlan) return@forEach
            GeminiCoachAlarms.cancel(context, c.id, cancelNotification = true)
            GeminiTalkStore.updateCoachItem(context, c.id) { cur ->
                cur.copy(
                    needsConfirm = false,
                    answer = answer,
                    remindersAnnounced = false,
                    answeredAtMs = nowMs,
                )
            }
        }
    }

    fun eligibleReminderOffers(
        context: Context,
        timedReminderTexts: List<String>,
        nowMs: Long,
        todayIso: String,
    ): ReminderAsk.Offers {
        GeminiTalkStore.settleReminderAskReturns(context, nowMs)
        val (plans, mems) = buildExistingRefs(context, nowMs)
        return ReminderAsk.eligibleOffers(
            asks = GeminiTalkStore.reminderAsks(context),
            plans = plans,
            memoryItems = mems,
            timedReminderTexts = timedReminderTexts,
            nowMs = nowMs,
            todayIso = todayIso,
        )
    }

    fun pendingAskForCurrentTalk(
        context: Context,
        timedReminderTexts: List<String>,
        nowMs: Long = System.currentTimeMillis(),
    ): ReminderAsk.Ask? {
        val p = GeminiTalkStore.pending(context)
        if (!p.active) return null
        val (plans, mems) = buildExistingRefs(context, nowMs)
        return ReminderAsk.pendingAskForTalk(
            asks = GeminiTalkStore.reminderAsks(context),
            attemptId = p.attemptId,
            words = p.words,
            plans = plans,
            memoryItems = mems,
            timedReminderTexts = timedReminderTexts,
        )
    }

    /**
     * W57 + Blocker 4: Sets a reminder from an ask using the existing kept-plan reminder path at level
     * [KeptPlan.ReminderLevel.ONCE]. Returns [ConfirmResult.CannotAlert] if [GeminiCoachAlarms.arm]
     * reports an error (never claiming "Will ring"), or [ConfirmResult.NeedsTime] if missing/past.
     */
    fun confirmReminderAsk(
        context: Context,
        askId: String,
        remindAtMsOverride: Long? = null,
    ): ConfirmResult {
        val app = context.applicationContext
        val ask = GeminiTalkStore.reminderAsks(app).firstOrNull { it.id == askId } ?: return ConfirmResult.NeedsTime
        val now = System.currentTimeMillis()
        val rawDue = remindAtMsOverride ?: ask.dueMs ?: return ConfirmResult.NeedsTime
        if (rawDue <= now) return ConfirmResult.NeedsTime
        val safeRemind = VoiceSnapshot.nextQuietEndMs(app, rawDue)
        if (safeRemind <= now) return ConfirmResult.NeedsTime

        // Snapshot previous state BEFORE modifying storage or alarms so Undo restores everything exactly.
        val prevFaint = ask.keptItemId?.let { id -> PhoneFaint.list(app).firstOrNull { it.id == id } }
        val prevCoach = ask.keptItemId?.let { id -> GeminiTalkStore.coachItems(app).firstOrNull { it.id == id } }
        val hadAlarmBefore = prevCoach != null && (
            KeptPlan.hasScheduledReminder(
                preNudgeAtMs = prevCoach.preNudgeAtMs,
                preNudgeSent = prevCoach.preNudgeSent,
                remindersUndone = prevCoach.remindersUndone,
                needsConfirm = prevCoach.needsConfirm,
                answer = prevCoach.answer,
                nowMs = now,
            ) || KeptPlan.hasScheduledRepeat(
                level = prevCoach.level,
                pendingRepeatAtMs = prevCoach.pendingRepeatAtMs,
                repeatCount = prevCoach.repeatCount,
                remindersUndone = prevCoach.remindersUndone,
                preNudgeDismissed = prevCoach.preNudgeDismissed,
                answer = prevCoach.answer,
            )
            )

        val (saved, armError) = keepPlanWithResult(
            context = app,
            rawWords = ask.words,
            selectedDateMs = rawDue,
            remindAtMs = safeRemind,
            reminderMode = ReminderMode.SET,
            source = KeptPlan.SOURCE_GEMINI,
            existingId = ask.keptItemId,
            reminderLevel = KeptPlan.ReminderLevel.ONCE,
            levelEdited = true,
        )
        if (saved == null) return ConfirmResult.CannotAlert("Could not keep this on your phone.")

        val undoSnapshot = UndoSnapshot(
            ask = ask,
            coachItemId = saved.id,
            prevCoachItem = prevCoach,
            prevFaintDateMs = prevFaint?.dateMs,
            prevFaintDateLabel = prevFaint?.dateLabel,
            hadFaintBefore = prevFaint != null,
            hadScheduledAlarmBefore = hadAlarmBefore,
        )

        val updatedAsk = GeminiTalkStore.updateReminderAsk(app, askId) {
            it.copy(
                keptItemId = saved.id,
                dueMs = rawDue,
                dateLabel = PhoneFaint.formatDateLabel(rawDue),
                status = ReminderAsk.Status.SET,
                snoozedDayIso = null,
                snoozeReturnAtMs = null,
                answeredAtMs = now,
            )
        } ?: ask
        // Blocker 2: Clear any matching mem- CoachItem still awaiting confirmation.
        // Other waiting offers stay unconfirmed: they can never ring, and the answered ask hides them.

        if (!armError.isNullOrBlank()) {
            return ConfirmResult.CannotAlert(armError, undo = undoSnapshot)
        }
        val ringLabel = PhoneFaint.formatDateLabel(safeRemind)
        return ConfirmResult.Armed(
            message = ReminderAsk.willRingLine(ask.words, ringLabel),
            undo = undoSnapshot,
            coachItemId = saved.id,
            words = ask.words,
        )
    }

    /**
     * W72 agreed: Cancels the new alarm, restores the exact previous coach item (and faint date / ask),
     * and re-arms ONLY what was armed before.
     */
    fun undoConfirmReminderAsk(context: Context, undo: UndoSnapshot) {
        val app = context.applicationContext
        val coachId = undo.coachItemId
        GeminiCoachAlarms.cancel(app, coachId, cancelNotification = true)
        BillFollowUps.cancelCoach(app, coachId)
        val prevCoach = undo.prevCoachItem
        if (prevCoach != null) {
            GeminiTalkStore.upsertCoachItem(app, prevCoach)
        } else {
            GeminiTalkStore.removeCoachItem(app, coachId)
        }
        if (undo.hadFaintBefore) {
            PhoneFaint.fixDate(app, coachId, undo.prevFaintDateMs, undo.prevFaintDateLabel, syncAlarms = false)
        }
        if (prevCoach != null && undo.hadScheduledAlarmBefore) {
            GeminiCoachAlarms.arm(app, prevCoach)
        }
        if (prevCoach != null && prevCoach.billFollowUp) {
            BillFollowUps.syncCoachItem(app, prevCoach)
        }
        val prevAsk = undo.ask
        if (prevAsk != null) {
            GeminiTalkStore.restoreReminderAsk(app, prevAsk)
        }
    }

    /**
     * W72: True ONLY when a genuine active reminder is currently armed in the future with no arm error
     * (and not stopped or done). Never trusts `ReminderAsk.Status.SET` alone.
     */
    fun hasReminderSetForPending(
        context: Context,
        pending: GeminiTalkStore.PendingTalk,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!pending.active) return false
        val coachById = GeminiTalkStore.coachItems(context).associateBy { it.id }
        val keptId = pending.keptItemId
        if (keptId != null) {
            val c = coachById[keptId]
            if (c != null && KeptPlan.hasActiveReminder(
                    preNudgeAtMs = c.preNudgeAtMs,
                    preNudgeSent = c.preNudgeSent,
                    remindersUndone = c.remindersUndone,
                    needsConfirm = c.needsConfirm,
                    answer = c.answer,
                    armError = c.armError,
                    nowMs = nowMs,
                )
            ) {
                return true
            }
        }
        val attempt = pending.attemptId
        if (attempt.isNotBlank()) {
            val linkedIds = GeminiTalkStore.reminderAsks(context)
                .filter { it.attemptId == attempt }
                .mapNotNull { it.keptItemId }
            return linkedIds.any { id ->
                val c = coachById[id] ?: return@any false
                KeptPlan.hasActiveReminder(
                    preNudgeAtMs = c.preNudgeAtMs,
                    preNudgeSent = c.preNudgeSent,
                    remindersUndone = c.remindersUndone,
                    needsConfirm = c.needsConfirm,
                    answer = c.answer,
                    armError = c.armError,
                    nowMs = nowMs,
                )
            }
        }
        return false
    }

    /**
     * Separate card-routing check: routes the save notice to the lower W72 card when a reminder is
     * active OR when the user already acted on an ask for this talk (even if arming failed or it was
     * stopped/done afterward). Whether to say `"Your reminder is set."` is decided strictly by
     * [hasReminderSetForPending].
     */
    fun shouldRouteSaveNoticeForPending(
        context: Context,
        pending: GeminiTalkStore.PendingTalk,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!pending.active) return false
        if (hasReminderSetForPending(context, pending, nowMs)) return true
        val attempt = pending.attemptId
        val words = pending.words
        return GeminiTalkStore.reminderAsks(context).any { ask ->
            ask.status == ReminderAsk.Status.SET && (
                (attempt.isNotBlank() && ask.attemptId == attempt) ||
                    (words.isNotBlank() && KeptPlan.isDuplicatePlan(ask.words, words))
                )
        }
    }

    fun refuseReminderAsk(context: Context, askId: String) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val updated = GeminiTalkStore.updateReminderAsk(app, askId) {
            it.copy(
                status = ReminderAsk.Status.REFUSED,
                snoozedDayIso = null,
                snoozeReturnAtMs = null,
                answeredAtMs = now,
            )
        }
        if (updated != null) {
            clearMatchingCoachOffers(app, updated, answer = "no_remind", nowMs = now)
        }
    }

    private fun restoreCoachItemForCard(context: Context, prevCoach: GeminiTalk.CoachItem, nowMs: Long) {
        val state = KeptPlan.restoreReminderState(
            preNudgeAtMs = prevCoach.preNudgeAtMs,
            preNudgeSent = prevCoach.preNudgeSent,
            preNudgeDismissed = prevCoach.preNudgeDismissed,
            remindersUndone = prevCoach.remindersUndone,
            needsConfirm = prevCoach.needsConfirm,
            answer = prevCoach.answer,
            level = prevCoach.level,
            pendingRepeatAtMs = prevCoach.pendingRepeatAtMs,
            repeatCount = prevCoach.repeatCount,
            nowMs = nowMs,
        )
        GeminiTalkStore.upsertCoachItem(context, prevCoach)
        if (state == KeptPlan.RestoreReminderState.REARM_INITIAL || state == KeptPlan.RestoreReminderState.REARM_REPEAT) {
            GeminiCoachAlarms.arm(context, prevCoach)
        }
        if (prevCoach.billFollowUp) {
            BillFollowUps.syncCoachItem(context, prevCoach)
        }
    }

    /** 145/40.129 Restores a card's Done/Stop/Not-needed coach reminder (re-arming only if still future). */
    fun undoCardPlanAction(context: Context, snapshot: PlanActionSnapshot) {
        val app = context.applicationContext
        val prevCoach = snapshot.coachItem ?: return
        restoreCoachItemForCard(app, prevCoach, System.currentTimeMillis())
    }

    /** 145/40.129 Full snapshot for inline Undo on a "Still need it?" reminder ask card. */
    data class AskActionSnapshot(
        val ask: ReminderAsk.Ask,
        val prevCoachItems: List<GeminiTalk.CoachItem>,
    )

    private fun snapshotCoachOffersForAsk(
        context: Context,
        ask: ReminderAsk.Ask,
        includeId: String? = null,
    ): List<GeminiTalk.CoachItem> {
        val askAsArrived = listOf(
            GeminiTalk.ArrivedItem(
                id = ask.id,
                title = ask.words,
                kindLabel = "plan",
                where = "",
            ),
        )
        return GeminiTalkStore.coachItems(context).filter { c ->
            if (includeId != null && c.id == includeId) return@filter true
            val samePlan = ask.keptItemId != null && c.id == ask.keptItemId
            val wordsMatch = samePlan ||
                KeptPlan.isDuplicatePlan(c.title, ask.words) ||
                GeminiTalk.strongMatchArrived(c.title, askAsArrived).isNotEmpty()
            wordsMatch && (c.needsConfirm || samePlan)
        }
    }

    fun doneReminderAsk(context: Context, askId: String) {
        doneReminderAskWithSnapshot(context, askId)
    }

    /** 145/40.129 Marks a reminder ask Done and returns an Undo snapshot covering the ask and touched coach items. */
    fun doneReminderAskWithSnapshot(context: Context, askId: String): AskActionSnapshot? {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val prevAsk = GeminiTalkStore.reminderAsks(app).firstOrNull { it.id == askId } ?: return null
        val prevCoaches = snapshotCoachOffersForAsk(app, prevAsk, includeId = prevAsk.keptItemId)
        val ask = GeminiTalkStore.updateReminderAsk(app, askId) {
            it.copy(
                status = ReminderAsk.Status.DONE,
                snoozedDayIso = null,
                snoozeReturnAtMs = null,
                answeredAtMs = now,
            )
        } ?: return null
        ask.keptItemId?.let { kid -> doneReminder(app, kid) }
        clearMatchingCoachOffers(app, ask, answer = "yes", nowMs = now, excludeId = ask.keptItemId)
        return AskActionSnapshot(ask = prevAsk, prevCoachItems = prevCoaches)
    }

    fun dropReminderAsk(context: Context, askId: String) {
        dropReminderAskWithSnapshot(context, askId)
    }

    /** 145/40.129 Marks a reminder ask Not needed and returns an Undo snapshot covering the ask and touched coach items. */
    fun dropReminderAskWithSnapshot(context: Context, askId: String): AskActionSnapshot? {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val prevAsk = GeminiTalkStore.reminderAsks(app).firstOrNull { it.id == askId } ?: return null
        val prevCoaches = snapshotCoachOffersForAsk(app, prevAsk)
        val updated = GeminiTalkStore.updateReminderAsk(app, askId) {
            it.copy(
                status = ReminderAsk.Status.DROPPED,
                snoozedDayIso = null,
                snoozeReturnAtMs = null,
                answeredAtMs = now,
            )
        } ?: return null
        clearMatchingCoachOffers(app, updated, answer = "not_doing", nowMs = now)
        return AskActionSnapshot(ask = prevAsk, prevCoachItems = prevCoaches)
    }

    /** 145/40.129 Stops the reminder on a saved-plan ask while keeping the plan, returning an Undo snapshot. */
    fun stopReminderAskWithSnapshot(context: Context, askId: String): AskActionSnapshot? {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val prevAsk = GeminiTalkStore.reminderAsks(app).firstOrNull { it.id == askId } ?: return null
        val prevCoaches = snapshotCoachOffersForAsk(app, prevAsk, includeId = prevAsk.keptItemId)
        val updated = GeminiTalkStore.updateReminderAsk(app, askId) {
            it.copy(
                status = ReminderAsk.Status.DROPPED,
                snoozedDayIso = null,
                snoozeReturnAtMs = null,
                answeredAtMs = now,
            )
        } ?: return null
        updated.keptItemId?.let { kid -> stopReminderInternal(app, kid, recordUndo = false) }
        clearMatchingCoachOffers(app, updated, answer = "not_doing", nowMs = now, excludeId = updated.keptItemId)
        return AskActionSnapshot(ask = prevAsk, prevCoachItems = prevCoaches)
    }

    /** 145/40.129 Restores a "Still need it?" ask and its touched coach items (re-arming only if still future). */
    fun undoAskAction(context: Context, snapshot: AskActionSnapshot) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        GeminiTalkStore.restoreReminderAsk(app, snapshot.ask)
        snapshot.prevCoachItems.forEach { prev ->
            restoreCoachItemForCard(app, prev, now)
        }
    }

    fun snoozeReminderAsk(context: Context, askId: String, nowMs: Long, todayIso: String): Boolean {
        val app = context.applicationContext
        val cur = GeminiTalkStore.reminderAsks(app).firstOrNull { it.id == askId } ?: return false
        if (!ReminderAsk.canSnoozeNow(cur, nowMs)) return false
        val updated = ReminderAsk.snooze(cur, nowMs, todayIso)
        GeminiTalkStore.updateReminderAsk(app, askId) { updated }
        return true
    }

    fun undoSnoozeReminderAsk(context: Context, askId: String) {
        GeminiTalkStore.updateReminderAsk(context.applicationContext, askId) {
            ReminderAsk.clearSnooze(it)
        }
    }

    /** W65 + Blocker 4 + 145/40.130: Unanswered coach reminders — unfired passed ones, plus fired/swiped ones tied to a saved plan. */
    fun passedCoachItems(
        context: Context,
        nowMs: Long,
        excludeIds: Set<String> = emptySet(),
        savedPlanIds: Set<String> = emptySet(),
    ): List<GeminiTalk.CoachItem> =
        GeminiTalkStore.coachItems(context)
            .filter { item ->
                if (item.id in excludeIds) return@filter false
                if (item.id in savedPlanIds) {
                    ReminderAsk.isUnansweredSavedPlanReminder(
                        preNudgeAtMs = item.preNudgeAtMs,
                        preNudgeSent = item.preNudgeSent,
                        preNudgeDismissed = item.preNudgeDismissed,
                        remindersUndone = item.remindersUndone,
                        needsConfirm = item.needsConfirm,
                        answer = item.answer,
                        nowMs = nowMs,
                    )
                } else {
                    ReminderAsk.isPassedCoachReminder(
                        preNudgeAtMs = item.preNudgeAtMs,
                        preNudgeSent = item.preNudgeSent,
                        preNudgeDismissed = item.preNudgeDismissed,
                        remindersUndone = item.remindersUndone,
                        needsConfirm = item.needsConfirm,
                        answer = item.answer,
                        nowMs = nowMs,
                    )
                }
            }
            .sortedBy { it.preNudgeAtMs ?: it.dueMs ?: Long.MAX_VALUE }

    /** Blocker 4: Future coach reminders with an active arm error ("can't alert you", with Fix, never Done/Drop). */
    fun cantAlertCoachItems(
        context: Context,
        nowMs: Long,
    ): List<GeminiTalk.CoachItem> =
        GeminiTalkStore.coachItems(context)
            .filter { item ->
                ReminderAsk.isFutureArmError(
                    hasArmError = !item.armError.isNullOrBlank(),
                    preNudgeAtMs = item.preNudgeAtMs,
                    dueMs = item.dueMs,
                    preNudgeSent = item.preNudgeSent,
                    preNudgeDismissed = item.preNudgeDismissed,
                    remindersUndone = item.remindersUndone,
                    needsConfirm = item.needsConfirm,
                    answer = item.answer,
                    nowMs = nowMs,
                )
            }
            .sortedBy { it.preNudgeAtMs ?: it.dueMs ?: Long.MAX_VALUE }

    /** W65 + Blocker 4: Sets a new future time for a passed coach reminder at level [KeptPlan.ReminderLevel.ONCE]. */
    fun rescheduleCoachItem(context: Context, itemId: String, newDueMs: Long): ConfirmResult {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        if (newDueMs <= now) return ConfirmResult.NeedsTime
        val safeRemind = VoiceSnapshot.nextQuietEndMs(app, newDueMs)
        if (safeRemind <= now) return ConfirmResult.NeedsTime
        val existingCoach = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId }
        val existingFaint = PhoneFaint.list(app).firstOrNull { it.id == itemId }
        val title = existingFaint?.words ?: existingCoach?.title.orEmpty()
        val hadAlarmBefore = existingCoach != null && (
            KeptPlan.hasScheduledReminder(
                preNudgeAtMs = existingCoach.preNudgeAtMs,
                preNudgeSent = existingCoach.preNudgeSent,
                remindersUndone = existingCoach.remindersUndone,
                needsConfirm = existingCoach.needsConfirm,
                answer = existingCoach.answer,
                nowMs = now,
            ) || KeptPlan.hasScheduledRepeat(
                level = existingCoach.level,
                pendingRepeatAtMs = existingCoach.pendingRepeatAtMs,
                repeatCount = existingCoach.repeatCount,
                remindersUndone = existingCoach.remindersUndone,
                preNudgeDismissed = existingCoach.preNudgeDismissed,
                answer = existingCoach.answer,
            )
            )
        val undoSnapshot = UndoSnapshot(
            ask = null,
            coachItemId = itemId,
            prevCoachItem = existingCoach,
            prevFaintDateMs = existingFaint?.dateMs,
            prevFaintDateLabel = existingFaint?.dateLabel,
            hadFaintBefore = existingFaint != null,
            hadScheduledAlarmBefore = hadAlarmBefore,
        )
        val dateLabel = PhoneFaint.formatDateLabel(newDueMs)
        if (existingFaint != null) {
            PhoneFaint.fixDate(app, itemId, newDueMs, dateLabel, syncAlarms = false)
        }
        val armError = setPlanReminderWithResult(app, itemId, newDueMs, safeRemind, KeptPlan.ReminderLevel.ONCE)
        return if (!armError.isNullOrBlank()) {
            ConfirmResult.CannotAlert(armError, undo = undoSnapshot)
        } else {
            ConfirmResult.Armed(
                message = ReminderAsk.willRingLine(title, PhoneFaint.formatDateLabel(safeRemind)),
                undo = undoSnapshot,
                coachItemId = itemId,
                words = title,
            )
        }
    }

    fun dismissPending(context: Context) {
        launchJob?.cancel()
        watchJob?.cancel()
        GeminiTalkStore.clearPending(context.applicationContext)
    }
}
