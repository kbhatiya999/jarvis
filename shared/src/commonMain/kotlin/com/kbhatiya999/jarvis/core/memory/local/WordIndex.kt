package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Message
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.exp

/** One thing the phone can find by words: an item of memory (by its title), a line of a chat, words said lately. */
data class Doc(
    val kind: String, val title: String, val text: String = "", val id: String? = null, val time: Long = 0, val visibility: String = "normal",
    /** For a chat line: who said it ("you", "Jarvis", a friend). */
    val who: String = "",
)

data class Hit(val doc: Doc, val score: Double, val matched: Int)

/** Turning text into the words the index compares: lower case, accents and punctuation gone, simple endings trimmed. */
object Words {
    private val accents = mapOf(
        'á' to 'a', 'à' to 'a', 'â' to 'a', 'ä' to 'a', 'ã' to 'a', 'å' to 'a', 'é' to 'e', 'è' to 'e', 'ê' to 'e', 'ë' to 'e',
        'í' to 'i', 'ì' to 'i', 'î' to 'i', 'ï' to 'i', 'ó' to 'o', 'ò' to 'o', 'ô' to 'o', 'ö' to 'o', 'õ' to 'o', 'ú' to 'u',
        'ù' to 'u', 'û' to 'u', 'ü' to 'u', 'ç' to 'c', 'ñ' to 'n', 'ß' to 's',
    )

    fun normalize(s: String): String = buildString(s.length) {
        for (ch in s.lowercase()) {
            val c = accents[ch] ?: ch
            append(if (c.isLetterOrDigit()) c else ' ')
        }
    }

    /** "preparing" → "prepar", "forms" → "form", "carries" → "carry": close enough that a word and its forms meet. */
    fun stem(w: String): String {
        if (w.length <= 3) return w
        if (w.endsWith("ies") && w.length > 4) return w.dropLast(3) + "y"
        for (suf in listOf("ingly", "edly", "ing", "ed", "es", "ly", "s")) {
            if (w.endsWith(suf) && w.length - suf.length >= 3) return w.dropLast(suf.length)
        }
        return w
    }

    fun tokens(s: String): List<String> = normalize(s).split(' ').filter { it.length >= 2 }.map(::stem)

    /** Edits (insert, delete, change, swap two neighbours) to turn [a] into [b], or [max] + 1 once it is clearly more. */
    fun distance(a: String, b: String, max: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > max) return max + 1
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            var rowMin = Int.MAX_VALUE
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, d[i - 2][j - 2] + 1)
                d[i][j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > max) return max + 1
        }
        return d[a.length][b.length]
    }
}

/**
 * The phone's own word search: small, in memory, forgiving. A word matches exactly, by its start (a half-said word), or with a typo (one edit for
 * words of 4 to 7 letters, two for longer). Titles count double; what matches more of the words comes first; then the stronger match; newer things
 * win ties. Rebuilt from its sources whenever they change; a few thousand items take milliseconds.
 */
class WordIndex(private val docs: List<Doc>) {
    private val postings = HashMap<String, MutableList<Pair<Int, Double>>>()

    init {
        docs.forEachIndexed { i, d ->
            Words.tokens(d.title).toSet().forEach { postings.getOrPut(it) { ArrayList() } += i to 2.0 }
            Words.tokens(d.text).toSet().forEach { t -> if (postings[t]?.lastOrNull()?.first != i) postings.getOrPut(t) { ArrayList() } += i to 1.0 }
        }
    }

    val size get() = docs.size

    fun search(query: String, limit: Int = 8, now: Long = 0, allow: (Doc) -> Boolean = { true }): List<Hit> {
        val q = Words.tokens(query).distinct()
        if (q.isEmpty()) return emptyList()
        val score = HashMap<Int, Double>()
        val matched = HashMap<Int, Int>()
        for (word in q) {
            val best = HashMap<Int, Double>()
            for ((term, list) in postings) {
                val w = when {
                    term == word -> 1.0
                    word.length >= 3 && term.startsWith(word) -> 0.75
                    word.length >= 4 && Words.distance(word, term, if (word.length >= 8) 2 else 1) <= (if (word.length >= 8) 2 else 1) -> 0.55
                    else -> continue
                }
                for ((doc, field) in list) best[doc] = maxOf(best[doc] ?: 0.0, w * field)
            }
            best.forEach { (doc, s) -> score[doc] = (score[doc] ?: 0.0) + s; matched[doc] = (matched[doc] ?: 0) + 1 }
        }
        return score.keys.map { i ->
            val d = docs[i]
            val fresh = if (now > 0 && d.time > 0) 0.3 * exp(-(now - d.time).coerceAtLeast(0) / (14 * 86_400_000.0)) else 0.0
            Hit(d, score.getValue(i) + fresh, matched.getValue(i))
        }.filter { allow(it.doc) }.sortedWith(compareByDescending<Hit> { it.matched }.thenByDescending { it.score }).take(limit)
    }
}

