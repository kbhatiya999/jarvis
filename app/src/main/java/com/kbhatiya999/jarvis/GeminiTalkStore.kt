package com.kbhatiya999.jarvis

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.GeminiTarget
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ContainmentGate
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
    private const val KEY_PENDING_WORDS = "pending_words"
    private const val KEY_PENDING_CHANNEL = "pending_channel"
    private const val KEY_PENDING_BASE_VER = "pending_base_ver"
    private const val KEY_PENDING_BASE_IDS = "pending_base_ids"
    private const val KEY_PENDING_BASE_UPD = "pending_base_upd"
    private const val KEY_PENDING_STARTED = "pending_started"
    private const val KEY_PENDING_TIMED_OUT = "pending_timed_out"
    private const val KEY_PENDING_LATEST_VER = "pending_latest_ver"
    private const val KEY_PENDING_NOTICE = "pending_notice"
    private const val KEY_PENDING_ARRIVED = "pending_arrived"
    private const val KEY_COACH_ITEMS = "coach_items"

    private val lock = Any()

    /** Incremented on every write so Compose screens observing it refresh immediately. */
    val revision = Watchable(0)

    data class PendingTalk(
        val active: Boolean = false,
        val words: String = "",
        val channel: GeminiTalk.Channel = GeminiTalk.Channel.WEB,
        val baselineVersion: Long? = null,
        val baselineIds: Set<String> = emptySet(),
        val baselineUpdatedMs: Long = 0L,
        val startedAtMs: Long = 0L,
        val timedOut: Boolean = false,
        val latestVersion: Long? = null,
        val notice: String? = null,
        val arrived: List<GeminiTalk.ArrivedItem> = emptyList(),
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

    fun pending(context: Context): PendingTalk = synchronized(lock) {
        val p = prefs(context)
        val active = p.getBoolean(KEY_PENDING_ACTIVE, false)
        if (!active) return@synchronized PendingTalk(active = false)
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
            words = p.getString(KEY_PENDING_WORDS, "").orEmpty(),
            channel = ch,
            baselineVersion = baseVer,
            baselineIds = ids,
            baselineUpdatedMs = p.getLong(KEY_PENDING_BASE_UPD, 0L),
            startedAtMs = p.getLong(KEY_PENDING_STARTED, 0L),
            timedOut = p.getBoolean(KEY_PENDING_TIMED_OUT, false),
            latestVersion = latestVer,
            notice = p.getString(KEY_PENDING_NOTICE, null)?.takeIf { it.isNotBlank() },
            arrived = decodeArrived(p.getString(KEY_PENDING_ARRIVED, "").orEmpty()),
        )
    }

    fun savePending(context: Context, state: PendingTalk) {
        synchronized(lock) {
            val edit = prefs(context).edit()
                .putBoolean(KEY_PENDING_ACTIVE, state.active)
                .putString(KEY_PENDING_WORDS, state.words)
                .putString(KEY_PENDING_CHANNEL, state.channel.name)
                .putString(KEY_PENDING_BASE_IDS, state.baselineIds.joinToString("\n"))
                .putLong(KEY_PENDING_BASE_UPD, state.baselineUpdatedMs)
                .putLong(KEY_PENDING_STARTED, state.startedAtMs)
                .putBoolean(KEY_PENDING_TIMED_OUT, state.timedOut)
                .putString(KEY_PENDING_NOTICE, state.notice.orEmpty())
                .putString(KEY_PENDING_ARRIVED, encodeArrived(state.arrived))
            if (state.baselineVersion != null) edit.putLong(KEY_PENDING_BASE_VER, state.baselineVersion)
            else edit.remove(KEY_PENDING_BASE_VER)
            if (state.latestVersion != null) edit.putLong(KEY_PENDING_LATEST_VER, state.latestVersion)
            else edit.remove(KEY_PENDING_LATEST_VER)
            edit.apply()
        }
        bump()
    }

    fun clearPending(context: Context) {
        synchronized(lock) {
            prefs(context).edit()
                .putBoolean(KEY_PENDING_ACTIVE, false)
                .putBoolean(KEY_PENDING_TIMED_OUT, false)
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
            // Keep the newest 30 items so storage stays bounded.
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

    private fun encodeArrived(items: List<GeminiTalk.ArrivedItem>): String =
        items.joinToString("\n") { item ->
            listOf(esc(item.id), esc(item.title), esc(item.kindLabel), esc(item.where)).joinToString("\t")
        }

    private fun decodeArrived(raw: String): List<GeminiTalk.ArrivedItem> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 4) return@mapNotNull null
            GeminiTalk.ArrivedItem(unesc(p[0]), unesc(p[1]), unesc(p[2]), unesc(p[3]))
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
 * - [GeminiHandOff] / [GeminiLinks] / [GeminiAccountWatcher] for launching app or web.
 * - [com.kbhatiya999.jarvis.core.memory.LivingDayUseCase.awaitSyncBumpAndRefresh] for standby polling.
 * - [PhoneFaint] + [com.kbhatiya999.jarvis.core.memory.DateWords] for offline keeping & date parsing (zero model calls).
 * - [GeminiCoachAlarms] + [LockScreenNotifications] + [ContainmentGate] + [QuietMode] + [VoiceSnapshot] for W33 coaching.
 */
object GeminiTalkController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var watchJob: Job? = null

    fun hasNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun checkAbility(context: Context): GeminiTalk.CheckAbility {
        val memory = AndroidPlatform.jarvis(context).memory
        return when {
            !memory.settings.neo4jConfigured || memory.isMemorySignedOut() -> GeminiTalk.CheckAbility.SIGNED_OUT
            !hasNetwork(context) -> GeminiTalk.CheckAbility.OFFLINE
            else -> GeminiTalk.CheckAbility.CAN_CHECK
        }
    }

    /** W30 + W31 + W32 + W33 entry point. Returns a short status/error string when blocked or failed. */
    fun startTalk(
        context: Context,
        rawWords: String,
        preferred: GeminiTalk.Channel,
        rememberChoice: Boolean,
        reuseKeptItem: Boolean = false,
    ): String? {
        val app = context.applicationContext
        // Payment mode: nothing is opened, read, or kept.
        if (AndroidPlatform.paymentOn(app)) {
            return "Payment mode is on. Exit it to talk with Gemini."
        }
        if (rememberChoice) GeminiTalkStore.setPreferredChannel(app, preferred)
        val decision = GeminiTalk.resolveChannel(preferred, GeminiHandOff.installed(app))
        val target = if (decision.chosen == GeminiTalk.Channel.APP) GeminiTarget.APP else GeminiTarget.WEB
        val words = rawWords.trim()
        val jarvis = AndroidPlatform.jarvis(app)
        val memory = jarvis.memory
        val host = memory.handOffHost ?: return "This device cannot open Gemini."
        val now = System.currentTimeMillis()

        // Snapshot memory state before leaving Jarvis so W31 can verify honestly and spot unrelated bumps.
        val existingPending = GeminiTalkStore.pending(app)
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
        val baseVersion = if (reuseKeptItem && existingPending.baselineVersion != null) {
            existingPending.baselineVersion
        } else {
            memory.currentWorkingSet()?.sync?.version
        }

        // W32 + W33: Keep typed words and parsed dates on the phone immediately (zero model calls, no silent FaintAlarms).
        if (words.isNotBlank() && !reuseKeptItem) {
            val kept = PhoneFaint.addTyped(app, words, source = "gemini", syncAlarms = false)
            val parsed = PhoneFaint.parseDateWords(words)
            val dueMs = parsed.first
            val title = words.lineSequence().firstOrNull()?.trim().orEmpty().take(120).ifEmpty { words.take(120) }
            val preAt = if (dueMs != null) GeminiTalk.planPreNudgeMs(dueMs, now) else null
            val postAt = if (dueMs != null) GeminiTalk.planPostAskMs(dueMs) else null
            val coachItem = GeminiTalk.CoachItem(
                id = kept?.id ?: ("gcoach-" + UUID.randomUUID().toString().take(8)),
                title = title,
                dueMs = dueMs,
                nextStep = GeminiTalk.extractNextStep(words, title),
                fromMemory = false,
                aboutId = null,
                visibility = if (PrivacyPolicy.isSensitive(null, words)) "private" else "normal",
                preNudgeAtMs = preAt,
                postAskAtMs = postAt,
                remindersAnnounced = dueMs != null,
                remindersUndone = false,
                createdMs = now,
            )
            GeminiTalkStore.upsertCoachItem(app, coachItem)
            if (dueMs != null) {
                GeminiCoachAlarms.arm(app, coachItem)
            }
        }

        // Reuse existing handOffStarted() bookkeeping.
        memory.handOffStarted()

        val pending = GeminiTalkStore.PendingTalk(
            active = true,
            words = words,
            channel = decision.chosen,
            baselineVersion = baseVersion,
            baselineIds = baseIds,
            baselineUpdatedMs = baseUpd,
            startedAtMs = now,
            timedOut = false,
            latestVersion = null,
            notice = decision.notice,
            arrived = emptyList(),
        )
        GeminiTalkStore.savePending(app, pending)

        // Launch Gemini (app or web). If words are typed, take them; otherwise open Gemini to talk.
        val launchMsg = runCatching {
            if (words.isNotBlank()) {
                host.dispatchHandOff(words, interactive = true, target = target, autoReturn = true)
            } else {
                host.openGemini(interactive = true, target = target)
            }
        }.getOrElse { e ->
            JarvisLog.w("GeminiTalk", "could not open Gemini", e)
            "Gemini would not open."
        }
        JarvisLog.i("GeminiTalk", "launched channel=${decision.chosen} hasWords=${words.isNotBlank()} fallback=${decision.fallbackUsed} msg=${launchMsg.take(60)}")

        // W31: Start standby watch (reusing LivingDayUseCase.awaitSyncBumpAndRefresh) for BOTH app and web paths.
        startStandbyWatch(app, remainingMs = GeminiTalk.WAIT_WINDOW_MS)
        return decision.notice
    }

    /** W31: Retry using the opposite channel (app <-> web), keeping the exact words already written. */
    fun retryOtherWay(context: Context): String? {
        val app = context.applicationContext
        val p = GeminiTalkStore.pending(app)
        if (!p.active) return null
        val other = GeminiTalk.otherChannel(p.channel)
        return startTalk(
            context = app,
            rawWords = p.words,
            preferred = other,
            rememberChoice = false,
            reuseKeptItem = true,
        )
    }

    /** W31: Called from MainActivity.onResume() so returning later still checks honestly. */
    fun onReturnedToJarvis(context: Context) {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return
        val p = GeminiTalkStore.pending(app)
        if (!p.active) return
        val ability = checkAbility(app)
        if (ability != GeminiTalk.CheckAbility.CAN_CHECK) {
            GeminiTalkStore.savePending(app, p.copy(timedOut = false))
            return
        }
        // Check once immediately; if still waiting within the 2-min window, ensure the standby watch runs.
        scope.launch {
            val fresh = GeminiTalkStore.pending(app)
            if (!fresh.active || AndroidPlatform.paymentOn(app)) return@launch
            val memory = AndroidPlatform.jarvis(app).memory
            var baseline = fresh.baselineVersion
            if (baseline == null) {
                baseline = memory.readPhoneSyncVersion()
                if (baseline != null) {
                    GeminiTalkStore.savePending(app, fresh.copy(baselineVersion = baseline))
                }
            }
            val latest = memory.readPhoneSyncVersion()
            if (baseline != null && latest != null && latest > baseline) {
                handleBump(app, fresh.copy(baselineVersion = baseline), latest)
                return@launch
            }
            val elapsed = System.currentTimeMillis() - fresh.startedAtMs
            if (elapsed >= GeminiTalk.WAIT_WINDOW_MS) {
                GeminiTalkStore.savePending(app, fresh.copy(baselineVersion = baseline, latestVersion = latest, timedOut = true))
            } else if (watchJob?.isActive != true) {
                startStandbyWatch(app, remainingMs = (GeminiTalk.WAIT_WINDOW_MS - elapsed).coerceAtLeast(2_000L))
            }
        }
    }

    private fun startStandbyWatch(context: Context, remainingMs: Long) {
        watchJob?.cancel()
        val app = context.applicationContext
        watchJob = scope.launch {
            if (AndroidPlatform.paymentOn(app)) return@launch
            val ability = checkAbility(app)
            if (ability != GeminiTalk.CheckAbility.CAN_CHECK) {
                // Keep pending active so returning later after sign-in/reconnect can check honestly.
                GeminiTalkStore.revision.value = GeminiTalkStore.revision.value + 1
                return@launch
            }
            val memory = AndroidPlatform.jarvis(app).memory
            val initial = GeminiTalkStore.pending(app)
            if (!initial.active) return@launch
            var baseline = initial.baselineVersion
            if (baseline == null) {
                baseline = memory.readPhoneSyncVersion()
                if (baseline != null) {
                    GeminiTalkStore.savePending(app, initial.copy(baselineVersion = baseline))
                }
            }
            if (baseline == null) {
                GeminiTalkStore.savePending(app, initial.copy(timedOut = true))
                return@launch
            }
            val bumped = try {
                memory.awaitSyncBumpAndRefresh(
                    timeoutMs = remainingMs,
                    pollEveryMs = 2_000L,
                    baselineOverride = baseline,
                )
            } catch (_: Exception) {
                false
            }
            if (AndroidPlatform.paymentOn(app)) return@launch
            val current = GeminiTalkStore.pending(app)
            if (!current.active) return@launch
            if (bumped) {
                val latest = memory.currentWorkingSet()?.sync?.version ?: memory.readPhoneSyncVersion() ?: (baseline + 1L)
                handleBump(app, current.copy(baselineVersion = baseline), latest)
            } else {
                GeminiTalkStore.savePending(app, current.copy(baselineVersion = baseline, timedOut = true))
            }
        }
    }

    private suspend fun handleBump(context: Context, pending: GeminiTalkStore.PendingTalk, latestVersion: Long) {
        val memory = AndroidPlatform.jarvis(context).memory
        runCatching { memory.refreshWorkingSet() }
        runCatching { memory.refreshCatalogueIfStale(force = true) }
        val entries = runCatching { memory.livingCatalogue() }.getOrDefault(emptyList())
        val arrivedEntries = entries.filter { e ->
            val created = e.createdMs
            !e.archived && (
                e.id !in pending.baselineIds ||
                    e.updatedMs > pending.baselineUpdatedMs ||
                    (created != null && created >= pending.startedAtMs - 60_000L)
                )
        }
        val arrived = arrivedEntries.map { toArrivedItem(it) }
        GeminiTalkStore.savePending(
            context,
            pending.copy(
                latestVersion = latestVersion,
                timedOut = false,
                arrived = arrived,
            ),
        )
        // W33: Add coaching items for dated items that arrived in memory and matched this talk.
        val matchedIds = if (pending.words.isBlank()) {
            arrived.map { it.id }.toSet()
        } else {
            GeminiTalk.matchArrived(pending.words, arrived).map { it.id }.toSet()
        }
        val now = System.currentTimeMillis()
        val existingCoach = GeminiTalkStore.coachItems(context)
        for (e in arrivedEntries) {
            if (e.id !in matchedIds) continue
            val dueMs = e.startsMs ?: e.dueMs ?: continue
            if (dueMs <= now) continue
            val arrivedRef = toArrivedItem(e)
            val existing = existingCoach.firstOrNull { c ->
                c.aboutId == e.id || (!c.fromMemory && GeminiTalk.matchArrived(c.title, listOf(arrivedRef)).isNotEmpty())
            }
            if (existing != null) {
                // Attach graph identity/visibility so ContainmentGate and PrivacyPolicy track the real memory item without duplicating alarms.
                val needsArm = existing.dueMs == null && !existing.remindersUndone && existing.answer == null
                val upgraded = GeminiTalkStore.updateCoachItem(context, existing.id) { c ->
                    if (needsArm) {
                        c.copy(
                            fromMemory = true,
                            aboutId = e.id,
                            visibility = e.visibility,
                            dueMs = dueMs,
                            preNudgeAtMs = GeminiTalk.planPreNudgeMs(dueMs, now),
                            postAskAtMs = GeminiTalk.planPostAskMs(dueMs),
                            remindersAnnounced = true,
                        )
                    } else {
                        c.copy(fromMemory = true, aboutId = e.id, visibility = e.visibility)
                    }
                }
                if (needsArm && upgraded != null) GeminiCoachAlarms.arm(context, upgraded)
                continue
            }
            val preAt = GeminiTalk.planPreNudgeMs(dueMs, now)
            val postAt = GeminiTalk.planPostAskMs(dueMs)
            val coach = GeminiTalk.CoachItem(
                id = "mem-" + e.id,
                title = e.title,
                dueMs = dueMs,
                nextStep = e.nextTask?.takeIf { it.isNotBlank() } ?: GeminiTalk.extractNextStep(e.title, e.title),
                fromMemory = true,
                aboutId = e.id,
                visibility = e.visibility,
                preNudgeAtMs = preAt,
                postAskAtMs = postAt,
                remindersAnnounced = true,
                remindersUndone = false,
                createdMs = now,
            )
            GeminiTalkStore.upsertCoachItem(context, coach)
            GeminiCoachAlarms.arm(context, coach)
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
        return GeminiTalk.ArrivedItem(e.id, e.title, kindLabel, where)
    }

    fun verdict(context: Context): GeminiTalk.SaveVerdict {
        val p = GeminiTalkStore.pending(context)
        if (!p.active) return GeminiTalk.SaveVerdict(GeminiTalk.SaveStatus.IDLE, "")
        return GeminiTalk.judgeSave(
            GeminiTalk.CheckInput(
                active = true,
                channel = p.channel,
                baselineVersion = p.baselineVersion,
                latestVersion = p.latestVersion,
                checkAbility = checkAbility(context),
                timedOut = p.timedOut,
                words = p.words,
                arrivedItems = p.arrived,
                startedAtMs = p.startedAtMs,
                nowMs = System.currentTimeMillis(),
            ),
        )
    }

    fun setItemDate(context: Context, itemId: String, dueMs: Long) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val updated = GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(
                dueMs = dueMs,
                preNudgeAtMs = GeminiTalk.planPreNudgeMs(dueMs, now),
                postAskAtMs = GeminiTalk.planPostAskMs(dueMs),
                preNudgeSent = false,
                postAskSent = false,
                answer = null,
                remindersAnnounced = true,
                remindersUndone = false,
            )
        } ?: return
        GeminiCoachAlarms.arm(app, updated)
    }

    fun undoReminders(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiCoachAlarms.cancel(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(remindersUndone = true, remindersAnnounced = false)
        }
    }

    fun dismissReminderNotice(context: Context, itemId: String) {
        GeminiTalkStore.updateCoachItem(context.applicationContext, itemId) { it.copy(remindersAnnounced = false) }
    }

    fun dismissPreNudge(context: Context, itemId: String) {
        val app = context.applicationContext
        GeminiTalkStore.markPreNudgeSent(app, itemId)
    }

    fun answerItem(context: Context, itemId: String, happened: Boolean) {
        val app = context.applicationContext
        GeminiCoachAlarms.cancel(app, itemId)
        GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            item.copy(
                preNudgeSent = true,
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

    fun formatRemindersSummary(item: GeminiTalk.CoachItem): String? {
        if (item.remindersUndone || item.dueMs == null) return null
        val fmt = SimpleDateFormat("EEE d MMM, h:mm a", Locale.getDefault())
        val parts = buildList {
            item.preNudgeAtMs?.takeIf { !item.preNudgeSent }?.let { add("heads-up ${fmt.format(Date(it))}") }
            item.postAskAtMs?.takeIf { !item.postAskSent }?.let { add("check-in ${fmt.format(Date(it))}") }
        }
        return if (parts.isEmpty()) null else "Reminders set for ${item.title}: ${parts.joinToString(", ")}."
    }

    fun dismissPending(context: Context) {
        watchJob?.cancel()
        GeminiTalkStore.clearPending(context.applicationContext)
    }
}
