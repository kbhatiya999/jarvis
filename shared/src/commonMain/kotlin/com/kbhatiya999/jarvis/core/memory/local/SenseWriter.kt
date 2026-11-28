package com.kbhatiya999.jarvis.core.memory.local

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the phone notices at a moment, in coarse terms: never a raw log, never where the person is. */
data class SenseSnapshot(
    val call: Boolean = false,
    val doNotDisturb: Boolean = false,
    /** When the screen went off, or null while it is on. */
    val screenOffSince: Long? = null,
    /** Hour of day (0-23) in the person's time zone. */
    val hour: Int = 12,
)

/** A slot's value as the phone last wrote it, so it writes again only on a real change. */
data class SenseMark(val value: String?, val at: Long)

/**
 * Turns what the phone notices into the graph's State slots (06-para-schema.md: seven singletons, each with a value and a mandatory expiry; an
 * overwritten value is archived as an observation Event). Coarse on purpose: `activity` "on a call", `focus` "do not disturb", `day_mode`
 * "asleep" (a long screen-off at night). Both Jarvises read them; raw signals stay on the phone.
 */
object SenseWriter {
    const val MIN_GAP_MS = 15 * 60_000L

    /** What each slot should say now (null clears it) and until when. */
    fun desired(s: SenseSnapshot, now: Long): Map<String, Pair<String?, Long?>> {
        val asleep = s.screenOffSince != null && now - s.screenOffSince >= 90 * 60_000L && (s.hour >= 22 || s.hour < 9)
        return mapOf(
            "activity" to (if (s.call) "on a call" to now + 30 * 60_000L else null to null),
            "focus" to (if (s.doNotDisturb) "do not disturb" to now + 2 * 3_600_000L else null to null),
            "day_mode" to (if (asleep) "asleep" to now + 3 * 3_600_000L else null to null),
        )
    }

    /**
     * The writes to make now: a slot whose value changed since the phone last wrote it, and not sooner than [MIN_GAP_MS] after its last write (a
     * flapping signal writes once). Clearing a value the phone set is always allowed, so a stale "on a call" never lingers.
     */
    fun plan(s: SenseSnapshot, last: Map<String, SenseMark>, now: Long, newId: () -> String): List<Pair<String, QueuedWrite>> =
        desired(s, now).mapNotNull { (slot, want) ->
            val (value, until) = want
            val before = last[slot]
            if (before?.value == value) return@mapNotNull null
            if (before == null && value == null) return@mapNotNull null // nothing set, nothing to clear
            if (value != null && before != null && now - before.at < MIN_GAP_MS) return@mapNotNull null
            slot to write(slot, value, until, now, newId())
        }

    const val STATEMENT = "MATCH (s:State {slot: \$slot}) " +
        "FOREACH (_ IN CASE WHEN s.value IS NOT NULL AND s.value <> coalesce(\$value, '') THEN [1] ELSE [] END | " +
        "CREATE (:Event {id: \$obs, type: 'observation', title: 'was ' + s.value, slot: \$slot, value: s.value, ended_at: datetime({epochMillis: \$now}), " +
        "at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), visibility: 'normal', by: 'phone'})) " +
        "SET s.value = \$value, s.expires_at = CASE WHEN \$value IS NULL THEN null ELSE datetime({epochMillis: \$until}) END, " +
        "s.updated_at = datetime({epochMillis: \$now}), s.by = 'phone' RETURN s.slot AS id"

    fun write(slot: String, value: String?, until: Long?, now: Long, obsId: String) = QueuedWrite(
        "state:$slot:$now", "state", STATEMENT,
        JsonObject(mapOf(
            "slot" to JsonPrimitive(slot), "value" to (value?.let { JsonPrimitive(it) } ?: JsonNull),
            "until" to (until?.let { JsonPrimitive(it) } ?: JsonNull), "now" to JsonPrimitive(now), "obs" to JsonPrimitive(obsId),
        )),
        now,
    )
}
