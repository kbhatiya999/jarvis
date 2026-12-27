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
import com.kbhatiya999.jarvis.core.RoutineTrigger

/**
 * 71b: State-driven Google Home UI-tree automator (`com.google.android.apps.chromecast.app`) using
 * Jarvis's AccessibilityService. Configures a Personal Routine named and started by `RoutineTrigger.STARTER` ("Activate listener",
 * editable) -> `"Notify" -> RoutineTrigger.PHRASE` (108/1.1: the wake needs a notification; "Open app" is no longer used).
 */
internal object GoogleHomeRoutineSetupAutomator {
    private const val HOME_PKG = "com.google.android.apps.chromecast.app"
    private const val TIMEOUT_MS = 90_000L
    private const val REMOVE_TIMEOUT_MS = 35_000L
    private const val SWITCH_TIMEOUT_MS = 40_000L
    private const val STEP_DEBOUNCE_MS = 700L

    @Volatile
    var pendingGoogleHomeWakeSetup: Boolean = false
        private set

    /** 108/1.1 How the last run ended, for the wake screen: nothing yet, running, saved (the routine shows in Home's list), unsure (the editor closed but the name was not seen), or timed out. */
    enum class Outcome { NONE, RUNNING, SAVED, UNSURE, TIMED_OUT }

    @Volatile var outcome: Outcome = Outcome.NONE
        private set
    @Volatile var outcomeAtMs: Long = 0L
        private set

    /** 108/1.1 The last Google Home screen the run saw (plain words), so a stop can say where it stopped. */
    @Volatile var lastScreen: String = ""
        private set

    private fun finish(o: Outcome) { outcome = o; outcomeAtMs = System.currentTimeMillis() }

    /** 108/1.1 What is missing for [start] to run, in a short plain sentence, or null when it can. */
    fun blocker(context: Context): String? = when {
        AndroidPlatform.paymentOn(context) -> "Stopped while paying."
        !GeminiAccountWatcher.isEnabled(context) -> "Setup help needs Accessibility turned on."
        context.packageManager.getLaunchIntentForPackage(HOME_PKG) == null -> "Google Home is not installed."
        else -> null
    }

    /** 108/1.3 Recreate: where the removal of an old routine with the same name has got to. Only a routine named exactly [RoutineTrigger.STARTER] (or the editable starter) is ever deleted. */
    private enum class Remove { LOOKING, OPENED, MENU, CONFIRM, DONE }
    private var remove = Remove.DONE
    private var removeSince = 0L
    private var listLooked = false
    private var removeGaveUp = false

    /** 109/1.2 The Google account Home is switched to before anything is done: [targetAccount] (an email), read from Home's profile sheet and picked by its email, never by name. */
    private enum class Switch { NEED, DONE }
    private var switch = Switch.DONE
    private var switchSince = 0L
    @Volatile var targetAccount: String? = null
        private set
    /** The account Home was last seen on (read from the profile sheet), or null. */
    @Volatile var homeAccount: String? = null
        private set
    private val queue = ArrayDeque<String>()
    /** 109/1.2 How many accounts a "set up for all" run has left after the current one. */
    val queueLeft: Int get() = queue.size

    private var deadlineMs: Long = 0L
    private var lastActionMs: Long = 0L
    private var starterPhrase: String = RoutineTrigger.STARTER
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

