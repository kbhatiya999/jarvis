package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.memory.Talks
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

/**
 * 22/2.2: the chats, one thread each. An index (`chats.json`: one [ChatThread] per entry) and one file per thread (`chat-<id>.json`: the thread and its lines), through the platform's
 * flat files. A write touches only the thread that changed (its file, then the index; a thread new to the index is listed first so a crash cannot lose it, and an entry that lost its details is
 * rebuilt from its file on load). Lines are read from a thread's file only when something asks for them ([messagesOf]); the phone's search is the one reader of all of them ([allLines]). Main thread only.
 *
 * Where a line goes: a voice talk to its own thread ([openVoice], [writerFor]); typed lines to the typed thread that is still current ([typedThread]); a friend's to theirs
 * ([contactThread]); what Jarvis does in the background to ACTIVITY, unless a request is running and then to its thread ([note], [runThread]).
 */
class Chats internal constructor(private val platform: Platform) {
    /** The threads that have lines, the most recently active first. */
    val threads = Watchable<List<ChatThread>>(emptyList())

    /** Counts every change to any thread, so a cache built from the chats (the phone's search index) knows when it is stale. */
    var revision = 0L
        private set

    private val byId = LinkedHashMap<String, ChatThread>()
    private val fresh = HashMap<String, ChatThread>() // opened, no line yet: not on disk until one comes
    private val cache = HashMap<String, ArrayList<Message>>()
    private val views = HashMap<String, Watchable<List<Message>>>()
    private val openTalks = HashMap<String, Talk>()
    private val dirty = HashSet<String>()
    private var nextId = 1L
    private var lastPrune = 0L
    private var voiceId: String? = null
    private var lastClosedVoiceId: String? = null
    private var typedId: String? = null
    private var pinnedId: String? = null

    /** The thread a request that is running belongs to: what Jarvis notes while it runs (a route caption, a decision) goes there; with none, to ACTIVITY. */
    var runThread: String? = null

    /** The thread the screen shows: a reply that arrives in it is not unread. */
    var openThread: String? = null

    init {
        val now = platform.nowMillis()
        if (platform.readFile(ThreadIds.INDEX_FILE) == null && platform.readFile(LEGACY_FILE) != null) migrate() else loadIndex()
        prune(now)
        publishThreads()
    }

    private fun now() = platform.nowMillis()
    internal fun platformNow() = platform.nowMillis()

    // ---- reading

    fun thread(id: String): ChatThread? = byId[id] ?: fresh[id]

    /** Whether the thread is kept (has a line); a thread just opened or started with New chat is not, until one comes. */
    fun isKept(id: String): Boolean = id in byId

    /**
     * 22/4.5: every line of every thread, oldest first, for the phone's search (the only reader of all of them). The files are read the first time and kept. A line's [Message.chat] says its thread.
     */
    fun allLines(): List<Message> {
        for (t in byId.values.toList()) lines(t.id)
        return cache.values.flatten().filter { it.text.isNotBlank() }.sortedWith(compareBy<Message>({ it.time }, { it.id }))
    }

    /** The id of a chat line in a search hit (`Doc.id`): the thread and the time, `chat:<thread>:<time>`. */
    fun hitId(m: Message) = "chat:${m.chat}:${m.time}"

    /** The thread a search hit's id names, or null when it is not a chat line's. */
    fun threadOfHit(id: String?): String? = id?.takeIf { it.startsWith("chat:") }?.removePrefix("chat:")?.substringBeforeLast(':')?.takeIf { it.isNotEmpty() }

    /**
     * 22/4.1: the lines of one thread a request is given as history: the last [limit] lines of the user and Jarvis, newest kept, and no more than [maxChars] characters in all (a line that does not
     * fit is cut from its start when it is the newest, else dropped with the older ones). Oldest first. Empty for an unknown thread.
     */
    fun history(threadId: String?, limit: Int, maxChars: Int): List<Message> {
        if (threadId == null || thread(threadId) == null) return emptyList()
        val out = ArrayDeque<Message>()
        var size = 0
        for (m in lines(threadId).asReversed()) {
            if (out.size >= limit) break
            if (m.text.isBlank() || (m.role != Message.USER && m.role != Message.JARVIS)) continue
            val room = maxChars - size
            if (m.text.length > room) { if (out.isEmpty() && room > 0) out.addFirst(m.copy(text = m.text.takeLast(room))); break }
            out.addFirst(m)
            size += m.text.length
        }
        return out.toList()
    }

