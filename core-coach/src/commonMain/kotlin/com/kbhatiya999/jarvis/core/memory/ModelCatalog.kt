package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ModelRef
import dev.freellm.Provider

/** What a model is suggested for. VOICE is the Gemini Live model, a constant in LiveSession; it is not in the lists. ROUTER marks the small model that classifies a request. */
enum class Role { LIGHT, HEAVY, ROUTER, VOICE }

/** FREE: free of charge as listed by the provider. PAID: costs money. UNKNOWN: a name the user added; nobody checked its price. */
enum class Tier { FREE, PAID, UNKNOWN }

/**
 * One model in the lists. [roles] are what it is *suggested* for: the model is ticked for light or heavy requests until the person ticks or unticks anything. They
 * are not a limit: any model can be ticked for either kind. [released] is "YYYY-MM-DD" (or "YYYY-MM" when only the month is known), what the lists are ordered by.
 */
data class ModelOption(
    val provider: Provider,
    val id: String,
    val label: String,
    val roles: Set<Role>,
    val tier: Tier,
    val released: String? = null,
    val preview: Boolean = false,
    /** The catalogue's idea of "capable" for deep requests (answer quality is never measured): by default the models suggested for heavy ones. */
    val capable: Boolean? = null,
    /**
     * In the curated list: ticked by default, because it is a stable (not preview) model of a provider that gives each model its own free limit, so it keeps answering. A model that is
     * only listed is there to be ticked by the person. A free limit is small, so the default list is short on purpose.
     */
    val curated: Boolean = false,
) {
    val ref get() = ModelRef(provider, id)
    val isCapable get() = capable ?: (Role.HEAVY in roles)
}

/**
 * The model lists, compiled into the app and edited by hand each release (spec Q10). Ids change often: the key test in Settings makes a real call to each model
 * with the person's own key, and "Add my own model" covers the rest.
 *
 * **The free-tier lists, newest first within each provider, active models only** (everything below offers a free tier and supports tool calls; a model the provider has
 * retired or only keeps for old users is left out). Checked 2026-11-28:
 *
 * - **Gemini**: Google's pricing page (Free Tier column, "Free of charge") and its deprecations page for release dates and retirements. Left out: Gemini 4 Carbon, Neon and
 *   Argon and 3.1 Pro (no free tier); 2.5 Pro and 2.5 Flash (deprecated, kept only for people who used them before: the API answers "no longer available to new users"); 3.7 Flash
 *   and 3.5 Flash (no longer in AI Studio, the endpoints only forward to a newer model); the TTS, image, live, transcribe, embedding and robotics models (not chat). Free applies
 *   only while the API key's project has no billing account: with one linked, every call is billed, whatever the model.
 * - **OpenRouter**: its public model list (`/api/v1/models`, no key needed): prompt and completion price 0, `tools` among the supported parameters, text output. Created dates are
 *   the list's. The free variants are rate limited, and the list changes weekly.
 * - **Groq**: **not read from Groq's own pages** (its site refuses scripted requests from the network this was checked on). From a November 2026 article quoting Groq's Free Plan Limits
 *   table and deprecations page: three chat models are on the free plan (Qwen 3.8 27B, GPT-OSS 120B, GPT-OSS 20B); Llama 3.3 70B, Llama 3.1 8B, Qwen 3.6 27B, Qwen 3 32B and Llama 4
 *   Scout are shut down for free accounts. Treat it as unchecked: the key test is the proof, and says which of these a key can really call.
 *
 * - **NVIDIA**: its public model list (`https://integrate.api.nvidia.com/v1/models`, no key needed, 30 entries on 2026-11-28; the embedding, safety, vision-only and speech ones left out). Release dates are
 *   OpenRouter's for the same model (the NIM list has none); Mistral Large 4's is the month only. Free means NVIDIA's free development API (about 40 requests a minute; its terms say testing and
 *   evaluation). Tool calling is **not checked on NVIDIA's endpoint** (no key was available): OpenRouter lists the same models with tools, and the key test is the proof.
 *
 * A price page is not proof a key can use a model (Gemini 2.5 Pro was listed as free and refused). The paid OpenRouter models at the end are kept for the person who wants them: they
 * are never ticked until the person ticks them, so nothing here spends money unasked.
 */
object ModelCatalog {
    /**
     * A model whose requests count against a small daily allowance of the whole account: OpenRouter's free models (ids ending in `:free`, and the free router), 50 a day without
     * credit and 1000 with $10. Gemini's and Groq's limits are per model or per key and handled by their own quota rules.
     */
    fun isFreeLimited(ref: ModelRef) = ref.isFreeLimited // 25/6.6: the provider's own data, [dev.freellm.Provider.sharedFreeAllowance]

