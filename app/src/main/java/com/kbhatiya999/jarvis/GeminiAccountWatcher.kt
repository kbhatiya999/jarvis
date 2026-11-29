package com.kbhatiya999.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings.Secure
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.GeminiAccountCheck
import com.kbhatiya999.jarvis.core.memory.GeminiDrive
import com.kbhatiya999.jarvis.core.memory.GeminiDrive.Result
import com.kbhatiya999.jarvis.core.memory.GeminiDrive.Step

/**
 * The "Jarvis Gemini helper" (10/2.3, 11/3): after Jarvis opens the Gemini app it can switch to a Task chat, type the hand-off into the chat box (and press send, only when the person chose that), start Gemini
 * Live, and read which Google account the app is on. A run is started by [start] with its steps ([GeminiDrive.plan]) and lasts [GeminiAccountCheck.WINDOW_MS]; outside a run the service reads and does
 * nothing. It is limited to the Google app and the Gemini launcher package in its configuration (res/xml/gemini_account_watcher.xml). It works one screen at a time, finds things by their view id, label or text, and
 * says what it did: a step that could not be done is reported as such, never as done. The screen positions and ids come from one dump of the Gemini screen; **not seen working on a phone yet**.
 */
class GeminiAccountWatcher : AccessibilityService() {
    private class Run(val steps: ArrayDeque<Step>, val prompt: String?, val expected: String?, val until: Long) {
        val results = ArrayList<Result>()
        var stepSince = 0L
        var tapped = 0L
        var accountLine: String? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { step(); if (run != null) handler.postDelayed(this, TICK_MS) }
    }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { if (instance === this) instance = null; handler.removeCallbacks(tick); return super.onUnbind(intent) }
    override fun onAccessibilityEvent(event: AccessibilityEvent) { if (run != null) step() }
    override fun onInterrupt() {}

    private fun kick() { handler.removeCallbacks(tick); handler.post(tick) }

