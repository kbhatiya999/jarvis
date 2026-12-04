package dev.freellm

import kotlin.math.ceil

/**
 * : one estimate of a request's size in tokens, as it goes over the wire: the whole JSON body (messages and tool definitions, escapes
 * and all) at [CHARS_PER_TOKEN], plus [ANSWER_TOKENS] kept for the answer. It errs on the large side: Groq counted 10,657 tokens for a
 * consult this puts at about 12,000.
 *
 * [limit] is what a request to a model may come to. Until each model has a budget learned from its provider it is a fixed
 * number per provider: Groq's free 8,000 tokens a minute (seen on gpt-oss-120b and -20b; some Groq models allow less, which 3.1 will
 * learn), 32,000 for OpenRouter and NVIDIA, and none for Gemini, whose free limits are far above any request the app makes.
 */
object TokenBudget {
    /** Characters per token: fewer than English needs, so Hinglish, JSON and Cypher are not underestimated. */
    const val CHARS_PER_TOKEN = 3.2

    /** Tokens kept for the answer (no `max_tokens` is sent yet: ). */
    const val ANSWER_TOKENS = 1_000

    const val GROQ_LIMIT = 8_000
    const val OPEN_LIMIT = 32_000

    /** The estimated tokens of a request to [model]. */
    fun estimate(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>): Int =
        ceil(OpenAiCompatClient.buildBody(model, messages, tools).toString().length / CHARS_PER_TOKEN).toInt() + ANSWER_TOKENS

    /** What one request to [model] may come to, in tokens; null when there is no limit worth keeping to. */
    fun limit(model: ModelRef): Int? = model.provider.requestBudget
}
