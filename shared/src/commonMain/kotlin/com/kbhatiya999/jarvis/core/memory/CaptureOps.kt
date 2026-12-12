package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.VoiceAsk
import com.kbhatiya999.jarvis.core.memory.Memory.Attempt
import com.kbhatiya999.jarvis.core.memory.Memory.CopyReport
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.GRAPH_RETRY_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_WHY
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.VOICE_CONTEXT_MAX
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.QUICK_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.DEEP_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.WAKE_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.LIGHT_TIMEOUT_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.HEAVY_TIMEOUT_MS
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.ThreadIds
import com.kbhatiya999.jarvis.core.ThreadKind
import com.kbhatiya999.jarvis.core.agent.UtcClock
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.kbhatiya999.jarvis.core.Screens
import com.kbhatiya999.jarvis.core.ScreenRequest
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.JournalReader
import com.kbhatiya999.jarvis.core.memory.local.JournalStore
import com.kbhatiya999.jarvis.core.memory.local.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import dev.freellm.Account
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.FreeRouter
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.Connection
import dev.freellm.LlmEvent
import dev.freellm.LlmExhausted
import dev.freellm.LlmRequest
import dev.freellm.RunPolicy
import dev.freellm.RunState
import dev.freellm.FreeLlm
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.ToolCall
import com.kbhatiya999.jarvis.core.memory.Memory.EditNowResult

/**
 * 76/5.4 Asking, routing and capturing (the ask entry points, typed-thread capture, the capture and talk-capture paths, hand-off readiness) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder, so no caller changed.
 */

internal fun Memory.input(source: Source, taskClass: TaskClass) = RouteInput(
    source = source,
    needsMemory = true,
    taskClass = taskClass,
    // 16/4.1: behind the wall a Groq key counts like "Run everything on this phone": the pool fails over to Groq instead of handing off.
    toggle = settings.powerful || (wall && Provider.GROQ in settings.keys),
    keys = settings.keys,
    neo4jConfigured = settings.neo4jConfigured,
    neo4jReachable = now - graphDownAt > GRAPH_RETRY_MS,
    geminiQuotaHit = quotaHit(),
    // Ticked models in the order to try: ranked (automatic), or the lists' order (by hand, where the one that last worked leads only after a failure).
    chosen = TaskClass.entries.associateWith { c ->
        // 16/4.1: behind the wall the pool's fixed order, not the ticked lists.
        if (wall) return@associateWith poolOrder(if (source == Source.WAKE) ModelPool.Role.LIGHT else ModelPool.Role.MIND, background = source == Source.WAKE)
        val ticked = settings.chosen(c)
        if (ticked.isEmpty()) emptyList() else if (settings.autoRanking) settings.ranked(c, now, background = source == Source.WAKE).map { it.ref } else ticked
    },
)

/** What the router would do now for a request from [source] (quick side first): for tests and the settings screen's "what would happen". */
internal fun Memory.routeForImpl(source: Source, taskClass: TaskClass = TaskClass.LIGHT): Route = Router.route(input(source, taskClass))

/**
 * Typed text from the chat. Runs it and, when memory handled it, returns the answer; for [Answer.UseVoice] the caller sends the text to the
 * voice session as before. Never throws.
 */
internal fun Memory.askAsyncImpl(text: String, threadId: String? = null, done: (Answer) -> Unit) {
    askJob = jarvis.scope.launch {
        done(try {
            ask(text, Source.TEXT, threadId = threadId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "ask failed", e)
            Answer.Failed(e.message ?: e::class.simpleName ?: "error")
        } finally {
            working.value = null
        })
    }
}

/** Stops the request in progress. Whatever a tool call already wrote stays (the chat shows each one as "saved"). */
internal fun Memory.cancelAskImpl() {
    askJob?.cancel()
    askJob = null
    working.value = null
    jarvis.chats.note(Message.ROUTE, "stopped by you · anything a tool call above shows as saved stays saved")
}

/** A line in the chat about what is happening (a failure, a tool call), also in the log. */
internal fun Memory.trace(line: String) {
    JarvisLog.i("Memory", line.take(200))
    jarvis.chats.note(Message.ROUTE, line)
}

/**
 * A request in plain words. No classifier: the quick side (a ticked light model) runs it with the skill's contract and decides itself whether it
 * needs the deep side. If it does, the deep side runs it: a ticked heavy model on this phone when "Run everything on this phone" is on, else the
 * Gemini app. A spoken request never waits for the deep side: Jarvis says it will come back, and the answer arrives later.
 */
