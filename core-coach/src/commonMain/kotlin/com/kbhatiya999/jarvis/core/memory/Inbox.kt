package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.SpeechHold
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.domain.HardRules
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 16/3.1: the inbox wall. A talk on the phone becomes one `:Capture` node in Neo4j, kept apart from the PARA tree (the app links it to nothing):
 * what was said (the transcript of record), when, where, the mind's notes, the proposed changes, the audio reference and a status. Only Gemini,
 * through the skill, files a Capture into memory and changes its status (16/6.1); the app only adds. The node is written once (`MERGE` by id,
 * `ON CREATE` only), so a retried write from the queue changes nothing that is there.
 */
object Inbox {
    /** The statuses a Capture can have. The app writes [NEW] (or [REVIEW] when held for on-phone review, `140/1.1`); Gemini reads only `new` and `needs-asking`. */
    const val NEW = "new"
    const val FILED = "filed"
    const val DISCARDED = "discarded"
    const val NEEDS_ASKING = "needs-asking"
    const val REVIEW = "review"
    /** T60: every talk capture is private by default. */
    const val DEFAULT_VISIBILITY = HardRules.VISIBILITY_PRIVATE

    /** One talk as the inbox keeps it. [proposals] is the mind's list as JSON text (16/4.3, `Proposals.toJson`, secret-looking text withheld), `[]` when it wrote none. */
    data class Capture(
        val id: String,
        val startedAt: Long,
        val endedAt: Long,
        val transcript: String,
        val where: String,
        val notes: String?,
        val proposals: String,
        val audio: String?,
        val resumes: Int,
        val cutIns: Int,
        val audioSeconds: Int = 0,
        val visibility: String = DEFAULT_VISIBILITY,
    )

    const val STATEMENT = "MERGE (c:Capture {id: \$id}) ON CREATE SET c.status = \$status, c.by = 'phone', " +
        "c.started_at = datetime({epochMillis: \$started}), c.ended_at = datetime({epochMillis: \$ended}), " +
        "c.transcript = \$transcript, c.where = \$where, c.notes = \$notes, c.proposals = \$proposals, c.audio = \$audio, c.audio_seconds = \$audioSeconds, " +
        "c.resumes = \$resumes, c.cut_ins = \$cutIns, c.visibility = \$visibility RETURN c.id AS id"

    /** 140/1.1 + 143/1.1 The one status update the phone may make: moving a held `'review'` Capture to `'new'` (give to Gemini), `'filed'` or `'discarded'`. Idempotent when `c.status` already equals `$status`; never reopens or downgrades a decided Capture. */
    const val SET_STATUS_STATEMENT =
        "MATCH (c:Capture {id: \$id}) WHERE \$status IN ['new', 'filed', 'discarded'] AND (c.status = 'review' OR c.status = \$status) " +
            "WITH c, c.status = 'review' AS wasReview " +
            "SET c.status = CASE WHEN wasReview AND \$status = 'discarded' THEN 'filed' WHEN wasReview THEN \$status ELSE c.status END, " +
            "c.forgotten = CASE WHEN wasReview AND \$status = 'discarded' THEN true ELSE c.forgotten END, " +
            "c.settled_at = CASE WHEN wasReview AND \$status = 'new' THEN null WHEN wasReview THEN datetime({epochMillis: \$at}) ELSE c.settled_at END " +
            "RETURN c.id AS id"

    /**
     * The Capture of [talk], ended at [endedAt], or null when the user said nothing in it (a talk Jarvis started and nobody answered is not
     * something to file). A line of the user's that looks like a secret is withheld, as the skill's rule says.
     */
    fun of(talk: Talk, endedAt: Long, id: String = talk.captureId ?: talk.id, audio: String? = talk.audio): Capture? { // 22/3.6: the talk's own id, which is its chat thread's
        if (com.kbhatiya999.jarvis.core.LockMediaGuard.shouldSuppressCapture(talk)) return null
        val hasRant = talk.rantSegments.isNotEmpty()
        if (!hasRant && talk.turns.none { it.user.isNotBlank() }) return heardOnly(talk, endedAt, id, audio)
        if (com.kbhatiya999.jarvis.core.CaptureHygiene.isFillerUserSpeech(talk)) return null
        val cleanUser: (String) -> String = { raw ->
            if (MemoryConvert.secretShaped(raw)) MemoryConvert.REDACTED else NameFixes.apply(raw, talk.nameFixes)
        }
        val transcript = if (hasRant) {
            buildString {
                val firstRantAt = talk.rantSegments.first().atMs
                for (t in talk.turns) {
                    if (t.at >= firstRantAt) break
                    if (t.user.isNotEmpty()) append("User: ").append(cleanUser(t.user)).append('\n')
                    if (t.jarvis.isNotEmpty()) append("Jarvis: ").append(t.jarvis).append('\n')
                }
                append(com.kbhatiya999.jarvis.core.RantMode.stitchSegments(talk.startedAt, talk.rantSegments, cleanUser))
            }.trimEnd().take(MAX_TRANSCRIPT_CHARS)
        } else {
            buildString {
                for (t in talk.turns) {
                    // 16/5.3: a misheard name reads "Name [heard: original]".
                    if (t.user.isNotEmpty()) append("User: ").append(cleanUser(t.user)).append('\n')
                    if (t.jarvis.isNotEmpty()) append("Jarvis: ").append(t.jarvis).append('\n')
                }
            }.trimEnd().take(MAX_TRANSCRIPT_CHARS)
        }
        val rantNote = if (hasRant) "[Rant Mode verbatim capture: ${talk.rantSegments.size} timestamped segments stitched across ${talk.resumes} reconnect(s)]" else null
        val notes = listOfNotNull(talk.notes?.trim()?.takeIf { it.isNotEmpty() }, rantNote).joinToString("\n").takeIf { it.isNotEmpty() }
        return Capture(
            id = id, startedAt = talk.startedAt, endedAt = endedAt, transcript = transcript, where = talk.where,
            notes = notes,
            proposals = Proposals.toJson(Questions.mark(talk.proposals)) { if (MemoryConvert.secretShaped(it)) MemoryConvert.REDACTED else it }, audio = audio,
            resumes = talk.resumes, cutIns = talk.cutIns.size, audioSeconds = if (audio != null) talk.audioSeconds else 0,
            visibility = PrivacyPolicy.captureVisibility(talk.visibility),
        )
    }