    private val light = setOf(Role.LIGHT)
    private val lite = setOf(Role.LIGHT, Role.ROUTER)
    private val heavy = setOf(Role.HEAVY)
    private val both = setOf(Role.LIGHT, Role.HEAVY)
    private val none = emptySet<Role>()

    val defaults: List<ModelOption> = listOf(
        // Listed, but ticked for nothing until the person ticks it (kb, 2026-11-28: "disable hydrogen by default"). It stays first in the list: the list is newest first.
        ModelOption(Provider.GEMINI, "gemini-4-hydrogen", "Gemini 4 Hydrogen", none, Tier.FREE, "2026-11-12", capable = true),
        ModelOption(Provider.GEMINI, "gemini-3.8-flash", "Gemini 3.8 Flash", both, Tier.FREE, "2026-09-02", curated = true),
        ModelOption(Provider.GEMINI, "gemini-3.6-flash", "Gemini 3.6 Flash", both, Tier.FREE, "2026-07-21", curated = true),
        ModelOption(Provider.GEMINI, "gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", lite, Tier.FREE, "2026-07-21", curated = true),
        ModelOption(Provider.GEMINI, "gemini-3.1-flash-lite", "Gemini 3.1 Flash-Lite", light, Tier.FREE, "2026-05-07", curated = true), // Google: shutdown no earlier than 2027-05-07
        ModelOption(Provider.GEMINI, "gemini-3-flash-preview", "Gemini 3 Flash (preview)", both, Tier.FREE, "2025-12-17", preview = true),
        ModelOption(Provider.GEMINI, "gemini-2.5-flash-lite", "Gemini 2.5 Flash-Lite", light, Tier.FREE, "2025-07-22", curated = true),

        ModelOption(Provider.GROQ, "qwen/qwen3.8-27b", "Qwen 3.8 27B (Groq)", both, Tier.FREE, "2026-09", preview = true), // month only: it replaced Qwen 3.6 on 2026-09-14
        ModelOption(Provider.GROQ, "openai/gpt-oss-120b", "GPT-OSS 120B (Groq)", both, Tier.FREE, "2025-08-05", curated = true),
        ModelOption(Provider.GROQ, "openai/gpt-oss-20b", "GPT-OSS 20B (Groq)", light, Tier.FREE, "2025-08-05", curated = true),

        ModelOption(Provider.OPENROUTER, "baidu/ernie-5.5-flash-preview:free", "ERNIE 5.5 Flash Preview (free)", none, Tier.FREE, "2026-11-10", preview = true),
        ModelOption(Provider.OPENROUTER, "liquid/lfm-3-1.7b:free", "LFM3 1.7B (free, tiny)", none, Tier.FREE, "2026-11-07"),
        ModelOption(Provider.OPENROUTER, "particle-ai/particle-1:free", "Particle-1 (free)", none, Tier.FREE, "2026-10-28"),
        ModelOption(Provider.OPENROUTER, "recursive/flint-v1.0:free", "Flint (free)", none, Tier.FREE, "2026-10-22"),
        ModelOption(Provider.OPENROUTER, "nvidia/nemotron-3.5-super-vl:free", "Nemotron 3.5 Super VL (free)", none, Tier.FREE, "2026-10-15"),
        ModelOption(Provider.OPENROUTER, "nvidia/nemotron-3.5-lightning:free", "Nemotron 3.5 Lightning (free)", light, Tier.FREE, "2026-08-11"),
        ModelOption(Provider.OPENROUTER, "nvidia/nemotron-3-ultra-550b-a55b:free", "Nemotron 3 Ultra (free)", both, Tier.FREE, "2026-06-04"),
        ModelOption(Provider.OPENROUTER, "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free", "Nemotron 3 Nano Omni (free)", none, Tier.FREE, "2026-04-28"),
        ModelOption(Provider.OPENROUTER, "google/gemma-4-26b-a4b-it:free", "Gemma 4 26B A4B (free)", light, Tier.FREE, "2026-04-03"),
        ModelOption(Provider.OPENROUTER, "google/gemma-4-31b-it:free", "Gemma 4 31B (free)", light, Tier.FREE, "2026-04-02"),
        ModelOption(Provider.OPENROUTER, "openrouter/free", "Free Models Router (any free model)", none, Tier.FREE, "2026-02-01"),

        // NVIDIA NIM (build.nvidia.com): free for development. Newest first.
        ModelOption(Provider.NVIDIA, "moonshotai/kimi-k3.1-pro", "Kimi K3.1 Pro (NVIDIA)", heavy, Tier.FREE, "2026-10-23"),
        ModelOption(Provider.NVIDIA, "minimaxai/minimax-m3.1-flash", "MiniMax M3.1 Flash (NVIDIA)", light, Tier.FREE, "2026-10-19"),
        ModelOption(Provider.NVIDIA, "nvidia/nemotron-3.5-super-vl-120b-a12b", "Nemotron 3.5 Super VL (NVIDIA)", none, Tier.FREE, "2026-10-15"),
        ModelOption(Provider.NVIDIA, "stepfun-ai/step-5-preview", "Step 5 Preview (NVIDIA)", none, Tier.FREE, "2026-10-08", preview = true),
        ModelOption(Provider.NVIDIA, "mistralai/mistral-large-4-1t-a52b", "Mistral Large 4 (NVIDIA)", heavy, Tier.FREE, "2026-10"),
        ModelOption(Provider.NVIDIA, "z-ai/glm-5.3-flash", "GLM 5.3 Flash (NVIDIA)", light, Tier.FREE, "2026-08-26"),
        ModelOption(Provider.NVIDIA, "nvidia/nemotron-3.5-lightning-30b-a3b", "Nemotron 3.5 Lightning (NVIDIA)", light, Tier.FREE, "2026-08-11"),
        ModelOption(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b", "Nemotron 3 Ultra (NVIDIA)", both, Tier.FREE, "2026-06-04"),
        ModelOption(Provider.NVIDIA, "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning", "Nemotron 3 Nano Omni (NVIDIA)", none, Tier.FREE, "2026-04-28"),
        ModelOption(Provider.NVIDIA, "google/gemma-3-12b-it", "Gemma 3 12B (NVIDIA)", none, Tier.FREE, "2025-03-13"),

        ModelOption(Provider.OPENROUTER, "deepseek/deepseek-v4.1-flash", "DeepSeek V4.1 Flash", none, Tier.PAID),
        ModelOption(Provider.OPENROUTER, "google/gemini-3.8-flash", "Gemini 3.8 Flash (OpenRouter)", none, Tier.PAID),
        ModelOption(Provider.OPENROUTER, "anthropic/claude-haiku-5.5", "Claude Haiku 5.5", none, Tier.PAID),
        ModelOption(Provider.OPENROUTER, "anthropic/claude-sonnet-5.5", "Claude Sonnet 5.5", none, Tier.PAID),
        ModelOption(Provider.OPENROUTER, "deepseek/deepseek-v4-pro", "DeepSeek V4 Pro", none, Tier.PAID),
    )

    /** Every model the person can tick: the lists above in their order, then the names they added themselves (they fit every kind of request). */
    fun listed(custom: Map<Provider, List<String>> = emptyMap()): List<ModelOption> =
        (defaults + custom.flatMap { (p, ids) -> ids.map { ModelOption(p, it, "$it (mine)", Role.entries.toSet(), Tier.UNKNOWN) } }).distinctBy { it.ref }

    /**
     * The models ticked until the person ticks or unticks anything: the **curated** ones suggested for [c], in list order. The curated list is short on purpose (free limits are small, so
     * ticking everything only spreads requests over models that fail): stable models of the providers whose limit is per model, Gemini's Flash and Flash-Lite and Groq's two GPT-OSS. The
     * rest are listed to be ticked. This is a judgement from how each provider's free plan works, not a measurement: the key test and the ranking tell what answers on a given key.
     */
    fun suggested(c: TaskClass): List<ModelRef> {
        val role = if (c == TaskClass.LIGHT) Role.LIGHT else Role.HEAVY
        return defaults.filter { it.curated && role in it.roles }.map { it.ref }
    }

    /** The models suggested for [role] among the [allowed] providers, then the user's own names for those providers (they fit every role). */
    fun options(role: Role, allowed: Set<Provider>, custom: Map<Provider, List<String>> = emptyMap()): List<ModelOption> {
        val fixed = defaults.filter { it.provider in allowed && role in it.roles }
        val own = custom.flatMap { (p, ids) ->
            if (p !in allowed) emptyList() else ids.map { ModelOption(p, it, "$it (mine)", Role.entries.toSet(), Tier.UNKNOWN) }
        }
        return (fixed + own).distinctBy { it.ref }
    }

    fun isKnown(ref: ModelRef) = defaults.any { it.ref == ref }

    /** The catalogue's first suggestion for [role] among [allowed] providers, or null. */
    fun first(role: Role, allowed: Set<Provider>): ModelOption? =
        defaults.firstOrNull { it.curated && it.provider in allowed && role in it.roles } ?: defaults.firstOrNull { it.provider in allowed && role in it.roles }
}
