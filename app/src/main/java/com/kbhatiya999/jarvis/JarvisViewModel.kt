package com.kbhatiya999.jarvis

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import com.kbhatiya999.jarvis.core.ActiveMode
import com.kbhatiya999.jarvis.core.LiveSession
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.ThreadIds
import com.kbhatiya999.jarvis.core.Prompts
import com.kbhatiya999.jarvis.core.Screens
import com.kbhatiya999.jarvis.core.Subscription
import com.kbhatiya999.jarvis.core.memory.Answer
import com.kbhatiya999.jarvis.core.memory.HandOff
import com.kbhatiya999.jarvis.core.memory.Router
import kotlinx.coroutines.CompletableDeferred
import dev.freellm.Provider

class JarvisViewModel(app: Application) : AndroidViewModel(app) {
    val jarvis = AndroidPlatform.jarvis(app)
    val settings = Settings(app)

    var editingKey by mutableStateOf(false)
    /** Which screen is showing over the chat: null, "settings", "memory-login", "models", "gemini-app", "gemini-connector", "gemini-skill", "accounts", "memory-export", "setup", "active", "talking", "privacy", "advanced", "contacts", "logs", "check", "languages" (24/x: Settings' pages). */
    var screen by mutableStateOf<String?>(null)

    /** The screens Back returns through, last first: a page opened from a page opened from Settings goes back page by page. */
    private val back = ArrayDeque<String?>()

    /** The inspected item ids paired 1:1 with [back], so nested Item -> Item -> Back restores each item cleanly. */
    private val backItems = ArrayDeque<String?>()

    /** Saved scroll offsets keyed by route:title so returning via Back restores the caller's scroll position. */
    internal val pageScrollOffsets = mutableMapOf<String, Int>()

    /** 47/3.3 Currently inspected item id for the `"item"` detail route. */
    var inspectedItemId by mutableStateOf<String?>(null)
        private set

    /** Opens [next] over the screen showing (or over [from], when given); Back returns there. */
    fun open(next: String, from: String? = null) {
        pageScrollOffsets.keys.removeAll { it == next || it.startsWith("$next:") }
        back.addLast(from ?: screen)
        backItems.addLast(inspectedItemId)
        screen = next
    }

    /** 47/3.3 Opens the `"item"` detail screen for [id] over the current screen (or [from]); Back restores nested items cleanly. */
    fun openItem(id: String, from: String? = null) {
        pageScrollOffsets.keys.removeAll { it == "item" || it.startsWith("item:") }
        back.addLast(from ?: screen)
        backItems.addLast(inspectedItemId)
        inspectedItemId = id
        screen = "item"
    }

    /** 31/2.4 The row of the Structure tab to scroll to once it is open (the id of a Project, Area or Routine, or "archive"); the screen clears it when it has gone there. */
    var paraFocus by mutableStateOf<String?>(null)

    /** 31/2.4 Opens the Structure tab at [id]'s home (see [com.kbhatiya999.jarvis.core.memory.ParaTree.Path.anchor]). */
    fun openPara(anchor: String?) {
        paraFocus = anchor
        go("para")
    }

    fun closeScreen() {
        screen = back.removeLastOrNull()
        inspectedItemId = backItems.removeLastOrNull()
    }

    /** 90/4.1 A page asked for inside a screen ("Week", "Waiting", `Day:4`); the screen showing it clears it. */
    class PageRequest(val page: String, val id: Long)
    var pageAsk by mutableStateOf<PageRequest?>(null)
    private var pageAskId = 0L

    /** 90/3.1 Opens [screen] at [page] from the app itself (the strip's offer), the way a voice request does. */
    fun showPage(screen: String, page: String) {
        pageAsk = PageRequest(page, -(++pageAskId))
        go(screen)
    }

    /** Goes to a top-level place from the bottom bar: Chat (null), Today or Settings. Nothing to go back through. */
    fun go(tab: String?) {
        back.clear()
        backItems.clear()
        pageScrollOffsets.clear()
        inspectedItemId = null
        screen = tab
    }
    /** Typed error attached to a specific chat thread so UI never classifies display text or user words. */
    data class TypedError(val threadId: String, val text: String, val kind: com.kbhatiya999.jarvis.domain.KeyErrorKind)

    var status by mutableStateOf("")
        private set
    /** Typed cause of [status] when [status] is an error (null otherwise). */
    var statusKind by mutableStateOf<com.kbhatiya999.jarvis.domain.KeyErrorKind?>(null)
        private set
    /** W21: plain reason voice cannot run on the current key right now (null when usable or not yet tried). */
    var voiceUnavailableReason by mutableStateOf<String?>(null)
        private set
    /** Typed cause of [voiceUnavailableReason] (null when usable or cleared). */
    var voiceUnavailableKind by mutableStateOf<com.kbhatiya999.jarvis.domain.KeyErrorKind?>(null)
        private set
    /** W22: latest typed failure for a thread; cleared immediately when the key changes so TalkShape never shows stale errors. */
    var lastTypedError by mutableStateOf<TypedError?>(null)
        private set
    /** W22: exact failure lines cleared by [onKeyChanged], so TalkShape does not re-read them from chat history. */
    var clearedFailureTexts by mutableStateOf<Set<String>>(emptySet())
        private set
    init {
        HeavyMomentStore.registerContinueHandler { continued -> sendText(continued) }
    }