internal suspend fun Memory.askImpl(request: String, source: Source, voice: VoiceAsk? = null, threadId: String? = voice?.talk?.id): Answer =
    // 22/3.3: the request knows its thread (the chat it was typed in, the talk it was said in) for as long as it runs: what it notes (a caption, a decision, a hand-off card) and its reply go there.
    runLock.withLock {
        voiceAsk = voice
        val before = jarvis.chats.runThread
        if (threadId != null) jarvis.chats.runThread = threadId
        try { askNow(request, source) } finally { voiceAsk = null; jarvis.chats.runThread = before }
    }.also { scheduleTalkRecord() }

internal suspend fun Memory.askNow(request: String, source: Source): Answer {
    val text = request.trim()
    if (text.isEmpty()) return Answer.UseVoice("empty request")
    com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.matchSwitchCommand(text, settings.personaPluginPacks())?.let { matched ->
        settings.activePersonaPluginId = matched.id
        jarvis.onPersonaPluginChanged?.invoke(matched)
        val reply = com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.activationConfirmation(matched)
        if (source == Source.TEXT || source == Source.NOTIFICATION) {
            jarvis.chats.add(jarvis.chats.current(), Message.JARVIS, reply)
            jarvis.chats.markSaidDigested(jarvis.chats.runThread ?: jarvis.chats.current(), text)
        }
        jarvis.chats.note(Message.ROUTE, "persona · switched to ${matched.displayName} on-device (no capture queued)")
        return Answer.Replied(reply, wrote = false)
    }
    working.value = "Reading your request…"
    // Offload first: the phone talks, reminds and keeps track; the work goes to Gemini unless the person said "you handle it yourself".
    // 16/3.3: behind the wall the edit lane (which writes) is off; the skill answers read-only, and a typed request (the chat, a Today action, a
    // notification reply) goes into the inbox as a Capture with its answer. A spoken one is already in its talk's Capture.
    if (wall) {
        // 21/3.4 the edit lane runs again behind the wall (when "Offload to Gemini first" says so): its changes are entries in the phone's change log, never writes.
        val before = changes.all().map { it.id }.toSet()
        val answer = if (Offload.applies(settings.offloadFirst, source, handOffHost != null)) editFirst(text, source) else askOnPhone(text, source)
        if (source == Source.TEXT || source == Source.NOTIFICATION) {
            // 22/3.6: a typed exchange is not a Capture of its own: its thread is one Capture, written once the chat has been quiet ([captureTypedThreads]).
            val made = changes.all().filter { it.id !in before }.map { it.id }
            val tid = jarvis.chats.runThread
            if (tid != null && made.isNotEmpty()) typedMade.getOrPut(tid) { mutableListOf() } += made
            // 67/2: Skip queueing :Capture / changesReady on read-only EditPlan Q&A turns with empty typedMade.
            if (made.isNotEmpty() || answer !is Answer.Replied) scheduleTypedCapture()
        }
        return answer
    }
    if (Offload.applies(settings.offloadFirst, source, handOffHost != null)) return editFirst(text, source)
    return askOnPhone(text, source)
}

/** After a typed exchange behind the wall: once nothing was said for [Talks.IDLE_MS] the chat's lines are captured (a newer line moves it later). */
internal fun Memory.scheduleTypedCapture() {
    typedJob?.cancel()
    typedJob = launchQuietly {
        kotlinx.coroutines.delay(Talks.IDLE_MS + 1_000L)
        captureTypedThreads()
    }
}

/**
 * 22/3.6: behind the wall every typed thread is ONE Capture (not one per request): its lines memory has not had (the thread's undigested lines), once the thread has been quiet for [Talks.IDLE_MS], or at
 * once with [force] (a hand-off). The Capture's id is the thread's id (`captureId`); lines added after it was written go in a later one, `<thread>-<time of its last line>`. The lines are marked had and
 * the thread is marked captured when it is queued, so a restart does not write it twice; a thread the phone was closed on is picked up when the app opens.
 */