    /** The newest line the user said in [threadId] with this text, marked as had by memory (its words were captured or queued). */
    fun markSaidDigested(threadId: String?, text: String) {
        if (threadId == null || thread(threadId) == null) return
        val m = lines(threadId).lastOrNull { it.fromUser && it.text.trim() == text.trim() } ?: return
        markDigested(threadId, setOf(m.uid))
    }

    /** The voice and typed threads with something memory has not had yet, each with those lines (oldest thread first): what a digest reads. */
    fun undigestedThreads(): List<Pair<ChatThread, List<Message>>> =
        byId.values.filter { it.kind == ThreadKind.VOICE || it.kind == ThreadKind.TYPED }.sortedBy { it.startedAt }.map { it to undigested(it.id) }.filter { it.second.isNotEmpty() }

    /** Decisions and notices after [at] that start with [prefix], from the threads active since then (not every thread is read). */
    fun noticesSince(at: Long, prefix: String): List<Message> =
        byId.values.filter { it.lastAt > at }.flatMap { lines(it.id) }.filter { it.role == Message.DECISION && it.time > at && it.text.startsWith(prefix) }.sortedBy { it.time }

    /** The last line of a thread the user and Jarvis said (for a list row); null when none. */
    fun lastSaid(threadId: String): Message? = lines(threadId).lastOrNull { (it.role == Message.USER || it.role == Message.JARVIS) && it.text.isNotBlank() }

    /** The lines of a thread, oldest first, read from its file the first time and watched after: only a screen showing it needs to look. */
    fun messagesOf(id: String): Watchable<List<Message>> = views.getOrPut(id) { Watchable(lines(id).toList()) }

    /** The lines of a thread as they are now (read from its file if need be). */
    fun linesOf(id: String): List<Message> = lines(id).toList()

    /** The threads of one kind, most recent first. */
    fun ofKind(kind: ThreadKind): List<ChatThread> = threads.value.filter { it.kind == kind }

    /** The id of the voice thread that is open (a talk is going), or null. */
    fun voiceThread(): String? = voiceId

    private fun lines(id: String): ArrayList<Message> = cache.getOrPut(id) {
        val t = thread(id)
        val loaded = ArrayList<Message>()
        val text = platform.readFile(ThreadIds.file(id))
        if (t != null && text != null) {
            try {
                (parseJson(text) as? JsonObject)?.arr("lines")?.forEach { e ->
                    val o = e as JsonObject
                    loaded += Message(o.str("role"), o.str("text"), o.long("time"), nextId++, o.str("uid").ifEmpty { ChatsMigration.newUid() }, legacyCategory(t), o.bool("digested"), id)
                }
            } catch (e: Exception) {
                JarvisLog.w("Chats", "thread $id could not be read: ${e.message}")
            }
        }
        loaded
    }

    private fun legacyCategory(t: ChatThread): String = when (t.kind) {
        ThreadKind.CONTACT -> t.id
        ThreadKind.GEMINI -> t.contact?.let { Message.contactThread(it) } ?: Message.JARVIS_THREAD
        else -> Message.JARVIS_THREAD
    }

    // ---- opening threads

    /** The thread of a voice talk, opened with the talk (its id is the talk's). Not on disk until the first line. [origin] null: read from [Talk.where] when the first line comes. */
    fun openVoice(talk: Talk, origin: String? = null): String {
        val id = talk.id
        if (thread(id) == null) fresh[id] = ChatThread(id, ThreadKind.VOICE, "", talk.startedAt, talk.startedAt, origin.orEmpty(), talkId = talk.id)
        openTalks[id] = talk
        voiceId = id
        pinnedId = null
        return id
    }

    /** The talk is over: typed lines no longer go to its thread, though [peekTyped] keeps it visible for [Talks.GAP_MS] when it has lines. */
    fun voiceClosed(talk: Talk) {
        openTalks.remove(talk.id)
        if (voiceId == talk.id) {
            if (talk.id in byId && pinnedId == null) lastClosedVoiceId = talk.id
            voiceId = null
        }
    }

