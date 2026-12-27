package com.kbhatiya999.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.KeyguardManager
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
import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.ConversationFeed
import com.kbhatiya999.jarvis.core.ConversationState
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.LiveSession
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.SpeakerWho
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.VOICE_RMS
import com.kbhatiya999.jarvis.core.VoiceDecision
import com.kbhatiya999.jarvis.core.VoiceKind
import com.kbhatiya999.jarvis.core.VoicePolicy
import com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate
import com.kbhatiya999.jarvis.domain.ItemMoment
import com.kbhatiya999.jarvis.core.VoiceRequest
import com.kbhatiya999.jarvis.core.VoiceTools
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.core.memory.DateWords
import com.kbhatiya999.jarvis.core.memory.DirectKnob
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.domain.CoachTurn
import com.kbhatiya999.jarvis.domain.DistressCheck
import com.kbhatiya999.jarvis.domain.ChangeRule
import com.kbhatiya999.jarvis.domain.KeptWords
import com.kbhatiya999.jarvis.domain.Rhythms
import com.kbhatiya999.jarvis.domain.Turn
import com.kbhatiya999.jarvis.domain.TurnBook
import com.kbhatiya999.jarvis.domain.KeyError
import com.kbhatiya999.jarvis.domain.KeyErrorKind
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import com.kbhatiya999.jarvis.living.LivingData
import com.kbhatiya999.jarvis.living.LivingPhoneData
import com.kbhatiya999.jarvis.living.Outcome as LivingOutcome
import dev.freellm.PingKind
import dev.freellm.Provider
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 145/40.139 (replacing fixed command script of 145/40.137): Android coordinator for the hands-free
 * locked-phone coach reminder loop. When a phone-local reminder comes due, opens a free Gemini Live
 * conversation (reusing [LiveSession], [AndroidAudio]/[MicHub]/[CallPath], [OneJarvis], and
 * [CoachVoiceService]'s already-running microphone foreground service), with offline Vosk short
 * answers as the fallback when there is no key, no network, the free limit is reached, or Live fails.
 *
 * Privacy: never logs audio, raw heard words, or private reminder text. 148/1.1 a sentence nothing acted on is kept on the
 * phone only ([KeptWordsBox]) until the person decides.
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
        val linkedDropped: Boolean = false,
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

    internal fun isAnotherTalkActive(): Boolean = isOtherTalkActive(ignoreSelfLive = false)

    internal fun isOtherTalkActive(ignoreSelfLive: Boolean): Boolean =
        VoiceChatService.running ||
            ActiveModeService.awake ||
            OneJarvis.chat != null ||
            (!ignoreSelfLive && (OneJarvis.coach != null || CoachVoiceService.isLiveSessionActive)) ||
            LockedVoiceTrialService.isExchangeRunning ||
            Speaker.active

    private fun shouldRunStandby(context: Context): Boolean {
        val app = context.applicationContext
        if (!isEnabled(app)) return false
        if (AndroidPlatform.paymentOn(app)) return false
        val mic = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // 148/1.1 no speech model and no key still stands by: the coach speaks and says it cannot hear
        return mic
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
        // Only voice again if the reminder is still open/unanswered and its moment has not passed.
        if (reminder.status != TimedReminders.Status.SAID) {
            JarvisLog.i(TAG, "skip retry id=$reminderId status=${reminder.status.name.lowercase()}")
            return
        }
        val jarvis = AndroidPlatform.jarvis(app)
        val catById = runCatching { jarvis.memory.livingCatalogue().associateBy { it.id } }.getOrDefault(emptyMap())
        val momentDec = ItemMomentGate.checkReminder(
            reminder, catById, jarvis.agent.clock, System.currentTimeMillis(), holds = TurnBookBox.holds(app),
        )
        if (!momentDec.allowSpeechAndContext) {
            JarvisLog.i(TAG, "skip retry id=$reminderId reason=moment_${momentDec.state.name.lowercase()}")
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
        // 148/5.1 the repeating thing was answered today: the ring stands, nothing is asked
        if (TurnBookBox.rhythmAnswered(app, reminderId, aboutId, reminderAtMs)) {
            JarvisLog.i(TAG, "fallback id=$reminderId reason=already answered today")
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
            reminderAtMs = reminderAtMs,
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
            // 148/2.1 the notice shown when the coach cannot speak can be answered
            platform.notifyReminder("Reminder", text, sensitive, aboutId)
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
                if (actionName == "drop_for_good") {
                    if (!memory.enabled) {
                        val noun = if (isRoutine) "routine" else "item"
                        JarvisLog.i(TAG, "drop refused id=$reminderId: linked $noun while memory is off")
                        return@runOnMainBlocking ApplyOutcome(
                            false,
                            "I can't drop a linked $noun while memory is off, so I left it open.",
                        )
                    }
                    val outcome = runCatching { living.drop(realAboutId) }.getOrElse {
                        JarvisLog.w(TAG, "drop failed id=$reminderId for linked item $realAboutId", it)
                        return@runOnMainBlocking ApplyOutcome(
                            false,
                            "I couldn't drop that linked item, so I kept it open.",
                        )
                    }
                    if (outcome != LivingOutcome.APPLIED && outcome != LivingOutcome.QUEUED_FOR_GEMINI && outcome != LivingOutcome.SAVED_WILL_SYNC) {
                        JarvisLog.w(TAG, "drop not applied id=$reminderId outcome=${outcome.name}")
                        return@runOnMainBlocking ApplyOutcome(
                            false,
                            "I couldn't drop that linked item, so I kept it open.",
                        )
                    }
                    lastChange = LastChange(
                        before = before,
                        changedAtMs = nowMs,
                        linkedItemId = realAboutId,
                        linkedPriorStatus = priorStatus,
                        linkedIsRoutine = isRoutine,
                        linkedOutcome = outcome,
                        linkedDropped = true,
                    )
                    cancelRetry(app, reminderId)
                    reminders.dismiss(reminderId)
                    TypedReminderActions.cancelNotice(app, reminderId)
                    JarvisLog.i(TAG, "applied id=$reminderId action=drop_for_good linked=true routine=$isRoutine outcome=${outcome.name}")
                    val noun = if (isRoutine) "routine" else "item"
                    val msg = if (outcome == LivingOutcome.APPLIED) {
                        CoachTurn.DROPPED_REPLY
                    } else {
                        "I stopped the reminder and queued a request to drop that $noun. It is not deleted yet until Gemini applies it."
                    }
                    return@runOnMainBlocking ApplyOutcome(
                        applied = true,
                        reply = msg,
                        allowUndoWindow = true,
                    )
                }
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
                TurnBookBox.doneReminder(app, before)
                TypedReminderActions.cancelNotice(app, reminderId)
                JarvisLog.i(TAG, "applied id=$reminderId action=$actionName linked=true outcome=${outcome.name}")
                return@runOnMainBlocking ApplyOutcome(
                    applied = true,
                    reply = CoachTurn.DONE_REPLY,
                    allowUndoWindow = true,
                )
            }
            lastChange = LastChange(before, nowMs)
            cancelRetry(app, reminderId)
            val ok = reminders.dismiss(reminderId)
            TypedReminderActions.cancelNotice(app, reminderId)
            if (ok) {
                if (actionName != "drop_for_good") TurnBookBox.doneReminder(app, before)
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

    /** 148/3.1 Puts back a reminder that a yes in the book of turns moved. */
    internal fun restoreMoved(context: Context, before: TimedReminders.Reminder): Boolean {
        val app = context.applicationContext
        return runOnMainBlocking {
            val result = AndroidPlatform.jarvis(app).agent.timedReminders.restoreSnapshot(before)
            if (lastChange?.before?.id == before.id) lastChange = null
            result != TimedReminders.RestoreResult.NOT_RESTORED
        } == true
    }

    internal fun applyUndo(context: Context): ApplyOutcome {
        val app = context.applicationContext
        val change = lastChange
        // 148/3.1 "undo" takes the newest change, whether the coach made it or the book of turns did
        val book = TurnBookBox.newestChange(app)
        if (book != null && (change == null || book.atMs >= change.changedAtMs)) {
            return if (TurnBookBox.undo(app, book.id)) {
                ApplyOutcome(true, CoachTurn.UNDONE_REPLY)
            } else {
                ApplyOutcome(false, CoachTurn.NOTHING_TO_UNDO_REPLY)
            }
        }
        if (change == null || System.currentTimeMillis() - change.changedAtMs > CoachTurn.UNDO_MEMORY_MS) {
            return ApplyOutcome(false, CoachTurn.NOTHING_TO_UNDO_REPLY)
        }
        return runOnMainBlocking {
            val jarvis = AndroidPlatform.jarvis(app)
            val linkedId = change.linkedItemId
            if (linkedId != null && !change.linkedDropped) {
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
            TurnBookBox.notDoneReminder(app, change.before)
            lastChange = null
            JarvisLog.i(TAG, "applied id=${change.before.id} action=undo linked=${linkedId != null} dropped=${change.linkedDropped}")
            val reply = if (change.linkedDropped) {
                "The reminder is back. If a drop request was already sent to Gemini, you may need to cancel it there."
            } else {
                CoachTurn.UNDONE_REPLY
            }
            ApplyOutcome(true, reply)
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

    internal fun applyPartlyDone(context: Context, reminderId: String, note: String): ApplyOutcome {
        val app = context.applicationContext
        return runOnMainBlocking {
            val jarvis = AndroidPlatform.jarvis(app)
            val reminders = jarvis.agent.timedReminders
            val item = reminders.items.value.firstOrNull { it.id == reminderId }
                ?: return@runOnMainBlocking ApplyOutcome(false, "I couldn't find that reminder.")
            cancelRetry(app, reminderId)
            val cleanNote = note.trim()
            val entry = if (cleanNote.isNotEmpty()) {
                "Partly done (${item.text}): $cleanNote"
            } else {
                "Partly done: ${item.text}"
            }
            val savedToMemory = saveNoteEntry(jarvis, entry)
            JarvisLog.i(TAG, "applied id=$reminderId action=partly_done memory=$savedToMemory")
            val msg = if (savedToMemory) {
                "Noted as partly done and kept open."
            } else {
                "Noted on this phone as partly done and kept open."
            }
            ApplyOutcome(true, msg, allowUndoWindow = false)
        } ?: ApplyOutcome(false, "Could not save that note right now.")
    }

    internal fun applyAddNote(context: Context, reminderId: String, note: String): ApplyOutcome {
        val app = context.applicationContext
        val cleanNote = note.trim()
        if (cleanNote.isEmpty()) return ApplyOutcome(false, "There was no note text to save.")
        return runOnMainBlocking {
            val jarvis = AndroidPlatform.jarvis(app)
            val item = jarvis.agent.timedReminders.items.value.firstOrNull { it.id == reminderId }
            val entry = if (item != null) "Note (${item.text}): $cleanNote" else "Note: $cleanNote"
            val savedToMemory = saveNoteEntry(jarvis, entry)
            JarvisLog.i(TAG, "applied id=$reminderId action=add_note memory=$savedToMemory")
            val msg = if (savedToMemory) {
                "Saved that note."
            } else {
                "Saved that note on this phone."
            }
            ApplyOutcome(true, msg, allowUndoWindow = false)
        } ?: ApplyOutcome(false, "Could not save that note right now.")
    }

    private fun saveNoteEntry(jarvis: com.kbhatiya999.jarvis.core.Jarvis, entry: String): Boolean {
        if (jarvis.memory.enabled) {
            val living = (LivingData.actions as? LivingPhoneData) ?: LivingPhoneData(jarvis)
            val out = runCatching { living.capture(entry) }.getOrNull()
            if (out == LivingOutcome.APPLIED || out == LivingOutcome.SAVED_WILL_SYNC) return true
        }
        jarvis.chats.note(Message.DECISION, entry)
        return false
    }

    internal fun applyMove(context: Context, reminderId: String, rawWhen: String): ApplyOutcome {
        val app = context.applicationContext
        val clean = rawWhen.trim()
        if (clean.isEmpty()) return ApplyOutcome(false, "No new time was given. Ask when they want it.")
        return runOnMainBlocking {
            val reminders = AndroidPlatform.jarvis(app).agent.timedReminders
            val before = reminders.items.value.firstOrNull { it.id == reminderId }
                ?: return@runOnMainBlocking ApplyOutcome(false, "That reminder is no longer open.")
            val nowMs = System.currentTimeMillis()
            val targetAtMs = parseMoveTargetMs(clean, before.at, nowMs)
                ?: return@runOnMainBlocking ApplyOutcome(
                    false,
                    "Could not read \"$clean\" as a future time. Ask what exact time or how many minutes from now they want.",
                )
            lastChange = LastChange(before, nowMs)
            cancelRetry(app, reminderId)
            when (val res = reminders.moveById(reminderId, targetAtMs, includeRung = true)) {
                is TimedReminders.Result.Ok -> {
                    TypedReminderActions.cancelNotice(app, reminderId)
                    clearTries(app, reminderId)
                    val label = formatWhenLabel(res.reminder.at, nowMs)
                    JarvisLog.i(TAG, "applied id=$reminderId action=move")
                    ApplyOutcome(true, "Moved to $label.", allowUndoWindow = true)
                }
                is TimedReminders.Result.Error -> {
                    lastChange = null
                    JarvisLog.w(TAG, "move failed id=$reminderId: ${res.message}")
                    ApplyOutcome(false, res.message)
                }
            }
        } ?: ApplyOutcome(false, CoachTurn.KEEP_OPEN_REPLY)
    }

    private fun parseMoveTargetMs(rawWhen: String, originalAtMs: Long, nowMs: Long): Long? {
        val clean = rawWhen.trim()
        if (clean.isEmpty()) return null
        val zone = ZoneId.systemDefault()
        PhoneClock.parseLocal(clean)?.takeIf { it > nowMs }?.let { return it }

        val lower = clean.lowercase(Locale.ENGLISH)
        val extraRelMs: Long? = when {
            "half an hour" in lower || "half hour" in lower -> 30 * 60_000L
            "quarter hour" in lower || "quarter of an hour" in lower -> 15 * 60_000L
            else -> SHORT_REL_RE.matchEntire(lower)?.let { m ->
                val n = m.groupValues[1].toLongOrNull() ?: return@let null
                if (m.groupValues[2].startsWith("h")) n * 3_600_000L else n * 60_000L
            }
        }
        val relMs = extraRelMs ?: DateWords.readRelativeOffsetMs(clean)
        if (relMs != null && relMs > 0L) {
            return nowMs + relMs
        }

        val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val today = RoutineSchedule.Day(nowZdt.year, nowZdt.monthValue, nowZdt.dayOfMonth)
        val said = DateWords.read(clean, today) ?: return null
        val day = said.day
        val minute = said.minute
        val origTime = Instant.ofEpochMilli(originalAtMs).atZone(zone).toLocalTime()
        return when {
            day != null && minute != null -> {
                val date = LocalDate.of(day.year, day.month, day.day)
                val time = LocalTime.of(minute / 60, minute % 60)
                date.atTime(time).atZone(zone).toInstant().toEpochMilli().takeIf { it > nowMs }
            }
            day == null && minute != null -> {
                val time = LocalTime.of(minute / 60, minute % 60)
                var zdt = nowZdt.toLocalDate().atTime(time).atZone(zone)
                if (!zdt.toInstant().toEpochMilli().let { it > nowMs }) {
                    zdt = zdt.plusDays(1)
                }
                zdt.toInstant().toEpochMilli()
            }
            day != null -> {
                val date = LocalDate.of(day.year, day.month, day.day)
                date.atTime(origTime).atZone(zone).toInstant().toEpochMilli().takeIf { it > nowMs }
            }
            else -> null
        }
    }

    internal fun buildReminderContext(
        context: Context,
        reminderId: String,
        text: String,
        atMs: Long,
        aboutId: String?,
    ): String {
        val app = context.applicationContext
        return runOnMainBlocking {
            val jarvis = AndroidPlatform.jarvis(app)
            val nowMs = System.currentTimeMillis()
            val memory = jarvis.memory
            val ws = memory.currentWorkingSet()
            val realAboutId = aboutId?.takeIf { it.isNotBlank() && it !in TimedReminders.SHARED_SNOOZE_IDS }
            buildString {
                append("Due reminder: \"").append(text.trim()).append("\"")
                if (atMs > 0L) append(" (scheduled for ").append(formatWhenLabel(atMs, nowMs)).append(")")
                append(".\n")
                if (realAboutId != null) {
                    val entry = memory.livingCatalogue().firstOrNull { it.id == realAboutId }
                    val intention = ws?.intentions.orEmpty().firstOrNull { it.aboutId == realAboutId }
                    val deadline = ws?.deadlines.orEmpty().firstOrNull { it.id == realAboutId }
                    val appt = ws?.appointments.orEmpty().firstOrNull { it.id == realAboutId }
                    val routine = ws?.routines.orEmpty().firstOrNull { it.id == realAboutId }
                        ?: ws?.ruleRoutines.orEmpty().firstOrNull { it.id == realAboutId }
                    append("Linked item:\n")
                    entry?.home?.takeIf { it.isNotBlank() }?.let { append("- Area/Project: ").append(it).append('\n') }
                    (entry?.outcome?.takeIf { it.isNotBlank() } ?: intention?.reason?.takeIf { it.isNotBlank() })
                        ?.let { append("- Purpose: ").append(it.take(240)).append('\n') }
                    if (entry != null && !PrivacyPolicy.isPrivateVisibility(entry.visibility)) {
                        entry.body?.takeIf { it.isNotBlank() }?.let { append("- Note: ").append(it.take(280)).append('\n') }
                    }
                    (entry?.status ?: if (routine?.reported != null) routine.reported else null)
                        ?.takeIf { it.isNotBlank() }
                        ?.let { append("- Status: ").append(it).append('\n') }
                    (deadline?.dueMs ?: entry?.dueMs)?.let { dueMs ->
                        val dec = ItemMomentGate.check(
                            title = entry?.title ?: text,
                            dueMs = dueMs,
                            clock = jarvis.agent.clock,
                            nowMs = nowMs,
                            isFirm = deadline?.hard == true || entry?.dueKind?.trim()?.lowercase() == "hard",
                            isBill = entry?.isBill == true,
                            isAppointment = entry != null && "Appointment" in entry.kinds,
                            hold = TurnBookBox.holds(app)[realAboutId],
                        )
                        if (dec.allowSpeechAndContext) {
                            append("- Due: ").append(formatWhenLabel(dueMs, nowMs)).append('\n')
                        }
                    }
                    (appt?.repeat ?: entry?.repeat)?.takeIf { it.isNotBlank() }
                        ?.let { append("- Repeats: ").append(it).append('\n') }
                    entry?.waitingOn?.takeIf { it.isNotBlank() }
                        ?.let { append("- Waiting on: ").append(it).append('\n') }
                    if (entry != null && entry.blockedBy.isNotEmpty()) {
                        append("- Blocked by: ").append(entry.blockedBy.take(3).joinToString(", ")).append('\n')
                    }
                }
                val today = buildTodaySummaryLocked(jarvis, app, excludeReminderId = reminderId, nowMs = nowMs)
                if (today.isNotBlank()) {
                    append("\nTODAY ON THIS PHONE:\n").append(today)
                }
            }.trim()
        } ?: "Due reminder: \"$text\"."
    }

    internal fun buildTodaySummary(context: Context, excludeReminderId: String): String {
        val app = context.applicationContext
        return runOnMainBlocking {
            val jarvis = AndroidPlatform.jarvis(app)
            buildTodaySummaryLocked(jarvis, app, excludeReminderId, System.currentTimeMillis())
        } ?: "Could not read today's items right now."
    }

    private fun buildTodaySummaryLocked(
        jarvis: com.kbhatiya999.jarvis.core.Jarvis,
        app: Context,
        excludeReminderId: String,
        nowMs: Long,
    ): String {
        val clock = jarvis.agent.clock
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val effectiveToday = ItemMoment.effectiveDayIso(clock.localDate(nowMs), clock.hour(nowMs))
        val catById = runCatching { jarvis.memory.livingCatalogue().associateBy { it.id } }.getOrDefault(emptyMap())
        val holds = TurnBookBox.holds(app)
        val reminders = jarvis.agent.timedReminders.items.value
            .filter { r ->
                if (r.id == excludeReminderId ||
                    r.status !in setOf(
                        TimedReminders.Status.PENDING,
                        TimedReminders.Status.SAID,
                        TimedReminders.Status.MISSED,
                    )
                ) return@filter false
                val dec = ItemMomentGate.checkReminder(r, catById, clock, nowMs, treatOnTimeAsLive = true, holds = holds)
                dec.allowSpeechAndContext &&
                    (dec.state == ItemMoment.State.OWED ||
                        ItemMoment.effectiveDayIso(clock.localDate(r.at), clock.hour(r.at)) == effectiveToday)
            }
            .sortedBy { it.at }
            .take(8)
        val ws = jarvis.memory.currentWorkingSet()
        val deadlines = ws?.deadlines.orEmpty()
            .filter { d ->
                val dm = d.dueMs ?: return@filter false
                !Instant.ofEpochMilli(dm).atZone(zone).toLocalDate().isAfter(today) &&
                    ItemMomentGate.checkDeadline(d, catById[d.id], clock, nowMs, hold = holds[d.id]).allowSpeechAndContext
            }
            .take(6)
        val appts = ws?.appointments.orEmpty()
            .filter { a ->
                val am = a.atMs ?: return@filter false
                ItemMoment.effectiveDayIso(clock.localDate(am), clock.hour(am)) == effectiveToday &&
                    ItemMomentGate.check(a.title, am, clock, nowMs, isBill = a.isBill, isAppointment = true).allowSpeechAndContext
            }
            .sortedBy { it.atMs }
            .take(6)
        val openRoutines = ws?.routines.orEmpty()
            .filter { it.reported == null }
            .take(6)
        return buildString {
            if (reminders.isNotEmpty()) {
                append("Reminders:\n")
                reminders.forEach { r ->
                    val priv = LockScreenNotifications.isItemSensitive(app, r.aboutId, r.text)
                    val label = if (priv) "(a personal item)" else r.text
                    val state = if (r.status == TimedReminders.Status.PENDING) "at" else "still open from"
                    append("- ").append(label).append(" (").append(state).append(' ').append(formatClockTime(r.at)).append(")\n")
                }
            }
            if (appts.isNotEmpty()) {
                append("Appointments:\n")
                appts.forEach { a ->
                    val priv = PrivacyPolicy.isSensitive(a.visibility, a.title)
                    val label = if (priv) "(a personal appointment)" else a.title
                    val at = a.atMs?.let { formatClockTime(it) } ?: "today"
                    append("- ").append(label).append(" (").append(at).append(")\n")
                }
            }
            if (deadlines.isNotEmpty()) {
                append("Deadlines:\n")
                deadlines.forEach { d ->
                    val priv = PrivacyPolicy.isSensitive(d.visibility, d.title)
                    val label = if (priv) "(a personal deadline)" else d.title
                    val due = d.dueMs?.let { formatWhenLabel(it, nowMs) } ?: "today"
                    append("- ").append(label).append(" (").append(due).append(")\n")
                }
            }
            if (openRoutines.isNotEmpty()) {
                append("Open routines: ")
                append(openRoutines.joinToString(", ") { r ->
                    if (PrivacyPolicy.isSensitive(r.visibility, r.title)) "a personal routine" else r.title
                })
                append('\n')
            }
            if (isEmpty()) append("No other reminders or deadlines listed for today.")
        }.trim()
    }

    internal fun buildWeekSummary(context: Context): String {
        val app = context.applicationContext
        return runOnMainBlocking {
            val jarvis = AndroidPlatform.jarvis(app)
            val nowMs = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val weekEnd = today.plusDays(7)
            val pendingWeek = jarvis.agent.timedReminders.pending().count {
                val d = Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate()
                !d.isAfter(weekEnd)
            }
            val clock = jarvis.agent.clock
            val catById = runCatching { jarvis.memory.livingCatalogue().associateBy { it.id } }.getOrDefault(emptyMap())
            val ws = jarvis.memory.currentWorkingSet()
            val weekDeadlines = ws?.deadlines.orEmpty().count { d ->
                val dm = d.dueMs ?: return@count false
                !Instant.ofEpochMilli(dm).atZone(zone).toLocalDate().isAfter(weekEnd) &&
                    ItemMomentGate.checkDeadline(d, catById[d.id], clock, nowMs, hold = TurnBookBox.holds(app)[d.id]).allowSpeechAndContext
            }
            val routinesTotal = ws?.routines.orEmpty().size
            val routinesDone = ws?.routines.orEmpty().count { it.reported == "done" }
            buildString {
                append("- ").append(pendingWeek).append(" waiting reminder(s) in the next 7 days\n")
                if (ws != null) {
                    append("- ").append(weekDeadlines).append(" deadline(s) due within 7 days\n")
                    if (routinesTotal > 0) {
                        append("- Routines today: ").append(routinesDone).append(" of ").append(routinesTotal).append(" done")
                    }
                }
            }.trim()
        } ?: ""
    }

    internal fun formatWhenLabel(millis: Long, nowMs: Long = System.currentTimeMillis()): String {
        val zone = ZoneId.systemDefault()
        val d = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val time = formatClockTime(millis)
        return when (d) {
            today -> time
            today.plusDays(1) -> "tomorrow at $time"
            else -> "${SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(millis))} at $time"
        }
    }

    private val SHORT_REL_RE = Regex("""^(?:in\s+)?(\d{1,3})\s*(m|min|mins|h|hr|hrs)$""")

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
 * 145/40.139 (replacing fixed command script of 145/40.137): Microphone foreground service for the
 * locked-phone reminder coach. Waits quietly in standby with NO wake lock and NO mic open; when a
 * reminder comes due, acquires a short partial wake lock and opens a free Gemini Live conversation
 * (reusing [LiveSession], [AndroidAudio]/[MicHub]/[CallPath], and [OneJarvis]), falling back to
 * the offline Vosk short-answer turn only when there is no key, no network, free limit, or Live fails.
 */
class CoachVoiceService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val runningTurn = AtomicBoolean(false)
    private val focusToken = Any()

    @Volatile private var cancelled = false
    @Volatile private var turnThread: Thread? = null
    @Volatile private var activeLiveController: LiveCoachTurn? = null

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

    private fun stopTurn(reason: String = "stopped") {
        val live = activeLiveController
        if (live != null) {
            val cancelLive = { live.cancelFromOutside(reason) }
            if (Looper.myLooper() == Looper.getMainLooper()) cancelLive() else main.post(cancelLive)
        }
        turnThread?.interrupt()
        main.post { Chime.stop() }
        SystemVoice.stop()
    }

    internal fun runReminderTurn(
        reminderId: String,
        reminderAtMs: Long,
        text: String,
        aboutId: String?,
        sensitive: Boolean,
        attemptNumber: Int,
        isRetry: Boolean,
    ): Boolean {
        if (!runningTurn.compareAndSet(false, true)) return false
        updateNotification(
            text = if (sensitive) null else "Talking about reminder…",
            sensitiveActive = sensitive,
        )
        val wakeLock = runCatching {
            getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:coach_turn")
                ?.apply {
                    setReferenceCounted(false)
                    acquire(CoachTurn.LIVE_WAKE_LOCK_TIMEOUT_MS)
                }
        }.getOrNull()
        turnThread = Thread({
            prepareAndStartTurn(reminderId, reminderAtMs, text, aboutId, sensitive, attemptNumber, isRetry, wakeLock)
        }, "jarvis-coach-turn").apply { start() }
        return true
    }

    private fun prepareAndStartTurn(
        reminderId: String,
        reminderAtMs: Long,
        text: String,
        aboutId: String?,
        sensitive: Boolean,
        attemptNumber: Int,
        isRetry: Boolean,
        wakeLock: PowerManager.WakeLock?,
    ) {
        var heldActiveListener = false
        var handoffToLive = false
        try {
            if (cancelled) {
                finishWithoutTurn(reminderId, text, aboutId, sensitive, attemptNumber, scheduleRetry = true, wakeLock = wakeLock, heldActiveListener = false)
                return
            }
            val initialDecision = CoachVoiceRunner.evaluateGate(this, sensitive, text)
            if (!initialDecision.allowed) {
                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, initialDecision.reason, isRetry)
                releaseTurnResources(reminderId, wakeLock, heldActiveListener = false)
                return
            }
            if (CoachVoiceRunner.isAnotherTalkActive()) {
                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, "another talk is open", isRetry)
                releaseTurnResources(reminderId, wakeLock, heldActiveListener = false)
                return
            }

            heldActiveListener = acquireActiveListenerHoldOnMain()
            MicHub.waitUntilIdle(1_500L)
            if (cancelled) {
                finishWithoutTurn(reminderId, text, aboutId, sensitive, attemptNumber, scheduleRetry = true, wakeLock = wakeLock, heldActiveListener = heldActiveListener)
                return
            }

            val keyState = runCatching {
                val latch = CountDownLatch(1)
                var state = Jarvis.LiveKeyState.MISSING
                main.post {
                    state = AndroidPlatform.jarvis(this).ensureUsableLiveGeminiKey()
                    latch.countDown()
                }
                if (latch.await(1_000L, TimeUnit.MILLISECONDS)) state else Jarvis.LiveKeyState.MISSING
            }.getOrDefault(Jarvis.LiveKeyState.MISSING)
            val hasNetwork = GeminiTalkController.hasNetwork(this)

            val restingKind = if (keyState == Jarvis.LiveKeyState.ALL_RESTING) {
                LiveKeyAlerts.readRestingKind(this)
            } else {
                null
            }
            val liveSkipReason = when {
                keyState == Jarvis.LiveKeyState.MISSING -> "no API key"
                keyState == Jarvis.LiveKeyState.ALL_RESTING -> CoachTurn.offlineFallbackReason(restingKind)
                !hasNetwork -> "no network"
                else -> null
            }
            val offlineKeyPreface = when {
                keyState == Jarvis.LiveKeyState.MISSING -> CoachTurn.LIVE_OFF_NO_KEY
                keyState == Jarvis.LiveKeyState.ALL_RESTING -> CoachTurn.liveOffKeyLine(restingKind)
                else -> null
            }

            if (liveSkipReason != null) {
                JarvisLog.i(TAG, "fallback id=$reminderId reason=$liveSkipReason")
                if (keyState == Jarvis.LiveKeyState.ALL_RESTING && restingKind != null) {
                    LiveKeyAlerts.notifyExhausted(this, restingKind, speakNow = false)
                }
                executeTurn(
                    reminderId = reminderId,
                    text = text,
                    aboutId = aboutId,
                    sensitive = sensitive,
                    attemptNumber = attemptNumber,
                    isRetry = isRetry,
                    wakeLock = wakeLock,
                    preHeldActiveListener = heldActiveListener,
                    fallbackReason = liveSkipReason,
                    offlineKeyPreface = offlineKeyPreface,
                )
                return
            }

            // Build non-sensitive context now (for sensitive items we keep ZERO details out of the model until unlock_private_reminder).
            val initialReminderCtx = if (sensitive) "" else CoachVoiceRunner.buildReminderContext(this, reminderId, text, reminderAtMs, aboutId)
            val initialWeekCtx = if (sensitive) "" else CoachVoiceRunner.buildWeekSummary(this)
            val controller = LiveCoachTurn(
                reminderId = reminderId,
                reminderAtMs = reminderAtMs,
                text = text,
                aboutId = aboutId,
                sensitive = sensitive,
                attemptNumber = attemptNumber,
                isRetry = isRetry,
                wakeLock = wakeLock,
                heldActiveListener = heldActiveListener,
                initialReminderContext = initialReminderCtx,
                initialWeekContext = initialWeekCtx,
            )
            activeLiveController = controller
            turnThread = null
            handoffToLive = true
            main.post { controller.start() }
        } catch (e: Throwable) {
            if (!handoffToLive) {
                JarvisLog.w(TAG, "coach turn setup failed unexpectedly", e)
                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, "unexpected setup error", isRetry)
                releaseTurnResources(reminderId, wakeLock, heldActiveListener)
            }
        }
    }

    private fun finishWithoutTurn(
        reminderId: String,
        text: String,
        aboutId: String?,
        sensitive: Boolean,
        attemptNumber: Int,
        scheduleRetry: Boolean,
        wakeLock: PowerManager.WakeLock?,
        heldActiveListener: Boolean,
    ) {
        if (!AndroidPlatform.paymentOn(this)) {
            if (scheduleRetry && CoachTurn.nextTryAllowed(attemptNumber)) {
                CoachVoiceRunner.scheduleSingleRetry(this, reminderId)
            }
            CoachVoiceRunner.postSilentFallback(this, reminderId, text, aboutId, sensitive)
        }
        releaseTurnResources(reminderId, wakeLock, heldActiveListener)
    }

    private fun releaseTurnResources(
        reminderId: String,
        wakeLock: PowerManager.WakeLock?,
        heldActiveListener: Boolean,
    ) {
        if (heldActiveListener) {
            main.post { ActiveModeService.holdListener(false) }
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

    private inner class LiveCoachTurn(
        private val reminderId: String,
        private val reminderAtMs: Long,
        private val text: String,
        private val aboutId: String?,
        private val sensitive: Boolean,
        private val attemptNumber: Int,
        private val isRetry: Boolean,
        private val wakeLock: PowerManager.WakeLock?,
        private val heldActiveListener: Boolean,
        private val initialReminderContext: String,
        private val initialWeekContext: String,
    ) {
        private val jarvis = AndroidPlatform.jarvis(this@CoachVoiceService)
        private val userTurnBuf = StringBuilder()
        private var lastUserUtterance = ""
        private val realToolResults = mutableListOf<String>()
        private var session: LiveSession? = null
        private var writer: Chats.Writer? = null
        private var done = false
        private var everReady = false
        private var firstAudioReceived = false
        private var jarvisSpoke = false
        private var userSpoke = false
        private var micStarted = false
        private var endRequested = false
        private var privateUnlocked = !sensitive
        private var appliedClose = false
        private var userAnsweredKeepOpen = false
        private var coachTurnedOff = false
        private var keptId: String? = null
        private var turnActed = false
        private var turnHadWords = false

        /** 148/1.1 Saves what has been heard of this turn straight away; takes it out again when it was only an answer or exactly the instruction carried out. */
        private fun refreshKept() {
            val words = userTurnBuf.toString()
            if (words.isBlank()) return
            val app = this@CoachVoiceService
            if (KeptWords.isOnlyAnswer(words) || !KeptWords.hasRealWords(words) || (turnActed && KeptWords.isOnlyInstruction(words))) {
                keptId?.let { KeptWordsBox.remove(app, it) }
                return
            }
            val id = keptId ?: KeptWordsBox.newId().also { keptId = it }
            KeptWordsBox.keep(app, id, words, about = text.takeUnless { sensitive }, thing = KeptWords.thingOfReminder(reminderId, aboutId))
        }

        private fun actedOnTurn() {
            turnActed = true
            refreshKept()
        }

        private val connectTimeout = Runnable {
            if (!done && !everReady) {
                JarvisLog.i(TAG, "fallback id=$reminderId reason=live connect timeout")
                finish(reason = "connect timeout", fallbackReason = "live connect timeout", suppressDigest = true)
            }
        }
        private val firstAudioTimeout = Runnable {
            if (!done && !firstAudioReceived && !jarvisSpoke && !userSpoke && !appliedClose && !userAnsweredKeepOpen) {
                JarvisLog.i(TAG, "fallback id=$reminderId reason=live first audio timeout")
                finish(reason = "live first audio timeout", fallbackReason = "live first audio timeout", suppressDigest = true)
            }
        }
        private val maxSessionTimeout = Runnable {
            if (!done) {
                finish(reason = "max session time", fallbackReason = null, speakReceipt = true)
            }
        }
        private val silenceTimeout = Runnable {
            if (!done) {
                finish(reason = "silence", fallbackReason = null, speakReceipt = true)
            }
        }
        private val endFallback = Runnable {
            if (!done) {
                finish(reason = "goodbye timeout", fallbackReason = null)
            }
        }
        private val openMic = Runnable {
            val s = session ?: return@Runnable
            if (done || endRequested) return@Runnable
            val wait = s.playbackRemainingMs()
            if (wait > 0L) {
                armOpenMic(wait + 250L)
                return@Runnable
            }
            if (!micStarted) {
                micStarted = true
                s.startMic()
                main.postDelayed(micSilenceCheck, 500L)
                main.postDelayed(micOpenCheck, 1_500L)
            }
            ConversationFeed.setState(ConversationState.Listening)
            updateNotification(
                text = if (sensitive && !privateUnlocked) null else "Listening…",
                sensitiveActive = sensitive && !privateUnlocked,
            )
            armSilence(if (!userSpoke) CoachTurn.LIVE_OPEN_SILENCE_MS else CoachTurn.LIVE_FOLLOWUP_SILENCE_MS)
        }
        private val micSilenceCheck = Runnable {
            if (done || !micStarted || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@Runnable
            val mySessionId = MicHub.audioSessionId
            if (mySessionId <= 0) return@Runnable
            val am = getSystemService(AudioManager::class.java) ?: return@Runnable
            val silenced = am.activeRecordingConfigurations.any {
                it.clientAudioSessionId == mySessionId && it.isClientSilenced
            }
            if (silenced) {
                val reason = "live mic silenced by Android"
                JarvisLog.i(TAG, "fallback id=$reminderId reason=$reason")
                finish(reason = reason, fallbackReason = null, speakReceipt = true)
            }
        }
        private val micOpenCheck = Runnable {
            if (done || !micStarted || endRequested) return@Runnable
            if (!MicHub.recording) {
                val reason = "live mic did not open"
                JarvisLog.i(TAG, "fallback id=$reminderId reason=$reason")
                finish(reason = reason, fallbackReason = null, speakReceipt = true)
            }
        }

        private val coachTools = object : VoiceTools {
            override val declarations: JsonArray = buildCoachDeclarations(sensitive)

            override fun call(name: String, args: JsonObject, talk: Talk?, reply: (JsonObject) -> Unit) {
                if (done) {
                    reply(toolError("This reminder call has already ended."))
                    return
                }
                if (name == "unlock_private_reminder") {
                    if (!sensitive) {
                        reply(toolResult("Not needed; details are already available."))
                        return
                    }
                    if (!userSpoke || !CoachTurn.isClearYes(lastUserUtterance)) {
                        JarvisLog.i(TAG, "tool id=$reminderId name=unlock_private_reminder result=refused_no_yes")
                        reply(toolError("Do not unlock yet: the user has not clearly said yes to hearing this personal reminder."))
                        return
                    }
                    privateUnlocked = true
                    val reminderCtx = CoachVoiceRunner.buildReminderContext(this@CoachVoiceService, reminderId, text, reminderAtMs, aboutId)
                    val weekCtx = CoachVoiceRunner.buildWeekSummary(this@CoachVoiceService)
                    val payload = buildString {
                        append(reminderCtx)
                        if (weekCtx.isNotBlank()) append("\n\nWEEK SNAPSHOT:\n").append(weekCtx)
                    }
                    JarvisLog.i(TAG, "tool id=$reminderId name=unlock_private_reminder result=unlocked")
                    reply(toolResult(payload))
                    return
                }

                if (sensitive && !privateUnlocked && name != "undo_last_change") {
                    JarvisLog.i(TAG, "tool id=$reminderId name=$name result=blocked_privacy")
                    reply(toolError("First ask: \"${CoachTurn.PRIVACY_QUESTION}\" and call unlock_private_reminder only after a clear yes."))
                    return
                }

                /** 148/3.1 The phone's own rules read the person's words. False when they changed and asked nothing. */
                fun settle(only: Set<Turn.Kind>? = null): Boolean {
                    // 148/5.1 the answer to a repeating thing's question that was just asked
                    val asked = TurnBookBox.askedAloud(this@CoachVoiceService).takeIf { only == null }
                    val turn = asked?.let {
                        TurnBookBox.say(this@CoachVoiceService, lastUserUtterance, it, setOf(Turn.Kind.RHYTHM))
                    } ?: TurnBookBox.say(
                        this@CoachVoiceService, lastUserUtterance, KeptWords.thingOfReminder(reminderId, aboutId), only,
                        reminderId = reminderId,
                    ) ?: return false
                    // anything less than arranged leaves the retry as it was
                    if (arranged(turn)) {
                        appliedClose = true
                        userAnsweredKeepOpen = false
                        actedOnTurn()
                        realToolResults += turn.reply.trimEnd('.')
                    }
                    JarvisLog.i(TAG, "tool id=$reminderId name=settle_words kind=${turn.kind.name.lowercase()}")
                    reply(toolResult("Say exactly this and claim nothing more: ${turn.reply}"))
                    return true
                }

                when (name) {
                    "settle_words" -> {
                        if (!settle()) {
                            JarvisLog.i(TAG, "tool id=$reminderId name=settle_words kind=none")
                            reply(toolError("Nothing was changed. The words are saved. Do not say anything was done."))
                        }
                    }
                    "mark_done" -> {
                        val out = CoachVoiceRunner.applyDone(this@CoachVoiceService, reminderId)
                        if (out.applied) {
                            appliedClose = true
                            userAnsweredKeepOpen = false
                            realToolResults += "marked it done"
                            actedOnTurn()
                        }
                        JarvisLog.i(TAG, "tool id=$reminderId name=mark_done applied=${out.applied}")
                        reply(if (out.applied) toolResult(out.reply) else toolError(out.reply))
                    }
                    "mark_partly_done" -> {
                        val note = args.strArg("note")
                        val out = CoachVoiceRunner.applyPartlyDone(this@CoachVoiceService, reminderId, note)
                        if (out.applied) {
                            userAnsweredKeepOpen = true
                            realToolResults += "noted it as partly done and kept it open"
                        }
                        JarvisLog.i(TAG, "tool id=$reminderId name=mark_partly_done applied=${out.applied}")
                        reply(if (out.applied) toolResult(out.reply) else toolError(out.reply))
                    }
                    "move_reminder" -> {
                        val whenText = args.strArg("when")
                        val out = CoachVoiceRunner.applyMove(this@CoachVoiceService, reminderId, whenText)
                        if (out.applied) {
                            appliedClose = true
                            userAnsweredKeepOpen = false
                            actedOnTurn()
                            realToolResults += out.reply.trimEnd('.')
                                .replaceFirstChar { if (it.isUpperCase()) it.lowercase() else it.toString() }
                        }
                        JarvisLog.i(TAG, "tool id=$reminderId name=move_reminder applied=${out.applied}")
                        reply(if (out.applied) toolResult(out.reply) else toolError(out.reply))
                    }
                    "skip_today" -> {
                        // "not today, this week" is not "tomorrow"
                        if (settle(only = setOf(Turn.Kind.WEEK))) return
                        val out = CoachVoiceRunner.applyTomorrow(this@CoachVoiceService, reminderId)
                        if (out.applied) {
                            appliedClose = true
                            userAnsweredKeepOpen = false
                            actedOnTurn()
                            realToolResults += out.reply.trimEnd('.')
                                .replaceFirstChar { if (it.isUpperCase()) it.lowercase() else it.toString() }
                        }
                        JarvisLog.i(TAG, "tool id=$reminderId name=skip_today applied=${out.applied}")
                        reply(if (out.applied) toolResult(out.reply) else toolError(out.reply))
                    }
                    "drop_for_good" -> {
                        val confirmed = args.strArg("confirmed").equals("true", ignoreCase = true)
                        if (!confirmed) {
                            JarvisLog.i(TAG, "tool id=$reminderId name=drop_for_good applied=false result=needs_confirm")
                            reply(toolError("Confirm with the user first (\"Just today, or drop it for good?\"), then call drop_for_good with confirmed=\"true\"."))
                        } else if (lockedForDelete()) {
                            reply(toolError(DELETE_NEEDS_UNLOCK))
                        } else {
                            val out = CoachVoiceRunner.applyDone(this@CoachVoiceService, reminderId, actionName = "drop_for_good")
                            if (out.applied) {
                                appliedClose = true
                                userAnsweredKeepOpen = false
                                actedOnTurn()
                                realToolResults += if ("queued" in out.reply.lowercase()) {
                                    "stopped the reminder and queued a request to drop it"
                                } else {
                                    "dropped it for good"
                                }
                            }
                            JarvisLog.i(TAG, "tool id=$reminderId name=drop_for_good applied=${out.applied}")
                            reply(if (out.applied) toolResult(out.reply) else toolError(out.reply))
                        }
                    }
                    "add_note" -> {
                        val note = args.strArg("note")
                        val out = CoachVoiceRunner.applyAddNote(this@CoachVoiceService, reminderId, note)
                        if (out.applied) {
                            userAnsweredKeepOpen = true
                            realToolResults += "saved a note"
                        }
                        JarvisLog.i(TAG, "tool id=$reminderId name=add_note applied=${out.applied}")
                        reply(if (out.applied) toolResult(out.reply) else toolError(out.reply))
                    }
                    "list_today" -> {
                        val today = CoachVoiceRunner.buildTodaySummary(this@CoachVoiceService, excludeReminderId = reminderId)
                        JarvisLog.i(TAG, "tool id=$reminderId name=list_today result=ok")
                        reply(toolResult(today))
                    }
                    "undo_last_change" -> {
                        val out = CoachVoiceRunner.applyUndo(this@CoachVoiceService)
                        if (out.applied) {
                            appliedClose = false
                            userAnsweredKeepOpen = true
                            realToolResults += "undid the last change"
                        }
                        JarvisLog.i(TAG, "tool id=$reminderId name=undo_last_change applied=${out.applied}")
                        reply(if (out.applied) toolResult(out.reply) else toolError(out.reply))
                    }
                    else -> {
                        JarvisLog.i(TAG, "tool id=$reminderId name=$name result=unavailable")
                        reply(toolError("That action is not available in a reminder call."))
                    }
                }
            }
        }

        private val listener = object : LiveSession.Listener {
            override fun onReady() {
                if (done) return
                everReady = true
                main.removeCallbacks(connectTimeout)
                if (!firstAudioReceived) {
                    main.removeCallbacks(firstAudioTimeout)
                    main.postDelayed(firstAudioTimeout, CoachTurn.LIVE_FIRST_AUDIO_TIMEOUT_MS)
                }
                JarvisLog.i(TAG, "live opened id=$reminderId sensitive=$sensitive")
                updateNotification(
                    text = if (sensitive && !privateUnlocked) null else "Talking about reminder…",
                    sensitiveActive = sensitive && !privateUnlocked,
                )
            }

            override fun onUserText(delta: String) {
                if (done) return
                SongPlaybackService.pause(this@CoachVoiceService)
                userTurnBuf.append(delta)
                val soFar = userTurnBuf.toString()
                if (HeavyMomentStore.shouldIntercept(soFar)) {
                    writer?.dropCurrentUserTurn()
                    // 148/1.1 words for help are not a list item, even the part already heard
                    keptId?.let { KeptWordsBox.remove(this@CoachVoiceService, it) }
                    keptId = null
                    userTurnBuf.setLength(0)
                    session?.closeForHeavyMoment()
                    HeavyMomentStore.triggerIfHeavy(
                        context = this@CoachVoiceService,
                        rawWords = soFar,
                        fromVoice = true,
                        putInDraft = true,
                        launchActivity = true,
                    )
                    finish(reason = "heavy moment", fallbackReason = null, suppressDigest = true, skipRetry = true)
                    return
                }
                userSpoke = true
                lastUserUtterance = soFar
                turnHadWords = true
                refreshKept()
                writer?.userDelta(delta)
                ConversationFeed.delta(SpeakerWho.YOU, delta, state = ConversationState.Listening)
                armSilence(CoachTurn.LIVE_FOLLOWUP_SILENCE_MS)
            }

            override fun onJarvisText(delta: String) {
                if (done) return
                SongPlaybackService.pause(this@CoachVoiceService)
                firstAudioReceived = true
                jarvisSpoke = true
                main.removeCallbacks(firstAudioTimeout)
                writer?.jarvisDelta(delta)
                ConversationFeed.delta(SpeakerWho.JARVIS, delta, state = ConversationState.Speaking)
                main.removeCallbacks(silenceTimeout)
                updateNotification(
                    text = if (sensitive && !privateUnlocked) null else "Speaking…",
                    sensitiveActive = sensitive && !privateUnlocked,
                )
            }

            override fun onTurnComplete() {
                if (done) return
                if (userTurnBuf.isNotBlank()) {
                    lastUserUtterance = userTurnBuf.toString()
                    keptId = null
                }
                // the action and its words may land on either side of this call, so clear only once both have been seen
                if (turnHadWords) {
                    turnActed = false
                    turnHadWords = false
                }
                userTurnBuf.setLength(0)
                writer?.closeTurn()
                ConversationFeed.finishTurn(
                    cutOff = false,
                    nextState = if (micStarted) ConversationState.Listening else ConversationState.Speaking,
                )
                val wait = session?.playbackRemainingMs() ?: 0L
                if (endRequested) {
                    main.removeCallbacks(silenceTimeout)
                    main.removeCallbacks(openMic)
                    main.removeCallbacks(endFallback)
                    main.postDelayed(endFallback, wait + 300L)
                    return
                }
                armOpenMic(wait + 300L)
            }

            override fun onInterrupted() {
                if (done) return
                writer?.closeTurn()
                ConversationFeed.finishTurn(cutOff = true, nextState = ConversationState.Listening)
            }

            override fun onEndRequested() {
                if (done) return
                endRequested = true
                main.removeCallbacks(silenceTimeout)
                main.removeCallbacks(openMic)
                main.removeCallbacks(endFallback)
                main.postDelayed(endFallback, CoachTurn.LIVE_END_FALLBACK_MS)
            }

            override fun onClosed(reason: String?) {
                if (done) return
                val activeSession = session
                val errKind = activeSession?.lastErrorKind
                val errReason = CoachTurn.offlineFallbackReason(errKind)
                val exhausted = activeSession?.allKeysExhausted == true
                val keyLine = CoachTurn.liveOffKeyLine(errKind)
                if (exhausted || errKind == KeyErrorKind.KEY || errKind == KeyErrorKind.CREDITS_DEPLETED) {
                    LiveKeyAlerts.notifyExhausted(
                        this@CoachVoiceService,
                        errKind ?: KeyErrorKind.CREDITS_DEPLETED,
                        speakNow = false,
                    )
                }
                when {
                    !everReady || exhausted -> {
                        JarvisLog.i(TAG, "fallback id=$reminderId reason=$errReason")
                        finish(
                            reason = errReason,
                            fallbackReason = errReason,
                            suppressDigest = true,
                            speakAllowanceOnce = exhausted,
                            offlineKeyPreface = keyLine,
                        )
                    }
                    !jarvisSpoke && !userSpoke && !appliedClose && !userAnsweredKeepOpen -> {
                        val why = if (errKind != null) errReason else "live closed before speaking"
                        JarvisLog.i(TAG, "fallback id=$reminderId reason=$why")
                        finish(
                            reason = why,
                            fallbackReason = why,
                            suppressDigest = true,
                            offlineKeyPreface = keyLine,
                        )
                    }
                    else -> {
                        val closeWhy = if (errKind != null) errReason else (reason ?: "closed by Gemini")
                        finish(reason = closeWhy, fallbackReason = null, speakReceipt = !(endRequested && jarvisSpoke && errKind == null))
                    }
                }
            }
        }

        fun start() {
            if (done) return
            if (cancelled || !CoachVoiceRunner.evaluateGate(this@CoachVoiceService, sensitive, text).allowed || CoachVoiceRunner.isOtherTalkActive(ignoreSelfLive = true)) {
                finish(reason = "gate closed before live connect", fallbackReason = null, suppressDigest = true)
                return
            }
            val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            val nowLabel = PhoneClock.nowForPrompt()
            val prompt = CoachTurn.liveSystemPrompt(
                nowLabel = nowLabel,
                languages = jarvis.languages.codes.value,
                sensitive = sensitive,
                reminderContext = initialReminderContext,
                weekContext = initialWeekContext,
            )
            val s = jarvis.createSession(
                systemPrompt = prompt,
                listener = listener,
                speakOnly = false,
                interruptible = true,
                toolsOverride = coachTools,
                followMemory = false,
            )
            s.onAudioArrived = {
                main.post {
                    if (!done) {
                        firstAudioReceived = true
                        main.removeCallbacks(firstAudioTimeout)
                    }
                }
            }
            session = s
            s.talk.where = "${if (locked) "lock screen" else "unlocked"}, reminder coach"
            writer = jarvis.chats.writerFor(s.talk)
            OneJarvis.coach = s
            isLiveSessionActive = true
            ConversationFeed.startTalk(ConversationState.Speaking)
            main.postDelayed(connectTimeout, CoachTurn.LIVE_CONNECT_TIMEOUT_MS)
            main.postDelayed(maxSessionTimeout, CoachTurn.LIVE_MAX_SESSION_MS)
            s.connect()
            s.sendText(CoachTurn.liveOpeningCue(sensitive))
        }

        fun cancelFromOutside(reason: String, skipRetry: Boolean = false) {
            if (done) return
            finish(reason = reason, fallbackReason = null, skipRetry = skipRetry)
        }

        private fun armOpenMic(delayMs: Long) {
            main.removeCallbacks(openMic)
            main.postDelayed(openMic, delayMs)
        }

        private fun armSilence(delayMs: Long) {
            main.removeCallbacks(silenceTimeout)
            main.postDelayed(silenceTimeout, delayMs)
        }

        private fun finish(
            reason: String,
            fallbackReason: String?,
            suppressDigest: Boolean = false,
            skipRetry: Boolean = false,
            speakReceipt: Boolean = false,
            speakAllowanceOnce: Boolean = false,
            offlineKeyPreface: String? = null,
        ) {
            if (done) return
            done = true
            main.removeCallbacks(connectTimeout)
            main.removeCallbacks(firstAudioTimeout)
            main.removeCallbacks(maxSessionTimeout)
            main.removeCallbacks(silenceTimeout)
            main.removeCallbacks(endFallback)
            main.removeCallbacks(openMic)
            main.removeCallbacks(micSilenceCheck)
            main.removeCallbacks(micOpenCheck)

            val s = session
            session = null
            if (OneJarvis.coach === s) OneJarvis.coach = null
            isLiveSessionActive = false
            if (activeLiveController === this) activeLiveController = null

            if (suppressDigest) {
                writer = null
            } else {
                writer?.closeTurn()
                writer = null
            }
            s?.close()
            ConversationFeed.endTalk()
            JarvisLog.i(TAG, "ended id=$reminderId mode=live reason=$reason acted=$appliedClose keepOpen=$userAnsweredKeepOpen spoke=$jarvisSpoke userSpoke=$userSpoke")

            val shouldSpeakAllowance = speakAllowanceOnce && !cancelled && !AndroidPlatform.paymentOn(this@CoachVoiceService)
            val silentExit = reason in setOf("heavy moment", "cancelled", "payment mode", "the chat screen took over", "stopped", "gate closed before live connect")
            val shouldSpeakReceipt = speakReceipt && !silentExit && !cancelled && !AndroidPlatform.paymentOn(this@CoachVoiceService)
            val receiptLine = if (shouldSpeakReceipt) {
                if ("mic silenced" in reason || "mic did not open" in reason) {
                    if (realToolResults.isEmpty()) CoachTurn.MIC_BLOCKED_SPEECH
                    else CoachTurn.closingReceipt(reason, realToolResults.toList(), appliedClose, userAnsweredKeepOpen)
                } else {
                    CoachTurn.closingReceipt(reason, realToolResults.toList(), appliedClose, userAnsweredKeepOpen)
                }
            } else null

            if (fallbackReason != null && !cancelled && !AndroidPlatform.paymentOn(this@CoachVoiceService)) {
                turnThread = Thread({
                    if (shouldSpeakAllowance && offlineKeyPreface == null) {
                        speakNoticeBlocking(reminderId, sensitive, text, CoachTurn.ALLOWANCE_OUT_SPEECH, "allowance", markAllowanceSpoken = true)
                    }
                    executeTurn(
                        reminderId = reminderId,
                        text = text,
                        aboutId = aboutId,
                        sensitive = sensitive,
                        attemptNumber = attemptNumber,
                        isRetry = isRetry,
                        wakeLock = wakeLock,
                        preHeldActiveListener = heldActiveListener,
                        fallbackReason = fallbackReason,
                        offlineKeyPreface = offlineKeyPreface,
                    )
                }, "jarvis-coach-offline").apply { start() }
                return
            }

            if (!appliedClose && !AndroidPlatform.paymentOn(this@CoachVoiceService)) {
                val declined = s?.declinedNow == true || (!privateUnlocked && userSpoke) || (endRequested && userSpoke && !appliedClose)
                val shouldRetry = !skipRetry && !userAnsweredKeepOpen && !coachTurnedOff && !declined && CoachTurn.nextTryAllowed(attemptNumber)
                if (shouldRetry) {
                    CoachVoiceRunner.scheduleSingleRetry(this@CoachVoiceService, reminderId)
                }
                CoachVoiceRunner.postSilentFallback(this@CoachVoiceService, reminderId, text, aboutId, sensitive)
            }

            if (receiptLine != null || shouldSpeakAllowance) {
                val line = if (shouldSpeakAllowance) CoachTurn.ALLOWANCE_OUT_SPEECH else receiptLine!!
                val kind = if (shouldSpeakAllowance) "allowance" else "receipt"
                turnThread = Thread({
                    try {
                        speakNoticeBlocking(reminderId, sensitive, text, line, kind, markAllowanceSpoken = shouldSpeakAllowance)
                    } finally {
                        releaseTurnResources(reminderId, wakeLock, heldActiveListener)
                    }
                }, "jarvis-coach-receipt").apply { start() }
                return
            }
            releaseTurnResources(reminderId, wakeLock, heldActiveListener)
        }
    }

    private fun executeTurn(
        reminderId: String,
        text: String,
        aboutId: String?,
        sensitive: Boolean,
        attemptNumber: Int,
        isRetry: Boolean,
        wakeLock: PowerManager.WakeLock?,
        preHeldActiveListener: Boolean = false,
        fallbackReason: String = "offline",
        offlineKeyPreface: String? = null,
    ) {
        var heldActiveListener = preHeldActiveListener
        var focusAcquired = false
        var model: Model? = null
        var spokeAny = false
        var notifiedFallback = false
        var leaveOpenSilent = false
        var privacyDeclined = false
        var scheduleRetry = false
        var appliedAction = false
        var coachTurnedOff = false
        var endReason = "completed"
        var keyPrefacePending = offlineKeyPreface
        var prefaceSpoken = false
        val ears = TurnEars(about = text.takeUnless { sensitive }, thing = KeptWords.thingOfReminder(reminderId, aboutId))

        try {
            if (cancelled) {
                endReason = "cancelled"
                leaveOpenSilent = true
                scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                return
            }

            val initialDecision = CoachVoiceRunner.evaluateGate(this, sensitive, text)
            if (!initialDecision.allowed) {
                endReason = initialDecision.reason
                notifiedFallback = true
                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, initialDecision.reason, isRetry)
                return
            }

            if (CoachVoiceRunner.isAnotherTalkActive()) {
                endReason = "another talk is open"
                notifiedFallback = true
                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, "another talk is open", isRetry)
                return
            }

            if (!heldActiveListener) {
                heldActiveListener = acquireActiveListenerHoldOnMain()
            }
            // Always wait for MicHub and CallPath after any live close (AndroidAudio releases asynchronously).
            val micIdle = MicHub.waitUntilIdle(1_500L)
            val callPathIdle = waitForCallPathIdle(1_000L)
            JarvisLog.i(
                TAG,
                "mic_ready id=$reminderId held_listener=$heldActiveListener wake_held=${ActiveModeService.wakeHeld} wake_alive=${ActiveModeService.wakeAlive} mic_hub_idle=$micIdle call_path_idle=$callPathIdle",
            )
            if (cancelled) {
                endReason = "cancelled"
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
                endReason = "$fallbackReason; speech model failed to load"
                notifiedFallback = true
                // 148/1.1 say it out loud: a silent notification would look as if nothing was asked
                val named = if (sensitive) CoachTurn.PRIVACY_LOCK_TITLE else text.trim().trimEnd('.', '?', '!')
                speakLine("$named. ${KeptWords.CANNOT_HEAR_LINE}", "coachm") {
                    !cancelled && !CoachVoiceRunner.isAnotherTalkActive() && CoachVoiceRunner.evaluateGate(this, sensitive, text).allowed
                }
                CoachVoiceRunner.fallbackToNotification(this, reminderId, text, aboutId, sensitive, endReason, isRetry)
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
                val privacyRecognizer = runCatching {
                    Recognizer(model, MicHub.RATE.toFloat(), CoachTurn.PRIVACY_GRAMMAR_JSON)
                }.getOrNull()
                try {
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
                        val q = if (attempt == 1 && keyPrefacePending != null) {
                            val lead = "$keyPrefacePending ${CoachTurn.OFFLINE_PREFACE} "
                            keyPrefacePending = null
                            prefaceSpoken = true
                            "$lead${CoachTurn.privacyQuestion(attempt)}"
                        } else {
                            CoachTurn.privacyQuestion(attempt)
                        }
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

                        if (!heldActiveListener && !ActiveModeService.wakeHeld && !CoachVoiceRunner.isAnotherTalkActive()) {
                            heldActiveListener = acquireActiveListenerHoldOnMain()
                        }
                        val raw = listenWithGrammar(
                            am = am,
                            model = model,
                            grammarJson = CoachTurn.PRIVACY_GRAMMAR_JSON,
                            windowMs = CoachTurn.LISTEN_WINDOW_MS,
                            shouldContinue = liveGate,
                            isMatch = { CoachTurn.parsePrivacyAnswer(it) != null },
                            reminderId = reminderId,
                            kind = "privacy",
                            preBuiltRecognizer = privacyRecognizer,
                            ears = ears,
                        )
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
                                    JarvisLog.i(TAG, "heard id=$reminderId kind=privacy value=${ans.name.lowercase()} peak=${raw.peakRms}")
                                } else {
                                    JarvisLog.i(TAG, "heard id=$reminderId kind=privacy unmatched=true had_speech=${raw.hadVoice || !raw.text.isNullOrBlank()} peak=${raw.peakRms}")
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
                } finally {
                    runCatching { privacyRecognizer?.close() }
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
            // Pre-build Vosk recognizer before speaking (matching LockedVoiceTrial) so the mic opens immediately after TTS settles.
            val mainRecognizer = runCatching {
                Recognizer(model, MicHub.RATE.toFloat(), CoachTurn.MAIN_GRAMMAR_JSON)
            }.getOrNull()
            try {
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
                    val q = if (attempt == 1 && repeats == 0) {
                        if (keyPrefacePending != null) {
                            val lead = "$keyPrefacePending ${CoachTurn.OFFLINE_PREFACE} "
                            keyPrefacePending = null
                            prefaceSpoken = true
                            "$lead${CoachTurn.reminderQuestion(text, 1, includePreface = false)}"
                        } else {
                            val includePref = !prefaceSpoken
                            prefaceSpoken = true
                            CoachTurn.reminderQuestion(text, 1, includePreface = includePref)
                        }
                    } else {
                        CoachTurn.reminderQuestion(text, if (repeats > 0) 1 else attempt, includePreface = false)
                    }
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

                    if (!heldActiveListener && !ActiveModeService.wakeHeld && !CoachVoiceRunner.isAnotherTalkActive()) {
                        heldActiveListener = acquireActiveListenerHoldOnMain()
                    }
                    val raw = listenWithGrammar(
                        am = am,
                        model = model,
                        grammarJson = CoachTurn.MAIN_GRAMMAR_JSON,
                        windowMs = CoachTurn.LISTEN_WINDOW_MS,
                        shouldContinue = liveGate,
                        isMatch = { CoachTurn.parseMainAnswer(it) != null },
                        reminderId = reminderId,
                        kind = "main",
                        preBuiltRecognizer = mainRecognizer,
                        ears = ears,
                        settle = true,
                    )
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
                            val said = ears.settled
                            if (said != null) {
                                ears.settled = null
                                val stands = followBookTurn(am, model, said, reminderId, liveGate, ears)
                                leaveOpenSilent = true
                                // only what was really arranged cancels the retry; nothing is recorded as skipped
                                appliedAction = arranged(stands)
                                if (!appliedAction) scheduleRetry = CoachTurn.nextTryAllowed(attemptNumber)
                                return
                            }
                            val ans = CoachTurn.parseMainAnswer(raw.text)
                            if (ans != null) {
                                JarvisLog.i(TAG, "heard id=$reminderId kind=main value=${ans.name.lowercase()} peak=${raw.peakRms}")
                            } else {
                                JarvisLog.i(TAG, "heard id=$reminderId kind=main unmatched=true had_speech=${raw.hadVoice || !raw.text.isNullOrBlank()} peak=${raw.peakRms}")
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
            } finally {
                runCatching { mainRecognizer?.close() }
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
                    applyResult = handleDropFollowUp(am, model, reminderId, liveGate, ears)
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
                    reminderId = reminderId,
                    kind = "undo",
                    ears = ears,
                )
                if (undoRaw is RawListen.Heard) {
                    val undoAns = CoachTurn.parseUndoAnswer(undoRaw.text)
                    if (undoAns != null) {
                        JarvisLog.i(TAG, "heard id=$reminderId kind=undo value=${undoAns.name.lowercase()} peak=${undoRaw.peakRms}")
                    } else {
                        JarvisLog.i(TAG, "heard id=$reminderId kind=undo unmatched=true had_speech=${undoRaw.hadVoice || !undoRaw.text.isNullOrBlank()} peak=${undoRaw.peakRms}")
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
            JarvisLog.i(TAG, "ended id=$reminderId mode=offline reason=$endReason acted=$appliedAction fallback=$fallbackReason")
            runCatching { model?.close() }
            if (focusAcquired) AudioFocus.release(this, focusToken)
            if (heldActiveListener) {
                main.post { ActiveModeService.holdListener(false) }
            }
            // Guarantee every unanswered exit posts a quiet open notice and keeps the item (never silent in Payment mode).
            if (!appliedAction && !notifiedFallback && !AndroidPlatform.paymentOn(this)) {
                if (scheduleRetry && !coachTurnedOff && !privacyDeclined && !ears.helpOpened) {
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

    /** 148/3.1 Deleting waits for an unlocked phone: anyone in the room can answer a locked one. */
    private fun lockedForDelete(): Boolean =
        ChangeRule.gate(ChangeRule.Change.DELETE) == ChangeRule.Gate.UNLOCK &&
            getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == true

    private fun handleDropFollowUp(
        am: AudioManager?,
        model: Model,
        reminderId: String,
        liveGate: () -> Boolean,
        ears: TurnEars,
    ): CoachVoiceRunner.ApplyOutcome? {
        val dropRecognizer = runCatching {
            Recognizer(model, MicHub.RATE.toFloat(), CoachTurn.DROP_GRAMMAR_JSON)
        }.getOrNull()
        try {
            for (attempt in 1..CoachTurn.MAX_ATTEMPTS) {
                if (!liveGate()) return null
                val ok = speakLine(CoachTurn.dropQuestion(attempt), "coachd", liveGate)
                if (!ok) return null
                JarvisLog.i(TAG, "spoke id=$reminderId kind=drop attempt=$attempt")

                val raw = listenWithGrammar(
                    am = am,
                    model = model,
                    grammarJson = CoachTurn.DROP_GRAMMAR_JSON,
                    windowMs = CoachTurn.LISTEN_WINDOW_MS,
                    shouldContinue = liveGate,
                    isMatch = { CoachTurn.parseDropAnswer(it) != null },
                    reminderId = reminderId,
                    kind = "drop",
                    preBuiltRecognizer = dropRecognizer,
                    ears = ears,
                )
                when (raw) {
                    is RawListen.Refused, is RawListen.Cancelled, is RawListen.Held -> return null
                    is RawListen.Heard -> {
                        val ans = CoachTurn.parseDropAnswer(raw.text)
                        if (ans != null) {
                            JarvisLog.i(TAG, "heard id=$reminderId kind=drop value=${ans.name.lowercase()} peak=${raw.peakRms}")
                        } else {
                            JarvisLog.i(TAG, "heard id=$reminderId kind=drop unmatched=true had_speech=${raw.hadVoice || !raw.text.isNullOrBlank()} peak=${raw.peakRms}")
                        }
                        when (ans) {
                            CoachTurn.DropAnswer.JUST_TODAY ->
                                return CoachVoiceRunner.applyTomorrow(this, reminderId)
                            CoachTurn.DropAnswer.FOR_GOOD ->
                                return if (lockedForDelete()) {
                                    CoachVoiceRunner.ApplyOutcome(false, DELETE_NEEDS_UNLOCK)
                                } else {
                                    CoachVoiceRunner.applyDone(this, reminderId, actionName = "drop_for_good")
                                }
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
        } finally {
            runCatching { dropRecognizer?.close() }
        }
    }

    private fun speakNoticeBlocking(
        reminderId: String,
        sensitive: Boolean,
        reminderText: String,
        line: String,
        kind: String,
        markAllowanceSpoken: Boolean = false,
    ) {
        if (cancelled || AndroidPlatform.paymentOn(this)) return
        if (CoachVoiceRunner.isOtherTalkActive(ignoreSelfLive = true)) return
        if (!CoachVoiceRunner.evaluateGate(this, sensitive, reminderText).allowed) return
        if (markAllowanceSpoken && !LiveKeyAlerts.claimSpeak(this)) return
        val ok = speakLine(line, "coachx") {
            !cancelled && !AndroidPlatform.paymentOn(this) && !CoachVoiceRunner.isOtherTalkActive(ignoreSelfLive = true)
        }
        if (ok) JarvisLog.i(TAG, "spoke id=$reminderId kind=$kind")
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
        data class Heard(val text: String?, val hadVoice: Boolean = false, val peakRms: Int = 0) : RawListen
        data class Refused(val reason: String) : RawListen
        data object Held : RawListen
        data object Cancelled : RawListen
    }

    private fun waitForCallPathIdle(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (CallPath.active && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(25L)
            } catch (_: InterruptedException) {
                return false
            }
        }
        return !CallPath.active
    }

    private val DELETE_NEEDS_UNLOCK = "That waits until you unlock. Nothing is deleted."

    /** 148/1.1 What one offline turn keeps between its listens: the reminder's name for "To sort", and whether help was opened. */
    private class TurnEars(val about: String?, var thing: String) {
        /** 148/5.1 When set, the only kinds a sentence may settle. */
        var only: Set<Turn.Kind>? = null

        var helpOpened = false
        var recorded = false

        /** 148/3.1 What the last listening window settled, waiting to be said. */
        var settled: Turn? = null
    }

    /**
     * 148/1.1 The audio of one listening window, read a second time without the word list as it comes in, so speech the list
     * does not know can still be checked and kept.
     */
    private class Audio(private val free: Recognizer?) {
        val pcm = ByteArrayOutputStream()
        var strongChunks = 0
        var lastSpeechMs = 0L
        var partial = ""
            private set
        private val words = StringBuilder()

        fun feed(chunk: ByteArray, size: Int, nowMs: Long) {
            val reader = free ?: return
            runCatching {
                if (reader.acceptWaveForm(chunk, size)) {
                    val done = clean(JSONObject(reader.result).optString("text"))
                    if (done.isNotEmpty()) {
                        words.append(done).append(' ')
                        lastSpeechMs = nowMs
                    }
                    partial = ""
                } else {
                    val next = clean(JSONObject(reader.partialResult).optString("partial"))
                    if (next.isNotEmpty() && next != partial) lastSpeechMs = nowMs
                    partial = next
                }
            }
        }

        /** Everything heard; call once, after the last chunk. */
        fun heard(): String {
            val tail = runCatching { clean(JSONObject(free?.finalResult ?: return@runCatching "").optString("text")) }.getOrDefault("")
            return (words.toString() + tail).trim()
        }

        private fun clean(text: String): String = text.replace("[unk]", " ").replace(Regex("\\s+"), " ").trim()
    }

    /**
     * One listening window on the fixed word list and, alongside it, an unrestricted recogniser: danger words open help before
     * any reply, and anything more than an answer is kept in "To sort" (text, with at most one recording per turn).
     */
    private fun listenWithGrammar(
        am: AudioManager?,
        model: Model,
        grammarJson: String,
        windowMs: Long,
        shouldContinue: () -> Boolean,
        isMatch: (String?) -> Boolean,
        ears: TurnEars,
        reminderId: String = "?",
        kind: String = "listen",
        preBuiltRecognizer: Recognizer? = null,
        /** 148/3.1 Whether a sentence heard here may be settled in the book of turns. */
        settle: Boolean = false,
    ): RawListen {
        val free = runCatching { Recognizer(model, MicHub.RATE.toFloat()) }.getOrNull()
        try {
            val audio = Audio(free)
            val raw = listenOnce(am, model, grammarJson, windowMs, shouldContinue, isMatch, audio, reminderId, kind, preBuiltRecognizer)
            val words = audio.heard()
            if (DistressCheck.isHeavy(words) && HeavyMomentStore.triggerIfHeavy(
                    context = this,
                    rawWords = words,
                    fromVoice = true,
                    putInDraft = true,
                    launchActivity = true,
                )
            ) {
                ears.helpOpened = true
                return RawListen.Cancelled
            }
            // a listen that was held, cancelled or refused still keeps a real sentence, without saying so
            val heard = raw as? RawListen.Heard
            val command = heard?.text?.takeIf(isMatch)
            // words are saved before anything is settled
            val keptLine = keepSaid(words, command, audio, ears, reminderId, kind, announce = heard != null)
            // a command is only overruled by a longer sentence that puts the thing off
            if (settle && heard != null && (command == null || KeptWords.count(words) > KeptWords.count(command))) {
                val plans = setOf(
                    Turn.Kind.WEEK, Turn.Kind.DAY, Turn.Kind.BED, Turn.Kind.BACK,
                    Turn.Kind.RHYTHM, Turn.Kind.WENT, Turn.Kind.SKIPPED,
                ) +
                    listOfNotNull(Turn.Kind.MOVE.takeIf { TurnBook.hasClockTime(words) })
                ears.settled = TurnBookBox.say(
                    this, words, ears.thing,
                    only = ears.only ?: plans.takeIf { command != null },
                    reminderId = reminderId,
                )
            }
            if (ears.settled == null) keptLine?.let { speakLine(it, "coachk", shouldContinue) }
            return raw
        } finally {
            runCatching { free?.close() }
        }
    }

    /** Keeps what was said beyond [command] (the word-list match, or null). Returns the line to say about it; noise alone is neither kept nor announced. */
    private fun keepSaid(
        words: String,
        command: String?,
        audio: Audio,
        ears: TurnEars,
        reminderId: String,
        kind: String,
        announce: Boolean,
    ): String? {
        val real = KeptWords.hasRealWords(words)
        // no longer than the command itself: the command, perhaps misread
        val onlyCommand = command != null && KeptWords.count(words) <= KeptWords.count(command)
        val sentence = real && !KeptWords.isOnlyAnswer(words) && !onlyCommand
        val strongVoiceOnly = announce && !real && command == null && audio.strongChunks >= MIN_STRONG_CHUNKS && !ears.recorded
        if (!sentence && !strongVoiceOnly) return null
        val pcm = if (ears.recorded) null else audio.pcm.toByteArray()
        val saved = KeptWordsBox.keep(this, KeptWordsBox.newId(), if (sentence) words else "", ears.about, pcm, ears.thing)
        if (saved?.recording != null) ears.recorded = true
        JarvisLog.i(TAG, "kept id=$reminderId kind=$kind saved=${saved != null} text=$sentence")
        val line = when {
            saved == null -> KeptWords.NOT_SAVED_LINE
            saved.text.isBlank() -> KeptWords.RECORDING_LINE
            else -> KeptWords.SAVED_LINE
        }
        return line.takeIf { announce }
    }

    /** 148/3.1 A put-off or a move that was carried out: the reminder needs no retry. */
    private fun arranged(turn: Turn): Boolean = turn.state == Turn.State.APPLIED &&
        (turn.kind == Turn.Kind.WEEK || turn.kind == Turn.Kind.DAY || turn.kind == Turn.Kind.MOVE ||
            // 148/5.1 only when this reminder is the repeating thing's own
            ((turn.kind == Turn.Kind.WENT || turn.kind == Turn.Kind.SKIPPED) && turn.reminderId != null))

    /**
     * 148/3.1 Says what a sentence did, then listens briefly for an answer, a correction ("no, Thursday") or "undo".
     * Returns the entry that stands at the end.
     */
    private fun followBookTurn(
        am: AudioManager?,
        model: Model,
        first: Turn,
        reminderId: String,
        liveGate: () -> Boolean,
        ears: TurnEars,
    ): Turn {
        var turn = first
        fun say(t: Turn) {
            val applied = t.state == Turn.State.APPLIED && t.kind != Turn.Kind.TOLD
            val undoHint = applied && !Rhythms.askedAloud(t)
            speakLine(if (undoHint) "${t.reply} Say undo to take it back." else t.reply, "coachb", liveGate)
        }
        say(turn)
        val own = ears.thing
        for (round in 1..CoachTurn.MAX_ATTEMPTS) {
            if (!liveGate()) break
            // 148/5.1 "yes" or a day off answers the repeating thing just asked about, not the reminder
            val aloud = Rhythms.askedAloud(turn)
            ears.thing = if (aloud) turn.thing else own
            ears.only = setOf(Turn.Kind.RHYTHM).takeIf { aloud }
            val raw = listenWithGrammar(
                am = am,
                model = model,
                grammarJson = CoachTurn.UNDO_GRAMMAR_JSON,
                windowMs = if (turn.state == Turn.State.ASKING || aloud) CoachTurn.LISTEN_WINDOW_MS
                else CoachTurn.UNDO_LISTEN_WINDOW_MS,
                shouldContinue = liveGate,
                isMatch = { CoachTurn.parseUndoAnswer(it) != null },
                reminderId = reminderId,
                kind = "book",
                ears = ears,
                settle = true,
            )
            ears.thing = own
            ears.only = null
            val next = ears.settled
            ears.settled = null
            if (next != null) {
                turn = next
                say(turn)
                continue
            }
            val undo = raw is RawListen.Heard && CoachTurn.parseUndoAnswer(raw.text) == CoachTurn.UndoAnswer.UNDO
            // "cancel" to a question only says no to it; it never reverses an earlier change
            if (undo && turn.state == Turn.State.ASKING) {
                turn = TurnBookBox.answer(this, turn.id, false) ?: turn
                say(turn)
            } else if (undo && aloud) {
                // 148/5.1 "cancel" at the day-off question skips it; the thing just saved stays
                TurnBookBox.say(this, "cancel", turn.thing, setOf(Turn.Kind.RHYTHM))?.let {
                    turn = it
                    say(turn)
                }
            } else if (undo && CoachVoiceRunner.applyUndo(this).applied) {
                speakLine(CoachTurn.UNDONE_REPLY, "coachbu", liveGate)
                return turn.copy(state = Turn.State.UNDONE)
            }
            break
        }
        return turn
    }

    @SuppressLint("MissingPermission")
    private fun listenOnce(
        am: AudioManager?,
        model: Model,
        grammarJson: String,
        windowMs: Long,
        shouldContinue: () -> Boolean,
        isMatch: (String?) -> Boolean,
        audio: Audio,
        reminderId: String,
        kind: String,
        preBuiltRecognizer: Recognizer?,
    ): RawListen {
        val openStartMs = System.currentTimeMillis()
        if (MicHub.recording || MicHub.starting) MicHub.waitUntilIdle(1_000L)
        if (CallPath.active) waitForCallPathIdle(1_000L)
        val audioMode = am?.mode ?: -1
        val micMute = am?.isMicrophoneMute == true
        val micHubBusy = MicHub.recording || MicHub.starting
        val ownsRecognizer = preBuiltRecognizer == null
        var recognizer: Recognizer? = null
        var rec: AudioRecord? = null
        var started = false
        var totalBytes = 0L
        var maxRms = 0.0
        var silenced = false
        var sawAnyText = false
        try {
            recognizer = if (preBuiltRecognizer != null) {
                preBuiltRecognizer.reset()
                preBuiltRecognizer
            } else {
                Recognizer(model, MicHub.RATE.toFloat(), grammarJson)
            }
            val chunkBytes = CHUNK_BYTES
            val minBuf = AudioRecord.getMinBufferSize(
                MicHub.RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) {
                JarvisLog.w(TAG, "listen id=$reminderId kind=$kind started=false reason=min_buf audio_mode=$audioMode call_path=${CallPath.active} mic_hub=$micHubBusy")
                return RawListen.Refused("mic buffer unavailable")
            }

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
                    .setBufferSizeInBytes(maxOf(minBuf, chunkBytes * 50)) // 5 s: two recognisers must not drop audio
                    .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setPrivacySensitive(false) }
                    .build()
            } catch (_: SecurityException) {
                JarvisLog.w(TAG, "listen id=$reminderId kind=$kind started=false reason=permission_refused audio_mode=$audioMode call_path=${CallPath.active} mic_hub=$micHubBusy")
                return RawListen.Refused("permission refused")
            } catch (_: Throwable) {
                JarvisLog.w(TAG, "listen id=$reminderId kind=$kind started=false reason=open_failed audio_mode=$audioMode call_path=${CallPath.active} mic_hub=$micHubBusy")
                return RawListen.Refused("mic open failed")
            }

            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                JarvisLog.w(TAG, "listen id=$reminderId kind=$kind started=false reason=not_initialized audio_mode=$audioMode call_path=${CallPath.active} mic_hub=$micHubBusy")
                return RawListen.Refused("mic not initialized")
            }
            try {
                rec.startRecording()
            } catch (_: IllegalStateException) {
                JarvisLog.w(TAG, "listen id=$reminderId kind=$kind started=false reason=start_refused audio_mode=$audioMode call_path=${CallPath.active} mic_hub=$micHubBusy")
                return RawListen.Refused("mic start refused")
            }
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                JarvisLog.w(TAG, "listen id=$reminderId kind=$kind started=false rec_state=${rec.recordingState} reason=not_recording audio_mode=$audioMode call_path=${CallPath.active} mic_hub=$micHubBusy")
                return RawListen.Refused("mic did not start recording")
            }
            started = true

            val buf = ByteArray(chunkBytes)
            val startMs = System.currentTimeMillis()
            val openMs = startMs - openStartMs
            var deadlineMs = startMs + windowMs
            var nextSilenceCheckMs = 500L
            var sawBytes = false
            var heardText: String? = null
            var matchedAtMs = 0L
            JarvisLog.i(
                TAG,
                "listen id=$reminderId kind=$kind started=true rec_state=${rec.recordingState} audio_mode=$audioMode call_path=${CallPath.active} mic_hub=$micHubBusy mic_mute=$micMute open_ms=$openMs window_ms=$windowMs",
            )

            while (System.currentTimeMillis() < deadlineMs) {
                if (cancelled || Thread.currentThread().isInterrupted) {
                    JarvisLog.i(TAG, "listen_end id=$reminderId kind=$kind started=true peak=${maxRms.toInt()} bytes=$totalBytes silenced=$silenced saw_text=$sawAnyText reason=cancelled")
                    return RawListen.Cancelled
                }
                if (!shouldContinue()) {
                    if (heardText != null) break // the answer is already in: do not throw it away
                    JarvisLog.i(TAG, "listen_end id=$reminderId kind=$kind started=true peak=${maxRms.toInt()} bytes=$totalBytes silenced=$silenced saw_text=$sawAnyText reason=held")
                    return RawListen.Held
                }

                val n = rec.read(buf, 0, buf.size)
                if (n < 0) {
                    if (heardText != null) break
                    JarvisLog.w(TAG, "listen_end id=$reminderId kind=$kind started=true peak=${maxRms.toInt()} bytes=$totalBytes silenced=$silenced saw_text=$sawAnyText reason=read_err_$n")
                    return RawListen.Refused("mic read failed ($n)")
                }
                if (n == 0) continue
                sawBytes = true
                totalBytes += n
                val chunkRms = MicHub.rms(if (n == buf.size) buf else buf.copyOf(n))
                if (chunkRms > maxRms) maxRms = chunkRms
                audio.pcm.write(buf, 0, n)
                if (chunkRms >= STRONG_VOICE_RMS) audio.strongChunks++
                val nowMs = System.currentTimeMillis()
                audio.feed(buf, n, nowMs)
                // 148/1.1 someone still saying words is not cut off at the end of the window; noise alone does not extend it
                if (KeptWords.hasRealWords(audio.partial) && nowMs - audio.lastSpeechMs < QUIET_AFTER_MS) {
                    deadlineMs = maxOf(deadlineMs, minOf(nowMs + QUIET_AFTER_MS, startMs + MAX_LISTEN_MS))
                }

                val elapsedMs = System.currentTimeMillis() - startMs
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && elapsedMs >= nextSilenceCheckMs) {
                    nextSilenceCheckMs = elapsedMs + 1_000L
                    silenced = am?.activeRecordingConfigurations?.any {
                        it.clientAudioSessionId == rec.audioSessionId && it.isClientSilenced
                    } == true
                    if (silenced) {
                        if (heardText != null) break // the answer is already in: apply it
                        JarvisLog.w(TAG, "listen_end id=$reminderId kind=$kind started=true peak=${maxRms.toInt()} bytes=$totalBytes silenced=true saw_text=$sawAnyText reason=mic_silenced")
                        return RawListen.Refused("mic silenced by Android")
                    }
                }

                if (recognizer.acceptWaveForm(buf, n)) {
                    val txt = JSONObject(recognizer.result).optString("text")
                    if (txt.isNotBlank()) sawAnyText = true
                    if (heardText == null && isMatch(txt)) {
                        heardText = txt
                        matchedAtMs = nowMs
                    }
                }
                // 148/1.1 after a match keep listening until about 1.5 s of quiet: the rest of the sentence matters
                if (heardText != null) {
                    val quietSince = if (audio.lastSpeechMs > 0L) audio.lastSpeechMs else matchedAtMs
                    // and never long after it: a TV keeps talking
                    if (nowMs - quietSince >= QUIET_AFTER_MS || nowMs - matchedAtMs >= MAX_AFTER_MATCH_MS) break
                }
            }
            if (heardText == null && !sawBytes) {
                JarvisLog.w(TAG, "listen_end id=$reminderId kind=$kind started=true peak=0 bytes=0 silenced=$silenced saw_text=false reason=no_audio")
                return RawListen.Refused("no audio received")
            }
            if (heardText == null) {
                heardText = JSONObject(recognizer.finalResult).optString("text")
                if (!heardText.isNullOrBlank()) sawAnyText = true
            }
            val hadVoice = maxRms >= VOICE_RMS || sawAnyText
            val peakInt = maxRms.toInt()
            JarvisLog.i(
                TAG,
                "listen_end id=$reminderId kind=$kind started=true peak=$peakInt bytes=$totalBytes silenced=$silenced saw_text=$sawAnyText had_speech=$hadVoice",
            )
            runCatching { rec.stop() }
            runCatching { rec.release() }
            rec = null
            if (!cancelled) {
                Chime.playBlocking(Chime.Kind.TRIAL_CLOSE, usage = AudioAttributes.USAGE_MEDIA)
            }
            return RawListen.Heard(heardText, hadVoice = hadVoice, peakRms = peakInt)
        } catch (_: Throwable) {
            JarvisLog.w(TAG, "listen_end id=$reminderId kind=$kind started=$started peak=${maxRms.toInt()} bytes=$totalBytes silenced=$silenced saw_text=$sawAnyText reason=exception")
            return RawListen.Refused("mic read error")
        } finally {
            runCatching { rec?.stop() }
            runCatching { rec?.release() }
            if (ownsRecognizer) runCatching { recognizer?.close() }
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
        private const val CHUNK_BYTES = 3200 // 100 ms of 16 kHz mono 16-bit PCM
        private const val STRONG_VOICE_RMS = VOICE_RMS * 1.5
        private const val MIN_STRONG_CHUNKS = 10 // one second
        private const val QUIET_AFTER_MS = 1_500L
        private const val MAX_AFTER_MATCH_MS = 6_000L
        private const val MAX_LISTEN_MS = 30_000L
        const val ACTION_STANDBY = "com.kbhatiya999.jarvis.action.COACH_STANDBY"
        const val ACTION_STOP = "com.kbhatiya999.jarvis.action.COACH_STOP"

        @Volatile
        var isLiveSessionActive: Boolean = false
            private set

        private val lock = Any()
        private var instanceRef: WeakReference<CoachVoiceService>? = null

        fun activeInstance(): CoachVoiceService? = synchronized(lock) { instanceRef?.get() }

        fun endLiveForOtherTalk(reason: String) {
            val svc = activeInstance() ?: return
            val live = svc.activeLiveController ?: return
            val stop = { live.cancelFromOutside(reason, skipRetry = true) }
            if (Looper.myLooper() == Looper.getMainLooper()) stop() else svc.main.post(stop)
        }

        fun stopService(context: Context) {
            val svc = activeInstance()
            if (svc != null) {
                svc.cancelled = true
                svc.stopTurn("stopped")
            }
            context.applicationContext.stopService(Intent(context.applicationContext, CoachVoiceService::class.java))
        }

        fun stopForPayment(context: Context) {
            val svc = activeInstance()
            if (svc != null) {
                svc.cancelled = true
                svc.stopTurn("payment mode")
            }
            context.applicationContext.stopService(Intent(context.applicationContext, CoachVoiceService::class.java))
        }

        private fun JsonObject.strArg(key: String): String =
            (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

        private fun toolResult(text: String): JsonObject =
            JsonObject(mapOf("result" to JsonPrimitive(text)))

        private fun toolError(message: String): JsonObject =
            JsonObject(mapOf("error" to JsonPrimitive(message)))

        private fun fnDecl(
            name: String,
            description: String,
            vararg params: Pair<String, String>,
            optional: Set<String> = emptySet(),
        ): JsonObject = JsonObject(buildMap {
            put("name", JsonPrimitive(name))
            put("description", JsonPrimitive(description))
            if (params.isNotEmpty()) {
                put(
                    "parameters",
                    JsonObject(
                        mapOf(
                            "type" to JsonPrimitive("OBJECT"),
                            "properties" to JsonObject(
                                params.associate { (p, d) ->
                                    p to JsonObject(mapOf("type" to JsonPrimitive("STRING"), "description" to JsonPrimitive(d)))
                                },
                            ),
                            "required" to JsonArray(params.map { it.first }.filter { it !in optional }.map { JsonPrimitive(it) }),
                        ),
                    ),
                )
            }
        })

        private fun buildCoachDeclarations(sensitive: Boolean): JsonArray {
            val list = mutableListOf<JsonObject>()
            if (sensitive) {
                list += fnDecl(
                    "unlock_private_reminder",
                    "Reveal this personal reminder and today's context ONLY after the user clearly says yes to hearing it here.",
                )
            }
            list += fnDecl(
                "mark_done",
                "Mark this reminder (and its linked item, if any) done now.",
            )
            list += fnDecl(
                "mark_partly_done",
                "Record partial progress on this reminder and keep it open.",
                "note" to "Short note of what was done or what remains.",
                optional = setOf("note"),
            )
            list += fnDecl(
                "move_reminder",
                "Move this reminder to a new future time (relative or clock time, today or later).",
                "when" to "When to move it to, e.g. 'in 20 minutes', 'half an hour', '19:30', 'tomorrow 9am', or '2026-12-28T09:00'.",
            )
            list += fnDecl(
                "skip_today",
                "Skip today and move this reminder to the same time tomorrow.",
            )
            list += fnDecl(
                "drop_for_good",
                "Drop/delete this reminder for good. Always ask the user to confirm first (\"Just today, or drop it for good?\"), then pass confirmed=\"true\".",
                "confirmed" to "Must be \"true\" only after the user explicitly confirmed dropping it for good.",
            )
            list += fnDecl(
                "add_note",
                "Save a short note about this reminder.",
                "note" to "The note text to save.",
            )
            list += fnDecl(
                "list_today",
                "List today's other reminders, appointments, deadlines, and open routines already known on this phone.",
            )
            list += fnDecl(
                "undo_last_change",
                "Undo the last reminder change made in the last 2 minutes.",
            )
            list += fnDecl(
                "settle_words",
                "Call this, before answering, when the user says they will not do it today but this week, corrects that to " +
                    "another day (for example 'no, Thursday'), says someone else may have paid, mentions another task or a " +
                    "changed number, answers yes or no to what this tool asked, says they are going to bed, asks to bring back " +
                    "something put off, or asks what you changed. Also when they say something repeats (for example 'gym six " +
                    "days a week', 'three days now', 'pause gym' or 'I went to the gym'), or says which day is off. For a new time or " +
                    "to move this reminder (for example 'Thursday 6pm', 'tomorrow please') use move_reminder instead. The " +
                    "phone reads their own words and returns exactly what to say.",
            )
            list += fnDecl(
                "stay_silent",
                "Say nothing when speech was background noise or not addressed to you.",
            )
            list += fnDecl(
                "end_conversation",
                "End this reminder conversation right away (say a brief warm goodbye or one-sentence summary first).",
                "reason" to "Optional short reason such as not_now or done.",
                optional = setOf("reason"),
            )
            return JsonArray(listOf(JsonObject(mapOf("functionDeclarations" to JsonArray(list)))))
        }
    }
}

/**
 * 145/40.139 Notification + single spoken alert when every saved Gemini key is out of talking
 * allowance (credits depleted, rate limit, or rejected). Never logs or displays a key.
 */
internal object LiveKeyAlerts {
    private const val TAG = CoachTurn.LOG_TAG
    private const val PREFS = "jarvis_coach_voice"
    private const val KEY_LAST_SPOKEN_MS = "allowance_last_spoken_ms"
    private const val KEY_LAST_KEY_ID = "allowance_last_key_id"
    private const val SPEAK_COOLDOWN_MS = 30 * 60_000L
    const val NOTIF_ID = 49512

    private val lock = Any()

    /** Atomically checks and records that the allowance-out sentence may be spoken now (once per exhaustion wave). */
    fun claimSpeak(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val app = context.applicationContext
        val currentKeyId = readActiveGeminiKeyId(app)
        return synchronized(lock) {
            val sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastMs = sp.getLong(KEY_LAST_SPOKEN_MS, 0L)
            val lastKey = sp.getString(KEY_LAST_KEY_ID, "").orEmpty()
            val withinCooldown = lastMs > 0L && nowMs - lastMs < SPEAK_COOLDOWN_MS && lastKey == currentKeyId
            if (withinCooldown) return@synchronized false
            sp.edit()
                .putLong(KEY_LAST_SPOKEN_MS, nowMs)
                .putString(KEY_LAST_KEY_ID, currentKeyId)
                .apply()
            true
        }
    }

    private fun readActiveGeminiKeyId(app: Context): String {
        val read = {
            runCatching {
                AndroidPlatform.jarvis(app).memory.settings.activeKey(dev.freellm.Provider.GEMINI)?.id.orEmpty()
            }.getOrDefault("")
        }
        if (Looper.myLooper() == Looper.getMainLooper()) return read()
        val latch = CountDownLatch(1)
        var id = ""
        Handler(Looper.getMainLooper()).post {
            try {
                id = read()
            } finally {
                latch.countDown()
            }
        }
        return try {
            if (latch.await(1_000L, TimeUnit.MILLISECONDS)) id else ""
        } catch (_: InterruptedException) {
            ""
        }
    }

    data class KeyFailureEntry(
        val email: String?,
        val reason: String,
        val kind: KeyErrorKind,
    )

    private fun runOnMainSync(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return
        }
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await(1_000L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
    }

    /** Reads the actual failure kind for resting Gemini keys so rejected keys are never misreported as out of credit. */
    fun readRestingKind(context: Context): KeyErrorKind {
        val app = context.applicationContext
        var result = KeyErrorKind.CREDITS_DEPLETED
        runOnMainSync {
            runCatching {
                val settings = AndroidPlatform.jarvis(app).memory.settings
                val entries = settings.keyEntries(Provider.GEMINI).filter { it.hasKey }
                val active = settings.activeKey(Provider.GEMINI)
                val target = active?.takeIf { it.hasKey } ?: entries.firstOrNull()
                if (target != null) {
                    val refused = settings.keyRefused(Provider.GEMINI, target.id)
                    val health = settings.keyHealth(Provider.GEMINI, target.id)
                    val hKind = health?.kind
                    val hNote = health?.note.orEmpty().lowercase()
                    result = when {
                        refused || hKind == PingKind.KEY -> KeyErrorKind.KEY
                        hKind == PingKind.QUOTA && "credit" in hNote -> KeyErrorKind.CREDITS_DEPLETED
                        hKind == PingKind.QUOTA -> KeyErrorKind.LIMIT
                        entries.any { settings.keyRefused(Provider.GEMINI, it.id) || settings.keyHealth(Provider.GEMINI, it.id)?.kind == PingKind.KEY } -> KeyErrorKind.KEY
                        else -> KeyErrorKind.CREDITS_DEPLETED
                    }
                }
            }
        }
        return result
    }

    private fun readGeminiKeyFailures(app: Context, fallbackKind: KeyErrorKind): List<KeyFailureEntry> {
        val out = mutableListOf<KeyFailureEntry>()
        runOnMainSync {
            runCatching {
                val settings = AndroidPlatform.jarvis(app).memory.settings
                val entries = settings.keyEntries(Provider.GEMINI).filter { it.hasKey }
                val now = System.currentTimeMillis()
                for (entry in entries) {
                    val id = entry.id
                    val rawEmail = entry.page.email
                    val email = rawEmail?.trim()?.lowercase()?.takeIf { GeminiLinks.isEmail(it) }
                    val health = settings.keyHealth(Provider.GEMINI, id)
                    val hOk = health?.ok == true
                    val hKind = health?.kind
                    val hNote = health?.note.orEmpty()
                    val hLower = hNote.lowercase()
                    val refused = settings.keyRefused(Provider.GEMINI, id)
                    val restUntil = settings.keyRestUntil(Provider.GEMINI, id, now)
                    val isFailed = refused || (health != null && !hOk) || restUntil > 0L
                    if (!isFailed) continue
                    val entryKind: KeyErrorKind
                    val reason: String
                    when {
                        refused || hKind == PingKind.KEY -> {
                            entryKind = KeyErrorKind.KEY
                            reason = "key was not accepted"
                        }
                        hKind == PingKind.QUOTA && "credit" in hLower -> {
                            entryKind = KeyErrorKind.CREDITS_DEPLETED
                            reason = "out of credit"
                        }
                        hKind == PingKind.QUOTA -> {
                            entryKind = KeyErrorKind.LIMIT
                            reason = "free limit reached"
                        }
                        else -> {
                            entryKind = fallbackKind
                            val cleaned = KeyError.stripTech(hNote)
                            reason = when {
                                cleaned.isNotBlank() && "prepayment" !in cleaned.lowercase() -> cleaned
                                fallbackKind == KeyErrorKind.KEY -> "key was not accepted"
                                fallbackKind == KeyErrorKind.CREDITS_DEPLETED -> "out of credit"
                                fallbackKind == KeyErrorKind.LIMIT -> "free limit reached"
                                else -> "key failed"
                            }
                        }
                    }
                    out += KeyFailureEntry(email = email, reason = reason, kind = entryKind)
                }
            }
        }
        return out
    }

    /** Posts the tap-to-open-API-keys notification (email unlocked only, never lock screen) and optionally speaks once (no email). */
    fun notifyExhausted(context: Context, kind: KeyErrorKind, speakNow: Boolean) {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return
        CoachVoiceRunner.ensureChannels(app)
        val failures = readGeminiKeyFailures(app, kind)
        val effectiveKind = when {
            kind == KeyErrorKind.KEY || kind == KeyErrorKind.CREDITS_DEPLETED || kind == KeyErrorKind.LIMIT -> kind
            failures.isNotEmpty() -> failures.first().kind
            else -> kind
        }
        val title = when (effectiveKind) {
            KeyErrorKind.KEY -> "Gemini key was not accepted"
            KeyErrorKind.CREDITS_DEPLETED -> "Gemini key is out of credit"
            KeyErrorKind.LIMIT -> "Gemini free limit was reached"
            else -> "Talking allowance ran out"
        }
        // Account emails appear only in the unlocked shade (VISIBILITY_PRIVATE), never on the lock screen or in speech/logs.
        val compactText = if (failures.isNotEmpty()) {
            failures.joinToString("; ") { "${it.email ?: "Email not set"}: ${it.reason}" } + ". Tap to open API keys."
        } else {
            val why = when (effectiveKind) {
                KeyErrorKind.KEY -> "Your Gemini key was not accepted."
                KeyErrorKind.CREDITS_DEPLETED -> "Your Gemini key is out of credit."
                KeyErrorKind.LIMIT -> "Your Gemini free limit was reached."
                else -> "Unlock later and add another Gemini key to keep talking."
            }
            "$why Tap to open API keys."
        }
        val bigText = if (failures.isNotEmpty()) {
            failures.joinToString("\n") { "${it.email ?: "Email not set"}: ${it.reason}" } + "\nTap to open API keys."
        } else {
            compactText
        }
        val openKeys = PendingIntent.getActivity(
            app,
            NOTIF_ID,
            Intent(app, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN, "accounts")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val publicVersion = NotificationCompat.Builder(app, CoachVoiceRunner.ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText("Unlock to see details and open API keys.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .build()
        val n = NotificationCompat.Builder(app, CoachVoiceRunner.ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(compactText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(openKeys)
            .setAutoCancel(true)
            .build()
        try {
            app.getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, n)
        } catch (e: SecurityException) {
            JarvisLog.w(TAG, "cannot post allowance notification", e)
        }
        JarvisLog.w(TAG, "all Gemini keys exhausted kind=${effectiveKind.name.lowercase()} count=${failures.size} notified=true")
        if (speakNow && claimSpeak(app)) {
            val decision = VoicePolicy.decide(
                VoiceRequest(kind = VoiceKind.AGENT_REPLY, needActive = false),
                VoiceSnapshot.of(app, needActive = false),
            )
            if (decision.allowed) {
                val spoken = CoachTurn.liveOffKeyLine(effectiveKind) ?: CoachTurn.ALLOWANCE_OUT_SPEECH
                SystemVoice.speak(
                    context = app,
                    text = spoken,
                    utteranceId = SystemVoice.nextId("allowance"),
                    usage = AudioAttributes.USAGE_MEDIA,
                )
            }
        }
    }
}
