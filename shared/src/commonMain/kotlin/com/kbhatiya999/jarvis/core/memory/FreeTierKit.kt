package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import dev.freellm.Account
import dev.freellm.ChatClient
import dev.freellm.Connection
import dev.freellm.FreeLlm
import dev.freellm.FreeLlmConfig
import dev.freellm.KeyOption
import dev.freellm.LedgerStore
import dev.freellm.ModelRef
import dev.freellm.PingKind
import dev.freellm.Provider

/**
 * 20/7.1 + 25/4.1 + 25/6.7: the free-tier framework wired to the app. Everything that talks to a model goes through the `freellm` module's [FreeLlm] ([llm]); this builds the [FreeLlmConfig] it asks
 * about from what the settings know (keys, rests, grades, the key test's verdicts) and takes back what it decides (a key put aside, a provider held, a key made the one in use). `Memory` asks
 * [llm] for the models that can serve a request ([FreeLlm.plan]), runs its work through [FreeLlm.run] and [FreeLlm.walk], and reads state through [FreeLlm.status].
 * [connection] and [decorate]: how the library reaches the providers (the app's HTTP client and the key in use) and the app's layer around each call (the call log and what it keeps about outcomes);
 * [fake] stands in for both in tests.
 */
class FreeTierKit(
    private val settings: MemorySettings,
    private val now: () -> Long,
    describe: (Long) -> String,
    connection: Connection? = null,
    fake: ChatClient? = null,
    keyAuth: (Provider, String, Boolean) -> Unit = { _, _, _ -> },
    decorate: (ChatClient) -> ChatClient = { it },
) {
    private val promptHash by lazy { MindPrompts.hash() }

    /** How the fallback waits for a model that is back within seconds; tests move the fake clock instead (19/7.4). */
    var sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }

    val config = FreeLlmConfig(
        now = now,
        keys = { p -> keysOf(p) },
        modelRestUntil = { settings.modelStats(it).restUntil },
        providerHeldUntil = { p -> settings.heldUntil(p, now()) },
        grade = { ref, duty -> Grades.effective(settings.grade(ref, duty.role()), promptHash) },
        reliability = { dev.freellm.FreeRouter.reliability(settings.modelStats(it), now()) },
        unavailable = { ref, keyId -> unavailableOn(ref, keyId) },
        activeKey = { settings.activeKey(it)?.id },
        describe = describe,
        providers = ModelPool.PROVIDERS,
        useKey = { p, id -> settings.useKey(p, id) },
        groupOf = { p, id -> settings.keyGroup(p, id) },
        noteOrg = { p, id, org -> settings.noteKeyOrg(p, id, org) },
        restKey = { p, id, until -> settings.restKey(p, id, until) },
        rotateKey = { p -> settings.rotateKey(p, now())?.let { KeyOption(it.id, it.label, settings.keyGroup(p, it.id), settings.keyRestUntil(p, it.id, now())) } },
        keyHealth = { p, id, ok, note -> settings.noteKeyHealth(p, id, ok, note) },
        keyHealthTyped = { p, id, ok, note, kind -> settings.noteKeyHealth(p, id, ok, note, kind = kind) },
        holdProvider = { p, until -> settings.holdProvider(p, until) },
        sleep = { sleep(it) },
        keyAuth = keyAuth,
    )

    /** The one object every call to a model goes through (25/6.1). */
    val llm: FreeLlm = FreeLlm(
        JarvisCatalogue.catalogue, config, now,
        settings.ledgerStore.let { s -> object : LedgerStore {
            override fun get(key: String) = s.get(key)
            override fun set(key: String, value: String?) = s.set(key, value)
        } },
        client = fake, connection = connection, decorate = decorate,
        log = { JarvisLog.i("Memory", it) }, warn = { JarvisLog.w("Memory", it) },
    )

    /** The chat client every call of the app goes through: leased, counted and learned from, with one log line per call. Null only for a kit built with neither a connection nor a fake. */
    val chat: ChatClient get() = llm.chatClient ?: error("the kit has no connection")

    val ledger get() = llm.ledger
    val router get() = llm.router

    private fun keysOf(p: Provider): List<KeyOption> {
        val entries = settings.keyEntries(p).filter { it.hasKey }
        if (entries.isEmpty()) return if (settings.key(p) != null) listOf(KeyOption("", "key", "key:", 0L)) else emptyList()
        return entries.map { KeyOption(it.id, it.label, settings.keyGroup(p, it.id), settings.keyRestUntil(p, it.id, now())) }
    }

    /** 20/5.1: what the last key test says about [ref] on key [keyId]: the account cannot call it (gone, refused, not listed). A model the test did not look at is not unavailable. */
    private fun unavailableOn(ref: ModelRef, keyId: String): String? {
        if (keyId.isEmpty()) return null
        val r = settings.pingResults(ref.provider, keyId).firstOrNull { it.model == ref.id } ?: return null
        return if (!r.ok && r.kind == PingKind.MODEL && now() - r.at < PING_STALE_MS) r.note else null
    }

    /** 20/6.1 The line written for the last call to [ref] (what the call log keeps beside it). */
    fun routeLine(ref: ModelRef): String? = llm.routeLine(ref)

    /** The account the active key of [p] belongs to (the allowance a request would count against now). */
    fun activeAccount(p: Provider): Account = llm.activeAccount(p)

    /** 20/3.1: what one request to [ref] may come to now, in tokens (see [FreeLlm.tokenLimit]); null for no limit worth keeping to. */
    fun tokenLimit(ref: ModelRef): Int? = llm.tokenLimit(ref)

    /** [inner] with every call leased, counted and learned from, and one log line per call saying where it went and why (20/3.1-3.2, 20/6.1). Tests wrap their own fake with it. */
    fun wrap(inner: ChatClient): ChatClient = llm.wrap(inner, { JarvisLog.i("Memory", it) }, { JarvisLog.w("Memory", it) })

    companion object {
        /** A key test's word that an account cannot call a model holds this long. */
        const val PING_STALE_MS = 7 * 86_400_000L
    }
}
