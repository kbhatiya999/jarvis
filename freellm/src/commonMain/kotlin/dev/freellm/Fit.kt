package dev.freellm

/** What [FitRequest.fit] made of a request: the messages to send, the steps it took, their estimated [tokens] against the [limit], and whether they [fits]. */
data class Fitted(val messages: List<ChatMessage>, val steps: List<String>, val tokens: Int, val limit: Int?, val fits: Boolean)

/**
 * A step an app puts into [FitRequest.fit] between the generic ones: [apply] gets the messages as they stand and returns the shorter ones, or null when the step has nothing to cut.
 * Jarvis's are the talk's context in a whisper and the planned window in the system text; the library knows nothing about them.
 */
class FitStep(val name: String, val apply: (List<ChatMessage>) -> List<ChatMessage>?)

/**
 * 25/6.2 (moved from the app's `RequestFit`, 19/5.5): a request made to fit its model ([TokenBudget]), shrunk in a set order and only as far as needed:
 * 1. the history (the [historyCount] lines after the system text), oldest line first;
 * 2. every earlier round's tool results shortened ([ToolResults.compact] keeps none whole);
 * 3. the app's own steps ([FitStep], in their order);
 * 4. the newest round's tool results shortened too.
 * The system text is never cut in the middle. When even the smallest form does not fit, [Fitted.fits] is false and the caller moves to the next model instead of sending it.
 */
object FitRequest {
    fun fit(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, limit: Int? = TokenBudget.limit(model), historyCount: Int = 0, between: List<FitStep> = emptyList()): Fitted {
        if (limit == null) return Fitted(messages, emptyList(), 0, null, true)
        var m = messages
        var history = historyCount
        val steps = ArrayList<String>()
        fun tokens() = TokenBudget.estimate(model, m, tools)
        var t = tokens()
        fun fits() = t <= limit
        if (fits()) return Fitted(m, steps, t, limit, true)

        // 1. history, oldest first
        var dropped = 0
        while (!fits() && history > 0) {
            m = m.toMutableList().also { it.removeAt(1) }; history--; dropped++; t = tokens()
        }
        if (dropped > 0) steps += "left out $dropped history line(s)"
        val request = 1 + history
        // 2. every earlier round's results
        if (!fits()) {
            val c = ToolResults.compact(m, request + 1, earlierChars = 0)
            if (c !== m) { m = c; t = tokens(); steps += "shortened every earlier tool result" }
        }
        // 3. the app's own steps
        for (step in between) if (!fits()) step.apply(m)?.let { m = it; t = tokens(); steps += step.name }
        // 4. the newest round's results
        if (!fits()) {
            val newest = m.indexOfLast { it is ChatMessage.Assistant && it.toolCalls.isNotEmpty() }
            if (newest > request) {
                val rounds = m.subList(request + 1, newest + 1).count { it is ChatMessage.Assistant && it.toolCalls.isNotEmpty() }
                val out = m.toMutableList()
                for (i in newest + 1 until out.size) (out[i] as? ChatMessage.ToolResult)?.takeIf { it.text.length > ToolResults.HEAD_CHARS + 200 }?.let { out[i] = ToolResults.shorten(it, rounds) }
                if (out != m) { m = out; t = tokens(); steps += "shortened the newest tool results" }
            }
        }
        return Fitted(m, steps, t, limit, fits())
    }
}
