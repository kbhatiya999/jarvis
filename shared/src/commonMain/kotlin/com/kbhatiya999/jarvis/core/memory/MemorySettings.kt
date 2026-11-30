package com.kbhatiya999.jarvis.core.memory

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

/** How the phone reaches the database: signed in to Aura's MCP server (OAuth), or with the database's own user and password (Query API). */
enum class ConnectionMode { OAUTH, PASSWORD }

/** Where the phone's own memory connection stands: what the header chip and the setup card show. */
enum class MemoryState { NO_LOGIN, UNTESTED, NOT_SET_UP, READY }

/** A request handed to the Gemini app, remembered until the graph shows what Gemini did (or it goes stale). */
data class PendingHandOff(val request: String, val at: Long)

/** A request that could not run now (offline, no key, quota); retried when the app opens. */
data class DeferredRequest(val request: String, val source: Source, val at: Long)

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
    private fun bump() { changes.value = changes.value + 1 }

    // ---- memory (Neo4j)
    var connectionMode: ConnectionMode
        get() = if (store.get("conn_mode") == "password") ConnectionMode.PASSWORD else ConnectionMode.OAUTH
        set(v) { store.set("conn_mode", v.name.lowercase()); forgetGraphChecks(); bump() }

    /** The Aura MCP address (`https://<instance id>.mcp-instances.neo4j.io`): the one given to the Gemini app's connector. */
    var mcpUrl: String
        get() = store.get("mcp_url").orEmpty()
        set(v) {
            val changed = v.trim() != store.get("mcp_url").orEmpty()
            store.set("mcp_url", v.trim().ifEmpty { null })
            // A sign-in belongs to one address: a different one starts again.
            if (changed) store.set("oauth_signed_in", "false")
            forgetGraphChecks(); bump()
        }

    /** The user finished signing in to [mcpUrl]; the token itself is a secret kept by [McpOAuth]. */
    var oauthSignedIn: Boolean
        get() = store.get("oauth_signed_in") == "true"
        set(v) { store.set("oauth_signed_in", v.toString()); if (!v) forgetGraphChecks(); bump() }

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

    /**
     * A hand-off opens Gemini in the **browser**, as the default Google user ([webEmail]), instead of the Gemini app: on unless the person turned it off. The app follows the Google
     * account signed in inside it, which may not be the one that holds the skill; the browser address carries the email.
     */
    var handOffInBrowser: Boolean
        get() = store.get("handoff_in_browser") != "false"
        set(v) { store.set("handoff_in_browser", v.toString()); bump() }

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
        get() = store.get("gemini_test_token")
        set(v) { store.set("gemini_test_token", v); bump() }
    var geminiTestAt: Long
        get() = store.get("gemini_test_at")?.toLongOrNull() ?: 0L
        set(v) { store.set("gemini_test_at", v.toString()) }

    /** The user says the Jarvis skill is in their Gemini app (the app cannot see it). It ends the setup step, and makes hand-off available even when this phone is not connected to memory. */
    var skillAdded: Boolean
        get() = store.get("skill_added") == "true"
        set(v) { store.set("skill_added", v.toString()); bump() }

    /** The person says an Aura snapshot of this database was taken (optional: the app cannot see it, and does not require it). */
    var snapshotAttested: Boolean
        get() = store.get("snapshot_attested") == "true"
        set(v) { store.set("snapshot_attested", v.toString()); bump() }

    /** The last complete backup that passed [BackupCheck]: what the database held then, and the file it went to. The erase compares the database with these. */
    var backupNodes: Long
        get() = store.get("backup_nodes")?.toLongOrNull() ?: 0L
        private set(v) { store.set("backup_nodes", v.toString()) }
    var backupRelationships: Long
        get() = store.get("backup_rels")?.toLongOrNull() ?: 0L
        private set(v) { store.set("backup_rels", v.toString()) }
    var backupComplete: Boolean
        get() = store.get("backup_complete") == "true"
        private set(v) { store.set("backup_complete", v.toString()) }
    var backupFile: String?
        get() = store.get("backup_file")
        private set(v) { store.set("backup_file", v) }

    fun recordBackup(nodes: Long, relationships: Long, complete: Boolean, file: String?) {
        backupNodes = nodes; backupRelationships = relationships; backupComplete = complete; backupFile = file
        bump()
    }

    /** The app's part of the conversion ran to the end in this database and its checks passed. */
    var convertDone: Boolean
        get() = store.get("convert_done") == "true"
        set(v) { store.set("convert_done", v.toString()); bump() }

    /** The last known stage of the conversion ([ConvertStage] name), read from the database by the convert screen, so Settings and Setup can say where it stands. */
    var convertStage: String?
        get() = store.get("convert_stage")
        set(v) { store.set("convert_stage", v); bump() }

    /** The user has no earlier memory to convert (or does not want to): the optional convert step is skipped. */
    var convertSkipped: Boolean
        get() = store.get("convert_skipped") == "true"
        set(v) { store.set("convert_skipped", v.toString()); bump() }

    /** The user hid the setup card. */
    var setupHidden: Boolean
        get() = store.get("setup_hidden") == "true"
        set(v) { store.set("setup_hidden", v.toString()); bump() }

    fun connection() = Neo4jConnection(neo4jUrl, neo4jUser, neo4jPassword, neo4jDatabase)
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

    /** Removes [email]. A key that used it opens pages as the default again; if it was the default, the next one in the list is. */
    fun removeGoogleEmail(email: String) {
        val e = email.trim().lowercase()
        store.set("google_emails", stringListJson(stringList(store.get("google_emails")).filter { it != e }))
        if (webEmail() == e) store.set("google_email", stringList(store.get("google_emails")).firstOrNull())
        for (p in Provider.entries) for (k in readKeys(p)) if (k.page.email == e) setPageTweak(p, k.id, PageTweak(null, k.page.url))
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
        store.set(healthStore(p, id), null); store.set(pingStore(p, id), null); store.set(keyRestStore(p, id), null)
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

    /**
     * Switches [p] to its next key that is not resting (and has a secret), in the order they were added, and says which. Null when there is none: every other key is resting too, or there is
     * only one. What was held against the old key (a model resting after its limit, the account's daily allowance, Gemini's quota pause) belonged to that account, so it is lifted: the same
     * model is tried at once on the new key. The key put aside comes back by itself when its time is up.
     */
    fun rotateKey(p: Provider, now: Long = platform.nowMillis()): KeyEntry? {
        val list = keyEntries(p)
        val active = activeKey(p) ?: return null
        val at = list.indexOfFirst { it.id == active.id }
        val next = (list.drop(at + 1) + list.take(at)).firstOrNull { it.hasKey && keyRestUntil(p, it.id, now) == 0L } ?: return null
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
        store.set(healthStore(p, id), null); store.set(pingStore(p, id), null); store.set(keyRestStore(p, id), null)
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

    // What the app last learned about each key: from a real request or from the key test. Shown by the key's name wherever the key appears.
    fun keyHealth(p: Provider, id: String): KeyHealth? = parseList("[" + (store.get(healthStore(p, id)) ?: "") + "]").firstOrNull()?.let { o ->
        KeyHealth((o["ok"] as? JsonPrimitive)?.contentOrNull == "true", o.text("note").orEmpty(), (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L, (o["partial"] as? JsonPrimitive)?.contentOrNull == "true")
    }

    /** Remembers that key [id] worked or failed just now. Writes only when something changed, so a run of good requests does not redraw every screen. */
    fun noteKeyHealth(p: Provider, id: String, ok: Boolean, note: String, partial: Boolean = false) {
        val before = keyHealth(p, id)
        val at = platform.nowMillis()
        if (before != null && before.ok == ok && before.note == note && before.partial == partial && at - before.at < 60_000) return
        store.set(healthStore(p, id), buildJsonObject { put("ok", ok); put("note", note.take(300)); put("at", at); put("partial", partial) }.toString())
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

    /** The providers that still have no key and need one: Jarvis asks for these (Gemini and Groq) before it opens. An optional provider (OpenRouter) is never asked for. */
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

    /** The order is automatic (tests and real requests decide it). Off: the lists' own order, as before. */
    var autoRanking: Boolean
        get() = store.get("auto_ranking") != "false"
        set(v) { store.set("auto_ranking", v.toString()); bump() }

    /** The model put on top of the list for [c], if the person chose one. */
    fun pinned(c: TaskClass): ModelRef? = ModelRef.decode(store.get("pin_${c.name}"))

    fun setPinned(c: TaskClass, m: ModelRef?) { store.set("pin_${c.name}", m?.encode()); bump() }

    fun modelStats(m: ModelRef): ModelStats = ModelStats.decode(store.get("mstat_" + m.encode()))

    /** Adds what just happened with [m] to its record (and sets or clears its rest). Screens redraw. */
    fun noteModelOutcome(m: ModelRef, o: ModelOutcome) {
        store.set("mstat_" + m.encode(), modelStats(m).with(o).encode())
        // A request on a free model counts against the account's daily allowance (a refused one does not). A test is two requests when it passes: the call and its answer to the tool result.
        if (ModelCatalog.isFreeLimited(m) && o.kind != PingKind.QUOTA && o.kind != PingKind.KEY && o.kind != PingKind.MODEL) noteFreeUse(o.at, if (o.test && o.ok) 2 else 1)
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
        if (!ModelCatalog.isFreeLimited(ref)) return 0L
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
    /** 13/5.1 Experimental, off by default: after Jarvis typed into Gemini on the web, wait for the answer and show it in the chat (not saved). */
    var geminiReadReply: Boolean
        get() = store.get("gemini_read_reply") == "true"
        set(v) { store.set("gemini_read_reply", v.toString()); bump() }

    /** 13/6.2 Experimental, off by default: when the Gemini app is on another account than the person's email, switch to it in the app's account panel (once) and check again, instead of stopping. */
    var geminiSwitchAccount: Boolean
        get() = store.get("gemini_switch_account") == "true"
        set(v) { store.set("gemini_switch_account", v.toString()); bump() }

    /** 13/6.3 Experimental, off by default: a hand-off to the Gemini app starts Gemini Live and Jarvis says the request aloud (the phone's own voice) instead of typing it. */
    var geminiSpeakForMe: Boolean
        get() = store.get("gemini_speak_for_me") == "true"
        set(v) { store.set("gemini_speak_for_me", v.toString()); bump() }

    /** 11/3.1: what Jarvis does in the Gemini app once it opens it: `off` (the person pastes), `type` (types it, the person taps send) or `send`. Needs the "Jarvis Gemini helper" accessibility service. */
    var geminiFillMode: String
        get() = store.get("gemini_fill")?.takeIf { it in setOf("off", "type", "send") } ?: "off"
        set(v) { store.set("gemini_fill", v); bump() }

    /** 10/6.1: the words of a message the model read as a journal entry, waiting for the person to say private, normal or not a journal. JSON, or null when nothing is waiting. */
    var journalAskJson: String?
        get() = store.get("journal_ask")?.takeIf { it.isNotEmpty() }
        set(v) { store.set("journal_ask", v ?: ""); bump() }

    /** Jarvis wakes itself, thinks, and speaks up when something is worth raising. On by default: it is what Jarvis is for. */
    var proactive: Boolean
        get() = store.get("proactive") != "false"
        set(v) { store.set("proactive", v.toString()); bump() }

    /** At most this many talks Jarvis starts in a day. 0 = no limit, which is the default (12/2.1). */
    var dailyCap: Int
        get() = store.get("daily_cap")?.toIntOrNull()?.coerceIn(0, 30) ?: 0
        set(v) { store.set("daily_cap", v.coerceIn(0, 30).toString()); bump() }

    /**
     * 12/2.2 The memory's half of "reset everyone": the old daily limit (8 by default, or the person's Rarely/Balanced/Often) goes to none, once. The gap that used to sit here (`min_gap`) is the
     * one wait between talks in `ActiveMode.cooldownSeconds` now, so the old value is dropped.
     */
    fun resetLimitsOnce() {
        if (store.get("limits_reset") == "1") return
        store.set("daily_cap", "0"); store.set("min_gap", ""); store.set("limits_reset", "1"); bump()
    }

    /** Jarvis looks around at least every this many hours, even with nothing planned. */
    var floorHours: Int
        get() = store.get("floor_hours")?.toIntOrNull()?.coerceIn(1, 12) ?: 3
        set(v) { store.set("floor_hours", v.coerceIn(1, 12).toString()); bump() }

    /** What the phone remembers about its own talks today (cap, gap, back-off, the talk whose answer it waits for). */
    fun wakeLog(): WakeLog = try {
        val o = store.get("wake_log")?.let { Json.parseToJsonElement(it) as? JsonObject } ?: return WakeLog()
        fun l(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        WakeLog(s("day").orEmpty(), l("spoken").toInt(), l("last_spoke"), l("last_wake"), l("ignored").toInt(), l("follow_up"), l("retry"), s("talk_move"), s("talk_about"), s("evening_day").orEmpty(), l("wait_tries").toInt(), s("pending_talk"), l("pending_talk_at"))
    } catch (e: Exception) {
        WakeLog()
    }

    fun saveWakeLog(w: WakeLog) {
        store.set("wake_log", buildJsonObject {
            put("day", w.day); put("spoken", w.spokenToday); put("last_spoke", w.lastSpokeAt); put("last_wake", w.lastWakeAt); put("ignored", w.ignoredInARow)
            put("follow_up", w.followUpAt); put("retry", w.retryAt); put("talk_move", w.pendingTalkMove.orEmpty()); put("talk_about", w.pendingTalkAbout.orEmpty()); put("evening_day", w.eveningDay); put("wait_tries", w.waitTries); put("pending_talk", w.pendingTalk.orEmpty()); put("pending_talk_at", w.pendingTalkAt)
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
        get() = store.get("gemini_quota_until")?.toLongOrNull() ?: 0L
        set(v) { store.set("gemini_quota_until", v.toString()) }

    // ---- offload first: Gemini is where the work goes unless the person says otherwise
    /** Requests go to Gemini first (the default). Off: the phone's own models answer, and Gemini is offered for the deep ones. */
    var offloadFirst: Boolean
        get() = store.get("offload_first") != "false"
        set(v) { store.set("offload_first", v.toString()); bump() }


    // What waits for Gemini: one tray, copied as one bundle.
    fun waiting(): List<TrayItem> = readObjects("tray") {
        TrayItem(
            it.str("i"), it.str("r"), it.long("t"), Source.entries.firstOrNull { s -> s.name == it.str("s") } ?: Source.TEXT, it.str("w"),
            stringList(it.str("v").ifEmpty { null }), it.str("c").ifEmpty { null },
        )
    }

    private fun writeWaiting(items: List<TrayItem>) {
        writeObjects("tray", items.takeLast(40)) { obj("i" to it.id, "r" to it.text, "t" to it.at, "s" to it.source.name, "w" to it.why, "v" to stringListJson(it.saved), "c" to (it.captured ?: "")) }
        bump()
    }

    fun addWaiting(item: TrayItem) = writeWaiting(waiting() + item)
    fun dropWaiting(id: String) = writeWaiting(waiting().filter { it.id != id })
    fun dropWaitingByText(text: String) = writeWaiting(waiting().filter { it.text != text })
    fun removeWaiting(items: Collection<TrayItem>) { val ids = items.map { it.id }.toSet(); writeWaiting(waiting().filter { it.id !in ids }) }
    fun clearWaiting() = writeWaiting(emptyList())

    // ---- queues
    fun pendingHandOffs(): List<PendingHandOff> = readObjects("pending") { PendingHandOff(it.str("r"), it.long("t")) }
    fun addPendingHandOff(h: PendingHandOff) = writeObjects("pending", (pendingHandOffs() + h).takeLast(5)) { obj("r" to it.request, "t" to it.at) }
    fun clearPendingHandOffs() { store.set("pending", null) }

    fun deferred(): List<DeferredRequest> = readObjects("deferred") {
        DeferredRequest(it.str("r"), Source.entries.firstOrNull { s -> s.name == it.str("s") } ?: Source.TEXT, it.long("t"))
    }
    fun setDeferred(list: List<DeferredRequest>) = writeObjects("deferred", list.takeLast(10)) { obj("r" to it.request, "s" to it.source.name, "t" to it.at) }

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
