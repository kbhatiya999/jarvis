package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ModelRef
import dev.freellm.Provider

/** Where a request came from. A wake (Jarvis looking around on its own) has nobody there to paste into the Gemini app; SYNC is a derived memory-sync item. */
enum class Source { VOICE, TEXT, WAKE, NOTIFICATION, SYNC }

/** The depth of a run: LIGHT is the quick side (every request starts there), HEAVY the deep side (after the quick side escalates). */
enum class TaskClass { LIGHT, HEAVY }

/** What the router needs to know: where the request came from, at which depth it runs now, and what is usable. */
data class RouteInput(
    val source: Source,
    val needsMemory: Boolean,
    val taskClass: TaskClass,
    /** "Powerful models" ON: everything runs on the phone and Groq and OpenRouter may be used. */
    val toggle: Boolean,
    /** Providers that have a key. */
    val keys: Set<Provider>,
    val online: Boolean = true,
    /** The phone has Neo4j credentials. The Gemini app reaches the graph through its own connector, so a hand-off does not need them. */
    val neo4jConfigured: Boolean = true,
    /** False after the last statement could not reach Neo4j. */
    val neo4jReachable: Boolean = true,
    /** The Gemini free-tier limit was hit recently. */
    val geminiQuotaHit: Boolean = false,
    /** The models the user ticked per kind of request (light or heavy), in order of use; empty means nothing is ticked and the catalogue's first suggestion is used. */
    val chosen: Map<TaskClass, List<ModelRef>> = emptyMap(),
)

sealed interface Route {
    /** Run the skill here with [model]. */
    data class Local(val model: ModelRef) : Route

    /** Copy the prompt and open the Gemini app. */
    data object HandOff : Route

    /** Answer from the voice model alone: nothing is read or saved. */
    data class VoiceOnly(val reason: String) : Route

    /** Queue it and say why. */
    data class Defer(val reason: String) : Route
}

/**
 * The router: a pure function (03-android-thin-client.md 4.3). First match wins.
 *
 * 1. no memory needed: VoiceOnly. 3. toggle ON: Local. 4. toggle OFF, light: Local on Gemini (HandOff if Gemini is unusable).
 * 5. toggle OFF, heavy, someone is there: HandOff. 6. toggle OFF, heavy, a wake: Local on Gemini. 7. nothing usable: Defer.
 * Toggle ON never hands off; toggle OFF never uses Groq or OpenRouter.
 *
 * Rule 2 (Neo4j unreachable or no credentials means VoiceOnly) applies to a *Local* run only. A hand-off is allowed without
 * phone credentials because the Gemini app has its own connector; it never pretends a write happened.
 */
object Router {
    /** The reason for small talk: the caller does not need to explain this one. */
    const val NO_MEMORY = "this needs no memory"

    fun route(i: RouteInput): Route {
        if (!i.needsMemory) return Route.VoiceOnly(NO_MEMORY)
        if (!i.online) return Route.Defer("the phone is offline")
        val picked = decide(i)
        if (picked is Route.Local) {
            val why = when {
                !i.neo4jConfigured -> "memory is not set up on this phone"
                !i.neo4jReachable -> "memory is unreachable right now"
                else -> null
            }
            if (why != null) {
                return if (!i.toggle && i.source != Source.WAKE) Route.HandOff
                else Route.VoiceOnly(if (i.toggle) "$why; with Run everything on this phone on, nothing goes to the Gemini app" else why)
            }
        }
        return picked
    }

    private fun decide(i: RouteInput): Route {
        val usable = (if (i.toggle) i.keys else i.keys.intersect(setOf(Provider.GEMINI)))
            .let { if (i.geminiQuotaHit) it - Provider.GEMINI else it }.toSet()
        val local = model(i, i.taskClass, usable)?.let { Route.Local(it) }
        return if (i.toggle) {
            local ?: Route.Defer(if (i.keys.isEmpty()) "no model key is set" else "every allowed model is out of quota")
        } else when (i.taskClass) {
            TaskClass.LIGHT -> local ?: handOffOrDefer(i, "no Gemini model is usable")
            TaskClass.HEAVY -> if (i.source == Source.WAKE) local ?: Route.Defer("no Gemini model is usable for a wake") else Route.HandOff
        }
    }

    private fun handOffOrDefer(i: RouteInput, why: String): Route = if (i.source == Source.WAKE) Route.Defer(why) else Route.HandOff

    private fun model(i: RouteInput, taskClass: TaskClass, usable: Set<Provider>): ModelRef? {
        i.chosen[taskClass].orEmpty().firstOrNull { it.provider in usable }?.let { return it }
        val role = if (taskClass == TaskClass.LIGHT) Role.LIGHT else Role.HEAVY
        return ModelCatalog.first(role, usable)?.ref
    }
}
