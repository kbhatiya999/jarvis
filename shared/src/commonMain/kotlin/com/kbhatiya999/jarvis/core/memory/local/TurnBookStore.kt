package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.domain.Turn
import com.kbhatiya999.jarvis.domain.TurnBookPort
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 148/3.1 [TurnBookPort] as one private JSON file on the phone (never sent anywhere, not backed up).
 * Callers that write from more than one thread must serialise their calls.
 */
class TurnBookStore(private val platform: Platform) : TurnBookPort {
    override fun all(): List<Turn> = read().orEmpty()

    override fun put(turn: Turn): Boolean {
        val now = read() ?: run {
            // a damaged file is copied aside before anything is written over it
            platform.readFile(FILE)?.let { platform.appendFile(DAMAGED_FILE, it + "\n") }
            emptyList()
        }
        val next = if (now.any { it.id == turn.id }) now.map { if (it.id == turn.id) turn else it } else now + turn
        return write(next)
    }

    /** Null when the file is there but cannot be read. */
    private fun read(): List<Turn>? {
        val raw = platform.readFile(FILE) ?: return emptyList()
        return try {
            (Json.parseToJsonElement(raw) as JsonArray).mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun str(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
                Turn(
                    id = str("id") ?: return@mapNotNull null,
                    atMs = (o["atMs"] as? JsonPrimitive)?.longOrNull ?: 0L,
                    thing = str("thing").orEmpty(),
                    kind = Turn.Kind.entries.firstOrNull { it.name == str("kind") } ?: return@mapNotNull null,
                    state = Turn.State.entries.firstOrNull { it.name == str("state") } ?: return@mapNotNull null,
                    reply = str("reply").orEmpty(),
                    name = str("name") ?: "that",
                    untilIso = str("until"),
                    dayIso = str("day"),
                    detail = str("detail"),
                    sinceIso = str("since"),
                    addedId = str("added"),
                    seen = str("seen") == "true",
                    onIso = str("on"),
                    reminderId = str("reminder"),
                    reminderAtMs = (o["reminderAt"] as? JsonPrimitive)?.longOrNull,
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun write(turns: List<Turn>): Boolean = try {
        val json = JsonArray(
            turns.map { t ->
                JsonObject(
                    buildMap {
                        put("id", JsonPrimitive(t.id))
                        put("atMs", JsonPrimitive(t.atMs))
                        put("thing", JsonPrimitive(t.thing))
                        put("kind", JsonPrimitive(t.kind.name))
                        put("state", JsonPrimitive(t.state.name))
                        put("reply", JsonPrimitive(t.reply))
                        put("name", JsonPrimitive(t.name))
                        t.untilIso?.let { put("until", JsonPrimitive(it)) }
                        t.dayIso?.let { put("day", JsonPrimitive(it)) }
                        t.detail?.let { put("detail", JsonPrimitive(it)) }
                        t.sinceIso?.let { put("since", JsonPrimitive(it)) }
                        t.addedId?.let { put("added", JsonPrimitive(it)) }
                        if (t.seen) put("seen", JsonPrimitive("true"))
                        t.onIso?.let { put("on", JsonPrimitive(it)) }
                        t.reminderId?.let { put("reminder", JsonPrimitive(it)) }
                        t.reminderAtMs?.let { put("reminderAt", JsonPrimitive(it)) }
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
        const val FILE = "turn-book.json"
        const val DAMAGED_FILE = "turn-book.damaged"
    }
}
