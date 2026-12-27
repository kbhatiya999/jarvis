package com.kbhatiya999.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.VoiceDecision
import com.kbhatiya999.jarvis.core.VoiceKind
import com.kbhatiya999.jarvis.core.VoicePolicy
import com.kbhatiya999.jarvis.core.VoiceRequest
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.core.memory.DirectKnob
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.domain.CoachTurn
import com.kbhatiya999.jarvis.living.LivingData
import com.kbhatiya999.jarvis.living.LivingPhoneData
import com.kbhatiya999.jarvis.living.Outcome as LivingOutcome
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 145/40.137 Slice 1: Android coordinator for the hands-free locked-phone coach reminder loop.
 * Reuses the proven exact-alarm + microphone-foreground-service + wake-lock + offline-Vosk +
 * SystemVoice pattern from [LockedVoiceTrialRunner], and routes every speak/fallback decision
 * through the single [VoicePolicy.decide] gate (ADR-045).
 *
 * Privacy: never logs or stores audio, raw heard words, or private reminder text.
 */
object CoachVoiceRunner {
    private const val TAG = CoachTurn.LOG_TAG
    private const val PREFS = "jarvis_coach_voice"
    private const val KEY_TRIES = "voice_tries"
    private const val KEY_RETRIES = "pending_retries"

