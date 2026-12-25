package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.CaptureHygiene
import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.LockMediaGuard
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.SpeechHold
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.ThreadKind
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.Memory.Attempt
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.GRAPH_RETRY_MS
import com.kbhatiya999.jarvis.core.memory.Memory.VoiceAsk
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.persona.PersonaPlugin
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.MemoryWritePort
import com.kbhatiya999.jarvis.domain.PendingFinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import dev.freellm.ModelRef

/**
 * 131/1.1 Request routing entry points (`ask`, `askAsync`, `cancelAsk`), typed-thread & voice-talk capture,
 * hand-off readiness (`changesReady`, `handOffReady`), and cut-talk `keepSaid`.
 * Extracted from `CaptureOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class CaptureUseCase(
    private val settings: MemorySettings,
    private val chats: Chats,
    /** T91 The answer to a "what did I say about…?" line, or null when it is not one. */
    private val recallLine: (String) -> String?,
    private val changes: PhoneChangeLog,
    private val captures: CaptureWriter,
    private val memoryWrites: MemoryWritePort,
    private val working: Watchable<String?>,
    private val runLock: Mutex,
    private val scope: () -> CoroutineScope,
    private val launchScope: () -> CoroutineScope,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val enabled: () -> Boolean,
    private val wall: () -> Boolean,
    private val isGraphReady: () -> Boolean,
    private val graphDownAt: () -> Long,
    private val setGraphDownAt: (Long) -> Unit,
    private val handOffHost: () -> HandOffHost?,
    private val routingSnapshot: () -> RoutingSnapshot,
    private val poolOrder: (ModelPool.Role, Boolean) -> List<ModelRef>,
    private val askJob: () -> Job?,
    private val setAskJob: (Job?) -> Unit,
    private val setVoiceAsk: (VoiceAsk?) -> Unit,
    private val typedMade: MutableMap<String, MutableList<String>>,
    private val typedJob: () -> Job?,
    private val setTypedJob: (Job?) -> Unit,
    private val launchQuietly: (suspend () -> Unit) -> Job?,
    private val onPersonaPluginChanged: () -> ((PersonaPlugin) -> Unit)?,
    private val editFirst: suspend (String, Source) -> Answer,
    private val attempt: suspend (String, Source, TaskClass, RunKind, List<String>, String?, String?) -> Attempt,
    private val escalate: suspend (String, Source, String, List<String>, String?) -> Answer,
    private val recentUserWords: () -> String?,
    private val scheduleTalkRecord: () -> Unit,
    private val followTalkNow: suspend (Talk, Boolean) -> Boolean,
    private val sweepTalk: suspend (Talk) -> Int,
    private val handOffTalk: (Inbox.Capture, Talk) -> Unit,
    private val handOffStarted: () -> Unit,
    private val scheduleFollowUp: () -> Unit,
    private val shadowRecord: ((Talk, Long) -> Unit)? = null,
    private val planReviewHold: ((captureId: String, talk: Talk, endedAt: Long, isTypedThread: Boolean) -> List<com.kbhatiya999.jarvis.core.memory.local.PhoneChange>?)? = null,
    private val commitReviewHold: ((List<com.kbhatiya999.jarvis.core.memory.local.PhoneChange>) -> Unit)? = null,
    private val onUnreadTalk: ((Inbox.Capture, Talk) -> Unit)? = null,
    private val recordRemarks: (suspend (talk: Talk, endedAt: Long, captureId: String) -> Unit)? = null,
    private val addToShoppingChecklist: suspend (String?, List<String>, Source) -> String = { _, _, _ -> "" },
    private val readShoppingChecklist: suspend (String?) -> String = { "" },
    private val addWaitingFor: (String?, String?, String?, (String) -> Unit) -> Unit = { _, _, _, _ -> },
    private val pendingAnswer: (Boolean, Boolean) -> PendingFinder.FormattedAnswer = { _, _ -> PendingFinder.FormattedAnswer("", "", false) },
    private val handleRemarkControl: (String) -> String? = { null },
    private val handleRemarkRetract: suspend (String) -> String? = { null },
) {
    fun input(source: Source, taskClass: TaskClass): RouteInput {
        val snapshot = routingSnapshot()
        return RouteInput(
            source = source,
            needsMemory = true,
            taskClass = taskClass,
            // 16/4.1 + 119/1.1: behind the fixed inbox wall a Groq key counts like "Run everything on this phone": the pool fails over to Groq instead of handing off.
            toggle = RoutingPolicy.runOnPhone(snapshot),
            keys = snapshot.keys,
            neo4jConfigured = settings.neo4jConfigured,
            neo4jReachable = now() - graphDownAt() > GRAPH_RETRY_MS,
            geminiQuotaHit = snapshot.geminiQuotaHit,
            // 16/4.1 + 119/1.1: behind the fixed inbox wall the pool's fixed order is always used.
            chosen = TaskClass.entries.associateWith {
                poolOrder(if (source == Source.WAKE) ModelPool.Role.LIGHT else ModelPool.Role.MIND, source == Source.WAKE)
            },
        )
    }

    /** What the router would do now for a request from [source] (quick side first): for tests and the settings screen's "what would happen". */
    fun routeFor(source: Source, taskClass: TaskClass = TaskClass.LIGHT): Route = Router.route(input(source, taskClass))

    /**
     * Typed text from the chat. Runs it and, when memory handled it, returns the answer; for [Answer.UseVoice] the caller sends the text to the
     * voice session as before. Never throws.
     */
    fun askAsync(text: String, threadId: String? = null, bypassHeavy: Boolean = false, done: (Answer) -> Unit) {
        setAskJob(launchScope().launch {
            done(try {
                ask(text, Source.TEXT, threadId = threadId, bypassHeavy = bypassHeavy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "ask failed", e)
                val kind = if (e is dev.freellm.LlmException) dev.freellm.PingKind.of(e).toKeyErrorKind() else null
                Answer.Failed(e.message ?: e::class.simpleName ?: "error", kind)
            } finally {
                working.value = null
            })
        })
    }

    /** Stops the request in progress. Whatever a tool call already wrote stays (the chat shows each one as "saved"). */
    fun cancelAsk() {
        askJob()?.cancel()
        setAskJob(null)
        working.value = null
        chats.note(Message.ROUTE, "stopped by you · anything a tool call above shows as saved stays saved")
    }

    /** A line in the chat about what is happening (a failure, a tool call), also in the log. */
    fun trace(line: String) {
        JarvisLog.i("Memory", line.take(200))
        chats.note(Message.ROUTE, line)
    }

    /**
     * A request in plain words. No classifier: the quick side (a ticked light model) runs it with the skill's contract and decides itself whether it
     * needs the deep side. If it does, the deep side runs it: a ticked heavy model on this phone when "Run everything on this phone" is on, else the
     * Gemini app. A spoken request never waits for the deep side: Jarvis says it will come back, and the answer arrives later.
     */
    suspend fun ask(request: String, source: Source, voice: VoiceAsk? = null, threadId: String? = voice?.talk?.id, bypassHeavy: Boolean = false): Answer =
        // 22/3.3: the request knows its thread (the chat it was typed in, the talk it was said in) for as long as it runs: what it notes (a caption, a decision, a hand-off card) and its reply go there.
        runLock.withLock {
            setVoiceAsk(voice)
            val before = chats.runThread
            if (threadId != null) chats.runThread = threadId
            try { askNow(request, source, bypassHeavy = bypassHeavy) } finally { setVoiceAsk(null); chats.runThread = before }
        }.also { scheduleTalkRecord() }

    suspend fun askNow(request: String, source: Source, bypassHeavy: Boolean = false): Answer {
        val text = request.trim()
        if (text.isEmpty()) return Answer.UseVoice("empty request")
        // 145/40.116 Heavy-moment safeguard: single-request bypass only (no global set).
        if (HeavyGate.isBlocked(text, bypassHeavy)) {
            return Answer.Replied("", wrote = false)
        }
        PersonaPluginRegistry.matchSwitchCommand(text, settings.personaPluginPacks())?.let { matched ->
            settings.activePersonaPluginId = matched.id
            onPersonaPluginChanged()?.invoke(matched)
            val reply = PersonaPluginRegistry.activationConfirmation(matched)
            if (source == Source.TEXT || source == Source.NOTIFICATION) {
                chats.add(chats.current(), Message.JARVIS, reply)
                chats.markSaidDigested(chats.runThread ?: chats.current(), text)
            }
            chats.note(Message.ROUTE, "persona · switched to ${matched.displayName} on-device (no capture queued)")
            return Answer.Replied(reply, wrote = false)
        }
        // T70: On-device "I was joking" / "mazak tha" retraction with exact name, choice card, and Undo.
        // Words stay in the log; already approved items go to Review instead of being deleted.
        handleRemarkRetract(text)?.let { reply ->
            if (source == Source.TEXT || source == Source.NOTIFICATION) {
                chats.add(chats.current(), Message.JARVIS, reply)
                chats.markSaidDigested(chats.runThread ?: chats.current(), text)
            }
            chats.note(Message.ROUTE, "t70 · handled on-device (no new model tool slot)")
            return Answer.Replied(reply, wrote = false)
        }
        // T61: On-device "don't keep this", "forget that", "that changed", and erase requests
        // (English and Hinglish). Erase never runs without a tap.
        handleRemarkControl(text)?.let { reply ->
            if (source == Source.TEXT || source == Source.NOTIFICATION) {
                chats.add(chats.current(), Message.JARVIS, reply)
                chats.markSaidDigested(chats.runThread ?: chats.current(), text)
            }
            chats.note(Message.ROUTE, "t61 · handled on-device (no new model tool slot)")
            return Answer.Replied(reply, wrote = false)
        }
        // T55: On-device shopping checklist add/readback and family requests (kept as Waiting For, never sent).
        if (source == Source.TEXT || source == Source.NOTIFICATION) {
            ShoppingList.detect(text)?.let { intent ->
                val (reply, wrote) = when (intent) {
                    is ShoppingList.Intent.ReadList -> readShoppingChecklist(intent.listHint) to false
                    is ShoppingList.Intent.AddItems -> addToShoppingChecklist(intent.listHint, intent.items, source) to true
                    is ShoppingList.Intent.FamilyRequest -> {
                        val done = kotlinx.coroutines.CompletableDeferred<String>()
                        addWaitingFor(intent.text, intent.person, null) { done.complete(it) }
                        done.await() to true
                    }
                }
                if (reply.isNotBlank()) {
                    chats.add(chats.current(), Message.JARVIS, reply)
                    chats.markSaidDigested(chats.runThread ?: chats.current(), text)
                    chats.note(Message.ROUTE, "t55 · handled on-device (${intent::class.simpleName})")
                    return Answer.Replied(reply, wrote = wrote)
                }
            }
            // T91: a typed "what did I say about X?" is answered from the talk log too (T58), in one line with its date
            // not for a notification reply: what you once said must not show on a notification
            recallLine(text)?.takeIf { source == Source.TEXT }?.let { line ->
                chats.add(chats.current(), Message.JARVIS, line)
                chats.markSaidDigested(chats.runThread ?: chats.current(), text)
                chats.note(Message.ROUTE, "t91 · recall handled on-device")
                return Answer.Replied(line, wrote = false)
            }
            // T29: "What's pending?" (English or Hinglish) answers directly on-device over NowPicker rules (offline too).
            val isPending = PendingFinder.isPendingQuery(text)
            val isRest = !isPending && PendingFinder.isRestQuery(text)
            if (isPending || isRest) {
                val ans = pendingAnswer(isRest, false)
                if (ans.text.isNotBlank()) {
                    chats.add(chats.current(), Message.JARVIS, ans.text)
                    chats.markSaidDigested(chats.runThread ?: chats.current(), text)
                    chats.note(Message.ROUTE, "t29 · handled on-device (${if (isRest) "rest" else "pending"})")
                    return Answer.Replied(ans.text, wrote = false)
                }
            }
        }
        working.value = "Reading your request…"
        // Offload first: the phone talks, reminds and keeps track; the work goes to Gemini unless the person said "you handle it yourself".
        // 21/3.4 + 119/1.1: the inbox wall is fixed on; the edit lane records entries in the phone's change log (when "Offload to Gemini first" says so), never writes.
        val before = changes.all().map { it.id }.toSet()
        val answer = if (Offload.applies(settings.offloadFirst, source, handOffHost() != null)) editFirst(text, source) else askOnPhone(text, source, bypassHeavy = bypassHeavy)
        if (source == Source.TEXT || source == Source.NOTIFICATION) {
            // 22/3.6: a typed exchange is not a Capture of its own: its thread is one Capture, written once the chat has been quiet ([captureTypedThreads]).
            val made = changes.all().filter { it.id !in before }.map { it.id }
            val tid = chats.runThread
            if (tid != null && made.isNotEmpty()) typedMade.getOrPut(tid) { mutableListOf() } += made
            // T78c: one line says what was saved and where
            savedLine(made)?.let { chats.add(tid ?: chats.current(), Message.DECISION, it) }
            // 67/2: Skip queueing :Capture / changesReady on read-only EditPlan Q&A turns with empty typedMade.
            if (made.isNotEmpty() || answer !is Answer.Replied) scheduleTypedCapture()
        }
        return answer
    }

    /** T78c "Saved: <what> · <where it is now>" for the changes a typed line made; null when it made none. */
    private fun savedLine(ids: List<String>): String? {
        val made = ids.mapNotNull { changes.get(it) }.filterNot { it.bookkeeping }
        val first = made.firstOrNull() ?: return null
        val what = if (first.target.visibility != "normal") "a private item" else
            com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText.describe(first) { clock().describe(it) }
                .ifBlank { first.values[com.kbhatiya999.jarvis.core.memory.local.PhoneChange.TEXT] ?: first.target.title }.trim().take(80)
        val where = when {
            first.status == com.kbhatiya999.jarvis.core.memory.local.ChangeStatus.PROPOSED -> "waiting for your yes in Hand over"
            first.transport == com.kbhatiya999.jarvis.core.memory.local.Transport.LOCAL -> "on this phone"
            else -> "to send to Gemini"
        }
        return "Saved: $what · $where" + if (made.size > 1) " (and ${made.size - 1} more)" else ""
    }

    /** After a typed exchange behind the wall: once nothing was said for [Talks.IDLE_MS] the chat's lines are captured (a newer line moves it later). */
    fun scheduleTypedCapture() {
        typedJob()?.cancel()
        setTypedJob(launchQuietly {
            delay(Talks.IDLE_MS + 1_000L)
            captureTypedThreads()
        })
    }

    /**
     * 22/3.6: behind the wall every typed thread is ONE Capture (not one per request): its lines memory has not had (the thread's undigested lines), once the thread has been quiet for [Talks.IDLE_MS], or at
     * once with [force] (a hand-off). The Capture's id is the thread's id (`captureId`); lines added after it was written go in a later one, `<thread>-<time of its last line>`. The lines are marked had and
     * the thread is marked captured when it is queued, so a restart does not write it twice; a thread the phone was closed on is picked up when the app opens.
     */
    fun captureTypedThreads(force: Boolean = false) {
        if (!wall() || !enabled() || !isGraphReady()) return
        val at = now()
        for (t in chats.ofKind(ThreadKind.TYPED)) {
            if (!force && at - t.lastAt < Talks.IDLE_MS) continue
            val lines = chats.undigested(t.id)
            if (lines.none { it.fromUser }) continue
            val id = if (t.captureId == null) t.id else "${t.id}-${lines.last().time}"
            val talk = Talk(lines.first().time).apply {
                where = "chat (typed)"
                captureId = id
                val user = StringBuilder(); val jarvisSaid = StringBuilder(); var lineAt = lines.first().time
                fun flush() { if (user.isNotEmpty() || jarvisSaid.isNotEmpty()) endTurn(lineAt, user.toString(), jarvisSaid.toString()); user.clear(); jarvisSaid.clear() }
                for (m in lines) {
                    if (m.fromUser) { if (jarvisSaid.isNotEmpty()) flush(); if (user.isEmpty()) lineAt = m.time else user.append('\n'); user.append(m.text) }
                    else { if (jarvisSaid.isNotEmpty()) jarvisSaid.append('\n'); jarvisSaid.append(m.text) }
                }
                flush()
                typedMade.remove(t.id)?.takeIf { it.isNotEmpty() }?.let { notes = "Changes this chat made on the phone (PhoneChange ids, applied by you from the change log): ${it.joinToString(", ")}" }
            }
            if (captureTalk(talk, isTypedThread = true)) {
                chats.markDigested(t.id, lines.map { it.uid }.toSet())
                chats.captured(t.id, id)
            }
        }
    }

    /** The quick side on the phone: reads the graph with the skill (14/2.4: the planned list is not the truth), and escalates to the deep side when it is big. */
    suspend fun askOnPhone(text: String, source: Source, bypassHeavy: Boolean = false): Answer {
        val eventId = capture(text, source, bypassHeavy = bypassHeavy)
        return when (val quick = attempt(text, source, TaskClass.LIGHT, RunKind.QUICK, emptyList(), null, eventId)) {
            is Attempt.Done -> quick.answer
            is Attempt.Escalated -> escalate(text, source, quick.reason, quick.saved, eventId)
        }
    }

    /**
     * Writes the user's own words as a raw Event before any model runs (`by: 'phone'`), so what was said is never lost and the model files FROM
     * it. Returns its id when it landed now; when the graph cannot be reached the write waits in [queue] and the run gets no id. A spoken request
     * captures what the person said (the voice transcript), not the voice model's rewording.
     */
    suspend fun capture(text: String, source: Source, idWhenQueued: Boolean = false, verbatim: Boolean = false, bypassHeavy: Boolean = false): String? {
        if (source == Source.WAKE || !isGraphReady()) return null
        if (HeavyGate.isBlocked(text, bypassHeavy)) return null
        // 16/3.3: behind the wall the user's words reach memory only through a Capture (the talk's, or the chat's).
        if (wall()) return null
        val words = if (source == Source.VOICE && !verbatim) recentUserWords() ?: text else text
        // Memory has had these words now (or will, from the queue): a conversation digest does not need them again.
        chats.markSaidDigested(chats.runThread ?: chats.voiceThread() ?: chats.peekTyped(), words)
        val id = SaidWords.newId()
        val at = now()
        return when (val res = memoryWrites.recordSaidWords(id, words, at, source.name.lowercase())) {
            is CommandResult.Applied -> id
            is CommandResult.Queued -> {
                if (res.unreachable) setGraphDownAt(at)
                id.takeIf { idWhenQueued }
            }
            else -> id.takeIf { idWhenQueued }
        }
    }

    /**
     * 16/3.1: a talk ended: it goes into the inbox as one `:Capture` ([Inbox]), straight to the graph or into the queue when the graph cannot be
     * reached. A talk where the user said nothing is not captured. Not when the memory feature is off or the graph is not set up.
     */
    fun captureTalk(talk: Talk, isTypedThread: Boolean = false): Boolean {
        if (!enabled() || !isGraphReady()) return false
        if (talk.rantDispatched) return true
        // 145/40.116 Strip only un-bypassed heavy-moment turns/segments so earlier normal turns are preserved.
        val hasBlockedTurn = talk.turns.any { t -> HeavyGate.isBlocked(t.user) } ||
            talk.rantSegments.any { seg -> HeavyGate.isBlocked(seg.text) }
        val filteredTalk = if (!hasBlockedTurn) talk else Talk(talk.startedAt).also { clean ->
            clean.where = talk.where
            clean.captureId = talk.captureId
            clean.names = talk.names
            clean.notes = talk.notes
            clean.heardSeconds = talk.heardSeconds
            for (t in talk.turns) {
                if (!HeavyGate.isBlocked(t.user)) clean.endTurn(t.at, t.user, t.jarvis)
            }
            for (seg in talk.rantSegments) {
                if (!HeavyGate.isBlocked(seg.text)) clean.recordRantSegment(seg.atMs, seg.text)
            }
        }
        if (LockMediaGuard.shouldSuppressCapture(talk)) {
            JarvisLog.i("Memory", "lock-screen media capture suppressed (${talk.id}, ${talk.turns.size} turn(s))")
            return false
        }
        if (CaptureHygiene.isFillerUserSpeech(talk)) {
            JarvisLog.i("Memory", "filler capture suppressed (${talk.id}, ${talk.turns.size} turn(s))")
            return false
        }
        val said = filteredTalk.turns.any { it.user.isNotBlank() } || filteredTalk.rantSegments.isNotEmpty()
        if (!said && !filteredTalk.rantUsed && !filteredTalk.rantActive && filteredTalk.heardSeconds < SpeechHold.HEARD_KEEP_SECONDS) return false // 16/2.5 + T11: heard speech with no transcript is still captured
        val endedAt = now()
        scope().launch {
            // 16/4.3: behind the wall the mind's notes and list catch up with the end of the talk first, so the Capture has them.
            // 145/30.1 a talk that only asked questions is kept without a model call after it
            val onlyAsked = CaptureHygiene.isReadOnlyGeneralQa(filteredTalk) && filteredTalk.captureId == null
            if (wall() && said && !onlyAsked) { followTalkNow(filteredTalk, true); sweepTalk(filteredTalk) }
            // 139/1.1: O2 shadow record — validate talk.proposals without applying anything or touching :Capture.
            shadowRecord?.invoke(filteredTalk, endedAt)
            val c = Inbox.of(filteredTalk, endedAt) ?: return@launch
            // T62: keep the person's own lines in the append-only phone talk log and database copy (outside 30-day chat pruning).
            recordRemarks?.invoke(filteredTalk, endedAt, c.id)
            if (!said) {
                // T11: offline / untranscribed speech is captured into the inbox queue, recorded as unread, and surfaced in In-Tray.
                val added = captures.add(c)
                JarvisLog.i("Memory", "unread talk kept (${filteredTalk.heardSeconds} s heard, audio=${c.audio != null}): ${added.name.lowercase()}")
                onUnreadTalk?.invoke(c, filteredTalk)
                return@launch
            }
            // 140/1.1 + 143/1.1: O3 outbox review — commit PROPOSED entries before writing Capture as 'review' so a killed process cannot lose the talk.
            val heldEntries = if (wall()) planReviewHold?.invoke(c.id, filteredTalk, endedAt, isTypedThread) else null
            if (!heldEntries.isNullOrEmpty()) {
                commitReviewHold?.invoke(heldEntries)
                val added = captures.add(c, Inbox.REVIEW)
                JarvisLog.i("Memory", "talk held for review (${heldEntries.size} proposal(s), ${c.transcript.length} chars): ${added.name.lowercase()}")
                return@launch
            }
            val added = captures.add(c)
            JarvisLog.i("Memory", "talk captured into the inbox (${c.transcript.length} characters, ${filteredTalk.turns.size} turns): ${added.name.lowercase()}")
            // 16/6.3: a talk with a question for Gemini goes there now, with its notes; otherwise it waits as "N changes ready" (16/6.2).
            if (wall() && filteredTalk.forGemini.isNotEmpty()) handOffTalk(c, filteredTalk)
            else if (wall() && !CaptureHygiene.isChatter(filteredTalk)) changesReady(ChangesReady.of(c, Questions.mark(filteredTalk.proposals), endedAt))
        }
        return true
    }

    /**
     * 16/6.2: a talk was captured (written, or queued to be written): it joins the talks waiting for Gemini, and the phone says how many changes
     * wait, in a notification (a tap hands off: [handOffReady]) and as a line in the chat. Not when the setting is off.
     */
    fun changesReady(r: ChangesReady.Ready) {
        settings.addChangesReady(r)
        if (!settings.changesReadyNotice) return
        val list = settings.changesReady()
        val phone = changes.all().count { it.waiting && it.transport == Transport.PHONE_CHANGE }
        val title = ChangesReady.title(list, phone)
        chats.note(Message.ROUTE, "$title for Gemini · ${ChangesReady.text(list, phone).substringBefore(". Tap")}")
        // 30/4.3 no notification per talk any more: the chat line and the list above are kept, the Waiting for Gemini card on Today shows the total and the sort time posts at most one notification a day ([dailyNotice]).
    }

    /**
     * 16/6.2: the "N changes ready" tap (the app is in front): the existing hand-off, to the Gemini app or the web as the Gemini switch says, with
     * Gemini asked to file the waiting talks ([ChangesReady.prompt]). The list is cleared once copied; Gemini finds any waiting Capture itself, so
     * nothing is lost if the prompt is not sent. Returns one line to tell the person.
     */
    fun handOffReady(interactive: Boolean = true, target: GeminiTarget = GeminiTarget.DEFAULT): String {
        val host = handOffHost() ?: return "This device cannot open Gemini."
        val list = settings.changesReady()
        if (list.isEmpty()) { host.clearChangesReady(); return "Nothing from your talks is waiting for Gemini." }
        handOffStarted() // 30/4.3
        val prompt = ChangesReady.prompt(list, clock().nowForPrompt())
        val note = host.handOff(prompt, interactive, target)
        settings.addHandedOverReady(list)
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(prompt), now()))
        settings.clearChangesReady()
        host.clearChangesReady()
        chats.note(Message.ROUTE, "copied for Gemini · ${ChangesReady.title(list)} · file them there; I will look at memory when you are back")
        scheduleFollowUp()
        return note
    }

    /**
     * 15/2.3: a voice talk was cut while the person was speaking (a timer, the network, the phone), so the words of that turn never reached a model or memory. They are written as
     * said, exactly, like any spoken request (the graph, or the queue when it cannot be reached). Not when the memory feature is off.
     */
    fun keepSaid(words: String) {
        val said = words.trim()
        // 16/3.3: the talk's Capture keeps the words of a cut turn (16/3.1).
        if (said.isEmpty() || !enabled() || wall()) return
        if (HeavyGate.isBlocked(said)) return
        launchScope().launch {
            try {
                capture(said, Source.VOICE, verbatim = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "could not keep the words of a cut talk: ${e.message}")
            }
        }
    }
}
