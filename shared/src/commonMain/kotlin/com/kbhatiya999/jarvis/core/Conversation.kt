package com.kbhatiya999.jarvis.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

/**
 * The conversation, saved to conversation.json and fed back into every session: Jarvis's own chat and one chat per friend (by [Message.thread]).
 * The chat screen and active mode both write here. Main thread only. A file from before threads is read as it was: lines to and from a friend's
 * Jarvis move to that friend's chat.
 */
class Conversation internal constructor(private val platform: Platform) {
    val messages = Watchable<List<Message>>(emptyList())
    private var nextId = 1L

    init {
        val loaded = try {
            platform.readFile(FILE)?.let { text ->
                parseJson(text)!!.jsonArray.map { e ->
                    val o = e as JsonObject
                    val role = o.str("role")
                    val body = o.str("text")
                    val thread = o.str("thread").ifEmpty { threadOf(role, body) }
                    Message(role, body, o.long("time"), nextId++, o.str("uid").ifEmpty { newUid() }, thread, o.str("digested") == "true")
                }
            }
        } catch (e: Exception) {
            null
        }
        messages.value = loaded ?: emptyList()
    }

    /** Which chat a line from before threads belongs to: one to or from a friend's Jarvis goes to that friend's. */
    private fun threadOf(role: String, text: String): String {
        if (role != Message.SENT && role != Message.RECEIVED) return Message.JARVIS_THREAD
        val name = Regex("^(?:To|From) (.+?)'s Jarvis: ").find(text)?.groupValues?.get(1) ?: return Message.JARVIS_THREAD
        return Message.contactThread(name)
    }

    private fun newUid(): String = kotlin.random.Random.Default.nextBytes(12).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    fun clear() {
        messages.value = emptyList()
        platform.deleteFile(FILE)
    }

    fun addSent(name: String, text: String) = add(Message.SENT, "To $name's Jarvis: $text", Message.contactThread(name))
    fun addReceived(name: String, text: String, sender: String = "$name's Jarvis") = add(Message.RECEIVED, "From $sender: $text", Message.contactThread(name))

    /** The lines of one chat, oldest first. */
    fun inThread(thread: String): List<Message> = messages.value.filter { it.thread == thread }

    /** The friends' chats there are lines for, the most recent first. */
    fun friendThreads(): List<String> = messages.value.filter { !it.inJarvisThread }.groupBy { it.thread }
        .entries.sortedByDescending { e -> e.value.maxOf { it.time } }.map { it.key }

    /** Memory has had what these lines say (they went through a request, or a digest): they may be trimmed later. */
    fun markDigested(uids: Set<String>) {
        if (uids.isEmpty()) return
        messages.value = messages.value.map { if (it.uid in uids) it.copy(digested = true) else it }
        save()
    }

    /** The newest line the user said in Jarvis's chat with this text, marked as had by memory (its words were captured). */
    fun markSaidDigested(text: String) {
        val m = messages.value.lastOrNull { it.fromUser && it.inJarvisThread && it.text.trim() == text.trim() } ?: return
        markDigested(setOf(m.uid))
    }

    /** What the user and Jarvis said in Jarvis's chat that memory has not had yet (oldest first), from the first such line by the user. */
    fun undigested(): List<Message> {
        val talk = messages.value.filter { it.inJarvisThread && (it.role == Message.USER || it.role == Message.JARVIS) && it.text.isNotBlank() }
        val first = talk.indexOfFirst { it.fromUser && !it.digested }
        return if (first < 0) emptyList() else talk.drop(first)
    }

    /**
     * Keeps the file small: lines older than [olderThan] go, but a line the user said that memory has not had yet is never dropped. Then, if still
     * over [maxChars], the oldest of what memory has had goes first.
     */
    fun trim(olderThan: Long, maxChars: Int = 2_000_000) {
        // What the user said that memory never had is the one thing that may not be lost; Jarvis's own lines can always go when old.
        fun keep(m: Message) = m.role == Message.USER && !m.digested && m.inJarvisThread
        var list = messages.value.filter { it.time >= olderThan || keep(it) }
        var size = list.sumOf { it.text.length }
        if (size > maxChars) {
            val out = HashSet<Long>()
            for (m in list) { if (size <= maxChars) break; if (!keep(m)) { out += m.id; size -= m.text.length } }
            list = list.filter { it.id !in out }
        }
        if (list.size != messages.value.size) { messages.value = list; save() }
    }

    /** Shows one of Jarvis's own decisions in the chat ("Planned: …", "Stayed quiet: …"). Not part of the memory. */
    fun addDecision(text: String) = add(Message.DECISION, text)

    /** A reply from Jarvis that did not come through a live voice turn (a late tool result, a background answer). */
    fun addJarvis(text: String) = add(Message.JARVIS, text)

    /** The caption under a reply: which way the request went. Not part of the memory. */
    fun addRoute(text: String) = add(Message.ROUTE, text)

    /** A hand-off card: [prompt] is what the Gemini app should be given. Not part of the memory. */
    fun addHandOff(prompt: String) = add(Message.HANDOFF, prompt)

    internal fun add(role: String, text: String, thread: String = Message.JARVIS_THREAD): Long {
        val m = Message(role, text, platform.nowMillis(), nextId++, newUid(), thread)
        messages.value = messages.value + m
        save()
        return m.id
    }

    internal fun append(id: Long, delta: String) {
        messages.value = messages.value.map { if (it.id == id) it.copy(text = it.text + delta) else it }
    }

    internal fun dropBlank() {
        if (messages.value.any { it.text.isBlank() }) messages.value = messages.value.filter { it.text.isNotBlank() }
    }

    fun save() {
        val arr = JsonArray(messages.value.filter { it.text.isNotBlank() }.map {
            JsonObject(mapOf(
                "role" to JsonPrimitive(it.role), "text" to JsonPrimitive(it.text), "time" to JsonPrimitive(it.time),
                "uid" to JsonPrimitive(it.uid), "thread" to JsonPrimitive(it.thread), "digested" to JsonPrimitive(it.digested.toString()),
            ))
        })
        platform.writeFile(FILE, arr.toString())
    }

    /** Most recent part of the conversation, as text for the system prompt. */
    fun memoryText(maxChars: Int = 16_000): String {
        val lines = ArrayDeque<String>()
        var size = 0
        for (m in messages.value.asReversed()) {
            if (m.text.isBlank() || m.role == Message.DECISION || m.role == Message.ROUTE || m.role == Message.HANDOFF) continue
            val label = when (m.role) {
                Message.USER -> "User: "
                Message.SENT -> "[You sent a message] "
                Message.RECEIVED -> "[Message received] "
                else -> "Jarvis: "
            }
            val line = label + m.text.trim()
            if (size + line.length > maxChars) break
            lines.addFirst(line)
            size += line.length + 1
        }
        return lines.joinToString("\n")
    }

    fun createWriter() = Writer()

    /** Turns one session's streaming transcripts into messages. */
    inner class Writer {
        private var userId = -1L
        private var jarvisId = -1L

        fun addUser(text: String) {
            closeTurn()
            add(Message.USER, text)
        }

        fun userDelta(delta: String) {
            if (userId < 0) userId = add(Message.USER, "")
            append(userId, delta)
        }

        fun jarvisDelta(delta: String) {
            if (jarvisId < 0) jarvisId = add(Message.JARVIS, "")
            append(jarvisId, delta)
        }

        fun closeTurn() {
            if (userId < 0 && jarvisId < 0) return
            userId = -1
            jarvisId = -1
            dropBlank()
            save()
        }
    }

    private companion object {
        const val FILE = "conversation.json"
    }
}
