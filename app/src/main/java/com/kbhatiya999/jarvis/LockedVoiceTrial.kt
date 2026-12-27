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
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.BatteryManager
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
import com.kbhatiya999.jarvis.domain.LockedVoiceTrial
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 145/40.134 Trial T1 coordinator: stores armed state and past run records on this phone only,
 * starts the microphone foreground service while the app is visible, sets an exact alarm,
 * and handles alarm firing, payment-mode holds, cancellation, and reboot/update cleanup.
 *
 * Privacy: never logs or stores audio or any heard words beyond yes, no, or later.
 */
object LockedVoiceTrialRunner {
    private const val TAG = "TrialT1"
    private const val PREFS = "jarvis_t1_trial"
    private const val KEY_ARMED_AT = "armed_planned_at_ms"
    private const val KEY_ARMED_ID = "armed_id"
    private const val KEY_RUNS = "runs"

    const val ALARM_PREFIX = "t1-trial:"
    const val ONGOING_CHANNEL = "jarvis_t1_trial_ongoing"
    const val ALERT_CHANNEL = "jarvis_t1_trial_alert"
    const val ONGOING_NOTIF_ID = 49310
    const val ALERT_NOTIF_ID = 49311

    const val ACTION_START = "com.kbhatiya999.jarvis.action.T1_START"
    const val ACTION_CANCEL = "com.kbhatiya999.jarvis.action.T1_CANCEL"
    const val EXTRA_PLANNED_AT = "t1_planned_at_ms"
    const val EXTRA_TRIAL_ID = "t1_trial_id"

    private val lock = Any()

    /** Bumped on every state or history change so Compose UI refreshes live. */
    var revision by mutableIntStateOf(0)
        private set

    data class StartResult(val ok: Boolean, val message: String? = null)

    data class BatteryState(val percent: Int, val charging: Boolean)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun bumpRevision() {
        val run: () -> Unit = { revision++ }
        if (Looper.myLooper() == Looper.getMainLooper()) run() else Handler(Looper.getMainLooper()).post(run)
    }

    fun armedPlannedAtMs(context: Context): Long =
        prefs(context).getLong(KEY_ARMED_AT, 0L)

    fun loadRuns(context: Context): List<LockedVoiceTrial.RunRecord> =
        LockedVoiceTrial.decodeRuns(prefs(context).getString(KEY_RUNS, null))

    internal fun recordRun(context: Context, record: LockedVoiceTrial.RunRecord) {
        val app = context.applicationContext
        synchronized(lock) {
            val current = LockedVoiceTrial.decodeRuns(prefs(app).getString(KEY_RUNS, null))
            val updated = LockedVoiceTrial.trimRuns(listOf(record) + current)
            prefs(app).edit().putString(KEY_RUNS, LockedVoiceTrial.encodeRuns(updated)).apply()
        }
        JarvisLog.i(TAG, "recorded outcome=${record.outcome.label}${if (record.note.isNotBlank()) " (${record.note})" else ""}")
        bumpRevision()
    }

    private fun clearArmed(context: Context) {
        prefs(context).edit().remove(KEY_ARMED_AT).remove(KEY_ARMED_ID).apply()
        bumpRevision()
    }