    /** A writer for the lines of a voice talk, in [threadId] when given (so a typed request's reply stays with the typed line) or the talk's own thread. */
    fun writerFor(talk: Talk, threadId: String? = null): Writer {
        if (threadId != null) {
            if (thread(threadId) == null) newThread(threadId, talk.startedAt)
            openTalks[talk.id] = talk
            return Writer(threadId)
        }
        if (thread(talk.id) == null) openVoice(talk) else if (openTalks[talk.id] == null) openTalks[talk.id] = talk
        return Writer(talk.id)
    }

    /**
     * The typed thread that is current, without making one: one the owner started with New chat ([typedThread] with `newChat`); else the voice talk that is open; else the
     * typed thread last used no more than [Talks.GAP_MS] ago; else the voice thread that just closed within [Talks.GAP_MS] so its lines stay visible. Null when there is none.
     */
    fun peekTyped(now: Long = now(), includeClosedVoice: Boolean = true): String? {
        fun recent(id: String?) = id?.takeIf { thread(it)?.let { t -> now - t.lastAt <= Talks.GAP_MS } == true }
        recent(pinnedId)?.let { return it }
        voiceId?.let { return it }
        recent(typedId)?.let { return it }
        val latestTyped = byId.values.filter { it.kind == ThreadKind.TYPED }.maxByOrNull { it.lastAt }?.takeIf { now - it.lastAt <= Talks.GAP_MS }
        if (!includeClosedVoice) return latestTyped?.id
        val closedVoice = recent(lastClosedVoiceId)?.let { byId[it] }
        return when {
            latestTyped != null && closedVoice != null -> if (closedVoice.lastAt > latestTyped.lastAt) closedVoice.id else latestTyped.id
            latestTyped != null -> latestTyped.id
            else -> closedVoice?.id
        }
    }

    /** The thread a typed line goes to: [peekTyped] (excluding a closed voice thread), or a new typed thread. [newChat] always starts a new one (and typed lines go to it, even while a voice talk goes on). */
    fun typedThread(now: Long = now(), newChat: Boolean = false): String {
        if (!newChat) peekTyped(now, includeClosedVoice = false)?.let { return it }
        val id = ThreadIds.typed(now)
        fresh[id] = ChatThread(id, ThreadKind.TYPED, "", now, now, "typed")
        typedId = id
        if (newChat) {
            pinnedId = id
            lastClosedVoiceId = null
        } else {
            pinnedId = null
        }
        return id
    }

    /** The thread with one friend (their name as in Contacts). */
    fun contactThread(name: String): String {
        val id = ThreadIds.contact(name)
        if (thread(id) == null) fresh[id] = ChatThread(id, ThreadKind.CONTACT, name.trim(), now(), now(), "relay", contact = name.trim())
        return id
    }

    /** The one thread of what the Gemini app reports back through the bridge ([contactName] is the bridge's name in Contacts). */
    fun geminiThread(contactName: String? = null): String {
        if (thread(ThreadIds.GEMINI) == null) fresh[ThreadIds.GEMINI] = ChatThread(ThreadIds.GEMINI, ThreadKind.GEMINI, "Gemini", now(), now(), "bridge", contact = contactName?.trim())
        return ThreadIds.GEMINI
    }

    /** What the lines go to when nothing says otherwise: the thread a request is running for, the open voice talk, the current typed thread. */
    fun current(): String = runThread ?: typedThread()

    // ---- writing

    /** Adds a line to a thread (created if it is new) and keeps it. A blank line is held in memory only, for a streaming turn, until its text is there. Returns the line's id. */
    fun add(threadId: String, role: String, text: String, time: Long = now()): Long {
        var t = thread(threadId) ?: newThread(threadId, time)
        val list = lines(threadId)
        val m = Message(role, text, time, nextId++, ChatsMigration.newUid(), legacyCategory(t), false, threadId)
        list += m
        val unread = t.unread || (threadId != openThread && when (t.kind) {
            ThreadKind.ACTIVITY -> isNotice(role, text)
            else -> role == Message.RECEIVED || role == Message.JARVIS
        })
        t = t.copy(lastAt = maxOf(t.lastAt, time), title = if (t.title.isBlank() && role == Message.USER && text.isNotBlank()) titleOf(text) else t.title, unread = unread)
        setMeta(t)
        if (text.isNotBlank()) persist(threadId) else dirty += threadId
        publish(threadId)
        maybePrune()
        return m.id
    }

