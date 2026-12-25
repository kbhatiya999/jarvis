package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.KeyValueStore
import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.long
import com.kbhatiya999.jarvis.core.parseJson
import com.kbhatiya999.jarvis.core.str
import com.kbhatiya999.jarvis.core.stringList
import com.kbhatiya999.jarvis.core.stringListJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import dev.freellm.DailyLimit
import dev.freellm.Grade
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.ModelStats
import dev.freellm.PingKind
import dev.freellm.Provider

/** How the phone reaches the database: signed in to Aura's MCP server (OAuth), or with the database's own user and password (Query API). */
enum class ConnectionMode { OAUTH, PASSWORD }

/** Where the phone's own memory connection stands: what the header chip and the setup card show. */
enum class MemoryState { NO_LOGIN, UNTESTED, NOT_SET_UP, READY }

/** A request that could not run now (offline, no key, quota); retried when the app opens. */
data class DeferredRequest(val request: String, val source: Source, val at: Long)

/** Unsaved/untested Neo4j login form draft, kept encrypted separately from the working saved login (145/40.102). */
data class Neo4jLoginDraft(
    val url: String = "",
    val user: String = "",
    val password: String = "",
    val database: String = "",
) {
    val isEmpty: Boolean get() = url.isEmpty() && user.isEmpty() && password.isEmpty() && database.isEmpty()
}

/**
 * Settings of the memory feature (03-android-thin-client.md 8 and 9). Choices (toggle, ticked models, custom model names) are plain
 * preferences; the Neo4j password and the provider keys are secrets. The Gemini key is the app's existing one.
 */
/** Keys of one provider the app keeps: one per account worth keeping (each has its own free limits). */
const val MAX_KEYS = 5

/** The code that unlocks "Everything on this phone" (a speed bump, not security: see [MemorySettings.powerUnlocked]). */
const val POWER_CODE = "1234"

/** Free-model requests a day OpenRouter allows an account with no credit. */
const val FREE_DAILY_REQUESTS = 50

