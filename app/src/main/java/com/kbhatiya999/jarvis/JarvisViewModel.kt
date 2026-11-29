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
import com.kbhatiya999.jarvis.core.Prompts
import com.kbhatiya999.jarvis.core.Screens
import com.kbhatiya999.jarvis.core.Subscription
import com.kbhatiya999.jarvis.core.memory.Answer
import com.kbhatiya999.jarvis.core.memory.HandOff
import com.kbhatiya999.jarvis.core.memory.Router
import kotlinx.coroutines.CompletableDeferred

class JarvisViewModel(app: Application) : AndroidViewModel(app) {
    val jarvis = AndroidPlatform.jarvis(app)
    val settings = Settings(app)

    var editingKey by mutableStateOf(false)
    /** Which screen is showing over the chat: null, "settings", "memory-login", "models", "gemini-app", "accounts", "memory-export", "memory-convert", "setup", "active", "contacts", "logs", "check", "languages". */
    var screen by mutableStateOf<String?>(null)

    /** The screens Back returns through, last first: a page opened from a page opened from Settings goes back page by page. */
    private val back = ArrayDeque<String?>()

    /** Opens [next] over the screen showing (or over [from], when given); Back returns there. */
    fun open(next: String, from: String? = null) {
        back.addLast(from ?: screen)
        screen = next
    }

    fun closeScreen() {
        screen = back.removeLastOrNull()
    }

    /** Goes to a top-level place from the bottom bar: Chat (null), Today or Settings. Nothing to go back through. */
    fun go(tab: String?) {
        back.clear()
        screen = tab
    }
    var status by mutableStateOf("")
        private set
    var connected by mutableStateOf(false)
        private set
    var listening by mutableStateOf(false)
        private set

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
    private var writer = jarvis.conversation.createWriter()
    private val main = Handler(Looper.getMainLooper())
    // "That's enough": end the chat once Jarvis's goodbye has played.
    private var endAfterTurn = false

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
            go(Screens.route(request.screen))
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

    /** A hand-off card's "Copy and open Gemini". */
    /** 10/6.2: the person's answer to "journal entry?" under a message. */
    fun answerJournal(choice: com.kbhatiya999.jarvis.core.memory.JournalChoice) {
        jarvis.memory.answerJournalAskAsync(choice) { jarvis.conversation.addDecision(it) }
    }

    /** 11/3.2: opens the Gemini app and starts Gemini Live. */
    fun talkInGemini(): String = jarvis.memory.talkInGemini()