    /** Something Jarvis did or noticed, not said by anyone in a chat: to the thread of the request that is running, else to ACTIVITY. */
    fun note(role: String, text: String): Long = add(runThread ?: ThreadIds.ACTIVITY, role, text)

    private fun newThread(id: String, time: Long): ChatThread {
        val kind = when {
            id == ThreadIds.ACTIVITY -> ThreadKind.ACTIVITY
            id == ThreadIds.GEMINI -> ThreadKind.GEMINI
            ThreadIds.isContact(id) -> ThreadKind.CONTACT
            else -> ThreadKind.TYPED
        }
        val name = id.removePrefix(ThreadIds.CONTACT_PREFIX)
        val t = ChatThread(id, kind, when (kind) { ThreadKind.ACTIVITY -> "Activity"; ThreadKind.GEMINI -> "Gemini"; ThreadKind.CONTACT -> name; else -> "" }, time, time, "", contact = if (kind == ThreadKind.CONTACT) name else null)
        fresh[id] = t
        return t
    }

    internal fun append(threadId: String, lineId: Long, delta: String) {
        val list = lines(threadId)
        val i = list.indexOfFirst { it.id == lineId }
        if (i < 0) return
        list[i] = list[i].copy(text = list[i].text + delta)
        dirty += threadId
        publish(threadId)
    }

    /** Keeps what a streaming turn has so far (a turn's end): drops blank lines, saves the thread. */
    internal fun settle(threadId: String) {
        val list = cache[threadId] ?: return
        if (list.any { it.text.isBlank() }) list.removeAll { it.text.isBlank() }
        val t = thread(threadId) ?: return
        val last = list.lastOrNull()?.time ?: t.lastAt
        if (list.isNotEmpty()) {
            val first = list.firstOrNull { it.fromUser }
            setMeta(t.copy(lastAt = maxOf(t.lastAt, last), title = if (t.title.isBlank() && first != null) titleOf(first.text) else t.title))
            persist(threadId)
        }
        dirty -= threadId
        publish(threadId)
    }

    /** Saves every thread with lines not saved yet. */
    fun flush() {
        for (id in dirty.toList()) { dirty -= id; if (cache[id]?.any { it.text.isNotBlank() } == true) persist(id) }
    }

    /** Takes a line out (a typed line that turned out to belong to the voice talk it started). A thread left with no lines goes. */
    fun remove(threadId: String, lineId: Long) {
        val list = lines(threadId)
        list.removeAll { it.id == lineId }
        if (list.none { it.text.isNotBlank() }) { deleteThread(threadId); return }
        persist(threadId)
        publish(threadId)
    }

    /** Memory has had what these lines (by uid) say: marks them in their thread. */
    fun markDigested(threadId: String, uids: Set<String>) {
        if (uids.isEmpty()) return
        val list = lines(threadId)
        var changed = false
        for (i in list.indices) if (list[i].uid in uids && !list[i].digested) { list[i] = list[i].copy(digested = true); changed = true }
        if (!changed) return
        val t = thread(threadId) ?: return
        setMeta(t.copy(digestedUntil = maxOf(t.digestedUntil, list.filter { it.digested }.maxOfOrNull { it.time } ?: 0)))
        persist(threadId)
        publish(threadId)
    }

    /** What the user and Jarvis said in a thread that memory has not had yet, from the first line of the user's it has not had (oldest first). */
    fun undigested(threadId: String): List<Message> {
        val talk = lines(threadId).filter { (it.role == Message.USER || it.role == Message.JARVIS) && it.text.isNotBlank() }
        val first = talk.indexOfFirst { it.fromUser && !it.digested }
        return if (first < 0) emptyList() else talk.drop(first)
    }

    /** The Talk record of this thread was written for everything up to [until]. */
    fun recordedThrough(threadId: String, until: Long) {
        val t = thread(threadId) ?: return
        if (until <= t.recordedUntil) return
        setMeta(t.copy(recordedUntil = until))
        if (threadId !in fresh) persist(threadId)
    }

