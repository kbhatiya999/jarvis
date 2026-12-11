package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Plan 59: Ad-style impression & cooldown pacer for [AttentionItem]s stored locally in [MemorySettings]
 * under `"attention_pacer"` (zero Neo4j writes).
 */
object AttentionPacer {
    const val MAX_ENTRIES = 100
    const val KEEP_MS = 120 * 86_400_000L
    const val ANTI_REPEAT_PENALTY = 30
    const val IMMINENT_MS = 2 * 3_600_000L
    /** 70/3 Hard / "ready by" cutoffs with 0–45 min remaining enter the cutoff-proximity fast-lane. */
    const val FAST_LANE_MS = 45 * 60_000L
    const val COOLDOWN_FIRST_MS = 6 * 3_600_000L
    const val COOLDOWN_NEXT_MS = 24 * 3_600_000L
    const val SHORT_RETRY_MS = 15 * 60_000L

    data class Record(
        val key: String,
        val kind: String,
        val impressions: Int = 0,
        val consecutiveIgnores: Int = 0,
        val lastShownAtMs: Long = 0L,
        val cooldownUntilMs: Long = 0L,
        val convertedAtMs: Long = 0L,
        val retryAtMs: Long = 0L,
        val dueAtMs: Long = 0L,
        val nextNudgeAtMs: Long = 0L,
    )

