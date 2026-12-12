package com.kbhatiya999.jarvis.core.setup

import com.kbhatiya999.jarvis.core.presenter.SettingsGroup

/** What the app has seen of a step: when it last was ready, and when something refused it after that. */
data class StepStatus(val lastOkMs: Long? = null, val refusedAtMs: Long? = null)

/** Something that happened which may make a ready step stop being ready. */
sealed interface ReAuthEvent {
    data class TokenRefused(val recipeId: String) : ReAuthEvent
    data class AccountChanged(val recipeId: String) : ReAuthEvent
    data class ProviderRejected(val providerId: String) : ReAuthEvent
}

/** A step that was ready and is not any more: [route] is where one tap takes the person. */
data class ExpiredStep(val step: SetupStep, val group: SettingsGroup, val cause: String) {
    val route: String? get() = step.route
}

object SetupEngine {
    /** The steps an [event] hits: those of the recipe (or provider) that carry the matching trigger. */
    fun stepsHitBy(event: ReAuthEvent, steps: List<SetupStep> = SetupRegistry.steps()): List<SetupStep> = steps.filter { st ->
        st.visible && st.reAuth.any { t ->
            when (event) {
                is ReAuthEvent.TokenRefused -> t is ReAuthTrigger.TokenRefused && st.recipeId == event.recipeId
                is ReAuthEvent.AccountChanged -> t is ReAuthTrigger.AccountChanged && st.recipeId == event.recipeId
                is ReAuthEvent.ProviderRejected -> t is ReAuthTrigger.ProviderRejected && t.providerId == event.providerId
            }
        }
    }

    /**
     * The steps that were ready once ([StepStatus.lastOkMs]) and have since been refused, or are past an [ReAuthTrigger.Every] age. A step never set up is not
     * expired: it is just not done. Stubs are never expired.
     */
    fun expired(recipes: List<SetupRecipe>, status: (String) -> StepStatus, nowMs: Long): List<ExpiredStep> = recipes.flatMap { r ->
        r.visibleSteps.mapNotNull { st ->
            val s = status(st.id)
            val ok = s.lastOkMs ?: return@mapNotNull null
            val refused = s.refusedAtMs
            when {
                refused != null && refused >= ok -> ExpiredStep(st, r.group, "${st.title}: sign in again")
                st.reAuth.any { it is ReAuthTrigger.Every && nowMs - ok > it.days * DAY_MS } -> ExpiredStep(st, r.group, "${st.title}: it is time to check again")
                else -> null
            }
        }
    }

    /** The number each Settings group shows. */
    fun badges(expired: List<ExpiredStep>): Map<SettingsGroup, Int> = expired.groupingBy { it.group }.eachCount()

    private const val DAY_MS = 24 * 3_600_000L
}
