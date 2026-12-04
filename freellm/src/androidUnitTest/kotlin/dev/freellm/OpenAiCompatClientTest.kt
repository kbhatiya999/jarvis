package dev.freellm

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val JSON_HEADERS = headersOf(HttpHeaders.ContentType, "application/json")

/** 25/5.1 (moved from the app's ClientsTest): the OpenAI-compatible client, its request bodies, its replies and the errors it tells apart. No network: a mock engine answers. */
class OpenAiCompatClientTest {
    private val model = ModelRef(Provider.GROQ, "some/model")

    private fun client(status: HttpStatusCode = HttpStatusCode.OK, body: String, onRequest: (String, String, String) -> Unit = { _, _, _ -> }) =
        OpenAiCompatClient(HttpClient(MockEngine { req ->
            onRequest(req.url.toString(), req.headers[HttpHeaders.Authorization].orEmpty(), req.body.toByteArray().decodeToString())
            respond(body, status, JSON_HEADERS)
        })) { if (it == Provider.OPENROUTER) null else "KEY-${it.name}" }

    @Test fun sendsMessagesToolsAndTheRightEndpoint() = runBlocking {
        var url = ""; var auth = ""; var body = ""
        val c = client(body = """{"choices":[{"message":{"content":"hi"}}]}""") { u, a, b -> url = u; auth = a; body = b }
        val tools = listOf(ToolDef("read-cypher", "read", JsonObject(mapOf("type" to JsonPrimitive("object")))), ToolDef("get-schema", "schema"))
        val reply = c.chat(model, listOf(
            ChatMessage.System("sys"), ChatMessage.User("u"),
            ChatMessage.Assistant(null, listOf(ToolCall("c1", "read-cypher", JsonObject(mapOf("query" to JsonPrimitive("RETURN 1")))))),
            ChatMessage.ToolResult("c1", "read-cypher", "{\"rows\":[]}"),
        ), tools)
        assertEquals("https://api.groq.com/openai/v1/chat/completions", url)
        assertEquals("Bearer KEY-GROQ", auth)
        assertEquals("hi", reply.text)
        val j = Json.parseToJsonElement(body).jsonObject
        assertEquals("some/model", (j["model"] as JsonPrimitive).content)
        val msgs = j["messages"] as JsonArray
        assertEquals(listOf("system", "user", "assistant", "tool"), msgs.map { ((it as JsonObject)["role"] as JsonPrimitive).content })
        val toolMsg = msgs[3] as JsonObject
        assertEquals("c1", (toolMsg["tool_call_id"] as JsonPrimitive).content)
        assertTrue("name" !in toolMsg, "Groq does not get a name on tool results")
        val assistantCalls = (msgs[2] as JsonObject)["tool_calls"] as JsonArray
        assertEquals("{\"query\":\"RETURN 1\"}", (((assistantCalls[0] as JsonObject)["function"] as JsonObject)["arguments"] as JsonPrimitive).content)
        val defs = j["tools"] as JsonArray
        assertEquals(2, defs.size)
        assertTrue("parameters" !in ((defs[1] as JsonObject)["function"] as JsonObject), "a tool with no arguments has no schema")
    }

    @Test fun geminiGetsTheFunctionNameOnToolResults() {
        val body = OpenAiCompatClient.buildBody(ModelRef(Provider.GEMINI, "m"), listOf(ChatMessage.ToolResult("c1", "read-cypher", "x")), emptyList())
        val msg = (body["messages"] as JsonArray)[0] as JsonObject
        assertEquals("read-cypher", (msg["name"] as JsonPrimitive).content)
    }

    @Test fun parsesToolCallsAndFillsMissingIds() = runBlocking {
        val body = """{"choices":[{"message":{"content":null,"tool_calls":[
            {"id":"a","type":"function","function":{"name":"read-cypher","arguments":"{\"query\":\"RETURN 1\"}"}},
            {"type":"function","function":{"name":"get-schema","arguments":""}}]}}]}"""
        val reply = client(body = body).chat(model, listOf(ChatMessage.User("x")), emptyList())
        assertEquals(null, reply.text)
        assertEquals(listOf("a", "call_1"), reply.toolCalls.map { it.id })
        assertEquals("RETURN 1", (reply.toolCalls[0].arguments["query"] as JsonPrimitive).content)
        assertTrue(reply.toolCalls[1].arguments.isEmpty())
    }

