package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.http.parseQueryString
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ToolCall

private const val MCP = "https://abc123.mcp-instances.neo4j.io"
private const val AS = "https://tenant.us.auth0.com"
private val JSON = headersOf(HttpHeaders.ContentType, "application/json")
private val SSE = headersOf(HttpHeaders.ContentType, "text/event-stream")

/** A recorded request: what the app sent. */
private class Seen(val method: HttpMethod, val url: String, val auth: String?, val session: String?, val protocol: String?, val body: String) {
    val form get() = parseQueryString(body)
    val rpc get() = try { Json.parseToJsonElement(body).jsonObject } catch (e: Exception) { null }
    val rpcMethod get() = (rpc?.get("method") as? JsonPrimitive)?.content
}

/** A simulated Aura: the MCP address, its sign-in server (Auth0-shaped) and its token endpoint. Each switch is one thing that can go wrong. */
private class FakeAura {
    val seen = mutableListOf<Seen>()
    var registrationEndpoint = true
    var protectedResourceFound = true
    var registrationStatus = HttpStatusCode.Created
    var refreshFails = false
    var eventStream = false
    var toolIsError = false
    var rpcError = false
    var rejectAccessTokens = false
    var loseSessionOnce = false
    var toolText: (String, JsonObject) -> String = { _, _ -> """[{"b":2,"a":1}]""" }
    var issued = 0

    val client = HttpClient(MockEngine { req -> handle(req) })

    private suspend fun MockRequestHandleScope.handle(req: HttpRequestData): io.ktor.client.request.HttpResponseData {
        val body = if (req.method == HttpMethod.Post) req.body.toByteArray().decodeToString() else ""
        val s = Seen(req.method, req.url.toString(), req.headers[HttpHeaders.Authorization], req.headers["Mcp-Session-Id"], req.headers["MCP-Protocol-Version"], body)
        seen += s
        val u = req.url.toString()
        return when {
            u == MCP -> mcp(s)
            u == "$MCP/.well-known/oauth-protected-resource" ->
                if (protectedResourceFound) respond("""{"resource":"$MCP","authorization_servers":["$AS"],"scopes_supported":[]}""", HttpStatusCode.OK, JSON)
                else respond("{}", HttpStatusCode.NotFound, JSON)
            u == "$AS/.well-known/oauth-authorization-server" -> respond("{}", HttpStatusCode.NotFound, JSON)
            u == "$AS/.well-known/openid-configuration" -> respond(
                """{"issuer":"$AS/","authorization_endpoint":"$AS/authorize","token_endpoint":"$AS/oauth/token",
                   ${if (registrationEndpoint) "\"registration_endpoint\":\"$AS/oidc/register\"," else ""}
                   "scopes_supported":["openid","offline_access"],"code_challenge_methods_supported":["S256"]}""",
                HttpStatusCode.OK, JSON,
            )
            u == "$AS/oidc/register" -> respond(
                if (registrationStatus.value in 200..299) """{"client_id":"cid1"}""" else """{"error":"invalid_redirect_uri","error_description":"custom schemes are not allowed"}""",
                registrationStatus, JSON,
            )
            u == "$AS/oauth/token" -> token(s)
            else -> respond("{}", HttpStatusCode.NotFound, JSON)
        }
    }

    private fun MockRequestHandleScope.token(s: Seen) = when (s.form["grant_type"]) {
        "authorization_code" -> respond("""{"access_token":"AT${++issued}","refresh_token":"RT1","expires_in":3600}""", HttpStatusCode.OK, JSON)
        "refresh_token" ->
            if (refreshFails) respond("""{"error":"invalid_grant","error_description":"refresh token revoked"}""", HttpStatusCode.BadRequest, JSON)
            else respond("""{"access_token":"AT${++issued}","expires_in":3600}""", HttpStatusCode.OK, JSON)
        else -> respond("{}", HttpStatusCode.BadRequest, JSON)
    }

