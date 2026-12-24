package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.Memory.BackupResult
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.FREE_TEST_MODELS
import com.kbhatiya999.jarvis.core.setup.ReAuthEvent
import com.kbhatiya999.jarvis.core.setup.SetupRegistry
import com.kbhatiya999.jarvis.domain.SetupReadPort
import dev.freellm.Account
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.PingKind
import dev.freellm.Provider
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 133/1.1 Setup and operations of the memory (Aura sign-in, Gemini test of setup, export, backup, erase, convert,
 * Settings graph checks, and the LLM key test). Extracted from `SetupOps.kt` with explicit dependencies (no reference
 * back to [Memory]).
 *
 * Wall rule: [settingsActionGraph] is the unwalled graph door passed ONLY here from `Memory.settingsActionGraph()`,
 * for the owner's own Settings actions (verify, check, set up, upgrade schema, export, backup, erase, convert,
 * retireStaging). Feature reads/writes use [graph].
 */
internal class SetupUseCase(
    private val settings: MemorySettings,
    private val setupReads: SetupReadPort,
    private val settingsActionGraph: () -> GraphStore,
    private val graphForConnection: (Neo4jConnection) -> GraphStore = { settingsActionGraph() },
    private val oauth: McpOAuth,
    private val freeTiers: FreeTierKit,
    private val chats: Chats,
    private val launchScope: () -> CoroutineScope,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val handOffHost: () -> HandOffHost?,
    private val reportSetupEvent: (ReAuthEvent) -> Unit,
    private val noteKeyAuth: (Provider, String, Boolean) -> Unit,
    private val refreshWorkingSet: suspend () -> com.kbhatiya999.jarvis.core.memory.local.WorkingSet?,
    private val refreshCatalogueIfStale: suspend () -> Unit,
    private val localRemarks: () -> List<com.kbhatiya999.jarvis.domain.Remark> = { emptyList() },
    private val unsentCaptures: () -> List<kotlinx.serialization.json.JsonObject> = { emptyList() },
) {
    // ---- signing in to Aura (the screen opens the browser; the redirect comes back through finishSignIn)

    /** Probes [rawUrl] non-destructively (OAuth discovery, plus live graph check when already signed in on that exact URL). */
    suspend fun verifyMcpNow(rawUrl: String, oauthClient: McpOAuth = oauth): Pair<String?, String?> {
        val normalized = McpOAuth.normalize(rawUrl)
        if (normalized.isEmpty()) return null to "Enter an MCP address first."
        if (!normalized.startsWith("https://") && !normalized.startsWith("http://")) {
            return null to "Enter a full https:// MCP address (for example https://xxxx.mcp-instances.neo4j.io)."
        }
        val parsed = try { Url(normalized) } catch (_: Exception) { null }
        if (parsed == null || parsed.host.isBlank()) {
            return null to "Enter a full https:// MCP address (for example https://xxxx.mcp-instances.neo4j.io)."
        }
        val server = try {
            oauthClient.discover(normalized)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OAuthException) {
            return null to (e.message ?: "MCP verification failed.")
        } catch (e: Exception) {
            return null to (e.message ?: e::class.simpleName)
        }
        val matchesSaved = normalized == McpOAuth.normalize(settings.mcpUrl)
        if (matchesSaved && settings.connectionMode == ConnectionMode.OAUTH && settings.oauthSignedIn) {
            return try {
                val state = MemorySchema.state(settingsActionGraph())
                settings.graphConnected = true
                settings.graphReady = state.ready
                settings.graphLayout = state.layout.name
                val statusText = when {
                    state.ready -> "ready (${state.nodes} nodes)"
                    state.foreign -> "another layout (${state.nodes} nodes)"
                    else -> "empty — tap Set up memory"
                }
                "MCP & database verified: $statusText." to null
            } catch (e: CancellationException) {
                throw e
            } catch (e: GraphException) {
                if (e.signedOut) {
                    noteGraphError(e)
                    null to "MCP reachable & OAuth ready (${server.issuer}), but your sign-in expired — tap Sign in."
                } else {
                    null to "MCP reachable & OAuth ready, but database check failed: ${e.message ?: e::class.simpleName}"
                }
            } catch (e: Exception) {
                null to "MCP reachable & OAuth ready, but database check failed: ${e.message ?: e::class.simpleName}"
            }
        }
        return "MCP verified: reachable and Aura OAuth ready (${server.issuer})." to null
    }

    /** Non-destructive MCP endpoint check; [done] receives `(okMessage, errorMessage)` on the caller's scope. */
    fun verifyMcp(rawUrl: String, done: (ok: String?, error: String?) -> Unit) {
        launchScope().launch {
            val (ok, err) = verifyMcpNow(rawUrl)
            done(ok, err)
        }
    }

    /** Finds out how to sign in at the MCP address and returns the page to open in a browser, or an error to show. */
    fun startSignIn(done: (url: String?, error: String?) -> Unit) {
        val address = settings.mcpUrl
        if (address.isBlank()) return done(null, "Enter the MCP address first.")
        launchScope().launch {
            try {
                done(oauth.beginSignIn(address, loginHint = settings.webEmail()), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OAuthException) {
                done(null, e.message)
            } catch (e: Exception) {
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** The browser came back to the app with [callbackUrl]. [done] gets an error to show, or null when signed in. */
    fun finishSignIn(callbackUrl: String, done: (String?) -> Unit) {
        launchScope().launch {
            try {
                oauth.completeSignIn(callbackUrl)
                settings.oauthSignedIn = true
                // 11/4.1: a sign-in is only useful once the database answers, so look now: setup counts the step as done only when the database was reached.
                checkGraph { _, problem -> done(problem?.let { "Signed in, but the database did not answer: $it" }) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OAuthException) {
                done(e.message)
            } catch (e: Exception) {
                done(e.message ?: e::class.simpleName)
            }
        }
    }

    fun signOut() {
        oauth.signOut()
        settings.oauthSignedIn = false
    }

    /** A graph error that says the sign-in is gone: remember it, so the screens stop claiming to be connected. */
    fun noteGraphError(e: GraphException) {
        if (e.signedOut) {
            settings.oauthSignedIn = false
            reportSetupEvent(ReAuthEvent.TokenRefused(SetupRegistry.MEMORY_GRAPH))
        }
    }

    // ---- the Gemini test of setup

    /**
     * Sends Gemini a message that carries a word of its own, through the same copy-and-open the hand-off cards use. If the skill and the connector
     * work, Gemini files the message in this database, and [checkGeminiTest] finds it. Returns false when this device cannot open Gemini.
     */
    fun startGeminiTest(): Boolean {
        val host = handOffHost() ?: return false
        val token = "setup-" + (1000..9999).random()
        settings.geminiTestToken = token
        settings.geminiTestAt = now()
        val prompt = HandOff.prompt("This is a Jarvis setup test ($token). Please just record that it arrived.", clock().nowForPrompt(), Source.TEXT, "setup test")
        host.handOff(prompt, interactive = true)
        return true
    }

    /** True: Gemini wrote to this database (setup is proven). False: nothing yet. null (with a message): could not look. */
    suspend fun checkGeminiTest(): Pair<Boolean?, String?> {
        val token = settings.geminiTestToken ?: return null to "No test is waiting. Start it first."
        return try {
            if (setupReads.countMatchingEvents(token) > 0) {
                settings.geminiTested = true
                settings.connectorAdded = true
                settings.skillAdded = true
                settings.geminiTestToken = null
                chats.note(Message.ROUTE, "Gemini wrote to your memory: the connector and the skill work")
                true to null
            } else {
                false to null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is GraphException) noteGraphError(e)
            null to (e.message ?: e::class.simpleName)
        }
    }

    fun checkGeminiTestAsync(done: (Boolean?, String?) -> Unit) {
        launchScope().launch {
            val (ok, error) = checkGeminiTest()
            done(ok, error)
        }
    }

    // ---- export

    /** Reads the whole graph into a file's text (read-only). [done] gets the result, or an error to show. */
    fun exportAsync(includePrivate: Boolean, progress: (String) -> Unit, done: (ExportResult?, String?) -> Unit) {
        launchScope().launch {
            try {
                done(
                    MemoryExport.run(
                        graph = settingsActionGraph(),
                        includePrivate = includePrivate,
                        exportedAt = clock().nowForPrompt(),
                        progress = progress,
                        localRemarks = localRemarks(),
                        unsentCaptures = unsentCaptures(),
                    ),
                    null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** Reads the whole database (private items and the skill's own nodes included) into a file's text and checks it against the database. Reads only. */
    fun backupAsync(progress: (String) -> Unit, done: (BackupResult?, String?) -> Unit) {
        launchScope().launch {
            try {
                val export = MemoryExport.run(settingsActionGraph(), includePrivate = true, exportedAt = clock().nowForPrompt(), progress = progress, includeSystem = true)
                progress("Checking the copy against the database")
                done(BackupResult(export, BackupCheck.verify(settingsActionGraph(), export.json)), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** The file was saved (and read back from disk): remember what it holds, so the erase can compare. */
    fun recordBackup(r: BackupResult, fileName: String) {
        if (r.trusted) settings.recordBackup(r.export.nodes.toLong(), r.export.relationships.toLong(), complete = true, file = fileName)
    }

    /** Empties this database after every gate of [MemoryErase] holds. The only deletion in the app. */
    fun eraseAsync(typed: String, progress: (String) -> Unit, done: (MemoryErase.Outcome) -> Unit) {
        launchScope().launch {
            done(
                try {
                    val gates = MemoryErase.Gates(settings.backupNodes, settings.backupRelationships, settings.backupComplete)
                    val outcome = MemoryErase.run(settingsActionGraph(), gates, typed, progress)
                    if (outcome.ok) {
                        settings.graphLayout = MemorySchema.Layout.EMPTY.name
                        settings.graphReady = false
                        settings.convertDone = false
                        chats.note(Message.ROUTE, "The database was emptied after a verified backup. Next: set up memory, then convert the backup.")
                    }
                    outcome
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is GraphException) noteGraphError(e)
                    MemoryErase.Outcome(false, e.message ?: e::class.simpleName ?: "error")
                },
            )
        }
    }

    /** The checks that nothing was lost in the conversion (reads only). */
    fun conversionChecksAsync(done: (List<ConversionChecks.Result>?, String?) -> Unit) {
        launchScope().launch {
            try {
                done(ConversionChecks.run(settingsActionGraph()), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** Puts back any old date or number that no longer appears on what its item became (mechanical; see [ConversionChecks.restoreCarried]). Returns how many. */
    fun restoreCarriedAsync(done: (Int?, String?) -> Unit) {
        launchScope().launch {
            try {
                done(ConversionChecks.restoreCarried(settingsActionGraph()), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** Removes the staged copy of the earlier memory, when [MemoryConvert.retireStaging] finds nothing would be lost. */
    fun retireStagingAsync(done: (RetireOutcome) -> Unit) {
        launchScope().launch {
            done(
                try {
                    MemoryConvert.retireStaging(settingsActionGraph())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is GraphException) noteGraphError(e)
                    RetireOutcome(false, e.message ?: e::class.simpleName ?: "error")
                },
            )
        }
    }

    // ---- convert: the earlier memory, copied whole and drafted in the new layout (docs/v3/03-android-thin-client.md, "Converting the earlier memory")

    /** "2026-11-29T09:00Z": when the conversion ran, for the datetimes it stamps (the Archive moves, the Areas, the conversion's own Event). */
    fun convertStamp(): String {
        val t = clock().now()
        return UtcClock { t }.describe(t).removeSuffix(" UTC").replace(' ', 'T') + "Z"
    }

    /** Reads an export file's text and works out what a conversion would do. Nothing is sent to any database. Returns the plan, or why not. */
    fun planConvert(text: String): Pair<ConvertPlan?, String?> = try {
        MemoryConvert.plan(text, convertStamp()) to null
    } catch (e: ConvertException) {
        null to e.message
    }

    /** Can the connected database take the conversion now? */
    fun convertReadinessAsync(done: (ConvertReadiness?, String?) -> Unit) {
        launchScope().launch {
            try {
                done(MemoryConvert.readiness(settingsActionGraph()), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** Where the conversion stands, from the database (right after a restart, an update or a cut-short run too). Remembered in the settings. */
    fun convertStatusAsync(done: (ConvertStatus?, String?) -> Unit) {
        launchScope().launch {
            try {
                val status = MemoryConvert.status(settingsActionGraph())
                settings.convertStage = status.stage.name
                // "Done" means the whole conversion: copied, formed by Gemini, checked and the copy removed. Not just the app's part.
                settings.convertDone = status.stage == ConvertStage.DONE
                done(status, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** How many drafted items still carry a question, by what is asked (the `convert_review` code). Reads only. */
    fun convertMarksAsync(done: (Map<String, Int>?, String?) -> Unit) {
        launchScope().launch {
            try {
                done(setupReads.countConvertReviewMarks(), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** Writes [plan] to the connected database. The setup step is marked done only when every write landed and every integrity check passed. */
    fun runConvertAsync(plan: ConvertPlan, progress: (String) -> Unit, done: (ConvertReport?, String?) -> Unit) {
        launchScope().launch {
            try {
                val report = MemoryConvert.run(settingsActionGraph(), plan, convertStamp(), progress)
                if (report.ok) {
                    settings.convertStage = ConvertStage.FORMING.name
                    chats.note(
                        Message.ROUTE,
                        "Your earlier memory was copied whole and drafted (${plan.totalNodes} items). ${plan.flagged.values.sum()} drafts are left for Gemini to form: open the convert page for the steps.",
                    )
                }
                done(report, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    // ---- what the settings screen calls (each answers on the main thread)

    fun checkGraph(done: (MemorySchema.State?, String?) -> Unit) {
        launchScope().launch {
            try {
                val state = try {
                    MemorySchema.state(settingsActionGraph())
                } catch (e: GraphException) {
                    val user = settings.neo4jUser.trim()
                    val canTryUserDb = settings.connectionMode == ConnectionMode.PASSWORD &&
                        settings.neo4jDatabase == "neo4j" &&
                        user.isNotBlank() &&
                        user != "neo4j" &&
                        (e.message?.contains("Database does not exist", ignoreCase = true) == true || e.message?.contains("HTTP 404") == true)
                    if (!canTryUserDb) throw e
                    settings.neo4jDatabase = user
                    try {
                        MemorySchema.state(settingsActionGraph())
                    } catch (retryError: Exception) {
                        settings.neo4jDatabase = "neo4j"
                        throw retryError
                    }
                }
                settings.graphConnected = true
                settings.graphReady = state.ready
                settings.graphLayout = state.layout.name
                if (state.layout == MemorySchema.Layout.JARVIS) {
                    upgradeSchema()
                    if (state.ready) {
                        launchScope().launch {
                            refreshWorkingSet()
                            refreshCatalogueIfStale()
                        }
                    }
                }
                done(state, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /**
     * 145/40.102 Tests a candidate password connection without overwriting saved settings on failure.
     * On success, commits the login (including inferred MCP URL and auto-matched Aura database) and clears any draft.
     */
    fun testPasswordConnection(connection: Neo4jConnection, done: (MemorySchema.State?, String?, String?) -> Unit) {
        launchScope().launch {
            try {
                var effectiveDb = connection.database.trim().ifBlank { "neo4j" }
                val primary = connection.copy(url = connection.url.trim(), user = connection.user.trim(), database = effectiveDb)
                val state = try {
                    MemorySchema.state(graphForConnection(primary))
                } catch (e: GraphException) {
                    val user = primary.user
                    val canTryUserDb = effectiveDb == "neo4j" &&
                        user.isNotBlank() &&
                        user != "neo4j" &&
                        (e.message?.contains("Database does not exist", ignoreCase = true) == true || e.message?.contains("HTTP 404") == true)
                    if (!canTryUserDb) throw e
                    effectiveDb = user
                    MemorySchema.state(graphForConnection(primary.copy(database = user)))
                }
                settings.neo4jUrl = primary.url
                settings.neo4jUser = primary.user
                settings.neo4jDatabase = effectiveDb
                settings.neo4jPassword = primary.password
                AuraCredentials.mcpUrlFor(primary.url)?.let { inferred ->
                    if (settings.mcpUrl != inferred) settings.mcpUrl = inferred
                }
                settings.neo4jLoginDraft = null
                settings.graphConnected = true
                settings.graphReady = state.ready
                settings.graphLayout = state.layout.name
                if (state.layout == MemorySchema.Layout.JARVIS) {
                    upgradeSchema()
                    if (state.ready) {
                        launchScope().launch {
                            refreshWorkingSet()
                            refreshCatalogueIfStale()
                        }
                    }
                }
                done(state, null, effectiveDb)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName, null)
            }
        }
    }

    fun setUpGraph(done: (String) -> Unit) {
        launchScope().launch { done(setUpGraphNow()) }
    }

    /** Sets the database up for the new layout, or says why not. Never in a database that already holds something else. */
    suspend fun setUpGraphNow(): String = try {
        // That would put the new layout next to the earlier memory.
        val before = MemorySchema.state(settingsActionGraph())
        if (before.foreign) {
            settings.graphLayout = before.layout.name
            "Setup refused: this database already holds ${before.nodes} nodes in another layout. Nothing was changed."
        } else {
            val n = MemorySchema.apply(settingsActionGraph())
            settings.graphConnected = true
            settings.graphReady = true
            settings.graphLayout = MemorySchema.Layout.JARVIS.name
            settings.schemaVersion = MemorySchema.VERSION
            launchScope().launch {
                refreshWorkingSet()
                refreshCatalogueIfStale()
            }
            "Memory is set up ($n statements ran)."
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is GraphException) noteGraphError(e)
        "Setup stopped: ${e.message ?: e::class.simpleName}"
    }

    // ---- the key test

    /**
     * The models the key test calls: those ticked for light or heavy requests with this provider and the person's own names (the models in use), or, with [everyFree],
     * every free model in the lists as well. Paid ones only when ticked, so a test never spends money unasked. With nothing ticked for the provider, its suggested models.
     */
    fun modelsToTest(p: Provider, everyFree: Boolean = false): List<String> {
        val used = settings.inUse(p).ifEmpty { ModelCatalog.defaults.filter { it.provider == p && it.roles.any { r -> r == Role.LIGHT || r == Role.HEAVY } }.map { it.id } }
        val free = if (everyFree) ModelCatalog.defaults.filter { it.provider == p && it.tier == Tier.FREE }.map { it.id } else emptyList()
        // 20/5.1 every catalogue model of the provider is checked too, so the router knows what this account can really call
        val catalogue = FreeTiers.of(p).map { it.id }
        return (ModelCatalog.listed(settings.customModels).filter { it.provider == p && (it.id in used || it.id in free || it.id in catalogue) }.map { it.id } + catalogue).distinct()
    }

    /**
     * Tests key [keyId] of [p] against every model of [modelsToTest]: a real request with a tool call per model ([KeyPing]). The key's list of models is read first: a rejected
     * key fails every model the same way, so that is said once and no request is spent. Results are kept (per model) and the key's status is set from them. [progress] says
     * which model is being asked; [done] runs at the end. The key is the one under test, not the one in use.
     */
    fun testKeyAsync(p: Provider, keyId: String, everyFree: Boolean = false, progress: (String) -> Unit = {}, done: () -> Unit = {}) {
        launchScope().launch {
            try {
                testKey(p, keyId, everyFree, progress = progress)
            } finally {
                done()
            }
        }
    }

    /**
     * The models of [p] a test may spend requests on. A free OpenRouter model costs two of the account's day (50 without credit): a test the person asked for checks the first
     * [FREE_TEST_MODELS] of them in the order they would be tried (all of them with [everyFree]), the rest are found out by use; a background test leaves them alone.
     */
    fun testable(p: Provider, models: List<String>, everyFree: Boolean, background: Boolean): List<String> {
        val (limited, others) = models.partition { ModelCatalog.isFreeLimited(ModelRef(p, it)) }
        if (limited.isEmpty() || (everyFree && !background)) return if (background) others else models
        if (background) return others
        val t = now()
        val order = TaskClass.entries.flatMap { settings.ranked(it, t) }.map { it.ref.id }.distinct()
        val keep = limited.sortedBy { order.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }.take(FREE_TEST_MODELS).toSet()
        return models.filter { it in others || it in keep }
    }

    /** The test itself, for [testKeyAsync] and for tests. [background]: not asked for by the person (it spends no free requests). Never throws except for cancellation. */
    suspend fun testKey(p: Provider, keyId: String, everyFree: Boolean = false, background: Boolean = false, progress: (String) -> Unit = {}) {
        try {
            val secret = settings.keyValue(p, keyId)
            if (secret == null) {
                settings.setPingResults(p, keyId, emptyList())
                settings.noteKeyHealth(p, keyId, false, "no key saved")
                return
            }
            val models = testable(p, modelsToTest(p, everyFree), everyFree, background)
            // Nothing a background test may spend requests on: what was learned before stays.
            if (background && models.isEmpty()) return
            // 25/6.7 the key under test, not the one in use: the library makes the client (a fake stands in for it in tests)
            val client = freeTiers.llm.clientFor(p, secret)
            progress("Reading the models this key can see…")
            val listing = freeTiers.llm.listModels(p, secret)
            val listed = listing?.exceptionOrNull() as? LlmException
            val inList = listing?.getOrNull()?.toSet()
            val results = ArrayList<PingResult>()
            if (listed?.keyRejected == true) {
                JarvisLog.w("KeyTest", "${p.label} model list rejected key (${listed.brief})")
                models.forEach { results += PingResult(it, false, PingKind.KEY, listed.brief, 0, now()) }
            } else {
                JarvisLog.i("KeyTest", "${p.label} key test: checking ${models.size} model(s) (listed=${inList?.size ?: "unavailable"})")
                // 20/5.1 the models are tested by KeyPing.keyTest: a model the provider does not list is marked gone for this account
                results += KeyPing.keyTest(client, p, models, inList, now, progress) { settings.setPingResults(p, keyId, it) }
            }
            results.forEach { r ->
                if (r.ok) JarvisLog.i("KeyTest", "${p.label} ${r.model}: ok (${r.ms} ms) — ${r.note}")
                else JarvisLog.w("KeyTest", "${p.label} ${r.model}: FAILED kind=${r.kind} (${r.ms} ms) — ${KeyPing.plainReason(r)} [${r.note}]")
            }
            settings.setPingResults(p, keyId, results)
            // 78/2.1 the step follows the same rule as a real request. A provider whose model list is public (OpenRouter) refuses the key only at the pings; no answer at all says nothing.
            val anyOk = results.any { it.ok }
            if (listed?.keyRejected == true || (!anyOk && results.any { it.kind == PingKind.KEY })) noteKeyAuth(p, keyId, true)
            else if (anyOk || inList != null) noteKeyAuth(p, keyId, false)
            // 20/3.3 + 20/3.4 what the test's refusals said: limits go to the ledger (tighter only), the organisation to the key's group
            results.forEach { r ->
                r.org?.let { settings.noteKeyOrg(p, keyId, it) }
                if (r.limits.isNotEmpty()) freeTiers.ledger.learn(Account(p, settings.keyGroup(p, keyId)), ModelRef(p, r.model), r.limits)
            }
            // The account's free allowance may have been found used up by the test itself.
            results.firstNotNullOfOrNull { r -> r.daily?.takeIf { ModelCatalog.isFreeLimited(ModelRef(p, r.model)) } }?.let { settings.noteFreeLimit(now(), it) }
            // What each model did in the test joins what was seen of it in real requests.
            results.forEach { settings.noteModelOutcome(ModelRef(p, it.model), ModelOutcome(it.at, it.ok, it.kind, it.ms, test = true)) }
            KeyPing.summary(results)?.let { settings.noteKeyHealth(p, keyId, it.ok, it.note, it.partial, it.kind) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "key test failed", e)
            settings.noteKeyHealth(p, keyId, false, "the test could not run: ${e.message ?: e::class.simpleName}")
        } finally {
            progress("")
        }
    }

    /**
     * A key was saved or replaced: what was seen of that provider's models under the old one no longer holds, so it is cleared, and the new key is tested at once (the
     * ranking then has something to go on). Returns at once; the test runs in the background.
     */
    fun keySaved(p: Provider) {
        val id = settings.activeKey(p)?.id ?: return
        forgetWhatWasSeen(p)
        testKeyAsync(p, id)
    }

    /** What was seen of [p]'s models, and (OpenRouter) its free allowance's hold, belonged to the old key: a new key may be another account, or one that has since added credit. */
    fun forgetWhatWasSeen(p: Provider) {
        ModelCatalog.listed(settings.customModels).filter { it.provider == p }.forEach { settings.clearModelStats(it.ref) }
        if (p == Provider.OPENROUTER) {
            settings.clearFreeLimit()
            settings.clearFreeUse()
        }
    }

    /** Tests the key in use of every provider that has one: the nightly test, and "Test all keys". Never throws except for cancellation. */
    suspend fun testAllKeys(background: Boolean = false, progress: (String) -> Unit = {}) {
        for (p in Provider.entries) {
            val id = settings.activeKey(p)?.id ?: continue
            if (settings.key(p) == null) continue
            testKey(p, id, progress = progress, background = background)
        }
    }

    /**
     * Models that rested after a failure and whose rest is over get one test, so a model that recovered returns to the ranking by itself and one that did not rests
     * longer. Cheap when nothing rests (no call). Run at app open and every quarter hour.
     */
    suspend fun retestResting() {
        val t = now()
        val due = TaskClass.entries.flatMap { settings.chosen(it) }.distinct().filter { m ->
            val st = settings.modelStats(m)
            // (A free OpenRouter model's rest ends by use: a test would spend two of the day's few requests.)
            st.restUntil in 1..t && settings.keyUsable(m.provider) && !ModelCatalog.isFreeLimited(m)
        }
        for (m in due) testModel(m)
    }

    /** One test of one model with its provider's key in use: a tool call and its answer. What it did joins the model's record. Never throws except for cancellation. */
    suspend fun testModel(m: ModelRef) {
        val secret = settings.key(m.provider) ?: return
        val client = freeTiers.llm.clientFor(m.provider, secret)
        val r = KeyPing.model(client, m, now)
        settings.noteModelOutcome(m, ModelOutcome(r.at, r.ok, r.kind, r.ms, test = true))
    }

    /**
     * A database set up by an earlier version gets what later versions add (new indexes only, idempotent). A refusal (some connections may not take
     * index statements) is logged once and changes nothing else: nothing the skill does depends on the new indexes being there.
     */
    suspend fun upgradeSchema() {
        if (settings.schemaVersion >= MemorySchema.VERSION) return
        try {
            val n = MemorySchema.upgrade(settingsActionGraph(), settings.schemaVersion)
            settings.schemaVersion = MemorySchema.VERSION
            if (n > 0) JarvisLog.i("Memory", "schema brought to version ${MemorySchema.VERSION} ($n statements)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "schema upgrade refused: ${e.message}")
        }
    }
}