    fun start(context: Context, phrase: String = RoutineTrigger.STARTER, recreate: Boolean = true, account: String? = null): Boolean {
        if (AndroidPlatform.paymentOn(context)) return false // 107/1.1 Payment mode: nothing runs
        if (!GeminiAccountWatcher.isEnabled(context)) {
            context.startActivity(
                Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return false
        }
        val launch = context.packageManager.getLaunchIntentForPackage(HOME_PKG) ?: return false
        starterPhrase = phrase.trim().ifEmpty { RoutineTrigger.STARTER }
        injectedStarter = false
        injectedNotify = false
        clickedSaveAtMs = 0L
        starterDone = false
        actionDone = false
        lastActionMs = 0L
        targetAccount = account?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        switch = if (targetAccount != null) Switch.NEED else Switch.DONE
        switchSince = 0L
        remove = if (recreate) Remove.LOOKING else Remove.DONE
        removeSince = 0L
        listLooked = false
        removeGaveUp = false
        deadlineMs = System.currentTimeMillis() + TIMEOUT_MS
        pendingGoogleHomeWakeSetup = true
        lastScreen = ""
        finish(Outcome.RUNNING)
        GeminiAccountWatcher.setHomeSetupActive(true)
        GeminiAccountWatcher.postHomeSetupNotification(context)
        main.removeCallbacks(pollRunnable)
        main.postDelayed(pollRunnable, STEP_DEBOUNCE_MS)
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return true
    }

    /** 109/1.2 Sets the routine up in every Google account the person gave, one after the other: Home is switched to each by email, an old routine of the same name replaced, the new one made. */
    fun startAll(context: Context, emails: List<String>): Boolean {
        val list = emails.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (list.isEmpty()) return start(context)
        if (!start(context, account = list.first())) return false
        queue.clear()
        queue.addAll(list.drop(1))
        return true
    }

    fun cancel(context: Context? = null) {
        queue.clear()
        switch = Switch.DONE
        if (outcome == Outcome.RUNNING) outcome = Outcome.NONE // stopped by the person, not by the run
        remove = Remove.DONE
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
        if (AndroidPlatform.paymentOn(service)) return // 107/1.1 Payment mode: nothing is read
        if (!pendingGoogleHomeWakeSetup) return
        if (event.packageName?.toString() != HOME_PKG) return
        step(service)
    }

    private fun step(service: AccessibilityService) {
        if (!pendingGoogleHomeWakeSetup) return
        if (AndroidPlatform.paymentOn(service)) return // 107/1.1 Payment mode: nothing is read
        val now = System.currentTimeMillis()
        if (now > deadlineMs) {
            finish(Outcome.TIMED_OUT)
            cancel(service)
            main.post { Toast.makeText(service, "Google Home auto-setup timed out", Toast.LENGTH_SHORT).show() }
            return
        }
        if (now - lastActionMs < STEP_DEBOUNCE_MS) return
        val root = service.rootInActiveWindow ?: return
        if (root.packageName?.toString() != HOME_PKG) return

        val screen = when {
            findNodeByTextOrDesc(root, "Signed in as") != null -> "AccountSheet"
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
        lastScreen = when (screen) {
            "EditName" -> "naming the routine"; "EditStarter" -> "choosing what starts it"; "EditAction" -> "choosing what it does"
            "AddStarterPopup" -> "adding the starter"; "AddActionPopup" -> "adding the action"; "Editor" -> "the routine editor"
            "PlusSheet" -> "the add menu"; "AccountSheet" -> "the Google account list"; else -> "the Home screen"
        }

        if (clickedSaveAtMs > 0L) {
            if (screen != "Editor" && screen != "EditName") {
                // 108/1.1 the routine is saved when Home's own list now shows its name; otherwise the run says it is unsure
                val saved = !removeGaveUp && findNodeByTextOrDesc(root, starterPhrase) != null
                finish(if (saved) Outcome.SAVED else Outcome.UNSURE)
                if (saved) (targetAccount ?: homeAccount)?.let { AndroidPlatform.jarvis(service).memory.settings.markRoutineAccount(it, now) }
                val rest = queue.toList()
                cancel(service)
                if (rest.isNotEmpty()) {
                    // 109/1.2 the next account of a "set up for all" run
                    main.postDelayed({ if (start(service, starterPhrase, account = rest.first())) { queue.clear(); queue.addAll(rest.drop(1)) } }, 1_500L)
                    return
                }
                main.post {
                    Toast.makeText(service, "Google Home wake routine configured", Toast.LENGTH_LONG).show()
                    service.startActivity(
                        Intent(service, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            } else if (now - clickedSaveAtMs >= 5_000L) {
                finish(Outcome.UNSURE)
                cancel(service)
                main.post { Toast.makeText(service, "Finished Google Home routine step", Toast.LENGTH_SHORT).show() }
            }
            return
        }

        if (switch != Switch.DONE) {
            if (switchStep(service, root, screen, now)) { lastActionMs = now; return }
        }

        if (remove != Remove.DONE) {
            if (removeStep(service, root, screen, now)) { lastActionMs = now; return }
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

            // Screen 2: Edit action (the Notify message, RoutineTrigger.PHRASE)
            "EditAction" -> {
                val edit = findEditText(root)
                if (edit != null) {
                    val cur = edit.text?.toString().orEmpty()
                    if (!cur.startsWith(RoutineTrigger.PHRASE, ignoreCase = true)) {
                        setTextOrPaste(service, edit, RoutineTrigger.PHRASE)
                    } else {
                        if (clickEnabled(service, root, "Done")) {
                            actionDone = true
                            true
                        } else false
                    }
                } else false // 108/1.1 only a Notify action has a text field; "Open app" never reaches this screen now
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
                    clickAny(service, root, "Notify") // 108/1.1 only Notify: the wake needs a notification with the phrase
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

    /**
     * 109/1.2 Switches Home to [targetAccount]. Opens the profile sheet (the avatar's description starts "Google Account", on the Home tab), reads the email after "Signed in as", and if it is not the
     * target expands the list and taps the row whose text is exactly the target email. Then closes the sheet and goes on. Gives up after [SWITCH_TIMEOUT_MS] without creating anything in the wrong
     * account. Returns true when this tick was spent on that. Labels read on a Pixel 10 Pro Fold, 2026-12-22; the avatar's own label is a guess (the Home tab was not read).
     */
    private fun switchStep(service: AccessibilityService, root: AccessibilityNodeInfo, screen: String, now: Long): Boolean {
        val target = targetAccount ?: run { switch = Switch.DONE; return false }
        if (switchSince == 0L) switchSince = now
        if (now - switchSince > SWITCH_TIMEOUT_MS) {
            finish(Outcome.TIMED_OUT)
            cancel(service)
            main.post { Toast.makeText(service, "Could not switch Google Home to that account", Toast.LENGTH_LONG).show() }
            return true
        }
        if (screen == "AccountSheet") {
            val header = findNodeByTextOrDesc(root, "Signed in as")
            val words = header?.contentDescription?.toString().orEmpty()
            val current = com.kbhatiya999.jarvis.core.memory.GeminiAccountCheck.emailIn(listOf(words.replace('\n', ' ')))
            homeAccount = current
            if (current == target) {
                switch = Switch.DONE
                findExact(root, "Close")?.let { clickSelfOrGesture(service, it) }
                return true
            }
            if ("collapsed" in words) { header?.let { clickSelfOrGesture(service, it) }; return true }
            findExact(root, target)?.let { clickSelfOrGesture(service, it) }
            return true
        }
        val avatar = findNodeByTextOrDesc(root, "Google Account")
        if (avatar != null) { clickSelfOrGesture(service, avatar); return true }
        findExact(root, "Home")?.let { clickSelfOrGesture(service, it) }
        return true
    }

    /**
     * 108/1.3 Recreate: if the routine already exists, delete it first so the run leaves exactly one. Looks for a list row whose text is exactly the routine name, opens it, uses the editor's
     * overflow menu, picks Delete and confirms. Returns true when this tick was spent on that (so the creation steps wait); false when there is nothing to remove or it gave up after
     * [REMOVE_TIMEOUT_MS] (then the run goes on creating, and ends "unsure" rather than "saved", because an old copy may remain).
     */
    private fun removeStep(service: AccessibilityService, root: AccessibilityNodeInfo, screen: String, now: Long): Boolean {
        if (removeSince == 0L) removeSince = now
        if (now - removeSince > REMOVE_TIMEOUT_MS) { removeGaveUp = true; remove = Remove.DONE; return false }
        when (remove) {
            Remove.LOOKING -> {
                if (screen != "HomeLanding") return false
                val row = findExact(root, starterPhrase)
                if (row != null) {
                    if (clickSelfOrGesture(service, row)) { remove = Remove.OPENED; removeSince = now }
                    return true
                }
                if (!listLooked && findExact(root, "Automations") != null) {
                    listLooked = true
                    if (clickSelfOrGesture(service, findExact(root, "Automations")!!)) return true
                }
                remove = Remove.DONE // nothing by that name in sight: nothing to remove
                return false
            }
            Remove.OPENED -> {
                if (screen != "Editor") return true
                val more = listOf("More options", "More", "Menu", "Options").firstNotNullOfOrNull { findExact(root, it) } ?: return true
                if (clickSelfOrGesture(service, more)) remove = Remove.MENU
                return true
            }
            Remove.MENU -> {
                val item = listOf("Delete automation", "Delete routine", "Delete", "Remove automation", "Remove").firstNotNullOfOrNull { findExact(root, it) } ?: return true
                if (clickSelfOrGesture(service, item)) remove = Remove.CONFIRM
                return true
            }
            Remove.CONFIRM -> {
                val ok = listOf("Delete", "Remove").firstNotNullOfOrNull { findEnabledNode(root, it) } ?: return true
                if (clickSelfOrGesture(service, ok)) { remove = Remove.DONE; removeSince = 0L }
                return true
            }
            Remove.DONE -> return false
        }
    }

    /** A node whose text or description is exactly [query] (ignoring case), unlike [findNodeByTextOrDesc] which matches a part. */
    private fun findExact(node: AccessibilityNodeInfo?, query: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val t = node.text?.toString()?.replace('\n', ' ')?.trim().orEmpty()
        val d = node.contentDescription?.toString()?.replace('\n', ' ')?.trim().orEmpty()
        if (t.equals(query, ignoreCase = true) || d.equals(query, ignoreCase = true)) return node
        for (i in 0 until node.childCount) findExact(node.getChild(i), query)?.let { return it }
        return null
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
