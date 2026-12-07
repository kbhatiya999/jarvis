package com.kbhatiya999.jarvis.core.memory

/**
 * 47/2.1 Short, monotonic human-friendly codes (`PROJECT-N`, `TASK-N`, `ROUTINE-N`, `APPOINTMENT-N`) for the four `:Want` execution kinds.
 * Never assigned to `Area`, `Resource`, `Obstacle`, or plain `Note`. Pure KMP.
 */
object WantCode {
    const val PROJECT = "PROJECT"
    const val TASK = "TASK"
    const val ROUTINE = "ROUTINE"
    const val APPOINTMENT = "APPOINTMENT"

    private data class Spec(val label: String, val prefix: String, val field: String)

    private val SPECS = listOf(
        Spec("Project", PROJECT, "project"),
        Spec("Task", TASK, "task"),
        Spec("Routine", ROUTINE, "routine"),
        Spec("Appointment", APPOINTMENT, "appointment"),
    )

    private val CODE_REGEX = Regex("^(PROJECT|TASK|ROUTINE|APPOINTMENT)-[1-9]\\d*$")
    private val DIGITS_REGEX = Regex("^[1-9]\\d*$")

    private val WHOLE_QUERY_REGEX = Regex(
        "^(projects?|tasks?|routines?|appointments?|appts?)(?:[-–—]\\s*|\\s+[-–—]\\s+|\\s*#\\s*|\\s*:\\s*|\\s+(?:dash|hyphen|number|no\\.?|hash|pound)\\s+|\\s+)(.+)$",
        RegexOption.IGNORE_CASE,
    )

    private const val NUMBER_WORD_TOKEN =
        "(?:one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|and)"

    private val EMBEDDED_EXPLICIT_REGEX = Regex(
        "(?:^|\\s)(projects?|tasks?|routines?|appointments?|appts?)(?:[-–—]\\s*|\\s+[-–—]\\s+|\\s*#\\s*|\\s+(?:dash|hyphen|number|no\\.?|hash|pound)\\s+)([1-9]\\d*|zero|$NUMBER_WORD_TOKEN(?:[\\s-]+$NUMBER_WORD_TOKEN)*)(?=\\s|[.,?!:;\"')\\]}]|$)",
        RegexOption.IGNORE_CASE,
    )

    private val UNITS = mapOf(
        "one" to 1L, "two" to 2L, "three" to 3L, "four" to 4L, "five" to 5L,
        "six" to 6L, "seven" to 7L, "eight" to 8L, "nine" to 9L,
    )
    private val TEENS = mapOf(
        "ten" to 10L, "eleven" to 11L, "twelve" to 12L, "thirteen" to 13L, "fourteen" to 14L,
        "fifteen" to 15L, "sixteen" to 16L, "seventeen" to 17L, "eighteen" to 18L, "nineteen" to 19L,
    )
    private val TENS = mapOf(
        "twenty" to 20L, "thirty" to 30L, "forty" to 40L, "fifty" to 50L,
        "sixty" to 60L, "seventy" to 70L, "eighty" to 80L, "ninety" to 90L,
    )

    /** Canonical code prefix for one of the 4 `:Want` execution kinds, or `null` for any other kind. */
    fun prefix(kind: String): String? = when (kind.trim().lowercase()) {
        "project" -> PROJECT
        "task" -> TASK
        "routine" -> ROUTINE
        "appointment" -> APPOINTMENT
        else -> null
    }

    /** Formats a canonical code such as `"TASK-12"`, or `null` when [kind] is uncoded or [number] < 1. */
    fun format(kind: String, number: Long): String? {
        if (number < 1L) return null
        val p = prefix(kind) ?: return null
        return "$p-$number"
    }

    /** True only for an exact canonical code matching `^(PROJECT|TASK|ROUTINE|APPOINTMENT)-[1-9]\d*$`. */
    fun isCode(s: String): Boolean = CODE_REGEX.matches(s)

    /** Property name on `:Counter {id: 'codes'}` for [kind], or `null` if [kind] is not one of the 4 execution kinds. */
    fun counterField(kind: String): String? = when (kind.trim().lowercase()) {
        "project" -> "project"
        "task" -> "task"
        "routine" -> "routine"
        "appointment" -> "appointment"
        else -> null
    }

    /**
     * Extracts and normalizes a spoken or typed code reference (e.g. `"task twelve"`, `"Task #12"`, `"task dash 12"`,
     * `"routine twenty-three"`, `"appointment two hundred five"`, `"appt 105"`) into canonical `"PREFIX-N"`, or `null`
     * when the query does not cleanly identify a positive code >= 1.
     */
    fun parse(query: String): String? {
        val cleaned = query.trim().trim { it in ".,?!:;\"'()[]{}" }.trim()
        if (cleaned.isEmpty()) return null

        // Whole-query parse first (handles "TASK-12", "task 12", "task twelve", "routine twenty-three", etc.).
        val whole = WHOLE_QUERY_REGEX.matchEntire(cleaned)
        if (whole != null) {
            val prefix = prefixForToken(whole.groupValues[1]) ?: return null
            val number = parsePositiveNumber(whole.groupValues[2]) ?: return null
            return "$prefix-$number"
        }

        // Fallback: clear explicit-separator code reference inside a short utterance (e.g. "open TASK-12", "check task #12").
        val matches = EMBEDDED_EXPLICIT_REGEX.findAll(cleaned).toList()
        if (matches.size != 1) return null
        val m = matches.single()
        val prefix = prefixForToken(m.groupValues[1]) ?: return null
        val number = parsePositiveNumber(m.groupValues[2]) ?: return null
        return "$prefix-$number"
    }

