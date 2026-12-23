package com.kbhatiya999.jarvis.domain

/**
 * T110 A plan shown one step at a time. Pure domain logic (not a Fan extra).
 * Keeps the person's place so stopping halfway and coming back returns to the same step.
 */
object StepPlan {
    data class Step(val title: String, val note: String? = null, val done: Boolean = false)

    data class Plan(
        val id: String,
        val title: String,
        val steps: List<Step>,
        val index: Int = 0,
        val resumed: Boolean = false,
    ) {
        val count: Int get() = steps.size
        val safeIndex: Int get() = if (steps.isEmpty()) 0 else index.coerceIn(0, steps.lastIndex)
        val current: Step? get() = steps.getOrNull(safeIndex)
        val isFirst: Boolean get() = safeIndex <= 0
        val isLast: Boolean get() = steps.isEmpty() || safeIndex >= steps.lastIndex
        val doneCount: Int get() = steps.count { it.done }
        val isComplete: Boolean get() = steps.isNotEmpty() && steps.all { it.done }

        fun doneAndNext(): Plan {
            if (steps.isEmpty()) return this
            val updated = steps.mapIndexed { i, s -> if (i == safeIndex) s.copy(done = true) else s }
            val nextIndex = if (safeIndex < updated.lastIndex) safeIndex + 1 else safeIndex
            return copy(steps = updated, index = nextIndex)
        }

        fun back(): Plan = copy(index = (safeIndex - 1).coerceAtLeast(0))

        fun goTo(target: Int): Plan = copy(index = if (steps.isEmpty()) 0 else target.coerceIn(0, steps.lastIndex))

        fun markResumed(): Plan = copy(resumed = safeIndex > 0 || doneCount > 0)
    }

    fun whyLine(plan: Plan): String =
        if (plan.resumed) "You left this at step ${plan.safeIndex + 1}" else "You asked for a plan"

    fun stepLabel(plan: Plan): String =
        if (plan.steps.isEmpty()) "No steps" else "Step ${plan.safeIndex + 1} of ${plan.count}"

    private val HOW_DO_I_RE = Regex("""\b(?:how do i|how can i|how to|kaise)\b""", RegexOption.IGNORE_CASE)
    private val LIST_LINE_RE = Regex("""^\s*(?:\d+[.)]|[-*•])\s+(.+?)\s*$""")

    /** ADR-037 (1): detect a "how do I" question so we can offer to keep its answer as steps (never unasked). */
    fun isHowDoI(said: String): Boolean = HOW_DO_I_RE.containsMatchIn(said)

    /** Parse steps from a brief answer when the person explicitly taps "Shall I keep these as steps?". */
    fun fromAnswer(question: String, answer: String): Plan? {
        val bulletSteps = answer.lines()
            .mapNotNull { LIST_LINE_RE.find(it)?.groupValues?.get(1)?.trim() }
            .filter { it.isNotBlank() }
        val lines = if (bulletSteps.size >= 2) {
            bulletSteps
        } else {
            answer.split(Regex("""(?<=[.!?])\s+|\n+"""))
                .map { it.trim() }
                .filter { it.length >= 6 }
                .take(8)
        }
        if (lines.isEmpty()) return null
        val title = question.trim().removeSuffix("?").ifBlank { "Plan" }.take(60)
        return Plan(
            id = title.lowercase().hashCode().toString(),
            title = title,
            steps = lines.map { Step(it) },
        )
    }

    /** Compact line-based encoding for local persistence without external JSON libraries. */
    fun encode(plan: Plan): String {
        fun esc(s: String): String = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")
        return buildString {
            append("id=").append(esc(plan.id)).append('\n')
            append("title=").append(esc(plan.title)).append('\n')
            append("index=").append(plan.safeIndex).append('\n')
            append("resumed=").append(if (plan.resumed) "1" else "0").append('\n')
            plan.steps.forEach { s ->
                append("step=").append(if (s.done) "1" else "0")
                    .append('\t').append(esc(s.title))
                    .append('\t').append(esc(s.note.orEmpty()))
                    .append('\n')
            }
        }
    }

    fun decode(raw: String?): Plan? {
        if (raw.isNullOrBlank()) return null
        fun unesc(s: String): String = buildString {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        'n' -> append('\n')
                        't' -> append('\t')
                        '\\' -> append('\\')
                        else -> append(s[i + 1])
                    }
                    i += 2
                } else {
                    append(c)
                    i++
                }
            }
        }
        var id = ""
        var title = ""
        var index = 0
        var resumed = false
        val steps = mutableListOf<Step>()
        for (line in raw.lines()) {
            when {
                line.startsWith("id=") -> id = unesc(line.removePrefix("id="))
                line.startsWith("title=") -> title = unesc(line.removePrefix("title="))
                line.startsWith("index=") -> index = line.removePrefix("index=").toIntOrNull() ?: 0
                line.startsWith("resumed=") -> resumed = line.removePrefix("resumed=") == "1"
                line.startsWith("step=") -> {
                    val parts = line.removePrefix("step=").split('\t', limit = 3)
                    if (parts.size >= 2) {
                        val done = parts[0] == "1"
                        val st = unesc(parts[1])
                        val note = parts.getOrNull(2)?.let(::unesc)?.takeIf { it.isNotBlank() }
                        steps += Step(st, note, done)
                    }
                }
            }
        }
        if (steps.isEmpty() || title.isBlank()) return null
        return Plan(id.ifBlank { title.hashCode().toString() }, title, steps, index.coerceIn(0, steps.lastIndex), resumed)
    }

    /** A2UI-style component description matching the existing MorningScreen catalogue. */
    fun components(plan: Plan): List<Map<String, String>> = buildList {
        add(mapOf("component" to "Why", "text" to whyLine(plan)))
        plan.current?.let { s ->
            add(mapOf("component" to "Step", "index" to "${plan.safeIndex + 1}", "total" to "${plan.count}", "title" to s.title, "note" to s.note.orEmpty()))
        }
        add(mapOf("component" to "Do", "label" to if (plan.isLast) "Done, finish" else "Done, next", "action" to "step_next"))
        if (!plan.isFirst) add(mapOf("component" to "Quiet", "label" to "Back", "action" to "step_back"))
        add(mapOf("component" to "Quiet", "label" to if (plan.resumed) "Stop this plan" else "Not now", "action" to if (plan.resumed) "step_stop" else "step_pause"))
        add(mapOf("component" to "Reply", "label" to "Show all ${plan.count} steps", "action" to "step_list"))
    }
}
