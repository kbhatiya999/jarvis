package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.domain.Remark
import com.kbhatiya999.jarvis.domain.RemarkControl
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.exp

/** One thing the phone can find by words: an item of memory (by its title), a line of a chat, words said lately. */
data class Doc(
    val kind: String, val title: String, val text: String = "", val id: String? = null, val time: Long = 0, val visibility: String = "normal",
    /** For a chat line: who said it ("you", "Jarvis", a friend). */
    val who: String = "",
    /** T28: PARA ranking bucket (0 = Project, 1 = Area, 2 = Resource, 3 = other, 4 = Archive). */
    val rank: Int = LocalSearch.RANK_OTHER,
    /** T61: true when a newer remark replaced this statement (marked and searchable, never quoted as fact). */
    val superseded: Boolean = false,
    /** T61: timestamp of the older remark replaced by this one, so recall names both dates. */
    val previousTime: Long = 0L,
)

data class Hit(
    val doc: Doc,
    val score: Double,
    val matched: Int,
    /** 84/7.1 Words in the matched document that satisfied the query (for UI highlighting). */
    val matchedWords: List<String> = emptyList(),
)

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

    /** Pairs of (surface word as written in [s], stemmed index token) in appearance order. */
    fun surfaceTokens(s: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var i = 0
        while (i < s.length) {
            while (i < s.length && !s[i].isLetterOrDigit()) i++
            val start = i
            while (i < s.length && s[i].isLetterOrDigit()) i++
            if (i > start) {
                val raw = s.substring(start, i)
                val norm = normalize(raw).trim()
                if (norm.length >= 2) out += raw to stem(norm)
            }
        }
        return out
    }

    /** Character ranges inside [text] matching any of [matchedWords] (case- and accent-insensitive). */
    fun highlightRanges(text: String, matchedWords: List<String>): List<IntRange> {
        if (text.isEmpty() || matchedWords.isEmpty()) return emptyList()
        val targets = matchedWords.mapNotNull { w -> normalize(w).trim().takeIf { it.isNotEmpty() } }.toSet()
        if (targets.isEmpty()) return emptyList()
        val ranges = ArrayList<IntRange>()
        var i = 0
        while (i < text.length) {
            while (i < text.length && !text[i].isLetterOrDigit()) i++
            val start = i
            while (i < text.length && text[i].isLetterOrDigit()) i++
            if (i > start) {
                val raw = text.substring(start, i)
                val norm = normalize(raw).trim()
                if (norm in targets || matchedWords.any { w -> raw.equals(w, ignoreCase = true) }) {
                    ranges += start until i
                }
            }
        }
        return ranges
    }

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
 * words of 4 to 7 letters, two for longer, or enough shared trigrams). Titles count double; what matches more of the words comes first; then the
 * BM25 score; newer things win near ties. Rebuilt from its sources whenever they change.
 *
 * [search]'s mode (83/1.1): "fast" is words and trigrams, "hybrid" adds synonyms, "auto" is fast and adds synonyms when fast finds few.
 */
class WordIndex(private val docs: List<Doc>) {
    private val engine = Bm25TrigramSearch(docs)

    val size get() = docs.size

    fun search(query: String, limit: Int = 8, now: Long = 0, mode: String = "auto", allow: (Doc) -> Boolean = { true }): List<Hit> {
        val q = Words.tokens(query).distinct()
        if (q.isEmpty()) return emptyList()
        fun run(synonyms: Boolean): List<Hit> = engine.scoreWithTerms(q, synonyms).mapNotNull { (i, found) ->
            val d = docs[i]
            if (!allow(d)) return@mapNotNull null
            val fresh = if (now > 0 && d.time > 0) 0.1 * exp(-(now - d.time).coerceAtLeast(0) / (14 * 86_400_000.0)) else 0.0
            Hit(d, found.score * (1 + fresh), found.matched, engine.matchedWords(i, found.terms))
        }.sortedWith(compareByDescending<Hit> { it.matched }.thenBy { it.doc.rank }.thenByDescending { it.score }).take(limit)
        if (mode == "hybrid") return run(true)
        val fast = run(false)
        return if (mode == "auto" && fast.size < minOf(FEW, limit)) run(true) else fast
    }