    @Test fun quotaAndRejectedModelsAreTold() = runBlocking {
        val quota = assertFailsWith<LlmException> { client(HttpStatusCode.TooManyRequests, """{"error":{"message":"Rate limit"}}""").chat(model, emptyList(), emptyList()) }
        assertTrue(quota.quota); assertTrue(quota.message!!.contains("Rate limit"))
        val rejected = assertFailsWith<LlmException> { client(HttpStatusCode.NotFound, """{"error":{"message":"The model `x` does not exist"}}""").chat(model, emptyList(), emptyList()) }
        assertTrue(rejected.modelRejected)
        val badKey = assertFailsWith<LlmException> { client(HttpStatusCode.Unauthorized, """{"error":{"message":"Invalid API Key"}}""").chat(model, emptyList(), emptyList()) }
        assertTrue(!badKey.quota && !badKey.modelRejected && badKey.keyRejected, "a 401 is the key's fault")
        // Gemini wraps errors in a list.
        val g = assertFailsWith<LlmException> { client(HttpStatusCode.BadRequest, """[{"error":{"message":"API key not valid"}}]""").chat(ModelRef(Provider.GEMINI, "m"), emptyList(), emptyList()) }
        assertTrue(g.message!!.contains("API key not valid") && g.keyRejected, "Gemini says a wrong key with a 400")
    }

    @Test fun aGeminiToolCallSignatureIsKeptAndSentBackUnchanged() = runBlocking {
        val body = """{"choices":[{"message":{"content":null,"tool_calls":[
            {"id":"a","type":"function","function":{"name":"read-cypher","arguments":"{}"},"extra_content":{"google":{"thought_signature":"SIG-A"}}},
            {"id":"b","type":"function","function":{"name":"get-schema","arguments":"{}"}}]}}]}"""
        val gemini = ModelRef(Provider.GEMINI, "gemini-4-hydrogen")
        val reply = client(body = body).chat(gemini, listOf(ChatMessage.User("x")), emptyList())
        assertEquals("SIG-A", ((reply.toolCalls[0].extra!!["google"] as JsonObject)["thought_signature"] as JsonPrimitive).content)
        assertEquals(null, reply.toolCalls[1].extra, "only the first of parallel calls carries one")

        val sent = OpenAiCompatClient.buildBody(gemini, listOf(ChatMessage.User("x"), ChatMessage.Assistant(null, reply.toolCalls), ChatMessage.ToolResult("a", "read-cypher", "{}")), emptyList())
        val calls = (((sent["messages"] as JsonArray)[1] as JsonObject)["tool_calls"] as JsonArray).map { it as JsonObject }
        assertEquals("SIG-A", (((calls[0]["extra_content"] as JsonObject)["google"] as JsonObject)["thought_signature"] as JsonPrimitive).content, "the signature goes back, or Gemini answers 400")
        assertTrue("extra_content" !in calls[1], "and nothing is invented for the call that had none")
    }

    @Test fun aGeminiCallWithNoSignatureGetsGeminisOwnStandIn() {
        val call = ToolCall("a", "read-cypher", JsonObject(emptyMap())) // came from another model, after a fallback
        fun first(p: Provider) = ((OpenAiCompatClient.buildBody(ModelRef(p, "m"), listOf(ChatMessage.Assistant(null, listOf(call, call.copy(id = "b")))), emptyList())["messages"] as JsonArray)[0] as JsonObject)["tool_calls"] as JsonArray
        val g = first(Provider.GEMINI).map { it as JsonObject }
        assertEquals("skip_thought_signature_validator", (((g[0]["extra_content"] as JsonObject)["google"] as JsonObject)["thought_signature"] as JsonPrimitive).content)
        assertTrue("extra_content" !in g[1], "one is enough: the check is on the first call")
        assertTrue(first(Provider.GROQ).all { "extra_content" !in (it as JsonObject) }, "other providers get nothing they do not know")
    }