    private fun prefixForToken(token: String): String? = when (token.trim().lowercase()) {
        "project", "projects" -> PROJECT
        "task", "tasks" -> TASK
        "routine", "routines" -> ROUTINE
        "appointment", "appointments", "appt", "appts" -> APPOINTMENT
        else -> null
    }

    private fun parsePositiveNumber(raw: String): Long? {
        val s = raw.trim().trim { it in ".,?!:;\"'()[]{}" }.trim()
        if (s.isEmpty()) return null
        if (DIGITS_REGEX.matches(s)) return s.toLongOrNull()?.takeIf { it >= 1L }
        return parseNumberWords(s)
    }

    private enum class WordPart { START, UNIT, TEEN, TEN, HUNDRED, THOUSAND, AND }

    private fun parseNumberWords(raw: String): Long? {
        val tokens = raw.lowercase().split(Regex("[\\s-]+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        var total = 0L
        var current = 0L
        var last = WordPart.START
        for (t in tokens) {
            when {
                t == "and" -> {
                    if (last != WordPart.HUNDRED && last != WordPart.THOUSAND) return null
                    last = WordPart.AND
                }
                t in UNITS -> {
                    if (last == WordPart.UNIT || last == WordPart.TEEN) return null
                    current += UNITS.getValue(t)
                    last = WordPart.UNIT
                }
                t in TEENS -> {
                    if (last == WordPart.UNIT || last == WordPart.TEEN || last == WordPart.TEN) return null
                    current += TEENS.getValue(t)
                    last = WordPart.TEEN
                }
                t in TENS -> {
                    if (last == WordPart.UNIT || last == WordPart.TEEN || last == WordPart.TEN) return null
                    current += TENS.getValue(t)
                    last = WordPart.TEN
                }
                t == "hundred" -> {
                    if (last == WordPart.START || last == WordPart.HUNDRED || last == WordPart.THOUSAND || last == WordPart.AND) return null
                    if (current !in 1L..99L) return null
                    current *= 100L
                    last = WordPart.HUNDRED
                }
                t == "thousand" -> {
                    if (last == WordPart.START || last == WordPart.THOUSAND || last == WordPart.AND || total != 0L) return null
                    if (current !in 1L..999L) return null
                    total += current * 1000L
                    current = 0L
                    last = WordPart.THOUSAND
                }
                else -> return null
            }
        }
        if (last == WordPart.AND) return null
        val value = total + current
        return value.takeIf { it >= 1L }
    }

    /**
     * Idempotent Neo4j Cypher statements to ensure `:Counter {id: 'codes'}` exists and backfill `code` on every
     * uncoded `:Want` of the 4 execution kinds (including archived/done items, with no archive/status exclusion).
     */
    fun backfillQueries(tz: String = "\$tz"): List<String> = listOf(
        "MERGE (c:Counter {id: 'codes'}) ON CREATE SET c.project = 0, c.task = 0, c.routine = 0, c.appointment = 0, c.created_at = datetime({timezone: $tz}), c.visibility = 'normal' RETURN c.id AS id",
    ) + SPECS.map { spec ->
        val prefixWithDash = "${spec.prefix}-"
        val offset = prefixWithDash.length
        """
        MATCH (c:Counter {id: 'codes'})
        OPTIONAL MATCH (existing:Want)
        WHERE existing.code STARTS WITH '$prefixWithDash'
        WITH c, coalesce(max(toInteger(substring(existing.code, $offset))), 0) AS existingMax
        WITH c, CASE WHEN coalesce(c.${spec.field}, 0) > existingMax THEN coalesce(c.${spec.field}, 0) ELSE existingMax END AS base
        OPTIONAL MATCH (w:${spec.label}:Want)
        WHERE w.code IS NULL
        WITH c, base, w
        ORDER BY w.created_at, w.id
        WITH c, base, collect(w) AS todo
        CALL {
          WITH base, todo
          UNWIND range(0, size(todo) - 1) AS i
          WITH base, i, todo[i] AS node
          SET node.code = '$prefixWithDash' + toString(base + i + 1)
          RETURN count(*) AS updated
        }
        SET c.${spec.field} = base + size(todo), c.updated_at = datetime({timezone: $tz})
        RETURN size(todo) AS assigned, c.${spec.field} AS counter
        """.trimIndent()
    }
}
