package com.kbhatiya999.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.provider.Settings.Secure
import android.service.quicksettings.TileService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.GeminiAccountCheck
import com.kbhatiya999.jarvis.core.memory.GeminiDrive
import com.kbhatiya999.jarvis.core.memory.GeminiDrive.Result
import com.kbhatiya999.jarvis.core.memory.GeminiDrive.Step
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The "Jarvis Gemini helper" (10/2.3, 11/3): after Jarvis opens the Gemini app it can switch to a Task chat, type the hand-off into the chat box (and press send, only when the person chose that), start Gemini
 * Live, and read which Google account the app is on. A run is started by [start] with its steps ([GeminiDrive.plan]) and lasts [GeminiAccountCheck.WINDOW_MS]; outside a run the service reads and does
 * nothing. It is limited to the Google app and the Gemini launcher package in its configuration (res/xml/gemini_account_watcher.xml). It works one screen at a time, finds things by their view id, label or text, and
 * says what it did: a step that could not be done is reported as such, never as done. The screen positions and ids come from one dump of the Gemini screen; **not seen working on a phone yet**.
 */
class GeminiAccountWatcher : AccessibilityService() {
    /** 54/1.2 Payload for automating Gemini Skills creation/recreation on the web. */
    data class SkillSpec(val name: String, val description: String, val instructions: String)

    /** 103/1.3 One piece of a batch: [phase] 1 deletes the skill, 2 creates it, 0 does both (a single recreate). */
    class SkillJob(val spec: SkillSpec, val phase: Int)

    private class Run(val steps: ArrayDeque<Step>, val prompt: String?, val expected: String?, var until: Long, val web: Boolean = false, val switchAccount: Boolean = false, val sendUnreadable: Boolean = true, val skill: SkillSpec? = null, val auraLogin: Boolean = false, val autoReturn: Boolean = false, val skillUiV2: Boolean = true, val queue: ArrayDeque<SkillJob> = ArrayDeque(), val batchTotal: Int = 1, val batchLog: ArrayList<Pair<String, String>> = ArrayList(), val phase: Int = 0, val skip: HashSet<String> = HashSet(), val checkNames: List<String>? = null) {
        val results = ArrayList<Result>()
        var stepSince = 0L
        var tapped = 0L
        var accountLine: String? = null
        /** 13/3: why the run stopped early (a wrong account), said instead of the rest. */
        var stop: String? = null
        /** 13/3.2: Gemini's finished answer, shown in the chat when the run ends. */
        var reply: String? = null
        var skipLogged = false
        var filledAt = 0L
        var pageAt = 0L
        var pastedAt = 0L
        var nativePastedAt = 0L
        var keyboardHiddenAt = 0L
        var sentAt = 0L
        var sendTries = 0
        val watch = GeminiDrive.ReplyWatch()
        var newChatTapped = 0L
        var taskTappedAt = 0L
        var panelLogged = false
        /** 13/6.2: the account panel is open and the list was expanded to pick [expected] (0: not switching); [switched]: tried once already. */
        var expandedAt = 0L
        var switched = false
        var liveAt = 0L
        /** 13/6.3: null until the phone's voice is asked to speak; then the result once it finished. */
        var spoke: Result? = null
        var speaking = false
        /** 54/1.2 Skill delete/recreate sub-step state. */
        var skillMoreTappedAt = 0L
        var skillMenuScrollAt = 0L
        var skillBackAt = 0L
        var skillDeleteMenuTappedAt = 0L
        var skillDeleteConfirmTappedAt = 0L
        var skillBarSwipeAt = 0L
        var skillCreateTappedAt = 0L
        var skillCreateManualTappedAt = 0L
        var skillFieldIdx = 0
        var skillFieldClipAt = 0L
        var skillFieldPasteAt = 0L
        var skillFieldRetries = 0
        var skillSaveTappedAt = 0L
        var skillSaveTries = 0
        var skillScrollTries = 0
        var skillNudgeAt = 0L
        /** 55/1.2 Aura Google OAuth sign-in sub-step state. */
        var auraNeoTappedAt = 0L
        var auraGoogleTappedAt = 0L
        var auraAccountTappedAt = 0L
        var auraConsentTappedAt = 0L
        var auraSubmittedAt = 0L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val watcherScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncWatchJob: Job? = null
    private val tick = object : Runnable {
        override fun run() { step(); if (run != null) handler.postDelayed(this, TICK_MS) }
    }

    override fun onServiceConnected() {
        instance = this
        val paused = AndroidPlatform.paymentOn(this) // 107/1.1 Payment mode: nothing is read
        if (run != null && !paused) setActiveServiceInfo() else setIdleServiceInfo()
        // 72/1.3, 72/1.4 Reconcile observed state, clear off-since/alarms, show ON notification & dot.
        A11yState.onServiceConnected(this)
        if (run != null && !paused) kick()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        handler.removeCallbacks(tick)
        syncWatchJob?.cancel()
        // 72/1.4, 72/1.8 Persist off-since stamp and sync off notification, alarms, tile, and dot.
        A11yState.onServiceStopped(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        handler.removeCallbacks(tick)
        syncWatchJob?.cancel()
        // 72/1.4, 72/1.8 Persist off-since stamp on destroy.
        A11yState.onServiceStopped(this)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (AndroidPlatform.paymentOn(this)) { // 107/1.1 Payment mode: nothing is read
            if (serviceInfo?.let { it.flags != 0 || it.eventTypes != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED } == true) setIdleServiceInfo()
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            AppWatcher.onWindowStateChanged(this, event)
        }
        GoogleHomeRoutineSetupAutomator.onAccessibilityEvent(this, event)
        if (run != null) step()
    }

    override fun onInterrupt() {}

    private fun setIdleServiceInfo() {
        val info = serviceInfo ?: return
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        info.flags = 0
        info.packageNames = null
        serviceInfo = info
    }

    private fun setActiveServiceInfo() {
        if (AndroidPlatform.paymentOn(this)) { setIdleServiceInfo(); return } // 107/1.1 Payment mode: nothing is read
        val info = serviceInfo ?: return
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
            AccessibilityEvent.TYPE_WINDOWS_CHANGED
        info.flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        info.packageNames = null
        serviceInfo = info
    }

    private fun kick() { handler.removeCallbacks(tick); handler.post(tick) }

    private fun step() {
        val r = run ?: return
        if (AndroidPlatform.paymentOn(this)) { finish(r, timedOut = false, silent = true); return } // 107/1.1 Payment mode: nothing is read
        val now = System.currentTimeMillis()
        if (now > r.until) { finish(r, timedOut = true); return }
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString()
        if (r.auraLogin && r.auraSubmittedAt != 0L && pkg == packageName && now - r.auraSubmittedAt >= 400L) {
            r.results += Result(Step.AURA_SIGN_IN, true)
            finish(r, timedOut = false, silent = true)
            return
        }
        if (pkg !in (if (r.web) WEB_PACKAGES else APP_PACKAGES)) { skip(r, "window is $pkg"); return }
        // 13/4.1 In a browser the helper acts only while the page is Gemini (or Aura OAuth host during an explicit Aura login); any other page is left alone and nothing on it is read.
        val onExpectedPage = if (r.auraLogin) {
            GeminiDrive.isAuraLoginPage(urlBar(root), hasAuraLoginUi(root))
        } else {
            GeminiDrive.isGeminiPage(urlBar(root), webComposer(root) != null || ((r.skill != null || r.checkNames != null) && isSkillsUi(root)))
        }
        if (r.web && !onExpectedPage) { skip(r, if (r.auraLogin) "not an Aura sign-in page" else "not the Gemini page"); return }
        r.skipLogged = false
        val next = r.steps.firstOrNull() ?: run { finish(r, false); return }
        if (r.stepSince == 0L) {
            r.stepSince = now
            if (next == Step.WAIT_REPLY) r.until = maxOf(r.until, now + REPLY_WAIT_MS) // an answer can take a while
        }
        var result = when (next) {
            Step.NEW_CHAT -> newChatStep(root, r, now)
            Step.SPEAK -> speakStep(r, now)
            Step.SWITCH_TASK -> if (r.web) webSwitchToTask(root, r, now) else switchToTask(root)
            Step.FILL -> if (r.web) { if (now - r.pageAt < FILL_DELAY_MS) null else webFill(root, r, now) } else fill(root, r, now)
            Step.SEND -> webSend(root, r, now)
            Step.LIVE -> live(root)
            Step.MIC -> micStep(root, r, now)
            Step.CHECK_ACCOUNT -> if (r.web) readPageAccount(root, r) else checkAccount(root, r, now)
            Step.WAIT_PAGE -> if (webComposer(root) != null) Result(Step.WAIT_PAGE, true) else null
            Step.WAIT_REPLY -> waitReply(root, r, now)
            Step.READ_REPLY -> readReply(r)
            Step.WAIT_SKILLS_PAGE -> waitSkillsPage(root, r, now)
            Step.DELETE_SKILL -> deleteSkillStep(root, r, now)
            Step.OPEN_CREATE_SKILL -> openCreateSkillStep(root, r, now)
            Step.FILL_SKILL -> fillSkillStep(root, r, now)
            Step.SAVE_SKILL -> saveSkillStep(root, r, now)
            Step.CHECK_SKILLS -> checkSkillsStep(root, r, now)
            Step.WAIT_AURA_PAGE -> waitAuraPageStep(root, r, now)
            Step.AURA_SIGN_IN -> auraSignInStep(root, r, now)
        }
        val limit = when (next) {
            Step.WAIT_PAGE, Step.WAIT_SKILLS_PAGE, Step.WAIT_AURA_PAGE -> PAGE_MS
            Step.WAIT_REPLY -> REPLY_WAIT_MS
            Step.CHECK_ACCOUNT -> ACCOUNT_MS
            Step.SPEAK -> SPEAK_MS
            Step.SWITCH_TASK -> if (r.web) TASK_SWITCH_MS else STEP_MS
            Step.OPEN_CREATE_SKILL -> if (r.skillUiV2) SKILL_BAR_WAIT_MS + SKILL_STEP_MS else SKILL_STEP_MS
            Step.DELETE_SKILL, Step.SAVE_SKILL -> SKILL_STEP_MS
            Step.FILL_SKILL -> SKILL_FILL_MS
            Step.AURA_SIGN_IN -> AURA_LOGIN_STEP_MS
            else -> STEP_MS
        }
        if (result == null && now - r.stepSince > limit) result = Result(next, false, if (next == Step.WAIT_REPLY) "no finished answer" else "timed out")
        if (result == null) return
        r.results += result
        if (next == Step.FILL && result.ok) r.filledAt = now
        if ((next == Step.WAIT_PAGE || next == Step.WAIT_AURA_PAGE) && result.ok) r.pageAt = now
        if (next == Step.LIVE && result.ok) r.liveAt = now
        JarvisLog.i("GeminiStep", "$next ok=${result.ok}${if (result.note.isNotEmpty()) " note=" + result.note.take(60) else ""}${result.text?.let { " chars=" + it.length } ?: ""}")
        if (next == Step.SEND && result.ok && r.autoReturn && r.web && !r.auraLogin && r.skill == null) {
            watchPhoneSyncAndReturn()
        }
        r.steps.removeFirst()
        r.stepSince = 0
        if (next == Step.FILL && !result.ok) r.steps.remove(Step.SEND) // never press send on a chat that did not take the text
        if ((next == Step.WAIT_PAGE || next == Step.WAIT_SKILLS_PAGE || next == Step.WAIT_AURA_PAGE) && !result.ok) r.steps.clear() // no target page: nothing to type or click
        if (next == Step.DELETE_SKILL && !result.ok) r.steps.removeAll(setOf(Step.OPEN_CREATE_SKILL, Step.FILL_SKILL, Step.SAVE_SKILL))
        if (next == Step.OPEN_CREATE_SKILL && !result.ok) r.steps.removeAll(setOf(Step.FILL_SKILL, Step.SAVE_SKILL))
        if (next == Step.FILL_SKILL && !result.ok) r.steps.remove(Step.SAVE_SKILL)
        if (next == Step.WAIT_REPLY && !result.ok) r.steps.remove(Step.READ_REPLY)
        if (next == Step.LIVE && !result.ok) r.steps.remove(Step.SPEAK) // Live did not start: nothing to speak into
        // 13/7.2 In a Task chat the toolbar has "Task progress", not "New chat", so no new chat can be opened and the avatar is not there: skip the account check (it would only time out)
        if (next == Step.NEW_CHAT && !result.ok && r.steps.firstOrNull() == Step.CHECK_ACCOUNT) {
            r.steps.removeFirst()
            r.results += Result(Step.CHECK_ACCOUNT, false, "no new chat")
            r.accountLine = GeminiAccountCheck.lineFor(GeminiAccountCheck.Unknown, web = false)
            // 14/10.2 the account could not be read: without the person's say-so nothing is sent
            (GeminiDrive.afterCheck(GeminiAccountCheck.Unknown, r.steps.any { it in SENDING }, strict = false, sendUnreadable = r.sendUnreadable) as? GeminiDrive.Next.TypeOnly)?.let { typeOnly(r, it.line) }
        }
        if (r.stop != null) r.steps.clear()
        if (r.steps.isEmpty()) finish(r, false)
    }

    /** 14/10.2 The account could not be read and sending was not allowed: what sends or speaks is dropped from the run (the request is still typed), and [line] says so. */
    private fun typeOnly(r: Run, line: String) {
        r.steps.removeAll { it in SENDING }
        r.accountLine = line
        JarvisLog.i("GeminiAccount", "unreadable account: typing only, nothing is sent or spoken")
    }

    /** 14/10.2 A wrong account stopped the run: Jarvis is brought back to the front (the request is still copied), as the notification's tap also does. */
    private fun watchPhoneSyncAndReturn() {
        syncWatchJob?.cancel()
        val appCtx = applicationContext
        JarvisLog.i("GeminiStep", "send succeeded; polling PhoneSync for auto-return")
        syncWatchJob = watcherScope.launch {
            val bumped = try {
                AndroidPlatform.jarvis(appCtx).memory.awaitSyncBumpAndRefresh(timeoutMs = 120_000L, pollEveryMs = 2_000L)
            } catch (_: Exception) {
                false
            }
            if (bumped) {
                JarvisLog.i("GeminiStep", "PhoneSync bumped; returning to Jarvis")
                handler.post { comeBack() }
            }
        }
    }

    private fun comeBack() {
        try {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        } catch (e: Exception) {
            JarvisLog.w("GeminiStep", "could not bring Jarvis back to the front: ${e.message}")
        }
    }

    /** Says once per stretch why the helper is holding back (it is not on the Gemini window or page); no page content. */
    private fun skip(r: Run, why: String) {
        if (r.skipLogged) return
        r.skipLogged = true
        JarvisLog.i("GeminiStep", "waiting, ${r.steps.firstOrNull()}: $why")
    }

    /** The first node whose text or label passes [match] (a walk of the whole tree: the framework's text search misses Compose nodes and web nodes on this phone). */
    private fun byLabel(root: AccessibilityNodeInfo, match: (String) -> Boolean): AccessibilityNodeInfo? {
        fun walk(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (n == null || depth > 60) return null
            if (listOfNotNull(n.text, n.contentDescription).any { match(it.toString().trim()) }) return n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)?.let { return it }
            return null
        }
        return walk(root, 0)
    }

