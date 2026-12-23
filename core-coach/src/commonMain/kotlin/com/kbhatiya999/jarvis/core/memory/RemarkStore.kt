package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import com.kbhatiya999.jarvis.domain.Remark
import com.kbhatiya999.jarvis.domain.RemarkLog
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull

/**
 * T62: Append-only phone-file adapter for [RemarkLog].
 *
 * Stored in [fileName] (NDJSON, outside `Chats` and its 30-day pruning). Nothing is deleted or
 * pruned here: [forget] and [erase] only append marker lines (tombstones keep only the ID so an
 * erased remark cannot come back when restored). Secret-shaped lines are withheld before writing,
 * and visibility is always private by default (or vault when requested).
 */
class PhoneRemarkLog(
    private val platform: Platform,
    private val fileName: String = FILE,
) : RemarkLog {
    private val json = Json { ignoreUnknownKeys = true }
    private var rev: Long = 0L

    override val revision: Long get() = rev

    override fun append(remark: Remark) {
        val clean = sanitize(remark)
        platform.appendFile(fileName, encodeAdd(clean) + "\n")
        rev++
    }

    override fun appendAll(remarks: List<Remark>) {
        if (remarks.isEmpty()) return
        val lines = buildString {
            for (r in remarks) append(encodeAdd(sanitize(r))).append('\n')
        }
        platform.appendFile(fileName, lines)
        rev++
    }

    override fun all(): List<Remark> = readState().values.sortedBy { it.saidAtMs }

    override fun search(query: String, includeForgotten: Boolean): List<Remark> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return readState().values
            .asSequence()
            .filter { includeForgotten || !it.forgotten }
            .filter { it.words.lowercase().contains(q) }
            .sortedByDescending { it.saidAtMs }
            .toList()
    }

    override fun forget(id: String) {
        if (id.isBlank()) return
        val line = JsonObject(mapOf(
            "op" to JsonPrimitive(OP_FORGET),
            "id" to JsonPrimitive(id),
        ))
        platform.appendFile(fileName, "$line\n")
        rev++
    }

    override fun erase(id: String) {
        if (id.isBlank()) return
        val line = JsonObject(mapOf(
            "op" to JsonPrimitive(OP_ERASE),
            "id" to JsonPrimitive(id),
        ))
        platform.appendFile(fileName, "$line\n")
        rev++
    }

    /**
     * Restores missing lines from a database copy without overwriting or deleting existing lines.
     * Returns how many remarks were appended.
     */
    fun restoreFrom(copy: List<Remark>): Int {
        if (copy.isEmpty()) return 0
        val (present, erased) = readStateWithErased()
        val missing = copy.filter { it.id.isNotBlank() && it.id !in present && it.id !in erased }
        if (missing.isEmpty()) return 0
        appendAll(missing)
        return missing.size
    }

    private fun readState(): Map<String, Remark> = readStateWithErased().first

    private fun readStateWithErased(): Pair<Map<String, Remark>, Set<String>> {
        val raw = platform.readFile(fileName) ?: return emptyMap<String, Remark>() to emptySet()
        val remarks = LinkedHashMap<String, Remark>()
        val erased = HashSet<String>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val obj = try {
                json.parseToJsonElement(line) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: continue
            val op = obj.str("op") ?: continue
            val id = obj.str("id") ?: continue
            when (op) {
                OP_ADD -> {
                    if (id in erased) continue
                    val words = obj.str("words") ?: continue
                    val at = obj.lng("at") ?: 0L
                    val items = (obj["items"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                        ?: emptyList()
                    val vis = PrivacyPolicy.captureVisibility(obj.str("vis"))
                    val talk = obj.str("talk").orEmpty()
                    val forgotten = (remarks[id]?.forgotten == true) || (obj.bool("forgotten") ?: false)
                    val isChatter = obj.bool("chatter") ?: false
                    remarks[id] = Remark(
                        id = id,
                        saidAtMs = at,
                        words = words,
                        itemsMentioned = items,
                        visibility = vis,
                        sourceTalk = talk,
                        forgotten = forgotten,
                        isChatter = isChatter,
                    )
                }
                OP_FORGET -> remarks[id]?.let { remarks[id] = it.copy(forgotten = true) }
                OP_ERASE -> {
                    erased += id
                    remarks.remove(id)
                }
            }
        }
        return remarks to erased
    }

    private fun encodeAdd(r: Remark): String = JsonObject(mapOf(
        "op" to JsonPrimitive(OP_ADD),
        "id" to JsonPrimitive(r.id),
        "at" to JsonPrimitive(r.saidAtMs),
        "words" to JsonPrimitive(r.words),
        "items" to JsonArray(r.itemsMentioned.map(::JsonPrimitive)),
        "vis" to JsonPrimitive(r.visibility),
        "talk" to JsonPrimitive(r.sourceTalk),
        "forgotten" to JsonPrimitive(r.forgotten),
        "chatter" to JsonPrimitive(r.isChatter),
    )).toString()

    companion object {
        const val FILE = "remarks.jsonl"
        private const val OP_ADD = "add"
        private const val OP_FORGET = "forget"
        private const val OP_ERASE = "erase"

        internal fun sanitize(r: Remark): Remark = r.copy(
            words = if (MemoryConvert.secretShaped(r.words)) MemoryConvert.REDACTED else r.words,
            visibility = PrivacyPolicy.captureVisibility(r.visibility),
        )
    }
}

/**
 * T62: Database copy of the person's remarks (`:Remark` nodes in Neo4j).
 *
 * Replaceable copy of [PhoneRemarkLog] so a new phone or cleared phone file can restore every
 * line. Nothing is deleted or pruned automatically.
 */
object RemarkDbCopy {
    const val KIND = "remark"

    const val STATEMENT =
        "MERGE (r:Remark {id: \$id}) " +
            "ON CREATE SET r.said_at = datetime({epochMillis: \$at}), r.words = \$words, " +
            "r.items_mentioned = \$items, r.visibility = \$visibility, r.source_talk = \$sourceTalk, " +
            "r.forgotten = \$forgotten, r.is_chatter = \$isChatter, r.by = 'phone' " +
            "ON MATCH SET r.forgotten = CASE WHEN \$forgotten THEN true ELSE r.forgotten END " +
            "RETURN r.id AS id"

    const val FORGET_STATEMENT =
        "MATCH (r:Remark {id: \$id}) SET r.forgotten = true RETURN r.id AS id"

    const val READ_ALL_STATEMENT =
        "MATCH (r:Remark) " +
            "RETURN r.id AS id, r.said_at.epochMillis AS at, r.words AS words, " +
            "coalesce(r.items_mentioned, []) AS items, coalesce(r.visibility, 'private') AS visibility, " +
            "coalesce(r.source_talk, '') AS source_talk, coalesce(r.forgotten, false) AS forgotten, " +
            "coalesce(r.is_chatter, false) AS is_chatter " +
            "ORDER BY r.said_at ASC"

    const val READ_IDS_STATEMENT =
        "MATCH (r:Remark) RETURN r.id AS id, coalesce(r.forgotten, false) AS forgotten"

    /** Extracts the person's own lines from [talk] with secrets withheld and private-by-default visibility. */
    fun of(talk: Talk, endedAt: Long, sourceId: String = talk.captureId ?: talk.id): List<Remark> {
        val vis = PrivacyPolicy.captureVisibility(talk.visibility)
        val out = mutableListOf<Remark>()
        fun clean(raw: String): String =
            if (MemoryConvert.secretShaped(raw)) MemoryConvert.REDACTED else NameFixes.apply(raw, talk.nameFixes)

        if (talk.rantSegments.isNotEmpty()) {
            val firstRantAt = talk.rantSegments.first().atMs
            talk.turns.forEachIndexed { idx, t ->
                if (t.at >= firstRantAt) return@forEachIndexed
                if (t.user.isNotBlank()) {
                    out += Remark(
                        id = "$sourceId:u$idx",
                        saidAtMs = if (t.at > 0L) t.at else endedAt,
                        words = clean(t.user),
                        visibility = vis,
                        sourceTalk = sourceId,
                        isChatter = false,
                    )
                }
            }
            talk.rantSegments.forEachIndexed { idx, seg ->
                if (seg.text.isNotBlank()) {
                    out += Remark(
                        id = "$sourceId:r$idx",
                        saidAtMs = if (seg.atMs > 0L) seg.atMs else endedAt,
                        words = clean(seg.text),
                        visibility = vis,
                        sourceTalk = sourceId,
                        isChatter = false,
                    )
                }
            }
        } else {
            talk.turns.forEachIndexed { idx, t ->
                if (t.user.isNotBlank()) {
                    out += Remark(
                        id = "$sourceId:u$idx",
                        saidAtMs = if (t.at > 0L) t.at else endedAt,
                        words = clean(t.user),
                        visibility = vis,
                        sourceTalk = sourceId,
                        isChatter = false,
                    )
                }
            }
        }
        return out
    }

    fun write(r: Remark): QueuedWrite {
        val clean = PhoneRemarkLog.sanitize(r)
        return QueuedWrite(
            id = "remark:${clean.id}",
            kind = KIND,
            statement = STATEMENT,
            params = JsonObject(mapOf(
                "id" to JsonPrimitive(clean.id),
                "at" to JsonPrimitive(clean.saidAtMs),
                "words" to JsonPrimitive(clean.words),
                "items" to JsonArray(clean.itemsMentioned.map(::JsonPrimitive)),
                "visibility" to JsonPrimitive(clean.visibility),
                "sourceTalk" to JsonPrimitive(clean.sourceTalk),
                "forgotten" to JsonPrimitive(clean.forgotten),
                "isChatter" to JsonPrimitive(clean.isChatter),
            )),
            at = clean.saidAtMs,
        )
    }

    fun forgetWrite(id: String): QueuedWrite = QueuedWrite(
        id = "remark-forget:$id",
        kind = KIND,
        statement = FORGET_STATEMENT,
        params = JsonObject(mapOf("id" to JsonPrimitive(id))),
        at = 0L,
    )

    suspend fun readIds(graph: GraphStore): Map<String, Boolean> {
        val res = graph.run(READ_IDS_STATEMENT, JsonObject(emptyMap()), write = false)
        val iId = res.fields.indexOf("id")
        val iForgotten = res.fields.indexOf("forgotten")
        val out = LinkedHashMap<String, Boolean>()
        for (row in res.rows) {
            val id = row.strAt(iId) ?: continue
            out[id] = row.boolAt(iForgotten) ?: false
        }
        return out
    }

    suspend fun readAll(graph: GraphStore): List<Remark> {
        val res = graph.run(READ_ALL_STATEMENT, JsonObject(emptyMap()), write = false)
        val iId = res.fields.indexOf("id")
        val iAt = res.fields.indexOf("at")
        val iWords = res.fields.indexOf("words")
        val iItems = res.fields.indexOf("items")
        val iVis = res.fields.indexOf("visibility")
        val iTalk = res.fields.indexOf("source_talk")
        val iForgotten = res.fields.indexOf("forgotten")
        val iChatter = res.fields.indexOf("is_chatter")
        return res.rows.mapNotNull { row ->
            val id = row.strAt(iId) ?: return@mapNotNull null
            val words = row.strAt(iWords) ?: return@mapNotNull null
            val at = row.longAt(iAt) ?: 0L
            val items = row.getOrNull(iItems)?.let { el ->
                if (el is JsonArray) el.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } else emptyList()
            } ?: emptyList()
            Remark(
                id = id,
                saidAtMs = at,
                words = words,
                itemsMentioned = items,
                visibility = PrivacyPolicy.captureVisibility(row.strAt(iVis)),
                sourceTalk = row.strAt(iTalk).orEmpty(),
                forgotten = row.boolAt(iForgotten) ?: false,
                isChatter = row.boolAt(iChatter) ?: false,
            )
        }
    }
}

