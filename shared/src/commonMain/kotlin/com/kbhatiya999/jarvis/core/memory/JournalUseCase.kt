package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.ALREADY_QUEUED
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.JOURNAL_DUPLICATE_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.JOURNAL_MAX_CHARS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.JOURNAL_SORT_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.JOURNAL_STALE_MS
import com.kbhatiya999.jarvis.core.memory.Memory.JournalResult
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.GraphJournalRepository
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.JournalReader
import com.kbhatiya999.jarvis.core.memory.local.JournalStore
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.core.memory.local.toJournalEntry
import com.kbhatiya999.jarvis.domain.JournalRepositoryPort
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 126/1.1 Journal read, write, delete and Gemini-sort operations extracted from [Memory] (`JournalOps.kt`).
 * Takes explicit ports and callbacks rather than the whole [Memory] object.
 * Behaviour matches the original extension functions, including threading and mutable state.
 */
internal class JournalUseCase(
    private val graph: GraphStore,
    private val queue: WriteQueue,
    private val journalStore: JournalStore,
    private val journalEntries: Watchable<List<JournalEntry>>,
    private val isGraphReady: () -> Boolean,
    private val isWall: () -> Boolean,
    private val now: () -> Long,
    private val connectionKey: () -> String,
    private val timeZone: () -> String,
    private val scope: () -> CoroutineScope,
    private val readAt: () -> Long,
    private val setReadAt: (Long) -> Unit,
    private val lastJournal: () -> Triple<String, Long, String>?,
    private val setLastJournal: (Triple<String, Long, String>?) -> Unit,
    private val pendingJournalFromLog: () -> List<JournalEntry>,
    private val recordCapture: (Talk, ChangeKind, String, ChangeTarget, String) -> Unit,
    private val captureTalk: (Talk) -> Boolean,
    private val onJournalWritten: (visibility: String, atMs: Long) -> Unit,
    private val onGraphUnreachable: (atMs: Long) -> Unit,
    private val queueOnce: (text: String, why: String) -> Boolean,
    private val copyWaiting: (interactive: Boolean) -> String,
) {
    /** 16/3.3: a journal entry behind the wall: one Capture whose transcript is the entry (with its mood and visibility), for Gemini to file. */
    fun toInbox(words: String, mood: List<String>, visibility: String, source: String): JournalResult {
        val at = now()
        val vis = PrivacyPolicy.captureVisibility(visibility)
        val talk = Talk(at).apply {
            where = "journal ($source)"
            this.visibility = vis
            val moods = mood.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            endTurn(at, "Journal entry" + (if (moods.isEmpty()) "" else " (mood: ${moods.joinToString(", ")})") + " [$vis]: " + words.trim(), "")
        }
        recordCapture(talk, ChangeKind.JOURNAL, "journal", ChangeTarget(null, "journal", words.trim().take(60), vis), words.trim())
        journalEntries.value = pendingJournalFromLog() + journalEntries.value.filterNot { e -> e.pending && e.id.startsWith("capture:") }
        captureTalk(talk)
        setLastJournal(Triple(words.trim().lowercase(), at, "capture:${talk.captureId}"))
        return JournalResult(true, "Kept in your inbox: Gemini files it in your journal.", queued = true)
    }

    /** Why a journal entry cannot be written now (the memory is not connected), or null. Checked at once, before anything asynchronous, so a caller can answer without waiting. */
    fun blocker(): String? =
        if (!isGraphReady()) "Your memory is not connected yet, so nothing was written to the journal." else null

    /**
     * Writes one journal entry, no model: the person's own words with the phone's clock, through the skill's own `shape.journal` ([Templates]). Secret-shaped words are not kept (as in
     * [com.kbhatiya999.jarvis.core.memory.local.SaidWords]). The same words twice within two minutes are one entry (a voice model may call the tool twice). An unreachable memory keeps the
     * entry in the outbox, and the screen shows it as waiting. [visibility] is `private`, or `vault` (typed in the Journal screen only). Sorting is Gemini's, never the phone's.
     */
    suspend fun write(text: String, mood: List<String> = emptyList(), visibility: String = "private", source: String = "app"): JournalResult {
        val words = text.trim()
        if (words.isEmpty()) return JournalResult(false, "There was nothing to write in the journal.")
        blocker()?.let { return JournalResult(false, it) }
        // 127/1.2: both checks come before the wall's branch, so they hold on either path.
        if (visibility == "vault" && source != "app") return JournalResult(false, "A vault entry can only be written from the Journal screen.")
        val key = words.lowercase()
        lastJournal()?.let { (k, at, id) -> if (k == key && now() - at < JOURNAL_DUPLICATE_MS) return JournalResult(true, "That is already in your journal.", id = id) }
        // 16/3.3: behind the wall a journal entry goes into the inbox as a Capture, and Gemini files it in the journal.
        if (isWall()) return toInbox(words, mood, visibility, source)
        val secret = MemoryConvert.secretShaped(words)
        val kept = if (secret) MemoryConvert.REDACTED else words.take(JOURNAL_MAX_CHARS)
        val vis = when (visibility) { "vault" -> "vault"; "normal" -> "normal"; else -> "private" } // 10/6.2: the person chooses private or normal; vault only from the Journal screen
        val moods = mood.map { it.trim().lowercase().take(24) }.filter { it.isNotEmpty() }.distinct().take(5)
        val from = if (source in setOf("app", "voice", "chat")) source else "app"
        val at = now()
        val bound = Templates.bind(
            SkillParts.SHAPE_JOURNAL, timeZone(), "phone",
            mapOf("text" to kept, "mood" to moods, "source" to from, "visibility" to vis), atMs = at,
        )
        val sent = try {
            TemplateSender(graph, queue, now).send(bound, JournalReader.KIND)
        } catch (e: TemplateSender.Refused) {
            return JournalResult(false, "Your memory refused the journal entry (${e.why.take(120)}), so it was not saved.")
        }
        if (sent == TemplateSender.Sent.NOTHING_MATCHED) return JournalResult(false, "Your memory did not confirm the journal entry, so it was not saved.")
        val queued = sent == TemplateSender.Sent.QUEUED
        val id = bound.ids.single()
        val savedAt = now()
        setLastJournal(Triple(key, savedAt, id))
        val entry = JournalEntry(id, kept, savedAt, moods, vis, pending = queued)
        journalEntries.value = listOf(entry) + journalEntries.value.filterNot { it.id == id }
        if (!queued) journalStore.save(journalEntries.value, readAt().takeIf { it > 0 } ?: savedAt, connectionKey())
        // Today shows the count and the last entry's time at once; the next read of memory confirms them.
        onJournalWritten(vis, savedAt)
        val said = when {
            secret -> "That looked like a secret, so I only wrote that something was withheld."
            vis == "vault" -> "Written to your journal, in the vault."
            vis == "normal" -> "Written to your journal, as normal."
            else -> "Written to your journal, as private."
        }
        return JournalResult(true, if (queued) "$said It is saved on the phone and reaches your memory when the connection is back." else said, queued, id)
    }

    /** Reads the journal again (one read, no model). Keeps what the screen shows when the read fails. True when it was read. */
    suspend fun refresh(
        journalRepo: JournalRepositoryPort = GraphJournalRepository(graph),
    ): Boolean {
        if (!isGraphReady()) return false
        return try {
            val entries = journalRepo.readRecent().map { it.toJournalEntry() }
            val at = now()
            setReadAt(at)
            journalStore.save(entries, at, connectionKey())
            journalEntries.value = pendingJournalFromLog() + JournalReader.merge(entries, queue.items())
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: GraphException) {
            if (e.unreachable) onGraphUnreachable(now())
            false
        }
    }

    /** The Journal screen opened: read again when what it shows is more than five minutes old (or was never read). */
    fun opened() {
        if (now() - readAt() > JOURNAL_STALE_MS) scope().launch { refresh() }
    }

    /**
     * Deletes an entry (the owner asked, and confirmed in the screen). An entry still waiting in the outbox never reached the graph: it is only taken out of the outbox. Otherwise the
     * entry and its mood readings go (what Gemini made from it stays, its link goes); an unreachable memory keeps the deletion waiting and the screen hides the entry meanwhile.
     */
    suspend fun delete(id: String): JournalResult {
        val gone = {
            journalEntries.value = journalEntries.value.filterNot { it.id == id }
            journalStore.save(journalEntries.value, readAt(), connectionKey())
        }
        if (queue.items().any { it.id == id && it.kind == JournalReader.KIND }) {
            queue.remove(id)
            gone()
            return JournalResult(true, "Deleted. It had not reached your memory yet.")
        }
        if (!isGraphReady()) return JournalResult(false, "Your memory is not connected, so the entry was not deleted.")
        if (isWall()) return JournalResult(false, "Only Gemini changes your memory now (the inbox wall): ask Gemini to delete this entry.") // 16/3.3
        val bound = Templates.bind(SkillParts.SHAPE_DELETE_JOURNAL, timeZone(), "phone", mapOf("id" to id))
        val sent = try {
            TemplateSender(graph, queue, now).send(bound, JournalReader.DELETE_KIND)
        } catch (e: TemplateSender.Refused) {
            return JournalResult(false, "Your memory refused to delete the entry (${e.why.take(120)}).")
        }
        gone()
        journalEntries.value = JournalReader.merge(journalEntries.value, queue.items())
        return JournalResult(true, if (sent == TemplateSender.Sent.QUEUED) "Deleted here; it is removed from your memory when the connection is back." else "Deleted.", sent == TemplateSender.Sent.QUEUED)
    }

    /** "Sort the journal in Gemini": the request waits in the tray with the rest and is copied for the Gemini app. Sorting the journal is the Gemini skill's job alone. */
    fun sortInGemini(open: Boolean = true): String {
        val added = queueOnce(JOURNAL_SORT_REQUEST, "deep: sorting the journal") // 38/4.1
        return if (open) copyWaiting(true) else if (added) "Queued." else ALREADY_QUEUED // 36/1.3
    }
}
