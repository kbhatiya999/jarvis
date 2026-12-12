package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.RantUiState
import com.kbhatiya999.jarvis.core.memory.Memory.VoiceAsk
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.TALK_REFRESH_MS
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
 * 76/5.15 The voice model's functions (consult, rant mode, hand-off from voice, follow talk, read-ahead) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder.
 */

/** 16/4.3: a turn was added to a talk: behind the wall the mind's notes and list are brought up to date when due ([Mind.due]), in the background. */
internal fun Memory.followTalkImpl(talk: com.kbhatiya999.jarvis.core.Talk, force: Boolean = false) {
    if (!enabled || !wall) return
    if (!force) readAheadFrom(talk)
    if (!Mind.due(talk, now, force) || mindLock.isLocked) return
    scope.launch { followTalkNow(talk, force) }
}

/**
 * 16/4.7: the owner just named something memory holds ([FastReads.named] on the catalogue): its neighbours are read at once through the
 * [reader], in the background, and kept on the talk for the mind ([com.kbhatiya999.jarvis.core.Talk.readAhead]). At most
 * [FastReads.AHEAD_PER_TURN] a turn and [FastReads.AHEAD_PER_TALK] a talk. Returns the items it started reading.
 */
internal fun Memory.readAheadFromImpl(talk: com.kbhatiya999.jarvis.core.Talk): List<String> {
    if (!settings.neo4jConfigured || !settings.graphReady) return emptyList()
    val said = talk.turns.lastOrNull()?.user?.takeIf { it.isNotBlank() } ?: return emptyList()
    val room = FastReads.AHEAD_PER_TALK - talk.readAhead.size
    if (room <= 0) return emptyList()
    val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items ?: return emptyList()
    val named = FastReads.named(said, cat, talk.readAhead.keys, minOf(FastReads.AHEAD_PER_TURN, room))
    for (e in named) {
        talk.readAhead[e.id] = FastReads.Ahead(e.id, e.title, listOf(e.title + " (reading…)"), e.visibility != "normal")
        scope.launch {
            try {
                val s = FastReads.neighbours(e.id)
                talk.readAhead[e.id] = FastReads.ahead(e.id, e.title, reader.read(s.text, s.json))
            } catch (x: CancellationException) {
                throw x
            } catch (x: Exception) {
                JarvisLog.w("Memory", "read-ahead of an item failed: ${x.message}")
            }
        }
    }
    if (named.isNotEmpty()) JarvisLog.i("Memory", "read ahead: ${named.size} item(s) named in the talk")
    return named.map { it.id }
}

/**
 * 16/5.1: the names the voice should listen for: from the catalogue (when it is this database's) and [people], unless switched off or
 * the live model [model] refused them before. Empty when memory is off.
 */
internal fun Memory.vocabularyImpl(people: List<String>, model: String): List<String> {
    if (!settings.voiceVocabulary || settings.vocabularyRefusedBy == model) return emptyList()
    val cat = if (enabled) catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty() else emptyList()
    return Vocabulary.of(cat, people)
}

/**
 * 16/5.3: the names a talk's mind may correct a misheard word to: the catalogue's (when it is this database's) and [people]. Unlike the
 * voice's vocabulary, a live model's refusal does not matter here; the same setting switches both off. Empty when memory is off.
 */
internal fun Memory.knownNamesImpl(people: List<String>): List<NameFixes.Known> {
    if (!enabled || !settings.voiceVocabulary) return emptyList()
    return NameFixes.known(catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty(), people)
}

/**
 * 16/4.7: a talk began: while the voice gets ready, the working set and the catalogue are read again if they are old, so the mind and the
 * read-ahead start from what memory holds now.
 */
internal fun Memory.talkStartedImpl() {
    if (!enabled || !settings.neo4jConfigured || !settings.graphReady) return
    scope.launch {
        try {
            refreshIfStale(TALK_REFRESH_MS)
            refreshCatalogueIfStale()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "working set not refreshed at the talk's start: ${e.message}")
        }
    }
}

