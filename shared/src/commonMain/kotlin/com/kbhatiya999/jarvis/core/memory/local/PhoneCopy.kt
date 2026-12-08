package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Platform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * 21/2.1 The base of the phone's own copy: what the real records said, as one read returned it ([row]), with when and from which database it was read, the timezone, and the
 * `PhoneSync.version` Gemini had last written then ([syncVersion], null before Gemini ever synced). Graph-owned: replaced whole by every read, never edited by the phone. What the phone
 * changed since is in the change log ([PhoneChangeLog]); the view the screens use is [Overlay.apply] of the two.
 */
data class PhoneCopy(
    val row: Map<String, JsonElement>,
    val readAt: Long,
    val connection: String,
    val tz: String,
    val syncVersion: Long? = null,
    val maxUpdatedMs: Long? = null,
) {
    /** The working set this base holds (without the phone's changes). */
    fun toWorkingSet(): WorkingSet = WorkingSetReader.fromRow(row, readAt, connection, tz)
}

/** Keeps the base in `phone_copy.json`. 21/2.3: the file of the earlier cache, `working_set.json`, is read once as the base and then deleted. */
class PhoneCopyStore(private val platform: Platform) {
    fun load(): PhoneCopy? = loadOwn() ?: migrate()

    private fun loadOwn(): PhoneCopy? = try {
        val o = Json.parseToJsonElement(platform.readFile(FILE) ?: return null) as? JsonObject ?: return null
        PhoneCopy((o["row"] as? JsonObject) ?: return null, o.long("readAt") ?: 0L, o.str("connection").orEmpty(), o.str("tz") ?: "UTC", o.long("syncVersion"), o.long("maxUpdatedMs"))
    } catch (e: Exception) {
        null
    }

    /** The earlier cache becomes the base once, and its file goes. */
    private fun migrate(): PhoneCopy? {
        val old = platform.readFile(WorkingSetStore.FILE) ?: return null
        val copy = try {
            val o = Json.parseToJsonElement(old) as? JsonObject
            val row = o?.get("row") as? JsonObject
            if (o == null || row == null) null else PhoneCopy(row, o.long("readAt") ?: 0L, o.str("connection").orEmpty(), o.str("tz") ?: "UTC")
        } catch (e: Exception) {
            null
        }
        if (copy != null) save(copy)
        platform.deleteFile(WorkingSetStore.FILE)
        return copy
    }

    fun save(c: PhoneCopy) {
        platform.writeFile(FILE, JsonObject(mapOf(
            "readAt" to JsonPrimitive(c.readAt), "connection" to JsonPrimitive(c.connection), "tz" to JsonPrimitive(c.tz),
            "syncVersion" to (c.syncVersion?.let { JsonPrimitive(it) } ?: JsonNull),
            "maxUpdatedMs" to (c.maxUpdatedMs?.let { JsonPrimitive(it) } ?: JsonNull),
            "row" to JsonObject(c.row),
        )).toString())
    }

    fun clear() { platform.deleteFile(FILE); platform.deleteFile(WorkingSetStore.FILE) }

    companion object {
        const val FILE = "phone_copy.json"
    }
}