internal fun Memory.captureTypedThreadsImpl(force: Boolean = false) {
    if (!wall || !enabled || !settings.neo4jConfigured || !settings.graphReady) return
    val chats = jarvis.chats
    for (t in chats.ofKind(ThreadKind.TYPED)) {
        if (!force && now - t.lastAt < Talks.IDLE_MS) continue
        val lines = chats.undigested(t.id)
        if (lines.none { it.fromUser }) continue
        val id = if (t.captureId == null) t.id else "${t.id}-${lines.last().time}"
        val talk = com.kbhatiya999.jarvis.core.Talk(lines.first().time).apply {
            where = "chat (typed)"
            captureId = id
            var user = StringBuilder(); var jarvisSaid = StringBuilder(); var at = lines.first().time
            fun flush() { if (user.isNotEmpty() || jarvisSaid.isNotEmpty()) endTurn(at, user.toString(), jarvisSaid.toString()); user = StringBuilder(); jarvisSaid = StringBuilder() }
            for (m in lines) {
                if (m.fromUser) { if (jarvisSaid.isNotEmpty()) flush(); if (user.isEmpty()) at = m.time else user.append('\n'); user.append(m.text) }
                else { if (jarvisSaid.isNotEmpty()) jarvisSaid.append('\n'); jarvisSaid.append(m.text) }
            }
            flush()
            typedMade.remove(t.id)?.takeIf { it.isNotEmpty() }?.let { notes = "Changes this chat made on the phone (PhoneChange ids, applied by you from the change log): ${it.joinToString(", ")}" }
        }
        if (captureTalk(talk)) {
            chats.markDigested(t.id, lines.map { it.uid }.toSet())
            chats.captured(t.id, id)
        }
    }
}

/** The quick side on the phone: reads the graph with the skill (14/2.4: the planned list is not the truth), and escalates to the deep side when it is big. */
internal suspend fun Memory.askOnPhone(text: String, source: Source): Answer {
    val eventId = capture(text, source)
    return when (val quick = attempt(text, source, TaskClass.LIGHT, RunKind.QUICK, eventId = eventId)) {
        is Attempt.Done -> quick.answer
        is Attempt.Escalated -> escalate(text, source, quick.reason, quick.saved, eventId)
    }
}

/**
 * Writes the user's own words as a raw Event before any model runs (`by: 'phone'`), so what was said is never lost and the model files FROM
 * it. Returns its id when it landed now; when the graph cannot be reached the write waits in [queue] and the run gets no id. A spoken request
 * captures what the person said (the voice transcript), not the voice model's rewording.
 */
internal suspend fun Memory.captureImpl(text: String, source: Source, idWhenQueued: Boolean = false, verbatim: Boolean = false): String? {
    if (source == Source.WAKE || !settings.neo4jConfigured || !settings.graphReady) return null
    // 16/3.3: behind the wall the user's words reach memory only through a Capture (the talk's, or the chat's).
    if (wall) return null
    val words = if (source == Source.VOICE && !verbatim) recentUserWords() ?: text else text
    // Memory has had these words now (or will, from the queue): a conversation digest does not need them again.
    jarvis.chats.markSaidDigested(jarvis.chats.runThread ?: jarvis.chats.voiceThread() ?: jarvis.chats.peekTyped(), words)
    val w = com.kbhatiya999.jarvis.core.memory.local.SaidWords.said(
        com.kbhatiya999.jarvis.core.memory.local.SaidWords.newId(), words, now, source.name.lowercase(),
    )
    return try {
        if (graph.run(w.statement, w.params, write = true).rows.isNotEmpty()) w.id else { queue.add(w); w.id.takeIf { idWhenQueued } }
    } catch (e: CancellationException) {
        throw e
    } catch (e: GraphException) {
        if (e.unreachable) graphDownAt = now
        queue.add(w)
        w.id.takeIf { idWhenQueued }
    }
}

/**
 * 16/3.1: a talk ended: it goes into the inbox as one `:Capture` ([Inbox]), straight to the graph or into the queue when the graph cannot be
 * reached. A talk where the user said nothing is not captured. Not when the memory feature is off or the graph is not set up.
 */