/**
 * 16/4.3: asks the pool's MIND models, in order, for updated notes and proposals on [talk] and keeps them on it ([Proposals.read] grounds
 * each quote). A model that fails hands over to the next; when none answers the notes stay as they were. False when nothing was updated.
 */
internal suspend fun Memory.followTalkNowImpl(talk: com.kbhatiya999.jarvis.core.Talk, force: Boolean = false): Boolean = mindLock.withLock {
    if (!Mind.due(talk, now, force)) return@withLock false
    val covered = Mind.ownerChars(talk)
    class Noted(val model: ModelRef, val draft: Proposals.Draft, val privateAllowed: Boolean)
    val noted = tryEach(LlmRequest(duty = dev.freellm.Duty.HEAVY, needsTools = false), noteWorked = false, onFailed = { JarvisLog.w("Memory", "mind notes: ${it.model.id} failed (${it.error.brief}); trying the next") }) { model ->
        val privateAllowed = !model.provider.thirdParty || settings.allowPrivate(model.provider)
        val messages = listOf(
            ChatMessage.System(Mind.SYSTEM),
            ChatMessage.User(Mind.request(talk, knownFor(model), jarvis.agent.clock.nowForPrompt(), !privateAllowed)),
        )
        asRefusal {
            val reply = chat.chat(model, messages, emptyList(), Mind.TIMEOUT_MS).text.orEmpty()
            val draft = Proposals.read(reply, talk) ?: throw LlmException("gave no JSON", unavailable = true, brief = "gave no JSON")
            Noted(model, draft, privateAllowed)
        }
    }
    if (noted != null) {
        val (model, draft, privateAllowed) = Triple(noted.model, noted.draft, noted.privateAllowed)
        talk.notes = draft.notes ?: talk.notes
        talk.proposals = draft.proposals
        // 16/5.3: only a name this model was shown, checked against what the owner said.
        val shown = NameFixes.shown(talk.names, privateAllowed)
        talk.nameFixes = NameFixes.merge(talk.nameFixes, draft.names.mapNotNull { (h, n) -> NameFixes.accept(h, n, talk, shown) })
        talk.notedChars = covered
        talk.notedAt = now
        JarvisLog.i("Memory", "mind notes updated by ${model.id}: ${draft.proposals.size} proposal(s), ${draft.proposals.count { !it.sure }} unsure")
        askBack(talk)
        return@withLock true
    }
    talk.notedAt = now // not again at once: the next turn tries after the gap
    false
}

/**
 * 16/4.5: the questions a rule asks for ([Questions.pick]), at most [Questions.MAX_PER_TALK] in a talk and none twice, given to the voice
 * for the next pause ([com.kbhatiya999.jarvis.core.Talk.whisper]). Nothing when the talk has closed. Returns how many were given.
 */
internal fun Memory.askBackImpl(talk: com.kbhatiya999.jarvis.core.Talk): Int {
    val give = talk.whisper ?: return 0
    val qs = Questions.pick(talk.proposals, talk.asked, Questions.MAX_PER_TALK - talk.asked.size)
    if (qs.isEmpty()) return 0
    talk.asked += qs.map { it.key }
    JarvisLog.i("Memory", "mind asks back: ${qs.joinToString { it.reason.name.lowercase() }}")
    give(Questions.whisper(qs))
    return qs.size
}

/**
 * 16/4.6: `read_back` from a Live session, when the owner is wrapping up. The notes catch up with the talk and the sweep runs (once), then
 * the voice is given the read-back as a [Whisper] (`WHEN_IDLE`): the counts and the new, changed and needs-a-yes items the first time
 * ([ReadBack.spoken]), only the differences after a correction ([ReadBack.since]). The full list goes to the chat screen ([ReadBack.screen]).
 */
