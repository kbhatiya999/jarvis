package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.domain.ParsedDate
import com.kbhatiya999.jarvis.domain.TypedChangeCandidate
import com.kbhatiya999.jarvis.domain.TypedChangeOutcome
import com.kbhatiya999.jarvis.domain.TypedChangeValidator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 139/1.1 O2 shadow record: turns proposals from a finished talk into typed changes, validates them
 * without applying anything, and saves a bounded JSON log in app files so the owner can judge accuracy.
 */
object OutboxShadow {
    const val FILE = "outbox_shadow.json"
    const val MAX_RECORDS = 100
    const val MAX_WORDS_CHARS = 2_000
    const val MAX_AGE_MS = 14L * 86_400_000L
    const val MAX_FILE_CHARS = 256_000

    data class Entry(
        val op: String,
        val what: String,
        val targetId: String?,
        val whenText: String?,
        val parsedDate: String?,
        val quote: String?,
        val accepted: Boolean,
        val reasons: List<String>,
    )

    data class Record(
        val id: String,
        val atMs: Long,
        val words: String,
        val entries: List<Entry>,
    )

    data class Summary(
        val records: List<Record>,
        val acceptedCount: Int,
        val rejectedCount: Int,
    )

    /** Shared candidate translation for O2 shadow measurement and O3 on-phone review (`140/1.1`). */
    internal fun candidateOf(proposal: Proposals.Proposal, today: RoutineSchedule.Day?): TypedChangeCandidate {
        val rawOp = when (proposal.action) {
            Proposals.Action.ADD -> "create"
            else -> proposal.action.word
        }
        val targetId = proposal.target?.substringBefore(':')?.trim()?.takeIf { it.isNotEmpty() }
        val whenText = proposal.whenText?.trim()?.takeIf { it.isNotEmpty() }
        val parsedDate = if (whenText != null && today != null) {
            DateWords.read(whenText, today)?.let { said ->
                ParsedDate(
                    year = said.day?.year,
                    month = said.day?.month,
                    day = said.day?.day,
                    minuteOfDay = said.minute,
                )
            }
        } else {
            null
        }
        val unsureReason = proposal.why?.trim()?.takeIf { it.isNotEmpty() }
        return TypedChangeCandidate(
            rawOp = rawOp,
            what = proposal.what,
            targetId = targetId,
            whenText = whenText,
            parsedDate = parsedDate,
            quote = proposal.quote,
            unsure = !proposal.sure || unsureReason != null,
            unsureReason = unsureReason,
        )
    }

    /**
     * Evaluates [talk.proposals] against [catalogueIds], [today] (via [DateWords.read]), and the owner's words.
     * Returns null when the talk has neither proposals nor spoken words.
     */
    fun evaluate(
        talk: Talk,
        catalogueIds: Set<String>,
        today: RoutineSchedule.Day?,
        atMs: Long,
    ): Record? {
        val saidText = talk.turns.filter { it.user.isNotBlank() }.joinToString(" ") { it.user }.trim()
        if (saidText.isEmpty() && talk.proposals.isEmpty()) return null

        val entries = talk.proposals.map { proposal ->
            val outcome = TypedChangeValidator.validate(
                candidateOf(proposal, today),
                catalogueIds = catalogueIds,
                saidText = saidText,
            )
            when (outcome) {
                is TypedChangeOutcome.Accepted -> Entry(
                    op = outcome.change.op.wire,
                    what = outcome.change.what,
                    targetId = outcome.change.targetId,
                    whenText = outcome.change.whenText,
                    parsedDate = outcome.change.date?.format()?.takeIf { it.isNotEmpty() },
                    quote = outcome.change.quote,
                    accepted = true,
                    reasons = emptyList(),
                )
                is TypedChangeOutcome.Rejected -> Entry(
                    op = outcome.rawOp,
                    what = outcome.what,
                    targetId = outcome.targetId,
                    whenText = outcome.whenText,
                    parsedDate = outcome.date?.format()?.takeIf { it.isNotEmpty() },
                    quote = outcome.quote,
                    accepted = false,
                    reasons = outcome.reasons,
                )
            }
        }
        return Record(
            id = talk.captureId ?: talk.id,
            atMs = atMs,
            words = saidText.take(MAX_WORDS_CHARS),
            entries = entries,
        )
    }

