package com.kbhatiya999.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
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
    private class Run(val steps: ArrayDeque<Step>, val prompt: String?, val expected: String?, var until: Long, val web: Boolean = false, val switchAccount: Boolean = false, val sendUnreadable: Boolean = true) {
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
        val pkg = root.packageName?.toString()
        if (pkg !in (if (r.web) WEB_PACKAGES else APP_PACKAGES)) { skip(r, "window is $pkg"); return }
        // 13/4.1 In a browser the helper acts only while the page is Gemini; any other page is left alone and nothing on it is read.
        if (r.web && !GeminiDrive.isGeminiPage(urlBar(root), webComposer(root) != null)) { skip(r, "not the Gemini page"); return }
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
        }
        val limit = when (next) { Step.WAIT_PAGE -> PAGE_MS; Step.WAIT_REPLY -> REPLY_WAIT_MS; Step.CHECK_ACCOUNT -> ACCOUNT_MS; Step.SPEAK -> SPEAK_MS; Step.SWITCH_TASK -> if (r.web) TASK_SWITCH_MS else STEP_MS; else -> STEP_MS }
        if (result == null && now - r.stepSince > limit) result = Result(next, false, if (next == Step.WAIT_REPLY) "no finished answer" else "timed out")
        if (result == null) return
        r.results += result
        if (next == Step.FILL && result.ok) r.filledAt = now
        if (next == Step.WAIT_PAGE && result.ok) r.pageAt = now
        if (next == Step.LIVE && result.ok) r.liveAt = now
        JarvisLog.i("GeminiStep", "$next ok=${result.ok}${if (result.note.isNotEmpty()) " note=" + result.note.take(60) else ""}${result.text?.let { " chars=" + it.length } ?: ""}")
        r.steps.removeFirst()
        r.stepSince = 0
        if (next == Step.FILL && !result.ok) r.steps.remove(Step.SEND) // never press send on a chat that did not take the text
        if (next == Step.WAIT_PAGE && !result.ok) r.steps.clear() // no Gemini page: nothing to type into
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

    /** Reads the account the page is on and decides: a wrong account stops the run before anything is typed ([GeminiDrive.afterCheck]); an unreadable one goes on with a note (the address asked Google for the account). */
    private fun readPageAccount(root: AccessibilityNodeInfo, r: Run): Result {
        val email = GeminiAccountCheck.emailIn(labels(root))
        if (email == null) probe(root, "account", listOf("account", "profile"))
        val verdict = GeminiAccountCheck.verdict(r.expected, email)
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
        val key = r.prompt.orEmpty().trim().take(20)
        if (key.isNotEmpty() && key in field.text?.toString().orEmpty()) return Result(Step.FILL, true, if (r.pastedAt > 0) "pasted" else "")
        // 13/2.1: text set through accessibility showed in the box but Gemini's editor did not take it (send then did nothing). A paste of the clipboard (the hand-off already put the
        // message there) goes through the page's own input handling; setting the text is only the fallback when the paste did not land.
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (r.pastedAt == 0L) { r.pastedAt = now; field.performAction(AccessibilityNodeInfo.ACTION_PASTE); return null }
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

    private fun finish(r: Run, timedOut: Boolean) {
        if (r.keyboardHiddenAt != 0L) softKeyboardController.showMode = SHOW_MODE_AUTO
        JarvisLog.i("GeminiStep", "finish timedOut=$timedOut results=${r.results.size} stop=${r.stop != null}")
        if (run === r) run = null
        handler.removeCallbacks(tick)
        val said = (GeminiDrive.summary(r.results, r.accountLine) + (r.stop?.let { " $it" } ?: "")).trim()
        val memory = AndroidPlatform.jarvis(this).memory
        r.reply?.takeIf { it.isNotBlank() }?.let { memory.geminiAnswered(it, web = r.web) }
        val line = when {
            said.isNotBlank() && !timedOut -> said
            said.isNotBlank() -> "$said I stopped waiting for the rest."
            timedOut -> "I could not reach the Gemini screen, so I did nothing."
            else -> return
        }
        memory.geminiHelperSaid(line)
        say(this, line)
        if (r.stop != null) comeBack() // 14/10.2 a wrong account sends nothing and brings the person back to Jarvis
    }

    companion object {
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
        /** 14/10.2 What sends or speaks for the person, and what only follows a send. */
        private val SENDING = setOf(Step.SEND, Step.WAIT_REPLY, Step.READ_REPLY, Step.SPEAK, Step.LIVE)
        private const val COPIED = "Your request is still copied: paste it where it belongs."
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
        fun start(context: Context, steps: List<Step>, prompt: String?, email: String?, web: Boolean = false, switchAccount: Boolean = false, sendUnreadable: Boolean = true): Boolean {
            if (steps.isEmpty() || !isEnabled(context)) return false
            JarvisLog.i("GeminiStep", "start web=$web steps=$steps prompt=${prompt != null}")
            run = Run(ArrayDeque(steps), prompt, email, System.currentTimeMillis() + GeminiAccountCheck.WINDOW_MS, web, switchAccount, sendUnreadable)
            instance?.kick()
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
