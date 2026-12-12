package com.kbhatiya999.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

/**
 * 71b: State-driven Google Home UI-tree automator (`com.google.android.apps.chromecast.app`) using
 * Jarvis's AccessibilityService. Configures a Personal Routine with a non-persona starter
 * (`"Activate listener"` default, editable) -> `"Open app" -> Jarvis` (or `"Notify" -> "Hey Jarvis"` fallback).
 */
internal object GoogleHomeRoutineSetupAutomator {
    private const val HOME_PKG = "com.google.android.apps.chromecast.app"
    private const val TIMEOUT_MS = 90_000L
    private const val STEP_DEBOUNCE_MS = 700L

    @Volatile
    var pendingGoogleHomeWakeSetup: Boolean = false
        private set

    private var deadlineMs: Long = 0L
    private var lastActionMs: Long = 0L
    private var starterPhrase: String = "Activate listener"
    private var injectedStarter: Boolean = false
    private var injectedNotify: Boolean = false
    private var clickedSaveAtMs: Long = 0L
    private var starterDone: Boolean = false
    private var actionDone: Boolean = false
    private val main = Handler(Looper.getMainLooper())
    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!pendingGoogleHomeWakeSetup) return
            val service = GeminiAccountWatcher.activeInstance()
            if (service != null) step(service)
            if (pendingGoogleHomeWakeSetup) main.postDelayed(this, STEP_DEBOUNCE_MS)
        }
    }

    fun start(context: Context, phrase: String = "Activate listener"): Boolean {
        if (!GeminiAccountWatcher.isEnabled(context)) {
            context.startActivity(
                Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return false
        }
        val launch = context.packageManager.getLaunchIntentForPackage(HOME_PKG) ?: return false
        starterPhrase = phrase.trim().ifEmpty { "Activate listener" }
        injectedStarter = false
        injectedNotify = false
        clickedSaveAtMs = 0L
        starterDone = false
        actionDone = false
        lastActionMs = 0L
        deadlineMs = System.currentTimeMillis() + TIMEOUT_MS
        pendingGoogleHomeWakeSetup = true
        GeminiAccountWatcher.setHomeSetupActive(true)
        GeminiAccountWatcher.postHomeSetupNotification(context)
        main.removeCallbacks(pollRunnable)
        main.postDelayed(pollRunnable, STEP_DEBOUNCE_MS)
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return true
    }

    fun cancel(context: Context? = null) {
        pendingGoogleHomeWakeSetup = false
        injectedStarter = false
        injectedNotify = false
        clickedSaveAtMs = 0L
        starterDone = false
        actionDone = false
        main.removeCallbacks(pollRunnable)
        GeminiAccountWatcher.setHomeSetupActive(false)
        if (context != null) GeminiAccountWatcher.cancelHomeSetupNotification(context)
    }

    fun onAccessibilityEvent(service: AccessibilityService, event: AccessibilityEvent) {
        if (!pendingGoogleHomeWakeSetup) return
        if (event.packageName?.toString() != HOME_PKG) return
        step(service)
    }

    private fun step(service: AccessibilityService) {
        if (!pendingGoogleHomeWakeSetup) return
        val now = System.currentTimeMillis()
        if (now > deadlineMs) {
            cancel(service)
            main.post { Toast.makeText(service, "Google Home auto-setup timed out", Toast.LENGTH_SHORT).show() }
            return
        }
        if (now - lastActionMs < STEP_DEBOUNCE_MS) return
        val root = service.rootInActiveWindow ?: return
        if (root.packageName?.toString() != HOME_PKG) return

        val screen = when {
            findNodeByTextOrDesc(root, "Edit name") != null -> "EditName"
            findNodeByTextOrDesc(root, "Edit starter") != null -> "EditStarter"
            findNodeByTextOrDesc(root, "Edit action") != null -> "EditAction"
            findNodeByTextOrDesc(root, "Close Add starter pop-up") != null -> "AddStarterPopup"
            findNodeByTextOrDesc(root, "Close Add action pop-up") != null -> "AddActionPopup"
            findNodeByTextOrDesc(root, "Starters") != null && findNodeByTextOrDesc(root, "Actions") != null -> "Editor"
            findNodeByTextOrDesc(root, "Link app or service") != null -> "PlusSheet"
            else -> "HomeLanding"
        }
        Log.i("HomeSetup", "screen=$screen clickedSave=$clickedSaveAtMs")

        if (clickedSaveAtMs > 0L) {
            if (screen != "Editor" && screen != "EditName") {
                cancel(service)
                main.post {
                    Toast.makeText(service, "Google Home wake routine configured", Toast.LENGTH_LONG).show()
                    service.startActivity(
                        Intent(service, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            } else if (now - clickedSaveAtMs >= 5_000L) {
                cancel(service)
                main.post { Toast.makeText(service, "Finished Google Home routine step", Toast.LENGTH_SHORT).show() }
            }
            return
        }

        val acted = when (screen) {
            "EditName" -> {
                val edit = findEditText(root)
                val cur = edit?.text?.toString().orEmpty()
                if (edit != null && !cur.startsWith(starterPhrase, ignoreCase = true)) {
                    setTextOrPaste(service, edit, starterPhrase)
                } else {
                    clickEnabled(service, root, "Done", "Save")
                }
            }

            // Screen 1: Edit starter ("'Hey Google'" text field + top-right Done)
            "EditStarter" -> {
                val edit = findEditText(root)
                val cur = edit?.text?.toString().orEmpty()
                if (edit != null && !cur.startsWith(starterPhrase, ignoreCase = true)) {
                    setTextOrPaste(service, edit, starterPhrase)
                } else {
                    if (clickEnabled(service, root, "Done", "Add starter")) {
                        starterDone = true
                        true
                    } else false
                }
            }

            // Screen 2: Edit action (Notify title -> "Hey Jarvis" or Open app -> "Jarvis")
            "EditAction" -> {
                val edit = findEditText(root)
                if (edit != null) {
                    val cur = edit.text?.toString().orEmpty()
                    if (!cur.startsWith("Hey Jarvis", ignoreCase = true)) {
                        setTextOrPaste(service, edit, "Hey Jarvis")
                    } else {
                        if (clickEnabled(service, root, "Done")) {
                            actionDone = true
                            true
                        } else false
                    }
                } else {
                    val jarvisNode = findNodeByTextOrDesc(root, "Jarvis")
                    if (jarvisNode != null && clickSelfOrGesture(service, jarvisNode)) {
                        actionDone = true
                        true
                    } else false
                }
            }

            // Screen 3: Add starter pop-up
            "AddStarterPopup" -> {
                if (starterDone) {
                    clickAny(service, root, "Close Add starter pop-up")
                } else {
                    clickAny(service, root, "When I say to my Assistant", "'Hey Google'")
                }
            }

            // Screen 4: Add action pop-up
            "AddActionPopup" -> {
                if (actionDone) {
                    clickAny(service, root, "Close Add action pop-up")
                } else {
                    clickAny(service, root, "Open app", "Notify")
                }
            }

            // Screen 5: Routine Editor (Add name + Starters + Actions + Save)
            "Editor" -> {
                when {
                    findNodeByTextOrDesc(root, "Add name") != null ->
                        clickAny(service, root, "Add name")
                    !starterDone && findNodeByTextOrDesc(root, "Choose what will start") != null ->
                        clickAny(service, root, "Add starter", "+ Add starter")
                    !actionDone && findNodeByTextOrDesc(root, "Choose what the automation will do") != null ->
                        clickAny(service, root, "Add action", "+ Add action")
                    findEnabledNode(root, "Save") != null -> {
                        if (clickEnabled(service, root, "Save")) {
                            clickedSaveAtMs = now
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }

            // Screen 6: '+' Global Add bottom sheet ("Automation" item)
            "PlusSheet" -> {
                clickAny(service, root, "Personal", "Automation")
            }

            // Screen 7: Google Home landing / Automations tab
            else -> clickAny(service, root, "Personal", "Create an automation", "Add", "Automations")
        }

        if (acted) lastActionMs = now
    }

    private fun clickEnabled(service: AccessibilityService, root: AccessibilityNodeInfo, vararg labels: String): Boolean {
        for (label in labels) {
            val node = findEnabledNode(root, label) ?: continue
            if (clickSelfOrGesture(service, node)) return true
        }
        return false
    }

    private fun findEnabledNode(node: AccessibilityNodeInfo?, query: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val t = node.text?.toString()?.replace('\n', ' ')?.trim().orEmpty()
        val d = node.contentDescription?.toString()?.replace('\n', ' ')?.trim().orEmpty()
        if (node.isEnabled && (t.equals(query, ignoreCase = true) || d.equals(query, ignoreCase = true))) {
            return node
        }
        for (i in 0 until node.childCount) {
            findEnabledNode(node.getChild(i), query)?.let { return it }
        }
        return null
    }

    private fun clickAny(service: AccessibilityService, root: AccessibilityNodeInfo, vararg labels: String): Boolean {
        for (label in labels) {
            val node = findNodeByTextOrDesc(root, label) ?: continue
            if (clickSelfOrGesture(service, node)) return true
        }
        return false
    }

    private fun clickSelfOrGesture(service: AccessibilityService, node: AccessibilityNodeInfo): Boolean {
        // 78/1.4 never click a third party's consent or risk box for the person
        val words = (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()).trim()
        if (words.isNotEmpty() && com.kbhatiya999.jarvis.core.setup.RunPolicy.isThirdPartyConsent(words)) return false
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable && cur.isEnabled) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            cur = cur.parent
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            val path = Path().apply { moveTo(rect.centerX().toFloat(), rect.centerY().toFloat()) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
                .build()
            return service.dispatchGesture(gesture, null, null)
        }
        return false
    }

    private fun findNodeByTextOrDesc(node: AccessibilityNodeInfo?, query: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val t = node.text?.toString()?.replace('\n', ' ')?.trim().orEmpty()
        val d = node.contentDescription?.toString()?.replace('\n', ' ')?.trim().orEmpty()
        if (t.contains(query, ignoreCase = true) || d.contains(query, ignoreCase = true)) return node
        for (i in 0 until node.childCount) {
            findNodeByTextOrDesc(node.getChild(i), query)?.let { return it }
        }
        return null
    }

    private fun setTextOrPaste(service: AccessibilityService, edit: AccessibilityNodeInfo, text: String): Boolean {
        if (!edit.isFocused) {
            clickSelfOrGesture(service, edit)
            edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        }
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        val cm = service.getSystemService(ClipboardManager::class.java) ?: return false
        cm.setPrimaryClip(ClipData.newPlainText("Jarvis routine", text))
        return edit.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun findEditText(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.className?.toString()?.contains("EditText") == true && node.isEnabled) return node
        for (i in 0 until node.childCount) {
            findEditText(node.getChild(i))?.let { return it }
        }
        return null
    }
}

class GoogleHomeSetupCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        GoogleHomeRoutineSetupAutomator.cancel(context)
        Toast.makeText(context, "Google Home auto-setup cancelled", Toast.LENGTH_SHORT).show()
    }
}
