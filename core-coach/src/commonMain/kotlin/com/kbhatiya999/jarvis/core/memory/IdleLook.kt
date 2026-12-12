package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 30/3.4 No model when nothing changed. A regular look around asks the model what is worth raising; if the working set, the kind of moment (what the phone can do, the part of the day), the candidates and
 * the ledger are the same as at the last look that found nothing, asking again cannot find anything new: the look is skipped and the log says so. This is the fingerprint of that state.
 */
object IdleLook {
    /** The fingerprint and time of the last look that stayed silent. */
    data class Seen(val fingerprint: String, val at: Long)

    /** The part of the day, coarse on purpose: crossing from one to the next is a change. */
    fun dayPart(hour: Int): String = when (hour) {
        in 5..11 -> "morning"
        in 12..16 -> "afternoon"
        in 17..21 -> "evening"
        else -> "night"
    }

    /** What the phone could do with a talk now, as one word (30/4.1 widened it: asleep, in a meeting, locked). The defaults are the old two-argument answer. */
    fun sensesClass(canSpeak: Boolean, headphones: Boolean, asleep: Boolean = false, inUse: Boolean? = null, meeting: Boolean = false, car: Boolean = false): String = when {
        asleep -> "asleep"
        meeting -> "meeting"
        !canSpeak -> "silent"
        inUse == false && !headphones && !car -> "locked"
        headphones -> "headphones"
        else -> "speaker"
    }

    /** FNV-1a (64 bit) of [text] as 16 hex digits: short, stable and the same on every platform. */
    fun hash(text: String): String {
        var h = -0x340d631b7bdddcdbL
        for (b in text.encodeToByteArray()) { h = h xor (b.toLong() and 0xff); h *= 0x100000001b3L }
        return h.toULong().toString(16).padStart(16, '0')
    }

    /** What the working set says that a look could act on: the planned steps, the deadlines, the hurdles, the day's appointments, how things stand with the routines and the unsorted pile. Never its read time. */
    private fun worked(ws: WorkingSet?): String = if (ws == null) "none" else buildString {
        ws.intentions.forEach { append("i:").append(it.aboutId).append('@').append(it.dueMs).append(':').append(it.moveId).append(';') }
        ws.deadlines.forEach { append("d:").append(it.id).append('@').append(it.dueMs).append(':').append(it.hard).append(it.leadDays).append(it.criticality).append(';') }
        ws.hurdles.forEach { append("h:").append(it.id ?: it.title).append(';') }
        ws.appointments.forEach { append("a:").append(it.id ?: it.title).append('@').append(it.atMs).append(';') }
        (ws.routines + ws.ruleRoutines).forEach { append("r:").append(it.id).append(':').append(it.reported).append(';') }
        append("u:").append(ws.unsortedRaw).append(',').append(ws.unsortedInbox)
    }

    /** The fingerprint of a look: the working set, what could be raised ([admitted]), the kind of moment, the part of the day and today's ledger. */
    fun fingerprint(ws: WorkingSet?, admitted: List<SpeakPolicy.Candidate>, sensesClass: String, dayPart: String, ledger: Ledger, dayStartMs: Long): String =
        hash(worked(ws) + "|" + admitted.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.urgency}" } + "|$sensesClass|$dayPart|" + ledger.today(dayStartMs).joinToString(",") { "${it.key}:${it.channel.name}:${it.reaction.name}" })

    /** True when [last] was a silent look at this same state. */
    fun unchanged(last: Seen?, fingerprint: String): Boolean = last != null && last.fingerprint == fingerprint
}
