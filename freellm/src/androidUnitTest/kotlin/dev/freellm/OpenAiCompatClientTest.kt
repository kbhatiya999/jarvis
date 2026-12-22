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

/** Core OpenAI-compat client rules: request shape, tool-call parsing, thought signatures, error classification, and org redaction. */
class OpenAiCompatClientTest {
    private val model = ModelRef(Provider.GROQ, "some/model")

    private fun client(status: HttpStatusCode = HttpStatusCode.OK, body: String, onRequest: (String, String, String) -> Unit = { _, _, _ -> }) =
        OpenAiCompatClient(HttpClient(MockEngine { req ->
            onRequest(req.url.toString(), req.headers[HttpHeaders.Authorization].orEmpty(), req.body.toByteArray().decodeToString())
            respond(body, status, JSON_HEADERS)
        })) { if (it == Provider.OPENROUTER) null else "KEY-${it.name}" }

    @Test fun requestFormatForGroqAndGeminiAndNoKey() = runBlocking {
        var url = ""; var auth = ""; var body = ""
        val c = client(body = """{"choices":[{"message":{"content":"hi"}}]}""") { u, a, b -> url = u; auth = a; body = b }
        val reply = c.chat(model, listOf(
            ChatMessage.System("sys"), ChatMessage.User("u"),
            ChatMessage.Assistant(null, listOf(ToolCall("c1", "read-cypher", JsonObject(mapOf("query" to JsonPrimitive("RETURN 1")))))),
            ChatMessage.ToolResult("c1", "read-cypher", "{\"rows\":[]}"),
        ), listOf(ToolDef("read-cypher", "read", JsonObject(mapOf("type" to JsonPrimitive("object")))), ToolDef("get-schema", "schema")))
        assertEquals("https://api.groq.com/openai/v1/chat/completions", url)
        assertEquals("Bearer KEY-GROQ", auth)
        assertEquals("hi", reply.text)
        val msgs = (Json.parseToJsonElement(body).jsonObject)["messages"] as JsonArray
        assertTrue("name" !in (msgs[3] as JsonObject))

        val gBody = OpenAiCompatClient.buildBody(ModelRef(Provider.GEMINI, "m"), listOf(ChatMessage.ToolResult("c1", "read-cypher", "x")), emptyList())
        assertEquals("read-cypher", (((gBody["messages"] as JsonArray)[0] as JsonObject)["name"] as JsonPrimitive).content)

        val e = assertFailsWith<LlmException> { client(body = "{}").chat(ModelRef(Provider.OPENROUTER, "x"), emptyList(), emptyList()) }
        assertTrue(e.message!!.contains("No OpenRouter key"))

        val listed = client(body = """{"data":[{"id":"models/gemini-3.8-flash"},{"id":"other"}]}""").listModels(Provider.GEMINI).getOrThrow()
        assertEquals(listOf("gemini-3.8-flash", "other"), listed)
    }

    @Test fun parsesToolCallsAndFillsMissingIds() = runBlocking {
        val body = """{"choices":[{"message":{"content":null,"tool_calls":[
            {"id":"a","type":"function","function":{"name":"read-cypher","arguments":"{\"query\":\"RETURN 1\"}"}},
            {"type":"function","function":{"name":"get-schema","arguments":""}}]}}]}"""
        val reply = client(body = body).chat(model, listOf(ChatMessage.User("x")), emptyList())
        assertEquals(listOf("a", "call_1"), reply.toolCalls.map { it.id })
        assertEquals("RETURN 1", (reply.toolCalls[0].arguments["query"] as JsonPrimitive).content)
        assertTrue(reply.toolCalls[1].arguments.isEmpty())
    }

