package com.kbhatiya999.jarvis

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings.Secure
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager

/** Tells active mode whenever a different app comes to the foreground, and notifies memory when interactive & unlocked (42/1.1). */
class AppWatcher : AccessibilityService() {
    private var lastPackage: String? = null
    private var lastUnlockCheckAt = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        // 42/1.1 First morning interaction while unlocked triggers the morning check-in even in Notification mode or after a service kill.
        checkMorningUnlock()
        val pkg = event.packageName?.toString() ?: return
        if (pkg in overlays()) return // keyboard, status bar, Jarvis: not "opening an app"
        if (pkg == lastPackage) return
        lastPackage = pkg
        if (pkg == homePackage()) return // going home doesn't count, but reopening an app after it does
        ActiveModeService.onAppOpened(pkg)
    }

    private fun checkMorningUnlock() {
        val now = SystemClock.elapsedRealtime()
        if (lastUnlockCheckAt != 0L && now - lastUnlockCheckAt < UNLOCK_CHECK_INTERVAL_MS) return
        val km = getSystemService(KeyguardManager::class.java) ?: return
        val pm = getSystemService(PowerManager::class.java) ?: return
        if (km.isKeyguardLocked || !pm.isInteractive) return
        lastUnlockCheckAt = now
        AndroidPlatform.jarvis(this).memory.onUnlocked()
    }

    override fun onInterrupt() {}

    private fun overlays(): Set<String> {
        val imm = getSystemService(InputMethodManager::class.java)
        val keyboards = imm?.enabledInputMethodList?.map { it.packageName }.orEmpty()
        return keyboards.toSet() + setOf(packageName, "com.android.systemui", "android")
    }

    private fun homePackage(): String? {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(home, 0)?.activityInfo?.packageName
    }

    companion object {
        private const val UNLOCK_CHECK_INTERVAL_MS = 30_000L

        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, AppWatcher::class.java).flattenToString()
            val enabled = Secure.getString(context.contentResolver, Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return enabled.split(':').any { it.equals(me, ignoreCase = true) }
        }
    }
}