    internal fun encode(records: List<Record>): String = JsonArray(
        records.map { r ->
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive(r.id),
                    "atMs" to JsonPrimitive(r.atMs),
                    "words" to JsonPrimitive(r.words),
                    "entries" to JsonArray(
                        r.entries.map { e ->
                            JsonObject(
                                buildMap {
                                    put("op", JsonPrimitive(e.op))
                                    put("what", JsonPrimitive(e.what))
                                    put("targetId", e.targetId?.let(::JsonPrimitive) ?: JsonNull)
                                    put("whenText", e.whenText?.let(::JsonPrimitive) ?: JsonNull)
                                    put("parsedDate", e.parsedDate?.let(::JsonPrimitive) ?: JsonNull)
                                    put("quote", e.quote?.let(::JsonPrimitive) ?: JsonNull)
                                    put("accepted", JsonPrimitive(e.accepted))
                                    put("reasons", JsonArray(e.reasons.map(::JsonPrimitive)))
                                },
                            )
                        },
                    ),
                ),
            )
        },
    ).toString()

    internal fun decode(text: String?): List<Record> {
        if (text.isNullOrBlank()) return emptyList()
        val arr = try {
            Json.parseToJsonElement(text) as? JsonArray
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            val atMs = (obj["atMs"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val words = obj.str("words").orEmpty()
            val entries = (obj["entries"] as? JsonArray).orEmpty().mapNotNull { entryEl ->
                val eo = entryEl as? JsonObject ?: return@mapNotNull null
                val op = eo.str("op").orEmpty()
                val what = eo.str("what").orEmpty()
                val accepted = (eo["accepted"] as? JsonPrimitive)?.booleanOrNull ?: false
                val reasons = (eo["reasons"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                Entry(
                    op = op,
                    what = what,
                    targetId = eo.str("targetId"),
                    whenText = eo.str("whenText"),
                    parsedDate = eo.str("parsedDate"),
                    quote = eo.str("quote"),
                    accepted = accepted,
                    reasons = reasons,
                )
            }
            Record(id = id, atMs = atMs, words = words, entries = entries)
        }
    }

    internal fun prune(records: List<Record>, nowMs: Long): List<Record> {
        val cutoff = nowMs - MAX_AGE_MS
        var kept = records.filter { it.atMs >= cutoff }.takeLast(MAX_RECORDS)
        while (kept.size > 1 && encode(kept).length > MAX_FILE_CHARS) {
            kept = kept.drop(1)
        }
        return kept
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
}

/** App-file store for [OutboxShadow] records, bounded in age, count, and file size. */
class OutboxShadowStore(
    private val platform: Platform,
    private val now: () -> Long,
) {
    fun record(entry: OutboxShadow.Record) {
        val current = OutboxShadow.decode(platform.readFile(OutboxShadow.FILE))
        val updated = OutboxShadow.prune(current + entry, now())
        platform.writeFile(OutboxShadow.FILE, OutboxShadow.encode(updated))
    }

    fun summary(): OutboxShadow.Summary {
        val kept = OutboxShadow.prune(OutboxShadow.decode(platform.readFile(OutboxShadow.FILE)), now())
        val ordered = kept.asReversed()
        var accepted = 0
        var rejected = 0
        for (r in ordered) {
            for (e in r.entries) {
                if (e.accepted) accepted++ else rejected++
            }
        }
        return OutboxShadow.Summary(
            records = ordered,
            acceptedCount = accepted,
            rejectedCount = rejected,
        )
    }

    fun clear() {
        platform.deleteFile(OutboxShadow.FILE)
    }
}
