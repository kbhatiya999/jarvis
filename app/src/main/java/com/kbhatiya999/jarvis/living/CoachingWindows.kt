package com.kbhatiya999.jarvis.living

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel

/**
 * 84/5.1 The seven full-screen coaching windows the coach can raise over everything.
 * Each carries a [title], one [line], its [cue], and 1-2 actions rendered in [CoachingWindowHost].
 */
sealed class CoachingWindow(
    open val title: String,
    open val line: String,
    val cue: Cue,
    val urgent: Boolean = false,
) {
    data class MorningPlan(
        val firstTitle: String? = null,
        override val title: String = "Morning plan",
        override val line: String = "Let's start with what matters today.",
    ) : CoachingWindow(title, line, Cue.GREETING)

    data class FocusStart(
        val task: TaskRow? = null,
        override val title: String = task?.title ?: "Focus",
        override val line: String = "One step at a time. Stay with this.",
    ) : CoachingWindow(title, line, Cue.FOCUS)

    data class SlippingNudge(
        val task: TaskRow? = null,
        override val title: String = task?.title ?: "Slipping",
        override val line: String = "This has waited a while. Finish it or move it cleanly.",
    ) : CoachingWindow(title, line, Cue.URGENT, urgent = true)

    data class DelayedMissed(
        val task: TaskRow? = null,
        override val title: String = task?.title ?: "Calm recovery",
        override val line: String = "Missed a window. Pick a fresh time with no guilt.",
    ) : CoachingWindow(title, line, Cue.MISSED)

    data class DoneCelebration(
        val taskTitle: String? = null,
        val doneToday: Int = 1,
        override val title: String = taskTitle ?: "Well done",
        override val line: String = "That's $doneToday done today.",
    ) : CoachingWindow(title, line, Cue.CELEBRATION)

    data class EveningShutdown(
        val doneToday: Int = 0,
        val remaining: Int = 0,
        override val title: String = "Evening shutdown",
        override val line: String = if (remaining > 0) "$doneToday done today, $remaining left to carry forward." else "$doneToday done today. Close the day cleanly.",
    ) : CoachingWindow(title, line, Cue.MISSED)

    data class WeeklyReviewPrompt(
        val summary: String? = null,
        override val title: String = "Weekly review",
        override val line: String = summary ?: "Get clear, get current, get creative.",
    ) : CoachingWindow(title, line, Cue.LISTENING)
}

/** 84/5.1 Simple state holder so other code can raise or dismiss a coaching window. */
object CoachingWindows {
    var current by mutableStateOf<CoachingWindow?>(null)
        private set

    fun show(window: CoachingWindow) {
        current = window
    }

    fun dismiss() {
        current = null
    }
}

private data class WindowCopy(
    val kicker: String,
    val title: String,
    val line: String,
    val primaryLabel: String,
    val secondaryLabel: String?,
)

@Composable
private fun windowCopy(window: CoachingWindow, look: LivingLook, stealth: Boolean): WindowCopy = when (window) {
    is CoachingWindow.MorningPlan -> {
        val maskedFirst = window.firstTitle?.let { safe(it) }
        WindowCopy(
            kicker = if (stealth) "Plan" else look.name,
            title = when {
                stealth -> maskedFirst ?: "Morning plan"
                maskedFirst != null -> maskedFirst
                look.stage -> "Lights up"
                else -> window.title
            },
            line = when {
                stealth -> "Choose what matters today."
                maskedFirst != null && look.stage -> "First mark on the setlist. Ready to begin?"
                maskedFirst != null -> "Start with this today?"
                look.stage -> "Lights up. Let's lock in your first mark."
                else -> window.line
            },
            primaryLabel = "Plan today",
            secondaryLabel = "Not now",
        )
    }
    is CoachingWindow.FocusStart -> {
        val maskedTask = window.task?.let { safe(it.title) }
        WindowCopy(
            kicker = if (stealth) "Focus" else look.name,
            title = maskedTask ?: if (stealth) "Focus" else if (look.stage) "Spotlight" else window.title,
            line = when {
                stealth -> "Start this step."
                look.stage -> "Spotlight on. Hit this mark and nothing else."
                else -> window.line
            },
            primaryLabel = "Start focus",
            secondaryLabel = "Not now",
        )
    }
    is CoachingWindow.SlippingNudge -> {
        val maskedTask = window.task?.let { safe(it.title) }
        WindowCopy(
            kicker = if (stealth) "Reminder" else look.name,
            title = maskedTask ?: if (stealth) "Overdue item" else if (look.stage) "Showtime check" else window.title,
            line = when {
                stealth -> "Finish now or reschedule."
                look.stage -> "This cue is running late — hit it now or move it cleanly."
                else -> window.line
            },
            primaryLabel = if (window.task != null) "Done" else "Take a look",
            secondaryLabel = "Not now",
        )
    }
    is CoachingWindow.DelayedMissed -> {
        val maskedTask = window.task?.let { safe(it.title) }
        WindowCopy(
            kicker = if (stealth) "Reset" else look.name,
            title = maskedTask ?: if (stealth) "Reschedule" else if (look.stage) "Reset the mark" else window.title,
            line = when {
                stealth -> "Pick a fresh time."
                look.stage -> "Missed a beat — breathe, reset the mark, and keep moving."
                else -> window.line
            },
            primaryLabel = if (window.task != null) "Move to week" else "Reset",
            secondaryLabel = "Not now",
        )
    }
    is CoachingWindow.DoneCelebration -> {
        val maskedTask = window.taskTitle?.let { safe(it) }
        WindowCopy(
            kicker = if (stealth) "Done" else look.name,
            title = maskedTask ?: if (stealth) "Completed" else if (look.stage) "Standing ovation" else window.title,
            line = when {
                stealth -> "${window.doneToday} completed today."
                look.stage -> "Clean finish — that's ${window.doneToday} on the board today."
                else -> "Nicely done. That's ${window.doneToday} today."
            },
            primaryLabel = "Continue",
            secondaryLabel = null,
        )
    }
    is CoachingWindow.EveningShutdown -> WindowCopy(
        kicker = if (stealth) "Evening" else look.name,
        title = if (stealth) "End of day" else if (look.stage) "Curtain call" else window.title,
        line = when {
            stealth -> "${window.doneToday} completed today."
            look.stage -> "Protect the instrument — ${window.doneToday} landed today. Rest for tomorrow."
            else -> window.line
        },
        primaryLabel = "Wrap up",
        secondaryLabel = "Not now",
    )
    is CoachingWindow.WeeklyReviewPrompt -> WindowCopy(
        kicker = if (stealth) "Review" else look.name,
        title = if (stealth) "Weekly review" else if (look.stage) "Man in the Mirror" else window.title,
        line = when {
            stealth -> "Review your inbox, projects, and areas."
            look.stage -> "Check the setlist: clear the tray and pick next week."
            else -> window.line
        },
        primaryLabel = "Start review",
        secondaryLabel = "Not now",
    )
}