/**
 * What the phone's word search covers, put together: the catalogue of memory, the working set (planned talks, deadlines, hurdles, words said
 * lately), the chats, and raw words still waiting in the outbox. Pure, so tests feed it directly.
 */
object LocalSearch {
    fun docs(catalogue: List<CatalogueEntry>, ws: WorkingSet?, messages: List<Message>, queued: List<QueuedWrite>, chatId: (Message) -> String? = { null }): List<Doc> = buildList {
        addAll(Catalogue.asDocs(catalogue))
        if (ws != null) {
            ws.intentions.forEach { add(Doc("planned", it.about, "${it.action} ${it.reason}", it.aboutId, it.dueMs, it.visibility)) }
            ws.list("deadlines").forEach { o -> o.str("title")?.let { add(Doc("deadline", it, "due", o.str("id"), o.long("due_ms") ?: 0, o.str("vis") ?: "normal")) } }
            ws.list("appointments").forEach { o -> o.str("title")?.let { add(Doc("appointment", it, "", null, o.long("at_ms") ?: 0, o.str("vis") ?: "normal")) } }
            ws.list("routines").forEach { o -> o.str("title")?.let { add(Doc("routine", it, "", o.str("id"), 0, o.str("vis") ?: "normal")) } }
            ws.list("hurdles").forEach { o -> o.str("hurdle")?.let { add(Doc("hurdle", it, "blocks " + o.str("want").orEmpty(), null, 0, o.str("vis") ?: "normal")) } }
            ws.list("fresh").forEach { o -> o.str("words")?.let { add(Doc("said", "", it, o.str("id"), o.long("at_ms") ?: 0, o.str("vis") ?: "normal")) } }
        }
        val known = ws?.list("fresh")?.mapNotNull { it.str("id") }?.toSet().orEmpty()
        queued.filter { it.kind == "words" }.forEach { w ->
            val id = (w.params["id"] as? JsonPrimitive)?.contentOrNull
            val text = (w.params["text"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            if (id !in known) add(Doc("waiting", "", text, id, w.at))
        }
        messages.filter { it.role in CHAT_ROLES && it.text.isNotBlank() }.forEach { m ->
            add(Doc("chat", "", m.text, chatId(m), m.time, who = whoSaid(m))) // 22/4.5: the id names the thread (Chats.hitId)
        }
    }

    private val CHAT_ROLES = setOf(Message.USER, Message.JARVIS, Message.SENT, Message.RECEIVED)

    private fun whoSaid(m: Message): String {
        val friend = m.thread.removePrefix("contact:").takeIf { m.thread != Message.JARVIS_THREAD }
        return when (m.role) {
            Message.USER -> "you"
            Message.SENT -> "you to $friend"
            Message.RECEIVED -> "$friend"
            else -> "Jarvis"
        }
    }

    /** Hits as a few plain lines for the model (and the chat's search box): what it is, when, its id. One line per item. */
    fun format(hits: List<Hit>, describe: (Long) -> String): String {
        if (hits.isEmpty()) return "Nothing on this phone matches. The graph may still have it: search there."
        val seen = HashSet<String>()
        return hits.filter { h -> h.doc.id == null || seen.add(h.doc.id) }.joinToString("\n") { line(it.doc, describe) }
    }

    fun line(d: Doc, describe: (Long) -> String): String {
        val words = (d.title.ifBlank { d.text }).replace('\n', ' ').take(160)
        val time = if (d.time > 0) " (${describe(d.time)})" else ""
        val id = d.id?.let { " id $it" }.orEmpty()
        return when (d.kind) {
            "memory" -> "memory: \"$words\"" + (if (d.text.isNotBlank()) " [${d.text}]" else "") + id
            "chat" -> "chat, ${d.who}$time: \"$words\""
            "said" -> "said$time: \"$words\"$id"
            "waiting" -> "said$time, not in memory yet (waiting to be sent): \"$words\"$id"
            "hurdle" -> "hurdle: \"$words\" ${d.text}"
            else -> "${d.kind}$time: \"$words\"$id"
        }
    }
}
