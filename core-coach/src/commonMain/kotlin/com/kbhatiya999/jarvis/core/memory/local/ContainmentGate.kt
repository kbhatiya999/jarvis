package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.domain.Containment

/**
 * 145/40.57 Single phone-side gate built on [Containment] (D-127, docs/design-v2/14-revolution.md "Inside, and put off").
 *
 * Used by lists, picks, nudges, plans, the letter/note, and ring-time alarms so every surface agrees on whether an item
 * inside a put-off or closed ancestor goes quiet or still reaches the person.
 *
 * Fail-open: if the item or its ancestors are not in the phone's catalogue copy, returns [Containment.State.Live] with
 * `show = true`.
 */
object ContainmentGate {

    fun toNode(entry: CatalogueEntry): Containment.Node {
        val hasDate = entry.dueMs != null || entry.startsMs != null
        val kind = entry.dueKind?.trim()?.lowercase()
        val dateFixed: Boolean? = when {
            "Appointment" in entry.kinds -> true
            kind == "hard" -> true
            kind == "soft" -> false
            else -> null // cannot tell -> fail open (still rings if hasDate)
        }
        return Containment.Node(
            id = entry.id,
            title = entry.title,
            kinds = entry.kinds.toSet(),
            status = entry.status,
            waitingOn = entry.waitingOn,
            wakeAtMs = entry.wakeAtMs,
            archived = entry.archived,
            homeId = entry.homeId,
            servesId = entry.servesId,
            visibility = entry.visibility,
            isBill = entry.isBill,
            dueKind = entry.dueKind,
            hasDate = hasDate,
            dateFixed = dateFixed,
        )
    }

    /** Check [entry] against [byId] (which should include archived/closed entries so closed ancestors are seen). */
    fun check(
        entry: CatalogueEntry,
        byId: Map<String, CatalogueEntry>,
        nowMs: Long,
        textHint: String = "",
    ): Containment.Decision {
        if (byId.isEmpty()) return LIVE
        val node = toNode(entry)
        return Containment.decide(
            node = node,
            lookup = { id -> byId[id]?.let(::toNode) },
            nowMs = nowMs,
            textHint = textHint,
        )
    }

    /**
     * Check an item by [id] against [byId]. Fail-open when [id] is null, blank, or missing from [byId].
     */
    fun checkById(
        id: String?,
        byId: Map<String, CatalogueEntry>,
        nowMs: Long,
        textHint: String = "",
    ): Containment.Decision {
        if (id.isNullOrBlank() || byId.isEmpty()) return LIVE
        val entry = byId[id] ?: return LIVE
        return check(entry, byId, nowMs, textHint)
    }

    /**
     * Check a list of [CatalogueEntry] items directly against [catalogue].
     */
    fun filter(
        entries: List<CatalogueEntry>,
        catalogue: List<CatalogueEntry>,
        nowMs: Long,
    ): List<CatalogueEntry> {
        if (catalogue.isEmpty() || entries.isEmpty()) return entries
        val byId = catalogue.associateBy { it.id }
        return entries.filter { check(it, byId, nowMs).show }
    }

    /**
     * Format a display/ringing line with "(inside X, put off)" or "(inside X, finished/dropped)" when applicable.
     */
    fun withContext(text: String, decision: Containment.Decision): String =
        Containment.withContext(text, decision.state)

    /**
     * True when [entry] was put off on its own (distinct from inheriting a parent's hold or matching a legacy
     * parent cascade with the same `wakeAtMs`).
     */
    fun isSelfPaused(entry: CatalogueEntry, nowMs: Long): Boolean {
        if (entry.status?.trim()?.lowercase() != "waiting") return false
        if (entry.waitingOn?.trim()?.lowercase() != "paused") return false
        val wake = entry.wakeAtMs
        return wake == null || wake > nowMs
    }

    /**
     * True when a child currently marked `waiting`/`paused` should still be evaluated for exceptions (e.g. legacy
     * cascade-paused children whose own pause came from a parent).
     */
    fun isLegacyPausedException(
        entry: CatalogueEntry,
        byId: Map<String, CatalogueEntry>,
        nowMs: Long,
        textHint: String = "",
    ): Boolean {
        if (entry.status?.trim()?.lowercase() != "waiting") return false
        if (entry.waitingOn?.trim()?.lowercase() != "paused") return false
        val wake = entry.wakeAtMs ?: return false
        val node = toNode(entry)
        val state = Containment.stateOf(node, { id -> byId[id]?.let(::toNode) }, nowMs)
        return state is Containment.State.Held &&
            state.untilMs == wake &&
            Containment.exceptionReason(node, textHint) != null
    }

    private val LIVE = Containment.Decision(
        state = Containment.State.Live,
        show = true,
        exceptionReason = null,
        ringSuffix = "",
    )
}