    fun formatClockTime(millis: Long): String =
        SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(millis))

    /**
     * Must be called while the app is visible so Android allows starting the microphone foreground service.
     */
    fun start(context: Context, delayMs: Long): StartResult {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) {
            return StartResult(false, "Stop listening while paying is on. Exit it first.")
        }
        val micGranted = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!micGranted) {
            return StartResult(false, "Allow the microphone first so the trial can listen.")
        }
        if (!WakeListener.Models.ready(app)) {
            return StartResult(false, "Download the speech model above first.")
        }

        // Cancel any previously armed trial alarm before arming the new one.
        val prevId = prefs(app).getString(KEY_ARMED_ID, null)
        if (!prevId.isNullOrBlank()) cancelAlarm(app, prevId)

        val now = System.currentTimeMillis()
        val plannedAtMs = now + delayMs
        val trialId = plannedAtMs.toString()
        prefs(app).edit()
            .putLong(KEY_ARMED_AT, plannedAtMs)
            .putString(KEY_ARMED_ID, trialId)
            .apply()
        bumpRevision()

        val svcIntent = Intent(app, LockedVoiceTrialService::class.java)
            .setAction(ACTION_START)
            .putExtra(EXTRA_PLANNED_AT, plannedAtMs)
            .putExtra(EXTRA_TRIAL_ID, trialId)
        try {
            ContextCompat.startForegroundService(app, svcIntent)
        } catch (e: Exception) {
            JarvisLog.w(TAG, "Cannot start trial foreground service", e)
            clearArmed(app)
            val bat = readBattery(app)
            recordRun(
                app,
                LockedVoiceTrial.RunRecord(
                    id = trialId,
                    plannedAtMs = plannedAtMs,
                    actualAtMs = System.currentTimeMillis(),
                    locked = isLocked(app),
                    charging = bat.charging,
                    batteryStart = bat.percent,
                    batteryEnd = bat.percent,
                    outcome = LockedVoiceTrial.Outcome.MIC_REFUSED,
                    note = "service could not start",
                ),
            )
            postAlert(app, "Trial could not start", "Android refused to start the trial microphone service.")
            return StartResult(false, "Android refused to start the trial service.")
        }

        val exact = scheduleAlarm(app, trialId, plannedAtMs)
        JarvisLog.i(TAG, "armed trial for ${formatClockTime(plannedAtMs)} (exact=$exact)")
        return if (exact) {
            StartResult(true, null)
        } else {
            StartResult(true, "Exact alarms are not allowed on this phone, so the trial may start a few minutes late.")
        }
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        val prevId = prefs(app).getString(KEY_ARMED_ID, null)
        if (!prevId.isNullOrBlank()) cancelAlarm(app, prevId)
        clearArmed(app)
        LockedVoiceTrialService.cancelRunning(app)
        JarvisLog.i(TAG, "trial cancelled")
    }

    /** Called when Payment mode is entered so no mic foreground service stays active. */
    fun holdForPayment(context: Context) {
        val app = context.applicationContext
        val plannedAt = prefs(app).getLong(KEY_ARMED_AT, 0L)
        val trialId = prefs(app).getString(KEY_ARMED_ID, null)
        if (plannedAt <= 0L || trialId.isNullOrBlank()) {
            LockedVoiceTrialService.stopForPayment(app)
            return
        }
        cancelAlarm(app, trialId)
        clearArmed(app)
        val bat = readBattery(app)
        recordRun(
            app,
            LockedVoiceTrial.RunRecord(
                id = trialId,
                plannedAtMs = plannedAt,
                actualAtMs = System.currentTimeMillis(),
                locked = isLocked(app),
                charging = bat.charging,
                batteryStart = bat.percent,
                batteryEnd = bat.percent,
                outcome = LockedVoiceTrial.Outcome.HELD,
                note = "payment mode",
            ),
        )
        LockedVoiceTrialService.stopForPayment(app)
    }

    /** A reboot or app update dropped both the alarm and the foreground service. */
    fun onBootOrReplace(context: Context, reason: String) {
        val app = context.applicationContext
        val plannedAt = prefs(app).getLong(KEY_ARMED_AT, 0L)
        val trialId = prefs(app).getString(KEY_ARMED_ID, null)
        if (plannedAt <= 0L || trialId.isNullOrBlank()) return
        cancelAlarm(app, trialId)
        clearArmed(app)
        val bat = readBattery(app)
        recordRun(
            app,
            LockedVoiceTrial.RunRecord(
                id = trialId,
                plannedAtMs = plannedAt,
                actualAtMs = System.currentTimeMillis(),
                locked = isLocked(app),
                charging = bat.charging,
                batteryStart = bat.percent,
                batteryEnd = bat.percent,
                outcome = LockedVoiceTrial.Outcome.SERVICE_GONE,
                note = reason,
            ),
        )
        if (!AndroidPlatform.paymentOn(app)) {
            postAlert(app, "Trial could not run", "The phone or app restarted, so the locked-phone voice trial stopped.")
        }
    }

    internal fun onServiceStartFailed(context: Context, note: String) {
        val app = context.applicationContext
        val plannedAt = prefs(app).getLong(KEY_ARMED_AT, 0L)
        val trialId = prefs(app).getString(KEY_ARMED_ID, null) ?: plannedAt.toString()
        if (plannedAt > 0L) cancelAlarm(app, trialId)
        clearArmed(app)
        val bat = readBattery(app)
        recordRun(
            app,
            LockedVoiceTrial.RunRecord(
                id = trialId,
                plannedAtMs = plannedAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                actualAtMs = System.currentTimeMillis(),
                locked = isLocked(app),
                charging = bat.charging,
                batteryStart = bat.percent,
                batteryEnd = bat.percent,
                outcome = LockedVoiceTrial.Outcome.MIC_REFUSED,
                note = note,
            ),
        )
        postAlert(app, "Trial could not start", "Android refused to start the trial microphone service.")
    }

    internal fun onAlarm(context: Context, alarmId: String) {
        val app = context.applicationContext
        val trialId = alarmId.removePrefix(ALARM_PREFIX)
        val armedId = prefs(app).getString(KEY_ARMED_ID, null)
        val plannedAtMs = prefs(app).getLong(KEY_ARMED_AT, 0L)
        if (armedId != trialId || plannedAtMs <= 0L) {
            JarvisLog.i(TAG, "ignoring stale trial alarm")
            return
        }
        val actualAtMs = System.currentTimeMillis()
        val locked = isLocked(app)
        val bat = readBattery(app)
        clearArmed(app)

        val held = currentHoldReason(app)
        if (held != null) {
            recordRun(
                app,
                LockedVoiceTrial.RunRecord(
                    id = trialId,
                    plannedAtMs = plannedAtMs,
                    actualAtMs = actualAtMs,
                    locked = locked,
                    charging = bat.charging,
                    batteryStart = bat.percent,
                    batteryEnd = bat.percent,
                    outcome = LockedVoiceTrial.Outcome.HELD,
                    note = held,
                ),
            )
            LockedVoiceTrialService.stopIfIdle(app)
            if (!AndroidPlatform.paymentOn(app)) {
                postQuiet(app, "Trial held", "The locked-phone voice trial did not run: $held.")
            }
            return
        }

        val svc = LockedVoiceTrialService.activeInstance()
        if (svc == null) {
            recordRun(
                app,
                LockedVoiceTrial.RunRecord(
                    id = trialId,
                    plannedAtMs = plannedAtMs,
                    actualAtMs = actualAtMs,
                    locked = locked,
                    charging = bat.charging,
                    batteryStart = bat.percent,
                    batteryEnd = bat.percent,
                    outcome = LockedVoiceTrial.Outcome.SERVICE_GONE,
                    note = "service was stopped",
                ),
            )
            postAlert(
                app,
                "Trial could not run",
                "The locked-phone voice trial service was no longer running when the alarm fired.",
            )
            return
        }

        svc.runExchange(
            trialId = trialId,
            plannedAtMs = plannedAtMs,
            actualAtMs = actualAtMs,
            locked = locked,
            charging = bat.charging,
            batteryStart = bat.percent,
        )
    }

    internal fun currentHoldReason(context: Context): String? {
        val payment = AndroidPlatform.paymentOn(context)
        val audio = context.getSystemService(AudioManager::class.java)
        val inCall = audio != null && (CallPath.otherCall(audio) || audio.mode == AudioManager.MODE_RINGTONE)
        val nm = context.getSystemService(NotificationManager::class.java)
        val dnd = nm != null && nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        return LockedVoiceTrial.holdReason(paymentMode = payment, inCall = inCall, dnd = dnd)
    }

    internal fun isLocked(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    internal fun readBattery(context: Context): BatteryState {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level < 0 || scale <= 0) -1 else (level * 100 / scale).coerceIn(0, 100)
        val charging = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return BatteryState(pct, charging)
    }

    private fun scheduleAlarm(context: Context, trialId: String, plannedAtMs: Long): Boolean {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return false
        val pi = alarmIntent(context, trialId)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
        return if (canExact) {
            val openMain = PendingIntent.getActivity(
                context,
                ONGOING_NOTIF_ID,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(plannedAtMs, openMain), pi)
            true
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plannedAtMs, pi)
            false
        }
    }

    private fun cancelAlarm(context: Context, trialId: String) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.cancel(alarmIntent(context, trialId))
    }

    private fun alarmIntent(context: Context, trialId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, AgentAlarmReceiver::class.java)
                .setData(Uri.parse("jarvis-alarm:" + Uri.encode(ALARM_PREFIX + trialId))),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    internal fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(ONGOING_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    ONGOING_CHANNEL,
                    "Locked-phone voice trial",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Ongoing status while a locked-phone voice trial waits to run."
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }
        if (nm.getNotificationChannel(ALERT_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    ALERT_CHANNEL,
                    "Locked-phone voice trial alerts",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "Tells you if the locked-phone voice trial could not run or media volume was 0."
                },
            )
        }
    }

    internal fun ongoingNotification(context: Context, plannedAtMs: Long, textOverride: String? = null): Notification {
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context,
            ONGOING_NOTIF_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancelPi = PendingIntent.getBroadcast(
            context,
            ONGOING_NOTIF_ID + 1,
            Intent(context, LockedVoiceTrialCancelReceiver::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val body = textOverride
            ?: "Waiting until ${formatClockTime(plannedAtMs)} to chime and ask “Can you talk?” offline. Nothing is recorded until then."
        return NotificationCompat.Builder(context, ONGOING_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Locked-phone voice trial")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .addAction(0, LockedVoiceTrial.CANCEL_LABEL, cancelPi)
            .build()
    }

    internal fun postAlert(context: Context, title: String, text: String) {
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context,
            ALERT_NOTIF_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(ALERT_NOTIF_ID, n)
        } catch (e: SecurityException) {
            JarvisLog.w(TAG, "cannot post trial alert notification", e)
        }
    }

    internal fun postQuiet(context: Context, title: String, text: String) {
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context,
            ALERT_NOTIF_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, ONGOING_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(ALERT_NOTIF_ID, n)
        } catch (e: SecurityException) {
            JarvisLog.w(TAG, "cannot post trial summary notification", e)
        }
    }
}