    /** W20: exact thread id written by the most recent [sendText], so the home card never falls back to "Nothing sent yet." */
    var lastTypedThreadId by mutableStateOf<String?>(null)
        private set
    var connected by mutableStateOf(false)
        private set
    var listening by mutableStateOf(false)
        private set
    /** W28: true only when Talk stopped by itself after hearing nothing for the idle window. */
    var stoppedForQuiet by mutableStateOf(false)
        private set

    fun clearQuietStopNotice() {
        stoppedForQuiet = false
    }

    /** Downloading the offline speech model for "Jarvis wake up": 0..1, or null when not downloading. */
    var wakeDownload by mutableStateOf<Float?>(null)
        private set
    var wakeError by mutableStateOf<String?>(null)
        private set
    /** When the phone listens for "Jarvis ..." (ActiveMode.WAKE_*). */
    var wakeMode by mutableStateOf(jarvis.active.wakeMode)
        private set
    /** The offline speech model is on the phone (needed for any mode but off). */
    var wakeModelReady by mutableStateOf(WakeListener.Models.ready(app))
        private set

    /** Sets when Jarvis listens for its name, downloading the speech model first if that mode needs it. */
    fun chooseWakeMode(mode: String) {
        val app = getApplication<Application>()
        wakeError = null
        jarvis.active.wakeMode = mode
        wakeMode = mode
        ActiveModeService.refreshWake(app)
        if (mode != ActiveMode.WAKE_OFF && !WakeListener.Models.ready(app)) downloadModel()
    }

    fun downloadModel() {
        val app = getApplication<Application>()
        if (wakeDownload != null) return
        wakeError = null
        wakeDownload = 0f
        Thread {
            var last = 0f
            val error = WakeListener.Models.download(app) { p ->
                if (p - last >= 0.01f || p >= 1f) { last = p; main.post { wakeDownload = p } }
            }
            main.post {
                wakeDownload = null
                wakeError = error
                wakeModelReady = WakeListener.Models.ready(app)
                ActiveModeService.refreshWake(app)
            }
        }.apply { name = "jarvis-model-download"; start() }
    }

    private var session: LiveSession? = null
    // Callbacks from a session that was already replaced are ignored.
    private var currentToken = Any()
    /** 22/3.1: writes the lines of the voice talk that is open, in its own thread; null when none is. */
    private var writer: com.kbhatiya999.jarvis.core.Chats.Writer? = null
    private val main = Handler(Looper.getMainLooper())
    // "That's enough": end the chat once Jarvis's goodbye has played.
    private var endAfterTurn = false
    // W9/review: idle timeout for direct Talk sessions, matching Active mode's listen window so the mic never stays open forever.
    private var talkWindowStartedAt = 0L
    private var talkWindowVoiceBase = 0
    private var talkSessionStartedAt = 0L
    private var talkToolsPendingSince = 0L
    private val talkIdleTimeout: Runnable = Runnable {
        val s = session ?: return@Runnable
        if (!listening) return@Runnable
        val now = System.currentTimeMillis()
        val text = if (s.lastUserTextAt >= talkWindowStartedAt) s.lastUserTextAt else 0L
        val left = s.playbackRemainingMs()
        when {
            left > 0 -> main.postDelayed(talkIdleTimeout, left + 300)
            com.kbhatiya999.jarvis.core.SpeechHold.waitingForAnswer(now, s.toolsPending, talkToolsPendingSince) &&
                !com.kbhatiya999.jarvis.core.SpeechHold.ceilingReached(now, talkSessionStartedAt) ->
                main.postDelayed(talkIdleTimeout, com.kbhatiya999.jarvis.core.SpeechHold.RECHECK_MS)
            !com.kbhatiya999.jarvis.core.SpeechHold.mayEnd(now, s.lastVoiceAt, text, talkSessionStartedAt, s.voiceChunks - talkWindowVoiceBase, rantMode = s.rantMode) ->
                main.postDelayed(talkIdleTimeout, com.kbhatiya999.jarvis.core.SpeechHold.RECHECK_MS)
            else -> {
                endSession()
                stoppedForQuiet = true
                status = "Stopped because I heard nothing."
                statusKind = null
            }
        }
    }

    /** Waits until Jarvis's audio finishes playing before starting the idle listen window. */
    private val talkStartListening: Runnable = Runnable {
        val s = session ?: return@Runnable
        if (!listening) return@Runnable
        val left = s.playbackRemainingMs()
        if (left > 0) {
            main.postDelayed(talkStartListening, left + 300)
            return@Runnable
        }
        armTalkIdleTimeout()
    }

    private fun armTalkIdleTimeout() {
        val s = session ?: return
        if (!listening) return
        val now = System.currentTimeMillis()
        talkWindowStartedAt = now
        talkWindowVoiceBase = s.voiceChunks
        val waitMs = if (s.rantMode) com.kbhatiya999.jarvis.core.SpeechHold.RANT_QUIET_MS else jarvis.active.listenSeconds.coerceAtLeast(10) * 1_000L
        main.removeCallbacks(talkStartListening)
        main.removeCallbacks(talkIdleTimeout)
        main.postDelayed(talkIdleTimeout, waitMs)
    }