    /** The Capture of this thread's talk was written (or queued): its words are in the inbox. */
    fun captured(threadId: String, captureId: String) {
        val t = thread(threadId) ?: return
        setMeta(t.copy(captureId = captureId))
        if (threadId !in fresh) persist(threadId)
    }

    fun markRead(threadId: String) {
        val t = byId[threadId] ?: return
        if (!t.unread) return
        byId[threadId] = t.copy(unread = false)
        writeIndex()
        publishThreads()
    }

    fun deleteThread(id: String) {
        platform.deleteFile(ThreadIds.file(id))
        byId.remove(id); fresh.remove(id); cache.remove(id); dirty.remove(id)
        views.remove(id)?.value = emptyList()
        if (voiceId == id) voiceId = null
        if (lastClosedVoiceId == id) lastClosedVoiceId = null
        if (typedId == id) typedId = null
        if (pinnedId == id) pinnedId = null
        writeIndex()
        revision++
        publishThreads()
    }

    /** Deletes every thread but the friends' and the Gemini app's. */
    fun clearAll() {
        for (t in (byId.values + fresh.values).toList()) if (t.kind != ThreadKind.CONTACT && t.kind != ThreadKind.GEMINI) deleteThread(t.id)
    }

    // ---- storage

    private fun setMeta(t: ChatThread) { if (t.id in fresh) fresh[t.id] = t else byId[t.id] = t }

    private fun persist(id: String) {
        var t = thread(id) ?: return
        if (id in fresh) {
            // 22/3.1: the origin of a voice talk is what its talk says once its first line comes.
            if (t.kind == ThreadKind.VOICE && t.origin.isBlank()) t = t.copy(origin = openTalks[id]?.where ?: "phone")
            fresh.remove(id)
            byId[id] = t
            writeIndex() // listed first, so a crash after the file cannot lose it
        }
        val list = (cache[id] ?: ArrayList()).filter { it.text.isNotBlank() }
        platform.writeFile(ThreadIds.file(id), JsonObject(mapOf("thread" to metaJson(t), "lines" to JsonArray(list.map { lineJson(it) }))).toString())
        writeIndex()
        publishThreads()
    }

    private fun writeIndex() {
        platform.writeFile(ThreadIds.INDEX_FILE, JsonObject(mapOf("v" to JsonPrimitive(1), "threads" to JsonArray(byId.values.map { metaJson(it) }))).toString())
    }

    private fun metaJson(t: ChatThread) = JsonObject(buildMap {
        put("id", JsonPrimitive(t.id)); put("kind", JsonPrimitive(t.kind.name)); put("title", JsonPrimitive(t.title))
        put("startedAt", JsonPrimitive(t.startedAt)); put("lastAt", JsonPrimitive(t.lastAt)); put("origin", JsonPrimitive(t.origin))
        t.talkId?.let { put("talkId", JsonPrimitive(it)) }; t.captureId?.let { put("captureId", JsonPrimitive(it)) }; t.contact?.let { put("contact", JsonPrimitive(it)) }
        put("recordedUntil", JsonPrimitive(t.recordedUntil)); put("digestedUntil", JsonPrimitive(t.digestedUntil)); put("unread", JsonPrimitive(t.unread))
    })

    private fun lineJson(m: Message) = JsonObject(mapOf(
        "role" to JsonPrimitive(m.role), "text" to JsonPrimitive(m.text), "time" to JsonPrimitive(m.time), "uid" to JsonPrimitive(m.uid), "digested" to JsonPrimitive(m.digested),
    ))

    private fun metaOf(o: JsonObject): ChatThread? {
        val id = o.str("id")
        val kind = try { ThreadKind.valueOf(o.str("kind")) } catch (e: Exception) { null }
        if (id.isEmpty() || kind == null || o.long("lastAt") == 0L) return null
        return ChatThread(
            id, kind, o.str("title"), o.long("startedAt"), o.long("lastAt"), o.str("origin"), o.str("talkId").ifEmpty { null }, o.str("captureId").ifEmpty { null },
            o.str("contact").ifEmpty { null }, o.long("recordedUntil"), o.long("digestedUntil"), o.bool("unread"),
        )
    }

