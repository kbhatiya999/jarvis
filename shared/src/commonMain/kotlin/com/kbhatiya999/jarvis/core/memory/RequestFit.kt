package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ChatMessage
import dev.freellm.FitRequest
import dev.freellm.FitStep
import dev.freellm.ModelRef
import dev.freellm.TokenBudget
import dev.freellm.ToolDef

/**
 * 19/5.5: a skill run's request made to fit its model ([TokenBudget]), shrunk in a set order and only as far as needed:
 * 1. the chat history, oldest line first;
 * 2. every earlier round's tool results shortened (19/5.2 keeps 4,000 characters of them; this keeps none whole);
 * 3. the talk's context in a whisper (the part after [Whisper.CONTEXT_MARK]; the owner's words stay);
 * 4. the working set (PLANNED) left out of the system text;
 * 5. the newest round's tool results shortened too.
 * The system text of a lane is never cut in the middle. When even the smallest form does not fit, [Fitted.fits] is false and the run hands
 * the request to the next model instead of sending it (19/4.2).
 */
object RequestFit {
    data class Fitted(val messages: List<ChatMessage>, val steps: List<String>, val tokens: Int, val limit: Int?, val fits: Boolean)

    /**
     * [messages] is the run's request: the system text, [historyCount] history lines, the request, then the run's own rounds. [leanSystem]
     * makes the system text without the working set (null when it has none), only if step 4 is reached.
     */
    fun fit(model: ModelRef, messages: List<ChatMessage>, historyCount: Int, leanSystem: () -> String?, tools: List<ToolDef>, limit: Int? = TokenBudget.limit(model)): Fitted {
        // 25/6.2 the generic steps (history, earlier results, the newest results) are the library's ([FitRequest]); the two that know Jarvis are passed in between them
        val whisper = FitStep("left out the talk's context") { m ->
            val i = m.indexOfLast { it is ChatMessage.User } // the request: a run's own rounds hold no User message
            (m.getOrNull(i) as? ChatMessage.User)?.text?.takeIf { Whisper.CONTEXT_MARK in it }?.let { text -> m.toMutableList().also { it[i] = ChatMessage.User(text.substringBefore(Whisper.CONTEXT_MARK)) } }
        }
        val window = FitStep("left out the planned window") { m -> leanSystem()?.let { lean -> m.toMutableList().also { it[0] = ChatMessage.System(lean) } } }
        val f = FitRequest.fit(model, messages, tools, limit, historyCount, listOf(whisper, window))
        return Fitted(f.messages, f.steps, f.tokens, f.limit, f.fits)
    }
}