    private fun MockRequestHandleScope.mcp(s: Seen) = when {
        s.auth == null -> respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, "Bearer resource_metadata=\"$MCP/.well-known/oauth-protected-resource\""))
        rejectAccessTokens -> respond("", HttpStatusCode.Unauthorized, JSON)
        s.rpcMethod == "initialize" -> respond(
            """{"jsonrpc":"2.0","id":${id(s)},"result":{"protocolVersion":"2025-06-18","capabilities":{},"serverInfo":{"name":"aura"}}}""",
            HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json"), "Mcp-Session-Id" to listOf("S1")),
        )
        s.rpcMethod == "notifications/initialized" -> respond("", HttpStatusCode.Accepted)
        s.rpcMethod == "tools/call" && loseSessionOnce -> { loseSessionOnce = false; respond("", HttpStatusCode.NotFound) }
        s.rpcMethod == "tools/call" -> {
            val params = s.rpc!!["params"]!!.jsonObject
            val name = (params["name"] as JsonPrimitive).content
            val text = toolText(name, params["arguments"]!!.jsonObject)
            val result = if (rpcError) """"error":{"code":-32000,"message":"tool exploded"}""" else
                """"result":{"content":[{"type":"text","text":${JsonPrimitive(text)}}],"isError":$toolIsError}"""
            val message = """{"jsonrpc":"2.0","id":${id(s)},$result}"""
            if (eventStream) respond("event: message\ndata: $message\n\n", HttpStatusCode.OK, SSE) else respond(message, HttpStatusCode.OK, JSON)
        }
        else -> respond("{}", HttpStatusCode.BadRequest, JSON)
    }

    private fun id(s: Seen) = (s.rpc!!["id"] as JsonPrimitive).content

    /** Authenticated calls of [method]: the unauthenticated discovery probe is also an `initialize`, but not a handshake. */
    fun count(method: String) = seen.count { it.rpcMethod == method && it.auth != null }
}

class McpOAuthTest {
    private val platform = FakePlatform()
    private fun oauth(aura: FakeAura) = McpOAuth(aura.client, platform)