    private fun loadIndex() {
        val entries = try { (parseJson(platform.readFile(ThreadIds.INDEX_FILE) ?: "") as? JsonObject)?.arr("threads")?.map { it as JsonObject } } catch (e: Exception) { null } ?: return
        var repaired = false
        for (o in entries) {
            val t = metaOf(o) ?: run {
                // An entry that lost its details is rebuilt from the thread's own file; without one it is dropped.
                val id = o.str("id")
                val head = try { platform.readFile(ThreadIds.file(id))?.let { (parseJson(it) as? JsonObject)?.obj("thread") } } catch (e: Exception) { null }
                (head?.let { metaOf(it) })?.also { repaired = true } ?: run { repaired = true; null }
            } ?: continue
            byId[t.id] = t
        }
        if (repaired) writeIndex()
    }

    private fun migrate() {
        val text = platform.readFile(LEGACY_FILE) ?: return
        val legacy = ChatsMigration.parseLegacy(text)
        if (legacy == null) { JarvisLog.w("Chats", "conversation.json could not be read; keeping it"); return }
        val until = platform.store("jarvis_memory").get("talks_written_until")?.toLongOrNull() ?: 0L
        val planned = ChatsMigration.plan(legacy, until)
        for (p in planned) {
            platform.writeFile(ThreadIds.file(p.thread.id), JsonObject(mapOf("thread" to metaJson(p.thread), "lines" to JsonArray(p.lines.map { lineJson(it) }))).toString())
            byId[p.thread.id] = p.thread
        }
        platform.writeFile(LEGACY_KEPT, text)
        writeIndex()
        platform.deleteFile(LEGACY_FILE)
        JarvisLog.i("Chats", "conversation.json moved into ${planned.size} thread(s); the old file is kept as $LEGACY_KEPT")
    }

    // ---- watching

    private fun publish(threadId: String) {
        revision++
        views[threadId]?.value = cache[threadId].orEmpty().toList()
    }

    private fun publishThreads() { threads.value = byId.values.sortedByDescending { it.lastAt } }

    // ---- retention

    private fun maybePrune() {
        val n = now()
        if (n - lastPrune >= PRUNE_EVERY_MS) prune(n)
    }

    /**
     * 22/2.4: keeps the chats small, on its own and whatever the inbox wall does. A voice or typed thread whose last line is older than [KEEP_MS] goes when everything the user said in it
     * is had by memory (digested, a Capture, or a Talk record); one with a line memory never had stays. A friend's thread and the Gemini thread keep their last [KEEP_LINES] lines; ACTIVITY keeps
     * [ACTIVITY_DAYS] days and [ACTIVITY_LINES] lines. Returns how many threads went.
     */
    fun prune(now: Long): Int {
        lastPrune = now
        var gone = 0
        for (t in byId.values.toList()) {
            when (t.kind) {
                ThreadKind.VOICE, ThreadKind.TYPED -> if (now - t.lastAt > KEEP_MS && userLinesHad(t)) { deleteThread(t.id); gone++ }
                ThreadKind.CONTACT, ThreadKind.GEMINI -> trimLines(t.id) { list -> if (list.size > KEEP_LINES) list.drop(list.size - KEEP_LINES) else list }
                ThreadKind.ACTIVITY -> trimLines(t.id) { list -> list.filter { now - it.time <= ACTIVITY_DAYS * 86_400_000L }.let { if (it.size > ACTIVITY_LINES) it.drop(it.size - ACTIVITY_LINES) else it } }
            }
        }
        return gone
    }

    private fun userLinesHad(t: ChatThread): Boolean =
        t.captureId != null || (t.recordedUntil > 0 && t.recordedUntil >= t.lastAt) || lines(t.id).none { it.fromUser && it.text.isNotBlank() && !it.digested }

    private fun trimLines(id: String, keep: (List<Message>) -> List<Message>) {
        val list = lines(id)
        val kept = keep(list)
        if (kept.size == list.size) return
        list.clear(); list.addAll(kept)
        persist(id)
        publish(id)
    }

    // ---- what the voice is told