/** Writes the replaceable `:Remark` copy to Neo4j or queues it offline in [WriteQueue]. */
class RemarkDbWriter(
    private val graph: GraphStore,
    private val queue: com.kbhatiya999.jarvis.core.memory.local.WriteQueue,
) {
    suspend fun add(r: Remark): CaptureWriter.Added = runOrQueue(RemarkDbCopy.write(r))

    suspend fun addAll(remarks: List<Remark>) {
        for (r in remarks) if (!r.forgotten) add(r)
    }

    suspend fun forget(id: String): CaptureWriter.Added = runOrQueue(RemarkDbCopy.forgetWrite(id))

    suspend fun readIds(): Map<String, Boolean> = RemarkDbCopy.readIds(graph)

    suspend fun readAll(): List<Remark> = RemarkDbCopy.readAll(graph)

    private suspend fun runOrQueue(w: QueuedWrite): CaptureWriter.Added = try {
        if (graph.run(w.statement, w.params, write = true).rows.isNotEmpty()) CaptureWriter.Added.WRITTEN
        else { queue.add(w); CaptureWriter.Added.QUEUED }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        queue.add(w)
        CaptureWriter.Added.QUEUED
    }
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.lng(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
private fun List<JsonElement>.strAt(index: Int): String? = if (index < 0) null else (getOrNull(index) as? JsonPrimitive)?.contentOrNull
private fun List<JsonElement>.longAt(index: Int): Long? = if (index < 0) null else (getOrNull(index) as? JsonPrimitive)?.longOrNull
private fun List<JsonElement>.boolAt(index: Int): Boolean? = if (index < 0) null else (getOrNull(index) as? JsonPrimitive)?.booleanOrNull
