package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.Companion.JOURNAL_MAX_CHARS
import com.kbhatiya999.jarvis.core.memory.Memory.JournalResult
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.JOURNAL_SORT_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.JOURNAL_STALE_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.ALREADY_QUEUED
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.JOURNAL_DUPLICATE_MS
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
import com.kbhatiya999.jarvis.core.memory.local.GraphJournalRepository
import com.kbhatiya999.jarvis.core.memory.local.JournalReader
import com.kbhatiya999.jarvis.core.memory.local.JournalStore
import com.kbhatiya999.jarvis.core.memory.local.str
import com.kbhatiya999.jarvis.core.memory.local.toJournalEntry
import com.kbhatiya999.jarvis.domain.JournalRepositoryPort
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
 * 76/5.14 The journal and the screens (journal asks and choices, screen requests) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder.
 */

/** 16/3.3: a journal entry behind the wall: one Capture whose transcript is the entry (with its mood and visibility), for Gemini to file. */
internal fun Memory.journalToInbox(words: String, mood: List<String>, visibility: String, source: String): JournalResult =
    journalUseCase.toInbox(words, mood, visibility, source)

/** Why a journal entry cannot be written now (the memory is not connected), or null. Checked at once, before anything asynchronous, so a caller can answer without waiting. */
internal fun Memory.journalBlockerImpl(): String? = journalUseCase.blocker()

/**
 * Writes one journal entry, no model: the person's own words with the phone's clock, through the skill's own `shape.journal` ([Templates]). Secret-shaped words are not kept (as in
 * [com.kbhatiya999.jarvis.core.memory.local.SaidWords]). The same words twice within two minutes are one entry (a voice model may call the tool twice). An unreachable memory keeps the
 * entry in the outbox, and the screen shows it as waiting. [visibility] is `private`, or `vault` (typed in the Journal screen only). Sorting is Gemini's, never the phone's.
 */
internal suspend fun Memory.journalImpl(text: String, mood: List<String> = emptyList(), visibility: String = "private", source: String = "app"): JournalResult =
    journalUseCase.write(text, mood, visibility, source)

/** Reads the journal again (one read, no model). Keeps what the screen shows when the read fails. True when it was read. */
internal suspend fun Memory.refreshJournalImpl(
    journalRepo: JournalRepositoryPort = GraphJournalRepository(graph),
): Boolean = journalUseCase.refresh(journalRepo)

/** The Journal screen opened: read again when what it shows is more than five minutes old (or was never read). */
internal fun Memory.journalOpenedImpl() = journalUseCase.opened()

/**
 * Deletes an entry (the owner asked, and confirmed in the screen). An entry still waiting in the outbox never reached the graph: it is only taken out of the outbox. Otherwise the
 * entry and its mood readings go (what Gemini made from it stays, its link goes); an unreachable memory keeps the deletion waiting and the screen hides the entry meanwhile.
 */
internal suspend fun Memory.deleteJournalImpl(id: String): JournalResult = journalUseCase.delete(id)

/** "Sort the journal in Gemini": the request waits in the tray with the rest and is copied for the Gemini app. Sorting the journal is the Gemini skill's job alone. */
internal fun Memory.sortJournalInGeminiImpl(open: Boolean = true): String = journalUseCase.sortInGemini(open)

/** Asks the app to show [name] (chat, today, journal, settings, an item code, or "item"). False when unknown. */
internal fun Memory.showScreenImpl(name: String, item: String? = null): Boolean {
    if (!item.isNullOrBlank()) return showItem(item)
    val trimmed = name.trim()
    if (WantCode.parse(trimmed) != null) return showItem(trimmed)
    // 90/4.1 a page inside a screen wins over the screen ("calendar week" is the Week)
    val page = Screens.page(trimmed)
    val screen = page?.first ?: Screens.parse(trimmed) ?: return false
    screenRequest.value = ScreenRequest(screen, ++screenRequestId, page = page?.second)
    return true
}

/** 47/3.1 Resolves [queryOrId] via voice/planning code + title lookup and opens the nested Item detail screen. */
internal fun Memory.itemIdFor(queryOrId: String): String? {
    val q = queryOrId.trim()
    if (q.isEmpty()) return null
    return resolvePlanningCandidate(q)?.id
        ?: resolveVoiceCandidate(q)?.id
        ?: projectedCatalogue().firstOrNull {
            val parsed = WantCode.parse(q)
            it.id == q || (parsed != null && (it.code.equals(parsed, true) || it.altCodes.any { a -> a.equals(parsed, true) }))
        }?.id
}

/** 86/3.1 Points at an item where it stands, without opening it. */
internal fun Memory.pointItemImpl(queryOrId: String): Boolean {
    pointAt.value = itemIdFor(queryOrId) ?: return false
    return true
}