    /**
     * 22/4.2: what a new voice talk is given of the chats, instead of the whole chat: the last [MAX_TAIL] characters of the typed thread it continues (last used within [Talks.GAP_MS]); with
     * none, the titles of the last [TITLE_THREADS] voice or typed threads from the last day (at most [MAX_TITLES] characters). Never a friend's thread, the Gemini app's or ACTIVITY. Empty when
     * there is nothing.
     */
    fun voiceContext(now: Long = now()): String {
        val typed = byId.values.filter { it.kind == ThreadKind.TYPED }.maxByOrNull { it.lastAt }
        if (typed != null && now - typed.lastAt <= Talks.GAP_MS) tail(typed.id, MAX_TAIL).takeIf { it.isNotEmpty() }?.let { return it }
        val titles = byId.values.filter { (it.kind == ThreadKind.TYPED || it.kind == ThreadKind.VOICE) && it.title.isNotBlank() && now - it.lastAt <= DAY_MS }
            .sortedByDescending { it.lastAt }.take(TITLE_THREADS).reversed().map { "- " + it.title.take(120) }
        if (titles.isEmpty()) return ""
        val out = StringBuilder("Earlier chats today, titles only:")
        for (line in titles) { if (out.length + line.length + 1 > MAX_TITLES) break; out.append('\n').append(line) }
        return out.toString()
    }

    private fun tail(id: String, maxChars: Int): String {
        val out = ArrayDeque<String>()
        var size = 0
        // 85/1.3 the person's own lines, and Jarvis's last line only while it is an open question: earlier answers are not carried forward
        val open = lines(id).lastOrNull { it.role == Message.JARVIS && it.text.isNotBlank() }?.takeIf { it.text.trim().endsWith("?") }
        for (m in lines(id).asReversed()) {
            if (m.text.isBlank() || (m.role != Message.USER && m !== open)) continue
            var line = (if (m.fromUser) "User: " else "Jarvis: ") + m.text.trim()
            if (size + line.length > maxChars) {
                if (out.isEmpty()) line = line.takeLast(maxChars) else break
            }
            out.addFirst(line)
            size += line.length + 1
        }
        return out.joinToString("\n")
    }

    /** Turns one session's streaming transcripts into lines of one thread. */
    inner class Writer(val threadId: String) {
        private var userId = -1L
        private var jarvisId = -1L

        fun addUser(text: String) {
            closeTurn()
            add(threadId, Message.USER, text)
        }

        fun userDelta(delta: String) {
            if (userId < 0) userId = add(threadId, Message.USER, "")
            append(threadId, userId, delta)
        }

        fun jarvisDelta(delta: String) {
            if (jarvisId < 0) jarvisId = add(threadId, Message.JARVIS, "")
            append(threadId, jarvisId, delta)
        }

        fun closeTurn() {
            if (userId < 0 && jarvisId < 0) return
            userId = -1
            jarvisId = -1
            settle(threadId)
        }

        /** 145/40.116 Removes the in-progress user turn (earlier deltas of a heavy turn) so it never reaches chat or digest. */
        fun dropCurrentUserTurn() {
            val id = userId
            userId = -1
            if (id >= 0) trimLines(threadId) { list -> list.filterNot { it.id == id } }
        }
    }

    companion object {
        /** The old single file: read once by the migration (22/2.3), then kept as [LEGACY_KEPT]. */
        const val LEGACY_FILE = "conversation.json"
        const val LEGACY_KEPT = "conversation.legacy.json"

        const val KEEP_MS = 30L * 86_400_000L
        const val KEEP_LINES = 500
        const val ACTIVITY_DAYS = 14
        const val ACTIVITY_LINES = 1_000
        const val PRUNE_EVERY_MS = 24L * 3_600_000L
        private const val DAY_MS = 86_400_000L

        const val MAX_TAIL = 3_000
        const val MAX_TITLES = 600
        const val TITLE_THREADS = 3

        /** Lines the owner should see without opening anything: a hand-off card, or a decision where Jarvis spoke up, could not, is waiting, or Gemini changed something. */
        fun isNotice(role: String, text: String): Boolean =
            role == Message.HANDOFF || (role == Message.DECISION && NOTICES.any { text.startsWith(it) })

        private val NOTICES = listOf("Spoke up", "Couldn't speak", "Waiting:", "Since the hand-off", "Nothing new in memory", "Gemini's free limit", "Stayed quiet:", "Could not send")

        /** A thread's title: its first user line, on one line. */
        fun titleOf(text: String): String = text.replace(Regex("\\s+"), " ").trim().take(60)
    }
}
