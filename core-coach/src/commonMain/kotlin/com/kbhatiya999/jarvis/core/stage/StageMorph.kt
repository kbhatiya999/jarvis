package com.kbhatiya999.jarvis.core.stage

/** 81/1.1 What the living stage does behind the Now page: whether the persona's art is there at all, and whether it may make an entrance. */
data class MorphPlan(val backdrop: Boolean, val entrance: Boolean)

/** Pure rules of the entrance that dissolves into a dimmed backdrop. One shot: nothing here loops. */
object StageMorph {
    const val ENTER_MS = 350
    const val HOLD_MS = 700L
    const val DISSOLVE_MS = 700

    /** How strong the art is at the top of the entrance, and how faint it stays behind the page (text must stay readable). */
    const val ENTRANCE_ALPHA = 0.9f
    const val BACKDROP_ALPHA = 0.14f

    /** Nothing at all for the default persona, in stealth, or in Battery Saver. A [MotionTier.STILL] stage (the system removes animations, or the person chose it) keeps the backdrop and skips the entrance. */
    fun plan(defaultPersona: Boolean, stealth: Boolean, batterySaver: Boolean, tier: MotionTier): MorphPlan {
        val backdrop = !defaultPersona && !stealth && !batterySaver
        return MorphPlan(backdrop, entrance = backdrop && tier != MotionTier.STILL)
    }

    /** The only two moments with an entrance: the app wakes, or a task is marked done. */
    fun entersOn(event: CoachStageEvent): Boolean = event == CoachStageEvent.Wake || event == CoachStageEvent.TaskDone
}