internal fun Memory.readBackFromVoiceImpl(talk: com.kbhatiya999.jarvis.core.Talk?, reply: (JsonObject) -> Unit) {
    if (talk == null) return reply(Whisper.error("There is no talk to read back.", Whisper.When.WHEN_IDLE))
    if (!wall) return reply(Whisper.error("Nothing to read back: with the inbox wall off, changes are saved as you go.", Whisper.When.WHEN_IDLE))
    scope.launch {
        try {
            followTalkNow(talk, force = true)
            sweepTalk(talk)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "read-back: the list could not be brought up to date (${e.message})")
        }
        val list = Questions.mark(talk.proposals)
        val before = talk.readBack
        talk.readBack = list
        jarvis.chats.add(talk.id, Message.JARVIS, ReadBack.screen(list)) // 22/3.3: into the talk's own thread
        JarvisLog.i("Memory", "read-back ${if (before == null) "first" else "again"}: ${ReadBack.counts(list)}")
        reply(Whisper.result(if (before == null) ReadBack.spoken(list) else ReadBack.since(before, list), Whisper.When.WHEN_IDLE))
    }
}

/**
 * 16/4.4: the end-of-talk sweep. The transcript is checked part by part ([Mind.parts], each call under [Mind.SWEEP_CALL_CHARS]) against the
 * list: what is missing is added, what a part contradicts is marked unsure ([Proposals.mergeSweep]); nothing is removed. Each part goes to
 * the pool's MIND models in order; a part no model answers is skipped (logged, and counted in [com.kbhatiya999.jarvis.core.Talk.sweptParts]).
 * A talk shorter than [Mind.SWEEP_MIN_CHARS] is not swept: the last notes update read all of it. Returns the parts checked.
 */
internal suspend fun Memory.sweepTalkImpl(talk: com.kbhatiya999.jarvis.core.Talk): Int = mindLock.withLock {
    if (talk.sweepParts > 0 || talk.transcript().length < Mind.SWEEP_MIN_CHARS) return@withLock 0
    val parts = Mind.parts(talk, Mind.partChars(talk.proposals))
    talk.sweepParts = parts.size
    parts.forEachIndexed { i, part ->
        val request = Mind.sweepRequest(talk.proposals, part, i, parts.size)
        val merged = tryEach(LlmRequest(duty = dev.freellm.Duty.HEAVY, needsTools = true), noteWorked = false, onFailed = { JarvisLog.w("Memory", "sweep part ${i + 1}: ${it.model.id} failed (${it.error.brief}); trying the next") }) { model ->
            asRefusal {
                val reply = chat.chat(model, listOf(ChatMessage.System(Mind.SWEEP_SYSTEM), ChatMessage.User(request)), emptyList(), Mind.TIMEOUT_MS).text.orEmpty()
                Proposals.mergeSweep(talk.proposals, reply, talk) ?: throw LlmException("gave nothing usable", unavailable = true, brief = "gave nothing usable")
            }
        }
        if (merged != null) {
            talk.proposals = merged
            talk.sweptParts++
        }
    }
    // Gemini is told when the check did not cover the whole talk (the Capture has no field for it; its statement stays the one the wall allows).
    if (talk.sweptParts < parts.size) talk.notes = listOfNotNull(talk.notes?.trim()?.takeIf { it.isNotEmpty() }, Mind.sweepShort(talk.sweptParts, parts.size)).joinToString("\n")
    JarvisLog.i("Memory", "sweep: ${talk.sweptParts} of ${parts.size} part(s) checked; ${talk.proposals.count { it.swept }} found, ${talk.proposals.count { !it.sure }} unsure")
    talk.sweptParts
}

/**
 * 16/4.2: `consult_mind` from a Live session. The voice keeps talking (the call is `NON_BLOCKING`); the mind answers from memory with the
 * end of the talk for context (behind the wall read-only, on the pool's MIND models), and the answer goes back as a [Whisper].
 */
