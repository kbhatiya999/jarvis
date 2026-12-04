package dev.freellm

/**
 * A skill run sends every earlier round again on each round, the model's calls and the whole tool results, so a few big reads can push
 * a request past a small model's limit (Groq's free 8,000 tokens a minute). Before each call the results of earlier rounds are shortened,
 * oldest first, to their start and one line saying what they were, until all of them together fit [EARLIER_CHARS]; the newest round always
 * stays whole, and the run keeps the full results (only what is sent is shorter). One result is also capped smaller for a small model.
 *
 * Which models count as small is [ModelCatalogue.small]: the ones whose token limit is under [ModelCatalogue.SMALL_BELOW].
 */
object ToolResults {
    /** All earlier rounds' results together, at most, in what is sent to a small model. */
    const val EARLIER_CHARS = 4_000

    /** How much of a shortened result is kept. */
    const val HEAD_CHARS = 300

    /** One tool result, at most, for a small model (Gemini keeps the usual cap). */
    const val SMALL_MODEL_RESULT_CHARS = 6_000

    /** [r], from round [round], cut to its start and a line on what it was and how to get the rest. */
    fun shorten(r: ChatMessage.ToolResult, round: Int): ChatMessage.ToolResult {
        val rows = Regex("\"rowCount\":(\\d+)").find(r.text)?.groupValues?.get(1)
        val what = listOfNotNull(rows?.let { "$it rows" }, "${r.text.length} characters").joinToString(" and ")
        return r.copy(text = r.text.take(HEAD_CHARS).trimEnd() + " … [shortened to save room: this ${r.name} result from round $round had $what; call it again if you need the rest]")
    }

    /**
     * [messages] as they are sent: the tool results from [start] on (the run's own messages; history before it is never touched) that come
     * before the newest round are shortened, oldest first, while all of them together are over [earlierChars]. A result already near
     * [HEAD_CHARS] is left as it is. The same list when nothing needs shortening.
     */
    fun compact(messages: List<ChatMessage>, start: Int, earlierChars: Int = EARLIER_CHARS): List<ChatMessage> {
        val newest = messages.indexOfLast { it is ChatMessage.Assistant && it.toolCalls.isNotEmpty() }
        if (newest <= start) return messages
        val earlier = (start until newest).filter { messages[it] is ChatMessage.ToolResult }
        var total = earlier.sumOf { (messages[it] as ChatMessage.ToolResult).text.length }
        if (total <= earlierChars) return messages
        val out = messages.toMutableList()
        var round = 0
        for (i in start until newest) {
            val m = out[i]
            if (m is ChatMessage.Assistant && m.toolCalls.isNotEmpty()) round++
            if (m !is ChatMessage.ToolResult || total <= earlierChars) continue
            if (m.text.length <= HEAD_CHARS + 200) continue
            val short = shorten(m, round)
            total -= m.text.length - short.text.length
            out[i] = short
        }
        return out
    }
}
