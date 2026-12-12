package com.kbhatiya999.jarvis.core.memory.local

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The app's own writes to the profile (`Person {id:'me'}`). Only ever fills a gap: a value the person or a skill already set is left alone.
 */
object ProfileWrites {
    /** Sets the timezone only when the profile has none. Returns the profile's id whenever the profile exists, so the outbox counts it as sent. */
    const val TIMEZONE_STATEMENT = "MATCH (p:Person {id: 'me'}) " +
        "FOREACH (_ IN CASE WHEN p.timezone IS NULL OR p.timezone = '' THEN [1] ELSE [] END | " +
        "SET p.timezone = \$tz, p.updated_at = datetime({epochMillis: \$now}), p.by = 'phone') RETURN p.id AS id"

    fun timezone(zone: String, now: Long) = QueuedWrite(
        "profile:timezone", "profile", TIMEZONE_STATEMENT,
        JsonObject(mapOf("tz" to JsonPrimitive(zone), "now" to JsonPrimitive(now))), now,
    )
}
