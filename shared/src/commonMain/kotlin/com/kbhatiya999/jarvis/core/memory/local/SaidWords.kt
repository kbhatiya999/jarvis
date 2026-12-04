package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.memory.MemoryConvert
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random

/**
 * The raw words the phone captures itself, so nothing said to Jarvis is lost even when the model or the network fails: an Event of type said,
 * written by the app (`by: 'phone'`) before any model runs. The model then files what it derives FROM it. A message that looks like a secret is
 * never written: it becomes "[secret withheld]", as the skill's rule says.
 */
object SaidWords {
    /** A random UUID (version 4), made on the phone, so a retried write is recognised as the same one. */
    fun newId(random: Random = Random.Default): String {
        val b = ByteArray(16).also { random.nextBytes(it) }
        b[6] = ((b[6].toInt() and 0x0f) or 0x40).toByte()
        b[8] = ((b[8].toInt() and 0x3f) or 0x80).toByte()
        val h = b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        return "${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20)}"
    }

    const val STATEMENT = "MERGE (e:Event {id: \$id}) ON CREATE SET e.type = 'said', e.title = \$text, e.at = datetime({epochMillis: \$at}), " +
        "e.created_at = datetime({epochMillis: \$at}), e.visibility = 'normal', e.by = 'phone', e.channel = \$channel RETURN e.id AS id"

    /** The write for [text] said at [atMillis] through [channel] (text, voice, notification). */
    fun said(id: String, text: String, atMillis: Long, channel: String): QueuedWrite {
        val words = if (MemoryConvert.secretShaped(text)) MemoryConvert.REDACTED else text.trim().take(MAX_CHARS)
        return QueuedWrite(
            id, "words", STATEMENT,
            JsonObject(mapOf("id" to JsonPrimitive(id), "text" to JsonPrimitive(words), "at" to JsonPrimitive(atMillis), "channel" to JsonPrimitive(channel))),
            atMillis,
        )
    }

    private const val MAX_CHARS = 4000
}
