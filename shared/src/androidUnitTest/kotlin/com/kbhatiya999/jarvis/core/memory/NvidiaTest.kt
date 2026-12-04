package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.OpenAiCompatClient
import dev.freellm.Provider
import dev.freellm.TokenUse
import dev.freellm.ToolDef

/** NVIDIA's hosted NIM catalogue as the fourth, optional provider: the same OpenAI-style client at its own address, its own key shape and page, and its models. */
class NvidiaTest {
    private val model = ModelRef(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b")

    @Test fun nvidiaIsAnOptionalThirdPartyProviderAtItsOwnAddress() {
        assertTrue(Provider.NVIDIA.optional && Provider.NVIDIA.thirdParty)
        assertEquals("https://integrate.api.nvidia.com/v1", Provider.NVIDIA.baseUrl)
        assertEquals("NVIDIA", Provider.NVIDIA.label)
        var gemini: String? = "AIza-test"
        val s = MemorySettings(com.kbhatiya999.jarvis.core.FakePlatform(), { gemini }) { gemini = it }
        s.addKey(Provider.GROQ, "Groq key", "gsk_test")
        assertEquals(emptyList(), s.missingKeys(), "Jarvis opens without an NVIDIA key")
        assertFalse(s.keyUsable(Provider.NVIDIA))
        s.addKey(Provider.NVIDIA, "NVIDIA key", "nvapi-test")
        assertTrue(s.keyUsable(Provider.NVIDIA)); assertTrue(Provider.NVIDIA in s.keys)
    }

    @Test fun itsKeyPageShapeAndStepsAreKnown() {
        assertEquals("https://build.nvidia.com/settings/api-keys", ProviderLinks.keysPage(Provider.NVIDIA))
        assertEquals("nvapi-", ProviderLinks.keyStart(Provider.NVIDIA))
        assertTrue(ProviderLinks.looksRight(Provider.NVIDIA, "nvapi-abc") && !ProviderLinks.looksRight(Provider.NVIDIA, "sk-or-v1-abc"))
        val steps = ProviderLinks.keySteps(Provider.NVIDIA)
        assertTrue(steps.any { "Generate API Key" in it } && steps.any { "nvapi-" in it } && steps.last().startsWith("Paste"), steps.toString())
        assertNull(ProviderLinks.creditsPage(Provider.NVIDIA), "there is no credit to buy")
    }

    @Test fun itsFreeModelsAreListedWithDatesAndTheDeepOnesAreCapable() {
        val nim = ModelCatalog.defaults.filter { it.provider == Provider.NVIDIA }
        assertTrue(nim.size >= 8 && nim.all { it.tier == Tier.FREE && it.released != null }, nim.map { it.id }.toString())
        assertEquals(nim.map { it.released!! }.sortedDescending(), nim.map { it.released!! }, "newest first")
        assertEquals(nim.map { it.id }.distinct(), nim.map { it.id }, "each once")
        assertTrue(nim.any { Role.LIGHT in it.roles } && nim.any { Role.HEAVY in it.roles })
        assertFalse(ModelCatalog.isFreeLimited(model), "NVIDIA's limit is per minute: the OpenRouter daily allowance does not apply")
        // Suggested models of NVIDIA are held back with no key, like any provider's.
        var gemini: String? = "AIza-test"
        val s = MemorySettings(com.kbhatiya999.jarvis.core.FakePlatform(), { gemini }) { gemini = it }
        assertTrue(s.ranked(TaskClass.LIGHT, 0).filter { it.ref.provider == Provider.NVIDIA }.all { it.state == ModelState.NO_KEY })
    }

    @Test fun aRequestGoesToNvidiaWithItsKeyAndNothingProviderSpecificFromOtherProviders() = runBlocking {
        var url = ""; var auth = ""; var body = ""; var title: String? = "unset"
        val engine = MockEngine { req ->
            url = req.url.toString(); auth = req.headers[HttpHeaders.Authorization].orEmpty(); title = req.headers["X-Title"]; body = req.body.toByteArray().decodeToString()
            respond("""{"choices":[{"message":{"content":"OK"}}],"usage":{"prompt_tokens":120,"completion_tokens":2,"total_tokens":122}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = OpenAiCompatClient(HttpClient(engine)) { if (it == Provider.NVIDIA) "nvapi-key" else null }
        val reply = client.chat(model, listOf(ChatMessage.System("s"), ChatMessage.User("hi")), listOf(ToolDef("ping", "p")), 5000)
        assertEquals("https://integrate.api.nvidia.com/v1/chat/completions", url)
        assertEquals("Bearer nvapi-key", auth); assertNull(title, "OpenRouter's header is only for OpenRouter")
        assertEquals(model.id, Json.parseToJsonElement(body).jsonObject["model"]!!.jsonPrimitive.content)
        assertEquals(TokenUse(120, 2, 122), reply.usage); assertEquals("OK", reply.text)
    }

    @Test fun itsRefusalsAreClassifiedLikeAnyOthers() {
        val rate = assertFailsWith<LlmException> { OpenAiCompatClient.parseReply(model, 429, """{"status":429,"title":"Too Many Requests"}""") }
        assertTrue(rate.quota && rate.daily == null, "a per-minute limit is an ordinary quota, not the daily allowance")
        val gone = assertFailsWith<LlmException> { OpenAiCompatClient.parseReply(model, 404, """{"error":{"message":"Function 'x': Not found for account"}}""") }
        assertTrue(gone.modelRejected)
        val key = assertFailsWith<LlmException> { OpenAiCompatClient.parseReply(model, 401, """{"error":{"message":"Authentication failed"}}""") }
        assertTrue(key.keyRejected)
    }
}