    /** A request is with the router or the skill: shown in the header. */
    var asking by mutableStateOf(false)
        private set

    /** A statement that would change or delete a lot of memory, waiting for the user's yes or no. */
    var pendingConfirm by mutableStateOf<ConfirmRequest?>(null)
        private set

    class ConfirmRequest(val statement: String, val answer: CompletableDeferred<Boolean>)

    /** Follows the screen a request asked for ("open the journal" by voice or typing, 09/3.5): goes there, then says it has. Cancelled in [onCleared]. */
    private val screenRequests: Subscription = jarvis.memory.screenRequest.watch { request ->
        if (request != null) {
            if (request.screen == Screens.ITEM && request.itemId != null) {
                openItem(request.itemId!!)
            } else {
                pageAsk = request.page?.let { PageRequest(it, request.id) }
                go(Screens.route(request.screen))
            }
            jarvis.memory.screenRequestHandled(request)
        }
    }

    init {
        VoiceChatService.onStopRequested = { endSession() }
        jarvis.memory.confirmer = { statement ->
            val d = CompletableDeferred<Boolean>()
            pendingConfirm = ConfirmRequest(statement, d)
            try { d.await() } finally { pendingConfirm = null }
        }
    }

    fun answerConfirm(yes: Boolean) { pendingConfirm?.answer?.complete(yes) }

    /** 10/6.2: the person's answer to "journal entry?" under a message. */
    fun answerJournal(choice: com.kbhatiya999.jarvis.core.memory.JournalChoice) {
        jarvis.memory.answerJournalAskAsync(choice) { jarvis.chats.note(Message.DECISION, it) }
    }

    // 36/2.1 The view model has no way to open Gemini or hand work to it any more (talkInGemini, micInGemini, openGemini, askGeminiNow, openGeminiNow, refreshBasics were here): the Gemini tab calls Memory itself.

    /** The mic is on: keep it working when the screen locks (a microphone foreground service). */
    private fun keepAlive(on: Boolean) {
        if (on) VoiceChatService.start(getApplication()) else VoiceChatService.stop(getApplication())
    }

    /** The Stop button: gives up on the request in progress. A tool call that already wrote stays written, and the chat shows each as saved. */
    /** A message typed in a friend's chat: sent to their Jarvis directly (no model involved), and shown in that chat. */
    fun sendToFriend(contactName: String, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val contact = jarvis.contacts.find(contactName).singleOrNull() ?: return
        viewModelScope.launch {
            val error = jarvis.relay.send(contact, t)
            // 22/3.4: into that friend's thread; a failure is a notice (ACTIVITY).
            if (error == null) jarvis.chats.add(jarvis.chats.contactThread(contact.name), Message.SENT, "To ${contact.name}'s Jarvis: $t")
            else jarvis.chats.add(ThreadIds.ACTIVITY, Message.DECISION, "Could not send to ${contact.name}'s Jarvis: $error")
        }
    }

    fun stopAsking() {
        jarvis.memory.cancelAsk()
        asking = false
    }

    fun saveKey(key: String) {
        // The key belongs to the Gemini account in use (it is also the app's key from now on).
        jarvis.memory.settings.setKey(dev.freellm.Provider.GEMINI, key.trim())
        editingKey = false
        onKeyChanged(dev.freellm.Provider.GEMINI)
    }

    /** W22: clears stale voice/quota/error UI state as soon as a provider key is saved, replaced, switched, or removed. */
    fun onKeyChanged(p: Provider) {
        if (p == Provider.GEMINI) {
            val stale = listOfNotNull(voiceUnavailableReason, lastTypedError?.text).filter { it.isNotBlank() }
            if (stale.isNotEmpty()) clearedFailureTexts = clearedFailureTexts + stale
            endSession() // reconnect with the new key next time
            status = ""
            statusKind = null
            voiceUnavailableReason = null
            voiceUnavailableKind = null
            lastTypedError = null
            com.kbhatiya999.jarvis.core.ConversationFeed.clearError()
        }
    }

    /** Settings "clear all Jarvis chats" (22/5.5): every thread but the friends' and the Gemini app's. */
    fun clearMemory() {
        endSession()
        viewing = null
        showChats = false
        jarvis.chats.clearAll()
    }

    // ---- 22/5: which chat the screen shows

    /** An older chat opened from the Chats list (typed lines go to it); null: the current one ([com.kbhatiya999.jarvis.core.Chats.peekTyped]), or an empty new chat. */
    var viewing by mutableStateOf<String?>(null)
        private set

    /** The Chats list is showing instead of a chat. */
    var showChats by mutableStateOf(false)

    /** Opens a chat from the list. */
    fun openChat(id: String) {
        viewing = id
        showChats = false
    }

    /** 22/5.2: the top bar's New chat: the next typed line starts a new thread. */
    fun newChat() {
        jarvis.chats.typedThread(newChat = true)
        viewing = null
        showChats = false
    }