/** 47/3.1 Opens the item's own page. */
internal fun Memory.showItemImpl(queryOrId: String): Boolean {
    val id = itemIdFor(queryOrId) ?: return false
    screenRequest.value = ScreenRequest(Screens.ITEM, ++screenRequestId, itemId = id)
    return true
}

/**
 * 31/5.5 The `reorganise` tool (voice, and the edit lane that shares it). 40/1.1: the person already said it, so it is **queued at once** through [askGeminiToReorganise], like the old Queue button, with no
 * sheet and no second yes. It checks that the op fits the item (from the phone's own copy) and, when a word it needs is missing (a new name, an area, a date, a kind), asks for that in words instead of guessing.
 * Returns what to tell them.
 */
internal fun Memory.reorganiseByVoiceImpl(opWord: String, id: String, to: String, candidates: Map<String, Candidate> = emptyMap()): String {
    val op = ReorgRequest.Op.parse(opWord.trim().lowercase())?.takeIf { it in VOICE_OPS } ?: return "I can end, retire, pause, resume, rename, move, merge or convert something, or take a change back: which one do you mean?"
    val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()
    val entry = cat.firstOrNull { it.id == id }
    val title = entry?.title ?: candidates[id]?.title ?: return "I could not find that item to ${op.title.lowercase()}. Which one do you mean?"
    val kind = entry?.let { ParaTree.kindOf(it) } ?: candidates[id]?.kind?.replaceFirstChar { it.uppercase() } ?: "Task"
    val clock = jarvis.agent.clock
    refusal(op, kind, entry)?.let { return it }
    fun area(word: String) = cat.firstOrNull { !it.archived && "Area" in it.kinds && it.id != id && (it.id == word.trim() || it.title.equals(word.trim(), ignoreCase = true)) }
    val arg = when (op) {
        ReorgRequest.Op.PAUSE -> ReorgRequest.Arg(atMs = clock.parseLocal("${to.trim().take(10)}T09:00")?.takeIf { it > now })
        ReorgRequest.Op.CONVERT -> ReorgRequest.Arg(toKind = to.trim().lowercase().replaceFirstChar { it.uppercase() }.takeIf { it in setOf("Task", "Routine", "Project") })
        ReorgRequest.Op.MOVE, ReorgRequest.Op.MERGE_AREA -> area(to)?.let { ReorgRequest.Arg(toId = it.id, toTitle = it.title) } ?: ReorgRequest.Arg()
        ReorgRequest.Op.RENAME -> ReorgRequest.Arg(title = to.trim().takeIf { it.isNotEmpty() })
        ReorgRequest.Op.UNDO -> undoable().firstOrNull { it.change.target.id == id }?.let { ReorgRequest.Arg(group = it.change.id) } ?: return "There is nothing to take back for “$title”: only changes Gemini applied in the last ${ReorgUndo.DAYS} days can be undone."
        else -> ReorgRequest.Arg()
    }
    val p = runCatching { reorgPreview(op, ReorgRequest.Target(id, title, kind), arg) }.getOrNull()
        ?: return when (op) {
            ReorgRequest.Op.RENAME -> "What should “${title.take(60)}” be called?"
            ReorgRequest.Op.MOVE, ReorgRequest.Op.MERGE_AREA -> "Which area should “${title.take(60)}” go to?"
            ReorgRequest.Op.PAUSE -> "Until when should “${title.take(60)}” be paused?"
            ReorgRequest.Op.CONVERT -> "What should “${title.take(60)}” become: a task, a routine or a project?"
            else -> "I could not queue that: tell me which item and what to do."
        }
    val said = askGeminiToReorganise(p)
    return if ("queued" in said) "Queued for Gemini: ${op.title} ${title.take(60)}. It is applied when you hand over on the Gemini tab." else said
}

/** Why [op] does not fit an item of [kind] (and [entry] as the copy knows it), or null when it does. */
internal fun Memory.refusal(op: ReorgRequest.Op, kind: String, entry: com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry?): String? = when {
    op == ReorgRequest.Op.RETIRE && kind != "Routine" -> "Only a routine is retired: a ${kind.lowercase()} is terminated."
    op == ReorgRequest.Op.TERMINATE && kind in setOf("Area", "Resource") -> "An area is merged into another one, not terminated: which area should its things go to?"
    op == ReorgRequest.Op.MERGE_AREA && kind != "Area" -> "Only an area is merged into another one."
    op == ReorgRequest.Op.RESUME && entry?.status != "waiting" -> "That is not paused."
    else -> null
}

internal fun Memory.screenRequestHandledImpl(request: ScreenRequest) {
    if (screenRequest.value == request) screenRequest.value = null
}
