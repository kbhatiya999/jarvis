package com.kbhatiya999.jarvis.core.stage

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * 76/6.1 What happens to the persona on stage. The stage has no control buttons (owner rule, 2026-12-12): animation and sound fire on these signals and on natural gestures, never from a button.
 * [purpose] is the pack purpose a clip or audio bite is chosen by (`manifest.v2.json`: wake_greeting, celebration_done, urgency_nudge, focus_rehearsal, calm_recovery, random_stage).
 */
enum class CoachStageEvent(val purpose: StagePurpose) {
    Wake(StagePurpose.WAKE_GREETING),
    TaskDone(StagePurpose.CELEBRATION_DONE),
    Urgent(StagePurpose.URGENCY_NUDGE),
    FocusStart(StagePurpose.FOCUS_REHEARSAL),
    CalmRecovery(StagePurpose.CALM_RECOVERY),
    /** The coach is speaking: the stage follows the voice level ([StageLevels]), it does not play a clip. */
    Speak(StagePurpose.RANDOM_STAGE),
    /** A tap on the stage: one pulse or a quote. */
    Tap(StagePurpose.RANDOM_STAGE),
}

enum class StagePurpose(val key: String) {
    WAKE_GREETING("wake_greeting"), CELEBRATION_DONE("celebration_done"), URGENCY_NUDGE("urgency_nudge"),
    FOCUS_REHEARSAL("focus_rehearsal"), CALM_RECOVERY("calm_recovery"), RANDOM_STAGE("random_stage"),
}

/** How much the stage moves. Full: every cue, Reduced (the default): one short pulse per cue, Still: pictures only, no motion and no sound. */
enum class MotionTier { FULL, REDUCED, STILL;
    companion object {
        val DEFAULT = REDUCED
        fun parse(value: String?): MotionTier = entries.firstOrNull { it.name.equals(value?.trim(), true) } ?: DEFAULT

        /** The tier that is really used: the system's "remove animations" setting forces [STILL]; Battery Saver caps [FULL] at [REDUCED] so reactions to real moments stay (§11). */
        fun effective(chosen: MotionTier, systemAnimationsOff: Boolean, batterySaver: Boolean): MotionTier = when {
            systemAnimationsOff -> STILL
            batterySaver && chosen == FULL -> REDUCED
            else -> chosen
        }
    }
}

enum class MotionKind { NONE, PULSE, SWAY, SETTLE, FLASH }

/** What to play for one event: the clip/bite purpose, the motion, how long, and whether a sound may play. */
data class StageCue(val event: CoachStageEvent, val purpose: StagePurpose, val motion: MotionKind, val durationMs: Int, val sound: Boolean)

/** What the stage does for the situation right now. */
data class StageContext(
    val tier: MotionTier = MotionTier.DEFAULT,
    /** Procedural sound is off until the person turns it on. */
    val soundEnabled: Boolean = false,
    /** A phone call, or a voice session that is listening or speaking: nothing may make a sound then. */
    val quiet: Boolean = false,
    /** Ambient motion while nothing happens is off until the person turns it on. */
    val ambientEnabled: Boolean = false,
)

/** Pure rules from an event to a [StageCue]. No Android, no clock, no randomness: the shell picks the clip and plays it. */
object StageKit {
    fun cue(event: CoachStageEvent, ctx: StageContext): StageCue {
        val full = when (event) {
            CoachStageEvent.Wake -> MotionKind.SWAY to 1600
            CoachStageEvent.TaskDone -> MotionKind.FLASH to 1400
            CoachStageEvent.Urgent -> MotionKind.PULSE to 1200
            CoachStageEvent.FocusStart -> MotionKind.SETTLE to 1800
            CoachStageEvent.CalmRecovery -> MotionKind.SETTLE to 2400
            CoachStageEvent.Speak -> MotionKind.SWAY to 0
            CoachStageEvent.Tap -> MotionKind.PULSE to 600
        }
        val (motion, ms) = when (ctx.tier) {
            MotionTier.FULL -> full
            MotionTier.REDUCED -> if (event == CoachStageEvent.Speak) MotionKind.NONE to 0 else MotionKind.PULSE to minOf(full.second, 500)
            MotionTier.STILL -> MotionKind.NONE to 0
        }
        val sound = ctx.soundEnabled && !ctx.quiet && ctx.tier != MotionTier.STILL && event != CoachStageEvent.Speak
        return StageCue(event, event.purpose, motion, ms, sound)
    }

    /** Whether the stage keeps moving by itself while nothing happens: only when the person asked, and never in [MotionTier.STILL]. */
    fun ambient(ctx: StageContext): Boolean = ctx.ambientEnabled && ctx.tier != MotionTier.STILL
}

/** The app-wide bus the shell listens to. Emitting never blocks and never suspends: an event nobody is listening for is dropped, except the moments in `HELD`, which wait two minutes for the stage to open. */
object StageEvents {
    private val flow = MutableSharedFlow<CoachStageEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<CoachStageEvent> = flow.asSharedFlow()
    private var pending: Pair<CoachStageEvent, TimeSource.Monotonic.ValueTimeMark>? = null

    fun emit(event: CoachStageEvent) {
        // 76/7.1 a moment worth showing that happens while the stage is closed waits for it
        if (flow.subscriptionCount.value == 0 && event in HELD) pending = event to TimeSource.Monotonic.markNow()
        flow.tryEmit(event)
    }

    /** The held moment, once, if it is still fresh (two minutes). */
    fun takePending(): CoachStageEvent? {
        val (event, at) = pending ?: return null
        pending = null
        return event.takeIf { at.elapsedNow() < 2.minutes }
    }

    private val HELD = setOf(CoachStageEvent.TaskDone, CoachStageEvent.FocusStart, CoachStageEvent.CalmRecovery)
}
