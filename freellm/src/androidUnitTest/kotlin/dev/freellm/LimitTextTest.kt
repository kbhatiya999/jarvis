package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 25/5.1: what a refusal's words and a provider's headers say about its limits (moved from the app's FreeTiersTest, 20/2.2 and 20/3.1). */
class LimitTextTest {
    @Test fun `20-2-2 a 429 or 413 body parses to the window and the limit it names`() {
        // Groq, in the words of 19 and 20 (formats of the phone's 2026-12-01 refusals; the organisation here is made up)
        val tpm = LimitText.parse(Provider.GROQ, "Rate limit reached for model `openai/gpt-oss-120b` in organization `org_01abc` service tier `on_demand` on tokens per minute (TPM): Limit 8000, Used 0, Requested 10657. Please try again in 1.2s.")
        assertEquals(listOf(LearnedLimit(Window.TPM, 8_000)), tpm)
        val itpm = LimitText.parse(Provider.GROQ, "Rate limit reached for model `qwen/qwen3.8-27b` in organization `org_01abc` on input tokens per minute (ITPM): Limit 7000, Used 4605, Requested 6078. Please try again in 31.568571428s.")
        assertEquals(listOf(LearnedLimit(Window.ITPM, 7_000)), itpm)
        assertEquals(listOf(LearnedLimit(Window.TPD, 200_000)), LimitText.parse(Provider.GROQ, "Rate limit reached on tokens per day (TPD): Limit 200000, Used 199000, Requested 4000. Please try again in 3h0m5s."))
        assertEquals(listOf(LearnedLimit(Window.RPD, 1_000)), LimitText.parse(Provider.GROQ, "Rate limit reached on requests per day (RPD): Limit 1000, Used 1000, Requested 1."))
        assertEquals(listOf(LearnedLimit(Window.RPM, 30)), LimitText.parse(Provider.GROQ, "Rate limit reached on requests per minute (RPM): Limit 30, Used 30, Requested 1."))
        // Gemini: the quota's id names the period
        assertEquals(
            listOf(LearnedLimit(Window.RPD, 20)),
            LimitText.parse(Provider.GEMINI, "You exceeded your current quota. * Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 20, model: gemini-3.6-flash (GenerateRequestsPerDayPerProjectPerModel-FreeTier). Please retry in 31s."),
        )
        assertTrue(LimitText.parse(Provider.GEMINI, "Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 20").isEmpty(), "no period named: nothing is guessed")
        // OpenRouter: the day's cap comes from the refusal's headers
        assertEquals(listOf(LearnedLimit(Window.RPD, 50)), LimitText.parse(Provider.OPENROUTER, "Rate limit exceeded: free-models-per-day", DailyLimit(0, 50)))
        assertTrue(LimitText.parse(Provider.NVIDIA, "Too Many Requests").isEmpty())
        assertTrue(LimitText.parse(Provider.GEMINI, "on input tokens per minute (ITPM): Limit 7000, Used 4605, Requested 6078").isEmpty(), "Groq's words are read from Groq only")
        // through the client: the exception carries them, and the organisation only as a hash
        val e = OpenAiCompatClient.failure(Provider.GROQ, "qwen/qwen3.8-27b", 429, "Rate limit reached for model `qwen/qwen3.8-27b` in organization `org_01abc` on input tokens per minute (ITPM): Limit 7000, Used 4605, Requested 6078. Please try again in 31.5s.")
        assertEquals(listOf(LearnedLimit(Window.ITPM, 7_000)), e.limits)
        assertNotNull(e.org); assertFalse(e.org!!.contains("org_"), "the id itself is never kept")
        val big = OpenAiCompatClient.failure(Provider.GROQ, "openai/gpt-oss-120b", 413, "Request too large for model `openai/gpt-oss-120b` in organization `org_01abc` on tokens per minute (TPM): Limit 8000, Requested 10657, please reduce your message size and try again.")
        assertTrue(big.tooLarge); assertEquals(listOf(LearnedLimit(Window.TPM, 8_000)), big.limits)
        assertEquals(e.org, big.org, "one organisation gives one hash")
        assertTrue(OpenAiCompatClient.failure(Provider.GEMINI, "gemini-3.8-flash", 503, "high demand").limits.isEmpty())
    }

    @Test fun `20-3-1 Groq's headers are read and the cached tokens of a reply are kept apart`() {
        val h = mapOf(
            "x-ratelimit-limit-requests" to "1000", "x-ratelimit-limit-tokens" to "8000", "x-ratelimit-remaining-requests" to "991",
            "x-ratelimit-remaining-tokens" to "7440", "x-ratelimit-reset-requests" to "2m59.56s", "x-ratelimit-reset-tokens" to "7.66s",
        )
        val r = RateHeaders.read { h[it] }!!
        assertEquals(RateHeaders(1000, 8000, 991, 7440, 179_560L, 7_660L), r)
        assertNull(RateHeaders.read { null })
        val body = """{"choices":[{"message":{"content":"hi"}}],"usage":{"prompt_tokens":5000,"completion_tokens":40,"total_tokens":5040,"prompt_tokens_details":{"cached_tokens":4096}}}"""
        val reply = OpenAiCompatClient.parseReply(ModelRef(Provider.GROQ, "openai/gpt-oss-120b"), 200, body, null, r)
        assertEquals(TokenUse(5000, 40, 5040, cached = 4096), reply.usage)
        assertEquals(r, reply.rate)
        assertEquals(0, OpenAiCompatClient.parseReply(ModelRef(Provider.GROQ, "x"), 200, """{"choices":[{"message":{"content":"hi"}}],"usage":{"prompt_tokens":10,"completion_tokens":1}}""").usage!!.cached)
    }

}
