package com.kbhatiya999.jarvis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 72/1.3 Observed Accessibility service state for UI, tile, dot, and notifications. */
sealed interface A11yUi {
    data object On : A11yUi
    data class Off(val sinceMs: Long, val sinceBoot: Boolean = false) : A11yUi
    data class Pending(val sinceMs: Long) : A11yUi
    data object StuckOn : A11yUi
}

/**
 * 72/1.3, 72/1.4, 72/1.7, 72/1.9 Process-level holder observing `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`
 * via a `ContentObserver` on the application context. Source of truth for Accessibility ON/OFF state.
 */
internal object A11yState {
    private const val PREFS = "jarvis_a11y_indicator"
    private const val KEY_OFF_SINCE = "a11y_off_since"
    private const val KEY_OFF_SINCE_BOOT = "a11y_off_since_boot"
    private const val KEY_SNOOZE_UNTIL = "a11y_snooze_until"
    private const val KEY_HEADSUP_COUNT = "a11y_headsup_count"
    private const val KEY_USER_PRESENT_HEADSUP_AT = "a11y_last_user_present_headsup_at"
    private const val KEY_ALARM_AT = "a11y_next_alarm_at"
    private const val KEY_OVERLAY_ASKED = "a11y_overlay_asked"
    private const val KEY_OVERLAY_PENDING = "a11y_overlay_prompt_pending"
    private const val KEY_LAST_ENABLED = "a11y_last_enabled"
    private const val PENDING_TIMEOUT_MS = 3_000L

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow<A11yUi>(A11yUi.On)
    val state: StateFlow<A11yUi> = _state.asStateFlow()

    private var composeState by mutableStateOf<A11yUi>(A11yUi.On)
    val current: A11yUi get() = composeState

    var showOverlayPrompt by mutableStateOf(false)
        private set

    @Volatile private var appContext: Context? = null
    @Volatile private var initialized = false

