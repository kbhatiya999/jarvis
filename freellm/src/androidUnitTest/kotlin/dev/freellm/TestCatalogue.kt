package dev.freellm

/**
 * A catalogue for tests: the bundled snapshot with the ten models an app might list, each with the duty it is trusted with before any grade (the same choices as the Jarvis app's own overrides, so
 * the router's behaviour is tested on realistic rows).
 */
object TestCatalogue {
    private val heavy = setOf(Duty.HEAVY)
    private val light = setOf(Duty.LIGHT)

    val overrides = Overrides(listOf(
        ModelOverride(Provider.GEMINI, "gemini-3.8-flash", duties = heavy),
        ModelOverride(Provider.GEMINI, "gemini-3.6-flash", duties = heavy),
        ModelOverride(Provider.GEMINI, "gemini-3.5-flash-lite", duties = light),
        ModelOverride(Provider.GEMINI, "gemini-3.1-flash-lite", duties = light),
        ModelOverride(Provider.GROQ, "openai/gpt-oss-120b", duties = heavy),
        ModelOverride(Provider.GROQ, "openai/gpt-oss-20b", duties = light),
        ModelOverride(Provider.GROQ, "qwen/qwen3.8-27b", duties = heavy),
        ModelOverride(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b", duties = light),
        ModelOverride(Provider.NVIDIA, "nvidia/nemotron-3-super-120b-a12b", duties = light),
        ModelOverride(Provider.OPENROUTER, "nvidia/nemotron-3.5-lightning:free", duties = light),
    ))

    val catalogue: ModelCatalogue by lazy { ModelCatalogue.bundled(overrides, select = ModelCatalogue.Select.LISTED) }
}
