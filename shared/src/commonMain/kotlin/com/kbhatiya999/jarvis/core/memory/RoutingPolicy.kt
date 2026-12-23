package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ModelRef
import dev.freellm.Provider

/**
 * Snapshot of the inputs [RoutingPolicy] reads. Built by an adapter ([Memory.routingSnapshot]);
 * callers ask the policy and never inspect the flags directly.
 */
data class RoutingSnapshot(
    val keys: Set<Provider>,
    val geminiQuotaHit: Boolean,
    val powerful: Boolean,
    val poolProviders: Set<Provider> = ModelPool.PROVIDERS,
)

/** One filter rule's outcome: the [provider] it removed and the plain-language [reason]. */
data class RemovedProvider(val provider: Provider, val reason: String)

/** Which providers may answer right now, plus why each other provider was removed. */
data class ProviderDecision(
    val allowed: Set<Provider>,
    val removed: List<RemovedProvider>,
) {
    /** The first reason [provider] was removed, or null if it is allowed. */
    fun reasonFor(provider: Provider): String? = removed.firstOrNull { it.provider == provider }?.reason
}

/** One model filtered out of a candidate list, with the plain-language [reason]. */
data class RemovedModel(val model: ModelRef, val reason: String)

/** Ordered candidate models allowed to answer right now, plus why each removed model was dropped. */
data class ModelDecision(
    val allowed: List<ModelRef>,
    val removed: List<RemovedModel>,
)

/**
 * 119/1.1 Pure routing policy (D1e): filter-shaped rules remove providers and models, each with a reason.
 * The inbox wall is always on (D1d), so [ModelPool.PROVIDERS] is the provider pool regardless of [RoutingSnapshot.powerful].
 * [RoutingSnapshot.powerful] still governs [briefTaskClass], [allowsNightSort], and (with no Groq key) [runOnPhone].
 */
object RoutingPolicy {
    private val providerRules: List<(Provider, RoutingSnapshot) -> String?> = listOf(
        { p, s -> if (p !in s.poolProviders) "not a free-tier provider of the pool" else null },
        { p, s -> if (p !in s.keys) "no ${p.label} key" else null },
        { p, s -> if (p == Provider.GEMINI && s.geminiQuotaHit) "Gemini's free limit was hit" else null },
    )

    /** Applies [providerRules] in order to [candidates]; the first matching rule removes a provider with its reason. */
    fun providers(snapshot: RoutingSnapshot, candidates: Iterable<Provider> = Provider.entries): ProviderDecision {
        val allowed = LinkedHashSet<Provider>()
        val removed = ArrayList<RemovedProvider>()
        for (p in candidates) {
            val reason = providerRules.firstNotNullOfOrNull { rule -> rule(p, snapshot) }
            if (reason == null) allowed += p else removed += RemovedProvider(p, reason)
        }
        return ProviderDecision(allowed, removed)
    }

    /** Filters [models] through [providers], keeping order and recording a reason for each removed model. */
    fun filterModels(models: List<ModelRef>, snapshot: RoutingSnapshot): ModelDecision {
        val providerDecision = providers(snapshot)
        val allowed = ArrayList<ModelRef>(models.size)
        val removed = ArrayList<RemovedModel>()
        for (m in models) {
            val reason = providerDecision.reasonFor(m.provider)
            if (reason == null) allowed += m else removed += RemovedModel(m, reason)
        }
        return ModelDecision(allowed, removed)
    }

    /**
     * T60: third-party (non-Google) providers get no remarks or typed talk unless the person
     * explicitly allowed private data for that provider.
     */
    fun providersForTalk(
        providers: Set<Provider>,
        allowPrivate: (Provider) -> Boolean,
    ): Set<Provider> = providers.filterTo(LinkedHashSet()) { !it.thirdParty || allowPrivate(it) }

    /** T60: filters [models] so third-party providers receive no remarks or typed talk unless allowed. */
    fun filterForTalk(
        models: List<ModelRef>,
        allowPrivate: (Provider) -> Boolean,
    ): ModelDecision {
        val allowed = ArrayList<ModelRef>(models.size)
        val removed = ArrayList<RemovedModel>()
        for (m in models) {
            if (!m.provider.thirdParty || allowPrivate(m.provider)) allowed += m
            else removed += RemovedModel(m, "third-party provider is not allowed to receive talk or remarks")
        }
        return ModelDecision(allowed, removed)
    }

    /** Whether [Router] treats a request as staying on this phone instead of handing off when a Groq key is present or "Run everything on this phone" is on. */
    fun runOnPhone(snapshot: RoutingSnapshot): Boolean =
        snapshot.powerful || Provider.GROQ in snapshot.keys

    /** Which [TaskClass] a brief runs at. */
    fun briefTaskClass(snapshot: RoutingSnapshot): TaskClass =
        if (snapshot.powerful) TaskClass.HEAVY else TaskClass.LIGHT

    /** Whether a quiet night sort may be planned. */
    fun allowsNightSort(snapshot: RoutingSnapshot): Boolean = snapshot.powerful
}
