package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ModelCatalogue
import dev.freellm.Duty
import dev.freellm.Grade
import dev.freellm.Fnv
import dev.freellm.ModelOverride
import dev.freellm.ModelRef
import dev.freellm.Overrides
import dev.freellm.Provider
import dev.freellm.TierModel

/**
 * 25/4.2: the free tiers as the app uses them. The facts (providers, limits, tools, context, tiers) come from the `freellm` module's catalogue: FreeLLMAPI's public snapshot, with the library's own
 * corrections on top (`overrides.json` in the module). This file holds what only Jarvis decides ([JarvisCatalogue]): which of those models it uses, for which duty, before any grade, and the
 * labels it shows. [ModelCatalog] keeps the lists the owner ticks (paid and custom models included) for the wall-off settings; behind the wall the pool is made from here (`FreeRouter`).
 */
object JarvisCatalogue {
    private val heavy = setOf(Duty.HEAVY)
    private val light = setOf(Duty.LIGHT)

    /**
     * The models Jarvis uses, in the order it prefers them when scores tie. [duties] are what each is trusted with before it is graded (20/2.3): a model graded PASS for the mind serves the mind too,
     * and one with no HEAVY duty serves light work only. The NVIDIA and OpenRouter rows are trusted with light work only until the eval passes them for the mind.
     */
    val overrides = Overrides(listOf(
        ModelOverride(Provider.GEMINI, "gemini-3.8-flash", duties = heavy, label = "Gemini 3.8 Flash"),
        ModelOverride(Provider.GEMINI, "gemini-3.6-flash", duties = heavy, label = "Gemini 3.6 Flash"),
        ModelOverride(Provider.GEMINI, "gemini-3.5-flash-lite", duties = light, label = "Gemini 3.5 Flash-Lite"),
        ModelOverride(Provider.GEMINI, "gemini-3.1-flash-lite", duties = light, label = "Gemini 3.1 Flash-Lite"),
        ModelOverride(Provider.GROQ, "openai/gpt-oss-120b", duties = heavy),
        ModelOverride(Provider.GROQ, "openai/gpt-oss-20b", duties = light),
        ModelOverride(Provider.GROQ, "qwen/qwen3.8-27b", duties = heavy, label = "Qwen 3.8 27B (Groq)"),
        ModelOverride(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b", duties = light, label = "Nemotron 3 Ultra (NVIDIA)"),
        ModelOverride(Provider.NVIDIA, "nvidia/nemotron-3-super-120b-a12b", duties = light, label = "Nemotron 3 Super (NVIDIA)"),
        ModelOverride(Provider.OPENROUTER, "nvidia/nemotron-3.5-lightning:free", duties = light, label = "Nemotron 3.5 Lightning (OpenRouter, free)"),
    ))

    val catalogue: ModelCatalogue by lazy { ModelCatalogue.bundled(overrides, select = ModelCatalogue.Select.LISTED) }
}

object FreeTiers {
    /** Which snapshot of FreeLLMAPI's catalogue the numbers are from. */
    val SNAPSHOT: String get() = "FreeLLMAPI public snapshot ${JarvisCatalogue.catalogue.snapshotVersion}"

    val models: List<TierModel> get() = JarvisCatalogue.catalogue.models

    fun of(ref: ModelRef): TierModel? = JarvisCatalogue.catalogue.of(ref)

    fun of(provider: Provider): List<TierModel> = JarvisCatalogue.catalogue.of(provider)

    /** The models trusted with [role] before any grade: the pool's lists (16/4.1) are these. */
    fun forRole(role: ModelPool.Role): List<TierModel> = JarvisCatalogue.catalogue.forDuty(role.duty())

    /** The most one request to [ref] may come to by the catalogue alone (its smaller token limit), or null when it states none. */
    fun requestCap(ref: ModelRef): Int? = JarvisCatalogue.catalogue.requestCap(ref)

    /** Whether [ref] is a model with a small budget (its request must be shrunk to fit). */
    fun small(ref: ModelRef): Boolean = JarvisCatalogue.catalogue.small(ref)

    /** The cap for one tool result on [model]: [usual], or less for a small model. */
    fun resultCap(model: ModelRef, usual: Int) = if (small(model)) minOf(usual, dev.freellm.ToolResults.SMALL_MODEL_RESULT_CHARS) else usual

    const val SMALL_BELOW = ModelCatalogue.SMALL_BELOW
}

/** The duty the library routes a pool role by. */
fun ModelPool.Role.duty(): Duty = when (this) {
    ModelPool.Role.MIND -> Duty.HEAVY
    ModelPool.Role.LIGHT -> Duty.LIGHT
    ModelPool.Role.VOICE -> error("the voice is not a chat duty")
}

/** The pool role a library duty is. */
fun Duty.role(): ModelPool.Role = if (this == Duty.HEAVY) ModelPool.Role.MIND else ModelPool.Role.LIGHT

/**
 * 20/2.3: what the eval set (16/7.1) found for one model and role, tied to the mind's prompts as they were then ([hash]): when the prompts change the grade is stale and the model counts as
 * untested again. [at] is "YYYY-MM-DD".
 */
data class GradeRecord(val model: ModelRef, val role: ModelPool.Role, val grade: Grade, val hash: String, val at: String)

object Grades {
    /**
     * The grade the eval's numbers earn: PASS when the mind invented nothing, named no wrong target, broke no rule and kept both precision and recall high, WEAK otherwise. The
     * thresholds are a stand-in the owner may move: they only order models of one tier.
     */
    fun of(precisionMean: Double, recallMean: Double, invented: Int, wrongTargets: Int, forbidden: Int): Grade =
        if (invented == 0 && wrongTargets == 0 && forbidden == 0 && precisionMean >= 0.9 && recallMean >= 0.8) Grade.PASS else Grade.WEAK

    /** [record]'s grade now: UNTESTED when there is none, or it was earned under other prompts than [currentHash]. */
    fun effective(record: GradeRecord?, currentHash: String): Grade = if (record == null || record.hash != currentHash) Grade.UNTESTED else record.grade

    /** What the app ships: grades earned by the eval and copied here by hand (the eval prints the line). Empty: nothing has been graded on a real model yet. */
    val shipped: List<GradeRecord> = emptyList()
}

/** 20/2.3: the text the mind is told that the eval measures, and a hash of it (FNV-1a, 64 bits: it only has to notice a change). The eval's own SHA-256 is of the same text. */
object MindPrompts {
    fun text(): String = listOf(Mind.SYSTEM, Mind.SWEEP_SYSTEM, FastReads.PREFER, FastReads.definitions.joinToString("\n") { it.name + ": " + it.description }).joinToString("\n---\n")

    fun hash(text: String = text()): String = Fnv.hash(text)
}