    /** 22/5.5: delete one chat. */
    fun deleteChat(id: String) {
        if (viewing == id) viewing = null
        jarvis.chats.deleteThread(id)
    }

    /** The thread a typed line goes to: the older chat being shown, else the current one (the open voice talk, the typed thread used in the last 30 minutes, a new one). */
    private fun typedTarget(): String = viewing?.takeIf { jarvis.chats.thread(it) != null } ?: jarvis.chats.typedThread()


    /** Single gate for every entry that opens the microphone (Talk button, tile, CoachPane, Rant Mode). */
    private fun voiceBlockedReason(): String? = when {
        AndroidPlatform.paymentOn(getApplication()) -> "Stopped while paying. Start again to talk."
        else -> null
    }

    fun toggleVoice() {
        stoppedForQuiet = false
        if (listening) {
            // Stop ends the session cleanly so OneJarvis.chat is released and "Jarvis" wake is not ignored afterward.
            endSession()
            status = ""
            statusKind = null
        } else {
            voiceBlockedReason()?.let { blocked ->
                status = blocked
                statusKind = null
                return
            }
            if (jarvis.apiKey.value.isNullOrBlank()) {
                status = com.kbhatiya999.jarvis.domain.NeedsYou.TALK_STOPPED_FULL
                statusKind = com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY
                editingKey = true
                return
            }
            ensureSession().startMic()
            listening = true
            talkSessionStartedAt = System.currentTimeMillis()
            keepAlive(true)
            armTalkIdleTimeout()
            statusKind = null
            status = when {
                session?.rantMode == true -> "Rant Mode · uninterrupted"
                connected -> "Listening"
                else -> "Connecting"
            }
        }
    }

    /** Large Win #2 (`TASK-13`): Toggle silent Uninterrupted Rant Mode on the active talk (or start a fresh one). */
    fun toggleRantMode() {
        if (ActiveModeService.awake) {
            ActiveModeService.toggleRant(getApplication())
            return
        }
        voiceBlockedReason()?.let { blocked ->
            status = blocked
            statusKind = null
            return
        }
        val cur = session
        stoppedForQuiet = false
        if (cur == null) {
            val s = ensureSession()
            s.startMic()
            listening = true
            talkSessionStartedAt = System.currentTimeMillis()
            keepAlive(true)
            s.setRantMode(true, "ui_chip")
            armTalkIdleTimeout()
            statusKind = null
            status = "Rant Mode · uninterrupted"
        } else {
            if (!listening) {
                cur.startMic()
                listening = true
                talkSessionStartedAt = System.currentTimeMillis()
                keepAlive(true)
            }
            val next = !cur.rantMode
            cur.setRantMode(next, "ui_chip")
            armTalkIdleTimeout()
            statusKind = null
            status = if (next) "Rant Mode · uninterrupted" else if (connected) "Listening" else "Connecting"
        }
    }

    /** Large Win #2 (`TASK-13`): Flush stitched verbatim rant segments to `:Capture` and open Gemini (`autoReturn = true`). */
    fun finishRant() {
        if (ActiveModeService.awake && (ActiveModeService.isRanting() || session == null)) {
            ActiveModeService.finishRant(getApplication())
            return
        }
        val s = session ?: return
        s.flushPendingRantTail()
        val rantTalk = s.talk
        s.setRantMode(false, "ui_finish")
        endSession()
        status = "Processing rant…"
        jarvis.memory.finishRantAndHandOff(rantTalk) { msg ->
            main.post { status = msg }
        }
    }

