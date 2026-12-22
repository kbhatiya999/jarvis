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
internal fun Memory.journalToInbox(words: String, mood: List<String>, visibility: String, source: String): JournalResult {
    val talk = com.kbhatiya999.jarvis.core.Talk(now).apply {
        where = "journal ($source)"
        val moods = mood.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        endTurn(now, "Journal entry" + (if (moods.isEmpty()) "" else " (mood: ${moods.joinToString(", ")})") + " [$visibility]: " + words.trim(), "")
    }
    recordCapture(talk, ChangeKind.JOURNAL, "journal", ChangeTarget(null, "journal", words.trim().take(60), visibility), words.trim())
    journalEntries.value = pendingJournalFromLog() + journalEntries.value.filterNot { e -> e.pending && e.id.startsWith("capture:") }
    captureTalk(talk)
    return JournalResult(true, "Kept in your inbox: Gemini files it in your journal.", queued = true)
}

/** Why a journal entry cannot be written now (the memory is not connected), or null. Checked at once, before anything asynchronous, so a caller can answer without waiting. */
internal fun Memory.journalBlockerImpl(): String? =
    if (!settings.neo4jConfigured || !settings.graphReady) "Your memory is not connected yet, so nothing was written to the journal." else null

/**
 * Writes one journal entry, no model: the person's own words with the phone's clock, through the skill's own `shape.journal` ([Templates]). Secret-shaped words are not kept (as in
 * [com.kbhatiya999.jarvis.core.memory.local.SaidWords]). The same words twice within two minutes are one entry (a voice model may call the tool twice). An unreachable memory keeps the
 * entry in the outbox, and the screen shows it as waiting. [visibility] is `private`, or `vault` (typed in the Journal screen only). Sorting is Gemini's, never the phone's.
 */
internal suspend fun Memory.journalImpl(text: String, mood: List<String> = emptyList(), visibility: String = "private", source: String = "app"): JournalResult {
    val words = text.trim()
    if (words.isEmpty()) return JournalResult(false, "There was nothing to write in the journal.")
    journalBlocker()?.let { return JournalResult(false, it) }
    // 16/3.3: behind the wall a journal entry goes into the inbox as a Capture, and Gemini files it in the journal.
    if (wall) return journalToInbox(words, mood, visibility, source)
    val key = words.lowercase()
    lastJournal?.let { (k, at, id) -> if (k == key && now - at < JOURNAL_DUPLICATE_MS) return JournalResult(true, "That is already in your journal.", id = id) }
    val secret = MemoryConvert.secretShaped(words)
    val kept = if (secret) MemoryConvert.REDACTED else words.take(JOURNAL_MAX_CHARS)
    val vis = when (visibility) { "vault" -> "vault"; "normal" -> "normal"; else -> "private" } // 10/6.2: the person chooses private or normal; vault only from the Journal screen
    if (visibility == "vault" && source != "app") return JournalResult(false, "A vault entry can only be written from the Journal screen.")
    val moods = mood.map { it.trim().lowercase().take(24) }.filter { it.isNotEmpty() }.distinct().take(5)
    val from = if (source in setOf("app", "voice", "chat")) source else "app"
    val bound = Templates.bind(
        SkillParts.SHAPE_JOURNAL, currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName(), "phone",
        mapOf("text" to kept, "mood" to moods, "source" to from, "visibility" to vis), atMs = now,
    )
    val sent = try {
        TemplateSender(graph, queue, { now }).send(bound, JournalReader.KIND)
    } catch (e: TemplateSender.Refused) {
        return JournalResult(false, "Your memory refused the journal entry (${e.why.take(120)}), so it was not saved.")
    }
    if (sent == TemplateSender.Sent.NOTHING_MATCHED) return JournalResult(false, "Your memory did not confirm the journal entry, so it was not saved.")
    val queued = sent == TemplateSender.Sent.QUEUED
    val id = bound.ids.single()
    lastJournal = Triple(key, now, id)
    val entry = JournalEntry(id, kept, now, moods, vis, pending = queued)
    journalEntries.value = listOf(entry) + journalEntries.value.filterNot { it.id == id }
    if (!queued) journalStore.save(journalEntries.value, journalReadAt.takeIf { it > 0 } ?: now, connectionKey())
    // Today shows the count and the last entry's time at once; the next read of memory confirms them.
    workingSet.value?.let { ws -> workingSet.value = ws.copy(unsortedJournal = ws.unsortedJournal + if (vis == "vault") 0 else 1, lastJournalMs = now) }
    val said = when {
        secret -> "That looked like a secret, so I only wrote that something was withheld."
        vis == "vault" -> "Written to your journal, in the vault."
        vis == "normal" -> "Written to your journal, as normal."
        else -> "Written to your journal, as private."
    }
    return JournalResult(true, if (queued) "$said It is saved on the phone and reaches your memory when the connection is back." else said, queued, id)
}