    private val pendingTimeout = Runnable {
        val app = appContext ?: return@Runnable
        if (GeminiAccountWatcher.isEnabled(app)) {
            if (_state.value is A11yUi.Pending) {
                publish(A11yUi.StuckOn)
                A11yFloatingDot.sync(app, A11yUi.StuckOn)
                GeminiAccountWatcher.refreshTile(app)
            }
        } else {
            reconcile(app)
        }
    }

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            appContext?.let { reconcile(it) }
        }
    }

    // 72/1.6 Dynamic unlock receiver: at most one heads-up per 30 min while OFF past 10 min.
    private val userPresentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action != Intent.ACTION_USER_PRESENT) return
            reconcile(context)
            A11yReminders.onUserPresent(context)
        }
    }

    /** 72/1.3, 72/1.8 Registers the ContentObserver and unlock receiver once per process and syncs initial state. */
    fun init(context: Context) {
        val app = context.applicationContext
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            appContext = app
            try {
                val uri = AndroidSettings.Secure.getUriFor(AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                app.contentResolver.registerContentObserver(uri, false, observer)
            } catch (_: Exception) {
            }
            try {
                ContextCompat.registerReceiver(
                    app,
                    userPresentReceiver,
                    IntentFilter(Intent.ACTION_USER_PRESENT),
                    ContextCompat.RECEIVER_EXPORTED,
                )
            } catch (_: Exception) {
            }
        }
        reconcile(app)
    }

    fun ensureInit(context: Context) {
        if (!initialized) init(context)
    }

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 72/1.9 Enters Pending while waiting up to 3s for OS confirmation; sets StuckOn if still enabled. */
    fun markPending(context: Context) {
        ensureInit(context)
        val app = context.applicationContext
        if (!GeminiAccountWatcher.isEnabled(app)) {
            reconcile(app)
            return
        }
        main.removeCallbacks(pendingTimeout)
        val pending = A11yUi.Pending(System.currentTimeMillis())
        publish(pending)
        A11yFloatingDot.sync(app, pending)
        GeminiAccountWatcher.refreshTile(app)
        main.postDelayed(pendingTimeout, PENDING_TIMEOUT_MS)
    }

    /** 72/1.3, 72/1.4 Called when `GeminiAccountWatcher.onServiceConnected` runs. */
    fun onServiceConnected(context: Context) {
        ensureInit(context)
        val app = context.applicationContext
        main.removeCallbacks(pendingTimeout)
        val p = prefs(app)
        val wasOff = !p.getBoolean(KEY_LAST_ENABLED, false) || _state.value is A11yUi.Off
        clearOffEpisode(p)
        maybeQueueOverlayPrompt(app, p, wasOff)
        p.edit().putBoolean(KEY_LAST_ENABLED, true).apply()
        publish(A11yUi.On)
        A11yReminders.cancelAll(app)
        GeminiAccountWatcher.showActiveNotification(app)
        A11yFloatingDot.sync(app, A11yUi.On)
        GeminiAccountWatcher.refreshTile(app)
    }

    /** 72/1.4, 72/1.8 Called when `GeminiAccountWatcher` stops (`onUnbind`/`onDestroy`). */
    fun onServiceStopped(context: Context) {
        ensureInit(context)
        val app = context.applicationContext
        main.removeCallbacks(pendingTimeout)
        val p = prefs(app)
        val (sinceMs, sinceBoot) = ensureOffStamp(p, useBootTimeIfMissing = false)
        p.edit().putBoolean(KEY_LAST_ENABLED, false).apply()
        val off = A11yUi.Off(sinceMs, sinceBoot)
        publish(off)
        GeminiAccountWatcher.cancelActiveNotification(app)
        A11yReminders.postStandingOff(app, sinceMs, sinceBoot)
        A11yReminders.scheduleNext(app, sinceMs, force = true)
        A11yFloatingDot.sync(app, off)
        GeminiAccountWatcher.refreshTile(app)
    }

    /** 72/1.8 Called after BOOT_COMPLETED or MY_PACKAGE_REPLACED. */
    fun onBootOrReplace(context: Context) {
        ensureInit(context)
        val app = context.applicationContext
        if (GeminiAccountWatcher.isEnabled(app)) {
            reconcile(app)
            return
        }
        main.removeCallbacks(pendingTimeout)
        val p = prefs(app)
        val (sinceMs, sinceBoot) = ensureOffStamp(p, useBootTimeIfMissing = true)
        p.edit().putBoolean(KEY_LAST_ENABLED, false).apply()
        val off = A11yUi.Off(sinceMs, sinceBoot)
        publish(off)
        GeminiAccountWatcher.cancelActiveNotification(app)
        A11yReminders.postStandingOff(app, sinceMs, sinceBoot)
        A11yReminders.scheduleNext(app, sinceMs, force = true)
        A11yFloatingDot.sync(app, off)
        GeminiAccountWatcher.refreshTile(app)
    }

    /** 72/1.3 Re-reads `ENABLED_ACCESSIBILITY_SERVICES` and reconciles UI state, notifications, tile, dot, and alarms. */
    fun reconcile(context: Context) {
        ensureInit(context)
        val app = context.applicationContext
        val p = prefs(app)
        val enabled = GeminiAccountWatcher.isEnabled(app)
        if (enabled) {
            // 72/1.9 While turning off or stuck on, never silently revert to On before observer confirms Off.
            val cur = _state.value
            if (cur is A11yUi.Pending || cur is A11yUi.StuckOn) {
                A11yFloatingDot.sync(app, cur)
                GeminiAccountWatcher.refreshTile(app)
                return
            }
            val wasOff = !p.getBoolean(KEY_LAST_ENABLED, false) || cur is A11yUi.Off
            clearOffEpisode(p)
            maybeQueueOverlayPrompt(app, p, wasOff)
            p.edit().putBoolean(KEY_LAST_ENABLED, true).apply()
            publish(A11yUi.On)
            A11yReminders.cancelAll(app)
            GeminiAccountWatcher.showActiveNotification(app)
            A11yFloatingDot.sync(app, A11yUi.On)
            GeminiAccountWatcher.refreshTile(app)
        } else {
            main.removeCallbacks(pendingTimeout)
            val hadNoStamp = p.getLong(KEY_OFF_SINCE, 0L) <= 0L
            val fromPending = _state.value is A11yUi.Pending || _state.value is A11yUi.StuckOn
            val (sinceMs, sinceBoot) = ensureOffStamp(p, useBootTimeIfMissing = !fromPending)
            p.edit().putBoolean(KEY_LAST_ENABLED, false).apply()
            val off = A11yUi.Off(sinceMs, sinceBoot)
            publish(off)
            GeminiAccountWatcher.cancelActiveNotification(app)
            A11yReminders.postStandingOff(app, sinceMs, sinceBoot)
            A11yReminders.scheduleNext(app, sinceMs, force = hadNoStamp || fromPending)
            A11yFloatingDot.sync(app, off)
            GeminiAccountWatcher.refreshTile(app)
        }
    }

    /** Returns an `A11yUi.Off` snapshot for `onDestroy` dot sync. */
    fun offSnapshot(context: Context): A11yUi.Off {
        val p = prefs(context)
        val since = p.getLong(KEY_OFF_SINCE, 0L).takeIf { it > 0L } ?: System.currentTimeMillis()
        return A11yUi.Off(since, p.getBoolean(KEY_OFF_SINCE_BOOT, false))
    }

    /** 72/1.7 Called from `MainActivity.onResume` to surface the one-time overlay prompt if queued. */
    fun onMainResumed(context: Context) {
        reconcile(context)
        val app = context.applicationContext
        val p = prefs(app)
        if (AndroidSettings.canDrawOverlays(app)) {
            if (!p.getBoolean(KEY_OVERLAY_ASKED, false) || p.getBoolean(KEY_OVERLAY_PENDING, false)) {
                p.edit().putBoolean(KEY_OVERLAY_ASKED, true).putBoolean(KEY_OVERLAY_PENDING, false).apply()
            }
            updateShowOverlayPrompt(false)
            return
        }
        val shouldShow = p.getBoolean(KEY_OVERLAY_PENDING, false) && !p.getBoolean(KEY_OVERLAY_ASKED, false)
        updateShowOverlayPrompt(shouldShow)
    }

    /** 72/1.7 Permanently dismisses the one-time overlay permission prompt. */
    fun dismissOverlayPrompt(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_OVERLAY_ASKED, true)
            .putBoolean(KEY_OVERLAY_PENDING, false)
            .apply()
        updateShowOverlayPrompt(false)
    }

    internal fun snoozeUntil(context: Context): Long = prefs(context).getLong(KEY_SNOOZE_UNTIL, 0L)

    internal fun setSnoozeUntil(context: Context, untilMs: Long) {
        prefs(context).edit().putLong(KEY_SNOOZE_UNTIL, untilMs).apply()
    }

    internal fun headsupCount(context: Context): Int = prefs(context).getInt(KEY_HEADSUP_COUNT, 0)

    internal fun incrementHeadsupCount(context: Context) {
        val p = prefs(context)
        p.edit().putInt(KEY_HEADSUP_COUNT, p.getInt(KEY_HEADSUP_COUNT, 0) + 1).apply()
    }

    internal fun lastUserPresentHeadsupAt(context: Context): Long =
        prefs(context).getLong(KEY_USER_PRESENT_HEADSUP_AT, 0L)

    internal fun setLastUserPresentHeadsupAt(context: Context, atMs: Long) {
        prefs(context).edit().putLong(KEY_USER_PRESENT_HEADSUP_AT, atMs).apply()
    }

    internal fun nextAlarmAt(context: Context): Long = prefs(context).getLong(KEY_ALARM_AT, 0L)

    internal fun setNextAlarmAt(context: Context, atMs: Long) {
        prefs(context).edit().putLong(KEY_ALARM_AT, atMs).apply()
    }

    private fun ensureOffStamp(p: SharedPreferences, useBootTimeIfMissing: Boolean): Pair<Long, Boolean> {
        val existing = p.getLong(KEY_OFF_SINCE, 0L)
        if (existing > 0L) {
            return existing to p.getBoolean(KEY_OFF_SINCE_BOOT, false)
        }
        val now = System.currentTimeMillis()
        val stamp = if (useBootTimeIfMissing) (now - SystemClock.elapsedRealtime()).coerceAtLeast(1L) else now
        p.edit()
            .putLong(KEY_OFF_SINCE, stamp)
            .putBoolean(KEY_OFF_SINCE_BOOT, useBootTimeIfMissing)
            .putInt(KEY_HEADSUP_COUNT, 0)
            .putLong(KEY_SNOOZE_UNTIL, 0L)
            .putLong(KEY_USER_PRESENT_HEADSUP_AT, 0L)
            .apply()
        return stamp to useBootTimeIfMissing
    }

    private fun clearOffEpisode(p: SharedPreferences) {
        p.edit()
            .remove(KEY_OFF_SINCE)
            .remove(KEY_OFF_SINCE_BOOT)
            .remove(KEY_SNOOZE_UNTIL)
            .remove(KEY_HEADSUP_COUNT)
            .remove(KEY_USER_PRESENT_HEADSUP_AT)
            .remove(KEY_ALARM_AT)
            .apply()
    }

    private fun maybeQueueOverlayPrompt(app: Context, p: SharedPreferences, wasOff: Boolean) {
        if (p.getBoolean(KEY_OVERLAY_ASKED, false)) return
        if (AndroidSettings.canDrawOverlays(app)) {
            p.edit().putBoolean(KEY_OVERLAY_ASKED, true).putBoolean(KEY_OVERLAY_PENDING, false).apply()
            return
        }
        if (wasOff) {
            p.edit().putBoolean(KEY_OVERLAY_PENDING, true).apply()
        }
    }

    private fun publish(next: A11yUi) {
        _state.value = next
        if (Looper.myLooper() == Looper.getMainLooper()) {
            composeState = next
        } else {
            main.post { composeState = next }
        }
    }

    private fun updateShowOverlayPrompt(show: Boolean) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            showOverlayPrompt = show
        } else {
            main.post { showOverlayPrompt = show }
        }
    }
}

/** 72/1.3 Observe the current Accessibility state (`On`, `Off`, `Pending`, `StuckOn`) in Compose. */
@Composable
internal fun rememberA11yUi(): A11yUi {
    A11yState.ensureInit(LocalContext.current)
    return A11yState.current
}

/** 72/1.3 Convenience helper: true unless confirmed `Off` (stays true while `Pending` or `StuckOn`). */
@Composable
internal fun rememberA11yOn(): Boolean = rememberA11yUi() !is A11yUi.Off