    /** 14/7.3 "Run now" on Today: runs [kind] at once, whatever its cooldown, and says in one line where the result is. */
    fun runBrief(kind: com.kbhatiya999.jarvis.core.memory.Briefs.Kind, done: (String) -> Unit) {
        viewModelScope.launch {
            val answer = try { jarvis.memory.runBrief(kind) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { done("Could not run it: ${e.message}"); return@launch }
            done(if (answer is com.kbhatiya999.jarvis.core.memory.Answer.Replied) "Done: the ${kind.title} is in the chat." else "Queued for deeper work instead: see the chat.")
        }
    }

    sealed interface RemindParse {
        data class At(val ms: Long) : RemindParse
        data class Past(val message: String) : RemindParse
        data object NoTime : RemindParse
    }

    sealed interface TextOutcome {
        data object SentToModel : TextOutcome
        data class Reminded(val id: String, val words: String, val atMs: Long) : TextOutcome
        data class NeedsWhen(val words: String, val reason: String) : TextOutcome
        data class Failed(val message: String) : TextOutcome
    }

    private fun parseReminderAt(body: String, nowMs: Long): RemindParse {
        com.kbhatiya999.jarvis.core.memory.DateWords.readRelativeOffsetMs(body)?.let { offsetMs ->
            return RemindParse.At(nowMs + offsetMs)
        }
        val now = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
        val today = com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day(
            now.get(java.util.Calendar.YEAR),
            now.get(java.util.Calendar.MONTH) + 1,
            now.get(java.util.Calendar.DAY_OF_MONTH),
        )
        val said = com.kbhatiya999.jarvis.core.memory.DateWords.read(body, today) ?: return RemindParse.NoTime
        val day = said.day ?: today
        val minute = said.minute ?: (9 * 60)
        val explicitToday = Regex("""\b(today|aaj)\b""", RegexOption.IGNORE_CASE).containsMatchIn(body)
        var atMs = java.util.Calendar.getInstance().apply {
            clear()
            set(day.year, day.month - 1, day.day, minute / 60, minute % 60)
        }.timeInMillis
        if (atMs <= nowMs) {
            when {
                said.day == null -> atMs += 86_400_000L
                explicitToday && said.minute != null -> return RemindParse.Past("That time today has already passed — no reminder is set yet. When should I remind you?")
                day == today && said.minute == null -> {
                    val next = nowMs + 3_600_000L
                    val endOfDay = java.util.Calendar.getInstance().apply {
                        clear(); set(today.year, today.month - 1, today.day, 23, 59)
                    }.timeInMillis
                    atMs = if (next < endOfDay) next else nowMs + 120_000L
                }
                else -> return RemindParse.Past("That time has already passed — no reminder is set yet. When should I remind you?")
            }
        }
        return RemindParse.At(atMs)
    }

    fun sendText(text: String): TextOutcome {
        val t = text.trim()
        if (t.isEmpty()) return TextOutcome.Failed("")
        // 145/40.116 Heavy-moment safeguard runs BEFORE saving to chat, parsing reminders, or calling any model.
        if (HeavyMomentStore.triggerIfHeavy(
                context = getApplication(),
                rawWords = t,
                onContinue = { continued -> sendText(continued) },
            )
        ) {
            return TextOutcome.Failed("")
        }
        val bypassHeavy = HeavyMomentStore.isCurrentlyBypassed(t)
        stoppedForQuiet = false
        // W1: save the person's exact words locally BEFORE anything else (network, session, or model).
        val tid = writer?.threadId ?: typedTarget()
        lastTypedThreadId = tid
        jarvis.chats.add(tid, Message.USER, t)
        // W2/W6: handle "remind me" here so EVERY input (RedrawDay, CoachPane, CoachBox) works with no key, network, or model.
        val want = com.kbhatiya999.jarvis.domain.FreeWords.of(t)
        if (want is com.kbhatiya999.jarvis.domain.FreeWords.Want.Remind) {
            val nowMs = System.currentTimeMillis()
            val parsed = parseReminderAt(want.body, nowMs)
            val title = when (parsed) {
                is RemindParse.At -> com.kbhatiya999.jarvis.core.memory.DateWords.stripReminderWords(
                    want.body,
                    today = com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day.parse(PhoneClock.localDate(nowMs)),
                    target = com.kbhatiya999.jarvis.core.memory.DateWords.saidAt(PhoneClock, parsed.ms),
                    targetAtMs = parsed.ms,
                    nowMs = nowMs,
                )
                else -> com.kbhatiya999.jarvis.core.memory.DateWords.stripReminderWords(want.body)
            }
            return when (parsed) {
                is RemindParse.At -> {
                    when (val res = jarvis.agent.timedReminders.addAt(title, parsed.ms)) {
                        is com.kbhatiya999.jarvis.core.agent.TimedReminders.Result.Ok -> {
                            val app = getApplication<Application>()
                            val nm = app.getSystemService(android.app.NotificationManager::class.java)
                            val planChannelOff = nm?.getNotificationChannel(GeminiCoachAlarms.PLAN_CHANNEL)?.importance == android.app.NotificationManager.IMPORTANCE_NONE
                            val notificationsOff = !androidx.core.app.NotificationManagerCompat.from(app).areNotificationsEnabled() || planChannelOff
                            val whenText = java.text.SimpleDateFormat("EEEE d MMMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(res.reminder.at))
                            val reminderNote = when {
                                notificationsOff -> " Notifications are off. This won't ring. Turn them on in your phone's settings."
                                VoiceSnapshot.isQuietHourAt(app, res.reminder.at) ->
                                    QuietHoursApprovals.pickedTimeNote(app, res.reminder.at)?.let { " $it" }.orEmpty()
                                else -> ""
                            }
                            jarvis.chats.add(tid, Message.DECISION, "Reminder set: ${res.reminder.text} — $whenText (on this phone only).$reminderNote")
                            TextOutcome.Reminded(res.reminder.id, res.reminder.text, res.reminder.at)
                        }
                        is com.kbhatiya999.jarvis.core.agent.TimedReminders.Result.Error -> {
                            jarvis.chats.add(tid, Message.DECISION, res.message)
                            TextOutcome.Failed(res.message)
                        }
                    }
                }
                is RemindParse.Past -> {
                    jarvis.chats.add(tid, Message.DECISION, parsed.message)
                    TextOutcome.NeedsWhen(title, parsed.message)
                }
                RemindParse.NoTime -> {
                    val msg = "No reminder is set yet. When should I remind you?"
                    jarvis.chats.add(tid, Message.DECISION, msg)
                    TextOutcome.NeedsWhen(title, msg)
                }
            }
        }
        val memory = jarvis.memory
        if (!memory.enabled) {
            if (jarvis.apiKey.value.isNullOrBlank()) {
                val msg = com.kbhatiya999.jarvis.domain.NeedsYou.TALK_STOPPED_FULL
                jarvis.chats.add(tid, Message.DECISION, msg)
                lastTypedError = TypedError(tid, msg, com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY)
                status = msg
                statusKind = com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY
                return TextOutcome.Failed(msg)
            }
            val s = ensureSession(replyThreadId = tid, forTyping = true)
            s.sendText(t, typed = true)
            return TextOutcome.SentToModel
        }
        // v3: the router decides: run the skill here, copy it to the Gemini app, wait, or just talk.
        asking = true
        memory.askAsync(t, tid, bypassHeavy = bypassHeavy) { answer -> // 22/3.3: the request knows its thread; what it notes (route, decisions) and its reply land there
            asking = false
            when (answer) {
                is Answer.UseVoice -> {
                    if (jarvis.apiKey.value.isNullOrBlank()) {
                        val msg = com.kbhatiya999.jarvis.domain.NeedsYou.TALK_STOPPED_FULL
                        jarvis.chats.add(tid, Message.DECISION, msg)
                        lastTypedError = TypedError(tid, msg, com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY)
                        return@askAsync
                    }
                    val s = ensureSession(replyThreadId = tid, forTyping = true)
                    val to = writer?.threadId ?: tid
                    // Small talk needs no explanation; anything else that skipped memory says why, so it is never silent.
                    if (answer.reason != Router.NO_MEMORY) jarvis.chats.add(to, Message.ROUTE, "voice only · ${answer.reason}. Nothing was saved.")
                    s.sendText(t, typed = true)
                }
                is Answer.Failed -> {
                    val errKind = answer.kind
                    val text = errKind?.let {
                        if (com.kbhatiya999.jarvis.domain.KeyError.needsKeyScreen(it)) {
                            com.kbhatiya999.jarvis.domain.NeedsYou.TALK_STOPPED_FULL
                        } else {
                            com.kbhatiya999.jarvis.domain.KeyError.format(it, answer.provider ?: "Gemini", answer.message)
                        }
                    } ?: com.kbhatiya999.jarvis.domain.KeyError.stripTech(answer.message)
                    jarvis.chats.add(tid, Message.DECISION, text)
                    if (errKind != null) {
                        clearedFailureTexts = clearedFailureTexts - text
                        lastTypedError = TypedError(tid, text, errKind)
                        status = text
                        statusKind = errKind
                    }
                }
                else -> {} // the reply, or why it waits, is already in the chat
            }
        }
        return TextOutcome.SentToModel
    }

    /**
     * A message typed on Today (09/3.4): the same request as in the chat, one cheap request, with the answer handed to [shown] to put right there instead of in the chat. The chat still
     * has the line, so the history is whole.
     */
    fun sendFromNow(text: String, shown: (String) -> Unit) {
        val t = text.trim()
        if (t.isEmpty()) return
        // 145/40.116 Heavy-moment safeguard runs BEFORE chat, memory, or model calls.
        if (HeavyMomentStore.triggerIfHeavy(
                context = getApplication(),
                rawWords = t,
                onContinue = { continued -> sendFromNow(continued, shown) },
            )
        ) {
            return
        }
        val bypassHeavy = HeavyMomentStore.isCurrentlyBypassed(t)
        val tid = typedTarget()
        jarvis.chats.add(tid, Message.USER, t)
        val memory = jarvis.memory
        if (!memory.enabled) return shown("Memory is not switched on, so nothing can be changed from here.")
        asking = true
        memory.askAsync(t, tid, bypassHeavy = bypassHeavy) { answer -> // 22/3.2: `Memory.ask` for TEXT writes the reply into the running thread, so the chat has the answer too
            asking = false
            shown(
                when (answer) {
                    is Answer.Replied -> answer.text
                    is Answer.HandOffCard -> "Queued for Gemini."
                    is Answer.HandedOff -> answer.note
                    is Answer.Deferred -> "Waiting: ${answer.reason}. I will try again when the app opens."
                    is Answer.Failed -> "Memory: ${answer.message} Nothing was saved."
                    is Answer.UseVoice -> "Captured: (${answer.reason})."
                    is Answer.WithTalk -> "That one needs deeper work (${answer.why})."
                },
            )
        }
    }

    /** Whether the next voice session starts in journal mode (set by [startJournalTalk], used once when the session is made). */
    private var journalPrompt = false

    /** 42/3.1 Whether the next voice session starts in Day Plan coaching mode (set by [startDayPlanTalk], used once). */
    private var dayPlanPrompt = false

    /**
     * Talk from the Journal screen (09/3.3): the ordinary voice talk, with one more paragraph in its prompt (listen, one gentle question at most, keep their own words with `save_journal`). While
     * a talk is going this stops it; if a session is already open (the mic was paused) the same paragraph goes in as a context turn.
     */
    fun startJournalTalk() {
        if (listening) return toggleVoice()
        val fresh = session == null
        journalPrompt = fresh
        toggleVoice()
        if (!fresh) session?.sendText(Prompts.JOURNAL_NUDGE)
    }

    /** 42/3.1 Talk it through from Day Plan: opens Live Voice with [Prompts.DAY_PLAN_COACHING]. */
    fun startDayPlanTalk() {
        if (listening) return toggleVoice()
        val fresh = session == null
        dayPlanPrompt = fresh
        toggleVoice()
        if (!fresh) session?.sendText("(${Prompts.DAY_PLAN_COACHING})")
    }

    fun endSession() {
        val hadSession = session != null
        currentToken = Any()
        main.removeCallbacks(talkStartListening)
        main.removeCallbacks(talkIdleTimeout)
        talkToolsPendingSince = 0L
        stoppedForQuiet = false
        jarvis.memory.updateRantUi(false)
        // A voice talk on the chat screen ended: what was said that never reached memory is kept by a digest a minute later.
        if (hadSession) jarvis.memory.conversationEnded()
        session?.close()
        if (OneJarvis.chat === session) OneJarvis.chat = null
        session = null
        connected = false
        if (listening) keepAlive(false)
        listening = false
        writer?.closeTurn()
        writer = null
        if (hadSession) com.kbhatiya999.jarvis.core.ConversationFeed.endTalk()
    }

    /** 145/40.116 Stops a voice session for a heavy moment without digesting, capturing, or logging it. */
    private fun endSessionForHeavyMoment() {
        currentToken = Any()
        main.removeCallbacks(talkStartListening)
        main.removeCallbacks(talkIdleTimeout)
        talkToolsPendingSince = 0L
        stoppedForQuiet = false
        jarvis.memory.updateRantUi(false)
        session?.closeForHeavyMoment()
        if (OneJarvis.chat === session) OneJarvis.chat = null
        session = null
        connected = false
        if (listening) keepAlive(false)
        listening = false
        writer = null
        com.kbhatiya999.jarvis.core.ConversationFeed.endTalk()
    }

    /** Opened from the Quick Settings tile or Talk button: start listening if not already. */
    fun talkNow() {
        if (!listening) toggleVoice()
    }

    private fun ensureSession(replyThreadId: String? = null, forTyping: Boolean = false): LiveSession {
        session?.let { return it }
        // One Jarvis at a time: the chat takes over from active mode's conversation, if one is going.
        ActiveModeService.endForChat()
        status = "Connecting"
        statusKind = null
        endAfterTurn = false
        val token = Any().also { currentToken = it }
        val journal = journalPrompt
        val dayPlan = dayPlanPrompt
        val extra = when {
            journal -> Prompts.JOURNAL_MODE
            dayPlan -> Prompts.DAY_PLAN_COACHING
            forTyping -> "The user is typing, not waking you by voice. Never reply with a wake word like \"Listening.\" or \"Yes?\"."
            else -> null
        }
        journalPrompt = false
        dayPlanPrompt = false
        viewing = null // 22/5: the talk's own thread is what the screen shows now
        return jarvis.createSession(jarvis.systemPrompt(extra), Callbacks(token)).also {
            session = it
            OneJarvis.chat = it
            it.onToolsChanged = { n ->
                main.post {
                    if (currentToken === token) {
                        talkToolsPendingSince = if (n > 0) (if (talkToolsPendingSince == 0L) System.currentTimeMillis() else talkToolsPendingSince) else 0L
                        if (n == 0) armTalkIdleTimeout()
                    }
                }
            }
            it.onRantStateChanged = { active, talkObj ->
                main.post {
                    if (currentToken === token) {
                        jarvis.memory.updateRantUi(active, talkObj)
                        status = if (active) "Rant Mode · ${talkObj.rantSegments.size} seg (silent)" else if (listening) "Listening" else status
                    }
                }
            }
            it.onRantReleaseRequested = { _ ->
                main.post {
                    if (currentToken === token) finishRant()
                }
            }
            it.talk.where = when {
                journal -> "chat screen, journal"
                dayPlan -> "day plan"
                else -> "chat screen"
            } // 16/3.1; 22/3.1 the thread's origin
            writer = jarvis.chats.writerFor(it.talk, replyThreadId) // 22/3.1; W1 keeps reply with typed line
            com.kbhatiya999.jarvis.core.ConversationFeed.startTalk(com.kbhatiya999.jarvis.core.ConversationState.Listening)
            it.connect()
        }
    }

    private inner class Callbacks(private val token: Any) : LiveSession.Listener {
        private fun live() = token === currentToken
        override fun onReady() {
            if (!live()) return
            connected = true
            stoppedForQuiet = false
            voiceUnavailableReason = null
            voiceUnavailableKind = null
            statusKind = null
            status = when {
                session?.rantMode == true -> "Rant Mode · uninterrupted"
                listening -> "Listening"
                else -> "Online"
            }
            if (listening || session?.rantMode == true) {
                SongPlaybackService.pause(getApplication())
                com.kbhatiya999.jarvis.core.ConversationFeed.setState(com.kbhatiya999.jarvis.core.ConversationState.Listening)
                armTalkIdleTimeout()
            }
        }
        private val userTurnBuf = StringBuilder()
        override fun onUserText(delta: String) {
            if (!live()) return
            userTurnBuf.append(delta)
            val soFar = userTurnBuf.toString()
            if (HeavyMomentStore.shouldIntercept(soFar)) {
                writer?.dropCurrentUserTurn()
                userTurnBuf.setLength(0)
                endSessionForHeavyMoment()
                HeavyMomentStore.triggerIfHeavy(
                    context = getApplication(),
                    rawWords = soFar,
                    fromVoice = true,
                    putInDraft = true,
                    onContinue = { continued -> sendText(continued) },
                )
                return
            }
            writer?.userDelta(delta)
            com.kbhatiya999.jarvis.core.ConversationFeed.delta(
                com.kbhatiya999.jarvis.core.SpeakerWho.YOU,
                delta,
                state = com.kbhatiya999.jarvis.core.ConversationState.Listening,
            )
            armTalkIdleTimeout()
        }
        override fun onJarvisText(delta: String) {
            if (!live()) return
            SongPlaybackService.pause(getApplication())
            writer?.jarvisDelta(delta)
            main.removeCallbacks(talkStartListening)
            main.removeCallbacks(talkIdleTimeout)
            com.kbhatiya999.jarvis.core.ConversationFeed.delta(
                com.kbhatiya999.jarvis.core.SpeakerWho.JARVIS,
                delta,
                state = com.kbhatiya999.jarvis.core.ConversationState.Speaking,
            )
        }
        override fun onTurnComplete() {
            if (!live()) return
            val spoken = userTurnBuf.toString()
            userTurnBuf.setLength(0)
            if (spoken.isNotBlank()) VoiceQuickCommands.handle(getApplication(), spoken)
            writer?.closeTurn()
            com.kbhatiya999.jarvis.core.ConversationFeed.finishTurn(
                cutOff = false,
                nextState = if (listening || session?.rantMode == true) {
                    com.kbhatiya999.jarvis.core.ConversationState.Listening
                } else {
                    com.kbhatiya999.jarvis.core.ConversationState.Idle
                },
            )
            if (endAfterTurn) {
                val wait = session?.playbackRemainingMs() ?: 0
                main.postDelayed({ if (live()) { endSession(); status = ""; statusKind = null } }, wait + 300)
            } else if (listening || session?.rantMode == true) {
                val wait = session?.playbackRemainingMs() ?: 0L
                main.removeCallbacks(talkIdleTimeout)
                main.removeCallbacks(talkStartListening)
                main.postDelayed(talkStartListening, wait + 300)
            }
        }
        override fun onEndRequested() { if (live()) endAfterTurn = true }
        override fun onInterrupted() {
            if (!live()) return
            writer?.closeTurn()
            com.kbhatiya999.jarvis.core.ConversationFeed.finishTurn(
                cutOff = true,
                nextState = com.kbhatiya999.jarvis.core.ConversationState.Listening,
            )
            armTalkIdleTimeout()
        }
        override fun onClosed(reason: String?) {
            if (!live()) return
            main.removeCallbacks(talkStartListening)
            main.removeCallbacks(talkIdleTimeout)
            talkToolsPendingSince = 0L
            stoppedForQuiet = false
            writer?.closeTurn()
            val closedTalk = session?.talk
            val errKind = session?.lastErrorKind
            val keptUnread = reason != null && closedTalk != null &&
                !closedTalk.rantUsed && !closedTalk.rantActive &&
                closedTalk.rantSegments.isEmpty() &&
                closedTalk.turns.none { it.user.isNotBlank() } &&
                closedTalk.heardSeconds >= com.kbhatiya999.jarvis.core.SpeechHold.HEARD_KEEP_SECONDS
            val shownReason = if (keptUnread) com.kbhatiya999.jarvis.core.memory.UnreadTalks.TRAY_LABEL else reason
            val finalKind = if (keptUnread) null else errKind
            if (shownReason != null) {
                voiceUnavailableReason = if (finalKind != null) shownReason else null
                voiceUnavailableKind = finalKind
                // W4: record the single plain line in the visible thread so the person sees why the model stopped without losing their words.
                val target = lastTypedThreadId?.takeIf { jarvis.chats.thread(it) != null } ?: jarvis.chats.peekTyped() ?: writer?.threadId
                if (target != null && jarvis.chats.linesOf(target).lastOrNull()?.text != shownReason) {
                    jarvis.chats.add(target, Message.DECISION, shownReason)
                }
                if (target != null && finalKind != null) {
                    clearedFailureTexts = clearedFailureTexts - shownReason
                    lastTypedError = TypedError(target, shownReason, finalKind)
                }
                com.kbhatiya999.jarvis.core.ConversationFeed.cannot(shownReason, finalKind)
            } else {
                com.kbhatiya999.jarvis.core.ConversationFeed.endTalk()
            }
            if (OneJarvis.chat === session) OneJarvis.chat = null
            session = null
            connected = false
            if (listening) keepAlive(false)
            listening = false
            jarvis.memory.updateRantUi(false)
            status = shownReason ?: ""
            statusKind = finalKind
        }
    }

    override fun onCleared() {
        screenRequests.cancel()
        VoiceChatService.onStopRequested = null
        pendingConfirm?.answer?.complete(false)
        jarvis.memory.confirmer = null
        endSession()
        jarvis.chats.flush()
    }
}