internal fun Memory.consultFromVoiceImpl(about: String, kind: String, talk: com.kbhatiya999.jarvis.core.Talk?, reply: (JsonObject) -> Unit) {
    if (about.isBlank()) return reply(Whisper.error("Nothing to check: carry on the talk.", Whisper.When.SILENT))
    scope.launch {
        val answer = try {
            val readFirst = if (Whisper.schedulingFor(kind) == Whisper.When.WHEN_IDLE) {
                readFirstQuestionAnswer(about, talk)
            } else null
            readFirst ?: ask(Whisper.request(about, kind, talk, wall), Source.VOICE, talk?.let { VoiceAsk(it, about) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Answer.Failed(e.message ?: e::class.simpleName ?: "error")
        }
        if (Whisper.schedulingFor(kind) == Whisper.When.SILENT && talk != null) followTalk(talk, force = true) // 16/4.3: a note is news for the list
        JarvisLog.i("Memory", "whisper (${Whisper.schedulingFor(kind)}): ${answer::class.simpleName}")
        reply(Whisper.of(answer, kind, wall))
    }
}

/** Quick Win Patch: Read-first factual lookup (`Catalogue` + read-only Neo4j `write = false`) before falling back to rate-limited Gemini API. */
internal suspend fun Memory.readFirstQuestionAnswer(about: String, talk: com.kbhatiya999.jarvis.core.Talk?): Answer.Replied? {
    val started = now
    val curWs = currentWorkingSet()
    val cat = projectedCatalogue()
    val active = resolveActiveAttention()
    val log = settings.wakeLog()
    val targetId = active?.itemId ?: log.pendingTalkAbout ?: log.raisedAbout
    val extraTitle = active?.title ?: talk?.turns?.lastOrNull()?.jarvis
    val localFacts = LocalGraphContext.searchCatalogue(
        query = about,
        targetId = targetId,
        catalogue = cat,
        ws = curWs,
        describe = jarvis.agent.clock::describe,
        includePrivate = true,
    )
    val neo4jFacts = if (settings.neo4jConfigured && settings.graphReady) {
        kotlinx.coroutines.withTimeoutOrNull(2_000L) {
            LocalGraphContext.queryReadOnlyNeo4j(
                graph = graph,
                targetId = targetId,
                queryText = about,
                extraTitle = extraTitle,
                includePrivate = true,
                describe = jarvis.agent.clock::describe,
            )
        }
    } else null
    val combined = listOfNotNull(
        neo4jFacts?.let { "Graph: $it" },
        localFacts?.let { "Local index: $it" },
    ).joinToString(" | ").take(950)
    if (combined.isBlank()) return null
    JarvisLog.i("Memory", "consult_mind read-first answered in ${(now - started).coerceAtLeast(1L)} ms (neo4j=${neo4jFacts != null}, local=${localFacts != null})")
    return Answer.Replied(combined, wrote = false)
}

/**
 * 10/4.1: "take this to Gemini" said in a voice talk. The words are saved as said first, queued in the tray, and the bundle is copied with an "Open Gemini" notification (the app is not in front
 * during a talk, so Android may not open Gemini by itself). Returns the line for the person, or null when this device cannot open Gemini.
 */
internal suspend fun Memory.handToGeminiNowImpl(topic: String): String? {
    val host = handOffHost ?: return null
    val words = topic.trim()
    val id = capture(words, Source.VOICE, idWhenQueued = true)
    addToTray(words, Source.VOICE, "discussion: handed over by voice", listOf("kept on the phone as said; Gemini carries on the discussion"), id)
    return copyWaiting(interactive = false).also { if (id != null) refreshWorkingSet() }
}

internal fun Memory.resolveActiveAttention(): AttentionItem? {
    activeAttentionItem?.let { return it }
    val log = settings.wakeLog()
    val key = log.pendingAttentionKey ?: return null
    val itemId = key.substringBefore(':')
    val kindName = key.substringAfter(':', log.pendingAttentionKind.orEmpty())
    val ws = currentWorkingSet()
    val todayStr = jarvis.agent.clock.localDate(now)
    val startOfDayMs = jarvis.agent.clock.parseLocal("${todayStr}T00:00") ?: 0L
    val items = AttentionDetector.scan(
        projectedCatalogue(), ws, now, jarvis.agent.clock::describe,
        slots = todaySlots(ws), day = todayStr, pacer = settings.attentionPacer(), neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = currentDayMode(),
    )
    return items.firstOrNull { it.key == key }
        ?: items.firstOrNull { it.itemId == itemId && it.kind.name == kindName }
        ?: log.pendingTalkAbout?.let { id -> items.firstOrNull { it.itemId == id } }
}

internal fun Memory.updateRantUiImpl(active: Boolean, talk: com.kbhatiya999.jarvis.core.Talk? = null, note: String? = null) {
    val segs = talk?.rantSegments?.size ?: if (active) rantState.value.segments else 0
    val ch = talk?.rantChars() ?: if (active) rantState.value.chars else 0
    val start = talk?.rantStartedAt?.takeIf { it > 0L } ?: if (active) (rantState.value.startedAtMs.takeIf { it > 0L } ?: now) else 0L
    rantState.value = RantUiState(
        active = active,
        segments = segs,
        chars = ch,
        startedAtMs = start,
        statusNote = note,
    )
}

/**
 * Large Win #2 (`TASK-13`): Persists the complete stitched verbatim transcript onto `:Capture` and
 * dispatches an autonomous `@jarvis` multi-node extraction handover (`autoReturn = true`).
 */
internal fun Memory.finishRantAndHandOffImpl(
    talk: com.kbhatiya999.jarvis.core.Talk,
    onStatus: ((String) -> Unit)? = null,
) {
    val verbatim = talk.fullVerbatimTranscript()
    if (verbatim.isBlank() && talk.heardSeconds < com.kbhatiya999.jarvis.core.SpeechHold.HEARD_KEEP_SECONDS) {
        updateRantUi(active = false, note = "No rant speech recorded yet.")
        onStatus?.invoke("No speech captured in Rant Mode.")
        return
    }
    talk.rantDispatched = true
    val endedAt = now
    val segCount = talk.rantSegments.size.coerceAtLeast(talk.turns.count { it.user.isNotBlank() })
    val durSec = (((endedAt - (talk.rantStartedAt.takeIf { it > 0L } ?: talk.startedAt)).coerceAtLeast(1_000L)) / 1000L).toInt()
    updateRantUi(active = false, talk = talk, note = "Saving verbatim capture (${verbatim.length} chars)…")
    val host = handOffHost
    scope.launch {
        try {
            try { sendPhoneChanges(); flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                JarvisLog.w("Memory", "changes not sent before rant hand-off", e)
            }
            val cap = Inbox.of(talk, endedAt)
            val capId = cap?.id ?: talk.captureId ?: talk.id
            if (cap != null) {
                talk.captureId = cap.id
                captures.add(cap)
                try { flushQueue() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            }
            val composed = GeminiPromptComposer.composeRantExtraction(
                captureId = capId,
                verbatimTranscript = cap?.transcript ?: verbatim,
                segmentCount = segCount,
                durationSec = durSec,
                nowLocal = jarvis.agent.clock.nowForPrompt(),
            )
            handOffStarted()
            settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), now))
            jarvis.chats.note(Message.ROUTE, "rant mode · ${cap?.transcript?.length ?: verbatim.length} chars ($segCount seg) · handing off to Gemini")
            scheduleFollowUp()
            JarvisLog.i("RantMode", "saved Capture $capId ($segCount segs, ${(cap?.transcript ?: verbatim).length} chars) -> Gemini")
            if (host != null && host.canAutoLaunch()) {
                onStatus?.invoke("Opening Gemini to process your rant (${(cap?.transcript ?: verbatim).length} chars)…")
                updateRantUi(active = false, note = "Processing rant in Gemini…")
                val liveSync = kotlinx.coroutines.withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
                if (liveSync != null) lastHandOffSyncVersion = liveSync
                onPrepareGeminiLaunch?.invoke()
                host.prepareForLaunch()
                if (settings.handOffInBrowser) host.dispatchOnWeb(composed, autoReturn = true) else host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
            } else {
                addToTray(composed, Source.VOICE, "rant mode: verbatim capture ready", listOf("kept verbatim ($segCount segments)"), capId)
                copyWaiting(interactive = false)
                onStatus?.invoke("Rant saved (${(cap?.transcript ?: verbatim).length} chars); tap notification to open Gemini.")
                updateRantUi(active = false, note = "Rant saved (${(cap?.transcript ?: verbatim).length} chars); queued for Gemini.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("RantMode", "rant finish failed", e)
            onStatus?.invoke("Rant saved locally; Gemini dispatch failed: ${e.message}")
        }
    }
}

/** `hand_to_gemini` from a Live session: requires explicit confirmation, flushes pending phone changes, and auto-launches when unlocked/BAL-exempt (42/1.3). */
internal fun Memory.handToGeminiFromVoiceImpl(topic: String, talk: com.kbhatiya999.jarvis.core.Talk? = null, confirmed: Boolean = true, reply: (JsonObject) -> Unit) {
    if (!confirmed) return reply(error("Do NOT hand over yet: ask the user aloud first and wait for them to say yes."))
    if (topic.isBlank()) return reply(error("There is nothing to hand over: ask what they want to talk about."))
    val host = handOffHost ?: return reply(error("This phone cannot open Gemini. Tell the user nothing was handed over."))
    scope.launch {
        try {
            // 42/1.3 Auto-flush PhoneChanges + Capture queue before building the bundle so Gemini reads fresh Neo4j state.
            try { sendPhoneChanges(); flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                JarvisLog.w("Memory", "changes not sent before voice hand-off", e)
            }
            val words = topic.trim()
            if (com.kbhatiya999.jarvis.core.QueueHandover.matches(words)) {
                val canLaunch = host.canAutoLaunch()
                if (canLaunch) {
                    onPrepareGeminiLaunch?.invoke()
                    host.prepareForLaunch()
                }
                val handOffMsg = handOffBacklog(GeminiTarget.DEFAULT, interactive = canLaunch, autoReturn = canLaunch)
                val sayMsg = if (canLaunch) "Opening Gemini now to process your queued items ($handOffMsg). Say briefly you opened Gemini and call end_conversation."
                else "Queued items are copied and a notification is ready to open Gemini ($handOffMsg). Tell the user briefly and call end_conversation."
                reply(result(sayMsg))
                return@launch
            }
            val id = capture(words, Source.VOICE, idWhenQueued = true)
            val attention = resolveActiveAttention()
            if (attention != null) {
                attentionActionTaken = true
                val catItem = projectedCatalogue().firstOrNull { it.id == attention.itemId }
                val simpleKnob = DirectKnob.tryParseSimpleVoiceDecision(attention, words, catItem, jarvis.agent.clock, now)
                if (simpleKnob != null) {
                    activeAttentionItem = null
                    val curLog = settings.wakeLog()
                    if (curLog.pendingAttentionKey != null || curLog.pendingAttentionKind != null) {
                        settings.saveWakeLog(curLog.copy(pendingAttentionKey = null, pendingAttentionKind = null))
                    }
                    talk?.forGemini = emptyList()
                    applyDirectKnobUpdate(
                        itemId = attention.itemId,
                        title = attention.title,
                        code = attention.code,
                        kind = attention.kind.name,
                        pacerKey = attention.key,
                        spec = simpleKnob,
                        fromVoice = true,
                        onVoiceReady = { msg -> reply(result(msg)) },
                    )
                    return@launch
                }
                val composed = GeminiPromptComposer.compose(
                    GeminiPromptComposer.Intent(
                        itemId = attention.itemId,
                        code = attention.code,
                        title = attention.title,
                        kind = attention.kind.name,
                        userDecision = words,
                        rescue = attention.rescue,
                    ),
                    jarvis.agent.clock.nowForPrompt(),
                    talkId = id,
                )
                settings.saveAttentionPacer(AttentionPacer.onConverted(settings.attentionPacer(), attention.key, now))
                activeAttentionItem = null
                val curLog = settings.wakeLog()
                if (curLog.pendingAttentionKey != null || curLog.pendingAttentionKind != null) {
                    settings.saveWakeLog(curLog.copy(pendingAttentionKey = null, pendingAttentionKind = null))
                }
                talk?.forGemini = emptyList()
                if (id != null) refreshWorkingSet()
                handOffStarted()
                settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), now))
                jarvis.chats.note(Message.ROUTE, "auto-dispatched to Gemini · ${attention.code ?: attention.title.ifBlank { attention.itemId }} · $words")
                scheduleFollowUp()
                JarvisLog.i("Attention", "auto-dispatching ${attention.key} rescue=${attention.rescue} via GeminiPromptComposer (${composed.length} chars)")
                if (host.canAutoLaunch()) {
                    reply(result("Opening Gemini now. Say aloud briefly: \"Got it, opening Gemini now to update that.\" and call end_conversation."))
                    val t0 = now
                    val liveSync = kotlinx.coroutines.withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
                    if (liveSync != null) lastHandOffSyncVersion = liveSync
                    val waitLeft = (t0 + 1_500L - now).coerceAtLeast(0L)
                    if (waitLeft > 0L) kotlinx.coroutines.delay(waitLeft)
                    onPrepareGeminiLaunch?.invoke()
                    host.prepareForLaunch()
                    if (settings.handOffInBrowser) host.dispatchOnWeb(composed, autoReturn = true) else host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
                } else {
                    addToTray(composed, Source.VOICE, "attention: auto-dispatch queued", emptyList(), id)
                    copyWaiting(interactive = false)
                    reply(result("Phone is locked or busy, so I queued that update for Gemini in a notification. Tell them briefly they can tap the notification to open Gemini, then call end_conversation."))
                }
                return@launch
            }
            val talkNotes = talk?.let { t ->
                t.notes?.takeIf { it.isNotBlank() } ?: t.turns.takeLast(4).mapNotNull { turn ->
                    val u = turn.user.trim(); val j = turn.jarvis.trim()
                    if (u.isEmpty() && j.isEmpty()) null else "User: $u / Jarvis: $j"
                }.joinToString("\n")
            }?.takeIf { it.isNotBlank() }
            if (talk != null && (talkNotes != null || talk.forGemini.isNotEmpty())) {
                val asks = TalkHandOff.add(talk.forGemini, TalkHandOff.Ask(words, "handed over by voice"))
                val (request, why, saved) = TalkHandOff.parts(asks, id, talkNotes)
                addToTray(request, Source.VOICE, why, saved, id)
                // Clear so captureTalk at talk end does not duplicate this hand-off or post a redundant notification.
                talk.forGemini = emptyList()
            } else {
                addToTray(words, Source.VOICE, "discussion: handed over by voice", listOf("kept on the phone as said; Gemini carries on the discussion"), id)
            }
            if (id != null) refreshWorkingSet()
            val launched = if (host.canAutoLaunch()) {
                onPrepareGeminiLaunch?.invoke()
                host.prepareForLaunch()
                !copyWaiting(interactive = true).startsWith("Queued.")
            } else {
                copyWaiting(interactive = false)
                false
            }
            val split = settings.lastSplitNotice?.takeIf { launched }
            reply(
                when {
                    launched && split != null -> result("Opened Gemini and copied your request. Note: $split Tell the user briefly that remaining items stay queued, reply in 1-2 words (e.g. 'Bye.'), and call end_conversation.")
                    launched -> result("Opened Gemini and copied your request. Reply in 1-2 words (e.g. 'Opening Gemini.') and call end_conversation.")
                    else -> result("Phone is locked or busy, so I queued it in a notification. Tell them briefly they can tap the notification to open Gemini, then call end_conversation.")
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reply(error("Could not hand it over (${e.message ?: e::class.simpleName}). Tell the user nothing was handed over."))
        }
    }
}