    @Test fun theSignatureErrorIsNotMistakenForARejectedModel() {
        // The words "tools" and "model performance" in Google's text once made this look like a bad model id.
        val e = OpenAiCompatClient.failure(Provider.GEMINI, "gemini-4-hydrogen", 400,
            "Function call is missing a thought_signature in functionCall parts. This is required for tools to work correctly, and missing thought_signature may lead to degraded model performance.")
        assertTrue(!e.modelRejected && !e.keyRejected && !e.quota && !e.unavailable)
        assertTrue(e.brief.startsWith("Function call is missing a thought_signature") && e.brief.endsWith("(HTTP 400)"), e.brief)
    }

    @Test fun aModelThatIsGoneIsToldApartWhateverTheStatus() {
        for (status in listOf(400, 403, 404)) {
            val e = OpenAiCompatClient.failure(Provider.GEMINI, "gemini-2.5-pro", status, "This model models/gemini-2.5-pro is no longer available to new users. Please update your code to use models/gemini-3.1-pro-preview.")
            assertTrue(e.modelRejected && !e.keyRejected, "status $status: $e")
            assertEquals("this model is not available to this key (HTTP $status)", e.brief)
        }
    }

    @Test fun aRefusedKeyIsToldApartFromAModelProblem() {
        assertTrue(OpenAiCompatClient.failure(Provider.GROQ, "m", 401, "Invalid API Key").keyRejected)
        assertTrue(OpenAiCompatClient.failure(Provider.GEMINI, "m", 403, "Your API key was reported as leaked. Please use another API key.").keyRejected)
        assertTrue(OpenAiCompatClient.failure(Provider.GEMINI, "m", 400, "API key not valid. Please pass a valid API key.").keyRejected)
        assertTrue(OpenAiCompatClient.failure(Provider.OPENROUTER, "m", 401, "No auth credentials found").keyRejected)
        val quota = OpenAiCompatClient.failure(Provider.GEMINI, "m", 429, "You exceeded your current quota")
        assertTrue(quota.quota && !quota.keyRejected && !quota.modelRejected)
        assertTrue("overloaded or down (HTTP 503)" in OpenAiCompatClient.failure(Provider.GEMINI, "m", 503, "high demand").brief)
    }

    @Test fun noKeyMeansNoRequest() = runBlocking {
        val e = assertFailsWith<LlmException> { client(body = "{}").chat(ModelRef(Provider.OPENROUTER, "x"), emptyList(), emptyList()) }
        assertTrue(e.message!!.contains("No OpenRouter key"))
    }

    @Test fun listModelsStripsTheGeminiPrefix() = runBlocking {
        val c = client(body = """{"data":[{"id":"models/gemini-3.8-flash"},{"id":"other"}]}""")
        assertEquals(listOf("gemini-3.8-flash", "other"), c.listModels(Provider.GEMINI).getOrThrow())
        assertTrue(c.listModels(Provider.OPENROUTER).isFailure)
    }

    @Test fun aRequestTooLargeForTheModelsLimitIsToldApartAndKeepsTheOrganisationOutOfTheChat() {
        val e = OpenAiCompatClient.failure(Provider.GROQ, "qwen/qwen3.8-27b", 413,
            "Request too large for model `qwen/qwen3.8-27b` in organization `org_01m8h89v6per2v8j5gp2gk27fv` service tier `on_demand` on tokens per minute (TPM): Limit 6000, Requested 9184")
        assertTrue(e.tooLarge); assertFalse(e.quota); assertFalse(e.modelRejected); assertFalse(e.keyRejected)
        assertEquals("the request is bigger than this model takes on this plan (HTTP 413)", e.brief)
        assertFalse("org_" in e.brief, "what the chat shows has no organisation id")
        assertEquals(PingKind.TOO_LARGE, PingKind.of(e))
        // A rate limit is not "too large", and Google's wording is.
        assertFalse(OpenAiCompatClient.failure(Provider.GROQ, "x", 429, "Rate limit reached ... tokens per minute").tooLarge)
        assertTrue(OpenAiCompatClient.failure(Provider.GEMINI, "x", 400, "The input token count exceeds the maximum number of tokens allowed").tooLarge)
    }
}