    fun openGemini(prompt: String): String = jarvis.memory.openGemini(prompt)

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
            if (error == null) jarvis.conversation.addSent(contact.name, t) else jarvis.conversation.addDecision("Could not send to ${contact.name}'s Jarvis: $error")
        }
    }

    fun stopAsking() {
        jarvis.memory.cancelAsk()
        asking = false
    }

    fun saveKey(key: String) {
        // The key belongs to the Gemini account in use (it is also the app's key from now on).
        jarvis.memory.settings.setKey(com.kbhatiya999.jarvis.core.memory.Provider.GEMINI, key.trim())
        editingKey = false
        endSession() // reconnect with the new key next time
    }

    fun clearMemory() {
        endSession()
        jarvis.conversation.clear()
    }

    fun toggleVoice() {
        if (listening) {
            session?.stopMic()
            listening = false
            keepAlive(false)
            status = "Listening paused"
        } else {
            ensureSession().startMic()
            listening = true
            keepAlive(true)
            status = if (connected) "Listening" else "Connecting"
        }
    }

    /** The "Gemini" button next to Send: the words go to Gemini at once, with everything else that waits (one copied bundle). */
    fun askGeminiNow(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        writer.addUser(t)
        jarvis.memory.askGeminiNowAsync(t) { note -> if (note.startsWith("Could not")) jarvis.conversation.addDecision(note) }
    }

    /** The pinned bar: send everything that waits for Gemini, or just open Gemini when nothing does. */
    fun openGeminiNow(target: com.kbhatiya999.jarvis.core.memory.GeminiTarget = com.kbhatiya999.jarvis.core.memory.GeminiTarget.DEFAULT): String = jarvis.memory.copyWaiting(interactive = true, target = target)

    fun sendText(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        writer.addUser(t)
        val memory = jarvis.memory
        if (!memory.enabled) {
            ensureSession().sendText(t)
            return
        }
        // v3: the router decides: run the skill here, copy it to the Gemini app, wait, or just talk.
        asking = true
        memory.askAsync(t) { answer ->
            asking = false
            when (answer) {
                is Answer.UseVoice -> {
                    // Small talk needs no explanation; anything else that skipped memory says why, so it is never silent.
                    if (answer.reason != Router.NO_MEMORY) jarvis.conversation.addRoute("voice only · ${answer.reason}. Nothing was saved.")
                    ensureSession().sendText(t)
                }
                is Answer.Failed -> jarvis.conversation.addDecision("Memory: ${answer.message} Nothing was saved.")
                else -> {} // the reply, or why it waits, is already in the chat
            }
        }
    }

    /**
     * A message typed on Today (09/3.4): the same request as in the chat, one cheap request, with the answer handed to [shown] to put right there instead of in the chat. The chat still
     * has the line, so the history is whole.
     */
    fun sendFromToday(text: String, shown: (String) -> Unit) {
        val t = text.trim()
        if (t.isEmpty()) return
        writer.addUser(t)
        val memory = jarvis.memory
        if (!memory.enabled) return shown("Memory is not switched on, so nothing can be changed from here.")
        asking = true
        memory.askAsync(t) { answer ->
            asking = false
            shown(
                when (answer) {
                    is Answer.Replied -> answer.text
                    is Answer.HandOffCard -> "That one needs Gemini. It is waiting in the tray on the chat screen."
                    is Answer.HandedOff -> answer.note
                    is Answer.Deferred -> "Waiting: ${answer.reason}. I will try again when the app opens."
                    is Answer.Failed -> "Memory: ${answer.message} Nothing was saved."
                    is Answer.UseVoice -> "That is not a change to your memory (${answer.reason}); the chat is the place to talk about it."
                },
            )
        }
    }

    /** Whether the next voice session starts in journal mode (set by [startJournalTalk], used once when the session is made). */
    private var journalPrompt = false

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

    fun endSession() {
        currentToken = Any()
        // A voice talk on the chat screen ended: what was said that never reached memory is kept by a digest a minute later.
        if (session != null) jarvis.memory.conversationEnded()
        session?.close()
        if (OneJarvis.chat === session) OneJarvis.chat = null
        session = null
        connected = false
        if (listening) keepAlive(false)
        listening = false
        writer.closeTurn()
    }

    /** Opened from the Quick Settings tile: start listening if not already. */
    fun talkNow() {
        if (!listening) toggleVoice()
    }

    private fun ensureSession(): LiveSession {
        session?.let { return it }
        // One Jarvis at a time: the chat takes over from active mode's conversation, if one is going.
        ActiveModeService.endForChat()
        status = "Connecting"
        endAfterTurn = false
        val token = Any().also { currentToken = it }
        writer = jarvis.conversation.createWriter()
        val extra = if (journalPrompt) Prompts.JOURNAL_MODE else null
        journalPrompt = false
        return jarvis.createSession(jarvis.systemPrompt(extra), Callbacks(token)).also {
            session = it
            OneJarvis.chat = it
            it.connect()
        }
    }

    private inner class Callbacks(private val token: Any) : LiveSession.Listener {
        private fun live() = token === currentToken
        override fun onReady() {
            if (!live()) return
            connected = true
            status = if (listening) "Listening" else "Online"
        }
        override fun onUserText(delta: String) { if (live()) writer.userDelta(delta) }
        override fun onJarvisText(delta: String) { if (live()) writer.jarvisDelta(delta) }
        override fun onTurnComplete() {
            if (!live()) return
            writer.closeTurn()
            if (endAfterTurn) {
                val wait = session?.playbackRemainingMs() ?: 0
                main.postDelayed({ if (live()) { endSession(); status = "" } }, wait + 300)
            }
        }
        override fun onEndRequested() { if (live()) endAfterTurn = true }
        override fun onInterrupted() { if (live()) writer.closeTurn() }
        override fun onClosed(reason: String?) {
            if (!live()) return
            writer.closeTurn()
            if (OneJarvis.chat === session) OneJarvis.chat = null
            session = null
            connected = false
            if (listening) keepAlive(false)
            listening = false
            status = reason ?: ""
        }
    }

    override fun onCleared() {
        screenRequests.cancel()
        VoiceChatService.onStopRequested = null
        pendingConfirm?.answer?.complete(false)
        jarvis.memory.confirmer = null
        endSession()
        jarvis.conversation.save()
    }
}
