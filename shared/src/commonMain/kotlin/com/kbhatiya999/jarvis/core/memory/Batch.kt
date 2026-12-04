package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Decision

/**
 * 30/3.3 What is due together is one brief. Candidates due within a window ([Rules.windowMs]), or found by one wake, are decided one by one by the gate and then become ONE talk (one model run that sees
 * them all): at most [Rules.maxSpoken] items are spoken, most urgent first; the rest that earned a voice are offered, not read out; what the gate sent to the digest is only kept.
 */
object Batch {
    const val DEFAULT_WINDOW_MS = 20 * 60_000L
    const val DEFAULT_MAX_SPOKEN = 3

    /** The two settings: how far ahead of the wake things that are due still join it ([windowMs], 0 = only what is due now) and how many items are spoken ([maxSpoken]). */
    data class Rules(val windowMs: Long = DEFAULT_WINDOW_MS, val maxSpoken: Int = DEFAULT_MAX_SPOKEN)

    /**
     * What a wake does with its candidates once the gate has decided each. [channel] is how the talk reaches the person (null: there is no talk, no model is asked). [spoken] and [offered] are items;
     * [rhythm] is the look or rhythm candidate (the first look of the day, the evening look-back, a plain look) when it was admitted: it opens a talk but is not an item. [digested] are the items the gate kept
     * for the digest, [refused] the reasons of everything that was refused or kept, for the log.
     */
    data class Assembly(
        val channel: Channel?, val spoken: List<Candidate>, val offered: List<Candidate>, val rhythm: Candidate?, val digested: List<Candidate>, val refused: List<String>,
    ) {
        /** One line for the log: what is spoken and offered, or why nothing is. */
        fun summary(): String = when {
            channel == null -> if (refused.isEmpty()) "nothing to raise" else refused.joinToString("; ")
            else -> "${spoken.size} spoken" + (if (offered.isNotEmpty()) ", ${offered.size} offered" else "") + (if (digested.isNotEmpty()) ", ${digested.size} to the digest" else "") + " by ${channel.name.lowercase()}"
        }
    }

    /** Most urgent first; among equals the nearest time, then the title, so the order never flickers (the same rule as [Urgency.order]). */
    fun order(items: List<Candidate>): List<Candidate> = items.sortedWith(compareByDescending<Candidate> { it.urgency }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title }.thenBy { it.id })

    private fun isItem(c: Candidate) = c.origin.kind == SpeakPolicy.Kind.ITEM || c.origin.kind == SpeakPolicy.Kind.RETRY

    /** Assembles one wake from the gate's [decided] candidates. A talk is by voice when any item earned one, else by a quiet notification when any did; otherwise there is none. */
    fun assemble(decided: List<Pair<Candidate, Decision>>, rules: Rules): Assembly {
        val admitted = decided.filter { it.second.interrupts }
        val channel = when {
            admitted.any { it.second is Decision.Speak } -> Channel.VOICE
            admitted.any { it.second is Decision.Notify } -> Channel.NOTIFY
            else -> null
        }
        val refused = decided.filter { !it.second.interrupts }.map { "${it.first.title.ifBlank { it.first.id }}: ${it.second.reason}" }
        val digested = decided.filter { it.second is Decision.Digest && isItem(it.first) }.map { it.first }
        if (channel == null) return Assembly(null, emptyList(), emptyList(), null, digested, refused)
        val onChannel = admitted.filter { it.second.channel == channel }.map { it.first }
        val items = order(onChannel.filter(::isItem))
        val leftOver = admitted.filter { it.second.channel != channel }.map { it.first }.filter(::isItem)
        return Assembly(channel, items.take(rules.maxSpoken.coerceAtLeast(1)), items.drop(rules.maxSpoken.coerceAtLeast(1)) + leftOver, onChannel.firstOrNull { !isItem(it) }, digested, refused)
    }
}