    const val RETRY_ALARM_PREFIX = "coach-retry:"
    const val STANDBY_CHANNEL = "jarvis_coach_standby"
    const val ALERT_CHANNEL = "jarvis_coach_alert"
    const val STANDBY_NOTIF_ID = 49510
    const val REBOOT_NOTIF_ID = 49511

    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())
    private val activeNoticeIds = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var lastChange: LastChange? = null

    /** Bumped whenever the coach switch changes so Voice settings refreshes immediately. */
    var revision by mutableIntStateOf(0)
        private set

    data class LastChange(
        val before: TimedReminders.Reminder,
        val changedAtMs: Long,
        val linkedItemId: String? = null,
        val linkedPriorStatus: String = "active",
        val linkedIsRoutine: Boolean = false,
        val linkedOutcome: LivingOutcome? = null,
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun bumpRevision() {
        val run: () -> Unit = { revision++ }
        if (Looper.myLooper() == Looper.getMainLooper()) run() else main.post(run)
    }

    fun isEnabled(context: Context): Boolean =
        AndroidPlatform.jarvis(context.applicationContext).active.coachSpeaksFirst

    fun setEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        AndroidPlatform.jarvis(app).active.coachSpeaksFirst = enabled
        JarvisLog.i(TAG, "setting coach_speaks_first=$enabled")
        bumpRevision()
        if (enabled) {
            ensureStandby(app)
        } else {
            clearAllRetries(app)
            stopStandby(app)
        }
    }

    /** True while the coach owns the notice for [reminderId], suppressing duplicate high-priority notifications. */
    fun ownsNotice(reminderId: String): Boolean = reminderId in activeNoticeIds

    internal fun releaseNoticeClaim(reminderId: String) {
        activeNoticeIds.remove(reminderId)
    }

    /** Single gate evaluation (ADR-045): delegates entirely to [VoicePolicy.decide]. */
    internal fun evaluateGate(context: Context, sensitive: Boolean, text: String): VoiceDecision =
        VoicePolicy.decide(
            VoiceRequest(
                kind = VoiceKind.COACH_REMINDER,
                isPrivate = sensitive,
                text = text,
            ),
            VoiceSnapshot.of(context.applicationContext, needActive = false),
        )

    /**
     * Starts [CoachVoiceService] in quiet standby (no wake lock, no mic open) when coach is enabled,
     * reminders or retries wait, Payment mode is off, and basic speech/mic readiness holds.
     */
    fun ensureStandby(context: Context) {
        val app = context.applicationContext
        if (!shouldRunStandby(app)) {
            if (!isEnabled(app) || AndroidPlatform.paymentOn(app)) {
                stopStandby(app)
            }
            return
        }
        if (CoachVoiceService.activeInstance() != null) {
            CoachVoiceService.activeInstance()?.showStandbyIfIdle()
            cancelRebootNotice(app)
            return
        }
        val intent = Intent(app, CoachVoiceService::class.java)
            .setAction(CoachVoiceService.ACTION_STANDBY)
        try {
            ContextCompat.startForegroundService(app, intent)
            cancelRebootNotice(app)
        } catch (e: Exception) {
            JarvisLog.w(TAG, "fallback reason=service start refused (${e.javaClass.simpleName})")
        }
    }

    internal fun shouldStayInStandby(context: Context): Boolean = shouldRunStandby(context)

    internal fun isAnotherTalkActive(): Boolean =
        VoiceChatService.running ||
            ActiveModeService.awake ||
            OneJarvis.chat != null ||
            LockedVoiceTrialService.isExchangeRunning ||
            Speaker.active

    private fun shouldRunStandby(context: Context): Boolean {
        val app = context.applicationContext
        if (!isEnabled(app)) return false
        if (AndroidPlatform.paymentOn(app)) return false
        val mic = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!mic) return false
        val modelReady = WakeListener.Models.ready(app) && PhoneAbilitiesController.savedLoadFailure(app) == null
        return modelReady
    }

    private fun hasPendingRemindersOrRetries(context: Context): Boolean {
        val app = context.applicationContext
        val hasPending = runCatching {
            AndroidPlatform.jarvis(app).agent.timedReminders.pending().isNotEmpty()
        }.getOrDefault(false)
        if (hasPending) return true
        return synchronized(lock) {
            CoachTurn.decodeRetries(prefs(app).getString(KEY_RETRIES, null)).isNotEmpty()
        }
    }

    fun stopStandby(context: Context) {
        CoachVoiceService.stopService(context.applicationContext)
    }

    fun stopForPayment(context: Context) {
        val app = context.applicationContext
        CoachVoiceService.stopForPayment(app)
    }

    /** Called on BOOT_COMPLETED / MY_PACKAGE_REPLACED after [Agent.rearm]. */
    fun onBootOrReplace(context: Context, reason: String) {
        val app = context.applicationContext
        rearmRetries(app)
        val notify = CoachTurn.shouldNotifyAfterRestart(
            coachSpeaksFirst = isEnabled(app),
            paymentMode = AndroidPlatform.paymentOn(app),
            hasPendingReminders = hasPendingRemindersOrRetries(app),
            serviceRunning = CoachVoiceService.activeInstance() != null,
        )
        if (notify) {
            JarvisLog.i(TAG, "fallback reason=restart ($reason), posting tap-to-resume notice")
            postRebootNotice(app)
        }
    }

    /**
     * Entry point from [AgentAndroid.attach]'s [Output] when a [TimedReminders] alarm comes due.
     * Returns true if the coach turn took ownership (suppressing the duplicate notification/ring),
     * or false so [Agent] falls back to the existing notification/ring verbatim.
     */
    fun tryHandleDueReminder(context: Context, outcome: Outcome.Speak): Boolean {
        val app = context.applicationContext
        val reminderId = outcome.tag
            ?.takeIf { it.startsWith(TimedReminders.TAG_PREFIX) }
            ?.removePrefix(TimedReminders.TAG_PREFIX)
            ?.takeIf { it.isNotEmpty() }
            ?: return false
        val sensitive = outcome.sensitive || LockScreenNotifications.isItemSensitive(app, outcome.aboutId, outcome.fallbackText)
        val reminderAtMs = runCatching {
            AndroidPlatform.jarvis(app).agent.timedReminders.items.value.firstOrNull { it.id == reminderId }?.at ?: 0L
        }.getOrDefault(0L)
        return tryStartTurn(
            app = app,
            reminderId = reminderId,
            reminderAtMs = reminderAtMs,
            text = outcome.fallbackText,
            aboutId = outcome.aboutId,
            sensitive = sensitive,
            isRetry = false,
        )
    }

    /** Fired by [AgentAlarmReceiver] for the single allowed later voice retry (`coach-retry:<id>`). */
    internal fun onRetryAlarm(context: Context, alarmId: String) {
        val app = context.applicationContext
        val reminderId = alarmId.removePrefix(RETRY_ALARM_PREFIX)
        removeRetryRecord(app, reminderId)
        val reminder = runCatching {
            AndroidPlatform.jarvis(app).agent.timedReminders.items.value.firstOrNull { it.id == reminderId }
        }.getOrNull() ?: return
        // Only voice again if the reminder is still open/unanswered.
        if (reminder.status != TimedReminders.Status.SAID) {
            JarvisLog.i(TAG, "skip retry id=$reminderId status=${reminder.status.name.lowercase()}")
            return
        }
        val sensitive = LockScreenNotifications.isItemSensitive(app, reminder.aboutId, reminder.text)
        tryStartTurn(
            app = app,
            reminderId = reminder.id,
            reminderAtMs = reminder.at,
            text = reminder.text,
            aboutId = reminder.aboutId,
            sensitive = sensitive,
            isRetry = true,
        )
    }

    private fun tryStartTurn(
        app: Context,
        reminderId: String,
        reminderAtMs: Long,
        text: String,
        aboutId: String?,
        sensitive: Boolean,
        isRetry: Boolean,
    ): Boolean {
        val triesDone = getTries(app, reminderId, reminderAtMs)
        JarvisLog.i(TAG, "due id=$reminderId sensitive=$sensitive retry=$isRetry tries=$triesDone")

        if (!CoachTurn.nextTryAllowed(triesDone)) {
            JarvisLog.i(TAG, "fallback id=$reminderId reason=already voiced twice")
            return false
        }
        if (isAnotherTalkActive()) {
            JarvisLog.i(TAG, "fallback id=$reminderId reason=another talk is open")
            if (isRetry) postSilentFallback(app, reminderId, text, aboutId, sensitive)
            return false
        }

        val decision = evaluateGate(app, sensitive, text)
        if (!decision.allowed) {
            JarvisLog.i(TAG, "fallback id=$reminderId reason=${decision.reason}")
            if (isRetry && decision is VoiceDecision.Notify) {
                postSilentFallback(app, reminderId, text, aboutId, sensitive)
            }
            return false
        }

        val svc = CoachVoiceService.activeInstance()
        if (svc == null) {
            JarvisLog.i(TAG, "fallback id=$reminderId reason=coach service is not running")
            if (isRetry) postSilentFallback(app, reminderId, text, aboutId, sensitive)
            return false
        }

        activeNoticeIds.add(reminderId)
        val started = svc.runReminderTurn(
            reminderId = reminderId,
            text = text,
            aboutId = aboutId,
            sensitive = sensitive,
            attemptNumber = triesDone + 1,
            isRetry = isRetry,
        )
        if (!started) {
            activeNoticeIds.remove(reminderId)
            JarvisLog.i(TAG, "fallback id=$reminderId reason=coach busy")
            if (isRetry) postSilentFallback(app, reminderId, text, aboutId, sensitive)
            return false
        }
        setTries(app, reminderId, triesDone + 1, reminderAtMs)
        return true
    }

    /** Called when a turn fails before speaking the question so the reminder still reaches the user once. */
    internal fun fallbackToNotification(
        context: Context,
        reminderId: String,
        text: String,
        aboutId: String?,
        sensitive: Boolean,
        reason: String,
        isRetry: Boolean,
    ) {
        val app = context.applicationContext
        JarvisLog.i(TAG, "fallback id=$reminderId reason=$reason")
        if (AndroidPlatform.paymentOn(app)) return
        if (isRetry) {
            postSilentFallback(app, reminderId, text, aboutId, sensitive)
            return
        }
        val platform = AndroidPlatform.jarvis(app).platform
        if (aboutId == null) {
            platform.notifyTypedReminder(reminderId, text, sensitive)
        } else {
            platform.notifyReminder("Reminder", text, sensitive)
        }
    }

    /**
     * Silent open notice when a reminder was left unanswered (or a private reminder was declined).
     * Never rings a second time; masks sensitive items strictly as "Something private is due".
     */
    internal fun postSilentFallback(
        context: Context,
        reminderId: String,
        text: String,
        aboutId: String?,
        sensitive: Boolean,
    ) {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        Notices.ensureQuiet(nm)
        val notifId = if (aboutId == null) TypedReminderActions.notificationId(reminderId) else TimedReminders.timerId(reminderId).hashCode()
        val open = PendingIntent.getActivity(
            app,
            notifId,
            Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val actions = if (aboutId == null) {
            TypedReminderActions.build(app, reminderId, notifId)
        } else {
            ReminderActions.build(app, aboutId, notifId)
        }
        val lockActions = if (sensitive) actions.filterNot { it.title == "Done" } else actions
        val publicVersion = NotificationCompat.Builder(app, Notices.QUIET)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (sensitive) CoachTurn.PRIVACY_LOCK_TITLE else TypedReminderActions.LOCK_TITLE)
            .setContentText(if (sensitive) CoachTurn.PRIVACY_LOCK_TEXT else "")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .apply { lockActions.forEach { addAction(it) } }
            .build()
        val builder = NotificationCompat.Builder(app, Notices.QUIET)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text)
            .setGroup("typed-reminder-$notifId")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setSound(null)
            .setVibrate(null)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .apply { actions.forEach { addAction(it) } }
        try {
            nm.notify(notifId, builder.build())
        } catch (e: SecurityException) {
            JarvisLog.w(TAG, "cannot post silent fallback notice", e)
        }
    }

    // ------------------------------------------------------------------ actions (main-thread safe)

    internal data class ApplyOutcome(
        val applied: Boolean,
        val reply: String,
        val allowUndoWindow: Boolean = false,
    )

    internal fun applyDone(context: Context, reminderId: String, actionName: String = "done"): ApplyOutcome {
        val app = context.applicationContext
        return runOnMainBlocking {
            val jarvis = AndroidPlatform.jarvis(app)
            val reminders = jarvis.agent.timedReminders
            val before = reminders.items.value.firstOrNull { it.id == reminderId }
                ?: return@runOnMainBlocking ApplyOutcome(false, CoachTurn.KEEP_OPEN_REPLY)
            val realAboutId = before.aboutId?.takeIf { it.isNotBlank() && it !in TimedReminders.SHARED_SNOOZE_IDS }
            val nowMs = System.currentTimeMillis()
            if (realAboutId != null) {
                val memory = jarvis.memory
                val ws = memory.currentWorkingSet()
                val entry = memory.livingCatalogue().firstOrNull { it.id == realAboutId }
                val isRoutine = (entry != null && "Routine" in entry.kinds) ||
                    ws?.routines.orEmpty().any { it.id == realAboutId } ||
                    ws?.ruleRoutines.orEmpty().any { it.id == realAboutId }
                val known = isRoutine ||
                    entry != null ||
                    ws?.appointments.orEmpty().any { it.id == realAboutId } ||
                    ws?.deadlines.orEmpty().any { it.id == realAboutId } ||
                    memory.horizon.value.appointments.any { it.id == realAboutId }
                if (!known) {
                    JarvisLog.w(TAG, "done failed id=$reminderId: linked item $realAboutId not found")
                    return@runOnMainBlocking ApplyOutcome(false, CoachTurn.COULD_NOT_DONE_REPLY)
                }
                val priorStatus = if (entry?.status == "waiting") "waiting" else "active"
                val living = (LivingData.actions as? LivingPhoneData) ?: LivingPhoneData(jarvis)
                val outcome = runCatching { living.done(realAboutId) }.getOrElse {
                    JarvisLog.w(TAG, "done failed id=$reminderId for linked item $realAboutId", it)
                    return@runOnMainBlocking ApplyOutcome(false, CoachTurn.COULD_NOT_DONE_REPLY)
                }
                if (outcome != LivingOutcome.APPLIED && outcome != LivingOutcome.SAVED_WILL_SYNC) {
                    JarvisLog.w(TAG, "done not applied id=$reminderId outcome=${outcome.name}")
                    return@runOnMainBlocking ApplyOutcome(false, CoachTurn.COULD_NOT_DONE_REPLY)
                }
                lastChange = LastChange(
                    before = before,
                    changedAtMs = nowMs,
                    linkedItemId = realAboutId,
                    linkedPriorStatus = priorStatus,
                    linkedIsRoutine = isRoutine,
                    linkedOutcome = outcome,
                )
                cancelRetry(app, reminderId)
                reminders.dismiss(reminderId)
                TypedReminderActions.cancelNotice(app, reminderId)
                JarvisLog.i(TAG, "applied id=$reminderId action=$actionName linked=true outcome=${outcome.name}")
                return@runOnMainBlocking ApplyOutcome(
                    applied = true,
                    reply = if (actionName == "drop_for_good") CoachTurn.DROPPED_REPLY else CoachTurn.DONE_REPLY,
                    allowUndoWindow = true,
                )
            }
            lastChange = LastChange(before, nowMs)
            cancelRetry(app, reminderId)
            val ok = reminders.dismiss(reminderId)
            TypedReminderActions.cancelNotice(app, reminderId)
            if (ok) {
                JarvisLog.i(TAG, "applied id=$reminderId action=$actionName")
                ApplyOutcome(true, if (actionName == "drop_for_good") CoachTurn.DROPPED_REPLY else CoachTurn.DONE_REPLY, allowUndoWindow = true)
            } else {
                lastChange = null
                ApplyOutcome(false, CoachTurn.COULD_NOT_DONE_REPLY)
            }
        } ?: ApplyOutcome(false, CoachTurn.COULD_NOT_DONE_REPLY)
    }

    internal fun applyLater(context: Context, reminderId: String, spec: CoachTurn.LaterSpec): ApplyOutcome {
        val app = context.applicationContext
        return runOnMainBlocking {
            val reminders = AndroidPlatform.jarvis(app).agent.timedReminders
            val before = reminders.items.value.firstOrNull { it.id == reminderId }
                ?: return@runOnMainBlocking ApplyOutcome(false, CoachTurn.KEEP_OPEN_REPLY)
            val targetAtMs = System.currentTimeMillis() + spec.delayMs
            lastChange = LastChange(before, System.currentTimeMillis())
            cancelRetry(app, reminderId)
            when (val res = reminders.moveById(reminderId, targetAtMs, includeRung = true)) {
                is TimedReminders.Result.Ok -> {
                    TypedReminderActions.cancelNotice(app, reminderId)
                    clearTries(app, reminderId)
                    val label = formatClockTime(res.reminder.at)
                    JarvisLog.i(TAG, "applied id=$reminderId action=later delay=${spec.spokenPhrase}")
                    ApplyOutcome(true, CoachTurn.movedLaterReply(label), allowUndoWindow = true)
                }
                is TimedReminders.Result.Error -> {
                    lastChange = null
                    JarvisLog.w(TAG, "later failed id=$reminderId: ${res.message}")
                    ApplyOutcome(false, CoachTurn.KEEP_OPEN_REPLY)
                }
            }
        } ?: ApplyOutcome(false, CoachTurn.KEEP_OPEN_REPLY)
    }

    internal fun applyTomorrow(context: Context, reminderId: String): ApplyOutcome {
        val app = context.applicationContext
        return runOnMainBlocking {
            val reminders = AndroidPlatform.jarvis(app).agent.timedReminders
            val before = reminders.items.value.firstOrNull { it.id == reminderId }
                ?: return@runOnMainBlocking ApplyOutcome(false, CoachTurn.KEEP_OPEN_REPLY)
            val nowMs = System.currentTimeMillis()
            val targetAtMs = nextTomorrowSameTimeMs(before.at, nowMs)
            lastChange = LastChange(before, nowMs)
            cancelRetry(app, reminderId)
            when (val res = reminders.moveById(reminderId, targetAtMs, includeRung = true)) {
                is TimedReminders.Result.Ok -> {
                    TypedReminderActions.cancelNotice(app, reminderId)
                    clearTries(app, reminderId)
                    val label = formatClockTime(res.reminder.at)
                    JarvisLog.i(TAG, "applied id=$reminderId action=tomorrow")
                    ApplyOutcome(true, CoachTurn.movedTomorrowReply(label), allowUndoWindow = true)
                }
                is TimedReminders.Result.Error -> {
                    lastChange = null
                    JarvisLog.w(TAG, "tomorrow failed id=$reminderId: ${res.message}")
                    ApplyOutcome(false, CoachTurn.KEEP_OPEN_REPLY)
                }
            }
        } ?: ApplyOutcome(false, CoachTurn.KEEP_OPEN_REPLY)
    }

    internal fun applyUndo(context: Context): ApplyOutcome {
        val app = context.applicationContext
        val change = lastChange
        if (change == null || System.currentTimeMillis() - change.changedAtMs > CoachTurn.UNDO_MEMORY_MS) {
            return ApplyOutcome(false, CoachTurn.NOTHING_TO_UNDO_REPLY)
        }
        return runOnMainBlocking {
            val jarvis = AndroidPlatform.jarvis(app)
            val linkedId = change.linkedItemId
            if (linkedId != null) {
                (LivingData.actions as? LivingPhoneData)?.clearDoneTodayLocal(linkedId)
                val memory = jarvis.memory
                memory.changes.all()
                    .filter { it.target.id == linkedId && it.kind == ChangeKind.DONE && it.at >= change.changedAtMs }
                    .forEach { memory.undoChange(it.id) }
                if (!change.linkedIsRoutine && change.linkedOutcome == LivingOutcome.APPLIED) {
                    memory.livingApplyDirect(
                        id = linkedId,
                        spec = DirectKnob.Spec(status = change.linkedPriorStatus, summary = "undo done"),
                        op = null,
                        markDone = false,
                        cancelTimer = false,
                    )
                }
            }
            jarvis.agent.timedReminders.restoreSnapshot(change.before)
            lastChange = null
            JarvisLog.i(TAG, "applied id=${change.before.id} action=undo linked=${linkedId != null}")
            ApplyOutcome(true, CoachTurn.UNDONE_REPLY)
        } ?: ApplyOutcome(false, CoachTurn.NOTHING_TO_UNDO_REPLY)
    }

    internal fun applyCoachOff(context: Context, reminderId: String): ApplyOutcome {
        val app = context.applicationContext
        runOnMainBlocking {
            AndroidPlatform.jarvis(app).active.coachSpeaksFirst = false
            clearAllRetries(app)
            bumpRevision()
            JarvisLog.i(TAG, "applied id=$reminderId action=coach_off")
        }
        return ApplyOutcome(true, CoachTurn.COACH_OFF_REPLY)
    }

    private fun nextTomorrowSameTimeMs(originalAtMs: Long, nowMs: Long): Long = runCatching {
        val zone = ZoneId.systemDefault()
        var zdt = Instant.ofEpochMilli(originalAtMs).atZone(zone).plusDays(1)
        val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        while (!zdt.isAfter(nowZdt)) {
            zdt = zdt.plusDays(1)
        }
        zdt.toInstant().toEpochMilli()
    }.getOrElse {
        CoachTurn.tomorrowSameTimeMs(originalAtMs, nowMs)
    }

    private fun formatClockTime(millis: Long): String =
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(millis))

    private fun <T> runOnMainBlocking(block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        var result: T? = null
        main.post {
            try {
                result = block()
            } finally {
                latch.countDown()
            }
        }
        return try {
            if (latch.await(3_000L, TimeUnit.MILLISECONDS)) result else null
        } catch (_: InterruptedException) {
            null
        }
    }

    // ------------------------------------------------------------------ persisted tries & single retry alarm

    private fun getTries(context: Context, reminderId: String, reminderAtMs: Long = 0L): Int = synchronized(lock) {
        val rec = CoachTurn.decodeTries(prefs(context).getString(KEY_TRIES, null))[reminderId] ?: return@synchronized 0
        if (reminderAtMs > 0L && rec.atMs > 0L && rec.atMs != reminderAtMs) 0 else rec.count
    }

    private fun setTries(context: Context, reminderId: String, count: Int, atMs: Long) {
        val app = context.applicationContext
        synchronized(lock) {
            val map = CoachTurn.decodeTries(prefs(app).getString(KEY_TRIES, null))
            map.remove(reminderId)
            val updated = linkedMapOf(reminderId to CoachTurn.TryRecord(count, atMs)).apply { putAll(map) }
            prefs(app).edit().putString(KEY_TRIES, CoachTurn.encodeTries(updated)).apply()
        }
    }

    /** Resets the try count and cancels any pending retry when a reminder's scheduled time changes (e.g. notification "Later"). */
    internal fun resetTriesIfTimeChanged(context: Context, reminderId: String, newAtMs: Long) {
        val app = context.applicationContext
        val changed = synchronized(lock) {
            val map = CoachTurn.decodeTries(prefs(app).getString(KEY_TRIES, null))
            val rec = map[reminderId] ?: return@synchronized false
            if (rec.atMs == newAtMs) return@synchronized false
            map.remove(reminderId)
            prefs(app).edit().putString(KEY_TRIES, CoachTurn.encodeTries(map)).apply()
            true
        }
        if (changed) {
            cancelRetry(app, reminderId)
            JarvisLog.i(TAG, "reset tries id=$reminderId (time changed)")
        }
    }

    private fun clearTries(context: Context, reminderId: String) {
        val app = context.applicationContext
        synchronized(lock) {
            val map = CoachTurn.decodeTries(prefs(app).getString(KEY_TRIES, null))
            if (map.remove(reminderId) != null) {
                prefs(app).edit().putString(KEY_TRIES, CoachTurn.encodeTries(map)).apply()
            }
        }
    }

    internal fun scheduleSingleRetry(context: Context, reminderId: String) {
        val app = context.applicationContext
        if (getTries(app, reminderId) >= CoachTurn.MAX_VOICE_TRIES) return
        val atMs = System.currentTimeMillis() + CoachTurn.SECOND_TRY_DELAY_MS
        synchronized(lock) {
            val map = CoachTurn.decodeRetries(prefs(app).getString(KEY_RETRIES, null))
            map.remove(reminderId)
            val updated = linkedMapOf(reminderId to atMs).apply { putAll(map) }
            prefs(app).edit().putString(KEY_RETRIES, CoachTurn.encodeRetries(updated)).apply()
        }
        scheduleRetryAlarm(app, reminderId, atMs)
        JarvisLog.i(TAG, "scheduled single retry id=$reminderId delayMin=${CoachTurn.SECOND_TRY_DELAY_MS / 60_000L}")
    }

    internal fun cancelRetry(context: Context, reminderId: String) {
        val app = context.applicationContext
        removeRetryRecord(app, reminderId)
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        alarms.cancel(retryIntent(app, reminderId))
    }

    private fun removeRetryRecord(context: Context, reminderId: String) {
        val app = context.applicationContext
        synchronized(lock) {
            val map = CoachTurn.decodeRetries(prefs(app).getString(KEY_RETRIES, null))
            if (map.remove(reminderId) != null) {
                prefs(app).edit().putString(KEY_RETRIES, CoachTurn.encodeRetries(map)).apply()
            }
        }
    }

    internal fun clearAllRetries(context: Context) {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java)
        val ids = synchronized(lock) {
            val map = CoachTurn.decodeRetries(prefs(app).getString(KEY_RETRIES, null))
            prefs(app).edit().remove(KEY_RETRIES).apply()
            map.keys.toList()
        }
        if (alarms != null) {
            ids.forEach { alarms.cancel(retryIntent(app, it)) }
        }
    }

    internal fun rearmRetries(context: Context) {
        val app = context.applicationContext
        if (!isEnabled(app)) {
            clearAllRetries(app)
            return
        }
        val now = System.currentTimeMillis()
        val entries = synchronized(lock) {
            CoachTurn.decodeRetries(prefs(app).getString(KEY_RETRIES, null)).toMap()
        }
        val kept = linkedMapOf<String, Long>()
        entries.forEach { (id, atMs) ->
            if (atMs > now) {
                kept[id] = atMs
                scheduleRetryAlarm(app, id, atMs)
            }
        }
        synchronized(lock) {
            prefs(app).edit().putString(KEY_RETRIES, CoachTurn.encodeRetries(kept)).apply()
        }
    }

    private fun scheduleRetryAlarm(context: Context, reminderId: String, atMs: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = retryIntent(context, reminderId)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
        if (canExact) {
            val openMain = PendingIntent.getActivity(
                context,
                STANDBY_NOTIF_ID,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(atMs, openMain), pi)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
        }
    }

    private fun retryIntent(context: Context, reminderId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, AgentAlarmReceiver::class.java)
                .setData(Uri.parse("jarvis-alarm:" + Uri.encode(RETRY_ALARM_PREFIX + reminderId))),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    // ------------------------------------------------------------------ notifications

    internal fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(STANDBY_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    STANDBY_CHANNEL,
                    "Coach standby",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Ongoing status while the coach waits to speak your next reminder."
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }
        if (nm.getNotificationChannel(ALERT_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    ALERT_CHANNEL,
                    "Coach restart alerts",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Tells you to tap once after a restart or update so the coach can speak reminders again."
                },
            )
        }
    }

    internal fun standbyNotification(
        context: Context,
        textOverride: String? = null,
        sensitiveActive: Boolean = false,
    ): Notification {
        ensureChannels(context)
        val openVoice = PendingIntent.getActivity(
            context,
            STANDBY_NOTIF_ID,
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN, "talking")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val body = textOverride ?: CoachTurn.STANDBY_NOTIF_TEXT
        val builder = NotificationCompat.Builder(context, STANDBY_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (sensitiveActive) CoachTurn.PRIVACY_LOCK_TITLE else CoachTurn.STANDBY_NOTIF_TITLE)
            .setContentText(if (sensitiveActive) CoachTurn.PRIVACY_LOCK_TEXT else body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (sensitiveActive) CoachTurn.PRIVACY_LOCK_TEXT else body))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openVoice)
        if (sensitiveActive) {
            val publicVersion = NotificationCompat.Builder(context, STANDBY_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(CoachTurn.PRIVACY_LOCK_TITLE)
                .setContentText(CoachTurn.PRIVACY_LOCK_TEXT)
                .setOngoing(true)
                .setSilent(true)
                .build()
            builder
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
        } else {
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        }
        return builder.build()
    }

    internal fun postRebootNotice(context: Context) {
        ensureChannels(context)
        val openMain = PendingIntent.getActivity(
            context,
            REBOOT_NOTIF_ID,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(CoachTurn.REBOOT_NOTIF_TITLE)
            .setContentText(CoachTurn.REBOOT_NOTIF_TEXT)
            .setStyle(NotificationCompat.BigTextStyle().bigText(CoachTurn.REBOOT_NOTIF_TEXT))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openMain)
            .setAutoCancel(true)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(REBOOT_NOTIF_ID, n)
        } catch (e: SecurityException) {
            JarvisLog.w(TAG, "cannot post reboot coach notice", e)
        }
    }

    internal fun cancelRebootNotice(context: Context) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(REBOOT_NOTIF_ID)
        }
    }
}