    /** 16/2.5: the microphone heard real speech ([SpeechHold.HEARD_KEEP_SECONDS]) in a talk Gemini transcribed none of: it is still kept, as a Capture with the audio. */
    fun heardOnly(talk: Talk, endedAt: Long, id: String = talk.captureId ?: talk.id, audio: String? = talk.audio): Capture? {
        if (talk.heardSeconds < SpeechHold.HEARD_KEEP_SECONDS) return null
        val note = "the mic heard about ${talk.heardSeconds} s of speech that Gemini did not transcribe" + if (audio != null) "; the audio is kept (${talk.audioSeconds} s)." else "; no audio was kept."
        val notes = listOfNotNull(talk.notes?.trim()?.takeIf { it.isNotEmpty() }, note).joinToString("\n")
        return Capture(
            id = id, startedAt = talk.startedAt, endedAt = endedAt, transcript = "", where = talk.where, notes = notes,
            proposals = "[]", audio = audio, resumes = talk.resumes, cutIns = talk.cutIns.size, audioSeconds = if (audio != null) talk.audioSeconds else 0,
            visibility = PrivacyPolicy.captureVisibility(talk.visibility),
        )
    }

    /** The one write the app makes into the inbox: the queue holds it when the graph cannot be reached. */
    fun write(c: Capture, status: String = NEW): QueuedWrite {
        require(status == NEW || status == REVIEW) { "Capture status written by phone must be '$NEW' or '$REVIEW', got '$status'" }
        return QueuedWrite(
            c.id, KIND, STATEMENT,
            JsonObject(mapOf(
                "id" to JsonPrimitive(c.id),
                "status" to JsonPrimitive(status),
                "started" to JsonPrimitive(c.startedAt),
                "ended" to JsonPrimitive(c.endedAt),
                "transcript" to JsonPrimitive(c.transcript),
                "where" to JsonPrimitive(c.where),
                "notes" to (c.notes?.let { JsonPrimitive(it) } ?: JsonNull),
                "proposals" to JsonPrimitive(c.proposals),
                "audio" to (c.audio?.let { JsonPrimitive(it) } ?: JsonNull),
                "resumes" to JsonPrimitive(c.resumes),
                "cutIns" to JsonPrimitive(c.cutIns),
                "audioSeconds" to JsonPrimitive(c.audioSeconds),
                "visibility" to JsonPrimitive(PrivacyPolicy.captureVisibility(c.visibility)),
            )),
            c.endedAt,
        )
    }

    /** 140/1.1 Queueable write transitioning a held `'review'` Capture to `'new'`, `'filed'`, or `'discarded'`. */
    fun setStatusWrite(captureId: String, status: String, atMs: Long): QueuedWrite {
        require(status in setOf(NEW, FILED, DISCARDED)) { "Invalid review capture transition: '$status'" }
        return QueuedWrite(
            "capture-status:$captureId",
            STATUS_KIND,
            SET_STATUS_STATEMENT,
            JsonObject(mapOf(
                "id" to JsonPrimitive(captureId),
                "status" to JsonPrimitive(status),
                "at" to JsonPrimitive(atMs),
            )),
            atMs,
        )
    }

    /** The queue's kind for a Capture. */
    const val KIND = "capture"

    /** 140/1.1 The queue's kind for transitioning a held `'review'` Capture. */
    const val STATUS_KIND = "capture-status"

    /** About two hours of talk; a longer one is cut at the end rather than refused. */
    const val MAX_TRANSCRIPT_CHARS = 120_000
}