/** Reads the journal again (one read, no model). Keeps what the screen shows when the read fails. True when it was read. */
internal suspend fun Memory.refreshJournalImpl(
    journalRepo: JournalRepositoryPort = GraphJournalRepository(graph),
): Boolean {
    if (!settings.neo4jConfigured || !settings.graphReady) return false
    return try {
        val entries = journalRepo.readRecent().map { it.toJournalEntry() }
        journalReadAt = now
        journalStore.save(entries, now, connectionKey())
        journalEntries.value = pendingJournalFromLog() + JournalReader.merge(entries, queue.items())
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: GraphException) {
        if (e.unreachable) graphDownAt = now
        false
    }
}

/** The Journal screen opened: read again when what it shows is more than five minutes old (or was never read). */
internal fun Memory.journalOpenedImpl() {
    if (now - journalReadAt > JOURNAL_STALE_MS) scope.launch { refreshJournal() }
}

/**
 * Deletes an entry (the owner asked, and confirmed in the screen). An entry still waiting in the outbox never reached the graph: it is only taken out of the outbox. Otherwise the
 * entry and its mood readings go (what Gemini made from it stays, its link goes); an unreachable memory keeps the deletion waiting and the screen hides the entry meanwhile.
 */
internal suspend fun Memory.deleteJournalImpl(id: String): JournalResult {
    val gone = { journalEntries.value = journalEntries.value.filterNot { it.id == id }; journalStore.save(journalEntries.value, journalReadAt, connectionKey()) }
    if (queue.items().any { it.id == id && it.kind == JournalReader.KIND }) {
        queue.remove(id)
        gone()
        return JournalResult(true, "Deleted. It had not reached your memory yet.")
    }
    if (!settings.neo4jConfigured || !settings.graphReady) return JournalResult(false, "Your memory is not connected, so the entry was not deleted.")
    if (wall) return JournalResult(false, "Only Gemini changes your memory now (the inbox wall): ask Gemini to delete this entry.") // 16/3.3
    val bound = Templates.bind(SkillParts.SHAPE_DELETE_JOURNAL, currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName(), "phone", mapOf("id" to id))
    val sent = try {
        TemplateSender(graph, queue, { now }).send(bound, JournalReader.DELETE_KIND)
    } catch (e: TemplateSender.Refused) {
        return JournalResult(false, "Your memory refused to delete the entry (${e.why.take(120)}).")
    }
    gone()
    journalEntries.value = JournalReader.merge(journalEntries.value, queue.items())
    return JournalResult(true, if (sent == TemplateSender.Sent.QUEUED) "Deleted here; it is removed from your memory when the connection is back." else "Deleted.", sent == TemplateSender.Sent.QUEUED)
}

/** "Sort the journal in Gemini": the request waits in the tray with the rest and is copied for the Gemini app. Sorting the journal is the Gemini skill's job alone. */
internal fun Memory.sortJournalInGeminiImpl(open: Boolean = true): String {
    val added = queueOnce(JOURNAL_SORT_REQUEST, "deep: sorting the journal") // 38/4.1
    return if (open) copyWaiting(interactive = true) else if (added) "Queued." else ALREADY_QUEUED // 36/1.3
}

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