class MemorySettings(
    private val platform: Platform,
    private val geminiKey: () -> String?,
    /** Makes a key the app's Gemini key (voice and local models use it); called when a Gemini key is switched to. */
    private val setGeminiKey: (String) -> Unit = {},
) {
    private val store = platform.store("jarvis_memory")

    /** Bumped on every change, so a settings screen can watch one value. */
    val changes = Watchable(0)

    /** 120/1.1 (G2) Pure internal state and marks separated from user choices; shares the same `jarvis_memory` store and keys. */
    val state = AppStateStore(store, ::bump)

    /** 120/1.1 (G3) Typed read-only view of the owner-approved user choices. */
    fun preferences(active: com.kbhatiya999.jarvis.core.ActiveMode): UserPreferences = UserPreferences.from(this, active)
    /** 78/1.3 A yes/no the setup registry names by its settings key (`SetupRegistry`, `ReadyProbe.SettingFlag`). Keys of the form `device:...` belong to the phone, not here. */
    fun setupFlag(key: String): Boolean = store.get(key) == "true"

    /** 78/1.3 When a setup step was last seen ready, and when something refused it (millis; 0 = never). */
    fun setupStatus(stepId: String): com.kbhatiya999.jarvis.core.setup.StepStatus =
        com.kbhatiya999.jarvis.core.setup.StepStatus(store.get("setup_ok_$stepId")?.toLongOrNull(), store.get("setup_refused_$stepId")?.toLongOrNull())

    fun markSetupOk(stepId: String, at: Long) { store.set("setup_ok_$stepId", at.toString()); store.set("setup_refused_$stepId", null); bump() }
    fun markSetupRefused(stepId: String, at: Long) { store.set("setup_refused_$stepId", at.toString()); bump() }

    private fun bump() { changes.value = changes.value + 1 }

    // ---- memory (Neo4j)
    var connectionMode: ConnectionMode
        get() = if (store.get("conn_mode") == "password") ConnectionMode.PASSWORD else ConnectionMode.OAUTH
        set(v) { store.set("conn_mode", v.name.lowercase()); forgetGraphChecks(); bump() }

    /** The Aura MCP address (`https://<instance id>.mcp-instances.neo4j.io`): the one given to the Gemini app's connector. */
    var mcpUrl: String
        get() = store.get("mcp_url").orEmpty()
        set(v) {
            val normalized = McpOAuth.normalize(v)
            val changed = normalized != McpOAuth.normalize(store.get("mcp_url").orEmpty())
            store.set("mcp_url", normalized.ifEmpty { null })
            // A sign-in belongs to one address: a different one starts again.
            if (changed) {
                store.set("oauth_signed_in", "false")
                forgetGraphChecks()
            }
            bump()
        }

    /** The user finished signing in to [mcpUrl]; the token itself is a secret kept by [McpOAuth]. */
    var oauthSignedIn: Boolean
        get() = store.get("oauth_signed_in") == "true"
        set(v) { store.set("oauth_signed_in", v.toString()); if (!v) forgetGraphChecks(); bump() }

    /** 71b/1.1 Auto-start Active Mode when Jarvis opens (e.g. from a Google Home Routine or launcher). */
    var wakeActiveOnOpen: Boolean
        get() = store.get("wake_active_on_open") != "false"
        set(v) { store.set("wake_active_on_open", v.toString()); bump() }

    var neo4jUrl: String
        get() = store.get("neo4j_url").orEmpty()
        set(v) { store.set("neo4j_url", v.trim().ifEmpty { null }); forgetGraphChecks(); bump() }
    var neo4jUser: String
        get() = store.get("neo4j_user").orEmpty().ifEmpty { "neo4j" }
        set(v) { store.set("neo4j_user", v.trim().ifEmpty { null }); forgetGraphChecks(); bump() }
    var neo4jDatabase: String
        get() = store.get("neo4j_database").orEmpty().ifEmpty { "neo4j" }
        set(v) { store.set("neo4j_database", v.trim().ifEmpty { null }); forgetGraphChecks(); bump() }
    var neo4jPassword: String
        get() = platform.secrets.get("neo4j_password").orEmpty()
        set(v) { platform.secrets.set("neo4j_password", v.ifEmpty { null }); forgetGraphChecks(); bump() }

    /**
     * 145/40.102 Encrypted form draft for the database password screen. Never touches the working saved login
     * or calls [forgetGraphChecks], so leaving the screen keeps what was typed/pasted without flipping sign-in state.
     */
    var neo4jLoginDraft: Neo4jLoginDraft?
        get() {
            val raw = platform.secrets.get("neo4j_login_draft") ?: return null
            val obj = parseJson(raw) as? JsonObject ?: return null
            val draft = Neo4jLoginDraft(
                url = obj.str("url").orEmpty(),
                user = obj.str("user").orEmpty(),
                password = obj.str("password").orEmpty(),
                database = obj.str("database").orEmpty(),
            )
            return draft.takeUnless { it.isEmpty }
        }
        set(v) {
            if (v == null || v.isEmpty) {
                platform.secrets.set("neo4j_login_draft", null)
            } else {
                val json = buildJsonObject {
                    put("url", v.url)
                    put("user", v.user)
                    put("password", v.password)
                    put("database", v.database)
                }.toString()
                platform.secrets.set("neo4j_login_draft", json)
            }
        }

    // What the last check of the database found. A new address or login makes both stale.
    /** The last "Save and test" reached the database with this login. */
    var graphConnected: Boolean
        get() = store.get("graph_connected") == "true"
        set(v) { store.set("graph_connected", v.toString()); bump() }

    /** The database has the Jarvis schema (the Archive node exists). */
    var graphReady: Boolean
        get() = store.get("graph_ready") == "true"
        set(v) { store.set("graph_ready", v.toString()); bump() }

    /** What the last check found the database to be ([MemorySchema.Layout] name), or null if not checked. */
    var graphLayout: String?
        get() = store.get("graph_layout")
        set(v) { store.set("graph_layout", v); bump() }

    /** The schema version this database was brought to ([MemorySchema.VERSION]); 1 = the first setup. Forgotten with the login, so a new database is checked again. */
    var schemaVersion: Int
        get() = store.get("schema_version")?.toIntOrNull() ?: 1
        set(v) { store.set("schema_version", v.toString()) }

    /** T26: Amount at or above which a bill counts as "big" for the weekly early warning. */
    var bigBillThreshold: Double
        get() = store.get("big_bill_threshold")?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: CalendarSchedule.DEFAULT_BIG_BILL_THRESHOLD
        set(v) {
            val clean = v.takeIf { it > 0.0 && it.isFinite() } ?: CalendarSchedule.DEFAULT_BIG_BILL_THRESHOLD
            store.set("big_bill_threshold", clean.toString())
            bump()
        }

    private fun forgetGraphChecks() { store.set("graph_connected", null); store.set("graph_ready", null); store.set("graph_layout", null); store.set("schema_version", null) }

    // ---- the Gemini steps of setup
    /**
     * The Google email Gemini and AI Studio pages open as by default (see [GeminiLinks]): what the person knows, never an account number. Empty until they give one, and then pages open as
     * the browser's own account. A key may have its own ([PageTweak.email]). Setting it also adds it to [googleEmails].
     */
    var googleEmail: String
        get() = store.get("google_email").orEmpty()
        set(v) {
            val email = v.trim().lowercase()
            store.set("google_email", email.ifEmpty { null })
            if (GeminiLinks.isEmail(email)) rememberGoogleEmail(email)
            bump()
        }

    /** The email Gemini pages open as, or null for the browser's own account. */
    fun webEmail(): String? = googleEmail.takeIf { GeminiLinks.isEmail(it) }

    /** The user says the memory connector is added in the Gemini app (the app cannot see it). */
    var connectorAdded: Boolean
        get() = store.get("connector_added") == "true"
        set(v) { store.set("connector_added", v.toString()); bump() }

    /** The Gemini test ran: Gemini wrote to this database, so the connector and the skill both work. */
    var geminiTested: Boolean
        get() = store.get("gemini_tested") == "true"
        set(v) { store.set("gemini_tested", v.toString()); bump() }

    /** The user chose to use only this phone: the Gemini steps are skipped. */
    var geminiSkipped: Boolean
        get() = store.get("gemini_skipped") == "true"
        set(v) { store.set("gemini_skipped", v.toString()); bump() }

    /** A Gemini test in progress: the word its message carries and when it was sent. */
    var geminiTestToken: String?
        get() = state.geminiTestToken
        set(v) { state.geminiTestToken = v }
    var geminiTestAt: Long
        get() = state.geminiTestAt
        set(v) { state.geminiTestAt = v }

    /** The user says the Jarvis skill is in their Gemini app (the app cannot see it). It ends the setup step, and makes hand-off available even when this phone is not connected to memory. */
    var skillAdded: Boolean
        get() = store.get("skill_added") == "true"
        set(v) { store.set("skill_added", v.toString()); bump() }

    /** Set when `jarvis` is recreated in Chrome; cleared once Contract.skill_version matches expected or user finishes Verify. */
    var skillPendingVerify: Boolean
        get() = state.skillPendingVerify
        set(v) { state.skillPendingVerify = v }

    /** Local pushed version for non-Neo4j helper skills (e.g. jarvis-usage) so they never trigger Contract-based SkillWarnPill. */
    fun skillLocalVersion(name: String): Int =
        store.get("skill_local_v_$name")?.toIntOrNull() ?: 0

    /** 103/1.3 How the last Recreate of this skill went: "" (never), "queued", "running", "ok", or "failed: why". */
    fun skillRecreate(name: String): String = store.get("skill_recreate_$name").orEmpty()

    fun setSkillRecreate(name: String, status: String) {
        store.set("skill_recreate_$name", status.ifEmpty { null })
        bump()
    }

    /** 103/1.5 Whether Gemini's Skills page listed this skill the last time it was read: "" (never read), "yes" or "no". */
    fun skillInGemini(name: String): String = store.get("skill_in_gemini_$name").orEmpty()

    fun setSkillInGemini(name: String, status: String) {
        store.set("skill_in_gemini_$name", status.ifEmpty { null })
        bump()
    }

    fun setSkillLocalVersion(name: String, version: Int) {
        store.set("skill_local_v_$name", if (version <= 0) null else version.toString())
        bump()
    }

    /** The person says an Aura snapshot of this database was taken (optional: the app cannot see it, and does not require it). */
    var snapshotAttested: Boolean
        get() = state.snapshotAttested
        set(v) { state.snapshotAttested = v }

    /** The last complete backup that passed [BackupCheck]: what the database held then, and the file it went to. The erase compares the database with these. */
    val backupNodes: Long get() = state.backupNodes
    val backupRelationships: Long get() = state.backupRelationships
    val backupComplete: Boolean get() = state.backupComplete
    val backupFile: String? get() = state.backupFile

    fun recordBackup(nodes: Long, relationships: Long, complete: Boolean, file: String?) =
        state.recordBackup(nodes, relationships, complete, file)

    /** The app's part of the conversion ran to the end in this database and its checks passed. */
    var convertDone: Boolean
        get() = state.convertDone
        set(v) { state.convertDone = v }

    /** The last known stage of the conversion ([ConvertStage] name), read from the database by the convert screen, so Settings and Setup can say where it stands. */
    var convertStage: String?
        get() = state.convertStage
        set(v) { state.convertStage = v }

    /** The user has no earlier memory to convert (or does not want to): the optional convert step is skipped. */
    var convertSkipped: Boolean
        get() = store.get("convert_skipped") == "true"
        set(v) { store.set("convert_skipped", v.toString()); bump() }

    /** The user hid the setup card. */
    var setupHidden: Boolean
        get() = store.get("setup_hidden") == "true"
        set(v) { store.set("setup_hidden", v.toString()); bump() }

    fun connection() = Neo4jConnection(neo4jUrl, neo4jUser, neo4jPassword, neo4jDatabase)
    /** Returning user already has a saved MCP OAuth URL or Neo4j bolt/http address. */
    val hasSavedMemoryConfig: Boolean
        get() = mcpUrl.isNotBlank() || neo4jUrl.isNotBlank()
    /** The phone can reach the database: signed in to the MCP address, or a password login is filled in. */
    val neo4jConfigured: Boolean
        get() = when (connectionMode) {
            ConnectionMode.OAUTH -> mcpUrl.isNotBlank() && oauthSignedIn
            ConnectionMode.PASSWORD -> connection().configured
        }

    val memoryState: MemoryState
        get() = when {
            !neo4jConfigured -> MemoryState.NO_LOGIN
            !graphConnected -> MemoryState.UNTESTED
            !graphReady -> MemoryState.NOT_SET_UP
            else -> MemoryState.READY
        }

    // ---- Google users, to open Google's websites as the right one
    private fun nextId(): String {
        val n = (store.get("acct_seq")?.toIntOrNull() ?: 0) + 1
        store.set("acct_seq", n.toString())
        return "a$n"
    }

    private fun parseList(text: String?): List<JsonObject> = try {
        (Json.parseToJsonElement(text ?: return emptyList()) as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.intOrNull

    private fun rememberGoogleEmail(email: String) {
        val saved = stringList(store.get("google_emails"))
        if (email !in saved) store.set("google_emails", stringListJson(saved + email))
    }

    /**
     * The Google users the person has given, the default first. An email is used to open a Google website as that user ([GeminiLinks]) and for nothing else: it is not a key and is never
     * sent to a model. A key picks one of them on its own card.
     */
    fun googleEmails(): List<String> {
        val saved = stringList(store.get("google_emails")).filter { GeminiLinks.isEmail(it) }
        val default = webEmail()
        return ((listOfNotNull(default) + saved)).distinct()
    }

    /** Adds [email] to the list (it becomes the default when there is none yet, or when [makeDefault]). False when it is not an email. */
    fun addGoogleEmail(email: String, makeDefault: Boolean = false): Boolean {
        val e = email.trim().lowercase()
        if (!GeminiLinks.isEmail(e)) return false
        rememberGoogleEmail(e)
        if (makeDefault || webEmail() == null) googleEmail = e else bump()
        return true
    }

    /** 109/1.1 The Google accounts that have the wake routine in Google Home, with the time it was set up there (email to epoch ms). Only the person's own list of emails; it is never sent to a model. */
    fun routineAccounts(): Map<String, Long> = RoutineAccounts.decode(store.get("routine_accounts").orEmpty())

    fun markRoutineAccount(email: String, atMs: Long) { store.set("routine_accounts", RoutineAccounts.encode(RoutineAccounts.mark(routineAccounts(), email, atMs))); bump() }

    /** Removes [email]. A key that used it opens pages as the default again; if it was the default, the next one in the list is. */
    fun removeGoogleEmail(email: String) {
        val e = email.trim().lowercase()
        store.set("google_emails", stringListJson(stringList(store.get("google_emails")).filter { it != e }))
        if (webEmail() == e) store.set("google_email", stringList(store.get("google_emails")).firstOrNull())
        for (p in Provider.entries) for (k in readKeys(p)) if (k.page.email == e) setPageTweak(p, k.id, PageTweak(null, k.page.url))
        store.set("routine_accounts", RoutineAccounts.encode(RoutineAccounts.forget(routineAccounts(), e)))
        bump()
    }

    // ---- keys: named, several per provider, one in use
    /** One saved key. Its secret is never in this object. [page] says which page "make a key" opens for it (see [PageTweak]). */
    data class KeyEntry(val id: String, val label: String, val hasKey: Boolean, val page: PageTweak)

    private class RawKey(val id: String, val label: String, val page: PageTweak)

    private fun keysStore(p: Provider) = "keys_${p.name}"
    private fun activeKeyStore(p: Provider) = "activekey_${p.name}"
    private fun secretKey(p: Provider, id: String) = "acct_key_${p.name}_$id"
    private fun healthStore(p: Provider, id: String) = "health_${p.name}_$id"
    private fun pingStore(p: Provider, id: String) = "ping_${p.name}_$id"
    private fun keyRefusedStore(p: Provider, id: String) = "kref_${p.name}_$id"

    private fun readKeys(p: Provider): List<RawKey> {
        val saved = store.get(keysStore(p)) ?: return migrateKeys(p)
        return parseList(saved).mapNotNull { o ->
            val id = o.text("id") ?: return@mapNotNull null
            RawKey(id, o.text("label").orEmpty(), PageTweak(o.text("email"), o.text("url")))
        }
    }

    private fun writeKeys(p: Provider, list: List<RawKey>) {
        store.set(keysStore(p), JsonArray(list.map { k ->
            buildJsonObject { put("id", k.id); put("label", k.label); k.page.email?.let { put("email", it) }; k.page.url?.let { put("url", it) } }
        }).toString())
    }

    /**
     * What was there before keys had names of their own: accounts that carried a key (Gemini's also carried the browser number), and the single slots of
     * Groq and OpenRouter. Each key keeps its secret (same storage name) and becomes a named key; a Gemini key keeps opening AI Studio as the account it was made under.
     */
    private fun migrateKeys(p: Provider): List<RawKey> {
        val old = parseList(store.get("accounts_${p.name}")).mapNotNull { o -> o.text("id")?.let { Triple(it, o.text("label").orEmpty(), o.number("number")) } }
        val keys: List<RawKey> = when (p) {
            Provider.GEMINI -> old.filter { !platform.secrets.get(secretKey(p, it.first)).isNullOrBlank() }
                .map { (id, label, _) -> RawKey(id, if (label == "My Google account") "Gemini key" else label, PageTweak()) }
                .ifEmpty {
                    geminiKey()?.takeIf { it.isNotBlank() }?.let { k ->
                        val id = nextId(); platform.secrets.set(secretKey(p, id), k); listOf(RawKey(id, "Gemini key", PageTweak()))
                    } ?: emptyList()
                }
            else -> if (old.isNotEmpty()) old.map { (id, label, _) -> RawKey(id, label, PageTweak()) } else {
                val legacy = if (p == Provider.GROQ) "groq_key" else "openrouter_key"
                platform.secrets.get(legacy)?.takeIf { it.isNotBlank() }?.let { k ->
                    val id = nextId(); platform.secrets.set(secretKey(p, id), k); platform.secrets.set(legacy, null); listOf(RawKey(id, "Key 1", PageTweak()))
                } ?: emptyList()
            }
        }
        writeKeys(p, keys)
        val oldActive = store.get("active_${p.name}")
        val active = keys.firstOrNull { it.id == oldActive } ?: keys.firstOrNull { p == Provider.GEMINI && platform.secrets.get(secretKey(p, it.id)) == geminiKey() } ?: keys.firstOrNull()
        store.set(activeKeyStore(p), active?.id)
        if (p != Provider.GEMINI) { store.set("accounts_${p.name}", null); store.set("active_${p.name}", null) }
        return keys
    }

    fun keyEntries(p: Provider): List<KeyEntry> = readKeys(p).map { KeyEntry(it.id, it.label, !platform.secrets.get(secretKey(p, it.id)).isNullOrBlank(), it.page) }

    fun activeKey(p: Provider): KeyEntry? {
        val list = keyEntries(p)
        return list.firstOrNull { it.id == store.get(activeKeyStore(p)) } ?: list.firstOrNull()
    }

    fun keyValue(p: Provider, id: String): String? = platform.secrets.get(secretKey(p, id))?.takeIf { it.isNotBlank() }

    /** Whether another key of [p] can be saved: at most [MAX_KEYS], one per account worth keeping. */
    fun canAddKey(p: Provider) = readKeys(p).size < MAX_KEYS

    /**
     * Adds a key and makes it the one in use unless [activate] is false (the first key is always in use). A blank [label] becomes "Key 2" and so on. Up to [MAX_KEYS] keys per provider (check
     * [canAddKey] first): keys from several accounts of a provider are used in turn, see [rotateKey].
     */
    fun addKey(p: Provider, label: String, secret: String?, page: PageTweak = PageTweak(), activate: Boolean = true): KeyEntry {
        val list = readKeys(p).toMutableList()
        check(list.size < MAX_KEYS) { "At most $MAX_KEYS keys for ${p.label}" }
        val id = nextId()
        list += RawKey(id, label.trim().ifEmpty { "Key ${list.size + 1}" }, page.cleaned())
        writeKeys(p, list)
        secret?.trim()?.takeIf { it.isNotEmpty() }?.let { platform.secrets.set(secretKey(p, id), it) }
        if (activate || list.size == 1) useKey(p, id) else bump()
        return keyEntries(p).first { it.id == id }
    }

    /** Makes [id] the key requests use. Gemini's also becomes the app's own key (voice and the local models use it), and the quota pause (it belonged to the old key) is lifted. */
    fun useKey(p: Provider, id: String) {
        if (readKeys(p).none { it.id == id }) return
        store.set(activeKeyStore(p), id)
        if (p == Provider.GEMINI) keyValue(p, id)?.let { setGeminiKey(it); geminiQuotaUntil = 0 }
        bump()
    }

    fun renameKey(p: Provider, id: String, label: String) {
        writeKeys(p, readKeys(p).map { if (it.id == id) RawKey(it.id, label.trim().ifEmpty { it.label }, it.page) else it }); bump()
    }

    fun setPageTweak(p: Provider, id: String, page: PageTweak) {
        writeKeys(p, readKeys(p).map { if (it.id == id) RawKey(it.id, it.label, page.cleaned()) else it }); bump()
    }

    /** Replaces (or, with an empty value, removes) a key's secret. A new secret starts afresh: what was known about the old one no longer applies. */
    fun setKeySecret(p: Provider, id: String, secret: String?) {
        val v = secret?.trim()?.ifEmpty { null }
        platform.secrets.set(secretKey(p, id), v)
        store.set(healthStore(p, id), null); store.set(pingStore(p, id), null); store.set(keyRestStore(p, id), null); store.set(keyRefusedStore(p, id), null)
        forgetKeyGroup(p, id) // 20/3.4 a new secret may be another account
        if (p == Provider.GEMINI && v != null && activeKey(p)?.id == id) { setGeminiKey(v); geminiQuotaUntil = 0 }
        bump()
    }

    // ---- several accounts of one provider: when a key is out of limit, the next one is used

    private fun keyRestStore(p: Provider, id: String) = "keyrest_${p.name}_$id"

    /** When key [id] may be tried again after it hit its limit (or was refused); 0 when it is not resting. */
    fun keyRestUntil(p: Provider, id: String, now: Long = platform.nowMillis()): Long = (store.get(keyRestStore(p, id))?.toLongOrNull() ?: 0L).takeIf { it > now } ?: 0L

    /** Puts key [id] aside until [until]: [rotateKey] skips it. */
    fun restKey(p: Provider, id: String, until: Long) { store.set(keyRestStore(p, id), until.toString()); bump() }

    /** Brings key [id] back at once (the person asked to use it, or replaced its secret). */
    fun wakeKey(p: Provider, id: String) { store.set(keyRestStore(p, id), null); bump() }

    /** 78/2.1 Whether key [id] of [p] was refused by the provider (from a key test or a real call). */
    fun keyRefused(p: Provider, id: String): Boolean = store.get(keyRefusedStore(p, id)) == "true"

    /** 78/2.1 Marks whether key [id] of [p] was refused (only writes when it changes). */
    fun setKeyRefused(p: Provider, id: String, refused: Boolean) {
        if (keyRefused(p, id) == refused) return
        store.set(keyRefusedStore(p, id), if (refused) "true" else null)
        bump()
    }

    /**
     * Switches [p] to its next key that is not resting (and has a secret), in the order they were added, and says which. Null when there is none: every other key is resting too, or there is
     * only one. What was held against the old key (a model resting after its limit, the account's daily allowance, Gemini's quota pause) belonged to that account, so it is lifted: the same
     * model is tried at once on the new key. The key put aside comes back by itself when its time is up.
     */
    fun rotateKey(p: Provider, now: Long = platform.nowMillis()): KeyEntry? {
        val list = keyEntries(p)
        val active = activeKey(p) ?: return null
        val at = list.indexOfFirst { it.id == active.id }
        // 20/3.4 a key of the same account shares the allowance that just ran out: it is no way out
        val next = (list.drop(at + 1) + list.take(at)).firstOrNull { it.hasKey && keyRestUntil(p, it.id, now) == 0L && keyGroup(p, it.id) != keyGroup(p, active.id) } ?: return null
        useKey(p, next.id)
        clearProviderRests(p)
        return next
    }

    /** Forgets that models of [p] were resting or held, because the key they failed on is not the one in use any more. */
    private fun clearProviderRests(p: Provider) {
        for (o in ModelCatalog.listed(customModels).filter { it.provider == p }) {
            val st = modelStats(o.ref)
            if (st.restUntil != 0L || st.restStep != 0) store.set("mstat_" + o.ref.encode(), st.copy(restUntil = 0, restStep = 0).encode())
        }
        if (p == Provider.OPENROUTER) { store.set("free_until", null); store.set("free_used", null) }
        bump()
    }

    /** Removes a key. If the one in use goes, the first left is used. */
    fun removeKey(p: Provider, id: String) {
        val wasActive = activeKey(p)?.id == id
        platform.secrets.set(secretKey(p, id), null)
        store.set(healthStore(p, id), null); store.set(pingStore(p, id), null); store.set(keyRestStore(p, id), null); store.set(keyRefusedStore(p, id), null)
        forgetKeyGroup(p, id)
        writeKeys(p, readKeys(p).filter { it.id != id })
        if (wasActive) {
            val next = readKeys(p).firstOrNull()
            if (next != null) useKey(p, next.id) else store.set(activeKeyStore(p), null)
        }
        bump()
    }

    /** The page "make a key" opens for key [id] (or for the key in use when null): its own tweak, else the default for the provider. */
    fun keyPage(p: Provider, id: String? = null): String {
        val entry = id?.let { i -> keyEntries(p).firstOrNull { it.id == i } } ?: activeKey(p)
        return ProviderLinks.keysPage(p, entry?.page ?: PageTweak(), webEmail())
    }

    /** The Google email AI Studio's other pages open as for the Gemini key in use: its own, else the default. */
    fun studioEmail(): String? = activeKey(Provider.GEMINI)?.page?.email ?: webEmail()

    /** The Google user key [id] opens pages as: its own choice, else the default (null: the browser's own account). */
    fun keyEmail(p: Provider, id: String): String? = keyEntries(p).firstOrNull { it.id == id }?.page?.email ?: webEmail()

    // ---- 20/3.4 keys grouped by account, 20/2.3 grades, 20/3.1 the ledger's store

    /** The store the usage ledger keeps its day counts and learned limits in (20/3.1). */
    val ledgerStore: KeyValueStore get() = store

    /**
     * The account key [id] of [p] belongs to: the owner's word ("same account as that key", [setKeySameAs]), else the organisation a refusal named ([noteKeyOrg], a hash, never shown), else
     * the key alone. Keys of one group share one allowance (20/3.4).
     */
    fun keyGroup(p: Provider, id: String, depth: Int = 0): String {
        val other = store.get("kgrp_same_${p.name}_$id")
        if (other != null && depth < 4 && readKeys(p).any { it.id == other }) return keyGroup(p, other, depth + 1)
        store.get("kgrp_org_${p.name}_$id")?.let { return "org:$it" }
        // a replaced secret may be another account: the key's own group starts again (its usage and learned limits are under the old name)
        val epoch = store.get("kgrp_epoch_${p.name}_$id")?.toIntOrNull() ?: 0
        return if (epoch > 0) "key:$id.$epoch" else "key:$id"
    }

    /** The owner says key [id] is from the same account (one Google project, one Groq organisation) as key [other]; null forgets it. */
    fun setKeySameAs(p: Provider, id: String, other: String?) {
        store.set("kgrp_same_${p.name}_$id", other?.takeIf { it != id && readKeys(p).any { k -> k.id == it } }); bump()
    }

    /** Who key [id] was told it is the same as, if the owner said so. */
    fun keySameAs(p: Provider, id: String): String? = store.get("kgrp_same_${p.name}_$id")

    /** A refusal named the organisation key [id] belongs to (as a hash): keys that name the same one are one group. */
    fun noteKeyOrg(p: Provider, id: String, orgHash: String) {
        if (store.get("kgrp_org_${p.name}_$id") != orgHash) { store.set("kgrp_org_${p.name}_$id", orgHash); bump() }
    }

    private fun forgetKeyGroup(p: Provider, id: String) {
        store.set("kgrp_same_${p.name}_$id", null); store.set("kgrp_org_${p.name}_$id", null)
        store.set("kgrp_epoch_${p.name}_$id", ((store.get("kgrp_epoch_${p.name}_$id")?.toIntOrNull() ?: 0) + 1).toString())
    }

    /** What the eval found for [ref] and [role] (20/2.3), kept here or shipped ([Grades.shipped]); null when neither. A stale one is the caller's to treat as untested ([Grades.effective]). */
    fun grade(ref: ModelRef, role: ModelPool.Role): GradeRecord? {
        store.get("mgrade_${ref.encode()}_${role.name}")?.split('|')?.takeIf { it.size == 3 }?.let { v ->
            return GradeRecord(ref, role, Grade.entries.firstOrNull { it.name == v[0] } ?: return@let, v[1], v[2])
        }
        return Grades.shipped.firstOrNull { it.model == ref && it.role == role }
    }

    fun setGrade(r: GradeRecord) { store.set("mgrade_${r.model.encode()}_${r.role.name}", "${r.grade.name}|${r.hash}|${r.at}"); bump() }

    // What the app last learned about each key: from a real request or from the key test. Shown by the key's name wherever the key appears.
    fun keyHealth(p: Provider, id: String): KeyHealth? = parseList("[" + (store.get(healthStore(p, id)) ?: "") + "]").firstOrNull()?.let { o ->
        val kindName = o.text("kind")
        val kind = kindName?.let { k -> PingKind.entries.firstOrNull { it.name == k } }
        KeyHealth((o["ok"] as? JsonPrimitive)?.contentOrNull == "true", o.text("note").orEmpty(), (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L, (o["partial"] as? JsonPrimitive)?.contentOrNull == "true", kind)
    }

    /** Remembers that key [id] worked or failed just now. Writes only when something changed, so a run of good requests does not redraw every screen. */
    fun noteKeyHealth(p: Provider, id: String, ok: Boolean, note: String, partial: Boolean = false, kind: PingKind? = null) {
        val before = keyHealth(p, id)
        val at = platform.nowMillis()
        if (before != null && before.ok == ok && before.note == note && before.partial == partial && before.kind == kind && at - before.at < 60_000) return
        store.set(healthStore(p, id), buildJsonObject {
            put("ok", ok); put("note", note.take(300)); put("at", at); put("partial", partial)
            if (kind != null) put("kind", kind.name)
        }.toString())
        bump()
    }

    /** The last test of key [id], one result per model. */
    fun pingResults(p: Provider, id: String): List<PingResult> = parseList(store.get(pingStore(p, id))).mapNotNull { o ->
        val model = o.text("model") ?: return@mapNotNull null
        PingResult(
            model, (o["ok"] as? JsonPrimitive)?.contentOrNull == "true", PingKind.entries.firstOrNull { it.name == o.text("kind") } ?: PingKind.OTHER,
            o.text("note").orEmpty(), (o["ms"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L, (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L,
        )
    }

    fun setPingResults(p: Provider, id: String, results: List<PingResult>) {
        store.set(pingStore(p, id), JsonArray(results.map { r ->
            buildJsonObject { put("model", r.model); put("ok", r.ok); put("kind", r.kind.name); put("note", r.note.take(160)); put("ms", r.ms); put("at", r.at) }
        }).toString())
        bump()
    }

    // ---- providers
    /** The key in use: Gemini's is the app's key (mirrored from the Gemini key in use); Groq's and OpenRouter's are the key in use. */
    fun key(p: Provider): String? = when (p) {
        Provider.GEMINI -> geminiKey()
        else -> activeKey(p)?.let { keyValue(p, it.id) }
    }?.takeIf { it.isNotBlank() }

    /** Saves a key on the key in use (adding one if there is none). Gemini's is set on the first screen too; both end up on the same key. */
    fun setKey(p: Provider, value: String) {
        val active = activeKey(p) ?: if (value.isBlank()) return else addKey(p, "", value)
        setKeySecret(p, active.id, value)
    }

    val keys: Set<Provider> get() = Provider.entries.filter { key(it) != null }.toSet()

    /** Where the person got to inside one part of the setup wizard (0 is its first step), so leaving and coming back resumes there. */
    fun wizardStep(part: String): Int = store.get("wizard_$part")?.toIntOrNull() ?: 0

    fun setWizardStep(part: String, step: Int) { store.set("wizard_$part", step.toString()) }

    /** The providers that still have no key and need one: Jarvis asks for Gemini before it opens. Optional providers (Groq, OpenRouter, NVIDIA) are never asked for. */
    fun missingKeys(): List<Provider> = Provider.entries.filter { !it.optional && key(it) == null }

    // ---- the toggle and the Gemini hand-off
    /** "Powerful models": everything runs on this phone, Groq and OpenRouter may be used, nothing is handed to the Gemini app. */
    var powerful: Boolean
        get() = store.get("powerful") == "true"
        set(v) { store.set("powerful", v.toString()); if (!v) store.set("power_unlocked", "false"); bump() }

    /**
     * "Everything on this phone" is locked: greyed out and off until the person types [POWER_CODE]. It spends the free allowances of every provider, so it takes a deliberate step. This is a speed bump
     * against doing it by accident, not security: the code is in the app. Turning the switch off locks it again.
     */
    var powerUnlocked: Boolean
        get() = store.get("power_unlocked") == "true"
        set(v) { store.set("power_unlocked", v.toString()); bump() }

    /** Unlocks the switch when [code] is right. */
    fun unlockPower(code: String): Boolean {
        if (code.trim() != POWER_CODE) return false
        powerUnlocked = true
        return true
    }

    /** Once, on the first run of a version with the lock: a switch that was left on goes off, and then needs the code like everyone's. */
    fun lockPowerOnce() {
        if (store.get("power_gate") != null) return
        store.set("power_gate", "1")
        if (store.get("powerful") == "true") store.set("powerful", "false")
        bump()
    }

    val enabled get() = neo4jConfigured || skillAdded

    // ---- models
    /**
     * The models ticked for a kind of request, in the lists' order (newest first within a provider). Until the person ticks or unticks anything these are the suggested
     * ones ([ModelCatalog.suggested]). The first one whose provider is allowed and has a key runs the request; if it fails the next ticked one does. An old single pick
     * (the dropdown before ticks) is kept as ticked, with the suggested ones, the first time this is read.
     */
    fun chosen(c: TaskClass): List<ModelRef> {
        switchOffHydrogenOnce()
        val listed = ModelCatalog.listed(customModels).map { it.ref }
        val stored = store.get("chosen_${c.name}")
        if (stored == null) {
            val old = ModelRef.decode(store.get("pick_${c.name}"))
            if (old == null) return ModelCatalog.suggested(c)
            val migrated = (listOf(old) + ModelCatalog.suggested(c)).distinct()
            store.set("chosen_${c.name}", stringListJson(migrated.map { it.encode() })); store.set("pick_${c.name}", null)
            return listed.filter { it in migrated }
        }
        val set = stringList(stored).mapNotNull { ModelRef.decode(it) }.toSet()
        return listed.filter { it in set }
    }

    /**
     * Gemini 4 Hydrogen is no longer ticked by default. A phone that already holds its own ticks may have it ticked from the days it was the default, so it is
     * unticked there once; ticking it again afterwards sticks.
     */
    private fun switchOffHydrogenOnce() {
        if (store.get(HYDROGEN_OFF) != null) return
        store.set(HYDROGEN_OFF, "done")
        val hydrogen = ModelRef(Provider.GEMINI, "gemini-4-hydrogen")
        for (c in TaskClass.entries) {
            val stored = store.get("chosen_${c.name}") ?: continue
            val refs = stringList(stored).mapNotNull { ModelRef.decode(it) }
            if (hydrogen in refs) store.set("chosen_${c.name}", stringListJson((refs - hydrogen).map { it.encode() }))
        }
    }

    // ---- ranking: what the phone has seen of each model, and the person's say (pin, automatic or by hand)

    /** The order is always automatic (tests and real requests decide it). */
    /** 110/1.1 Fixed: never stored and not offered in Settings; a plain field only so a test can assign it. */
    var autoRanking: Boolean = SettingsDefaults.AUTO_RANKING

    /** The model put on top of the list for [c], if the person chose one. */
    fun pinned(c: TaskClass): ModelRef? = ModelRef.decode(store.get("pin_${c.name}"))

    fun setPinned(c: TaskClass, m: ModelRef?) { store.set("pin_${c.name}", m?.encode()); bump() }

    fun modelStats(m: ModelRef): ModelStats = ModelStats.decode(store.get("mstat_" + m.encode()))

    /** Adds what just happened with [m] to its record (and sets or clears its rest). Screens redraw. */
    fun noteModelOutcome(m: ModelRef, o: ModelOutcome) {
        store.set("mstat_" + m.encode(), modelStats(m).with(o).encode())
        // A request on a free model counts against the account's daily allowance (a refused one does not). A test is two requests when it passes: the call and its answer to the tool result.
        if (m.isFreeLimited && o.kind != PingKind.QUOTA && o.kind != PingKind.KEY && o.kind != PingKind.MODEL) noteFreeUse(o.at, if (o.test && o.ok) 2 else 1)
        // A request too big for one model of a provider's plan is very likely too big for its other models (the same plan, similar limits): they are held back for a day,
        // so the next request does not spend a call on each. The model that said so is held for a week; the others are tried again tomorrow.
        if (!o.ok && o.kind == PingKind.TOO_LARGE) {
            val until = o.at + 86_400_000L
            ModelCatalog.listed(customModels).filter { it.provider == m.provider && it.ref != m }.forEach { other ->
                val st = modelStats(other.ref)
                if (st.tooLargeUntil < until) store.set("mstat_" + other.ref.encode(), st.copy(tooLargeUntil = until).encode())
            }
        }
        bump()
    }

    // ---- the free requests of OpenRouter: one small allowance a day for the whole account

    /** Requests a day OpenRouter allows on its free models: 50 without credit, 1000 once $10 of credit was added (learned from its refusal, 50 until then). */
    val freeCap: Int get() = store.get("free_cap")?.toIntOrNull()?.takeIf { it > 0 } ?: FREE_DAILY_REQUESTS

    /** The allowance is counted per UTC day. */
    private fun utcDay(now: Long) = now.floorDiv(86_400_000L)

    /** Free requests this phone has spent today (UTC): what it made itself, which may be less than the account's total when another app uses the same key. */
    fun freeUsed(now: Long): Int {
        val v = store.get("free_used")?.split(':') ?: return 0
        return if (v.getOrNull(0)?.toLongOrNull() == utcDay(now)) v.getOrNull(1)?.toIntOrNull() ?: 0 else 0
    }

    fun noteFreeUse(now: Long, n: Int = 1) { store.set("free_used", "${utcDay(now)}:${freeUsed(now) + n}"); bump() }

    /** When the allowance is back, while OpenRouter has refused a request for it; 0 when it has not (or it is back). */
    fun freeHeldUntil(now: Long): Long = (store.get("free_until")?.toLongOrNull() ?: 0L).takeIf { it > now } ?: 0L

    /** OpenRouter said the day's free requests are used up: every free model of it is held until [d] says it lifts (else the next UTC midnight). */
    fun noteFreeLimit(now: Long, d: DailyLimit) {
        store.set("free_until", (if (d.resetAt > now) d.resetAt else (utcDay(now) + 1) * 86_400_000L).toString())
        if (d.cap > 0) store.set("free_cap", d.cap.toString())
        bump()
    }

    /** Forgets today's count (the key is another account's). */
    fun clearFreeUse() { store.set("free_used", null); bump() }

    /** Forgets the hold (a new key, or the person added credit): the next request finds out. */
    fun clearFreeLimit() { store.set("free_until", null); bump() }

    fun freeRemaining(now: Long): Int = if (freeHeldUntil(now) > 0) 0 else (freeCap - freeUsed(now)).coerceAtLeast(0)

    /** The free requests kept for what the person asks: background work (looking around, digests, tests) stops when only this many are left. */
    val freeReserve: Int get() = freeCap / 2

    /**
     * When [ref] may be asked again if the free allowance holds it now, else 0. A free OpenRouter model: all day once OpenRouter has refused for the limit; for background work
     * (looking around on its own, digests, retests) already when half the day's requests are gone, so the person's own requests have the rest.
     */
    fun freeBlockedUntil(ref: ModelRef, now: Long, background: Boolean): Long {
        if (!ref.isFreeLimited) return 0L
        freeHeldUntil(now).let { if (it > 0) return it }
        return if (background && freeRemaining(now) < freeReserve) (utcDay(now) + 1) * 86_400_000L else 0L
    }

    /** Forgets what was seen of [m] (a new key, or "test again from scratch"). */
    fun clearModelStats(m: ModelRef) { store.set("mstat_" + m.encode(), null); bump() }

    /**
     * A provider whose free limit is not per model and is small: one allowance is shared by every one of its models and it is used up quickly (OpenRouter's free models: 50 requests a
     * day for the whole account, 1000 once $10 of credit was added). It is shown greyed out and none of its models is ticked unless the person ticks it: a limit that small is spent in a
     * few requests whatever the model. Gemini's and Groq's limits are per model, so one model used up leaves the others; NVIDIA's is shared but about 40 requests a minute.
     */
    fun providerGreyedOut(p: Provider): Boolean = !p.perModelLimit && p == Provider.OPENROUTER && freeCap <= FREE_DAILY_REQUESTS

    /** The key for [p] works as far as is known: there is one and its last request or test did not say it is refused. */
    fun keyUsable(p: Provider): Boolean {
        if (key(p) == null) return false
        val active = activeKey(p) ?: return false
        return keyHealth(p, active.id)?.ok != false
    }

    /**
     * The allowed models for [c] in the order they are tried now: ranked when the order is automatic, else the lists' order with the one that last worked first. [background]: work the
     * person did not ask for, which leaves the free allowance's reserve alone ([freeBlockedUntil]).
     */
    fun ranked(c: TaskClass, now: Long, background: Boolean = false): List<Ranked> {
        val allowed = chosen(c).ifEmpty { ModelCatalog.suggested(c) }
        val limit = { ref: ModelRef -> freeBlockedUntil(ref, now, background) }
        if (autoRanking) return ModelRanker.order(c, allowed, ::modelStats, ::keyUsable, pinned(c), now, customModels, limit)
        val order = (listOfNotNull(lastWorking(c)).filter { it in allowed } + allowed).distinct()
        return ModelRanker.manual(order, ::modelStats, ::keyUsable, now, customModels, limit)
    }

    fun isChecked(c: TaskClass, m: ModelRef) = m in chosen(c)

    fun setChecked(c: TaskClass, m: ModelRef, on: Boolean) {
        val now = chosen(c).toMutableSet()
        if (on) now += m else now -= m
        store.set("chosen_${c.name}", stringListJson(now.map { it.encode() })); bump()
    }

    /** Ticks exactly [models] for [c] (names that are not in the lists are ignored when read back). */
    fun setChosen(c: TaskClass, models: List<ModelRef>) { store.set("chosen_${c.name}", stringListJson(models.map { it.encode() })); bump() }

    /** Back to the suggested models for [c]. */
    fun resetChosen(c: TaskClass) { store.set("chosen_${c.name}", null); store.set("pick_${c.name}", null); bump() }

    /** The person has ticked or unticked something for [c] (so the suggestions no longer apply). */
    fun hasOwnChoice(c: TaskClass) = store.get("chosen_${c.name}") != null

    /** Every model ticked for either kind of request, for a provider: what "the models in use" means. */
    fun inUse(p: Provider): List<String> = (chosen(TaskClass.LIGHT) + chosen(TaskClass.HEAVY)).filter { it.provider == p }.map { it.id }.distinct()

    fun custom(p: Provider): List<String> = stringList(store.get("custom_${p.name}"))
    val customModels: Map<Provider, List<String>> get() = Provider.entries.associateWith { custom(it) }.filterValues { it.isNotEmpty() }
    fun addCustom(p: Provider, id: String) {
        val v = id.trim()
        if (v.isEmpty() || v in custom(p)) return
        store.set("custom_${p.name}", stringListJson(custom(p) + v)); bump()
    }
    fun removeCustom(p: Provider, id: String) {
        // Untick it first, while it is still listed; a ticked name that is gone is simply not read back, but this keeps the stored list tidy.
        for (c in TaskClass.entries) if (hasOwnChoice(c) && isChecked(c, ModelRef(p, id))) setChecked(c, ModelRef(p, id), false)
        store.set("custom_${p.name}", stringListJson(custom(p) - id)); bump()
    }

    /** Whether a third-party provider may see `private` nodes (spec Q5; `vault` never). Off by default. */
    fun allowPrivate(p: Provider) = store.get("allow_private_${p.name}") == "true"
    fun setAllowPrivate(p: Provider, v: Boolean) { store.set("allow_private_${p.name}", v.toString()); bump() }

    /** The last model that answered, per class: where to fall back when a custom name is rejected. */
    fun lastWorking(c: TaskClass): ModelRef? = ModelRef.decode(store.get("last_${c.name}"))
    fun setLastWorking(c: TaskClass, m: ModelRef) { store.set("last_${c.name}", m.encode()) }

    /** The person asked Jarvis not to speak up on its own until this time (epoch ms); 0 = no such request. Wakes stay silent before it. */
    var quietUntil: Long
        get() = store.get("quiet_until")?.toLongOrNull() ?: 0L
        set(v) { store.set("quiet_until", v.toString()); bump() }

    // ---- speaking up on its own (the wake-ups)
    /** 104/1.1 On by default: a "Finish setup" page stands in front of the app while a required permission is off. Off: the page never shows (the Permissions screen still lists them). */
    var setupGate: Boolean
        get() = store.get("setup_gate") != "false"
        set(v) { store.set("setup_gate", v.toString()); bump() }

    /** 104/1.3 The owner said Gemini may control Google Home on this phone (the app cannot read that setting, so it is only what they confirmed on the Finish setup page). */
    var geminiHomeConfirmed: Boolean
        get() = store.get("gemini_home_confirmed") == "true"
        set(v) { store.set("gemini_home_confirmed", v.toString()); bump() }

    /** 103/1.1 Fixed on: "Recreate skill" in Chrome reads Gemini's Skills page as it looks since December 2026. */
    /** 110/1.1 Fixed: never stored and not offered in Settings; a plain field only so a test can assign it. */
    var geminiSkillsUiV2: Boolean = SettingsDefaults.GEMINI_SKILLS_UI_V2

    /** 14/8.2 The time of the last chat line already written to long-term memory as part of a Talk (epoch ms): later lines are the next talk. */
    var talksWrittenUntil: Long
        get() = state.talksWrittenUntil
        set(v) { state.talksWrittenUntil = v }

    /** 14/8.1 The items a conversation was about, with the time they came up (an item raised, marked, moved or planned): the Talk written for that stretch links to them. The last [MAX_TALK_ABOUT]. */
    fun talkAbout(): List<Pair<String, Long>> = try {
        (store.get("talk_about")?.let { Json.parseToJsonElement(it) as? JsonArray }).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            ((o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null) to ((o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L)
        }
    } catch (e: Exception) { emptyList() }
    /** Forgets the items talks were about (tests start from none: settings live in one store per test run). */
    internal fun clearTalkAbout() { store.set("talk_about", null); bump() }
    fun addTalkAbout(id: String, at: Long) {
        val all = (talkAbout().filterNot { it.first == id && at - it.second < 60_000L } + (id to at)).takeLast(MAX_TALK_ABOUT)
        store.set("talk_about", JsonArray(all.map { buildJsonObject { put("id", it.first); put("at", it.second.toString()) } }).toString()); bump()
    }
    /** 57/1.2 Removes [talkAbout] entries recorded at [at] for [ids] when an opening wake talk was interrupted before delivery. */
    fun removeTalkAbout(ids: Set<String>, at: Long) {
        if (ids.isEmpty()) return
        val all = talkAbout().filterNot { it.first in ids && it.second == at }
        store.set("talk_about", JsonArray(all.map { buildJsonObject { put("id", it.first); put("at", it.second.toString()) } }).toString()); bump()
    }

    /** 14/7.3 How long after a run of this kind the next may run (minutes): fixed to [Briefs.Kind.defaultCooldownMin]. */
    private val briefCooldownTest = HashMap<String, Int>()
    fun briefCooldownMinutes(kind: Briefs.Kind): Int = briefCooldownTest[kind.id] ?: kind.defaultCooldownMin
    internal fun setBriefCooldownMinutes(kind: Briefs.Kind, minutes: Int) { briefCooldownTest[kind.id] = minutes }

    /** 14/7.3 The last result of a kind with its time, for a run that is too soon. */
    fun briefLast(kind: Briefs.Kind): Briefs.Last? = try {
        (store.get("brief_last_${kind.id}")?.let { Json.parseToJsonElement(it) as? JsonObject })?.let { o ->
            Briefs.Last((o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return null, (o["text"] as? JsonPrimitive)?.contentOrNull ?: return null)
        }
    } catch (e: Exception) { null }
    fun saveBriefLast(kind: Briefs.Kind, last: Briefs.Last) {
        store.set("brief_last_${kind.id}", buildJsonObject { put("at", last.at.toString()); put("text", last.text.take(8_000)) }.toString()); bump()
    }

    private val MAX_TALK_ABOUT = 100

    companion object {
        /** The person's own hand-off to Gemini is "under way" this long after it starts (the Gemini app is opening, the helper is typing). */
        const val HAND_OFF_UNDER_WAY_MS = 10 * 60_000L
    }

    /** 14/7.5 The last runs, newest first (kept for tuning the cooldowns and the cost: [MAX_BRIEF_RUNS] of them). */
    fun briefRuns(): List<Briefs.Run> = try {
        (store.get("brief_runs")?.let { Json.parseToJsonElement(it) as? JsonArray }).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            Briefs.Run(s("kind") ?: return@mapNotNull null, s("at")?.toLongOrNull() ?: 0L, s("model").orEmpty(), s("calls")?.toIntOrNull() ?: 0, s("seconds")?.toIntOrNull() ?: 0, s("wrote") == "true", s("cooldown")?.toIntOrNull() ?: 0, s("chars")?.toIntOrNull() ?: 0)
        }
    } catch (e: Exception) { emptyList() }
    fun clearBriefRuns() { store.set("brief_runs", "[]"); bump() }
    fun addBriefRun(run: Briefs.Run) {
        val all = (listOf(run) + briefRuns()).take(Briefs.MAX_RUNS)
        store.set("brief_runs", JsonArray(all.map { r ->
            buildJsonObject { put("kind", r.kind); put("at", r.at.toString()); put("model", r.model); put("calls", r.calls.toString()); put("seconds", r.seconds.toString()); put("wrote", r.wrote.toString()); put("cooldown", r.cooldownMin.toString()); put("chars", r.chars.toString()) }
        }).toString()); bump()
    }

    /** 14/5.3 How many minutes after "I'm working on it" the reminder comes back (45 by default). */
    var workingGapMinutes: Int
        get() = store.get("working_gap_minutes")?.toIntOrNull()?.coerceIn(5, 8 * 60) ?: ReminderFollowUp.WORKING_GAP_MIN
        set(v) { store.set("working_gap_minutes", v.coerceIn(5, 8 * 60).toString()); bump() }

    /** 14/3.2 Fixed on: the first look of the day asks Gemini to refresh the Basics (one "Open Gemini" notification) when they were not written today. */
    val geminiBasicsMorning: Boolean get() = SettingsDefaults.GEMINI_BASICS_MORNING

    /** 14/3.2 When the phone last asked Gemini to refresh the Basics (epoch ms, 0 = never): the chat says "Basics refreshed ..." when the record turns out newer than this. */
    var basicsRequestedAt: Long
        get() = state.basicsRequestedAt
        set(v) { state.basicsRequestedAt = v }

    /** 10/6.1: the words of a message the model read as a journal entry, waiting for the person to say private, normal or not a journal. JSON, or null when nothing is waiting. */
    var journalAskJson: String?
        get() = store.get("journal_ask")?.takeIf { it.isNotEmpty() }
        set(v) { store.set("journal_ask", v ?: ""); bump() }

    /** Jarvis wakes itself, thinks, and speaks up when something is worth raising. 145/38.2 (ADR-028, 4): off on a new install; an existing one keeps what it had. */
    var proactive: Boolean
        get() = store.get("proactive")?.let { it != "false" } ?: com.kbhatiya999.jarvis.core.MergedChoices.existingInstall(store)
        set(v) { store.set("proactive", v.toString()); bump() }

    /** At most this many talks Jarvis starts in a day. 0 = no limit, which is the default (12/2.1). */
    /** 110/1.2 Derived, no longer chosen on its own. */
    private var dailyCapTest: Int? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var dailyCap: Int
        get() = dailyCapTest ?: (com.kbhatiya999.jarvis.core.MergedChoices.pace(store).dailyCap)
        set(v) { dailyCapTest = v }

    /**
     * 12/2.2 The memory's half of "reset everyone": the old daily limit (8 by default, or the person's Rarely/Balanced/Often) goes to none, once. The gap that used to sit here (`min_gap`) is the
     * one wait between talks in `ActiveMode.cooldownSeconds` now, so the old value is dropped.
     */
    fun resetLimitsOnce() {
        dropRemovedChoicesOnce()
        if (store.get("limits_reset") == "1") return
        store.set("limits_reset", "1") // 110/1.2 the limits are one choice now (Pace); nothing is reset to none any more
    }

    /** 128/1.2 "Run on this phone" has no switch any more. 145/40.118 Never flip a stored "proactive = false" back to "true". */
    private fun dropRemovedChoicesOnce() {
        if (store.get("removed_choices_reset") == "1") return
        store.set("removed_choices_reset", "1")
        // This install did NOT run the old reset that turned proactive back on, so never show the one-time card.
        store.set("proactive_reset_card_done", "1")
        if (store.get("powerful") == "true") store.set("powerful", "false")
        bump()
    }

    /**
     * 145/40.118 True once only for existing installs that already ran the old [dropRemovedChoicesOnce]
     * (which may have turned `proactive` from `"false"` back to `"true"`) and currently have `proactive` true.
     */
    val showProactiveResetCard: Boolean
        get() = store.get("removed_choices_reset") == "1" &&
            store.get("proactive_reset_card_done") != "1" &&
            proactive &&
            com.kbhatiya999.jarvis.core.MergedChoices.existingInstall(store)

    fun answerProactiveResetCard(keepOn: Boolean) {
        if (!keepOn) proactive = false
        store.set("proactive_reset_card_done", "1")
        bump()
    }

    /** Jarvis looks around at least every this many hours, even with nothing planned. */
    var floorHours: Int
        get() = store.get("floor_hours")?.toIntOrNull()?.coerceIn(1, 12) ?: 3
        set(v) { store.set("floor_hours", v.coerceIn(1, 12).toString()); bump() }

    /** 30/3.1 How many interruptions a day Jarvis may make on its own, talks and notifications together. 0 = no budget (as before the gate). The most urgent level may use [SpeakPolicy.DEFAULT_URGENT_RESERVE] more. */
    /** 110/1.2 Derived, no longer chosen on its own. */
    private var speakBudgetTest: Int? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var speakBudget: Int
        get() = speakBudgetTest ?: (com.kbhatiya999.jarvis.core.MergedChoices.pace(store).speakBudget)
        set(v) { speakBudgetTest = v }

    /** 30/3.1 The lowest urgency (0 to 3, [Urgency]) that earns a voice: fixed to [SpeakPolicy.DEFAULT_VOICE_FROM]. */
    /** 110/1.1 Fixed: never stored and not offered in Settings; a plain field only so a test can assign it. */
    var voiceFromUrgency: Int = SettingsDefaults.VOICE_FROM_URGENCY

    /** 30/3.3 Things due within this many minutes of a wake are raised in that one talk: fixed to [Batch.DEFAULT_WINDOW_MS]. */
    val batchWindowMinutes: Int get() = SettingsDefaults.BATCH_WINDOW_MINUTES

    /** 30/3.3 At most this many items are spoken in one talk; the rest are offered: fixed to [Batch.DEFAULT_MAX_SPOKEN]. */
    val batchMaxItems: Int get() = SettingsDefaults.BATCH_MAX_ITEMS

    /** 30/3.1 The gate's budget and voice threshold, from the settings above. */
    fun budget() = SpeakPolicy.Budget(perDay = speakBudget, voiceFromUrgency = voiceFromUrgency)

    /** 30/3.3 The batch window and the item count, from the settings above. */
    fun batchRules() = Batch.Rules(batchWindowMinutes * 60_000L, batchMaxItems)

    /** 30/3.2 The ledger of what Jarvis raised (phone prefs, 14 days; nothing is written to the graph). An unreadable one is an empty one. */
    fun ledger(): Ledger = Ledger.decode(store.get("speak_ledger"))

    fun saveLedger(l: Ledger) { store.set("speak_ledger", l.encode()); bump() }

    // ---- 40/4 ask windows, the neglect count and the heavy ask

    /**
     * 40/4.1 The local fallback for the ask windows, used only while the graph holds none (the graph's windows, written by Gemini from what the person said, always win): the hours Jarvis may bring things up on its
     * own (every day), how many interruptions a day and how many things in one talk. From = to with no counts is off. Hours are whole, 0 to 24.
     */
    /** 110/1.2 Derived, no longer chosen on its own. */
    private var askFromHourTest: Int? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var askFromHour: Int
        get() = askFromHourTest ?: (com.kbhatiya999.jarvis.core.SettingsMerged.askRange(com.kbhatiya999.jarvis.core.MergedChoices.quiet(store), freeFromHour).from)
        set(v) { askFromHourTest = v }
    /** 110/1.2 Derived, no longer chosen on its own. */
    private var askToHourTest: Int? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var askToHour: Int
        get() = askToHourTest ?: (com.kbhatiya999.jarvis.core.SettingsMerged.askRange(com.kbhatiya999.jarvis.core.MergedChoices.quiet(store), freeFromHour).to)
        set(v) { askToHourTest = v }
    /** 110/1.2 Derived, no longer chosen on its own. */
    private var askPerDayTest: Int? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var askPerDay: Int
        get() = askPerDayTest ?: (com.kbhatiya999.jarvis.core.MergedChoices.pace(store).askPerDay)
        set(v) { askPerDayTest = v }
    /** 110/1.2 Derived, no longer chosen on its own. */
    private var askPerGoTest: Int? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var askPerGo: Int
        get() = askPerGoTest ?: (com.kbhatiya999.jarvis.core.MergedChoices.pace(store).askPerGo)
        set(v) { askPerGoTest = v }

    fun askFallback(): AskWindows.Window? = AskWindows.fallback(askFromHour, askToHour, askPerDay, askPerGo)

    /** 40/6.2 How long before an anchor's prerequisites are due the readiness check comes (minutes): fixed to [ReadyChecks.DEFAULT_LEAD_MIN]. */
    val readyLeadMin: Int get() = SettingsDefaults.READY_LEAD_MIN

    /** 40/6.1 The person's sleep length in hours (0 = not given): with the next morning's anchor it gives the time to sleep by when no `sleep` anchor says it. */
    /** 110/1.2 Derived, no longer chosen on its own. */
    private var sleepHoursTest: Int? = null
    /** Derived (110/1.2); the field lets a test assign it and is never stored or offered. */
    var sleepHours: Int
        get() = sleepHoursTest ?: (com.kbhatiya999.jarvis.core.SettingsMerged.sleepHours(com.kbhatiya999.jarvis.core.MergedChoices.quiet(store)))
        set(v) { sleepHoursTest = v }

    /** 40/6.1 The hour (0 = not given) from which the person is usually free after their day's open-ended anchor (office): free slots are only worked out after it. */
    var freeFromHour: Int
        get() = store.get("free_from_hour")?.toIntOrNull()?.coerceIn(0, 23) ?: 0
        set(v) { store.set("free_from_hour", v.coerceIn(0, 23).toString()); bump() }

    /** 42/2.1 Phone-first editable daily anchors JSON (key `"phone_anchors"`), merged over `Basics.payload` and synced to `Person {id: 'me'}.anchors`. */
    var phoneAnchorsJson: String?
        get() = store.get("phone_anchors")?.takeIf { it.isNotBlank() }
        set(v) { store.set("phone_anchors", v?.takeIf { it.isNotBlank() }); bump() }

    fun phoneAnchors(): List<Basics.Anchor> = Basics.parseAnchorsJson(phoneAnchorsJson)

    fun savePhoneAnchors(anchors: List<Basics.Anchor>) {
        phoneAnchorsJson = if (anchors.isEmpty()) null else Basics.anchorsToJson(anchors)
    }

    /** 40/6.2 The readiness checks answered "ready" on this phone: key ([ReadyChecks.ackKey]) to when. Local and today-level; entries older than two days go. */
    fun readyAcks(now: Long): Set<String> = (store.get("ready_acks") ?: "").lines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to (it[1].toLongOrNull() ?: 0L) } }
        .filter { now - it.second < 2 * 86_400_000L }.map { it.first }.toSet()

    fun ackReady(key: String, now: Long) {
        val kept = (store.get("ready_acks") ?: "").lines().filter { l -> l.isNotBlank() && l.substringBefore('\t') != key && now - (l.substringAfter('\t').toLongOrNull() ?: 0L) < 2 * 86_400_000L }
        store.set("ready_acks", (kept + "$key\t$now").joinToString("\n")); bump()
    }

    /** 40/4.2 The neglect store (phone prefs; nothing is written to the graph): how many times each item was raised with no answer. An unreadable one is an empty one. */
    fun neglect(): Neglect.Store = Neglect.Store.decode(store.get("neglect"))

    fun saveNeglect(n: Neglect.Store) { store.set("neglect", n.encode()); bump() }

    /** Plan 59: Local ad-style impression & cooldown state for [AttentionDetector] candidates (zero Neo4j writes). */
    fun attentionPacer(): AttentionPacer.Store = AttentionPacer.Store.decode(store.get("attention_pacer"))

    fun saveAttentionPacer(s: AttentionPacer.Store) { store.set("attention_pacer", s.encode()); bump() }

    /** Small Win #9: Active Day Mode (`OFFICE`, `WFH`, `WEEKEND`) persisted per local calendar date. */
    fun dayModeDate(): String? = store.get("day_mode_date")

    fun dayModeConfirmedFor(today: String): Boolean =
        store.get("day_mode_date") == today && DayMode.parse(store.get("day_mode")) != null

    fun dayModeFor(today: String, isoDow: Int): DayMode =
        if (store.get("day_mode_date") == today) DayMode.parse(store.get("day_mode")) ?: DayMode.defaultForIsoDow(isoDow)
        else DayMode.defaultForIsoDow(isoDow)

    fun setDayMode(mode: DayMode, today: String) {
        store.set("day_mode", mode.id)
        store.set("day_mode_date", today)
        bump()
    }

    /** 40/4.2 After how many unanswered raises Jarvis says the history and asks keep, move or drop: fixed to [Neglect.DEFAULT_THRESHOLD]. */
    val neglectThreshold: Int get() = SettingsDefaults.NEGLECT_THRESHOLD

    /** 40/4.2 When counting pushed-back items began (the `later` changes before it are not counted) and the `later` changes already counted. */
    var neglectStart: Long
        get() = state.neglectStart
        set(v) { state.neglectStart = v }
    fun postponedSeen(): Set<String> = stringList(store.get("postponed_seen")).toSet()
    fun addPostponedSeen(ids: Collection<String>) { if (ids.isNotEmpty()) store.set("postponed_seen", stringListJson((postponedSeen() + ids).toList().takeLast(300))) }

    /** 40/4.2 What the last Hand over said about neglected items (ids and counts) and when, so the same list is not sent again within three days. */
    var neglectSent: String
        get() = state.neglectSent
        set(v) { state.neglectSent = v }
    var neglectSentAt: Long
        get() = state.neglectSentAt
        set(v) { state.neglectSentAt = v }

    // ---- 30/4 and 30/5: the day's rhythm, the climb and the cards

    /** 30/5.1 The local day (`2026-12-02`) the morning brief was delivered on: marked only on actual delivery, never on unlock attempt. */
    fun planChangeCount(day: String): Int = store.get("plan_changes").orEmpty().split('|').let { if (it.firstOrNull() == day) it.getOrNull(1)?.toIntOrNull() ?: 0 else 0 }
    fun countPlanChange(day: String) = store.set("plan_changes", "$day|${planChangeCount(day) + 1}")

    var morningDay: String
        get() = state.morningDay
        set(v) { state.morningDay = v }

    /** 42/1.1 Short pending window while an unlocked MORNING wake is about to fire (epoch ms), debouncing rapid unlocks without burning [morningDay]. */
    var morningPendingUntil: Long
        get() = state.morningPendingUntil
        set(v) { state.morningPendingUntil = v }

    /** 42/3.3 Last delivered band-end check-in key (`"$day:${band.wire}"`), so each band's check-in fires at most once per day. */
    /** 79/2.1 The local "raised" marks of a talk that has not been shown yet. */
    var waitingRaised: Set<String>
        get() = state.waitingRaised
        set(v) { state.waitingRaised = v }

    var bandEndKey: String
        get() = state.bandEndKey
        set(v) { state.bandEndKey = v }

    /** 30/4.3 The local day the one quiet notification about what waits for Gemini was already posted (or refused) on: at most one a day. */
    var dailyNoticeDay: String
        get() = state.dailyNoticeDay
        set(v) { state.dailyNoticeDay = v }

    /** 30/4.2 The hard deadlines a morning brief already asked about once (item ids): a passed deadline is asked about one time. */
    fun overdueAsked(): Set<String> = stringList(store.get("overdue_asked")).toSet()
    fun addOverdueAsked(ids: Collection<String>) { if (ids.isNotEmpty()) { store.set("overdue_asked", stringListJson((overdueAsked() + ids).toList().takeLast(100))); bump() } }

    /** 30/4.2 "Later" on a card at the top of Today: the item and the time its card comes back (epoch ms). Past ones are forgotten. */
    fun climbLater(now: Long): Map<String, Long> = stringList(store.get("climb_later")).mapNotNull { e -> e.substringBefore('=', "").takeIf { it.isNotEmpty() }?.let { id -> e.substringAfter('=').toLongOrNull()?.takeIf { it > now }?.let { id to it } } }.toMap()
    fun setClimbLater(id: String, until: Long, now: Long) { store.set("climb_later", stringListJson((climbLater(now) + (id to until)).map { "${it.key}=${it.value}" })); bump() }

    /** 31/1.2 "Keep" on a Stuck card: the item and the time its silence ends (epoch ms). Past ones are forgotten. */
    fun stuckKept(now: Long): Map<String, Long> = stringList(store.get("stuck_kept")).mapNotNull { e -> e.substringBefore('=', "").takeIf { it.isNotEmpty() }?.let { id -> e.substringAfter('=').toLongOrNull()?.takeIf { it > now }?.let { id to it } } }.toMap()
    fun setStuckKept(id: String, until: Long, now: Long) { store.set("stuck_kept", stringListJson((stuckKept(now) + (id to until)).map { "${it.key}=${it.value}" })); bump() }

    // ---- 31/3 planning: the daily load cap and the suggestions

    /** 31/3.1 The most points a day should hold: on Monday to Friday and at weekends ([Lookahead.Config]). */
    var loadCapWeekday: Int
        get() = store.get("load_cap_weekday")?.toIntOrNull()?.coerceIn(1, 30) ?: Lookahead.Config().weekday
        set(v) { store.set("load_cap_weekday", v.coerceIn(1, 30).toString()); bump() }
    var loadCapWeekend: Int
        get() = store.get("load_cap_weekend")?.toIntOrNull()?.coerceIn(1, 30) ?: Lookahead.Config().weekend
        set(v) { store.set("load_cap_weekend", v.coerceIn(1, 30).toString()); bump() }
    fun loadConfig() = Lookahead.Config(loadCapWeekday, loadCapWeekend)

    /** 31/3.4 Suggestion rules are always on. */
    private var suggestOffTest: Set<String> = emptySet()
    fun suggestOff(): Set<String> = suggestOffTest
    internal fun setSuggestOff(ruleKey: String, off: Boolean) { suggestOffTest = suggestOffTest - ruleKey + (if (off) setOf(ruleKey) else emptySet()) }

    /** 31/3.4 How many times each suggestion (by its key) was answered "Not now", and the muted ones with the time the mute ends (past ones are forgotten). */
    fun suggestNotNow(): Map<String, Int> = stringList(store.get("suggest_not_now")).mapNotNull { e -> e.substringBefore('=', "").takeIf { it.isNotEmpty() }?.let { k -> e.substringAfter('=').toIntOrNull()?.let { k to it } } }.toMap()
    fun suggestMuted(now: Long): Map<String, Long> = stringList(store.get("suggest_muted")).mapNotNull { e -> e.substringBefore('=', "").takeIf { it.isNotEmpty() }?.let { id -> e.substringAfter('=').toLongOrNull()?.takeIf { it > now }?.let { id to it } } }.toMap()

    /** "Not now" on a suggestion: counted, and muted for [Suggest.MUTE_DAYS] days from the [Suggest.NOT_NOW_MUTES]th time. Returns whether it is muted now. */
    fun noteSuggestNotNow(key: String, now: Long): Boolean {
        val n = (suggestNotNow()[key] ?: 0) + 1
        store.set("suggest_not_now", stringListJson((suggestNotNow() + (key to n)).map { "${it.key}=${it.value}" }.takeLast(200)))
        val muted = Suggest.mutes(n)
        if (muted) store.set("suggest_muted", stringListJson((suggestMuted(now) + (key to now + Suggest.MUTE_DAYS * 86_400_000L)).map { "${it.key}=${it.value}" }.takeLast(200)))
        bump()
        return muted
    }

    /** 31/6.4 Review rituals are always on. */
    private var reviewsOffTest: Set<String> = emptySet()
    fun reviewsOff(): Set<String> = reviewsOffTest
    internal fun setReviewOff(kind: String, off: Boolean) { reviewsOffTest = reviewsOffTest - kind + (if (off) setOf(kind) else emptySet()) }

    /** 120/1.1 The ISO day of week (1 = Mon .. 7 = Sun) the weekly review opens (default [Reviews.WEEKLY_DAY]: Sunday). */
    var reviewWeeklyDay: Int
        get() = store.get("review_weekly_day")?.toIntOrNull()?.coerceIn(1, 7) ?: Reviews.WEEKLY_DAY
        set(v) { store.set("review_weekly_day", v.coerceIn(1, 7).toString()); bump() }

    /** 31/6.4 The minute of [reviewWeeklyDay] the weekly review opens (default [Reviews.WEEKLY_AT_MIN]: 18:00, the slot of "Plan the week on Sunday evenings"). */
    var reviewWeeklyAtMin: Int
        get() = store.get("review_weekly_at")?.toIntOrNull()?.coerceIn(0, 23 * 60 + 59) ?: Reviews.WEEKLY_AT_MIN
        set(v) { store.set("review_weekly_at", v.coerceIn(0, 23 * 60 + 59).toString()); bump() }
    fun reviewConfig() = Reviews.Config(reviewWeeklyAtMin, reviewsOff(), reviewWeeklyDay)

    /** 31/6.4 The review occurrences ([Reviews.Due.key]) already handed to Gemini, with the time. */
    fun reviewHandled(): Map<String, Long> = stringList(store.get("review_handled")).mapNotNull { e -> e.substringBefore('=', "").takeIf { it.isNotEmpty() }?.let { k -> e.substringAfter('=').toLongOrNull()?.let { k to it } } }.toMap()
    fun markReviewHandled(key: String, now: Long) { store.set("review_handled", stringListJson((reviewHandled() + (key to now)).map { "${it.key}=${it.value}" }.takeLast(60))); bump() }

    /** 31/6.4 "Not now" on a review occurrence: how many times and the day of the last ([Reviews.Mark]). */
    fun reviewNotNow(): Map<String, Reviews.Mark> = stringList(store.get("review_not_now")).mapNotNull { e ->
        val p = e.split('|'); if (p.size == 3 && p[0].isNotEmpty()) p[0] to Reviews.Mark(p[1].toIntOrNull() ?: 0, p[2].ifEmpty { null }) else null
    }.toMap()
    fun noteReviewNotNow(key: String, day: String): Int {
        val n = (reviewNotNow()[key]?.count ?: 0) + 1
        store.set("review_not_now", stringListJson((reviewNotNow() + (key to Reviews.Mark(n, day))).map { "${it.key}|${it.value.count}|${it.value.lastDay.orEmpty()}" }.takeLast(60))); bump()
        return n
    }

    /** 30/4.3 When the person last started a hand-off to Gemini themselves (epoch ms, 0 = never): for [HAND_OFF_UNDER_WAY_MS] after it the "Open Gemini" and helper notices are the consequence of what they did and are posted; otherwise they join the Gemini card. */
    var handOffStartedAt: Long
        get() = state.handOffStartedAt
        set(v) { state.handOffStartedAt = v }

    /** T62: whether the two plain lines explaining what the talk log keeps and for how long have been shown once. */
    var remarkNoticeShown: Boolean
        get() = store.get("remark_notice_shown") == "1"
        set(value) { store.set("remark_notice_shown", if (value) "1" else null) }

    /** 30/4.3 The helper's and the hand-off's notices that joined the Gemini card instead of being posted (newest last, at most 3). Cleared by the next hand-off. */
    fun geminiCardNotes(): List<String> = stringList(store.get("gemini_card_notes"))
    fun addGeminiCardNote(text: String) { store.set("gemini_card_notes", stringListJson((geminiCardNotes().filter { it != text } + text.take(200)).takeLast(3))); bump() }
    fun clearGeminiCardNotes() { if (geminiCardNotes().isNotEmpty()) { store.set("gemini_card_notes", null); bump() } }

    /** 30/4.4 The steps (a Move id, or `item@minute` for one with none) already counted as lapsed on the phone's copy: each is told to the sink once. */
    fun lapsedSeen(): Set<String> = stringList(store.get("lapsed_seen")).toSet()
    fun addLapsedSeen(keys: Collection<String>) { if (keys.isNotEmpty()) store.set("lapsed_seen", stringListJson((lapsedSeen() + keys).toList().takeLast(300))) }

    /** 30/6.2 The wake log's daily tally (wakes made, silent, model runs), 14 days: what the weekly page counts besides the ledger. */
    fun wakeTally(): Map<String, Weekly.Tally> = Weekly.decode(stringList(store.get("wake_tally")))
    fun addWakeTally(day: String, add: Weekly.Tally) {
        val t = wakeTally().toMutableMap()
        t[day] = (t[day] ?: Weekly.Tally()) + add
        store.set("wake_tally", stringListJson(Weekly.encode(t)))
    }

    /** 30/7.3 The lapsed steps already sent to Gemini as `lapsed` changes (same keys as [lapsedSeen]): each is sent once. */
    fun lapsedSent(): Set<String> = stringList(store.get("lapsed_sent")).toSet()
    fun addLapsedSent(keys: Collection<String>) { if (keys.isNotEmpty()) store.set("lapsed_sent", stringListJson((lapsedSent() + keys).toList().takeLast(300))) }

    /** 30/3.4 The fingerprint and time of the last look around that stayed silent (null before one). */
    fun idleLook(): IdleLook.Seen? = store.get("idle_look")?.split('|')?.takeIf { it.size == 2 }?.let { p -> p[1].toLongOrNull()?.let { IdleLook.Seen(p[0], it) } }

    fun saveIdleLook(s: IdleLook.Seen?) { store.set("idle_look", s?.let { "${it.fingerprint}|${it.at}" }); bump() }

    /** What the phone remembers about its own talks today (cap, gap, back-off, the talk whose answer it waits for). */
    fun wakeLog(): WakeLog = try {
        val o = store.get("wake_log")?.let { Json.parseToJsonElement(it) as? JsonObject } ?: return WakeLog()
        fun l(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        WakeLog(s("day").orEmpty(), l("spoken").toInt(), l("last_spoke"), l("last_wake"), l("ignored").toInt(), l("follow_up"), l("retry"), s("talk_move"), s("talk_about"), s("evening_day").orEmpty(), l("wait_tries").toInt(), s("pending_talk"), l("pending_talk_at"), s("raised_about"), l("raised_at"), s("talk_tag"), s("attention_key"), s("attention_kind"))
    } catch (e: Exception) {
        WakeLog()
    }

    fun saveWakeLog(w: WakeLog) {
        store.set("wake_log", buildJsonObject {
            put("day", w.day); put("spoken", w.spokenToday); put("last_spoke", w.lastSpokeAt); put("last_wake", w.lastWakeAt); put("ignored", w.ignoredInARow)
            put("follow_up", w.followUpAt); put("retry", w.retryAt); put("talk_move", w.pendingTalkMove.orEmpty()); put("talk_about", w.pendingTalkAbout.orEmpty()); put("evening_day", w.eveningDay); put("wait_tries", w.waitTries); put("pending_talk", w.pendingTalk.orEmpty()); put("pending_talk_at", w.pendingTalkAt); put("raised_about", w.raisedAbout.orEmpty()); put("raised_at", w.raisedAt); put("talk_tag", w.pendingTalkTag.orEmpty()); put("attention_key", w.pendingAttentionKey.orEmpty()); put("attention_kind", w.pendingAttentionKind.orEmpty())
        }.toString())
        bump()
    }

    /** What the phone last wrote to each State slot, so a sense is written again only on a real change. */
    fun senseMarks(): Map<String, com.kbhatiya999.jarvis.core.memory.local.SenseMark> = try {
        val o = store.get("sense_marks")?.let { Json.parseToJsonElement(it) as? JsonObject } ?: return emptyMap()
        o.mapNotNull { (slot, v) ->
            val m = v as? JsonObject ?: return@mapNotNull null
            slot to com.kbhatiya999.jarvis.core.memory.local.SenseMark((m["value"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }, (m["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L)
        }.toMap()
    } catch (e: Exception) {
        emptyMap()
    }

    fun saveSenseMark(slot: String, mark: com.kbhatiya999.jarvis.core.memory.local.SenseMark) {
        val all = senseMarks() + (slot to mark)
        store.set("sense_marks", buildJsonObject { all.forEach { (k, m) -> put(k, buildJsonObject { put("value", m.value.orEmpty()); put("at", m.at) }) } }.toString())
    }

    // ---- state the router reads
    var geminiQuotaUntil: Long
        get() = state.geminiQuotaUntil
        set(v) { state.geminiQuotaUntil = v }

    /**
     * 25/6.3 When the free limit of [p] holds all its models (the library asks, so nothing here names a provider): a day's limit the library found ([holdProvider], kept where Gemini's pause
     * always was), or the account's free allowance a provider shares among its free models (OpenRouter's, [freeHeldUntil]). 0 when nothing holds it.
     */
    fun heldUntil(p: Provider, now: Long): Long =
        maxOf((store.get(holdKey(p))?.toLongOrNull() ?: 0L).takeIf { it > now } ?: 0L, if (p.sharesFreeAllowance) freeHeldUntil(now) else 0L)

    /** 25/6.3 The library found [p]'s day limit used up: its models are held until [until]. */
    fun holdProvider(p: Provider, until: Long) { store.set(holdKey(p), until.toString()) }

    // Gemini's pause was the first hold and keeps the key it was stored under; any other provider's is stored under its own name.
    private fun holdKey(p: Provider) = if (p == Provider.GEMINI) "gemini_quota_until" else "hold_${p.name}"

    // ---- offload first: Gemini is where the work goes unless the person says otherwise
    /** Requests go to Gemini first (the default). Off: the phone's own models answer, and Gemini is offered for the deep ones. */
    /**
     * 16/3.3: the inbox wall. Fixed on: the app only adds Captures to the inbox; only Gemini through the skill writes memory.
     */
    /** 110/1.1 Fixed: never stored and not offered in Settings; a plain field only so a test can assign it. */
    var inboxWall: Boolean = SettingsDefaults.INBOX_WALL

    /** 23/3.1: keep each talk's microphone audio on the phone (`TalkAudio`, 16/3.2). On by default, as before; off, no recording is written. */
    var keepTalkRecordings: Boolean
        get() = store.get("keep_talk_recordings") != "false"
        set(v) { store.set("keep_talk_recordings", v.toString()); com.kbhatiya999.jarvis.core.TalkAudio.keepRecordings = v; bump() }

    init { com.kbhatiya999.jarvis.core.TalkAudio.keepRecordings = keepTalkRecordings }

    /** T11: talks whose speech was heard on the phone (e.g. offline) before Gemini transcribed it. */
    fun unreadTalks(): List<UnreadTalk> = UnreadTalks.decode(store.get("unread_talks"))

    fun addUnreadTalk(u: UnreadTalk) {
        val next = (unreadTalks().filterNot { it.id == u.id } + u).takeLast(50)
        store.set("unread_talks", UnreadTalks.encode(next))
        bump()
    }

    fun removeUnreadTalk(id: String) {
        val next = unreadTalks().filterNot { it.id == id }
        store.set("unread_talks", UnreadTalks.encode(next))
        bump()
    }

    /** T11: local day (YYYY-MM-DD) when the single unread-words notification was last posted. */
    var unreadNotifiedDay: String
        get() = store.get("unread_talks_notified_day").orEmpty()
        set(v) { store.set("unread_talks_notified_day", v) }

    /** T69: whether to post at most one quiet daily "Did you mean this?" notice for doubtful held lines. */
    var doubtfulReviewNotice: Boolean
        get() = store.get("doubtful_review_notice") != "false"
        set(v) { store.set("doubtful_review_notice", v.toString()); bump() }

    /** T69: local day (YYYY-MM-DD) when the single "Did you mean this?" notification was last posted. */
    var doubtfulNotifiedDay: String
        get() = store.get("doubtful_notified_day").orEmpty()
        set(v) { store.set("doubtful_notified_day", v) }

    /** 16/5.1: give the voice the names from memory to listen for (`customVocabulary`). Fixed on. */
    /** 110/1.1 Fixed: never stored and not offered in Settings; a plain field only so a test can assign it. */
    var voiceVocabulary: Boolean = SettingsDefaults.VOICE_VOCABULARY

    /** 16/5.1: the live model that refused a setup with vocabulary in it ("" when none did): not sent to that model again. */
    var vocabularyRefusedBy: String
        get() = state.vocabularyRefusedBy
        set(v) { state.vocabularyRefusedBy = v }

    /** 16/6.2: say "N changes ready" (a notification and a line in the chat) after a talk is captured into the inbox. Fixed on. */
    /** 110/1.1 Fixed: never stored and not offered in Settings; a plain field only so a test can assign it. */
    var changesReadyNotice: Boolean = SettingsDefaults.CHANGES_READY_NOTICE

    /** 16/6.2: the captured talks waiting for the next "file my talks" hand-off, oldest first. */
    fun changesReady(): List<ChangesReady.Ready> = readObjects("changes_ready") {
        ChangesReady.Ready(it.str("c"), it.long("n").toInt(), it.long("y").toInt(), it.long("t"))
    }
    fun addChangesReady(r: ChangesReady.Ready) = writeChangesReady((changesReady().filter { it.capture != r.capture } + r).takeLast(ChangesReady.MAX_KEPT))
    fun clearChangesReady() = writeChangesReady(emptyList())
    fun settleChangesReady(settledCaptureIds: Set<String>, clearAll: Boolean = false) {
        if (clearAll) {
            if (changesReady().isNotEmpty()) clearChangesReady()
            return
        }
        if (settledCaptureIds.isEmpty()) return
        val before = changesReady()
        val kept = before.filterNot { it.capture in settledCaptureIds }
        if (kept.size != before.size) writeChangesReady(kept)
    }
    private fun writeChangesReady(list: List<ChangesReady.Ready>) { writeObjects("changes_ready", list) { obj("c" to it.capture, "n" to it.changes, "y" to it.needYes, "t" to it.at) }; bump() }

    /** The captured talks handed over to Gemini whose open metadata is kept until the graph settles them. */
    fun handedOverReady(): List<ChangesReady.Ready> = readObjects("handed_over_ready") {
        ChangesReady.Ready(it.str("c"), it.long("n").toInt(), it.long("y").toInt(), it.long("t"))
    }
    fun addHandedOverReady(items: Collection<ChangesReady.Ready>) {
        if (items.isEmpty()) return
        val byCapture = LinkedHashMap<String, ChangesReady.Ready>()
        for (existing in handedOverReady()) byCapture[existing.capture] = existing
        for (item in items) {
            byCapture.remove(item.capture)
            byCapture[item.capture] = item
        }
        val merged = byCapture.values.toList().takeLast(ChangesReady.MAX_KEPT)
        writeObjects("handed_over_ready", merged) { obj("c" to it.capture, "n" to it.changes, "y" to it.needYes, "t" to it.at) }
        bump()
    }
    fun settleHandedOverReady(settledCaptureIds: Set<String>, clearAll: Boolean = false) {
        if (clearAll) {
            clearHandedOverReady()
            return
        }
        if (settledCaptureIds.isEmpty()) return
        val before = handedOverReady()
        val kept = before.filterNot { it.capture in settledCaptureIds }
        if (kept.size == before.size) return
        writeObjects("handed_over_ready", kept) { obj("c" to it.capture, "n" to it.changes, "y" to it.needYes, "t" to it.at) }
        bump()
    }
    fun clearHandedOverReady() {
        store.set("handed_over_ready", null)
        bump()
    }

    /** Fixed to 100 items per handover bundle. */
    /** 110/1.1 Fixed: never stored and not offered in Settings; a plain field only so a test can assign it. */
    var handoverBatchSize: Int = SettingsDefaults.HANDOVER_BATCH_SIZE

    var lastSplitNotice: String?
        get() = state.lastSplitNotice
        set(v) { state.lastSplitNotice = v }

    /** Fixed on: requests go to Gemini first. */
    /** 110/1.1 Fixed: never stored and not offered in Settings; a plain field only so a test can assign it. */
    var offloadFirst: Boolean = SettingsDefaults.OFFLOAD_FIRST


    // What waits for Gemini: one tray, copied as one bundle.
    fun waiting(): List<TrayItem> = readObjects("tray") {
        TrayItem(
            it.str("i"), it.str("r"), it.long("t"), Source.entries.firstOrNull { s -> s.name == it.str("s") } ?: Source.TEXT, it.str("w"),
            stringList(it.str("v").ifEmpty { null }), it.str("c").ifEmpty { null },
        )
    }

    private fun writeWaiting(items: List<TrayItem>) {
        writeObjects("tray", items) { obj("i" to it.id, "r" to it.text, "t" to it.at, "s" to it.source.name, "w" to it.why, "v" to stringListJson(it.saved), "c" to (it.captured ?: "")) }
        if (items.isEmpty()) store.set("last_split_notice", null)
        bump()
    }

    fun addWaiting(item: TrayItem) = writeWaiting(waiting() + item)
    fun dropWaiting(id: String) = writeWaiting(waiting().filter { it.id != id })
    fun dropWaitingByText(text: String) = writeWaiting(waiting().filter { it.text != text })
    fun removeWaiting(items: Collection<TrayItem>) { val ids = items.map { it.id }.toSet(); writeWaiting(waiting().filter { it.id !in ids }) }
    fun clearResolvedWaiting(settledCaptureIds: Set<String>, clearAll: Boolean = false, bumped: Boolean = false) {
        val before = waiting()
        if (before.isEmpty()) return
        val hadPending = handedOverReady().isNotEmpty() || pendingHandOffs().isNotEmpty()
        val kept = before.filterNot { item ->
            item.text.startsWith(ChangesReady.REQUEST) ||
                item.text.startsWith(Memory.PHONE_REQUEST) ||
                (item.captured != null && (clearAll || item.captured in settledCaptureIds)) ||
                (clearAll && (bumped || hadPending || item.source == Source.SYNC))
        }
        if (kept.size != before.size) writeWaiting(kept)
    }
    fun clearWaiting() = writeWaiting(emptyList())

    // ---- queues
    fun pendingHandOffs(): List<PendingHandOff> = readObjects("pending") { PendingHandOff(it.str("r"), it.long("t")) }
    fun addPendingHandOff(h: PendingHandOff) = writeObjects("pending", (pendingHandOffs() + h).takeLast(20)) { obj("r" to it.request, "t" to it.at) }
    fun clearPendingHandOffs() { store.set("pending", null) }

    fun deferred(): List<DeferredRequest> = readObjects("deferred") {
        DeferredRequest(it.str("r"), Source.entries.firstOrNull { s -> s.name == it.str("s") } ?: Source.TEXT, it.long("t"))
    }
    fun setDeferred(list: List<DeferredRequest>) = writeObjects("deferred", list.takeLast(10)) { obj("r" to it.request, "s" to it.source.name, "t" to it.at) }

    /** Plan 68 (#24): Timestamp of last proactive voice nudge about queued In-Tray items (6h cooldown). */
    var lastQueueVoiceNudgeMs: Long
        get() = state.lastQueueVoiceNudgeMs
        set(v) { state.lastQueueVoiceNudgeMs = v }

    /** 86/0.2 When the daily keep-awake write last reached the graph. */
    var lastHeartbeatMs: Long
        get() = state.lastHeartbeatMs
        set(v) { state.lastHeartbeatMs = v }

    /** 76/6.3 How much the persona stage moves: `full`, `reduced` (default) or `still`. The system's "remove animations" and Battery Saver force still (`MotionTier.effective`). */
    var stageMotion: com.kbhatiya999.jarvis.core.stage.MotionTier
        get() = com.kbhatiya999.jarvis.core.stage.MotionTier.parse(store.get("stage_motion"))
        set(v) { store.set("stage_motion", v.name.lowercase()); bump() }

    /** 76/6.3 The stage keeps moving by itself while nothing happens: fixed off. */
    val stageAmbient: Boolean get() = false

    /** Plan 75 (#32): Active persona plugin id (`"default"`, `"mj"`, or imported pack id). */
    var activePersonaPluginId: String
        get() = store.get("active_persona_plugin_id")?.trim()?.takeIf { it.isNotEmpty() } ?: com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID
        set(v) { store.set("active_persona_plugin_id", v.trim().ifEmpty { null }); bump() }

    /** 107/1.1 Payment mode: while on, Jarvis listens to, posts and reads nothing (the pause checks read this). */
    var paymentMode: Boolean
        get() = store.get("payment_mode") == "true"
        set(v) { store.set("payment_mode", if (v) "true" else null); bump() }

    /** 107/1.1 When Payment mode ends by itself, in epoch milliseconds; 0 means no timer. */
    var paymentUntilMs: Long
        get() = state.paymentUntilMs
        set(v) { state.paymentUntilMs = v }

    /** 107/1.1 What listening was when Payment mode began ("off", "active" or "hyper"), so leaving can offer it back. */
    var paymentSavedListen: String
        get() = state.paymentSavedListen
        set(v) { state.paymentSavedListen = v }

    /** 107/1.1 The timer ended Payment mode and "Want me back?" has not been answered yet. */
    var paymentOverPending: Boolean
        get() = state.paymentOverPending
        set(v) { state.paymentOverPending = v }

    /** 84/1.1 How long a workspace switch shows the persona: fixed to "quick". */
    val revealSpeed: String get() = SettingsDefaults.REVEAL_SPEED

    /** 83/1.1 Local search mode: fixed to "auto". */
    val searchMode: String get() = SettingsDefaults.SEARCH_MODE

    fun personaPluginPacks(): List<String> = customPersonaPacks() + installedPackPersonas

    /** The personas a person pasted or imported as JSON. */
    private fun customPersonaPacks(): List<String> = readObjects("persona_plugin_packs") { it.str("json") }.filter { it.isNotBlank() }

    /** 76/7.1 The installed `.zip` packs as persona JSON, rewritten from the pack folder after every install and removal (`PackPersona.json`). */
    var installedPackPersonas: List<String>
        get() = readObjects("persona_installed_packs") { it.str("json") }.filter { it.isNotBlank() }
        set(v) {
            if (v == installedPackPersonas) return
            store.set("persona_installed_packs", JsonArray(v.map { JsonObject(mapOf("json" to JsonPrimitive(it))) }).toString())
            bump()
        }

    fun addPersonaPluginPack(id: String, rawJson: String) {
        val clean = customPersonaPacks().filterNot {
            val res = com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.parseJsonPack(it)
            res is com.kbhatiya999.jarvis.core.persona.PersonaImportResult.Ok && res.plugin.id.equals(id, ignoreCase = true)
        } + rawJson
        writeObjects("persona_plugin_packs", clean.takeLast(12)) { obj("json" to it) }
        bump()
    }

    fun removePersonaPluginPack(id: String) {
        val kept = customPersonaPacks().filterNot {
            val res = com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.parseJsonPack(it)
            res is com.kbhatiya999.jarvis.core.persona.PersonaImportResult.Ok && res.plugin.id.equals(id, ignoreCase = true)
        }
        writeObjects("persona_plugin_packs", kept) { obj("json" to it) }
        if (activePersonaPluginId.equals(id, ignoreCase = true)) {
            activePersonaPluginId = com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID
        } else {
            bump()
        }
    }

    fun activePersonaPlugin(): com.kbhatiya999.jarvis.core.persona.PersonaPlugin =
        com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.resolve(activePersonaPluginId, personaPluginPacks())

    fun personaPhotoFolder(pluginId: String): String? = store.get("persona_photo_folder_${pluginId.lowercase()}")?.takeIf { it.isNotBlank() }
    fun setPersonaPhotoFolder(pluginId: String, uri: String?) { store.set("persona_photo_folder_${pluginId.lowercase()}", uri?.trim()?.ifEmpty { null }); bump() }

    fun personaAudioFolder(pluginId: String): String? = store.get("persona_audio_folder_${pluginId.lowercase()}")?.takeIf { it.isNotBlank() }
    fun setPersonaAudioFolder(pluginId: String, uri: String?) { store.set("persona_audio_folder_${pluginId.lowercase()}", uri?.trim()?.ifEmpty { null }); bump() }

    fun personaGifFolder(pluginId: String): String? = store.get("persona_gif_folder_${pluginId.lowercase()}")?.takeIf { it.isNotBlank() }
    fun setPersonaGifFolder(pluginId: String, uri: String?) { store.set("persona_gif_folder_${pluginId.lowercase()}", uri?.trim()?.ifEmpty { null }); bump() }

    /** Plan 75c-QW (#35a): Seeded + user-saved timestamped video clip notes ready for 9:16 portrait GIF extraction (`#35b`). */
    fun personaVideoNotes(pluginId: String): List<com.kbhatiya999.jarvis.core.persona.VideoClipNote> {
        val plugin = com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.resolve(pluginId, personaPluginPacks())
        val saved = readObjects("persona_video_notes_${pluginId.lowercase()}") { o ->
            com.kbhatiya999.jarvis.core.persona.VideoClipNote(
                id = o.str("id"),
                title = o.str("title"),
                videoUrlOrUri = o.str("url"),
                startMs = o.long("start"),
                endMs = o.long("end"),
                focusType = com.kbhatiya999.jarvis.core.persona.VideoClipFocus.fromKey(o.str("focus")),
                purposeTag = com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.fromKey(o.str("purpose")),
                note = o.str("note"),
                builtIn = false,
            )
        }.filter { it.id.isNotBlank() && it.title.isNotBlank() }
        return saved + plugin.seedVideoNotes
    }

    fun addPersonaVideoNote(pluginId: String, note: com.kbhatiya999.jarvis.core.persona.VideoClipNote) {
        val key = "persona_video_notes_${pluginId.lowercase()}"
        val current = readObjects(key) { o -> o }
            .filterNot { it.str("id") == note.id }
        val next = current + obj(
            "id" to note.id,
            "title" to note.title,
            "url" to note.videoUrlOrUri,
            "start" to note.startMs,
            "end" to note.endMs,
            "focus" to note.focusType.key,
            "purpose" to note.purposeTag.key,
            "note" to note.note,
        )
        store.set(key, JsonArray(next.takeLast(30)).toString())
        bump()
    }

    fun removePersonaVideoNote(pluginId: String, noteId: String) {
        val key = "persona_video_notes_${pluginId.lowercase()}"
        val kept = readObjects(key) { o -> o }.filterNot { it.str("id") == noteId }
        store.set(key, if (kept.isEmpty()) null else JsonArray(kept).toString())
        bump()
    }

    fun personaAudioTrim(pluginId: String): Pair<Long, Long> {
        val start = store.get("persona_audio_start_${pluginId.lowercase()}")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val end = store.get("persona_audio_end_${pluginId.lowercase()}")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        return start to end
    }

    fun setPersonaAudioTrim(pluginId: String, startMs: Long, endMs: Long) {
        store.set("persona_audio_start_${pluginId.lowercase()}", if (startMs <= 0L) null else startMs.toString())
        store.set("persona_audio_end_${pluginId.lowercase()}", if (endMs <= 0L) null else endMs.toString())
        bump()
    }

    /** 145/40.116 Timestamp until which proactive coaching nudges/cards pause after a heavy moment (timestamp only, never words). */
    var heavyPauseUntilMs: Long
        get() = store.get("heavy_pause_until_ms")?.toLongOrNull() ?: 0L
        set(v) { store.set("heavy_pause_until_ms", if (v <= 0L) null else v.toString()); bump() }

    private fun <T> readObjects(key: String, make: (JsonObject) -> T): List<T> = try {
        (store.get(key)?.let { parseJson(it) } as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(make) } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun <T> writeObjects(key: String, items: List<T>, toJson: (T) -> JsonObject) {
        store.set(key, if (items.isEmpty()) null else JsonArray(items.map(toJson)).toString())
    }

    private fun obj(vararg p: Pair<String, Any>) = JsonObject(p.associate { (k, v) ->
        k to (if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()))
    })
}

/** Set once Gemini 4 Hydrogen was unticked on a phone that already held its own ticks. */
private const val HYDROGEN_OFF = "migrated_hydrogen_off"
