package com.kbhatiya999.jarvis.core

/**
 * A stretch of the day, in whole hours: from [from] (inclusive) to [to] (exclusive), local time. [to] before [from] runs through midnight
 * (23 to 7 is 11 pm until 7 am; 18 to 0 is 6 pm until midnight). [from] equal to [to] is empty: it covers nothing, so a half-edited range never
 * silences the whole day.
 */
data class HourRange(val from: Int, val to: Int) {
    val isEmpty get() = from == to

    operator fun contains(hour: Int) = when {
        isEmpty -> false
        from < to -> hour in from until to
        else -> hour >= from || hour < to
    }

    /** "11 pm to 7 am". */
    fun label() = "${hourLabel(from)} to ${hourLabel(to)}"

    companion object {
        /** Hours are whole and 0 to 23 (24 reads as midnight). */
        fun of(from: Int, to: Int) = HourRange(from.mod(24), to.mod(24))

        /** What a person has before choosing: 11 pm to 7 am, the range quiet hours always were. */
        val NIGHT = HourRange(23, 7)

        fun hourLabel(h: Int): String = when (val x = h.mod(24)) {
            0 -> "midnight"
            12 -> "noon"
            in 1..11 -> "$x am"
            else -> "${x - 12} pm"
        }

        /** Stored form: "23-7;13-14". An empty list is "-" (nothing quiet) so it differs from "never chosen". */
        fun format(ranges: List<HourRange>): String = if (ranges.isEmpty()) "-" else ranges.joinToString(";") { "${it.from}-${it.to}" }

        /** The list stored by [format], or null when [text] is null or damaged. Out-of-range hours are wrapped, not trusted. */
        fun parse(text: String?): List<HourRange>? {
            if (text == null) return null
            if (text == "-") return emptyList()
            val out = text.split(';').map { part ->
                val (a, b) = part.split('-').takeIf { it.size == 2 } ?: return null
                of(a.trim().toIntOrNull() ?: return null, b.trim().toIntOrNull() ?: return null)
            }
            return out
        }

        /** Whether [hour] falls in any of [ranges]. */
        fun anyContains(ranges: List<HourRange>, hour: Int) = ranges.any { hour in it }

        /** "11 pm to 7 am, 1 pm to 2 pm", or "no quiet hours". Empty ranges are left out. */
        fun describe(ranges: List<HourRange>): String =
            ranges.filterNot { it.isEmpty }.joinToString(", ") { it.label() }.ifEmpty { "no quiet hours" }
    }
}
