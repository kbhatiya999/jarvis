package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.B64
import com.kbhatiya999.jarvis.core.Platform
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Sign-in failed or expired. The message is fit to show the user. */
class OAuthException(message: String) : Exception(message)

/** What the MCP address says about how to sign in: found by discovery (RFC 9728, then RFC 8414 or OpenID discovery). */
internal data class OAuthServer(
    val resource: String,
    val issuer: String,
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val registrationEndpoint: String?,
    val scopes: List<String>,
)

/**
 * OAuth 2.1 for an MCP server, as the MCP authorization spec describes it, for an app that cannot keep a secret: the address is probed,
 * the server names its sign-in server, the app registers itself there (dynamic client registration), the user signs in in a browser,
 * and the app gets a token with PKCE. Written against the spec and tested against a simulated server, then checked against Neo4j Aura's real sign-in
 * server as far as it goes without a login: discovery, dynamic registration, and how the authorize and token endpoints treat the parameters.
 *
 * The browser steps are the platform's: [beginSignIn] returns the page to open, and the platform hands the redirect to [completeSignIn].
 */
class McpOAuth(private val http: HttpClient, private val platform: Platform) {
    private val store = platform.store("jarvis_oauth")
    private val secrets = platform.secrets
    private val json = Json { ignoreUnknownKeys = true }

    // ---- state

    /** True when a token exists for [mcpUrl] (it may need refreshing). */
    fun isSignedIn(mcpUrl: String): Boolean = session()?.let { it.str("mcp") == normalize(mcpUrl) } == true

    fun signOut() {
        secrets.set(SESSION, null)
        secrets.set(PENDING, null)
    }

    /** A valid access token for [mcpUrl], refreshed if it ran out; null when not signed in (or the refresh was refused: then signed out). */
    suspend fun accessToken(mcpUrl: String): String? {
        val s = session() ?: return null
        if (s.str("mcp") != normalize(mcpUrl)) return null
        val expiresAt = (s["expires_at"] as? JsonPrimitive)?.longOrNull ?: 0L
        if (platform.nowMillis() < expiresAt - EXPIRY_MARGIN_MS) return s.str("access")
        val refresh = s.str("refresh").takeIf { it.isNotEmpty() } ?: run { signOut(); return null }
        return try {
            refreshWith(s, refresh)
        } catch (e: OAuthException) {
            signOut()
            null
        }
    }

    // ---- sign-in

    /** Discovers and registers if needed, then returns the sign-in page for the browser. Remembers what [completeSignIn] needs. */
    suspend fun beginSignIn(mcpUrl: String, loginHint: String? = null): String {
        val url = normalize(mcpUrl)
        val server = discover(url)
        val client = registration(server)
        val verifier = B64.url(CryptographyRandom.nextBytes(48))
        val challenge = B64.url(sha256(verifier.encodeToByteArray()))
        val state = B64.url(CryptographyRandom.nextBytes(16))
        secrets.set(PENDING, buildJsonObject {
            put("mcp", url); put("verifier", verifier); put("state", state)
            put("resource", server.resource); put("issuer", server.issuer); put("token_endpoint", server.tokenEndpoint)
            put("client_id", client.first); put("client_secret", client.second.orEmpty())
        }.toString())
        val scope = scopeFor(server)
        return URLBuilder(server.authorizationEndpoint).apply {
            parameters.append("response_type", "code")
            parameters.append("client_id", client.first)
            parameters.append("redirect_uri", REDIRECT_URI)
            parameters.append("code_challenge", challenge)
            parameters.append("code_challenge_method", "S256")
            parameters.append("state", state)
            parameters.append("resource", server.resource)           // RFC 8707, required by the MCP spec
            if (scope.isNotEmpty()) parameters.append("scope", scope)
            // 55/1.1 Standard OIDC hint when the user saved a Google email so sign-in pre-fills or highlights that account.
            loginHint?.trim()?.takeIf { GeminiLinks.isEmail(it) }?.let { parameters.append("login_hint", it) }
            // Not `audience`: Aura's Auth0 answers "Service not found: <address>" to it (seen 2026-11-28, checked against the live
            // authorize endpoint). `resource` alone is accepted and is what the MCP spec asks for.
        }.buildString()
    }

    /** The browser came back to the app with [callbackUrl]: check it, trade the code for tokens and keep them. */
    suspend fun completeSignIn(callbackUrl: String) {
        val params = try { Url(callbackUrl).parameters } catch (e: Exception) { throw OAuthException("The sign-in answer could not be read.") }
        params["error"]?.let { throw OAuthException("Sign-in was refused: ${params["error_description"] ?: it}") }
        val pending = secrets.get(PENDING)?.let { parse(it) } ?: throw OAuthException("No sign-in is waiting. Start it again from Settings.")
        if (params["state"] != pending.str("state")) throw OAuthException("The sign-in answer did not match the request. Start it again.")
        val code = params["code"] ?: throw OAuthException("The sign-in answer had no code.")
        val form = Parameters.build {
            append("grant_type", "authorization_code")
            append("code", code)
            append("redirect_uri", REDIRECT_URI)
            append("client_id", pending.str("client_id"))
            append("code_verifier", pending.str("verifier"))
            pending.str("resource").takeIf { it.isNotEmpty() }?.let { append("resource", it) }
            pending.str("client_secret").takeIf { it.isNotEmpty() }?.let { append("client_secret", it) }
        }
        val token = tokenRequest(pending.str("token_endpoint"), form)
        saveSession(pending, token, fallbackRefresh = null)
        secrets.set(PENDING, null)
    }

