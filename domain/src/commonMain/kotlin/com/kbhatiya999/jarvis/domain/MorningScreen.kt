package com.kbhatiya999.jarvis.domain

/**
 * T101 One description of the main screen, with no UI types: one sentence, at most one card, three day lines and two quiet doors.
 * The same things always give the same screen; no model is asked and the total of open things is never in it.
 */
object MorningScreen {
    enum class Tone { PLAIN, CARE, FAINT }
    enum class DoorKind { QUESTIONS, HAND_OVER }

    data class Line(val time: String, val title: String, val tone: Tone = Tone.PLAIN, val id: String? = null)
    data class Door(val kind: DoorKind, val label: String)

    /** [hour] 0..23 picks the greeting. [waitingLate] are people late answering. */
    data class Input(
        val hour: Int,
        val fix: String?,
        val questions: Int,
        val timed: List<NextStep.Timed>,
        val todos: List<NextStep.Todo>,
        val waitingLate: List<Line>,
        val toSend: Int,
        val skipped: Set<String> = emptySet(),
        val upcoming: List<Line> = emptyList(),
    )

    /** [more] are the day lines not shown; "The rest can wait" is only said when nothing due or promised today is among them. */
    data class Screen(
        val say: String,
        val card: NextStep.Pick,
        val lines: List<Line>,
        val hidden: List<Line>,
        val doors: List<Door>,
        val upcoming: List<Line> = emptyList(),
    ) {
        val more: Int get() = hidden.size
    }

    private const val SHOWN = 3
    private val words = listOf("No", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten")

    fun of(input: Input): Screen {
        val rawCard = NextStep.pick(input.fix, input.questions, input.timed, input.todos, input.skipped)
        val card = if (rawCard.kind == NextStep.Kind.ADD && input.upcoming.isNotEmpty()) {
            val next = input.upcoming.first()
            rawCard.copy(why = "Next up: ${next.title} (${next.time})")
        } else rawCard
        val timed = input.timed.filter { it.id != card.id }.map { Line(it.at, it.title, Tone.PLAIN, it.id) }
        val due = input.todos.filter { it.id != card.id && (it.overdue || it.dueToday) }
            .map { Line(if (it.overdue) "late" else "today", it.title, Tone.CARE, it.id) }
        val all = timed + due + input.waitingLate
        val lines = all.take(SHOWN)
        val hidden = all.drop(SHOWN)

        val doors = buildList {
            if (input.questions > 0 && card.kind != NextStep.Kind.QUESTION)
                add(Door(DoorKind.QUESTIONS, "${input.questions} question${if (input.questions == 1) "" else "s"} for you"))
            if (input.toSend > 0) add(Door(DoorKind.HAND_OVER, NeedsYou.notSavedToGeminiLabel(input.toSend)))
        }

        val greet = when { input.hour < 12 -> "Morning."; input.hour < 17 -> "Afternoon."; else -> "Evening." }
        val today = input.timed.size + input.todos.count { it.overdue || it.dueToday }
        val say = when {
            today == 0 && card.kind == NextStep.Kind.ADD && all.isEmpty() && input.upcoming.isNotEmpty() -> {
                val next = input.upcoming.first()
                "$greet Next up: ${next.title} (${next.time})."
            }
            today == 0 && card.kind == NextStep.Kind.ADD && all.isEmpty() -> "$greet Nothing is waiting on you."
            today == 0 -> "$greet Nothing is set for today."
            today == 1 && input.timed.size == 1 -> "$greet ${input.timed.first().title} is at ${input.timed.first().at}."
            else -> {
                val n = words.getOrNull(today) ?: "Several"
                val rest = if (hidden.isEmpty()) " The rest can wait." else ""
                "$greet $n thing${if (today == 1) "" else "s"} today.$rest"
            }
        }
        return Screen(say, card, lines, hidden, doors, input.upcoming)
    }

    /** T111 The same screen as named components, A2UI style, so another renderer could draw it. */
    fun components(screen: Screen): List<Map<String, String>> = buildList {
        add(mapOf("component" to "Say", "text" to screen.say))
        screen.lines.forEach { add(mapOf("component" to "DayLine", "when" to it.time, "title" to it.title, "tone" to it.tone.name.lowercase())) }
        screen.doors.forEach { add(mapOf("component" to "Quiet", "label" to it.label, "action" to it.kind.name.lowercase())) }
        add(mapOf("component" to "Do", "label" to screen.card.title, "action" to screen.card.kind.name.lowercase()))
    }
}
