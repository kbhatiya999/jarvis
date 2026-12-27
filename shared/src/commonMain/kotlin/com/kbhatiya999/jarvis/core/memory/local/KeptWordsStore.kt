package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.domain.KeptWord
import com.kbhatiya999.jarvis.domain.KeptWordsPort
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 148/1.1 [KeptWordsPort] as one private JSON file on the phone (never sent anywhere, not backed up).
 * Callers that write from more than one thread must serialise their calls.
 */
class KeptWordsStore(private val platform: Platform) : KeptWordsPort {
    override fun all(): List<KeptWord> = read().orEmpty()

    override fun keep(word: KeptWord): Boolean {
        val now = readOrSetAside()
        val next = if (now.any { it.id == word.id }) now.map { if (it.id == word.id) word else it } else now + word
        return write(next)
    }

    override fun remove(id: String): KeptWord? {
        val now = read() ?: return null
        val gone = now.firstOrNull { it.id == id } ?: return null
        return if (write(now - gone)) gone else null
    }

    /** Null when the file is there but cannot be read. */
    private fun read(): List<KeptWord>? {
        val raw = platform.readFile(FILE) ?: return emptyList()
        return try {
            (Json.parseToJsonElement(raw) as JsonArray).mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun str(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
                KeptWord(
                    id = str("id") ?: return@mapNotNull null,
                    atMs = (o["atMs"] as? JsonPrimitive)?.longOrNull ?: 0L,
                    text = str("text").orEmpty(),
                    recording = str("recording"),
                    about = str("about"),
                    sent = str("sent") == "true",
                    thing = str("thing"),
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /** A damaged file is copied aside before anything is written over it, so no sentence is thrown away. */
    private fun readOrSetAside(): List<KeptWord> = read() ?: run {
        platform.readFile(FILE)?.let { platform.appendFile(DAMAGED_FILE, it + "\n") }
        emptyList()
    }

    private fun write(words: List<KeptWord>): Boolean = try {
        val json = JsonArray(
            words.map { w ->
                JsonObject(
                    buildMap {
                        put("id", JsonPrimitive(w.id))
                        put("atMs", JsonPrimitive(w.atMs))
                        put("text", JsonPrimitive(w.text))
                        w.recording?.let { put("recording", JsonPrimitive(it)) }
                        w.about?.let { put("about", JsonPrimitive(it)) }
                        if (w.sent) put("sent", JsonPrimitive("true"))
                        w.thing?.let { put("thing", JsonPrimitive(it)) }
                    },
                )
            },
        )
        platform.writeFile(FILE, json.toString())
        true
    } catch (_: Exception) {
        false
    }

    companion object {
        const val FILE = "kept-words.json"
        const val DAMAGED_FILE = "kept-words.damaged"
    }
}
