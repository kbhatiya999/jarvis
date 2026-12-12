package com.kbhatiya999.jarvis.core.agent

import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.KeyValueStore
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// The agent's durable memory: small, typed, versioned records kept on the phone. The goal-centric records (Goal,
// Condition, Attempt, Series) were the POC and have been removed; what remains is the storage mechanism and the
// person-model note, which the redesign builds on (see .scratch/plan-agent-redesign.md and charter.md).

/** A short fact Jarvis keeps about the user, with where it came from. Visible and editable. */
@Serializable
data class Note(val text: String, val source: String, val at: Long)

/**
 * A list of records saved as JSON with a format version: `{"v": 2, "items": [...]}`. Older versions are upgraded
 * on load by [upgrades] (from version N to N+1, on the raw JSON); unreadable data is logged and starts empty rather
 * than crashing. Unknown fields are ignored, so a newer app's data still loads in an older one.
 */
class RecordStore<T>(
    private val store: KeyValueStore,
    private val key: String,
    private val serializer: KSerializer<T>,
    private val version: Int = 1,
    private val upgrades: Map<Int, (JsonArray) -> JsonArray> = emptyMap(),
) {
    fun load(): List<T> {
        val raw = store.get(key) ?: return emptyList()
        return try {
            val root = json.parseToJsonElement(raw).jsonObject
            var v = root["v"]?.jsonPrimitive?.int ?: 1
            var items = root["items"] as? JsonArray ?: JsonArray(emptyList())
            while (v < version) {
                items = upgrades[v]?.invoke(items) ?: items
                v++
            }
            json.decodeFromJsonElement(ListSerializer(serializer), items)
        } catch (e: Exception) {
            JarvisLog.e("Agent", "couldn't read saved $key; starting empty", e)
            emptyList()
        }
    }

    fun save(items: List<T>) {
        val array: JsonElement = json.encodeToJsonElement(ListSerializer(serializer), items)
        store.set(key, JsonObject(mapOf("v" to JsonPrimitive(version), "items" to array)).toString())
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