    private fun challengeOf(url: String) = Url(url).parameters["code_challenge"]!!
    private fun sha256Url(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))

    @Test fun signInDiscoversRegistersAndBuildsAPkceUrl() = runBlocking {
        val aura = FakeAura()
        val url = oauth(aura).beginSignIn(MCP)
        // 1. The probe has no token and the 401 says where the description is.
        assertNull(aura.seen[0].auth)
        assertEquals(MCP, aura.seen[0].url)
        // 2. The app registered itself as a native client with its own redirect.
        val reg = aura.seen.single { it.url == "$AS/oidc/register" }.rpc!!
        assertEquals("com.kbhatiya999.jarvis://oauth", ((reg["redirect_uris"] as JsonArray)[0] as JsonPrimitive).content)
        assertEquals("none", (reg["token_endpoint_auth_method"] as JsonPrimitive).content)
        // 3. The page to open names the app, the redirect, PKCE, the resource and a state.
        val p = Url(url).parameters
        assertTrue(url.startsWith("$AS/authorize?"))
        assertEquals("code", p["response_type"]); assertEquals("cid1", p["client_id"])
        assertEquals("com.kbhatiya999.jarvis://oauth", p["redirect_uri"])
        assertEquals("S256", p["code_challenge_method"]); assertTrue(p["code_challenge"]!!.length >= 43)
        assertEquals(MCP, p["resource"])
        assertNull(p["audience"], "Aura's Auth0 refuses an audience parameter (\"Service not found\"): only resource is sent")
        assertTrue("offline_access" in p["scope"]!!.split(" "), "a refresh token needs offline_access")
        assertTrue(p["state"]!!.length >= 16)
        assertNull(p["login_hint"])

        val withHint = Url(oauth(aura).beginSignIn(MCP, loginHint = "  Me@Example.COM ")).parameters
        assertEquals("Me@Example.COM", withHint["login_hint"])
        assertNull(Url(oauth(aura).beginSignIn(MCP, loginHint = "not-an-email")).parameters["login_hint"])
    }

    @Test fun pkceRefreshWrongStateTokenBindingAndSecretsStorage() = runBlocking {
        val aura = FakeAura(); val o = oauth(aura)
        val url = o.beginSignIn(MCP)
        assertFalse(o.isSignedIn(MCP))
        // Wrong state is refused and requests no token
        assertFailsWith<OAuthException> { o.completeSignIn("x://y?code=C&state=forged") }
        assertTrue(aura.seen.none { it.url == "$AS/oauth/token" })
        // Valid code trades with matching PKCE verifier and stores in secrets, not preferences
        o.completeSignIn("com.kbhatiya999.jarvis://oauth?code=CODE1&state=${Url(url).parameters["state"]}")
        val t = aura.seen.last { it.url == "$AS/oauth/token" }.form
        assertEquals(challengeOf(url), sha256Url(t["code_verifier"]!!))
        assertTrue(o.isSignedIn(MCP) && o.isSignedIn("$MCP/"))
        assertNull(o.accessToken("https://other.mcp-instances.neo4j.io"))
        assertNotNull(platform.secrets.get("mcp_oauth_session"))
        assertTrue(platform.store("jarvis_oauth").map.values.none { "AT1" in it || "RT1" in it })
        // Expired token refreshes and keeps refresh token
        platform.now += 2 * 3_600_000L
        assertEquals("AT2", o.accessToken(MCP))
        // Refused refresh signs out and clears secret
        aura.refreshFails = true
        platform.now += 2 * 3_600_000L
        assertNull(o.accessToken(MCP)); assertFalse(o.isSignedIn(MCP))
        assertNull(platform.secrets.get("mcp_oauth_session"))
    }

    @Test fun verifyMcpProbesNonDestructivelyAndRejectsInvalidUrls() = runBlocking {
        val jarvis = com.kbhatiya999.jarvis.core.Jarvis.setUp(FakePlatform())
        val m = Memory(jarvis, FakeGraph { _, _, _ -> qr(listOf("n"), listOf(1L)) }, FakeChat())
        m.settings.connectionMode = ConnectionMode.OAUTH
        m.settings.mcpUrl = MCP
        m.settings.oauthSignedIn = true

        val (badOk, badErr) = m.verifyMcpNow("not-a-url", oauth(FakeAura()))
        assertNull(badOk)
        assertTrue("https://" in badErr!!, badErr)
        assertTrue(m.settings.oauthSignedIn && m.settings.mcpUrl == MCP, "invalid probe must not wipe saved settings")

        val aura = FakeAura()
        // Probing a different valid MCP endpoint (MCP) while another URL is saved must not wipe saved settings.
        m.settings.mcpUrl = "https://other.mcp-instances.neo4j.io"
        m.settings.oauthSignedIn = true
        val (otherOk, otherErr) = m.verifyMcpNow("$MCP/", oauth(aura))
        assertNull(otherErr)
        assertTrue("reachable and Aura OAuth ready" in otherOk!!, otherOk)
        assertTrue(m.settings.oauthSignedIn && m.settings.mcpUrl == "https://other.mcp-instances.neo4j.io", "probing another MCP URL must not wipe saved login")

        // Probing the currently saved & signed-in MCP endpoint verifies both OAuth discovery and live database access.
        m.settings.mcpUrl = MCP
        m.settings.oauthSignedIn = true
        val (sameOk, sameErr) = m.verifyMcpNow(MCP, oauth(aura))
        assertNull(sameErr)
        assertTrue("MCP & database verified" in sameOk!!, sameOk)
    }
}

class McpGraphTest {
    private val platform = FakePlatform()

    private suspend fun signedIn(aura: FakeAura): McpOAuth {
        val o = McpOAuth(aura.client, platform)
        o.completeSignIn("x://y?code=C&state=${Url(o.beginSignIn(MCP)).parameters["state"]}")
        return o
    }