internal fun Memory.captureTalkImpl(talk: com.kbhatiya999.jarvis.core.Talk): Boolean {
    if (!enabled || !settings.neo4jConfigured || !settings.graphReady) return false
    if (talk.rantDispatched) return true
    if (com.kbhatiya999.jarvis.core.LockMediaGuard.shouldSuppressCapture(talk)) {
        JarvisLog.i("Memory", "lock-screen media capture suppressed (${talk.id}, ${talk.turns.size} turn(s))")
        return false
    }
    if (com.kbhatiya999.jarvis.core.CaptureHygiene.isFillerUserSpeech(talk)) {
        JarvisLog.i("Memory", "filler capture suppressed (${talk.id}, ${talk.turns.size} turn(s))")
        return false
    }
    val said = talk.turns.any { it.user.isNotBlank() } || talk.rantSegments.isNotEmpty()
    if (!said && !talk.rantUsed && !talk.rantActive) return false
    if (!said && talk.heardSeconds < com.kbhatiya999.jarvis.core.SpeechHold.HEARD_KEEP_SECONDS) return false // 16/2.5: heard speech with no transcript is still captured
    val endedAt = now
    scope.launch {
        // 16/4.3: behind the wall the mind's notes and list catch up with the end of the talk first, so the Capture has them.
        if (wall && said) { followTalkNow(talk, force = true); sweepTalk(talk) }
        val c = Inbox.of(talk, endedAt) ?: return@launch
        val added = captures.add(c)
        JarvisLog.i("Memory", "talk captured into the inbox (${c.transcript.length} characters, ${talk.turns.size} turns): ${added.name.lowercase()}")
        // 16/6.3: a talk with a question for Gemini goes there now, with its notes; otherwise it waits as "N changes ready" (16/6.2).
        if (wall && talk.forGemini.isNotEmpty()) handOffTalk(c, talk)
        else if (wall) changesReady(ChangesReady.of(c, Questions.mark(talk.proposals), endedAt))
    }
    return true
}

/**
 * 16/6.2: a talk was captured (written, or queued to be written): it joins the talks waiting for Gemini, and the phone says how many changes
 * wait, in a notification (a tap hands off: [handOffReady]) and as a line in the chat. Not when the setting is off.
 */
internal fun Memory.changesReadyImpl(r: ChangesReady.Ready) {
    settings.addChangesReady(r)
    if (!settings.changesReadyNotice) return
    val list = settings.changesReady()
    val phone = changes.all().count { it.waiting && it.transport == Transport.PHONE_CHANGE }
    val title = ChangesReady.title(list, phone)
    jarvis.chats.note(Message.ROUTE, "$title for Gemini · ${ChangesReady.text(list, phone).substringBefore(". Tap")}")
    // 30/4.3 no notification per talk any more: the chat line and the list above are kept, the Waiting for Gemini card on Today shows the total and the sort time posts at most one notification a day ([dailyNotice]).
}

/**
 * 16/6.2: the "N changes ready" tap (the app is in front): the existing hand-off, to the Gemini app or the web as the Gemini switch says, with
 * Gemini asked to file the waiting talks ([ChangesReady.prompt]). The list is cleared once copied; Gemini finds any waiting Capture itself, so
 * nothing is lost if the prompt is not sent. Returns one line to tell the person.
 */
internal fun Memory.handOffReadyImpl(interactive: Boolean = true, target: GeminiTarget = GeminiTarget.DEFAULT): String {
    val host = handOffHost ?: return "This device cannot open Gemini."
    val list = settings.changesReady()
    if (list.isEmpty()) { host.clearChangesReady(); return "Nothing from your talks is waiting for Gemini." }
    handOffStarted() // 30/4.3
    val prompt = ChangesReady.prompt(list, jarvis.agent.clock.nowForPrompt())
    val note = host.handOff(prompt, interactive, target)
    settings.addHandedOverReady(list)
    settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(prompt), now))
    settings.clearChangesReady()
    host.clearChangesReady()
    jarvis.chats.note(Message.ROUTE, "copied for Gemini · ${ChangesReady.title(list)} · file them there; I will look at memory when you are back")
    scheduleFollowUp()
    return note
}

/**
 * 15/2.3: a voice talk was cut while the person was speaking (a timer, the network, the phone), so the words of that turn never reached a model or memory. They are written as
 * said, exactly, like any spoken request (the graph, or the queue when it cannot be reached). Not when the memory feature is off.
 */
internal fun Memory.keepSaidImpl(words: String) {
    val said = words.trim()
    // 16/3.3: the talk's Capture keeps the words of a cut turn (16/3.1).
    if (said.isEmpty() || !enabled || wall) return
    jarvis.scope.launch {
        try {
            capture(said, Source.VOICE, verbatim = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "could not keep the words of a cut talk: ${e.message}")
        }
    }
}
