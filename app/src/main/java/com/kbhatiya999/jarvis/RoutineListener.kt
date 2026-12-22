package com.kbhatiya999.jarvis

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.RoutineTrigger
import com.kbhatiya999.jarvis.core.RoutineWake
import com.kbhatiya999.jarvis.core.WakeOutcome
import androidx.core.app.NotificationManagerCompat

/**
 * Wakes Jarvis from a Google Home routine, so "Hey Google, hey Jarvis" works on the lock screen (Gemini won't
 * open apps while locked, but it runs routines). The routine's action sends a notification "Hey Jarvis" to the
 * phone; this sees it, removes it and wakes Jarvis like the spoken phrase. It only looks at notifications from
 * Google apps, and only acts on that one; nothing is stored or sent anywhere.
 */
class RoutineListener : NotificationListenerService() {
    override fun onListenerConnected() {
        connected = true
        JarvisLog.i(TAG, "notification listener connected")
    }

    override fun onListenerDisconnected() {
        connected = false
        JarvisLog.w(TAG, "notification listener disconnected by the system: asking to reconnect")
        try { requestRebind(component(this)) } catch (e: Exception) { JarvisLog.w(TAG, "rebind failed", e) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (AndroidPlatform.paymentOn(this)) return // 107/1.1 Payment mode: nothing is read
        if (sbn.packageName == packageName) {
            // Jarvis's own notifications never wake it (its status line says "Say "Jarvis wake up""). Only the
            // self-check's test, known by its id, counts: it proves we can see notifications, and wakes nothing.
            if (sbn.id == SelfCheck.TEST_ID) {
                try { cancelNotification(sbn.key) } catch (e: Exception) { }
                testSeenAt = System.currentTimeMillis()
                JarvisLog.i(TAG, "self-check test notification seen")
            }
            return
        }
        val text = allText(sbn.notification ?: return)
        val google = RoutineTrigger.isGoogle(sbn.packageName)
        // What arrived from Google (the app and whether it matched; never the text): shows where a routine posts.
        if (google) JarvisLog.i(TAG, "Notification from ${sbn.packageName}: ${if (isTrigger(text)) "matches" else "no match"}")
        val outcome = RoutineWake.classify(sbn.packageName, text, ActiveModeService.running)
        if (outcome == WakeOutcome.NO_MATCH) {
            if (RoutineWake.worthLogging(sbn.packageName, outcome)) RoutineWakeStore.record(this, sbn.packageName, outcome)
            return
        }
        if (outcome == WakeOutcome.NOT_GOOGLE) {
            JarvisLog.i(TAG, "Ignoring a \"Jarvis wake up\" notification from ${sbn.packageName}")
            RoutineWakeStore.record(this, sbn.packageName, outcome)
            return
        }
        JarvisLog.i(TAG, "Routine trigger from ${sbn.packageName}")
        try { cancelNotification(sbn.key) } catch (e: Exception) { }
        val now = System.currentTimeMillis()
        if (now - lastWake < DEDUPE_MS) return // the same routine can post twice (phone + watch, updates)
        lastWake = now
        RoutineWakeStore.record(this, sbn.packageName, outcome)
        if (outcome == WakeOutcome.WOKE) ActiveModeService.wake(this, fromRoutine = true)
        else ActiveModeService.notifyAsleep(this) // 27/1.1: it used to log "Active mode is off: nothing to wake" and drop the wake silently
    }

    companion object {
        private const val TAG = "Routine"
        private const val DEDUPE_MS = 5_000L
        private var lastWake = 0L

        /** True while the system keeps this listener connected (some phones drop it in the background). */
        @Volatile var connected = false
            private set

        /** When the self-check's own test notification was last seen by the listener (0 = never). */
        @Volatile var testSeenAt = 0L
            private set

        /** Every piece of text a notification can carry (Google Home may use any of these styles). */
        private fun allText(n: Notification): String {
            val e = n.extras
            val parts = mutableListOf<CharSequence?>(n.tickerText)
            for (key in listOf(
                Notification.EXTRA_TITLE, Notification.EXTRA_TITLE_BIG, Notification.EXTRA_TEXT,
                Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_INFO_TEXT,
                Notification.EXTRA_SUMMARY_TEXT,
            )) parts += e?.getCharSequence(key)
            e?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.let { parts += it }
            @Suppress("DEPRECATION")
            e?.getParcelableArray(Notification.EXTRA_MESSAGES)?.forEach { m ->
                (m as? android.os.Bundle)?.getCharSequence("text")?.let { parts += it }
            }
            return parts.filterNotNull().joinToString(" ").lowercase()
        }

        /** "Hey Jarvis" (what the routine says after "Hey Google"), and the earlier "Jarvis wake up". */
        fun isTrigger(text: String): Boolean = com.kbhatiya999.jarvis.core.RoutineTrigger.matches(text)

        fun hasAccess(context: Context) =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        fun component(context: Context) = ComponentName(context, RoutineListener::class.java)
    }
}