/** Handles tapping Cancel on the trial's ongoing notification. Not exported. */
class LockedVoiceTrialCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == LockedVoiceTrialRunner.ACTION_CANCEL) {
            LockedVoiceTrialRunner.cancel(context)
        }
    }
}

/**
 * 145/40.134 Microphone foreground service for Trial T1.
 * Started while the app is visible, waits quietly with NO wake lock and NO mic open until the exact
 * alarm fires, then acquires a partial wake lock only during the short offline exchange.
 */
class LockedVoiceTrialService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val runningExchange = AtomicBoolean(false)
    private val focusToken = Any()

    @Volatile private var cancelled = false
    @Volatile private var plannedAtMs = 0L
    @Volatile private var exchangeThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        synchronized(lock) { instanceRef = WeakReference(this) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val newPlanned = intent?.getLongExtra(LockedVoiceTrialRunner.EXTRA_PLANNED_AT, 0L) ?: 0L
        if (newPlanned > 0L) plannedAtMs = newPlanned

        val fgStarted = try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                LockedVoiceTrialRunner.ONGOING_NOTIF_ID,
                LockedVoiceTrialRunner.ongoingNotification(this, plannedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()),
                type,
            )
            true
        } catch (e: Exception) {
            JarvisLog.w(TAG, "Cannot start trial foreground service", e)
            false
        }

        if (action == LockedVoiceTrialRunner.ACTION_CANCEL || !fgStarted || AndroidPlatform.paymentOn(this)) {
            if (!fgStarted && action != LockedVoiceTrialRunner.ACTION_CANCEL) {
                LockedVoiceTrialRunner.onServiceStartFailed(this, "foreground service refused")
            }
            cancelled = true
            stopExchange()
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
        stopExchange()
        synchronized(lock) {
            if (instanceRef?.get() === this) instanceRef = null
        }
        super.onDestroy()
    }

    private fun stopExchange() {
        exchangeThread?.interrupt()
        main.post { Chime.stop() }
        SystemVoice.stop()
    }

    internal fun runExchange(
        trialId: String,
        plannedAtMs: Long,
        actualAtMs: Long,
        locked: Boolean,
        charging: Boolean,
        batteryStart: Int,
    ) {
        if (!runningExchange.compareAndSet(false, true)) return
        updateNotification("Running locked-phone voice trial…")
        // Taken before the thread starts: the alarm's own wake lock ends when onReceive returns, and a locked idle phone can
        // suspend in that gap. Held only for this short exchange, released in executeExchange.
        val wakeLock = runCatching {
            getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:t1_exchange")?.apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }.getOrNull()
        exchangeThread = Thread({
            executeExchange(trialId, plannedAtMs, actualAtMs, locked, charging, batteryStart, wakeLock)
        }, "jarvis-t1-exchange").apply { start() }
    }

    private fun executeExchange(
        trialId: String,
        plannedAtMs: Long,
        actualAtMs: Long,
        locked: Boolean,
        charging: Boolean,
        batteryStart: Int,
        wakeLock: PowerManager.WakeLock?,
    ) {
        var heldActiveListener = false
        var model: Model? = null
        var recognizer: Recognizer? = null
        var outcome: LockedVoiceTrial.Outcome = LockedVoiceTrial.Outcome.NO_ANSWER
        var note = ""
        var focusAcquired = false
        var alertTitle: String? = null
        var alertText: String? = null

        try {
            if (cancelled) return

            val initialHold = LockedVoiceTrialRunner.currentHoldReason(this)
            if (initialHold != null) {
                outcome = LockedVoiceTrial.Outcome.HELD
                note = initialHold
                return
            }
            if (VoiceChatService.running || ActiveModeService.awake) {
                outcome = LockedVoiceTrial.Outcome.HELD
                note = "another talk was open"
                return
            }

            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                outcome = LockedVoiceTrial.Outcome.MIC_REFUSED
                note = "microphone permission missing"
                alertTitle = "Trial could not run"
                alertText = "Microphone permission was missing when the trial fired."
                return
            }

            val am = getSystemService(AudioManager::class.java)
            val mediaVol = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
            if (mediaVol == 0) {
                outcome = LockedVoiceTrial.Outcome.MEDIA_VOLUME_ZERO
                note = "media volume was 0"
                alertTitle = "Trial did not speak"
                alertText = "Locked-phone voice trial did not speak because media volume was 0."
                return
            }

            if (!WakeListener.Models.ready(this)) {
                outcome = LockedVoiceTrial.Outcome.MIC_REFUSED
                note = "speech model not ready"
                alertTitle = "Trial could not run"
                alertText = "The offline speech model was not downloaded."
                return
            }

            // Release Active / Always listening mic for the exchange and restore it in finally.
            heldActiveListener = true
            holdActiveListenerOnMain(true)
            MicHub.waitUntilIdle(1_500L)

            if (cancelled) return

            // Load Vosk offline model and tiny yes/no/later grammar before speaking so the mic opens immediately after TTS.
            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                model = Model(WakeListener.Models.dir(this).absolutePath)
                recognizer = Recognizer(model, MicHub.RATE.toFloat(), LockedVoiceTrial.GRAMMAR_JSON)
            } catch (e: Throwable) {
                JarvisLog.w(TAG, "Cannot load Vosk model for trial", e)
                outcome = LockedVoiceTrial.Outcome.MIC_REFUSED
                note = "speech model failed to load"
                alertTitle = "Trial could not run"
                alertText = "The offline speech model failed to load."
                return
            }

            focusAcquired = AudioFocus.acquire(this, focusToken) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

            var finished = false
            for (attempt in 1..LockedVoiceTrial.MAX_ATTEMPTS) {
                if (cancelled) return
                val holdNow = LockedVoiceTrialRunner.currentHoldReason(this)
                if (holdNow != null) {
                    outcome = LockedVoiceTrial.Outcome.HELD
                    note = holdNow
                    finished = true
                    break
                }

                if (attempt == 1) {
                    Chime.playBlocking(Chime.Kind.TRIAL_OPEN, usage = AudioAttributes.USAGE_MEDIA)
                }
                if (cancelled) return

                val prompt = if (attempt == 1) LockedVoiceTrial.QUESTION_TEXT else LockedVoiceTrial.RETRY_QUESTION_TEXT
                val spokePrompt = SystemVoice.speakBlocking(
                    context = this,
                    text = prompt,
                    utteranceId = SystemVoice.nextId("t1q"),
                    usage = AudioAttributes.USAGE_MEDIA,
                    timeoutMs = 15_000L,
                    shouldContinue = { !cancelled && LockedVoiceTrialRunner.currentHoldReason(this) == null },
                )
                if (cancelled) return
                val holdAfterPrompt = LockedVoiceTrialRunner.currentHoldReason(this)
                if (holdAfterPrompt != null) {
                    outcome = LockedVoiceTrial.Outcome.HELD
                    note = holdAfterPrompt
                    finished = true
                    break
                }
                if (!spokePrompt) {
                    outcome = LockedVoiceTrial.Outcome.SPEECH_FAILED
                    note = "could not speak question"
                    alertTitle = "Trial speech failed"
                    alertText = "The phone's voice could not speak the trial question."
                    finished = true
                    break
                }

                // Short settle so the speaker tail doesn't leak straight into the mic.
                try { Thread.sleep(150L) } catch (_: InterruptedException) { return }
                if (cancelled) return

                val rec = recognizer!!
                rec.reset()
                when (val listen = listenOnce(am, rec)) {
                    is ListenResult.Refused -> {
                        outcome = LockedVoiceTrial.Outcome.MIC_REFUSED
                        note = listen.reason
                        alertTitle = "Trial mic refused"
                        alertText = "The microphone could not be used: ${listen.reason}."
                        finished = true
                        break
                    }
                    is ListenResult.Cancelled -> return
                    is ListenResult.Held -> {
                        outcome = LockedVoiceTrial.Outcome.HELD
                        note = listen.reason
                        finished = true
                        break
                    }
                    is ListenResult.Done -> {
                        // Second soft tone right as the mic closes.
                        if (!cancelled) {
                            Chime.playBlocking(Chime.Kind.TRIAL_CLOSE, usage = AudioAttributes.USAGE_MEDIA)
                        }
                        val answer = listen.outcome
                        if (answer != null) {
                            outcome = answer
                            val reply = LockedVoiceTrial.replyText(answer)
                            if (reply != null && !cancelled && LockedVoiceTrialRunner.currentHoldReason(this) == null) {
                                val spokeReply = SystemVoice.speakBlocking(
                                    context = this,
                                    text = reply,
                                    utteranceId = SystemVoice.nextId("t1r"),
                                    usage = AudioAttributes.USAGE_MEDIA,
                                    timeoutMs = 15_000L,
                                    shouldContinue = { !cancelled && LockedVoiceTrialRunner.currentHoldReason(this) == null },
                                )
                                if (!spokeReply) {
                                    note = "reply speech failed"
                                }
                            }
                            finished = true
                            break
                        }
                    }
                }
            }

            if (!finished) {
                // Silence or unknown on both attempts: stop without remark, recording "no answer".
                outcome = LockedVoiceTrial.Outcome.NO_ANSWER
            }
        } catch (e: Throwable) {
            JarvisLog.w(TAG, "Trial exchange failed unexpectedly", e)
            outcome = LockedVoiceTrial.Outcome.SPEECH_FAILED
            note = "unexpected error"
            alertTitle = "Trial failed"
            alertText = "The locked-phone voice trial stopped with an error."
        } finally {
            runCatching { recognizer?.close() }
            runCatching { model?.close() }
            if (focusAcquired) AudioFocus.release(this, focusToken)
            if (heldActiveListener) {
                main.post { ActiveModeService.holdListener(false) }
            }
            val batEnd = LockedVoiceTrialRunner.readBattery(this)
            if (!cancelled) {
                LockedVoiceTrialRunner.recordRun(
                    this,
                    LockedVoiceTrial.RunRecord(
                        id = trialId,
                        plannedAtMs = plannedAtMs,
                        actualAtMs = actualAtMs,
                        locked = locked,
                        charging = charging,
                        batteryStart = batteryStart,
                        batteryEnd = batEnd.percent,
                        outcome = outcome,
                        note = note,
                    ),
                )
                if (!AndroidPlatform.paymentOn(this)) {
                    if (alertTitle != null && alertText != null) {
                        LockedVoiceTrialRunner.postAlert(this, alertTitle, alertText)
                    } else {
                        val suffix = if (note.isNotBlank() && note != outcome.label) " ($note)" else ""
                        LockedVoiceTrialRunner.postQuiet(this, "Trial finished", "Result: ${outcome.label}$suffix.")
                    }
                }
            }
            runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
            runningExchange.set(false)
            exchangeThread = null
            main.post {
                // A run started during this one keeps the service.
                if (LockedVoiceTrialRunner.armedPlannedAtMs(this) > 0) return@post
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private sealed interface ListenResult {
        data class Done(val outcome: LockedVoiceTrial.Outcome?) : ListenResult
        data class Refused(val reason: String) : ListenResult
        data class Held(val reason: String) : ListenResult
        data object Cancelled : ListenResult
    }

    @SuppressLint("MissingPermission")
    private fun listenOnce(am: AudioManager?, recognizer: Recognizer): ListenResult {
        val chunkBytes = 3200 // 100 ms of 16 kHz mono 16-bit PCM
        val minBuf = AudioRecord.getMinBufferSize(
            MicHub.RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return ListenResult.Refused("mic buffer unavailable")

        val rec = try {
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
            return ListenResult.Refused("permission refused")
        } catch (_: Throwable) {
            return ListenResult.Refused("mic open failed")
        }

        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            return ListenResult.Refused("mic not initialized")
        }

        try {
            rec.startRecording()
        } catch (_: IllegalStateException) {
            runCatching { rec.release() }
            return ListenResult.Refused("mic start refused")
        }

        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
            return ListenResult.Refused("mic did not start recording")
        }

        val buf = ByteArray(chunkBytes)
        val startMs = System.currentTimeMillis()
        val deadlineMs = startMs + LockedVoiceTrial.LISTEN_WINDOW_MS
        var checkedSilence = false
        var sawBytes = false
        var matched: LockedVoiceTrial.Outcome? = null

        try {
            while (System.currentTimeMillis() < deadlineMs) {
                if (cancelled || Thread.currentThread().isInterrupted) return ListenResult.Cancelled
                val holdNow = LockedVoiceTrialRunner.currentHoldReason(this)
                if (holdNow != null) return ListenResult.Held(holdNow)

                val n = rec.read(buf, 0, buf.size)
                if (n < 0) return ListenResult.Refused("mic read failed ($n)")
                if (n == 0) continue
                sawBytes = true

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !checkedSilence && System.currentTimeMillis() - startMs >= 500L) {
                    checkedSilence = true
                    val silenced = am?.activeRecordingConfigurations?.any {
                        it.clientAudioSessionId == rec.audioSessionId && it.isClientSilenced
                    } == true
                    if (silenced) return ListenResult.Refused("mic silenced by Android")
                }

                if (recognizer.acceptWaveForm(buf, n)) {
                    // Never log or persist raw Vosk text; keep only yes/no/later.
                    val parsed = LockedVoiceTrial.parseAnswer(JSONObject(recognizer.result).optString("text"))
                    if (parsed != null) {
                        matched = parsed
                        break
                    }
                }
            }
            if (matched == null && !sawBytes) {
                return ListenResult.Refused("no audio received")
            }
            if (matched == null) {
                matched = LockedVoiceTrial.parseAnswer(JSONObject(recognizer.finalResult).optString("text"))
            }
            return ListenResult.Done(matched)
        } catch (_: Throwable) {
            return ListenResult.Refused("mic read error")
        } finally {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
    }

    private fun holdActiveListenerOnMain(hold: Boolean): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            ActiveModeService.holdListener(hold)
            return true
        }
        val latch = CountDownLatch(1)
        main.post {
            ActiveModeService.holdListener(hold)
            latch.countDown()
        }
        return try {
            latch.await(500L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            false
        }
    }

    private fun updateNotification(text: String) {
        try {
            getSystemService(NotificationManager::class.java)?.notify(
                LockedVoiceTrialRunner.ONGOING_NOTIF_ID,
                LockedVoiceTrialRunner.ongoingNotification(this, plannedAtMs, textOverride = text),
            )
        } catch (_: SecurityException) {
        }
    }

    companion object {
        private const val TAG = "TrialT1Svc"
        private const val WAKE_LOCK_TIMEOUT_MS = 90_000L
        private val lock = Any()
        private var instanceRef: WeakReference<LockedVoiceTrialService>? = null

        fun activeInstance(): LockedVoiceTrialService? = synchronized(lock) { instanceRef?.get() }

        fun cancelRunning(context: Context) {
            val svc = activeInstance()
            if (svc != null) {
                svc.cancelled = true
                svc.stopExchange()
            }
            context.applicationContext.stopService(Intent(context.applicationContext, LockedVoiceTrialService::class.java))
        }

        fun stopIfIdle(context: Context) {
            val svc = activeInstance()
            if (svc != null && svc.runningExchange.get()) return
            context.applicationContext.stopService(Intent(context.applicationContext, LockedVoiceTrialService::class.java))
        }

        fun stopForPayment(context: Context) {
            val svc = activeInstance()
            if (svc != null) {
                svc.cancelled = true
                svc.stopExchange()
            }
            context.applicationContext.stopService(Intent(context.applicationContext, LockedVoiceTrialService::class.java))
        }
    }
}