    class Store(
        val records: List<Record> = emptyList(),
        val lastShownKey: String? = null,
    ) {
        fun get(key: String): Record? = records.firstOrNull { it.key == key }

        fun put(r: Record, newLastShownKey: String? = lastShownKey): Store =
            Store(records.filterNot { it.key == r.key } + r, newLastShownKey)

        fun prune(now: Long): Store = Store(
            records = records
                .filter { now - maxOf(it.lastShownAtMs, it.convertedAtMs) <= KEEP_MS }
                .sortedByDescending { maxOf(it.lastShownAtMs, it.convertedAtMs) }
                .take(MAX_ENTRIES),
            lastShownKey = lastShownKey,
        )

        fun encode(): String = buildJsonObject {
            if (!lastShownKey.isNullOrBlank()) put("last", lastShownKey)
            put("records", JsonArray(records.map { r ->
                buildJsonObject {
                    put("k", r.key)
                    put("t", r.kind)
                    if (r.impressions > 0) put("i", r.impressions)
                    if (r.consecutiveIgnores > 0) put("g", r.consecutiveIgnores)
                    if (r.lastShownAtMs > 0) put("s", r.lastShownAtMs)
                    if (r.cooldownUntilMs > 0) put("c", r.cooldownUntilMs)
                    if (r.convertedAtMs > 0) put("v", r.convertedAtMs)
                    if (r.retryAtMs > 0) put("r", r.retryAtMs)
                    if (r.dueAtMs > 0) put("d", r.dueAtMs)
                    if (r.nextNudgeAtMs > 0) put("n", r.nextNudgeAtMs)
                }
            }))
        }.toString()

        companion object {
            fun decode(raw: String?): Store {
                if (raw.isNullOrBlank()) return Store()
                return try {
                    val o = Json.parseToJsonElement(raw) as? JsonObject ?: return Store()
                    val last = (o["last"] as? JsonPrimitive)?.contentOrNull
                    val recs = (o["records"] as? JsonArray).orEmpty().mapNotNull { el ->
                        val ro = el as? JsonObject ?: return@mapNotNull null
                        val key = (ro["k"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                        val kind = (ro["t"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                        Record(
                            key = key,
                            kind = kind,
                            impressions = (ro["i"] as? JsonPrimitive)?.intOrNull ?: 0,
                            consecutiveIgnores = (ro["g"] as? JsonPrimitive)?.intOrNull ?: 0,
                            lastShownAtMs = (ro["s"] as? JsonPrimitive)?.longOrNull ?: 0L,
                            cooldownUntilMs = (ro["c"] as? JsonPrimitive)?.longOrNull ?: 0L,
                            convertedAtMs = (ro["v"] as? JsonPrimitive)?.longOrNull ?: 0L,
                            retryAtMs = (ro["r"] as? JsonPrimitive)?.longOrNull ?: 0L,
                            dueAtMs = (ro["d"] as? JsonPrimitive)?.longOrNull ?: 0L,
                            nextNudgeAtMs = (ro["n"] as? JsonPrimitive)?.longOrNull ?: 0L,
                        )
                    }
                    Store(recs, last)
                } catch (_: Exception) {
                    Store()
                }
            }
        }
    }

    fun isImminentHard(item: AttentionItem, now: Long): Boolean =
        item.kind == AttentionKind.HARD_DEADLINE_SLIPPING &&
            item.dueMs != null &&
            item.dueMs - now < IMMINENT_MS

    /** 70/3 True when an active hard / "ready by" cutoff has 0 to 45 min remaining before cutoff. */
    fun isFastLaneCutoff(item: AttentionItem, now: Long): Boolean =
        item.kind == AttentionKind.HARD_DEADLINE_SLIPPING &&
            item.dueMs != null &&
            item.dueMs >= now &&
            item.dueMs - now <= FAST_LANE_MS

    /** Computes dynamic urgency burst spacing (5m or 10m inside 45m fast-lane; else kind default). */
    fun effectiveSpacingMs(item: AttentionItem, now: Long): Long =
        if (isFastLaneCutoff(item, now)) ReminderFollowUp.cadenceFor(item.dueMs!!, now).first * 60_000L
        else item.kind.burstSpacingMs

    fun isEligible(item: AttentionItem, record: Record?, now: Long): Boolean {
        if (record == null) return true
        if (record.convertedAtMs > 0L) return false
        if (record.retryAtMs > 0L) return now >= record.retryAtMs
        if (item.kind == AttentionKind.TRANSITION && record.impressions >= 1) return false
        val spacingMs = effectiveSpacingMs(item, now)
        if (isFastLaneCutoff(item, now)) {
            return record.lastShownAtMs <= 0L || now - record.lastShownAtMs >= spacingMs
        }
        if (record.lastShownAtMs > 0L && now - record.lastShownAtMs < spacingMs) return false
        if (isImminentHard(item, now)) return true
        return now >= record.cooldownUntilMs
    }

    fun eligible(items: List<AttentionItem>, store: Store, now: Long): List<AttentionItem> =
        items.filter { isEligible(it, store.get(it.key), now) }

    fun nextEligibleAt(items: List<AttentionItem>, store: Store, now: Long): Long? {
        var best: Long? = null
        for (item in items) {
            val rec = store.get(item.key)
            if (rec != null && rec.convertedAtMs > 0L) continue
            val at = if (rec == null) {
                now
            } else if (rec.retryAtMs > 0L) {
                maxOf(now, rec.retryAtMs)
            } else {
                val spacingMs = effectiveSpacingMs(item, now)
                val spacingAt = if (rec.lastShownAtMs > 0L) rec.lastShownAtMs + spacingMs else now
                val cooldownAt = if (isFastLaneCutoff(item, now) || isImminentHard(item, now)) 0L else rec.cooldownUntilMs
                maxOf(now, spacingAt, cooldownAt)
            }
            if (best == null || at < best) best = at
        }
        return best
    }

    fun pick(items: List<AttentionItem>, store: Store, now: Long): AttentionItem? {
        val pool = eligible(items, store, now)
        if (pool.isEmpty()) return null
        fun score(it: AttentionItem): Int {
            val repeatPenalty = if (pool.size > 1 && it.key == store.lastShownKey && !isImminentHard(it, now)) ANTI_REPEAT_PENALTY else 0
            return it.weight - repeatPenalty
        }
        return pool.maxWithOrNull(
            compareBy<AttentionItem> { score(it) }
                .thenBy { it.weight }
                .thenByDescending { it.dueMs == null }
                .thenBy { -(it.dueMs ?: Long.MAX_VALUE) }
                .thenBy { it.key },
        )
    }

    fun onShown(store: Store, item: AttentionItem, now: Long): Store {
        val cur = store.get(item.key) ?: Record(item.key, item.kind.name)
        val shifted = (cur.dueAtMs != 0L && cur.dueAtMs != (item.dueMs ?: 0L)) ||
            (cur.nextNudgeAtMs != 0L && cur.nextNudgeAtMs != (item.nextNudgeMs ?: 0L))
        val resetForImminent = isImminentHard(item, now) || shifted
        val next = cur.copy(
            impressions = if (shifted) 1 else cur.impressions + 1,
            consecutiveIgnores = if (resetForImminent) 0 else cur.consecutiveIgnores,
            cooldownUntilMs = if (resetForImminent) 0L else cur.cooldownUntilMs,
            lastShownAtMs = now,
            retryAtMs = 0L,
            dueAtMs = item.dueMs ?: 0L,
            nextNudgeAtMs = item.nextNudgeMs ?: 0L,
        )
        return store.put(next, newLastShownKey = item.key).prune(now)
    }

    /**
     * Quick Win Patch: Fingerprints `due_at` & `next_nudge_at` per deadline item on sync; when
     * `PhoneSync` shifts a deadline or `next_nudge_at` forward, stale ignores/cooldowns/conversions reset cleanly.
     */
    fun syncDeadlines(
        store: Store,
        deadlines: List<com.kbhatiya999.jarvis.core.memory.local.WorkingSet.Deadline>,
        now: Long,
    ): Store {
        if (deadlines.isEmpty() || store.records.isEmpty()) return store
        val byId = deadlines.associateBy { it.id }
        var changed = false
        val updated = store.records.map { r ->
            if (r.kind != AttentionKind.HARD_DEADLINE_SLIPPING.name) return@map r
            val id = r.key.substringBefore(':')
            val d = byId[id] ?: return@map r
            val newDue = d.dueMs ?: 0L
            val newNudge = d.nextNudgeMs ?: 0L
            val shifted = (r.dueAtMs != 0L && r.dueAtMs != newDue) || (r.nextNudgeAtMs != 0L && r.nextNudgeAtMs != newNudge)
            if (shifted) {
                changed = true
                r.copy(
                    impressions = 0,
                    consecutiveIgnores = 0,
                    cooldownUntilMs = 0L,
                    convertedAtMs = 0L,
                    retryAtMs = 0L,
                    dueAtMs = newDue,
                    nextNudgeAtMs = newNudge,
                )
            } else if (r.dueAtMs == 0L && newDue != 0L || r.nextNudgeAtMs == 0L && newNudge != 0L) {
                changed = true
                r.copy(dueAtMs = newDue, nextNudgeAtMs = newNudge)
            } else {
                r
            }
        }
        return if (changed) Store(updated, store.lastShownKey).prune(now) else store
    }

    fun onConverted(store: Store, key: String, now: Long): Store {
        val cur = store.get(key) ?: Record(key, key.substringAfterLast(':', ""))
        val next = cur.copy(
            consecutiveIgnores = 0,
            cooldownUntilMs = 0L,
            convertedAtMs = now,
            retryAtMs = 0L,
        )
        return store.put(next).prune(now)
    }

    /** User engaged/answered, but no write or Gemini dispatch ran (e.g., mic timeout/noise): do NOT mark converted and do NOT increment ignores; schedule short retry. */
    fun onEngagedWithoutAction(store: Store, key: String, kind: AttentionKind, now: Long): Store {
        val cur = store.get(key) ?: Record(key, kind.name)
        val next = cur.copy(
            retryAtMs = now + SHORT_RETRY_MS,
        )
        return store.put(next).prune(now)
    }

    fun onIgnored(store: Store, key: String, kind: AttentionKind, now: Long): Store {
        val cur = store.get(key) ?: Record(key, kind.name)
        val ignores = cur.consecutiveIgnores + 1
        val cooldown = when {
            ignores < kind.burstLimit -> 0L
            ignores == kind.burstLimit -> now + COOLDOWN_FIRST_MS
            else -> now + COOLDOWN_NEXT_MS
        }
        val next = cur.copy(
            consecutiveIgnores = ignores,
            cooldownUntilMs = cooldown,
            retryAtMs = 0L,
        )
        return store.put(next).prune(now)
    }
}