    private fun step() {
        val r = run ?: return
        val now = System.currentTimeMillis()
        if (now > r.until) { finish(r, timedOut = true); return }
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() !in PACKAGES) return
        val next = r.steps.firstOrNull() ?: run { finish(r, false); return }
        if (r.stepSince == 0L) r.stepSince = now
        var result = when (next) {
            Step.SWITCH_TASK -> switchToTask(root)
            Step.FILL -> fill(root, r.prompt.orEmpty())
            Step.SEND -> send(root)
            Step.LIVE -> live(root)
            Step.CHECK_ACCOUNT -> checkAccount(root, r, now)
        }
        if (result == null && now - r.stepSince > STEP_MS) result = Result(next, false, "timed out")
        if (result == null) return
        r.results += result
        r.steps.removeFirst()
        r.stepSince = 0
        if (next == Step.FILL && !result.ok) r.steps.remove(Step.SEND) // never press send on a chat that did not take the text
        if (r.steps.isEmpty()) finish(r, false)
    }

    private fun toolbar(root: AccessibilityNodeInfo) = root.findAccessibilityNodeInfosByViewId(TOOLBAR_ID).firstOrNull()
    private fun newChat(root: AccessibilityNodeInfo) = root.findAccessibilityNodeInfosByViewId(ZERO_STATE_ID).isNotEmpty()

    /** In a new chat, taps "Task". When a conversation is already open nothing is switched: the text goes into it (11/3.4). Null: not on the chat screen yet. */
    private fun switchToTask(root: AccessibilityNodeInfo): Result? {
        if (toolbar(root) == null) return null
        if (!newChat(root)) return Result(Step.SWITCH_TASK, true, "A chat was already open, so it went into that one.")
        val task = root.findAccessibilityNodeInfosByText("Task").firstOrNull { it.text?.toString() == "Task" } ?: return null
        return Result(Step.SWITCH_TASK, tap(task))
    }

    private fun inputField(root: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        root.findAccessibilityNodeInfosByViewId(INPUT_ID).firstOrNull() ?: editable(root, 0)

    private fun editable(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (n == null || depth > 40) return null
        if (n.isEditable) return n
        for (i in 0 until n.childCount) editable(n.getChild(i), depth + 1)?.let { return it }
        return null
    }

    /** Types [prompt] into the chat box (after what is already there, so a draft is never lost). Null: no field yet. */
    private fun fill(root: AccessibilityNodeInfo, prompt: String): Result? {
        val field = inputField(root) ?: return null
        val existing = if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
        val text = if (existing.isBlank()) prompt else existing + "\n" + prompt
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        val ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return Result(Step.FILL, ok, if (ok) "" else "the field did not take the text")
    }

    private fun send(root: AccessibilityNodeInfo): Result? {
        val button = root.findAccessibilityNodeInfosByText("Send").firstOrNull {
            (it.contentDescription ?: it.text)?.toString()?.trim()?.lowercase() in setOf("send", "send message", "send prompt")
        } ?: return null
        return Result(Step.SEND, tap(button))
    }

    private fun live(root: AccessibilityNodeInfo): Result? {
        if (toolbar(root) == null) return null
        val button = root.findAccessibilityNodeInfosByText("Gemini Live").firstOrNull() ?: return null
        return Result(Step.LIVE, tap(button))
    }

    /** First the picture at the toolbar's right end is tapped, then, once the account panel shows, its one email is read and Back closes it. */
    private fun checkAccount(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        if (r.tapped == 0L) {
            val bar = toolbar(root) ?: return null
            val rect = Rect().also { bar.getBoundsInScreen(it) }
            if (rect.width() <= 0 || rect.height() <= 0) return null
            r.tapped = now
            gesture(rect.right - 38f * resources.displayMetrics.density, rect.top + rect.height() * 0.75f)
            return null
        }
        val email = GeminiAccountCheck.emailIn(texts(root))
        if (email == null && now - r.tapped <= READ_MS) return null
        performGlobalAction(GLOBAL_ACTION_BACK)
        val verdict = GeminiAccountCheck.verdict(r.expected, email)
        JarvisLog.i("GeminiAccount", "checked: ${verdict::class.simpleName}") // the email itself stays out of the log
        r.accountLine = verdict.line
        return Result(Step.CHECK_ACCOUNT, email != null)
    }

    /** Every text on the screen, only to look for the one email; nothing else is kept. */
    private fun texts(root: AccessibilityNodeInfo): List<String> {
        val out = ArrayList<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40) return
            n.text?.toString()?.let { out += it }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out
    }

    /** Clicks [node] (or the nearest clickable parent); a Compose view with no click action is tapped at its middle. */
    private fun tap(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && depth < 5) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            n = n.parent; depth++
        }
        val r = Rect().also { node.getBoundsInScreen(it) }
        if (r.width() <= 0 || r.height() <= 0) return false
        return gesture(r.exactCenterX(), r.exactCenterY())
    }

    private fun gesture(x: Float, y: Float): Boolean {
        val stroke = GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, 60)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun finish(r: Run, timedOut: Boolean) {
        if (run === r) run = null
        handler.removeCallbacks(tick)
        val said = GeminiDrive.summary(r.results, r.accountLine)
        val line = when {
            said.isNotBlank() && !timedOut -> said
            said.isNotBlank() -> "$said I stopped waiting for the rest."
            timedOut -> "I could not reach the Gemini screen, so I did nothing."
            else -> return
        }
        say(this, line)
    }

    companion object {
        private val PACKAGES = setOf("com.google.android.googlequicksearchbox", "com.google.android.apps.bard")
        private const val TOOLBAR_ID = "com.google.android.googlequicksearchbox:id/assistant_robin_chat_compose_toolbar"
        private const val ZERO_STATE_ID = "com.google.android.googlequicksearchbox:id/assistant_robin_zero_state_content_sheet"
        private const val INPUT_ID = "com.google.android.googlequicksearchbox:id/assistant_robin_input_collapsed_text_half_sheet"
        private const val STEP_MS = 9_000L
        private const val READ_MS = 6_000L
        private const val TICK_MS = 500L
        private const val CHANNEL = "gemini-account"
        @Volatile private var run: Run? = null
        @Volatile private var instance: GeminiAccountWatcher? = null

        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, GeminiAccountWatcher::class.java).flattenToString()
            val enabled = Secure.getString(context.contentResolver, Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return enabled.split(':').any { it.equals(me, ignoreCase = true) }
        }

        /**
         * Starts a run: [steps] in order for [GeminiAccountCheck.WINDOW_MS], typing [prompt] when a step needs it, comparing the account with [email] when it checks. Returns false when the service is
         * off (the person turns it on in Accessibility settings); nothing is read or done then.
         */
        fun start(context: Context, steps: List<Step>, prompt: String?, email: String?): Boolean {
            if (steps.isEmpty() || !isEnabled(context)) return false
            run = Run(ArrayDeque(steps), prompt, email, System.currentTimeMillis() + GeminiAccountCheck.WINDOW_MS)
            instance?.kick()
            return true
        }

        private fun say(context: Context, text: String) {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Gemini helper", NotificationManager.IMPORTANCE_DEFAULT))
            nm.notify(8, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle("Gemini")
                .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).build())
        }
    }
}