    @Test fun geminiThoughtSignaturePreservedOrStandInAdded() = runBlocking {
        val body = """{"choices":[{"message":{"content":null,"tool_calls":[
            {"id":"a","type":"function","function":{"name":"read-cypher","arguments":"{}"},"extra_content":{"google":{"thought_signature":"SIG-A"}}},
            {"id":"b","type":"function","function":{"name":"get-schema","arguments":"{}"}}]}}]}"""
        val gemini = ModelRef(Provider.GEMINI, "gemini-4-hydrogen")
        val reply = client(body = body).chat(gemini, listOf(ChatMessage.User("x")), emptyList())
        val sent = OpenAiCompatClient.buildBody(gemini, listOf(ChatMessage.User("x"), ChatMessage.Assistant(null, reply.toolCalls), ChatMessage.ToolResult("a", "read-cypher", "{}")), emptyList())
        val calls = (((sent["messages"] as JsonArray)[1] as JsonObject)["tool_calls"] as JsonArray).map { it as JsonObject }
        assertEquals("SIG-A", (((calls[0]["extra_content"] as JsonObject)["google"] as JsonObject)["thought_signature"] as JsonPrimitive).content)
        assertTrue("extra_content" !in calls[1])

        val fallback = ToolCall("a", "read-cypher", JsonObject(emptyMap()))
        val g = ((OpenAiCompatClient.buildBody(gemini, listOf(ChatMessage.Assistant(null, listOf(fallback))), emptyList())["messages"] as JsonArray)[0] as JsonObject)["tool_calls"] as JsonArray
        assertEquals("skip_thought_signature_validator", ((((g[0] as JsonObject)["extra_content"] as JsonObject)["google"] as JsonObject)["thought_signature"] as JsonPrimitive).content)
        val groq = ((OpenAiCompatClient.buildBody(model, listOf(ChatMessage.Assistant(null, listOf(fallback))), emptyList())["messages"] as JsonArray)[0] as JsonObject)["tool_calls"] as JsonArray
        assertTrue("extra_content" !in (groq[0] as JsonObject))
    }

    @Test fun errorClassificationTable() = runBlocking {
        assertTrue(OpenAiCompatClient.failure(Provider.GROQ, "m", 429, "Rate limit").quota)
        assertTrue(OpenAiCompatClient.failure(Provider.GROQ, "m", 401, "Invalid API Key").keyRejected)
        assertTrue(OpenAiCompatClient.failure(Provider.GEMINI, "m", 403, "Your API key was reported as leaked.").keyRejected)
        assertTrue(OpenAiCompatClient.failure(Provider.GEMINI, "m", 400, "API key not valid.").keyRejected)
        assertTrue(OpenAiCompatClient.failure(Provider.OPENROUTER, "m", 401, "No auth credentials found").keyRejected)
        for (status in listOf(400, 403, 404)) {
            val gone = OpenAiCompatClient.failure(Provider.GEMINI, "gemini-2.5-pro", status, "This model models/gemini-2.5-pro is no longer available to new users.")
            assertTrue(gone.modelRejected && !gone.keyRejected, "status $status")
        }
        val sig = OpenAiCompatClient.failure(Provider.GEMINI, "gemini-4-hydrogen", 400, "Function call is missing a thought_signature in functionCall parts. This is required for tools to work correctly, and missing thought_signature may lead to degraded model performance.")
        assertTrue(!sig.modelRejected && !sig.keyRejected && !sig.quota && !sig.unavailable)
        val listWrapped = assertFailsWith<LlmException> {
            client(HttpStatusCode.BadRequest, """[{"error":{"message":"API key not valid"}}]""").chat(ModelRef(Provider.GEMINI, "m"), emptyList(), emptyList())
        }
        assertTrue(listWrapped.keyRejected)
    }

    @Test fun tooLargeAndNoOrgIdLeak() {
        val e = OpenAiCompatClient.failure(Provider.GROQ, "qwen/qwen3.8-27b", 413,
            "Request too large for model `qwen/qwen3.8-27b` in organization `org_01m8h89v6per2v8j5gp2gk27fv` on tokens per minute (TPM): Limit 6000, Requested 9184")
        assertTrue(e.tooLarge && !e.quota && !e.modelRejected && !e.keyRejected)
        assertFalse("org_" in e.brief)
        assertEquals(PingKind.TOO_LARGE, PingKind.of(e))
        assertFalse(OpenAiCompatClient.failure(Provider.GROQ, "x", 429, "Rate limit reached ... tokens per minute").tooLarge)
        assertTrue(OpenAiCompatClient.failure(Provider.GEMINI, "x", 400, "The input token count exceeds the maximum number of tokens allowed").tooLarge)
    }
}