    /** 13/6.1 The account check needs the new-chat screen (only it shows the avatar), so a conversation that is open is left for a new chat ("New chat" at the top). Null: not there yet. */
    private fun newChatStep(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        if (toolbar(root) == null) return null
        if (newChat(root)) return Result(Step.NEW_CHAT, true)
        if (r.newChatTapped != 0L && now - r.newChatTapped < 2_000) return null
        val button = byLabel(root) { it == "New chat" }
            ?: return if (now - r.stepSince > 3_000) Result(Step.NEW_CHAT, false, "no New chat button (a Task chat)") else null
        r.newChatTapped = now
        tap(button)
        return null
    }

    /** 13/6.3 Waits for Gemini Live to listen, then has the phone's voice say the request ([SpeakForMe]); the result comes back when it finished speaking. */
    private fun speakStep(r: Run, now: Long): Result? {
        r.spoke?.let { return it }
        if (r.speaking || now - r.liveAt < LIVE_SETTLE_MS) return null
        r.speaking = true
        val text = GeminiDrive.spokenText(r.prompt.orEmpty())
        SpeakForMe.speak(this, text) { ok, note -> r.spoke = Result(Step.SPEAK, ok, note); r.until = maxOf(r.until, System.currentTimeMillis() + 5_000); kick() }
        return null
    }

    private fun toolbar(root: AccessibilityNodeInfo) = root.findAccessibilityNodeInfosByViewId(TOOLBAR_ID).firstOrNull()
    private fun newChat(root: AccessibilityNodeInfo) = root.findAccessibilityNodeInfosByViewId(ZERO_STATE_ID).isNotEmpty()

    /** In a new chat, taps "Task". When a conversation is already open nothing is switched: the text goes into it (11/3.4). Null: not on the chat screen yet. */
    private fun switchToTask(root: AccessibilityNodeInfo): Result? {
        if (toolbar(root) == null) return null
        if (!newChat(root)) return Result(Step.SWITCH_TASK, true, "A chat was already open, so it went into that one.")
        val task = byLabel(root) { it == "Task" } ?: return null // a walk: the framework's text search missed the Compose chip (13/7.2)
        return Result(Step.SWITCH_TASK, tap(task))
    }

    /**
     * 46/1.1 Switches Gemini on the web to Task mode before pasting so the Jarvis Skill/Connector run in Task mode.
     * Finds Chrome WebView's `ToggleButton` labelled "Task", avoids toggling off if already checked/selected, taps once via
     * [Run.taskTappedAt], and returns through timeout cleanly without aborting FILL/SEND if unavailable.
     */
    private fun webSwitchToTask(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val task = findWebToggle(root, "Task")
        if (r.taskTappedAt == 0L) {
            if (task == null) return null
            if (task.isChecked || task.isSelected) return Result(Step.SWITCH_TASK, true, "already in Task")
            r.taskTappedAt = now
            press(task)
            return null
        }
        if (task != null && (task.isChecked || task.isSelected)) return Result(Step.SWITCH_TASK, true)
        if (now - r.taskTappedAt < TASK_SETTLE_MS) return null
        return Result(Step.SWITCH_TASK, true)
    }

    private fun findWebToggle(root: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        fun walk(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (n == null || depth > 60) return null
            val cls = n.className?.toString().orEmpty()
            if (cls.endsWith("ToggleButton")) {
                val t = listOfNotNull(n.text, n.contentDescription).firstOrNull()?.toString()?.trim()
                if (t == label) return n
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)?.let { return it }
            return null
        }
        return walk(root, 0)
    }

    private fun inputField(root: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        root.findAccessibilityNodeInfosByViewId(INPUT_ID).firstOrNull() ?: editable(root, 0)

    // ---- 13/4.2 Gemini on the web in Chrome. Selectors come from the page's roles and labels as read in 13/2.1 (composer, "Send message" and the account label confirmed in the DOM; the stop control not seen): kept in this one block.

    /** The address bar's text, or null when the bar is not on screen. */
    private fun urlBar(root: AccessibilityNodeInfo): String? = root.findAccessibilityNodeInfosByViewId(URL_BAR_ID).firstOrNull()?.text?.toString()

    /** The Gemini composer: an editable node of the page, never Chrome's own address bar. */
    private fun webComposer(root: AccessibilityNodeInfo): AccessibilityNodeInfo? = webEditable(root, 0)

    private fun webEditable(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (n == null || depth > 60) return null
        val id = n.viewIdResourceName.orEmpty()
        if (id == URL_BAR_ID || id.endsWith(":id/search_box_text")) return null
        if (n.isEditable) return n
        for (i in 0 until n.childCount) webEditable(n.getChild(i), depth + 1)?.let { return it }
        return null
    }

    /** Every text and label on the page, only to look for the one signed-in email (the account button's label); nothing else is kept. */
    private fun labels(root: AccessibilityNodeInfo): List<String> {
        val out = ArrayList<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60) return
            n.text?.toString()?.let { out += it }
            n.contentDescription?.toString()?.let { out += it }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out
    }

    /** 78/1.3 A wrong account makes the Gemini steps of setup show as needing to be done again; a matching one clears it. */
    private fun noteAccountVerdict(verdict: GeminiAccountCheck.Verdict) {
        val memory = AndroidPlatform.jarvis(applicationContext).memory
        when (verdict) {
            is GeminiAccountCheck.Mismatch -> memory.reportSetupEvent(com.kbhatiya999.jarvis.core.setup.ReAuthEvent.AccountChanged(com.kbhatiya999.jarvis.core.setup.SetupRegistry.GEMINI_HAND_OFF))
            is GeminiAccountCheck.Match -> memory.markSetupStepOk(com.kbhatiya999.jarvis.core.setup.SetupRegistry.GEMINI_HAND_OFF + ".account")
            else -> {}
        }
    }

    /** Reads the account the page is on and decides: a wrong account stops the run before anything is typed ([GeminiDrive.afterCheck]); an unreadable one goes on with a note (the address asked Google for the account). */
    private fun readPageAccount(root: AccessibilityNodeInfo, r: Run): Result {
        val email = GeminiAccountCheck.emailIn(labels(root))
        if (email == null) probe(root, "account", listOf("account", "profile"))
        val verdict = GeminiAccountCheck.verdict(r.expected, email)
        noteAccountVerdict(verdict)
        JarvisLog.i("GeminiAccount", "web checked: ${verdict::class.simpleName}") // the email itself stays out of the log
        when (val next = GeminiDrive.afterCheck(verdict, sends = Step.SEND in r.steps, strict = false, web = true)) {
            is GeminiDrive.Next.Stop -> r.stop = next.line
            is GeminiDrive.Next.Continue -> r.accountLine = next.note ?: GeminiAccountCheck.lineFor(verdict, web = true)
            GeminiDrive.Next.Switch -> Unit // never on the web: the address picks the account
            is GeminiDrive.Next.TypeOnly -> r.accountLine = next.line // not returned on the web (the address asked Google for the account)
        }
        return Result(Step.CHECK_ACCOUNT, email != null)
    }

