package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ModelRef
import dev.freellm.Provider

/**
 * 16/4.1: roles, not routes. Each kind of work has a fixed list of models, strongest first, all on free tiers: the voice is Gemini Live; the mind
 * (following a talk, answering from memory, drafting changes) is Gemini Flash on the one Gemini key, then a strong Groq model when Gemini's free
 * limit is hit; light work (small background jobs) uses the small models. A model is skipped while it cannot be used (no key, its provider's
 * limit hit, the model resting after failures, the key in use resting); when none is left the caller hands the work to the Gemini app.
 * 20/4.1: behind the wall the order of the models is no longer this fixed list: [FreeRouter] ranks the catalogue ([FreeTiers]) by grade, room and recent answers. These lists stay as the
 * pool's starting roles (they are the catalogue's MIND and LIGHT models, kept equal by a test) and for [blocked] and [order], which the router replaced behind the wall.
 * Within a provider the existing key rotation (`MemorySettings.rotateKey`, up to [MAX_KEYS] keys) moves to the next key on a rate limit.
 */
object ModelPool {
    enum class Role { VOICE, MIND, LIGHT }

    /** The voice: the live model the session uses (`LiveSession.VOICE_MODELS`), primary first, listed so the roles are in one place. */
    val VOICE = listOf(
        ModelRef(Provider.GEMINI, "gemini-3.8-live"),
        ModelRef(Provider.GEMINI, "gemini-live-1"),
    )

    val MIND = listOf(
        ModelRef(Provider.GEMINI, "gemini-3.8-flash"),
        ModelRef(Provider.GEMINI, "gemini-3.6-flash"),
        ModelRef(Provider.GROQ, "openai/gpt-oss-120b"),
        ModelRef(Provider.GROQ, "qwen/qwen3.8-27b"),
    )

    val LIGHT = listOf(
        ModelRef(Provider.GEMINI, "gemini-3.5-flash-lite"),
        ModelRef(Provider.GEMINI, "gemini-3.1-flash-lite"),
        ModelRef(Provider.GROQ, "openai/gpt-oss-20b"),
    )

    /**
     * The providers the pool uses: free tiers only (owner, 2026-11-30). 20/2.2: OpenRouter's and NVIDIA's free models join Gemini and Groq behind the wall when the owner has a key for
     * them (they serve light work until the eval grades them for the mind, 20/2.3).
     */
    val PROVIDERS = setOf(Provider.GEMINI, Provider.GROQ, Provider.OPENROUTER, Provider.NVIDIA)

    fun models(role: Role): List<ModelRef> = when (role) {
        Role.VOICE -> VOICE
        Role.MIND -> MIND
        Role.LIGHT -> LIGHT
    }

    /** One model of a role and why it cannot be used now (null: it can). */
    data class Slot(val ref: ModelRef, val blocked: String?)

    /** Every model of [role] in order, each with [blocked]'s answer: for the log and the settings screen. */
    fun slots(role: Role, blocked: (ModelRef) -> String?): List<Slot> = models(role).map { Slot(it, blocked(it)) }

    /** The models of [role] that can be used now, in order: the first is the one to ask, the rest are the failover. */
    fun order(role: Role, blocked: (ModelRef) -> String?): List<ModelRef> = slots(role, blocked).filter { it.blocked == null }.map { it.ref }

    /**
     * Why [ref] cannot be used at [now] from what the settings know, or null. [keys]: providers with a key; [quotaHit]: providers whose free limit
     * was hit recently; [restUntil]: when the model may be asked again after failures (0: now); [keyRestUntil]: when the provider's key in use may
     * be used again (0: now).
     */
    fun blocked(
        ref: ModelRef,
        now: Long,
        keys: Set<Provider>,
        quotaHit: Set<Provider>,
        restUntil: (ModelRef) -> Long,
        keyRestUntil: (Provider) -> Long,
    ): String? = when {
        ref.provider !in PROVIDERS -> "not a free-tier provider of the pool"
        ref.provider !in keys -> "no ${ref.provider.label} key"
        ref.provider in quotaHit -> "${ref.provider.label}'s free limit was hit"
        keyRestUntil(ref.provider) > now -> "the ${ref.provider.label} key in use is resting"
        restUntil(ref) > now -> "resting after failures"
        else -> null
    }
}
