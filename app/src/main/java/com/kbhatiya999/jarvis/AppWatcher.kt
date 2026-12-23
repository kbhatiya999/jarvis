package com.kbhatiya999.jarvis

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager

/**
 * Tells active mode whenever a different app comes to the foreground, and notifies memory when interactive & unlocked (42/1.1).
 * 50/1.1 Runs inside Jarvis's single unified Accessibility service ([GeminiAccountWatcher]).
 */
internal object AppWatcher {
    private const val UNLOCK_CHECK_INTERVAL_MS = 30_000L
    private var lastPackage: String? = null
    /** T118: the app in front as last seen, null before anything was seen. */
    @Volatile var front: String? = null
        private set
    private var lastUnlockCheckAt = 0L

    fun onWindowStateChanged(context: Context, event: AccessibilityEvent) {
        if (AndroidPlatform.paymentOn(context)) return // 107/1.1 Payment mode: nothing is read
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        // 42/1.1 First morning interaction while unlocked triggers the morning check-in even in Notification mode or after a service kill.
        checkMorningUnlock(context)
        val pkg = event.packageName?.toString() ?: return
        if (pkg == context.packageName) front = pkg
        if (pkg in overlays(context)) return // keyboard, status bar, Jarvis: not "opening an app"
        front = pkg
        if (pkg == lastPackage) return
        lastPackage = pkg
        ReminderCard.onFrontAppChanged(context, pkg)
        if (pkg == homePackage(context)) return // going home doesn't count, but reopening an app after it does
        ActiveModeService.onAppOpened(pkg)
    }

    private fun checkMorningUnlock(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (lastUnlockCheckAt != 0L && now - lastUnlockCheckAt < UNLOCK_CHECK_INTERVAL_MS) return
        val km = context.getSystemService(KeyguardManager::class.java) ?: return
        val pm = context.getSystemService(PowerManager::class.java) ?: return
        if (km.isKeyguardLocked || !pm.isInteractive) return
        lastUnlockCheckAt = now
        AndroidPlatform.jarvis(context).memory.onUnlocked()
    }

    private fun overlays(context: Context): Set<String> {
        val imm = context.getSystemService(InputMethodManager::class.java)
        val keyboards = imm?.enabledInputMethodList?.map { it.packageName }.orEmpty()
        return keyboards.toSet() + setOf(context.packageName, "com.android.systemui", "android")
    }

    private fun homePackage(context: Context): String? {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.resolveActivity(home, 0)?.activityInfo?.packageName
    }

    fun isEnabled(context: Context): Boolean = GeminiAccountWatcher.isEnabled(context)
}