    private companion object {
        const val FEW = 3
    }
}

/**
 * What the phone's word search covers, put together: the catalogue of memory, the working set (planned talks, deadlines, hurdles, words said
 * lately), the chats, and raw words still waiting in the outbox. Pure, so tests feed it directly.
 */
object LocalSearch {
    /** T28: search result ranking order: Projects, Areas, Resources, other active items (and fact remarks), Archive, chatter/question remarks. */
    const val RANK_PROJECT = 0
    const val RANK_AREA = 1
    const val RANK_RESOURCE = 2
    const val RANK_OTHER = 3
    const val RANK_REMARK_FACT = 3
    const val RANK_ARCHIVE = 4
    const val RANK_REMARK_CHATTER = 5
    const val RANK_REMARK_SUPERSEDED = 6
    const val KIND_REMARK = "remark"

    private val QUESTION_START = Regex(
        """(?i)^\s*(?:what|where|when|who|why|how|which|did|does|do|is|are|was|were|can|could|should|would|will|have|has|kya|kab|kahan|kahaan|kaise|kyun|kyu|kaun)\b""",
    )
    private val RECALL_PATTERNS = listOf(
        Regex("""(?i)^(?:do you remember |remind me |tell me )?(?:what|anything)\s+(?:did i|have i|i)\s+(?:say|said|mention|mentioned|tell|told)(?:\s+you)?\s+(?:about|regarding|on)\s+(.+)$"""),
        Regex("""(?i)^(?:did i|have i)\s+(?:ever\s+)?(?:say|mention)(?:\s+anything)?(?:\s+about)?\s+(.+)$"""),
        Regex("""(?i)^maine\s+(.+?)\s+ke\s+baa?re?\s+mei?n?\s+kya\s+(?:kaha|bola)(?:\s+tha)?$"""),
        Regex("""(?i)^(.+?)\s+ke\s+baa?re?\s+mei?n?\s+(?:maine\s+)?kya\s+(?:kaha|bola)(?:\s+tha)?$"""),
        Regex("""(?i)^kya\s+(?:kaha|bola)(?:\s+tha)?\s+maine\s+(.+)$"""),
    )

    /** True when [text] is a question rather than a stated fact (T58). */
    fun isQuestionRemark(text: String): Boolean {
        val t = text.trim()
        return t.isNotEmpty() && (t.endsWith('?') || QUESTION_START.containsMatchIn(t))
    }

    /** Extracts the topic X from English or Hinglish "what did I say about X?" questions, or null (T58). */
    fun recallQuery(text: String): String? {
        val clean = text.trim().trimEnd('?', '.', '!', ' ').trim()
        if (clean.length < 4) return null
        for (re in RECALL_PATTERNS) {
            val m = re.matchEntire(clean) ?: continue
            val topic = m.groupValues[1].trim().trim('"', '\'', '?', '.', '!', ' ')
            if (topic.length >= 2) return topic
        }
        return null
    }

    /** T58 & T61: picks the single best active remark hit — superseded remarks are never quoted as fact. */
    fun pickRemark(hits: List<Hit>): Hit? = hits
        .filter { it.doc.kind == KIND_REMARK && !it.doc.superseded }
        .minWithOrNull(
            compareBy<Hit> { it.doc.rank }
                .thenByDescending { it.matched }
                .thenByDescending { it.score }
                .thenByDescending { it.doc.time },
        )

    /** T58 & T61: one plain answer with its date (and both dates when changed), or "Nothing found." */
    fun formatRemark(hit: Hit?, describe: (Long) -> String): String {
        if (hit == null) return "Nothing found."
        return RemarkControl.formatSupersedeRecall(hit.doc.text, hit.doc.time, hit.doc.previousTime, describe)
    }

    fun paraRank(entry: CatalogueEntry): Int = when {
        entry.archived -> RANK_ARCHIVE
        "Project" in entry.kinds -> RANK_PROJECT
        "Area" in entry.kinds -> RANK_AREA
        "Resource" in entry.kinds -> RANK_RESOURCE
        else -> RANK_OTHER
    }