/**
 * 145/40.137 Slice 1: Microphone foreground service for the locked-phone reminder coach.
 * Waits quietly in standby with NO wake lock and NO mic open; acquires a short partial wake lock
 * only during an active reminder exchange, reusing [LockedVoiceTrialService]'s proven audio flow.
 */
class CoachVoiceService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val runningTurn = AtomicBoolean(false)
    private val focusToken = Any()

    @Volatile private var cancelled = false
    @Volatile private var turnThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        synchronized(lock) { instanceRef = WeakReference(this) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val fgStarted = try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                CoachVoiceRunner.STANDBY_NOTIF_ID,
                CoachVoiceRunner.standbyNotification(this),
                type,
            )
            true
        } catch (e: Exception) {
            JarvisLog.w(TAG, "Cannot start coach foreground service", e)
            false
        }

        if (action == ACTION_STOP || !fgStarted || AndroidPlatform.paymentOn(this) || !CoachVoiceRunner.isEnabled(this)) {
            cancelled = true
            stopTurn()
            if (fgStarted) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        cancelled = false
        synchronized(lock) { instanceRef = WeakReference(this) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelled = true
        stopTurn()
        synchronized(lock) {
            if (instanceRef?.get() === this) instanceRef = null
        }
        super.onDestroy()
    }

    internal fun showStandbyIfIdle() {
        if (!runningTurn.get()) {
            updateNotification(null, sensitiveActive = false)
        }
    }

    private fun stopTurn() {
        turnThread?.interrupt()
        main.post { Chime.stop() }
        SystemVoice.stop()
    }

    internal fun runReminderTurn(
        reminderId: String,
        text: String,
        aboutId: String?,
        sensitive: Boolean,
        attemptNumber: Int,
        isRetry: Boolean,
    ): Boolean {
        if (!runningTurn.compareAndSet(false, true)) return false
        updateNotification(
            text = if (sensitive) null else "Speaking reminder…",
            sensitiveActive = sensitive,
        )
        val wakeLock = runCatching {
            getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:coach_turn")
                ?.apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LOCK_TIMEOUT_MS)
                }
        }.getOrNull()
        turnThread = Thread({
            executeTurn(reminderId, text, aboutId, sensitive, attemptNumber, isRetry, wakeLock)
        }, "jarvis-coach-turn").apply { start() }
        return true
    }

    private fun executeTurn(
        reminderId: String,
        text: String,
        aboutId: String?,
        sensitive: Boolean,
        attemptNumber: Int,
        isRetry: Boolean,
        wakeLock: PowerManager.WakeLock?,
    ) {
        var heldActiveListener = false
        var focusAcquired = false
        var model: Model? = null
        var spokeAny = false
        var notifiedFallback = false
        var leaveOpenSilent = false
        var privacyDeclined = false
        var scheduleRetry = false
        var appliedAction = false
        var coachTurnedOff = false

        try {
            if (cancelled) {
                leaveOpenSilent = true
                scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                return
            }

            val initialDecision = CoachVoiceRunner.evaluateGate(this, sensitive, text)
            if (!initialDecision.allowed) {
                notifiedFallback = true
                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, initialDecision.reason, isRetry)
                return
            }

            if (CoachVoiceRunner.isAnotherTalkActive()) {
                notifiedFallback = true
                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, "another talk is open", isRetry)
                return
            }

            heldActiveListener = acquireActiveListenerHoldOnMain()
            MicHub.waitUntilIdle(1_500L)
            if (cancelled) {
                leaveOpenSilent = true
                scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                return
            }

            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                model = Model(WakeListener.Models.dir(this).absolutePath)
                PhoneAbilitiesController.clearModelLoadFailure(this)
            } catch (e: Throwable) {
                JarvisLog.w(TAG, "Cannot load Vosk model for coach", e)
                PhoneAbilitiesController.noteModelLoadFailed(this, "could not open the file")
                notifiedFallback = true
                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, "speech model failed to load", isRetry)
                return
            }

            val am = getSystemService(AudioManager::class.java)
            focusAcquired = AudioFocus.acquire(this, focusToken) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

            val liveGate: () -> Boolean = {
                !cancelled &&
                    !CoachVoiceRunner.isAnotherTalkActive() &&
                    CoachVoiceRunner.evaluateGate(this, sensitive, text).allowed
            }

            // 1. Privacy check first for any sensitive reminder (never read private text before "yes").
            if (sensitive) {
                var privacyOk = false
                for (attempt in 1..CoachTurn.MAX_ATTEMPTS) {
                    if (!liveGate()) {
                        if (!spokeAny) {
                            notifiedFallback = true
                            CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, "gate closed before speaking", isRetry)
                        } else {
                            leaveOpenSilent = true
                            scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                        }
                        return
                    }
                    if (attempt == 1) {
                        Chime.playBlocking(Chime.Kind.TRIAL_OPEN, usage = AudioAttributes.USAGE_MEDIA)
                    }
                    val q = CoachTurn.privacyQuestion(attempt)
                    val ok = speakLine(q, "coachp", liveGate)
                    if (!ok) {
                        if (!spokeAny) {
                            notifiedFallback = true
                            CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, "speech failed", isRetry)
                        } else {
                            leaveOpenSilent = true
                            scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                        }
                        return
                    }
                    spokeAny = true
                    JarvisLog.i(TAG, "spoke id=$reminderId kind=privacy attempt=$attempt")

                    val raw = listenWithGrammar(am, model, CoachTurn.PRIVACY_GRAMMAR_JSON, CoachTurn.LISTEN_WINDOW_MS, liveGate) {
                        CoachTurn.parsePrivacyAnswer(it) != null
                    }
                    when (raw) {
                        is RawListen.Refused -> {
                            if (!spokeAny) {
                                notifiedFallback = true
                                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, raw.reason, isRetry)
                            } else {
                                leaveOpenSilent = true
                                scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                            }
                            return
                        }
                        is RawListen.Cancelled, is RawListen.Held -> {
                            leaveOpenSilent = true
                            scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                            return
                        }
                        is RawListen.Heard -> {
                            val ans = CoachTurn.parsePrivacyAnswer(raw.text)
                            if (ans != null) {
                                JarvisLog.i(TAG, "heard id=$reminderId kind=privacy value=${ans.name.lowercase()}")
                            }
                            when (ans) {
                                CoachTurn.PrivacyAnswer.YES -> {
                                    privacyOk = true
                                    break
                                }
                                CoachTurn.PrivacyAnswer.NO -> {
                                    privacyDeclined = true
                                    leaveOpenSilent = true
                                    speakLine(CoachTurn.PRIVACY_NO_REPLY, "coachpr", liveGate)
                                    JarvisLog.i(TAG, "applied id=$reminderId action=privacy_declined")
                                    return
                                }
                                CoachTurn.PrivacyAnswer.QUIET -> {
                                    leaveOpenSilent = true
                                    speakLine(CoachTurn.QUIET_REPLY, "coachq", liveGate)
                                    JarvisLog.i(TAG, "applied id=$reminderId action=quiet")
                                    return
                                }
                                CoachTurn.PrivacyAnswer.COACH_OFF -> {
                                    coachTurnedOff = true
                                    leaveOpenSilent = true
                                    val out = CoachVoiceRunner.applyCoachOff(this, reminderId)
                                    speakLine(out.reply, "coachoff", { !cancelled && !AndroidPlatform.paymentOn(this) })
                                    return
                                }
                                null -> Unit
                            }
                        }
                    }
                }
                if (!privacyOk) {
                    // Unanswered privacy check: never read it out; keep open and allow at most one later try.
                    leaveOpenSilent = true
                    scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                    return
                }
            }

            // 2. Main reminder question: 8 s window, one repeat (plus explicit "repeat" up to MAX_REPEATS).
            var attempt = 1
            var repeats = 0
            var mainMatched: CoachTurn.MainAnswer? = null
            while (attempt <= CoachTurn.MAX_ATTEMPTS) {
                if (!liveGate()) {
                    if (!spokeAny) {
                        notifiedFallback = true
                        CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, "gate closed before speaking", isRetry)
                    } else {
                        leaveOpenSilent = true
                        scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                    }
                    return
                }
                if (!sensitive && attempt == 1 && repeats == 0) {
                    Chime.playBlocking(Chime.Kind.TRIAL_OPEN, usage = AudioAttributes.USAGE_MEDIA)
                }
                val q = CoachTurn.reminderQuestion(text, if (repeats > 0) 1 else attempt)
                val ok = speakLine(q, "coachq", liveGate)
                if (!ok) {
                    if (!spokeAny) {
                        notifiedFallback = true
                        CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, "speech failed", isRetry)
                    } else {
                        leaveOpenSilent = true
                        scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                    }
                    return
                }
                spokeAny = true
                JarvisLog.i(TAG, "spoke id=$reminderId kind=question attempt=$attempt")

                val raw = listenWithGrammar(am, model, CoachTurn.MAIN_GRAMMAR_JSON, CoachTurn.LISTEN_WINDOW_MS, liveGate) {
                    CoachTurn.parseMainAnswer(it) != null
                }
                when (raw) {
                    is RawListen.Refused -> {
                        if (!spokeAny) {
                            notifiedFallback = true
                            CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, raw.reason, isRetry)
                        } else {
                            leaveOpenSilent = true
                            scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                        }
                        return
                    }
                    is RawListen.Cancelled, is RawListen.Held -> {
                        leaveOpenSilent = true
                        scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                        return
                    }
                    is RawListen.Heard -> {
                        val ans = CoachTurn.parseMainAnswer(raw.text)
                        if (ans != null) {
                            JarvisLog.i(TAG, "heard id=$reminderId kind=main value=${ans.name.lowercase()}")
                        }
                        if (ans == CoachTurn.MainAnswer.REPEAT) {
                            if (repeats < CoachTurn.MAX_REPEATS) {
                                repeats++
                                continue
                            } else {
                                break
                            }
                        }
                        if (ans == CoachTurn.MainAnswer.UNDO) {
                            val undoOut = CoachVoiceRunner.applyUndo(this)
                            speakLine(undoOut.reply, "coachu", liveGate)
                            if (undoOut.applied) {
                                leaveOpenSilent = true
                                return
                            }
                            attempt++
                            continue
                        }
                        if (ans != null) {
                            mainMatched = ans
                            break
                        }
                        attempt++
                    }
                }
            }

            val answer = mainMatched
            if (answer == null) {
                // Silence or unrecognised twice: keep open, voice at most one more time later.
                leaveOpenSilent = true
                scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                return
            }

            // 3. Apply the answer and repeat back.
            var applyResult: CoachVoiceRunner.ApplyOutcome? = null
            when (answer) {
                CoachTurn.MainAnswer.DONE -> {
                    applyResult = CoachVoiceRunner.applyDone(this, reminderId)
                }
                CoachTurn.MainAnswer.LATER_15,
                CoachTurn.MainAnswer.LATER_30,
                CoachTurn.MainAnswer.LATER_60,
                -> {
                    val spec = CoachTurn.laterSpec(answer)!!
                    applyResult = CoachVoiceRunner.applyLater(this, reminderId, spec)
                }
                CoachTurn.MainAnswer.NOT_TODAY -> {
                    applyResult = CoachVoiceRunner.applyTomorrow(this, reminderId)
                }
                CoachTurn.MainAnswer.DROP_IT -> {
                    applyResult = handleDropFollowUp(am, model, reminderId, liveGate)
                    if (applyResult == null) {
                        leaveOpenSilent = true
                        scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                        return
                    }
                }
                CoachTurn.MainAnswer.QUIET -> {
                    leaveOpenSilent = true
                    JarvisLog.i(TAG, "applied id=$reminderId action=quiet")
                    applyResult = CoachVoiceRunner.ApplyOutcome(false, CoachTurn.QUIET_REPLY)
                }
                CoachTurn.MainAnswer.COACH_OFF -> {
                    coachTurnedOff = true
                    leaveOpenSilent = true
                    applyResult = CoachVoiceRunner.applyCoachOff(this, reminderId)
                }
                CoachTurn.MainAnswer.UNDO,
                CoachTurn.MainAnswer.REPEAT,
                -> return
            }

            if (applyResult.reply == CoachTurn.COACH_OFF_REPLY) {
                coachTurnedOff = true
                leaveOpenSilent = true
            } else if (applyResult.reply == CoachTurn.KEEP_OPEN_REPLY || applyResult.reply == CoachTurn.QUIET_REPLY || applyResult.reply == CoachTurn.COULD_NOT_DONE_REPLY) {
                leaveOpenSilent = true
            }
            appliedAction = applyResult.applied && !coachTurnedOff && !leaveOpenSilent
            val canReply = if (coachTurnedOff) { { !cancelled && !AndroidPlatform.paymentOn(this) } } else liveGate
            speakLine(applyResult.reply, "coachr", canReply)

            // 4. Short window right after an applied change so "undo" works hands-free.
            if (applyResult.allowUndoWindow && liveGate()) {
                val undoRaw = listenWithGrammar(
                    am = am,
                    model = model,
                    grammarJson = CoachTurn.UNDO_GRAMMAR_JSON,
                    windowMs = CoachTurn.UNDO_LISTEN_WINDOW_MS,
                    shouldContinue = liveGate,
                    isMatch = { CoachTurn.parseUndoAnswer(it) != null },
                )
                if (undoRaw is RawListen.Heard) {
                    val undoAns = CoachTurn.parseUndoAnswer(undoRaw.text)
                    if (undoAns != null) {
                        JarvisLog.i(TAG, "heard id=$reminderId kind=undo value=${undoAns.name.lowercase()}")
                    }
                    when (undoAns) {
                        CoachTurn.UndoAnswer.UNDO -> {
                            val reverted = CoachVoiceRunner.applyUndo(this)
                            speakLine(reverted.reply, "coachur", liveGate)
                            if (reverted.applied) {
                                appliedAction = false
                                leaveOpenSilent = true
                            }
                        }
                        CoachTurn.UndoAnswer.COACH_OFF -> {
                            coachTurnedOff = true
                            val off = CoachVoiceRunner.applyCoachOff(this, reminderId)
                            speakLine(off.reply, "coachoff", { !cancelled && !AndroidPlatform.paymentOn(this) })
                        }
                        null -> Unit
                    }
                }
            }
        } catch (e: Throwable) {
            JarvisLog.w(TAG, "coach turn failed unexpectedly", e)
            if (!spokeAny) {
                notifiedFallback = true
                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, "unexpected error", isRetry)
            } else {
                leaveOpenSilent = true
                scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
            }
        } finally {
            runCatching { model?.close() }
            if (focusAcquired) AudioFocus.release(this, focusToken)
            if (heldActiveListener) {
                main.post { ActiveModeService.holdListener(false) }
            }
            // Guarantee every unanswered exit posts a quiet open notice and keeps the item (never silent in Payment mode).
            if (!appliedAction && !notifiedFallback && !AndroidPlatform.paymentOn(this)) {
                if (scheduleRetry && !coachTurnedOff && !privacyDeclined) {
                    CoachVoiceRunner.scheduleSingleRetry(this, reminderId)
                }
                CoachVoiceRunner.postSilentFallback(this, reminderId, text, aboutId, sensitive)
            }
            CoachVoiceRunner.releaseNoticeClaim(reminderId)
            runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
            runningTurn.set(false)
            turnThread = null
            main.post {
                if (CoachVoiceRunner.shouldStayInStandby(this)) {
                    updateNotification(null, sensitiveActive = false)
                } else {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun handleDropFollowUp(
        am: AudioManager?,
        model: Model,
        reminderId: String,
        liveGate: () -> Boolean,
    ): CoachVoiceRunner.ApplyOutcome? {
        for (attempt in 1..CoachTurn.MAX_ATTEMPTS) {
            if (!liveGate()) return null
            val ok = speakLine(CoachTurn.dropQuestion(attempt), "coachd", liveGate)
            if (!ok) return null
            JarvisLog.i(TAG, "spoke id=$reminderId kind=drop attempt=$attempt")

            val raw = listenWithGrammar(am, model, CoachTurn.DROP_GRAMMAR_JSON, CoachTurn.LISTEN_WINDOW_MS, liveGate) {
                CoachTurn.parseDropAnswer(it) != null
            }
            when (raw) {
                is RawListen.Refused, is RawListen.Cancelled, is RawListen.Held -> return null
                is RawListen.Heard -> {
                    val ans = CoachTurn.parseDropAnswer(raw.text)
                    if (ans != null) {
                        JarvisLog.i(TAG, "heard id=$reminderId kind=drop value=${ans.name.lowercase()}")
                    }
                    when (ans) {
                        CoachTurn.DropAnswer.JUST_TODAY ->
                            return CoachVoiceRunner.applyTomorrow(this, reminderId)
                        CoachTurn.DropAnswer.FOR_GOOD ->
                            return CoachVoiceRunner.applyDone(this, reminderId, actionName = "drop_for_good")
                        CoachTurn.DropAnswer.KEEP_OPEN ->
                            return CoachVoiceRunner.ApplyOutcome(false, CoachTurn.KEEP_OPEN_REPLY)
                        CoachTurn.DropAnswer.UNDO ->
                            // Cancel dropping the current reminder without reverting an earlier one.
                            return CoachVoiceRunner.ApplyOutcome(false, CoachTurn.KEEP_OPEN_REPLY)
                        CoachTurn.DropAnswer.QUIET -> {
                            JarvisLog.i(TAG, "applied id=$reminderId action=quiet")
                            return CoachVoiceRunner.ApplyOutcome(false, CoachTurn.QUIET_REPLY)
                        }
                        CoachTurn.DropAnswer.COACH_OFF ->
                            return CoachVoiceRunner.applyCoachOff(this, reminderId)
                        null -> Unit
                    }
                }
            }
        }
        return null
    }

    private fun speakLine(text: String, prefix: String, shouldContinue: () -> Boolean): Boolean {
        if (!shouldContinue()) return false
        val ok = SystemVoice.speakBlocking(
            context = this,
            text = text,
            utteranceId = SystemVoice.nextId(prefix),
            usage = AudioAttributes.USAGE_MEDIA,
            timeoutMs = 20_000L,
            shouldContinue = shouldContinue,
        )
        if (ok) {
            try { Thread.sleep(150L) } catch (_: InterruptedException) { return false }
        }
        return ok
    }

    private sealed interface RawListen {
        data class Heard(val text: String?) : RawListen
        data class Refused(val reason: String) : RawListen
        data object Held : RawListen
        data object Cancelled : RawListen
    }

    @SuppressLint("MissingPermission")
    private fun listenWithGrammar(
        am: AudioManager?,
        model: Model,
        grammarJson: String,
        windowMs: Long,
        shouldContinue: () -> Boolean,
        isMatch: (String?) -> Boolean,
    ): RawListen {
        var recognizer: Recognizer? = null
        var rec: AudioRecord? = null
        try {
            recognizer = Recognizer(model, MicHub.RATE.toFloat(), grammarJson)
            val chunkBytes = 3200 // 100 ms of 16 kHz mono 16-bit PCM
            val minBuf = AudioRecord.getMinBufferSize(
                MicHub.RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) return RawListen.Refused("mic buffer unavailable")

            rec = try {
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(MicHub.RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build(),
                    )
                    .setBufferSizeInBytes(maxOf(minBuf, chunkBytes * 4))
                    .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setPrivacySensitive(false) }
                    .build()
            } catch (_: SecurityException) {
                return RawListen.Refused("permission refused")
            } catch (_: Throwable) {
                return RawListen.Refused("mic open failed")
            }

            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                return RawListen.Refused("mic not initialized")
            }
            try {
                rec.startRecording()
            } catch (_: IllegalStateException) {
                return RawListen.Refused("mic start refused")
            }
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                return RawListen.Refused("mic did not start recording")
            }

            val buf = ByteArray(chunkBytes)
            val startMs = System.currentTimeMillis()
            val deadlineMs = startMs + windowMs
            var checkedSilence = false
            var sawBytes = false
            var heardText: String? = null

            while (System.currentTimeMillis() < deadlineMs) {
                if (cancelled || Thread.currentThread().isInterrupted) return RawListen.Cancelled
                if (!shouldContinue()) return RawListen.Held

                val n = rec.read(buf, 0, buf.size)
                if (n < 0) return RawListen.Refused("mic read failed ($n)")
                if (n == 0) continue
                sawBytes = true

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !checkedSilence && System.currentTimeMillis() - startMs >= 500L) {
                    checkedSilence = true
                    val silenced = am?.activeRecordingConfigurations?.any {
                        it.clientAudioSessionId == rec.audioSessionId && it.isClientSilenced
                    } == true
                    if (silenced) return RawListen.Refused("mic silenced by Android")
                }

                if (recognizer.acceptWaveForm(buf, n)) {
                    val txt = JSONObject(recognizer.result).optString("text")
                    if (isMatch(txt)) {
                        heardText = txt
                        break
                    }
                }
            }
            if (heardText == null && !sawBytes) {
                return RawListen.Refused("no audio received")
            }
            if (heardText == null) {
                heardText = JSONObject(recognizer.finalResult).optString("text")
            }
            if (!cancelled) {
                Chime.playBlocking(Chime.Kind.TRIAL_CLOSE, usage = AudioAttributes.USAGE_MEDIA)
            }
            return RawListen.Heard(heardText)
        } catch (_: Throwable) {
            return RawListen.Refused("mic read error")
        } finally {
            runCatching { rec?.stop() }
            runCatching { rec?.release() }
            runCatching { recognizer?.close() }
        }
    }

    private fun acquireActiveListenerHoldOnMain(): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return ActiveModeService.acquireListenerHold()
        }
        val latch = CountDownLatch(1)
        var acquired = false
        main.post {
            acquired = ActiveModeService.acquireListenerHold()
            latch.countDown()
        }
        return try {
            latch.await(500L, TimeUnit.MILLISECONDS) && acquired
        } catch (_: InterruptedException) {
            false
        }
    }

    private fun updateNotification(text: String?, sensitiveActive: Boolean) {
        try {
            getSystemService(NotificationManager::class.java)?.notify(
                CoachVoiceRunner.STANDBY_NOTIF_ID,
                CoachVoiceRunner.standbyNotification(this, textOverride = text, sensitiveActive = sensitiveActive),
            )
        } catch (_: SecurityException) {
        }
    }

    companion object {
        private const val TAG = CoachTurn.LOG_TAG
        private const val WAKE_LOCK_TIMEOUT_MS = 120_000L
        const val ACTION_STANDBY = "com.kbhatiya999.jarvis.action.COACH_STANDBY"
        const val ACTION_STOP = "com.kbhatiya999.jarvis.action.COACH_STOP"

        private val lock = Any()
        private var instanceRef: WeakReference<CoachVoiceService>? = null

        fun activeInstance(): CoachVoiceService? = synchronized(lock) { instanceRef?.get() }

        fun stopService(context: Context) {
            val svc = activeInstance()
            if (svc != null) {
                svc.cancelled = true
                svc.stopTurn()
            }
            context.applicationContext.stopService(Intent(context.applicationContext, CoachVoiceService::class.java))
        }

        fun stopForPayment(context: Context) {
            val svc = activeInstance()
            if (svc != null) {
                svc.cancelled = true
                svc.stopTurn()
            }
            context.applicationContext.stopService(Intent(context.applicationContext, CoachVoiceService::class.java))
        }
    }
}