    private fun graph(aura: FakeAura, o: McpOAuth) = McpGraph(aura.client, { MCP }, o)

    @Test fun aReadWriteAndLostSessionFollowMcpHandshake() = runBlocking {
        val aura = FakeAura(); val g = graph(aura, signedIn(aura))
        val params = JsonObject(mapOf("id" to JsonPrimitive("x")))
        val r = g.run("MATCH (n {id: \$id}) RETURN n.b AS b", params, write = false)
        assertEquals(setOf("a", "b"), r.fields.toSet())
        g.run("RETURN 1", write = false)
        assertEquals(1, aura.count("initialize"))
        g.run("CREATE (n:X) RETURN n", write = true)
        val writeCall = aura.seen.last { it.rpcMethod == "tools/call" }.rpc!!["params"]!!.jsonObject
        assertEquals("write-cypher", (writeCall["name"] as JsonPrimitive).content)
        assertTrue("params" !in writeCall["arguments"]!!.jsonObject)
        aura.loseSessionOnce = true
        g.run("RETURN 2")
        assertEquals(2, aura.count("initialize"))
    }

    @Test fun refusedTokenSignsOutAndErrorsSurface() = runBlocking {
        val aura = FakeAura(); val o = signedIn(aura)
        aura.rejectAccessTokens = true
        assertTrue(assertFailsWith<GraphException> { graph(aura, o).run("RETURN 1") }.signedOut)
        assertFalse(o.isSignedIn(MCP))

        val dead = McpGraph(HttpClient(MockEngine { throw java.io.IOException("connection refused") }), { MCP }, signedIn(FakeAura()))
        assertTrue(assertFailsWith<GraphException> { dead.run("RETURN 1") }.unreachable)
    }

    @Test fun aDatetimeComesBackAsAnErrorObjectSoQueriesMustReturnText() {
        val r = McpGraph.parseResult("""[{"d":{"Message":"utcDateTimeNamedZone","Err":{}}}]""")
        assertTrue(r.rows[0][0] is JsonObject)
        val skill = SkillText.build("UTC", "", "now", 8, false)
        assertTrue("toString(n.due_at)" in skill && "toString(n.starts_at)" in skill && "toString(e.at)" in skill)
        assertTrue("n.due_at AS due_at" !in skill && "n.starts_at AS starts_at" !in skill)
    }
}

class McpWriteProofTest {
    private fun tools(g: FakeGraph) = GraphTools(g, GraphPolicy(thirdParty = false))
    private fun write(vararg a: Pair<String, String>) = ToolCall("w", "write-cypher", JsonObject(a.associate { (k, v) -> k to JsonPrimitive(v) }))

    @Test fun withNoCountersRowsAreTheProofOfAWrite() = runBlocking {
        val withRows = tools(FakeGraph { _, _, _ -> qr(listOf("id"), listOf("e1")) }).execute(write("query" to "CREATE (e:Event) RETURN e.id AS id", "reason" to "r"))
        assertTrue(withRows.wrote && !withRows.isError)
        val noRows = tools(FakeGraph { _, _, _ -> qr(emptyList()) }).execute(write("query" to "MATCH (n:Nope {id: 'x'}) SET n.x = 1 RETURN n", "reason" to "r"))
        assertFalse(noRows.wrote)
        assertTrue("no rows came back" in noRows.text)
    }

    @Test fun withCountersTheCountersDecide() = runBlocking {
        val none = tools(FakeGraph { _, _, _ -> qr(listOf("id"), listOf("e1"), counters = JsonObject(mapOf("containsUpdates" to JsonPrimitive(false)))) })
            .execute(write("query" to "MATCH (n) RETURN n.id AS id", "reason" to "r"))
        assertFalse(none.wrote, "rows came back but the counters say nothing changed")
        val some = tools(FakeGraph { _, _, _ -> qr(emptyList(), counters = updates()) }).execute(write("query" to "CREATE (e:Event {id: 'x'})", "reason" to "r"))
        assertTrue(some.wrote)
    }
}
