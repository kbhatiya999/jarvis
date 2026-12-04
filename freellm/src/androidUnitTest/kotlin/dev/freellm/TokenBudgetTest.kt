package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 25/5.1 (moved from the app: 19/4.1): one estimate of a request's size, and the default budget per provider. */
class TokenBudgetTest {
    @Test fun `25-3-4 the estimate is the body over 3-2 characters a token plus the answer's room`() {
        val m = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
        val msgs = listOf(ChatMessage.System("s"), ChatMessage.User("x".repeat(3_200)))
        val body = OpenAiCompatClient.buildBody(m, msgs, emptyList()).toString().length
        assertEquals(kotlin.math.ceil(body / TokenBudget.CHARS_PER_TOKEN).toInt() + TokenBudget.ANSWER_TOKENS, TokenBudget.estimate(m, msgs, emptyList()))
        assertTrue(TokenBudget.estimate(m, msgs, listOf(ToolDef("t", "d"))) > TokenBudget.estimate(m, msgs, emptyList()), "tool definitions count")
    }

    @Test fun `25-3-4 the default budget per provider is Groq's minute, 32K for the shared free tiers and none for Gemini`() {
        assertEquals(8_000, TokenBudget.limit(ModelRef(Provider.GROQ, "x")))
        assertEquals(32_000, TokenBudget.limit(ModelRef(Provider.OPENROUTER, "x"))); assertEquals(32_000, TokenBudget.limit(ModelRef(Provider.NVIDIA, "x")))
        assertNull(TokenBudget.limit(ModelRef(Provider.GEMINI, "x")))
    }
}
