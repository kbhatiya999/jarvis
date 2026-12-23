package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.domain.TurnEntry
import com.kbhatiya999.jarvis.domain.TurnLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * T4: Append-only, clearable phone-file adapter for [TurnLog].
 *
 * Stores one NDJSON line per turn in [fileName] (private app files, never sent to any provider
 * or written to Neo4j). Secret-shaped text is withheld with [MemoryConvert.REDACTED] and
 * [JarvisLog.redact] before writing. Also exports a replayable sentence set (`turn_replay.jsonl`).
 */
class PhoneTurnLog(
    private val platform: Platform,
    private val fileName: String = FILE,
) : TurnLog {
    private val json = Json { ignoreUnknownKeys = true }
    private var seq = 0L

    /** Unique monotonic id for a turn recorded at [nowMs]. */
    fun nextId(nowMs: Long): String {
        seq += 1L
        return "turn-$nowMs-$seq"
    }

    override fun append(entry: TurnEntry) {
        val clean = sanitize(entry)
        platform.appendFile(fileName, encodeTurn(clean) + "\n")
    }

    override fun recordCorrection(id: String, correction: String) {
        if (id.isBlank() || correction.isBlank()) return
        val line = JsonObject(
            mapOf(
                "op" to JsonPrimitive(OP_CORRECTION),
                "id" to JsonPrimitive(id),
                "at" to JsonPrimitive(platform.nowMillis()),
                "correction" to JsonPrimitive(sanitizeText(correction)),
            )
        )
        platform.appendFile(fileName, "$line\n")
    }

    override fun all(): List<TurnEntry> {
        val raw = platform.readFile(fileName) ?: return emptyList()
        val entries = LinkedHashMap<String, TurnEntry>()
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
                OP_TURN -> {
                    val at = obj.lng("at") ?: 0L
                    entries[id] = TurnEntry(
                        id = id,
                        atMs = at,
                        words = obj.str("words").orEmpty(),
                        stage = obj.str("stage").orEmpty(),
                        choice = obj.str("choice").orEmpty(),
                        result = obj.str("result").orEmpty(),
                        correction = obj.str("correction"),
                        durationMs = obj.lng("ms"),
                    )
                }
                OP_CORRECTION -> {
                    val corr = obj.str("correction") ?: continue
                    entries[id]?.let { entries[id] = it.copy(correction = corr) }
                }
            }
        }
        return entries.values.sortedBy { it.atMs }
    }

    override fun clear() {
        platform.deleteFile(fileName)
        platform.deleteFile(REPLAY_FILE)
    }

    /** Writes a replayable NDJSON sentence set derived from non-redacted logged turns. */
    fun writeReplaySet(targetFile: String = REPLAY_FILE): Int {
        val lines = replayLines(all())
        if (lines.isEmpty()) {
            platform.deleteFile(targetFile)
            return 0
        }
        platform.writeFile(targetFile, lines.joinToString("\n", postfix = "\n"))
        return lines.size
    }

    private fun encodeTurn(e: TurnEntry): String {
        val fields = LinkedHashMap<String, JsonPrimitive>()
        fields["op"] = JsonPrimitive(OP_TURN)
        fields["id"] = JsonPrimitive(e.id)
        fields["at"] = JsonPrimitive(e.atMs)
        fields["words"] = JsonPrimitive(e.words)
        fields["stage"] = JsonPrimitive(e.stage)
        fields["choice"] = JsonPrimitive(e.choice)
        fields["result"] = JsonPrimitive(e.result)
        if (!e.correction.isNullOrBlank()) fields["correction"] = JsonPrimitive(e.correction)
        if (e.durationMs != null) fields["ms"] = JsonPrimitive(e.durationMs)
        return JsonObject(fields).toString()
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.lng(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    companion object {
        const val FILE = "turns.jsonl"
        const val REPLAY_FILE = "turn_replay.jsonl"
        private const val MAX_FIELD_CHARS = 500
        private const val OP_TURN = "turn"
        private const val OP_CORRECTION = "correction"

        internal fun sanitizeText(raw: String): String {
            if (raw.isBlank()) return ""
            if (MemoryConvert.secretShaped(raw)) return MemoryConvert.REDACTED
            val single = JarvisLog.redact(raw).replace("\r", "").replace("\n", " ").trim()
            return if (single.length <= MAX_FIELD_CHARS) single else single.take(MAX_FIELD_CHARS) + "…"
        }

        internal fun sanitize(e: TurnEntry): TurnEntry = e.copy(
            words = sanitizeText(e.words),
            stage = sanitizeText(e.stage),
            choice = sanitizeText(e.choice),
            result = sanitizeText(e.result),
            correction = e.correction?.let(::sanitizeText)?.takeIf { it.isNotEmpty() },
        )

        /**
         * Builds replayable NDJSON lines in the same spirit as `tools/voice_trial/sentences.jsonl`,
         * skipping blank or secret-redacted entries so secrets are never written to a replay set.
         */
        fun replayLines(entries: List<TurnEntry>): List<String> = entries
            .filter { it.words.isNotBlank() && it.words != MemoryConvert.REDACTED }
            // 145/29.1 health, money and private topics stay in the phone log and out of the replay set
            .filterNot { com.kbhatiya999.jarvis.domain.PrivacyPolicy.neverSpeakAloud(it.words) || com.kbhatiya999.jarvis.domain.PrivacyPolicy.isSensitiveTopic(it.words) }
            .map { e ->
                val fields = LinkedHashMap<String, JsonPrimitive>()
                fields["id"] = JsonPrimitive(e.id)
                fields["text"] = JsonPrimitive(e.words)
                fields["stage"] = JsonPrimitive(e.stage)
                fields["choice"] = JsonPrimitive(e.choice)
                fields["result"] = JsonPrimitive(e.result)
                fields["at"] = JsonPrimitive(e.atMs)
                if (!e.correction.isNullOrBlank() && e.correction != MemoryConvert.REDACTED) {
                    fields["correction"] = JsonPrimitive(e.correction)
                }
                JsonObject(fields).toString()
            }
    }
}