    fun docs(
        catalogue: List<CatalogueEntry>,
        ws: WorkingSet?,
        messages: List<Message>,
        queued: List<QueuedWrite>,
        chatId: (Message) -> String? = { null },
        remarks: List<Remark> = emptyList(),
    ): List<Doc> = buildList {
        // 145/29.1 words the person asked to forget do not come back through the chat, said or waiting copies
        val forgottenWords = remarks.filter { it.forgotten && it.words.isNotBlank() }.map { it.words.trim().lowercase() }
        fun forgotten(text: String): Boolean {
            val t = text.trim().lowercase()
            return forgottenWords.any { t == it || (it.length >= 12 && it in t) }
        }
        addAll(Catalogue.asDocs(catalogue))
        if (ws != null) {
            ws.intentions.forEach { add(Doc("planned", it.about, "${it.action} ${it.reason}", it.aboutId, it.dueMs, it.visibility)) }
            ws.list("deadlines").forEach { o -> o.str("title")?.let { add(Doc("deadline", it, "due", o.str("id"), o.long("due_ms") ?: 0, o.str("vis") ?: "normal")) } }
            ws.list("appointments").forEach { o -> o.str("title")?.let { add(Doc("appointment", it, "", null, o.long("at_ms") ?: 0, o.str("vis") ?: "normal")) } }
            ws.list("routines").forEach { o -> o.str("title")?.let { add(Doc("routine", it, "", o.str("id"), 0, o.str("vis") ?: "normal")) } }
            ws.list("hurdles").forEach { o -> o.str("hurdle")?.let { add(Doc("hurdle", it, "blocks " + o.str("want").orEmpty(), null, 0, o.str("vis") ?: "normal")) } }
            ws.list("fresh").forEach { o -> o.str("words")?.takeUnless(::forgotten)?.let { add(Doc("said", "", it, o.str("id"), o.long("at_ms") ?: 0, o.str("vis") ?: "normal")) } }
        }
        val known = ws?.list("fresh")?.mapNotNull { it.str("id") }?.toSet().orEmpty()
        queued.filter { it.kind == "words" }.forEach { w ->
            val id = (w.params["id"] as? JsonPrimitive)?.contentOrNull
            val text = (w.params["text"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            if (id !in known && !forgotten(text)) add(Doc("waiting", "", text, id, w.at))
        }
        messages.filter { it.role in CHAT_ROLES && it.text.isNotBlank() && !forgotten(it.text) }.forEach { m ->
            add(Doc("chat", "", m.text, chatId(m), m.time, who = whoSaid(m))) // 22/4.5: the id names the thread (Chats.hitId)
        }
        // T58 & T61: single remarks from the phone talk log; forgotten lines are never indexed,
        // superseded lines stay marked and searchable (ranked last) but are never quoted as fact.
        val remarkById = remarks.associateBy { it.id }
        remarks.asSequence()
            .filter { !it.forgotten && it.words.isNotBlank() }
            .forEach { r ->
                val isSuperseded = !r.supersededBy.isNullOrBlank()
                val prevTime = r.supersedes?.let { remarkById[it]?.saidAtMs } ?: 0L
                val isLow = r.isChatter || isQuestionRemark(r.words)
                val rank = when {
                    isSuperseded -> RANK_REMARK_SUPERSEDED
                    isLow -> RANK_REMARK_CHATTER
                    else -> RANK_REMARK_FACT
                }
                add(
                    Doc(
                        kind = KIND_REMARK,
                        title = "",
                        text = r.words,
                        id = r.id,
                        time = r.saidAtMs,
                        visibility = r.visibility,
                        who = "you",
                        rank = rank,
                        superseded = isSuperseded,
                        previousTime = prevTime,
                    ),
                )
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
            KIND_REMARK -> when {
                d.superseded -> "remark (superseded)$time: \"$words\"$id"
                d.previousTime > 0L -> "remark$time (changed from ${describe(d.previousTime)}): \"$words\"$id"
                else -> "remark$time: \"$words\"$id"
            }
            "waiting" -> "said$time, not in memory yet (waiting to be sent): \"$words\"$id"
            "hurdle" -> "hurdle: \"$words\" ${d.text}"
            else -> "${d.kind}$time: \"$words\"$id"
        }
    }
}