private fun runPrimaryAction(window: CoachingWindow, host: LivingHost) {
    when (window) {
        is CoachingWindow.MorningPlan -> {
            CoachingWindows.dismiss()
            host.open(LivingRoute.Today)
        }
        is CoachingWindow.FocusStart -> {
            CoachingWindows.dismiss()
            host.open(LivingRoute.Today)
        }
        is CoachingWindow.SlippingNudge -> {
            CoachingWindows.dismiss()
            val task = window.task
            if (task != null) host.done(task) else host.open(LivingRoute.Today)
        }
        is CoachingWindow.DelayedMissed -> {
            val task = window.task
            if (task != null) host.note(host.actions.move(task.id, "week")) else host.open(LivingRoute.Today)
            CoachingWindows.dismiss()
        }
        is CoachingWindow.DoneCelebration -> CoachingWindows.dismiss()
        is CoachingWindow.EveningShutdown -> {
            CoachingWindows.dismiss()
            host.open(LivingRoute.Coach)
        }
        is CoachingWindow.WeeklyReviewPrompt -> {
            CoachingWindows.dismiss()
            host.open(LivingRoute.List(ListKind.REVIEW))
        }
    }
}

/** 84/5.1 Full-screen coaching windows shown over everything when [CoachingWindows.show] raises one. */
@Composable
fun CoachingWindowHost(vm: JarvisViewModel, host: LivingHost) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val active = CoachingWindows.current
    var shown by remember { mutableStateOf<CoachingWindow?>(null) }
    if (active != null) shown = active

    LaunchedEffect(active, stealth) {
        if (active != null && !stealth) host.react(active.cue)
    }

    BackHandler(enabled = active != null) { CoachingWindows.dismiss() }

    AnimatedVisibility(visible = active != null, enter = fadeIn(), exit = fadeOut()) {
        val window = shown ?: return@AnimatedVisibility
        val copy = windowCopy(window, look, stealth)
        Box(
            Modifier
                .fillMaxSize()
                .background(look.sky.copy(alpha = 0.92f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = "Dismiss coaching window",
                ) { /* consume background taps */ }
                .safeDrawingPadding()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            LivingCard(
                modifier = Modifier.widthIn(max = 520.dp),
                highlight = !stealth,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        copy.kicker,
                        style = LivingType.small,
                        color = if (window.urgent && !stealth) look.warn else look.accent,
                    )
                    Text(
                        copy.title,
                        style = LivingType.heading,
                        color = look.text,
                    )
                    Text(
                        copy.line,
                        style = LivingType.body,
                        color = look.muted,
                    )
                    LivingButtons {
                        LivingButton(copy.primaryLabel, primary = true) {
                            runPrimaryAction(window, host)
                        }
                        copy.secondaryLabel?.let { label ->
                            LivingButton(label) { CoachingWindows.dismiss() }
                        }
                    }
                }
            }
        }
    }
}
