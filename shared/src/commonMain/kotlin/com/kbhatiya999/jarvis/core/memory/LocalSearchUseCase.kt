package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.VOICE_CONTEXT_MAX
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Doc
import com.kbhatiya999.jarvis.core.memory.local.Hit
import com.kbhatiya999.jarvis.core.memory.local.LocalSearch
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText
import com.kbhatiya999.jarvis.core.memory.local.WordIndex
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.domain.HardRules
import com.kbhatiya999.jarvis.domain.RemarkLog
import dev.freellm.ModelRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.TimeSource

/**
 * 131/1.1 On-device word search index and read-only prompt context helpers (`knownFor`, `voiceContext`, `profileFromWorkingSet`, `recentUserWords`, `refreshIfStale`).
 * Extracted from `QueueOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class LocalSearchUseCase(
    private val settings: MemorySettings,
    private val catalogue: Watchable<Catalogue.Saved>,
    private val chats: Chats,
    private val queue: WriteQueue,
    private val changes: PhoneChangeLog,
    private val connectionKey: () -> String,
    private val projectedCatalogue: () -> List<CatalogueEntry>,
    private val currentWorkingSet: () -> WorkingSet?,
    private val refreshWorkingSet: suspend () -> WorkingSet?,
    private val nowBrief: (privateAllowed: Boolean) -> String?,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val remarkLog: RemarkLog? = null,
) {
    private var index: WordIndex? = null
    private var indexKey: List<Any?> = emptyList()

    /** What a search reads, taken on the caller's thread: the cached index if still good, else the documents to build one from. */
    private class SearchSource(val key: List<Any?>, val cached: WordIndex?, val docs: List<Doc>)

    /** How long the last searches took, in this run of the app. */
    private object SearchTimes {
        private var recent: List<Long> = emptyList()

        fun add(ms: Long) { recent = (recent + ms).takeLast(20) }

        fun slow(): Boolean = recent.size >= 5 && recent.sorted()[recent.size / 2] > 150
    }

    private fun searchSource(): SearchSource {
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }
        val ws = currentWorkingSet()
        // T28: include unsettled phone changes in both the cache key and the indexed catalogue.
        val shownChanges = changes.shown()
        val key = listOf(cat?.readAt, ws?.readAt, chats.revision, queue.pending.value, shownChanges, remarkLog?.revision)
        index?.takeIf { key == indexKey }?.let { return SearchSource(key, it, emptyList()) }
        return SearchSource(
            key,
            null,
            LocalSearch.docs(
                projectedCatalogue(),
                ws,
                chats.allLines(),
                queue.items(),
                chatId = { chats.hitId(it) },
                remarks = remarkLog?.all().orEmpty(),
            ),
        )
    }

    /**
     * The phone's word search over memory's titles, the working set, the chats and raw words still waiting to be sent. Forgives typos and half
     * words. Private items are left out unless [privateAllowed]. The index is rebuilt only when one of its sources changed. The search mode
     * ([MemorySettings.searchMode]) is read at query time, so it is no part of the index's key.
     */
    fun searchHere(words: String, privateAllowed: Boolean = true, limit: Int = 8): List<Hit> {
        val started = TimeSource.Monotonic.markNow()
        val source = searchSource()
        val idx = source.cached ?: WordIndex(source.docs).also { index = it; indexKey = source.key }
        return idx.search(words, limit, now(), settings.searchMode) { privateAllowed || it.visibility == "normal" }
            .also { SearchTimes.add(started.elapsedNow().inWholeMilliseconds) }
    }

    /**
     * 83/1.1 The same search for a screen that searches while the person types: the sources are read on the caller's thread, the index is built and
     * searched off it. A build is finished and kept even when the next letter cancels this search.
     */
    suspend fun searchHereAsync(words: String, privateAllowed: Boolean = true, limit: Int = 8): List<Hit> {
        val started = TimeSource.Monotonic.markNow()
        val source = searchSource()
        val mode = settings.searchMode
        val at = now()
        val idx = source.cached ?: withContext(NonCancellable) {
            withContext(Dispatchers.Default) { WordIndex(source.docs) }.also { index = it; indexKey = source.key }
        }
        val hits = withContext(Dispatchers.Default) { idx.search(words, limit, at, mode) { privateAllowed || it.visibility == "normal" } }
        SearchTimes.add(started.elapsedNow().inWholeMilliseconds)
        return hits
    }

    /**
     * T58: On-device single-fact recall over indexed talk-log remarks.
     * Vault remarks are excluded unless [includeVault]; private remarks are excluded unless [privateAllowed]
     * (so third-party providers never see them). Forgotten lines are never in the index.
     */
    fun recallRemark(query: String, privateAllowed: Boolean = true, includeVault: Boolean = false): Hit? {
        val source = searchSource()
        val idx = source.cached ?: WordIndex(source.docs).also { index = it; indexKey = source.key }
        val hits = idx.search(query, limit = 25, now = now(), mode = settings.searchMode) { d ->
            d.kind == LocalSearch.KIND_REMARK &&
                (includeVault || d.visibility != HardRules.VISIBILITY_VAULT) &&
                (privateAllowed || d.visibility == HardRules.VISIBILITY_NORMAL)
        }
        return LocalSearch.pickRemark(hits)
    }

    /** 83/1.1 True when searches on this phone usually (the median of the last 20) take more than 150 ms. */
    fun searchIsSlow(): Boolean = SearchTimes.slow()

    /** [searchHere] as plain lines, as the model and the chat's search box read it. */
    fun searchText(words: String, privateAllowed: Boolean = true): String =
        LocalSearch.format(searchHere(words, privateAllowed), clock()::describe)

    /** Reads the working set when the copy is older than [maxAgeMs] (or missing). */
    suspend fun refreshIfStale(maxAgeMs: Long = 30 * 60_000L) {
        val ws = currentWorkingSet()
        if (ws == null || now() - ws.readAt > maxAgeMs) refreshWorkingSet()
    }

    /** The working set as the model reads it, for a run on [model] (private items withheld from a third party unless allowed). */
    fun knownFor(model: ModelRef): String = currentWorkingSet()?.let {
        val priv = !model.provider.thirdParty || settings.allowPrivate(model.provider)
        WorkingSetReader.render(it, clock()::describe, priv) +
            (PhoneChangeText.line(changes.all(), clock()::describe, priv)?.let { l -> "\n$l" }.orEmpty())
    }.orEmpty()

    /** 85/2.1 For the voice model's instructions: the Now brief, or null when memory is off or nothing has been read yet. */
    fun voiceContext(): String? = nowBrief(true)?.take(VOICE_CONTEXT_MAX)

    /** The profile and the `ready` guard from a recent working set, so a run does not read them again; null makes the run read them. */
    fun profileFromWorkingSet(): Map<String, String>? = currentWorkingSet()
        ?.takeIf { it.profile.isNotEmpty() && now() - it.readAt < 6 * 3_600_000L }
        ?.let { it.profile + ("ready" to if (it.ready) "1" else "0") }

    /** What the person last said in the voice conversation (its transcript in the chat), if it was within the last few minutes. */
    fun recentUserWords(): String? = (chats.runThread ?: chats.voiceThread() ?: chats.peekTyped())?.let { chats.linesOf(it) }?.lastOrNull { it.role == Message.USER }
        ?.takeIf { now() - it.time < 3 * 60_000L && it.text.isNotBlank() }?.text
}

/** Public top-level extension forwarders kept to match `QueueOps.kt`'s exact public API. */
suspend fun Memory.searchHereAsync(words: String, privateAllowed: Boolean = true, limit: Int = 8): List<Hit> =
    localSearchUseCase.searchHereAsync(words, privateAllowed, limit)

fun Memory.searchIsSlow(): Boolean = localSearchUseCase.searchIsSlow()
