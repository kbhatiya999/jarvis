package com.kbhatiya999.jarvis

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.domain.KeptPlan
import java.lang.ref.WeakReference

/**
 * D-139 (145/40.99): Short foreground service (`mediaPlayback`) that rings a "Must not miss"
 * plan alarm for at most [KeptPlan.ALARM_RING_DURATION_MS] (~60 s), then stops and hands back
 * to a silent [Notices.QUIET] notification. Paired with a second exact alarm (`PREFIX_ALARM_STOP`)
 * at +60 s so the one-minute stop holds even if the OS interrupts this service.
 *
 * Uses alarm-attributed vibration (`VIBRATE` permission + `VibrationAttributes.USAGE_ALARM` on
 * API 33+, `AudioAttributes.USAGE_ALARM` on API 26–32). Stops immediately on Do Not Disturb,
 * a phone call, car mode/driving, Payment mode, silence, quiet hours, Done, Later, Stop reminder,
 * swipe, delete, editing the plan, or opening the app from the notification.
 */
class PlanAlarmService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var itemId: String? = null
    private var notifId: Int = 0
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var dndReceiver: BroadcastReceiver? = null
    private var stopped = false

    private val timeoutRunnable = Runnable {
        finishToQuiet(quietReason = null)
    }

    private val envCheckRunnable = object : Runnable {
        override fun run() {
            if (stopped || itemId == null) return
            val env = GeminiCoachAlarms.readEnvironment(this@PlanAlarmService)
            if (KeptPlan.shouldDefer(env) || KeptPlan.shouldStayQuiet(env)) {
                finishToQuiet(quietReason = KeptPlan.quietReason(env))
            } else {
                main.postDelayed(this, 1_000L)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        synchronized(lock) { instance = WeakReference(this) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val targetId = intent?.getStringExtra(EXTRA_ITEM_ID)?.takeIf { it.isNotBlank() }
        val targetNotifId = intent?.getIntExtra(EXTRA_NOTIF_ID, 0)?.takeIf { it != 0 }
            ?: targetId?.let { GeminiCoachAlarms.notifIdOf(it) }
            ?: FALLBACK_NOTIF_ID
        val action = intent?.action

        // Always call startForeground() promptly before any early return on Android 12+.
        val fgNotification = targetId?.let {
            GeminiCoachAlarms.buildAlarmForegroundNotification(this, it, targetNotifId)
        } ?: GeminiCoachAlarms.buildFallbackForegroundNotification(this)

        val fgStarted = try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, targetNotifId, fgNotification, type)
            true
        } catch (e: Exception) {
            JarvisLog.w(TAG, "Cannot start PlanAlarmService foreground", e)
            false
        }

        if (targetId == null || action == ACTION_STOP_SILENT) {
            stopResources(finishActivity = true)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (action == ACTION_STOP_TO_QUIET) {
            itemId = targetId
            notifId = targetNotifId
            finishToQuiet(intent.getStringExtra(EXTRA_QUIET_REASON))
            return START_NOT_STICKY
        }

        // Stop any previous ring before starting this one.
        stopResources(finishActivity = false)
        stopped = false
        itemId = targetId
        notifId = targetNotifId
        synchronized(lock) {
            activeItemId = targetId
            instance = WeakReference(this)
        }

        val env = GeminiCoachAlarms.readEnvironment(this)
        if (!fgStarted || KeptPlan.shouldDefer(env) || KeptPlan.shouldStayQuiet(env)) {
            val reason = KeptPlan.quietReason(env)
            stopResources(finishActivity = true)
            if (fgStarted) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            GeminiCoachAlarms.postQuietNotification(this, targetId, targetNotifId, reason)
            stopSelf()
            return START_NOT_STICKY
        }

        // Short partial wakelock to keep the 60 s timer alive with screen off.
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:plan_alarm_fgs")?.apply {
                setReferenceCounted(false)
                acquire(KeptPlan.ALARM_RING_DURATION_MS + 5_000L)
            }
        }

        // Immediately silence if Do Not Disturb turns on while ringing.
        runCatching {
            val rx = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val fresh = GeminiCoachAlarms.readEnvironment(this@PlanAlarmService)
                    if (KeptPlan.shouldStayQuiet(fresh) || KeptPlan.shouldDefer(fresh)) {
                        finishToQuiet(KeptPlan.quietReason(fresh))
                    }
                }
            }
            ContextCompat.registerReceiver(
                this,
                rx,
                IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            dndReceiver = rx
        }

        startSound(targetId)
        startVibration(targetId)

        main.postDelayed(timeoutRunnable, KeptPlan.ALARM_RING_DURATION_MS)
        main.postDelayed(envCheckRunnable, 1_000L)
        return START_NOT_STICKY
    }

    private fun startSound(targetId: String) {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: return
        runCatching {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(this@PlanAlarmService, uri)
                isLooping = true
                setOnErrorListener { _, _, _ -> true }
                prepare()
                start()
            }
        }.onFailure {
            JarvisLog.w(TAG, "plan alarm sound failed for $targetId", it)
        }
    }

    private fun startVibration(targetId: String) {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            vibrator = vib
            if (vib == null || !vib.hasVibrator()) return
            val pattern = longArrayOf(0, 500, 300, 500, 600)
            val effect = VibrationEffect.createWaveform(pattern, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val vibAttrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vib.vibrate(effect, vibAttrs)
            } else {
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vib.vibrate(effect, audioAttrs)
            }
        }.onFailure {
            JarvisLog.w(TAG, "plan alarm vibration failed for $targetId", it)
        }
    }

    private fun finishSilent() {
        if (stopped) return
        stopped = true
        stopResources(finishActivity = true)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun finishToQuiet(quietReason: String?) {
        if (stopped) return
        stopped = true
        val targetId = itemId
        val targetNotifId = notifId
        if (targetId != null) GeminiCoachAlarms.cancelAlarmStop(this, targetId)
        stopResources(finishActivity = true)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (targetId != null) {
            val reason = quietReason ?: KeptPlan.quietReason(GeminiCoachAlarms.readEnvironment(this))
            GeminiCoachAlarms.postQuietNotification(this, targetId, targetNotifId, reason)
        }
        stopSelf()
    }

    private fun stopResources(finishActivity: Boolean) {
        main.removeCallbacks(timeoutRunnable)
        main.removeCallbacks(envCheckRunnable)
        val rx = dndReceiver
        dndReceiver = null
        if (rx != null) runCatching { unregisterReceiver(rx) }
        runCatching {
            player?.let {
                runCatching { if (it.isPlaying) it.stop() }
                it.release()
            }
        }
        player = null
        runCatching { vibrator?.cancel() }
        vibrator = null
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null

        val idToFinish = itemId
        val act: Activity?
        synchronized(lock) {
            if (activeItemId == idToFinish) activeItemId = null
            act = if (finishActivity && idToFinish != null && activityItemId == idToFinish) {
                activityRef?.get()
            } else {
                null
            }
        }
        if (act != null && !act.isFinishing) {
            runCatching { act.finish() }
        }
    }

    override fun onDestroy() {
        stopResources(finishActivity = false)
        synchronized(lock) {
            if (instance?.get() === this) instance = null
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PlanAlarmService"
        private const val FALLBACK_NOTIF_ID = 49110
        const val ACTION_START = "com.kbhatiya999.jarvis.action.PLAN_ALARM_START"
        const val ACTION_STOP_SILENT = "com.kbhatiya999.jarvis.action.PLAN_ALARM_STOP_SILENT"
        const val ACTION_STOP_TO_QUIET = "com.kbhatiya999.jarvis.action.PLAN_ALARM_STOP_QUIET"
        const val EXTRA_ITEM_ID = "plan_alarm_item_id"
        const val EXTRA_NOTIF_ID = "plan_alarm_notif_id"
        const val EXTRA_QUIET_REASON = "plan_alarm_quiet_reason"

        private val lock = Any()
        @Volatile private var activeItemId: String? = null
        private var instance: WeakReference<PlanAlarmService>? = null
        private var activityRef: WeakReference<Activity>? = null
        private var activityItemId: String? = null

        fun isActiveFor(itemId: String): Boolean = activeItemId == itemId

        fun attachActivity(activity: Activity, itemId: String?) {
            synchronized(lock) {
                activityRef = WeakReference(activity)
                activityItemId = itemId
            }
        }

        fun detachActivity(activity: Activity) {
            synchronized(lock) {
                if (activityRef?.get() === activity) {
                    activityRef = null
                    activityItemId = null
                }
            }
        }

        /** Starts the short foreground alarm service. Returns false if the OS blocked it. */
        fun start(context: Context, itemId: String, notifId: Int): Boolean {
            val app = context.applicationContext
            val intent = Intent(app, PlanAlarmService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_ITEM_ID, itemId)
                .putExtra(EXTRA_NOTIF_ID, notifId)
            return try {
                ContextCompat.startForegroundService(app, intent)
                true
            } catch (e: Exception) {
                JarvisLog.w(TAG, "startForegroundService failed for $itemId", e)
                false
            }
        }

        /** Stops ringing and removes the foreground service without reposting a quiet notification. */
        fun stopSilent(context: Context, itemId: String) {
            val app = context.applicationContext
            val svc: PlanAlarmService?
            val act: Activity?
            val matches: Boolean
            synchronized(lock) {
                matches = activeItemId == itemId || instance?.get()?.itemId == itemId
                svc = if (matches) instance?.get() else null
                act = if (activityItemId == itemId) activityRef?.get() else null
            }
            if (act != null && !act.isFinishing) {
                Handler(Looper.getMainLooper()).post { runCatching { act.finish() } }
            }
            if (svc != null) {
                Handler(Looper.getMainLooper()).post { svc.finishSilent() }
            } else if (matches) {
                runCatching { app.stopService(Intent(app, PlanAlarmService::class.java)) }
            }
        }

        /** Stops ringing and replaces the foreground service notification with a silent [Notices.QUIET] notice. */
        fun stopToQuiet(context: Context, itemId: String, notifId: Int, quietReason: String?) {
            val app = context.applicationContext
            val svc: PlanAlarmService?
            val act: Activity?
            val matches: Boolean
            synchronized(lock) {
                matches = activeItemId == itemId || instance?.get()?.itemId == itemId
                svc = if (matches) instance?.get() else null
                act = if (activityItemId == itemId) activityRef?.get() else null
            }
            if (act != null && !act.isFinishing) {
                Handler(Looper.getMainLooper()).post { runCatching { act.finish() } }
            }
            if (svc != null) {
                Handler(Looper.getMainLooper()).post { svc.finishToQuiet(quietReason) }
            } else {
                if (matches) runCatching { app.stopService(Intent(app, PlanAlarmService::class.java)) }
                val reason = quietReason ?: KeptPlan.quietReason(GeminiCoachAlarms.readEnvironment(app))
                GeminiCoachAlarms.postQuietNotification(app, itemId, notifId, reason)
            }
        }
    }
}