    // ---- tokens

    private suspend fun refreshWith(s: JsonObject, refresh: String): String {
        val form = Parameters.build {
            append("grant_type", "refresh_token")
            append("refresh_token", refresh)
            append("client_id", s.str("client_id"))
            s.str("resource").takeIf { it.isNotEmpty() }?.let { append("resource", it) }
            s.str("client_secret").takeIf { it.isNotEmpty() }?.let { append("client_secret", it) }
        }
        val token = tokenRequest(s.str("token_endpoint"), form)
        saveSession(s, token, fallbackRefresh = refresh)
        return token.str("access_token")
    }

    private suspend fun tokenRequest(endpoint: String, form: Parameters): JsonObject {
        val resp = try {
            http.post(endpoint) { setBody(FormDataContent(form)); header(HttpHeaders.Accept, "application/json") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw OAuthException("Could not reach the sign-in server: ${e.message ?: e::class.simpleName}")
        }
        val body = parse(resp.bodyAsText())
        if (!resp.status.isSuccess() || body == null || body.str("access_token").isEmpty()) {
            throw OAuthException("The sign-in server refused: " + (body?.str("error_description")?.takeIf { it.isNotEmpty() } ?: body?.str("error")?.takeIf { it.isNotEmpty() } ?: "HTTP ${resp.status.value}"))
        }
        return body
    }

    private fun saveSession(base: JsonObject, token: JsonObject, fallbackRefresh: String?) {
        val expiresIn = (token["expires_in"] as? JsonPrimitive)?.longOrNull ?: DEFAULT_EXPIRES_S
        secrets.set(SESSION, buildJsonObject {
            put("mcp", base.str("mcp")); put("resource", base.str("resource")); put("issuer", base.str("issuer"))
            put("token_endpoint", base.str("token_endpoint")); put("client_id", base.str("client_id")); put("client_secret", base.str("client_secret"))
            put("access", token.str("access_token"))
            put("refresh", token.str("refresh_token").ifEmpty { fallbackRefresh.orEmpty() })
            put("expires_at", platform.nowMillis() + expiresIn * 1000)
        }.toString())
    }

    // ---- discovery and registration

    /** Probe the address, read what it says about signing in, then read the sign-in server's own description. */
    internal suspend fun discover(mcpUrl: String): OAuthServer {
        val probe = try {
            http.post(mcpUrl) {
                header(HttpHeaders.Accept, "application/json, text/event-stream")
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("jsonrpc", "2.0"); put("id", 0); put("method", "initialize")
                    put("params", buildJsonObject {
                        put("protocolVersion", McpGraph.PROTOCOL); put("capabilities", JsonObject(emptyMap()))
                        put("clientInfo", buildJsonObject { put("name", "Jarvis"); put("version", "v3") })
                    })
                }.toString())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw OAuthException("Could not reach $mcpUrl: ${e.message ?: e::class.simpleName}")
        }
        val fromHeader = probe.headers[HttpHeaders.WWWAuthenticate]?.let { Regex("resource_metadata=\"([^\"]+)\"").find(it)?.groupValues?.get(1) }
        val origin = originOf(mcpUrl)
        val path = pathOf(mcpUrl)
        val metaCandidates = listOfNotNull(fromHeader, if (path.isNotEmpty()) "$origin/.well-known/oauth-protected-resource$path" else null, "$origin/.well-known/oauth-protected-resource")
        val prm = firstJson(metaCandidates) { it["authorization_servers"] is JsonArray }
            ?: throw OAuthException("This address does not say how to sign in (HTTP ${probe.status.value}). Check that it is the MCP address from Aura.")
        val asUrl = ((prm["authorization_servers"] as JsonArray).firstOrNull() as? JsonPrimitive)?.contentOrNull?.trimEnd('/')
            ?: throw OAuthException("The server names no sign-in server.")
        val asOrigin = originOf(asUrl)
        val asPath = pathOf(asUrl)
        val meta = firstJson(listOf(
            "$asOrigin/.well-known/oauth-authorization-server$asPath",
            "$asUrl/.well-known/openid-configuration",
            "$asOrigin/.well-known/openid-configuration$asPath",
        )) { it.str("authorization_endpoint").isNotEmpty() && it.str("token_endpoint").isNotEmpty() }
            ?: throw OAuthException("The sign-in server at $asUrl did not describe itself.")
        val methods = (meta["code_challenge_methods_supported"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        if (methods != null && "S256" !in methods) throw OAuthException("The sign-in server does not support PKCE (S256), which this app needs.")
        val scopes = (prm["scopes_supported"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val asScopes = (meta["scopes_supported"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        return OAuthServer(
            resource = prm.str("resource").ifEmpty { mcpUrl },
            issuer = meta.str("issuer").ifEmpty { asUrl },
            authorizationEndpoint = meta.str("authorization_endpoint"),
            tokenEndpoint = meta.str("token_endpoint"),
            registrationEndpoint = meta.str("registration_endpoint").takeIf { it.isNotEmpty() },
            // What the resource asks for, plus offline_access when the sign-in server offers it, so a token can be refreshed.
            scopes = (scopes + (if ("offline_access" in asScopes) listOf("offline_access") else emptyList())).distinct(),
        )
    }

    private fun scopeFor(server: OAuthServer) = server.scopes.joinToString(" ")

    /** (client id, client secret or null) for [server]: the one registered earlier, else a new registration. */
    private suspend fun registration(server: OAuthServer): Pair<String, String?> {
        store.get(REGISTRATION)?.let { parse(it) }?.takeIf { it.str("issuer") == server.issuer && it.str("redirect") == REDIRECT_URI }?.let {
            return it.str("client_id") to it.str("client_secret").takeIf { s -> s.isNotEmpty() }
        }
        val endpoint = server.registrationEndpoint
            ?: throw OAuthException("The sign-in server does not let apps register themselves, and this app has no client id for it.")
        val resp = try {
            http.post(endpoint) {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Accept, "application/json")
                setBody(buildJsonObject {
                    put("client_name", "Jarvis")
                    put("redirect_uris", buildJsonArray { add(JsonPrimitive(REDIRECT_URI)) })
                    put("grant_types", buildJsonArray { add(JsonPrimitive("authorization_code")); add(JsonPrimitive("refresh_token")) })
                    put("response_types", buildJsonArray { add(JsonPrimitive("code")) })
                    put("token_endpoint_auth_method", "none")
                    put("application_type", "native")
                }.toString())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw OAuthException("Could not reach the sign-in server: ${e.message ?: e::class.simpleName}")
        }
        val body = parse(resp.bodyAsText())
        val id = body?.str("client_id").orEmpty()
        if (!resp.status.isSuccess() || id.isEmpty()) {
            throw OAuthException("The sign-in server would not register this app: " + (body?.str("error_description")?.takeIf { it.isNotEmpty() } ?: body?.str("error")?.takeIf { it.isNotEmpty() } ?: "HTTP ${resp.status.value}"))
        }
        val secret = body?.str("client_secret").orEmpty()
        store.set(REGISTRATION, buildJsonObject { put("issuer", server.issuer); put("redirect", REDIRECT_URI); put("client_id", id); put("client_secret", secret) }.toString())
        return id to secret.takeIf { it.isNotEmpty() }
    }

    // ---- helpers

    private suspend fun firstJson(urls: List<String>, accept: (JsonObject) -> Boolean): JsonObject? {
        for (u in urls) {
            val r: HttpResponse = try { http.get(u) { header(HttpHeaders.Accept, "application/json") } } catch (e: CancellationException) { throw e } catch (e: Exception) { continue }
            if (!r.status.isSuccess()) continue
            val o = parse(r.bodyAsText()) ?: continue
            if (accept(o)) return o
        }
        return null
    }

    private fun session(): JsonObject? = secrets.get(SESSION)?.let { parse(it) }
    private fun parse(text: String): JsonObject? = try { json.parseToJsonElement(text).jsonObject } catch (e: Exception) { null }
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private suspend fun sha256(bytes: ByteArray): ByteArray = CryptographyProvider.Default.get(SHA256).hasher().hash(bytes)

    companion object {
        /** The address the browser returns to: the app's own scheme (RFC 8252). The Android manifest registers it. */
        const val REDIRECT_URI = "com.kbhatiya999.jarvis://oauth"
        private const val SESSION = "mcp_oauth_session"
        private const val PENDING = "mcp_oauth_pending"
        private const val REGISTRATION = "registration"
        private const val EXPIRY_MARGIN_MS = 60_000L
        private const val DEFAULT_EXPIRES_S = 3600L

        /** No trailing slash, so the address compares the same however it was typed. */
        fun normalize(url: String) = url.trim().trimEnd('/')

        internal fun originOf(url: String): String {
            val u = Url(url)
            val port = if (u.port == u.protocol.defaultPort) "" else ":${u.port}"
            return "${u.protocol.name}://${u.host}$port"
        }

        internal fun pathOf(url: String): String = Url(url).encodedPath.trimEnd('/').let { if (it == "/") "" else it }
    }
}