    /** Types into the web composer: set the text; when the page refuses, focus it and paste what the hand-off copied. */
    private fun webFill(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val field = webComposer(root) ?: return null
        val existing = field.text?.toString().orEmpty()
        val key = r.prompt.orEmpty().trim().take(20)
        if (r.pastedAt > 0 && key.isNotEmpty() && key in existing) return Result(Step.FILL, true, "pasted")
        // 13/2.1: text set through accessibility showed in the box but Gemini's editor did not take it (send then did nothing). A paste of the clipboard (the hand-off already put the
        // message there) goes through the page's own input handling; setting the text is only the fallback when the paste did not land.
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (r.pastedAt == 0L) {
            if (existing.isNotEmpty()) {
                val clearArgs = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "") }
                field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
            }
            r.pastedAt = now
            field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            return null
        }
        if (now - r.pastedAt < 1_000) return null
        val prompt = r.prompt.orEmpty()
        if (prompt.length > MAX_SET_TEXT_CHARS) return Result(Step.FILL, false, "prompt too large to set directly; copied on clipboard")
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt) }
        field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return null // checked on the next look; a page still loading refuses the text, so this repeats until the step's time is up
    }

    /** Waits for Gemini's answer: text after the person's message, Gemini no longer writing, unchanged for a few seconds ([GeminiDrive.ReplyWatch]). Null: not yet. */
    private fun waitReply(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val busy = labels(root).any { it.trim().lowercase() in STOP_LABELS } ||
            (!r.web && root.findAccessibilityNodeInfosByViewId(STREAMING_ID).any { it.contentDescription?.toString() != "Response complete" }) // the app says when it has finished
        val text = answerText(root, r.prompt.orEmpty())
        val done = r.watch.update(now, text, busy) ?: return null
        r.reply = done
        return Result(Step.WAIT_REPLY, true)
    }

    /**
     * Presses send on the web page (13/2.1: pressing it 80 ms after the text was set did nothing, the page had not taken the text yet, though the click reported success). So: wait a moment after the
     * fill, click, and count it as sent only when the composer no longer holds the message; click again a few times if it still does.
     */
    private fun webSend(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        if (r.sentAt == 0L) {
            if (now - r.filledAt < SEND_DELAY_MS) return null
            // 13/2.1: on the web the message grew the box and pushed Send below the keyboard (the page's own numbers: the button at y 473 of a 467-high view), so a tap hit the
            // keyboard. Hide the soft keyboard for the rest of the run (the service's own control, no Back that could leave the page), then bring Send on screen.
            if (r.web && r.keyboardHiddenAt == 0L) {
                r.keyboardHiddenAt = now
                softKeyboardController.showMode = SHOW_MODE_HIDDEN
                return null
            }
            if (r.web && now - r.keyboardHiddenAt < KEYBOARD_MS) return null
            val button = findSend(root) ?: run { probe(root, "send", listOf("send", "submit")); return null }
            if (r.web) button.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            r.sentAt = now; r.sendTries = 1
            JarvisLog.i("GeminiStep", "send clicked: ${if (r.web) press(button) else tap(button)}")
            return null
        }
        val key = r.prompt.orEmpty().trim().take(20)
        val held = (if (r.web) webComposer(root) else inputField(root))?.text?.toString().orEmpty()
        if (key.isEmpty() || key !in held) return Result(Step.SEND, true)
        if (now - r.sentAt < SEND_RETRY_MS) return null
        if (r.sendTries >= 3) return Result(Step.SEND, false, "the page did not take the send")
        r.sentAt = now; r.sendTries++
        findSend(root)?.let { JarvisLog.i("GeminiStep", "send clicked again (${r.sendTries}): ${if (r.web) press(it) else tap(it)}") }
        return null
    }

    /** A clickable node labelled Send (a walk of the tree: the framework's text search did not return the page's button). */
    private fun findSend(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val labels = setOf("send", "send message", "send prompt")
        fun find(n: AccessibilityNodeInfo?, depth: Int, clickable: Boolean): AccessibilityNodeInfo? {
            if (n == null || depth > 60) return null
            if ((!clickable || n.isClickable) && listOfNotNull(n.contentDescription, n.text).any { it.toString().trim().lowercase() in labels }) return n
            for (i in 0 until n.childCount) find(n.getChild(i), depth + 1, clickable)?.let { return it }
            return null
        }
        // The Gemini app's Send is a Compose view that is not marked clickable (13/7.2 probe): fall back to it, and tap() presses it by a gesture at its middle.
        return find(root, 0, true) ?: find(root, 0, false)
    }

    private fun readReply(r: Run): Result? {
        val text = r.reply?.take(GeminiDrive.REPLY_MAX_CHARS)
        return if (text.isNullOrBlank()) Result(Step.READ_REPLY, false, "nothing found") else Result(Step.READ_REPLY, true, text = text)
    }

    /**
     * Gemini's last answer: the page text that comes after the person's own message, without the composer, buttons and footnotes. Heuristic until the real page is dumped: the nodes after the one holding the start
     * of [prompt], skipping short labels (Copy, Share, Good response...) and the "can make mistakes" footer.
     */
    private fun answerText(root: AccessibilityNodeInfo, prompt: String): String? {
        val key = prompt.trim().take(40)
        if (key.isEmpty()) return null
        val lines = ArrayList<String>()
        var seen = false
        var ended = false
        fun walk(n: AccessibilityNodeInfo?, depth: Int, inButton: Boolean) {
            if (n == null || depth > 60) return
            val id = n.viewIdResourceName.orEmpty()
            if (id == URL_BAR_ID || n.isEditable) return
            val button = inButton || n.isClickable // the collapsed thinking header ("Confirming test request details") is a button; the answer text is not
            val t = n.text?.toString()?.trim().orEmpty()
            if (t.isNotEmpty()) {
                // The real page (13/2.1) shows the person's message twice ("You said" heading, then the text): every node holding it restarts the collection, so only what follows the last one is the answer. A short answer ("ok") counts.
                // A long message is shown in several blocks (its "(context: ...)" paragraph came back as the answer once): any block of 12+ characters that is part of the message counts as the message.
                if (key in t || (t.length >= 12 && prompt.contains(t))) { seen = true; ended = false; lines.clear() }
                // The answer ends at the "can make mistakes" footer; text after it (the chat title Gemini makes after the first answer) is not the answer.
                else if (t.lowercase().contains("can make mistakes")) { if (lines.isNotEmpty()) ended = true }
                else if (seen && !ended && !button && t.lowercase() !in NOISE_LABELS) lines += t
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1, button)
        }
        walk(root, 0, false)
        return lines.joinToString("\n").ifBlank { null }
    }

    private var lastProbe = 0L

    /**
     * Diagnostic for a selector that found nothing (13/2.1): logs, at most every 3 s, the class, clickability and a short label of the nodes whose label contains one of [words]. Labels only, an email masked, never page text.
     */
    private fun probe(root: AccessibilityNodeInfo, what: String, words: List<String>) {
        val now = System.currentTimeMillis()
        if (now - lastProbe < 3_000) return
        lastProbe = now
        val found = ArrayList<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60 || found.size >= 12) return
            val label = listOfNotNull(n.contentDescription?.toString(), n.text?.toString()).joinToString(" / ")
            if (label.isNotEmpty() && words.any { it in label.lowercase() }) {
                found += "${n.className?.toString()?.substringAfterLast('.')} click=${n.isClickable} '${label.replace(Regex("[\\w.+-]+@[\\w.-]+"), "<email>").take(40)}'"
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        JarvisLog.i("GeminiProbe", "$what: ${if (found.isEmpty()) "no node with " + words else found.joinToString(" | ")}")
    }

    private fun editable(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (n == null || depth > 40) return null
        if (n.isEditable) return n
        for (i in 0 until n.childCount) editable(n.getChild(i), depth + 1)?.let { return it }
        return null
    }

    // ---- 54/1.2 Chrome Skills page automation (gemini.google.com/skills -> /customize/skills)

    /**
     * 103/1.1 The Skills page changed in Chrome (read from a Pixel, 2026-12-19): a skill row is one Button "name, description" with an unlabelled "more" Button at its right; the create "+" is
     * unlabelled; the form's back Button is "Skills" and its save Button is "Create" (it was "Back to Skills" and "Save skill"). MemorySettings.geminiSkillsUiV2 (default on) picks these
     * matches; off keeps the earlier ones exactly as they were.
     */
    private val skillV2: Boolean get() = run?.skillUiV2 ?: true

    private fun isSkillsUi(root: AccessibilityNodeInfo): Boolean =
        byLabel(root) { it == "Back to Skills" || it == "Save skill" || it == "Create manually" || it == "Skills" } != null

    private fun webEditTexts(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60) return
            val id = n.viewIdResourceName.orEmpty()
            if (id != URL_BAR_ID && !id.endsWith(":id/search_box_text") && (n.isEditable || (skillV2 && n.className?.toString()?.endsWith("EditText") == true))) out += n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out.sortedBy { n -> Rect().also { n.getBoundsInScreen(it) }.top }
    }

    private fun nodeText(n: AccessibilityNodeInfo): String =
        n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: n.contentDescription?.toString()?.trim().orEmpty()

    private fun findButtonByLabel(root: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        fun walk(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (n == null || depth > 60) return null
            val cls = n.className?.toString().orEmpty()
            if ((cls.endsWith("Button") || n.isClickable) && nodeText(n) == label) return n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)?.let { return it }
            return null
        }
        return walk(root, 0)
    }

    private fun findCreateButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (skillV2 && isSkillFormOpen(root)) return null // on the form "Create" is the save button, not the list's create
        findButtonByLabel(root, "Create")?.let { return it }
        // Pixel Chrome can leave the top-right "+" create button unlabelled directly beside "Search".
        val search = findButtonByLabel(root, "Search") ?: return null
        val sr = Rect().also { search.getBoundsInScreen(it) }
        val buttons = ArrayList<AccessibilityNodeInfo>()
        fun collect(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60) return
            if (n.className?.toString()?.endsWith("Button") == true && n.isClickable) buttons += n
            for (i in 0 until n.childCount) collect(n.getChild(i), depth + 1)
        }
        collect(root, 0)
        return buttons.firstOrNull { b ->
            val br = Rect().also { b.getBoundsInScreen(it) }
            val t = nodeText(b)
            (t.isEmpty() || t == "Create") &&
                br.width() > 0 && br.height() > 0 &&
                kotlin.math.abs(br.centerY() - sr.centerY()) <= 60 &&
                br.left >= sr.right - 20 && br.left <= sr.right + 140
        }
    }

    private fun isSkillFormOpen(root: AccessibilityNodeInfo): Boolean =
        // 103/1.1 "Add files" only exists on the form, so with the new layout it alone says the form is open: the create step must never press "Create" while it is, and the fill step waits for the fields.
        if (skillV2) byLabel(root) { it == "Add files" } != null
        else byLabel(root) { it == "Save skill" || it == "Back to Skills" } != null && webEditTexts(root).size >= 3

    /** 103/1.1 The form's back Button: "Skills" (a Button here; on the list "Skills" is a tab View), or "Back to Skills" before the change. */
    private fun findSkillFormBack(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (!skillV2) return byLabel(root) { it == "Back to Skills" }
        fun walk(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (n == null || depth > 60) return null
            val t = nodeText(n)
            if (n.className?.toString()?.endsWith("Button") == true && (t == "Skills" || t == "Back to Skills")) return n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)?.let { return it }
            return null
        }
        return walk(root, 0)
    }

    /** 103/1.1 The form's save Button: "Create" now (it is "Save skill" with the flag off). Only meaningful while the form is open. */
    private fun findSkillSave(root: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        findButtonByLabel(root, if (skillV2) "Create" else "Save skill")

    private fun findInstalledSkillRow(root: AccessibilityNodeInfo, skillName: String): AccessibilityNodeInfo? =
        byLabel(root) { it == skillName || (it.startsWith("$skillName,") && !it.startsWith("Add ")) }

    /** Finds the `More options` button on the same row container as [skillName]. */
    private fun findInstalledMoreOptions(root: AccessibilityNodeInfo, skillName: String): AccessibilityNodeInfo? {
        if (skillV2) return findInstalledMoreOptionsV2(root, skillName)
        var rowLabel: AccessibilityNodeInfo? = null
        fun findRow(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (n == null || depth > 60) return null
            val t = nodeText(n)
            if (t == skillName || (t.startsWith("$skillName,") && !t.startsWith("Add "))) return n
            for (i in 0 until n.childCount) findRow(n.getChild(i), depth + 1)?.let { return it }
            return null
        }
        rowLabel = findRow(root, 0) ?: return null
        var cur: AccessibilityNodeInfo? = rowLabel.parent
        var up = 0
        while (cur != null && up < 3) {
            byLabel(cur) { it == "More options" }?.let { return it }
            cur = cur.parent
            up++
        }
        // Fallback: vertically aligned More options button
        val rRect = Rect().also { rowLabel.getBoundsInScreen(it) }
        val candidates = ArrayList<AccessibilityNodeInfo>()
        fun collectMore(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60) return
            if (nodeText(n) == "More options") candidates += n
            for (i in 0 until n.childCount) collectMore(n.getChild(i), depth + 1)
        }
        collectMore(root, 0)
        return candidates.minByOrNull { c ->
            val cr = Rect().also { c.getBoundsInScreen(it) }
            kotlin.math.abs(cr.centerY() - rRect.centerY())
        }?.takeIf { c ->
            val cr = Rect().also { c.getBoundsInScreen(it) }
            kotlin.math.abs(cr.centerY() - rRect.centerY()) <= 180
        }
    }

    /** 103/1.1 The row is one Button "name, description"; its "more" Button has no label and sits at the row's right, on the same line. */
    private fun findInstalledMoreOptionsV2(root: AccessibilityNodeInfo, skillName: String): AccessibilityNodeInfo? {
        var rowBtn: AccessibilityNodeInfo? = null
        val buttons = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60) return
            if (n.className?.toString()?.endsWith("Button") == true && n.isClickable) {
                buttons += n
                val t = nodeText(n)
                if (rowBtn == null && (t == skillName || t.startsWith("$skillName,")) && !t.startsWith("Add ")) rowBtn = n
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        val row = Rect().also { (rowBtn ?: return null).getBoundsInScreen(it) }
        return buttons.filter { b ->
            val br = Rect().also { b.getBoundsInScreen(it) }
            nodeText(b).let { it.isEmpty() || it == "More options" } &&
                br.width() > 0 && br.height() > 0 &&
                br.centerY() in row.top..row.bottom && br.left >= row.right - 40
        }.minByOrNull { Rect().also { r -> it.getBoundsInScreen(r) }.left }
    }

    /** 103/1.1 A vertical swipe up inside the open row menu, starting on its "Uninstall" item (visible whenever the menu is). */
    private fun swipeInMenu(root: AccessibilityNodeInfo) {
        val anchor = byLabel(root) { it == "Uninstall" } ?: byLabel(root) { it == "Edit manually" } ?: return
        val rect = Rect().also { anchor.getBoundsInScreen(it) }
        if (rect.width() <= 0 || rect.height() <= 0) return
        val x = rect.exactCenterX()
        val stroke = GestureDescription.StrokeDescription(Path().apply { moveTo(x, rect.exactCenterY()); lineTo(x, rect.exactCenterY() - 450f) }, 0, 250)
        val builder = GestureDescription.Builder().addStroke(stroke)
        if (android.os.Build.VERSION.SDK_INT >= 30) anchor.window?.displayId?.let { builder.setDisplayId(it) }
        dispatchGesture(builder.build(), null, null)
        JarvisLog.i("GeminiStep", "scrolled the row menu to reach Delete")
    }

    /** 103/1.6 Swipes the "Skill created/deleted" bar sideways, which closes it. */
    private fun swipeAway(bar: AccessibilityNodeInfo) {
        val rect = Rect().also { bar.getBoundsInScreen(it) }
        if (rect.width() <= 0 || rect.height() <= 0) return
        val y = rect.exactCenterY()
        val stroke = GestureDescription.StrokeDescription(Path().apply { moveTo(rect.left + rect.width() * 0.25f, y); lineTo(rect.right - 4f, y) }, 0, 200)
        val builder = GestureDescription.Builder().addStroke(stroke)
        if (android.os.Build.VERSION.SDK_INT >= 30) bar.window?.displayId?.let { builder.setDisplayId(it) }
        dispatchGesture(builder.build(), null, null)
        JarvisLog.i("GeminiStep", "swiped the skill bar away")
    }

    private fun findDeleteMenuItem(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val menuOpen = byLabel(root) { it == "Edit manually" || it == "Uninstall" } != null
        if (!menuOpen) return null
        return byLabel(root) { it == "Delete" }
    }

    /** Finds the confirmation `Delete` button inside the `"Delete skill?"` modal dialog. */
    private fun findDeleteDialogButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        fun walk(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (n == null || depth > 60) return null
            if (n.className?.toString()?.endsWith("Dialog") == true && nodeText(n).startsWith("Delete skill")) return n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)?.let { return it }
            return null
        }
        if (skillV2) {
            // 103/1.1 The title is a TextView with the Cancel and Delete buttons beside it, not inside it: climb until a Delete button is below it.
            var cur: AccessibilityNodeInfo? = byLabel(root) { it.startsWith("Delete skill") }
            var up = 0
            while (cur != null && up < 6) {
                findButtonByLabel(cur, "Delete")?.let { return it }
                cur = cur.parent
                up++
            }
            return null
        }
        val dialog = walk(root, 0) ?: byLabel(root) { it.startsWith("Delete skill") }?.parent ?: return null
        return findButtonByLabel(dialog, "Delete")
    }

    private fun webScroll(root: AccessibilityNodeInfo, forward: Boolean, skipEditable: Boolean = false): Boolean {
        fun walk(n: AccessibilityNodeInfo?, depth: Int): Boolean {
            if (n == null || depth > 25) return false
            if (n.isScrollable && (!skipEditable || !n.isEditable) &&
                n.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            ) return true
            for (i in 0 until n.childCount) if (walk(n.getChild(i), depth + 1)) return true
            return false
        }
        return walk(root, 0)
    }

    /** Small vertical drag inside Chrome's WebView to force Chromium AX tree refresh after an SPA view swap. */
    private fun nudgeWebView(root: AccessibilityNodeInfo, r: Run, now: Long) {
        if (now - r.skillNudgeAt < 1_500L) return
        val wv = findWebView(root) ?: root
        val rect = Rect().also { wv.getBoundsInScreen(it) }
        if (rect.width() <= 0 || rect.height() <= 200) return
        r.skillNudgeAt = now
        val x = rect.exactCenterX()
        val y = rect.bottom - rect.height() * 0.25f
        val stroke = GestureDescription.StrokeDescription(Path().apply { moveTo(x, y); lineTo(x, y - 50f) }, 0, 90)
        val builder = GestureDescription.Builder().addStroke(stroke)
        if (android.os.Build.VERSION.SDK_INT >= 30) wv.window?.displayId?.let { builder.setDisplayId(it) }
        dispatchGesture(builder.build(), null, null)
        JarvisLog.i("GeminiStep", "nudged WebView for AX refresh")
    }

    private fun scrollUpWebView(root: AccessibilityNodeInfo, r: Run, now: Long) {
        if (now - r.skillNudgeAt < 650L) return
        if (webScroll(root, forward = false, skipEditable = true)) {
            r.skillNudgeAt = now
            JarvisLog.i("GeminiStep", "scrolled WebView up for Save skill")
            return
        }
        val wv = findWebView(root) ?: root
        val rect = Rect().also { wv.getBoundsInScreen(it) }
        if (rect.width() <= 0 || rect.height() <= 300) return
        r.skillNudgeAt = now
        val x = rect.exactCenterX()
        val startY = rect.top + rect.height() * 0.28f
        val endY = rect.top + rect.height() * 0.88f
        val stroke = GestureDescription.StrokeDescription(Path().apply { moveTo(x, startY); lineTo(x, endY) }, 0, 180)
        val builder = GestureDescription.Builder().addStroke(stroke)
        if (android.os.Build.VERSION.SDK_INT >= 30) wv.window?.displayId?.let { builder.setDisplayId(it) }
        dispatchGesture(builder.build(), null, null)
        JarvisLog.i("GeminiStep", "swiped WebView up for Save skill")
    }

    private fun isVisibleInWebView(root: AccessibilityNodeInfo, node: AccessibilityNodeInfo): Boolean {
        val wv = findWebView(root)
        val wvRect = Rect().also { (wv ?: root).getBoundsInScreen(it) }
        val r = Rect().also { node.getBoundsInScreen(it) }
        if (r.width() <= 0 || r.height() <= 0) return false
        val headerBottom = byLabel(root) { it == "Main menu" }?.let { Rect().also { hr -> it.getBoundsInScreen(hr) }.bottom } ?: 0
        val topMin = maxOf(wvRect.top, headerBottom, 210)
        val botMax = if (wvRect.bottom > topMin) wvRect.bottom else 2200
        return r.top >= topMin + 4 && r.bottom <= botMax - 4
    }

    private fun findWebView(n: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (n == null || depth > 20) return null
        if (n.className?.toString()?.endsWith("WebView") == true) return n
        for (i in 0 until n.childCount) findWebView(n.getChild(i), depth + 1)?.let { return it }
        return null
    }

    private fun waitSkillsPage(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val url = urlBar(root)?.lowercase()
        if (url != null && "skills" !in url) return null
        if (isSkillFormOpen(root)) {
            if (now - r.stepSince > 1_000L) {
                val back = findSkillFormBack(root)
                if (back != null) press(back)
                else if (skillV2) {
                    // 103/1.3 A form left open and scrolled down has its header out of the tree: scroll up, and after a while use the system Back, which leaves the form.
                    scrollUpWebView(root, r, now)
                    if (now - r.stepSince > 6_000L && r.skillBackAt == 0L) { r.skillBackAt = now; performGlobalAction(GLOBAL_ACTION_BACK) }
                }
            }
            return null
        }
        // Require the list sections ("Installed (" or "All (") so we never inspect before skills data loads.
        val listLoaded = byLabel(root) { it.startsWith("All (") || it.startsWith("Installed (") } != null
        if (findCreateButton(root) != null && listLoaded) {
            return Result(Step.WAIT_SKILLS_PAGE, true)
        }
        if (now - r.stepSince > 2_000L) nudgeWebView(root, r, now)
        return null
    }

    private fun deleteSkillStep(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val spec = r.skill ?: return Result(Step.DELETE_SKILL, false, "no skill spec")
        if (r.skillDeleteConfirmTappedAt != 0L) {
            if (now - r.skillDeleteConfirmTappedAt < 600L) return null
            val dialogGone = byLabel(root) { it.startsWith("Delete skill") } == null
            val gone = findInstalledSkillRow(root, spec.name) == null && dialogGone && findCreateButton(root) != null
            if (gone) return Result(Step.DELETE_SKILL, true)
            if (dialogGone && now - r.skillDeleteConfirmTappedAt > 4_000L && findInstalledMoreOptions(root, spec.name) != null) {
                r.skillDeleteConfirmTappedAt = 0L
                r.skillDeleteMenuTappedAt = 0L
                r.skillMoreTappedAt = 0L
                r.skillMenuScrollAt = 0L
                return null
            }
            if (now - r.skillDeleteConfirmTappedAt > 3_000L) nudgeWebView(root, r, now)
            return null
        }
        findDeleteDialogButton(root)?.let { confirmBtn ->
            // Wait for modal open animation to settle before pressing Delete.
            if (r.skillDeleteMenuTappedAt != 0L && now - r.skillDeleteMenuTappedAt < 700L) return null
            if (!isVisibleInWebView(root, confirmBtn)) return null
            val rect = Rect().also { confirmBtn.getBoundsInScreen(it) }
            r.skillDeleteConfirmTappedAt = now
            JarvisLog.i("GeminiStep", "confirming skill delete at ${rect.centerX()},${rect.centerY()}")
            press(confirmBtn)
            return null
        }
        // Do not touch screen or fall back while waiting for Delete confirmation modal after tapping menu item.
        if (r.skillDeleteMenuTappedAt != 0L) {
            if (now - r.skillDeleteMenuTappedAt < 3_000L) return null
            r.skillDeleteMenuTappedAt = 0L
            r.skillMoreTappedAt = 0L
            r.skillMenuScrollAt = 0L
            return null
        }
        findDeleteMenuItem(root)?.let { delItem ->
            if (skillV2) {
                // 103/1.1 The menu is a scrollable popup and Delete is its last item: for a row low on the page it starts below the popup's edge. Scroll the popup once, then tap where Delete now is.
                if (r.skillMenuScrollAt == 0L) {
                    r.skillMenuScrollAt = now
                    swipeInMenu(root)
                    return null
                }
                if (now - r.skillMenuScrollAt < 900L) return null
            }
            r.skillDeleteMenuTappedAt = now
            JarvisLog.i("GeminiStep", "tapping Delete menu item")
            press(delItem)
            return null
        }
        // Wait cleanly for More options popup menu instead of nudging (which dismisses popup menus).
        if (r.skillMoreTappedAt != 0L) {
            if (now - r.skillMoreTappedAt < 2_500L) return null
            r.skillMoreTappedAt = 0L
            r.skillMenuScrollAt = 0L
            return null
        }
        findInstalledMoreOptions(root, spec.name)?.let { more ->
            r.skillMoreTappedAt = now
            more.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            JarvisLog.i("GeminiStep", "tapping More options for ${spec.name}")
            press(more)
            return null
        }
        // Only treat as absent when we are cleanly on the Skills list (not mid-menu/dialog).
        if (findCreateButton(root) != null) {
            val hasInstalledHeader = byLabel(root) { it.startsWith("Installed (") } != null
            val hasAllHeader = byLabel(root) { it.startsWith("All (") } != null
            if (hasInstalledHeader && !hasAllHeader && r.skillScrollTries < 2) {
                r.skillScrollTries++
                webScroll(root, forward = true)
                return null
            }
            return Result(Step.DELETE_SKILL, true, note = "not installed")
        }
        return null
    }

    private fun openCreateSkillStep(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        if (isSkillFormOpen(root)) return Result(Step.OPEN_CREATE_SKILL, true)
        // 103/1.3 After a delete a "Skill deleted" bar covers the top of the page, where the create "+" is: a tap there lands on the bar. Wait for it to go.
        if (skillV2 && now - r.stepSince < SKILL_BAR_WAIT_MS) {
            val bar = byLabel(root) { t -> listOf("skill deleted", "skill created", "skill saved", "skill added").any { t.contains(it, ignoreCase = true) } }
            if (bar != null) {
                // 103/1.6 A horizontal swipe on the bar closes it at once (found on the Pixel); until it works the wait above is the fallback.
                if (now - r.skillBarSwipeAt > 1_500L) { r.skillBarSwipeAt = now; swipeAway(bar) }
                return null
            }
        }
        byLabel(root) { it.equals("Create manually", ignoreCase = true) }?.let { item ->
            // 103/1.3 The menu pops in from the "+": a tap on its item while it is still moving misses, so give it a moment.
            if (skillV2 && r.skillCreateTappedAt != 0L && now - r.skillCreateTappedAt < 900L) return null
            if (r.skillCreateManualTappedAt == 0L || now - r.skillCreateManualTappedAt > 2_500L) {
                r.skillCreateManualTappedAt = now
                if (r.keyboardHiddenAt == 0L) {
                    r.keyboardHiddenAt = now
                    softKeyboardController.showMode = SHOW_MODE_HIDDEN
                }
                JarvisLog.i("GeminiStep", "tapping Create manually")
                press(item)
            }
            return null
        }
        if (r.skillCreateManualTappedAt != 0L && now - r.skillCreateManualTappedAt < 2_500L) {
            if (now - r.skillCreateManualTappedAt > 1_200L) nudgeWebView(root, r, now)
            return null
        }
        findCreateButton(root)?.let { create ->
            if (r.skillCreateTappedAt == 0L || now - r.skillCreateTappedAt > 2_500L) {
                r.skillCreateTappedAt = now
                JarvisLog.i("GeminiStep", "tapping Create button")
                press(create)
            }
            return null
        }
        if (now - r.stepSince > 1_500L) nudgeWebView(root, r, now)
        return null
    }

    /** 103/1.5 Which of the skills Jarvis knows are on Gemini's Skills list: read, and recorded in MemorySettings.skillInGemini. Nothing on the page is touched. */
    private fun checkSkillsStep(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val names = r.checkNames ?: return Result(Step.CHECK_SKILLS, false, "no skills to look for")
        if (now - r.stepSince < 1_500L) return null // the rows come after the "Installed (n)" heading
        val header = byLabel(root) { it.startsWith("Installed (") }?.let { nodeText(it) }
        val expected = header?.substringAfter('(')?.substringBefore(')')?.toIntOrNull()
        val labels = ArrayList<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60) return
            if (n.className?.toString()?.endsWith("Button") == true && n.isClickable) labels += nodeText(n)
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        val found = names.filter { name -> labels.any { (it == name || it.startsWith("$name,")) && !it.startsWith("Add ") } }
        // The count in the heading says how many rows to expect; wait for them (a few seconds at most) before saying one is missing.
        if (expected != null && found.size < expected && found.size < names.size && now - r.stepSince < 6_000L) return null
        val settings = AndroidPlatform.jarvis(this).memory.settings
        names.forEach { settings.setSkillInGemini(it, if (it in found) "yes" else "no") }
        val missing = names - found.toSet()
        return Result(Step.CHECK_SKILLS, missing.isEmpty(), if (missing.isEmpty()) "Gemini has all ${names.size} skills." else "Gemini is missing: ${missing.joinToString()}. Recreate them from the Skill screen.")
    }

    private fun skillPlaceholder(idx: Int, text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return true
        return when (idx) {
            0 -> t.startsWith("Name your skill", ignoreCase = true)
            1 -> t.startsWith("Describe what your skill", ignoreCase = true)
            else -> t.startsWith("Describe what you want Gemini", ignoreCase = true)
        }
    }

    private fun skillFieldMatches(field: AccessibilityNodeInfo, want: String, idx: Int): Boolean {
        val current = field.text?.toString()?.trim().orEmpty()
        if (skillPlaceholder(idx, current)) return false
        val w = want.trim()
        return when (idx) {
            0 -> current == w
            1 -> w.take(24) in current && current.length >= minOf(w.length, 40)
            else -> {
                val head = w.take(24)
                head in current && current.length >= minOf((w.length - 300).coerceAtLeast((w.length * 7) / 10), if (skillV2) SKILL_TEXT_READ_MAX else 20_000) // Chrome gives accessibility at most 10,000 characters of a field
            }
        }
    }

    private fun fillSkillStep(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val spec = r.skill ?: return Result(Step.FILL_SKILL, false, "no skill spec")
        if (r.keyboardHiddenAt == 0L) {
            r.keyboardHiddenAt = now
            softKeyboardController.showMode = SHOW_MODE_HIDDEN
            return null
        }
        if (now - r.keyboardHiddenAt < 400L) return null
        val fields = webEditTexts(root)
        if (fields.size < 3) return null
        val targets = listOf(spec.name, spec.description, spec.instructions)
        while (r.skillFieldIdx < 3) {
            val idx = r.skillFieldIdx
            val field = fields[idx]
            val want = targets[idx]
            if (skillFieldMatches(field, want, idx)) {
                r.skillFieldIdx++
                r.skillFieldClipAt = 0L
                r.skillFieldPasteAt = 0L
                r.skillFieldRetries = 0
                continue
            }
            if (r.skillFieldClipAt == 0L) {
                val rect = Rect().also { field.getBoundsInScreen(it) }
                if (rect.height() <= 8 || !isVisibleInWebView(root, field)) {
                    field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                    if (now - r.skillNudgeAt >= 1_000L) {
                        if (!webScroll(root, forward = true)) nudgeWebView(root, r, now) else r.skillNudgeAt = now
                    }
                    return null
                }
                copyText(this, want, sensitive = false)
                field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                press(field)
                field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                r.skillFieldClipAt = now
                return null
            }
            if (now - r.skillFieldClipAt < 500L) return null
            if (r.skillFieldPasteAt == 0L) {
                val existing = field.text?.toString().orEmpty()
                if (existing.isNotEmpty() && !skillPlaceholder(idx, existing)) {
                    val sel = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, existing.length)
                    }
                    field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
                }
                field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                r.skillFieldPasteAt = now
                return null
            }
            if (now - r.skillFieldPasteAt < 1_200L) return null
            if (want.length <= MAX_SET_TEXT_CHARS && r.skillFieldRetries == 0) {
                r.skillFieldRetries++
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, want) }
                field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                r.skillFieldPasteAt = now
                return null
            }
            if (r.skillFieldRetries < 2) {
                r.skillFieldRetries++
                r.skillFieldClipAt = 0L
                r.skillFieldPasteAt = 0L
                return null
            }
            val label = listOf("Name", "Description", "Instructions")[idx]
            return Result(Step.FILL_SKILL, false, "could not fill $label")
        }
        return Result(Step.FILL_SKILL, true)
    }

    private fun saveSkillStep(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val spec = r.skill ?: return Result(Step.SAVE_SKILL, false, "no skill spec")
        val saveBtn = findSkillSave(root)
        if (r.skillSaveTappedAt != 0L) {
            if (now - r.skillSaveTappedAt < 800L) return null
            val backOnList = (if (skillV2) !isSkillFormOpen(root) else byLabel(root) { it == "Back to Skills" } == null) &&
                findCreateButton(root) != null &&
                findInstalledSkillRow(root, spec.name) != null
            val savedInPlace = saveBtn != null && isVisibleInWebView(root, saveBtn) && !saveBtn.isEnabled && now - r.skillSaveTappedAt >= 1_500L
            if (backOnList || savedInPlace) {
                val settings = AndroidPlatform.jarvis(this).memory.settings
                val entry = com.kbhatiya999.jarvis.core.memory.GeminiSkill.find(spec.name)
                if (entry == null || entry.requiresContractSync) {
                    settings.skillAdded = true
                    settings.skillPendingVerify = true
                } else {
                    settings.setSkillLocalVersion(entry.name, entry.version)
                }
                return Result(Step.SAVE_SKILL, true)
            }
            if (now - r.skillSaveTappedAt > 4_000L && r.skillSaveTries < 2 && saveBtn != null && saveBtn.isEnabled) {
                if (!isVisibleInWebView(root, saveBtn)) {
                    scrollUpWebView(root, r, now)
                } else {
                    r.skillSaveTries++
                    r.skillSaveTappedAt = now
                    JarvisLog.i("GeminiStep", "retrying Save skill tap (${r.skillSaveTries})")
                    press(saveBtn)
                }
            }
            return null
        }
        if (now - r.stepSince < 700L) return null
        if (saveBtn == null || !isVisibleInWebView(root, saveBtn)) {
            findSkillFormBack(root)?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            saveBtn?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            scrollUpWebView(root, r, now)
            return null
        }
        if (!saveBtn.isEnabled) return null
        val saveRect = Rect().also { saveBtn.getBoundsInScreen(it) }
        r.skillSaveTappedAt = now
        r.skillSaveTries = 1
        JarvisLog.i("GeminiStep", "tapping ${if (skillV2) "Create (save)" else "Save skill"} at ${saveRect.centerX()},${saveRect.centerY()}")
        press(saveBtn)
        return null
    }

    // ---- 55/1.2 Chrome Aura Memory OAuth automation (Auth0 -> Continue with Neo4j Aura -> Continue with Google -> Google account -> Accept)

    private fun hasAuraLoginUi(root: AccessibilityNodeInfo): Boolean =
        byLabel(root) {
            "Continue with Neo4j Aura" in it ||
                it == "Continue with Google" ||
                it == "Authorize App" ||
                it == "Choose an account" ||
                (it == "Accept" && byLabel(root) { d -> d == "Decline" } != null) ||
                "Log in to aura-mcp" in it
        } != null

    /** Small nudge in upper-middle WebView (avoids Neo4j's bottom cookie banner). */
    private fun nudgeTopWebView(root: AccessibilityNodeInfo, r: Run, now: Long) {
        if (now - r.skillNudgeAt < 1_500L) return
        val wv = findWebView(root) ?: root
        val rect = Rect().also { wv.getBoundsInScreen(it) }
        if (rect.width() <= 0 || rect.height() <= 300) return
        r.skillNudgeAt = now
        val x = rect.exactCenterX()
        val y = rect.top + rect.height() * 0.30f
        val stroke = GestureDescription.StrokeDescription(Path().apply { moveTo(x, y); lineTo(x, y - 40f) }, 0, 80)
        val builder = GestureDescription.Builder().addStroke(stroke)
        if (android.os.Build.VERSION.SDK_INT >= 30) wv.window?.displayId?.let { builder.setDisplayId(it) }
        dispatchGesture(builder.build(), null, null)
        JarvisLog.i("GeminiStep", "nudged Aura WebView for AX refresh")
    }

    private fun findClickableEmailNode(root: AccessibilityNodeInfo, emailLower: String): AccessibilityNodeInfo? {
        fun walk(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (n == null || depth > 60) return null
            val t = nodeText(n).lowercase()
            if (emailLower in t && "use another account" !in t && "remove" !in t) return n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)?.let { return it }
            return null
        }
        return walk(root, 0)
    }

    private fun waitAuraPageStep(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        if (!GeminiDrive.isAuraLoginPage(urlBar(root), hasAuraLoginUi(root))) return null
        if (hasAuraLoginUi(root)) return Result(Step.WAIT_AURA_PAGE, true)
        if (now - r.stepSince > 1_500L) nudgeTopWebView(root, r, now)
        return null
    }

    private fun auraSignInStep(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val url = urlBar(root)?.lowercase()
        // Never attempt passwords, 2FA, or CAPTCHA: hand back cleanly to the user.
        if (byLabel(root) { "Enter your password" in it || "2-Step Verification" in it || "Verify it's you" in it || "Enter password" in it } != null) {
            return Result(Step.AURA_SIGN_IN, false, "Google asked to verify your account; finish in Chrome")
        }
        // 1) Auth0 Consent: Authorize App -> Accept
        if (url?.contains("/consent") == true || byLabel(root) { it == "Authorize App" || it == "Decline" } != null) {
            val accept = findButtonByLabel(root, "Accept") ?: return null
            if (!isVisibleInWebView(root, accept)) return null
            if (r.auraConsentTappedAt == 0L || now - r.auraConsentTappedAt > 4_000L) {
                r.auraConsentTappedAt = now
                r.auraSubmittedAt = now
                JarvisLog.i("GeminiStep", "tapping Aura Accept consent")
                press(accept)
            }
            return null
        }
        // 2) Google Sign-In account chooser / Continue
        if (url?.contains("accounts.google.com") == true) {
            val want = r.expected?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            if (want != null && byLabel(root) { want in it.lowercase() } != null) {
                val cont = findButtonByLabel(root, "Continue") ?: findButtonByLabel(root, "Allow")
                if (cont != null && isVisibleInWebView(root, cont)) {
                    if (r.auraAccountTappedAt == 0L || now - r.auraAccountTappedAt > 4_000L) {
                        r.auraAccountTappedAt = now
                        r.auraSubmittedAt = now
                        JarvisLog.i("GeminiStep", "tapping Google Continue for saved email")
                        press(cont)
                    }
                    return null
                }
                val row = findClickableEmailNode(root, want)
                if (row != null && isVisibleInWebView(root, row)) {
                    if (r.auraAccountTappedAt == 0L || now - r.auraAccountTappedAt > 3_500L) {
                        r.auraAccountTappedAt = now
                        r.auraSubmittedAt = now
                        JarvisLog.i("GeminiStep", "picking saved Google email in chooser")
                        press(row)
                    }
                    return null
                }
            }
            if (byLabel(root) { it == "Choose an account" } != null) {
                return Result(Step.AURA_SIGN_IN, false, "pick your Google account in Chrome")
            }
        }
        // 3) Neo4j login: Continue with Google
        findButtonByLabel(root, "Continue with Google")?.let { googleBtn ->
            if (!isVisibleInWebView(root, googleBtn)) return null
            if (r.auraGoogleTappedAt == 0L || now - r.auraGoogleTappedAt > 3_500L) {
                r.auraGoogleTappedAt = now
                r.auraSubmittedAt = now
                JarvisLog.i("GeminiStep", "tapping Continue with Google on Neo4j login")
                press(googleBtn)
            }
            return null
        }
        // 4) Auth0 initial federation screen: Continue with Neo4j Aura
        byLabel(root) { "Continue with Neo4j Aura" in it }?.let { neoBtn ->
            if (!isVisibleInWebView(root, neoBtn)) return null
            if (r.auraNeoTappedAt == 0L || now - r.auraNeoTappedAt > 3_500L) {
                r.auraNeoTappedAt = now
                JarvisLog.i("GeminiStep", "tapping Continue with Neo4j Aura")
                press(neoBtn)
            }
            return null
        }
        if (now - r.stepSince > 1_500L) nudgeTopWebView(root, r, now)
        return null
    }

    /** Pastes [Run.prompt] from clipboard into the chat box (avoiding Binder Bundle size limits on large prompts), falling back to ACTION_SET_TEXT only for <= 4,000 chars. Null: no field yet or waiting for paste. */
    private fun fill(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val field = inputField(root) ?: return null
        val prompt = r.prompt.orEmpty()
        val existing = if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
        val key = prompt.trim().take(20)
        if (key.isNotEmpty() && key in existing) return Result(Step.FILL, true, if (r.nativePastedAt > 0L) "pasted" else "")
        if (prompt.isEmpty()) return Result(Step.FILL, true)
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (r.nativePastedAt == 0L) {
            r.nativePastedAt = now
            if (existing.isNotEmpty()) {
                val sel = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, existing.length)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, existing.length)
                }
                field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
            }
            field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            return null
        }
        if (now - r.nativePastedAt < 1_000L) return null
        val text = if (existing.isBlank()) prompt else existing + "\n" + prompt
        if (text.length > MAX_SET_TEXT_CHARS) return Result(Step.FILL, false, "prompt too large to set directly; copied on clipboard")
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        val ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return Result(Step.FILL, ok, if (ok) "" else "the field did not take the text")
    }

    /** 14/9.1 The microphone of the composer: "Microphone" in the Gemini app (left of Live), "Dictate" or a microphone label on the web page. A real tap on the web, as for Send. */
    private fun micStep(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val button = byLabel(root) { it.equals("Microphone", true) || it.equals("Dictate", true) || it.equals("Use microphone", true) || it.equals("Voice input", true) }
            ?: return if (now - r.stepSince > MIC_WAIT_MS) Result(Step.MIC, false, "no microphone button found") else null
        return Result(Step.MIC, if (r.web) press(button) else tap(button))
    }

    private fun live(root: AccessibilityNodeInfo): Result? {
        if (toolbar(root) == null) return null
        val button = byLabel(root) { it == "Open Gemini Live" || it == "Gemini Live" } ?: return null
        return Result(Step.LIVE, tap(button))
    }

    /**
     * 13/6.1 First the picture at the toolbar's right end is tapped (only on the new-chat screen: in a conversation that spot is "More options"), then the account panel's email is read. A wrong account stops the
     * run before anything is typed, sent or spoken ([GeminiDrive.afterCheck], strict: an unreadable one stops a run that sends). 13/6.2 With switching on, a wrong account is switched once: the panel's account
     * list is opened, the row holding the person's email is tapped, and the check starts again on the new chat screen. Never "Add account".
     */
    private fun checkAccount(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        if (r.expandedAt != 0L) return pickAccount(root, r, now)
        if (r.tapped == 0L) {
            val bar = toolbar(root) ?: return null
            if (!newChat(root)) return null // waits for the new-chat screen; times out as unreadable
            val rect = Rect().also { bar.getBoundsInScreen(it) }
            if (rect.width() <= 0 || rect.height() <= 0) return null
            // 13/7.2: Gemini slides in from the side; a tap while it moves misses (toolbar seen at x 148). Wait until the toolbar starts at the screen's left edge.
            if (rect.left > 4) return null
            // 13/7.2: the avatar has no label. It sits right of "New temporary chat", by 0.15 of the distance from "Open sidebar" to it (dump: sidebar 98, temporary chat 865, avatar 980, all at y 237).
            // Measured from these two nodes, so the tap uses the same coordinates as the nodes (the toolbar's own bounds and the service's density gave wrong spots: 1033, 1079).
            val side = byLabel(root) { it == "Open sidebar" }; val temp = byLabel(root) { it == "New temporary chat" }
            if (side == null || temp == null) return null
            val a = Rect().also { side.getBoundsInScreen(it) }; val b = Rect().also { temp.getBoundsInScreen(it) }
            JarvisLog.i("GeminiAccount", "toolbar ${rect.toShortString()} sidebar ${a.toShortString()} temp ${b.toShortString()}")
            val x = b.exactCenterX() + (b.exactCenterX() - a.exactCenterX()) * 0.15f; val y = b.exactCenterY()
            r.tapped = now
            JarvisLog.i("GeminiAccount", "avatar tap at ${x.toInt()},${y.toInt()}: ${gesture(x, y, temp)}")
            return null
        }
        // 13/7.2: the account panel showed on screen while the active window's tree still had the chat (seen on the Pixel), so every window of the Gemini app is looked at, refreshed.
        val roots = panelRoots(root)
        val panelEmail = roots.firstNotNullOfOrNull { w -> w.findAccessibilityNodeInfosByViewId(PANEL_EMAIL_ID).firstOrNull()?.text?.toString() }
        val email = GeminiAccountCheck.emailIn(listOfNotNull(panelEmail)) ?: roots.firstNotNullOfOrNull { GeminiAccountCheck.emailIn(texts(it)) }
        if (email == null && now - r.tapped > 2_000 && !r.panelLogged) {
            r.panelLogged = true
            val all = if (android.os.Build.VERSION.SDK_INT >= 30) { val m = windowsOnAllDisplays; (0 until m.size()).flatMap { i -> m.valueAt(i).map { m.keyAt(i) to it } } } else windows.map { 0 to it }
            JarvisLog.i("GeminiAccount", "no account panel yet; windows: " + all.joinToString { (d, w) -> "d$d t${w.type} '${w.title}' ${w.root?.packageName} active=${w.isActive}" } + "; active root " + root.packageName + " " + (root.window?.title))
        }
        if (email == null && now - r.tapped <= READ_MS) return null
        val verdict = GeminiAccountCheck.verdict(r.expected, email)
        noteAccountVerdict(verdict)
        JarvisLog.i("GeminiAccount", "checked: ${verdict::class.simpleName}${if (r.switched) " (after switching)" else ""}") // the email itself stays out of the log
        val sends = r.steps.any { it == Step.SEND || it == Step.SPEAK }
        // 13/7.2: on the Pixel the account panel opens on screen but its window never reaches this service (Android keeps it from it), so the account is unreadable every time. Not strict: an
        // unreadable account goes on with a note, as on the web; a wrong one that is read still stops.
        when (val next = GeminiDrive.afterCheck(verdict, sends, strict = false, canSwitch = r.switchAccount && !r.switched && email != null, sendUnreadable = r.sendUnreadable)) {
            GeminiDrive.Next.Switch -> {
                val header = panelRoots(root).firstNotNullOfOrNull { it.findAccessibilityNodeInfosByViewId(PANEL_HEADER_ID).firstOrNull() }
                if (header == null) { performGlobalAction(GLOBAL_ACTION_BACK); r.stop = GeminiAccountCheck.lineFor(verdict, web = false) + " I could not open the account list, so I did not type or send anything. $COPIED"; return Result(Step.CHECK_ACCOUNT, true) }
                tap(header) // expands the list of accounts on the phone
                r.expandedAt = now
                return null
            }
            is GeminiDrive.Next.Stop -> { performGlobalAction(GLOBAL_ACTION_BACK); r.stop = next.line + " $COPIED" }
            is GeminiDrive.Next.TypeOnly -> { performGlobalAction(GLOBAL_ACTION_BACK); typeOnly(r, next.line) }
            is GeminiDrive.Next.Continue -> { performGlobalAction(GLOBAL_ACTION_BACK); r.accountLine = if (r.switched) "Switched the Gemini app to your account. " + verdict.line else (next.note ?: verdict.line) }
        }
        return Result(Step.CHECK_ACCOUNT, email != null)
    }

    /** The Gemini app's windows, freshly read: the active one first, then any other window of the app (the account panel). */
    private fun panelRoots(active: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        active.refresh()
        // windows lists the default display only; this phone's outer screen is another display, so all displays are read (API 30+).
        val all = if (android.os.Build.VERSION.SDK_INT >= 30) { val m = windowsOnAllDisplays; (0 until m.size()).flatMap { m.valueAt(it) } } else windows
        val others = all.mapNotNull { it.root }.filter { it.packageName?.toString() in APP_PACKAGES && it != active }.onEach { it.refresh() }
        return listOf(active) + others
    }

    /** 13/6.2 In the expanded account list: taps the row whose email is the person's, then starts the check again (once). If that row is not there, closes the panel and stops. */
    private fun pickAccount(root: AccessibilityNodeInfo, r: Run, now: Long): Result? {
        val want = r.expected?.trim()?.lowercase() ?: return null
        val row = panelRoots(root).firstNotNullOfOrNull { w -> w.findAccessibilityNodeInfosByViewId(ACCOUNT_ROW_EMAIL_ID).firstOrNull { it.text?.toString()?.trim()?.lowercase() == want } }
        if (row == null) {
            if (now - r.expandedAt < READ_MS) return null
            performGlobalAction(GLOBAL_ACTION_BACK)
            r.stop = "The Gemini app is on another account and yours is not in its account list, so I did not type or send anything."
            return Result(Step.CHECK_ACCOUNT, true, "account not in the list")
        }
        JarvisLog.i("GeminiAccount", "switching to the person's account")
        tap(row) // the row itself or its clickable parent (og_bento_available_account_root)
        r.switched = true; r.expandedAt = 0L; r.tapped = 0L
        return null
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
        return gesture(r.exactCenterX(), r.exactCenterY(), node)
    }

    /** A real tap at the middle of [node] (13/2.1: on the web page an accessibility click on Send reported success and did nothing). */
    private fun press(node: AccessibilityNodeInfo): Boolean {
        val r = Rect().also { node.getBoundsInScreen(it) }
        if (r.width() <= 0 || r.height() <= 0) return tap(node)
        return gesture(r.exactCenterX(), r.exactCenterY(), node)
    }

    /** A tap at (x, y) on the screen that shows [on]: this phone has two screens, and a gesture with no display goes to the default one (the inner screen). */
    private fun gesture(x: Float, y: Float, on: AccessibilityNodeInfo): Boolean {
        val stroke = GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, 60)
        val builder = GestureDescription.Builder().addStroke(stroke)
        if (android.os.Build.VERSION.SDK_INT >= 30) on.window?.displayId?.let { builder.setDisplayId(it) }
        return dispatchGesture(builder.build(), null, null)
    }

    private fun finish(r: Run, timedOut: Boolean, silent: Boolean = false) {
        if (r.keyboardHiddenAt != 0L) softKeyboardController.showMode = SHOW_MODE_AUTO
        JarvisLog.i("GeminiStep", "finish timedOut=$timedOut results=${r.results.size} stop=${r.stop != null}")
        if (run === r) run = null
        handler.removeCallbacks(tick)
        if (run == null) setIdleServiceInfo()
        if (silent) return
        if (afterSkillRun(r, timedOut)) return
        val said = (GeminiDrive.summary(r.results, r.accountLine) + (r.stop?.let { " $it" } ?: "")).trim()
        val memory = AndroidPlatform.jarvis(this).memory
        r.reply?.takeIf { it.isNotBlank() }?.let { memory.geminiAnswered(it, web = r.web) }
        val line = when {
            said.isNotBlank() && !timedOut -> said
            said.isNotBlank() -> "$said I stopped waiting for the rest."
            timedOut -> if (r.auraLogin) "Could not reach Aura's sign-in screen in Chrome." else "I could not reach the Gemini screen, so I did nothing."
            else -> return
        }
        if (!r.auraLogin) memory.geminiHelperSaid(line)
        say(this, line)
        if (r.stop != null) comeBack() // 14/10.2 a wrong account sends nothing and brings the person back to Jarvis
    }

    /** 103/1.3 How a skill run went: "ok" when it saved, else "failed: " and the step that did not work. */
    private fun skillOutcome(r: Run, timedOut: Boolean): String {
        if (r.results.lastOrNull { it.step == Step.SAVE_SKILL }?.ok == true) return "ok"
        val bad = r.results.firstOrNull { !it.ok && it.step != Step.CHECK_ACCOUNT } // a failed account check alone is only a warning
        val why = when {
            bad != null -> bad.step.name.lowercase().replace('_', ' ') + if (bad.note.isNotBlank()) " (${bad.note})" else ""
            r.stop != null -> r.stop!!
            timedOut -> "timed out at " + (r.steps.firstOrNull()?.name?.lowercase()?.replace('_', ' ') ?: "the end")
            else -> "stopped"
        }
        return "failed: $why"
    }

    /**
     * 103/1.3 A skill run ended: keep its outcome (MemorySettings.skillRecreate), then start the next skill of the batch in the same page. A skill that fails does not stop the others, only a wrong account does.
     * Returns true when this run belonged to a batch of several and the batch's own line was said (or the next skill started), so the single-run line is not said as well.
     */
    private fun afterSkillRun(r: Run, timedOut: Boolean): Boolean {
        val spec = r.skill ?: return false
        val settings = AndroidPlatform.jarvis(this).memory.settings
        if (r.phase == 1) {
            // A batch deletes every skill first and creates them after, so the page is not changed between a delete and its create. A skill that could not be deleted is not created twice.
            if (r.results.lastOrNull { it.step == Step.DELETE_SKILL }?.ok == true) settings.setSkillRecreate(spec.name, "deleted")
            else skillOutcome(r, timedOut).let { settings.setSkillRecreate(spec.name, it); r.skip += spec.name; r.batchLog += spec.name to it }
        } else {
            val outcome = skillOutcome(r, timedOut)
            settings.setSkillRecreate(spec.name, outcome)
            r.batchLog += spec.name to outcome
        }
        var next = if (r.stop == null) r.queue.removeFirstOrNull() else null
        while (next != null && next.phase == 2 && next.spec.name in r.skip) next = r.queue.removeFirstOrNull()
        if (next != null) {
            settings.setSkillRecreate(next.spec.name, if (next.phase == 1) "deleting" else "running")
            run = Run(
                steps = ArrayDeque(stepsFor(next.phase, checkAccount = false)), prompt = null, expected = r.expected,
                until = System.currentTimeMillis() + SKILL_WINDOW_MS, web = true, skill = next.spec, skillUiV2 = r.skillUiV2,
                queue = r.queue, batchTotal = r.batchTotal, batchLog = r.batchLog, phase = next.phase, skip = r.skip,
            )
            JarvisLog.i("GeminiStep", "next ${if (next.phase == 1) "delete" else "create"} ${next.spec.name} (${r.queue.size} left)")
            setActiveServiceInfo()
            kick()
            return true
        }
        r.queue.forEach { settings.setSkillRecreate(it.spec.name, "failed: not run (${r.stop})") }
        r.queue.clear()
        if (r.batchTotal <= 1) return false
        val failed = r.batchLog.filter { it.second != "ok" }
        val line = "Recreated ${r.batchTotal - failed.size} of ${r.batchTotal} skills." +
            if (failed.isEmpty()) "" else " Not done: ${failed.joinToString { it.first }}. Open the Skill screen and tap Recreate again on each."
        AndroidPlatform.jarvis(this).memory.geminiHelperSaid(line)
        say(this, line)
        return true
    }

    companion object {
        /** 103/1.3 The steps of one job: phase 1 is the delete half of a recreate, phase 2 the create half, 0 all of it. */
        private fun stepsFor(phase: Int, checkAccount: Boolean): List<Step> = GeminiDrive.planRecreateSkillWeb(checkAccount).filter { st ->
            when (phase) {
                1 -> st != Step.OPEN_CREATE_SKILL && st != Step.FILL_SKILL && st != Step.SAVE_SKILL
                2 -> st != Step.CHECK_ACCOUNT && st != Step.DELETE_SKILL
                else -> true
            }
        }

        private val APP_PACKAGES = setOf("com.google.android.googlequicksearchbox", "com.google.android.apps.bard")
        /** 13/4.1 Chrome only: no other browser is read. */
        private val WEB_PACKAGES = setOf("com.android.chrome")
        private const val URL_BAR_ID = "com.android.chrome:id/url_bar"
        private const val PAGE_MS = 20_000L
        private const val TASK_SWITCH_MS = 4_000L
        private const val TASK_SETTLE_MS = 700L
        private const val FILL_DELAY_MS = 1_000L
        private const val MAX_SET_TEXT_CHARS = 4_000
        private const val SEND_DELAY_MS = 1_200L
        private const val KEYBOARD_MS = 700L
        private const val SEND_RETRY_MS = 2_500L
        private const val REPLY_WAIT_MS = 180_000L
        private val STOP_LABELS = setOf("stop response", "stop generating", "stop streaming", "stop")
        private val NOISE_LABELS = setOf("copy", "share", "good response", "bad response", "show thinking", "listen", "more options", "modify response", "regenerate", "redo", "export", "you said", "gemini said")
        private const val TOOLBAR_ID = "com.google.android.googlequicksearchbox:id/assistant_robin_chat_compose_toolbar"
        private const val ZERO_STATE_ID = "com.google.android.googlequicksearchbox:id/assistant_robin_zero_state_content_sheet"
        private const val INPUT_ID = "com.google.android.googlequicksearchbox:id/assistant_robin_input_collapsed_text_half_sheet"
        private const val STEP_MS = 9_000L
        private const val MIC_WAIT_MS = 5_000L
        private const val READ_MS = 6_000L
        private const val ACCOUNT_MS = 30_000L
        private const val SPEAK_MS = 70_000L
        private const val LIVE_SETTLE_MS = 3_000L
        // 13/7.2 ids from a dump of the Gemini app's account panel and chat on the Pixel (2026-11-30)
        private const val PANEL_EMAIL_ID = "com.google.android.googlequicksearchbox:id/og_compact_header_secondary_text"
        private const val PANEL_HEADER_ID = "com.google.android.googlequicksearchbox:id/og_bento_account_management_header_container"
        private const val ACCOUNT_ROW_EMAIL_ID = "com.google.android.googlequicksearchbox:id/og_secondary_account_information"
        private const val STREAMING_ID = "com.google.android.googlequicksearchbox:id/assistant_robin_response_streaming_status_a11y"
        private const val TICK_MS = 500L
        private const val SKILL_STEP_MS = 25_000L
        /** 103/1.3 How long the create step waits for the "Skill created / deleted" bar to leave: it stays up for about 20 seconds. */
        private const val SKILL_BAR_WAIT_MS = 35_000L
        /** 103/1.1 The most of a long field's text that Chrome shows to accessibility is 10,000 characters (seen on the Pixel), so a long paste is judged by this much. */
        private const val SKILL_TEXT_READ_MAX = 9_000
        private const val SKILL_FILL_MS = 35_000L
        private const val SKILL_WINDOW_MS = 120_000L
        private const val AURA_LOGIN_STEP_MS = 45_000L
        /** 14/10.2 What sends or speaks for the person, and what only follows a send. */
        private val SENDING = setOf(Step.SEND, Step.WAIT_REPLY, Step.READ_REPLY, Step.SPEAK, Step.LIVE)
        private const val COPIED = "Your request is still copied: paste it where it belongs."
        private const val CHANNEL = "gemini-account"
        private const val A11Y_CHANNEL = "a11y-status-v2"
        private const val A11Y_NOTIFICATION_ID = 11
        @Volatile private var run: Run? = null
        @Volatile private var instance: GeminiAccountWatcher? = null

        fun isEnabled(context: Context): Boolean {
            val component = ComponentName(context, GeminiAccountWatcher::class.java)
            val full = component.flattenToString()
            val short = component.flattenToShortString()
            val enabled = Secure.getString(context.contentResolver, Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return enabled.split(':').any { raw ->
                val s = raw.trim()
                s.equals(full, ignoreCase = true) ||
                    s.equals(short, ignoreCase = true) ||
                    ComponentName.unflattenFromString(s) == component
            }
        }

        /** Temporarily enables full window/content events for GoogleHomeRoutineSetupAutomator. */
        fun setHomeSetupActive(active: Boolean) {
            val inst = instance ?: return
            if (active && !AndroidPlatform.paymentOn(inst)) inst.setActiveServiceInfo() else if (run == null || AndroidPlatform.paymentOn(inst)) inst.setIdleServiceInfo() // 107/1.1 Payment mode: nothing is read
        }

        internal fun activeInstance(): GeminiAccountWatcher? = instance

        internal fun postHomeSetupNotification(context: Context) {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(A11Y_CHANNEL, "Accessibility status", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                },
            )
            val cancel = PendingIntent.getBroadcast(
                context,
                16,
                Intent(context, GoogleHomeSetupCancelReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            nm.notify(
                HOME_SETUP_NOTIFICATION_ID,
                NotificationCompat.Builder(context, A11Y_CHANNEL)
                    .setSmallIcon(R.drawable.ic_a11y_status)
                    .setContentTitle("Setting up Google Home wake")
                    .setContentText("Setting up the \"${com.kbhatiya999.jarvis.core.RoutineTrigger.STARTER}\" routine (90s timeout)")
                    .setOngoing(true)
                    .setSilent(true)
                    .addAction(0, "Cancel", cancel)
                    .build(),
            )
        }

        internal fun cancelHomeSetupNotification(context: Context) {
            context.getSystemService(NotificationManager::class.java)?.cancel(HOME_SETUP_NOTIFICATION_ID)
        }

        private const val HOME_SETUP_NOTIFICATION_ID = 4303

        /** 72/1.9 Marks Pending and requests service disable; confirms OFF only when the observer reports it off. */
        fun disable(context: Context): Boolean {
            val inst = instance
            run = null
            inst?.handler?.removeCallbacks(inst.tick)
            A11yState.markPending(context)
            inst?.disableSelf()
            return inst != null
        }

        /** 72/1.3 Reconciles the standing status-bar notification, Quick Settings tile, alarms, and floating dot with live OS Accessibility state. */
        fun syncIndicator(context: Context) {
            A11yState.reconcile(context)
        }

        internal fun showActiveNotification(context: Context) {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(A11Y_CHANNEL, "Accessibility status", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                },
            )
            val openSettings = PendingIntent.getActivity(
                context, 11,
                Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val turnOff = PendingIntent.getBroadcast(
                context, 12,
                Intent(context, AccessibilityDisableReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            nm.notify(
                A11Y_NOTIFICATION_ID,
                NotificationCompat.Builder(context, A11Y_CHANNEL)
                    .setSmallIcon(R.drawable.ic_a11y_status)
                    .setContentTitle("Jarvis accessibility is on")
                    .setContentText("Tap Turn off before opening payment apps")
                    .setOngoing(true)
                    .setSilent(true)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(openSettings)
                    .addAction(0, "Turn off", turnOff)
                    .build(),
            )
        }

        internal fun cancelActiveNotification(context: Context) {
            context.getSystemService(NotificationManager::class.java)?.cancel(A11Y_NOTIFICATION_ID)
        }

        internal fun refreshTile(context: Context) {
            try {
                TileService.requestListeningState(context, ComponentName(context, AccessibilityTileService::class.java))
            } catch (_: Exception) {
            }
        }

        /**
         * Starts a run: [steps] in order for [GeminiAccountCheck.WINDOW_MS], typing [prompt] when a step needs it, comparing the account with [email] when it checks. Returns false when the service is
         * off (the person turns it on in Accessibility settings); nothing is read or done then.
         */
        fun start(context: Context, steps: List<Step>, prompt: String?, email: String?, web: Boolean = false, switchAccount: Boolean = false, sendUnreadable: Boolean = true, autoReturn: Boolean = false): Boolean {
            if (steps.isEmpty() || !isEnabled(context)) return false
            JarvisLog.i("GeminiStep", "start web=$web autoReturn=$autoReturn steps=$steps prompt=${prompt != null}")
            instance?.syncWatchJob?.cancel()
            run = Run(ArrayDeque(steps), prompt, email, System.currentTimeMillis() + GeminiAccountCheck.WINDOW_MS, web, switchAccount, sendUnreadable, autoReturn = autoReturn)
            instance?.let {
                it.setActiveServiceInfo()
                it.kick()
            }
            return true
        }

        /** 103/1.5 Starts the read-only run that checks Gemini's Skills list against [names]. */
        fun startSkillCheck(context: Context, email: String?, names: List<String>): Boolean {
            val steps = GeminiDrive.planCheckSkillsWeb()
            if (names.isEmpty() || !isEnabled(context)) return false
            JarvisLog.i("GeminiStep", "start skillCheck steps=$steps skills=$names")
            run = Run(ArrayDeque(steps), prompt = null, expected = email, until = System.currentTimeMillis() + SKILL_WINDOW_MS, web = true, checkNames = names)
            instance?.let {
                it.setActiveServiceInfo()
                it.kick()
            }
            return true
        }

        /** 103/1.3 True while a skill recreate run (one skill or a batch) is going. */
        fun skillRunActive(): Boolean = run?.skill != null

        /** 54/1.2 Starts the Chrome Accessibility run to delete (if present) and recreate [name] in Gemini Skills. */
        fun startSkillRecreate(context: Context, email: String?, name: String, description: String, instructions: String): Boolean =
            startSkillRecreateAll(context, email, listOf(SkillSpec(name, description, instructions)))

        /** 103/1.3 Recreates [specs] one after another in the same Skills page; each outcome lands in MemorySettings.skillRecreate. */
        fun startSkillRecreateAll(context: Context, email: String?, specs: List<SkillSpec>): Boolean {
            val jobs = if (specs.size == 1) listOf(SkillJob(specs[0], 0)) else specs.map { SkillJob(it, 1) } + specs.map { SkillJob(it, 2) }
            val steps = if (jobs.isEmpty()) emptyList() else stepsFor(jobs.first().phase, checkAccount = true)
            val settings = AndroidPlatform.jarvis(context).memory.settings
            if (specs.isEmpty() || steps.isEmpty() || !isEnabled(context)) {
                specs.forEach { settings.setSkillRecreate(it.name, "") }
                return false
            }
            JarvisLog.i("GeminiStep", "start skillRecreate steps=$steps skills=${specs.map { it.name }}")
            settings.setSkillRecreate(specs.first().name, if (jobs.first().phase == 1) "deleting" else "running")
            run = Run(
                steps = ArrayDeque(steps),
                prompt = null,
                expected = email,
                until = System.currentTimeMillis() + SKILL_WINDOW_MS,
                web = true,
                skill = specs.first(),
                queue = ArrayDeque(jobs.drop(1)),
                batchTotal = specs.size,
                phase = jobs.first().phase,
                skillUiV2 = AndroidPlatform.jarvis(context).memory.settings.geminiSkillsUiV2,
            )
            instance?.let {
                it.setActiveServiceInfo()
                it.kick()
            }
            return true
        }

        /** 55/1.2 Starts Chrome Accessibility automation for Neo4j Aura sign-in via Continue with Google using [email]. */
        fun startAuraSignIn(context: Context, email: String?): Boolean {
            val steps = GeminiDrive.planAuraLoginWeb()
            if (steps.isEmpty() || !isEnabled(context)) return false
            JarvisLog.i("GeminiStep", "start auraLogin steps=$steps")
            run = Run(
                steps = ArrayDeque(steps),
                prompt = null,
                expected = email,
                until = System.currentTimeMillis() + SKILL_WINDOW_MS,
                web = true,
                auraLogin = true,
            )
            instance?.let {
                it.setActiveServiceInfo()
                it.kick()
            }
            return true
        }

        private fun say(context: Context, text: String) {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
            // 30/3.1 a helper notice is the consequence of the person's own hand-off: the gate admits it and counts it.
            if (!AndroidPlatform.jarvis(context).memory.admit(com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin.HELPER_NOTICE, "helper-notice", text.take(60)).interrupts) return
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Gemini helper", NotificationManager.IMPORTANCE_DEFAULT))
            nm.notify(8, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle("Gemini")
                .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true)
                .setContentIntent(android.app.PendingIntent.getActivity(context, 4, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)).build())
        }
    }
}
