package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 84/4.1 (lane 3) Project detail: outcome line, steps in order (next step highlighted with a
 * "Next step" primary button), hurdles with their if-then, and waiting-for with who and since.
 */
@Composable
fun ProjectPane(id: String, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    var refreshTick by remember(id) { mutableIntStateOf(0) }
    var locallyDoneIds by remember(id) { mutableStateOf(emptySet<String>()) }
    var activeItemRow by remember(id) { mutableStateOf<ListRow?>(null) }

    val project = remember(id, refreshTick) { host.reads.project(id) }

    if (project == null) {
        Column(
            modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LivingHeader("Project") { LivingButton("Back") { host.back() } }
            LivingCard {
                Text("This project isn't on this phone right now.", style = LivingType.body, color = look.muted)
                LivingButtons { LivingButton("Back to Explore") { host.back() } }
            }
        }
        return
    }

    val steps = remember(project.steps, locallyDoneIds) {
        project.steps.map { step ->
            if (step.id in locallyDoneIds) step.copy(done = true, next = false) else step
        }
    }
    val nextStep = remember(steps) {
        steps.firstOrNull { it.next && !it.done } ?: steps.firstOrNull { !it.done }
    }
    val dueLabel = project.dueMs?.let { "Due ${formatProjectDate(it)}" }
    val subtitle = listOfNotNull(project.area?.takeIf { it.isNotBlank() }, dueLabel)
        .joinToString(" · ")
        .ifBlank { null }

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LayerTag(Layer.PROJECT)
        LivingHeader(safe(project.title), subtitle) {
            LivingButton("Back") { host.back() }
        }

        project.outcome?.takeIf { it.isNotBlank() }?.let { outcome ->
            LivingCard {
                Text("Outcome", style = LivingType.small, color = look.accent)
                Text(
                    if (stealth) "Outcome hidden in stealth." else outcome,
                    style = LivingType.body,
                    color = if (stealth) look.muted else look.text,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        if (nextStep != null) {
            val stepPosition = steps.indexOfFirst { it.id == nextStep.id } + 1
            LivingCard(highlight = true) {
                Text(
                    "Up next · Step $stepPosition of ${steps.size}",
                    style = LivingType.small,
                    color = look.accent,
                )
                Text(
                    safe(nextStep.title),
                    style = LivingType.title,
                    color = look.text,
                    modifier = Modifier.padding(top = 4.dp),
                )
                LivingButtons {
                    LivingButton("Next step", primary = true) {
                        locallyDoneIds = locallyDoneIds + nextStep.id
                        host.done(TaskRow(id = nextStep.id, title = nextStep.title, projectId = project.id))
                        refreshTick++
                    }
                }
            }
        }

        LivingCard {
            Text(
                "Steps, in order",
                style = LivingType.small,
                color = look.accent,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            if (steps.isEmpty()) {
                Text("No steps planned for this project yet.", style = LivingType.body, color = look.muted)
                LivingButtons {
                    LivingButton("Talk it through") { host.open(LivingRoute.Coach) }
                }
            } else {
                steps.forEachIndexed { index, step ->
                    val isNext = nextStep?.id == step.id
                    val detail = when {
                        step.done -> "Completed"
                        isNext -> "Next up"
                        else -> null
                    }
                    val trailing = when {
                        step.done -> "Done"
                        isNext -> "Next"
                        else -> null
                    }
                    Box(
                        modifier = if (isNext) {
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(look.card)
                                .padding(horizontal = 10.dp)
                        } else {
                            Modifier.fillMaxWidth()
                        },
                    ) {
                        LivingRow(
                            title = step.title,
                            detail = detail,
                            trailing = trailing,
                            onClick = if (!step.done) {
                                { activeItemRow = ListRow(step.id, step.title, detail, trailing) }
                            } else {
                                null
                            },
                        )
                    }
                }
                if (nextStep == null) {
                    Text(
                        "All steps are done.",
                        style = LivingType.small,
                        color = look.muted,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    LivingButtons {
                        LivingButton("Open Coach") { host.open(LivingRoute.Coach) }
                    }
                }
            }
        }

        if (project.hurdles.isNotEmpty()) {
            LivingCard {
                Text(
                    "Hurdles",
                    style = LivingType.small,
                    color = look.warn,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                project.hurdles.forEach { hurdle ->
                    Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(safe(hurdle.title), style = LivingType.body, color = look.text)
                        if (!stealth && !hurdle.ifThen.isNullOrBlank()) {
                            Text(hurdle.ifThen, style = LivingType.small, color = look.muted)
                        }
                    }
                }
            }
        }

        if (project.waiting.isNotEmpty()) {
            LivingCard {
                Text(
                    "Waiting for",
                    style = LivingType.small,
                    color = look.accent,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
                project.waiting.forEach { w ->
                    val who = if (stealth) "Someone" else w.on
                    val sinceDate = w.sinceMs?.let(::formatSinceDate)
                    val detail = listOfNotNull("Waiting on $who", sinceDate?.let { "since $it" }).joinToString(" · ")
                    val age = w.sinceMs?.let(::formatWaitingAge)
                    LivingRow(
                        title = w.title,
                        detail = detail,
                        trailing = age,
                        onClick = { activeItemRow = ListRow(w.id, w.title, detail, age) },
                    )
                }
            }
        }
    }

    activeItemRow?.let { row ->
        ItemSheet(
            row = row,
            host = host,
            onDone = { locallyDoneIds = locallyDoneIds + row.id },
            onUpdated = { refreshTick++ },
            onClose = { activeItemRow = null },
        )
    }
}

private fun formatProjectDate(ms: Long): String =
    SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(ms))

private fun formatSinceDate(ms: Long): String =
    SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(ms))

private fun formatWaitingAge(sinceMs: Long): String {
    val days = ((System.currentTimeMillis() - sinceMs).coerceAtLeast(0L) / 86_400_000L).toInt()
    return when (days) {
        0 -> "Today"
        1 -> "1 day"
        else -> "$days days"
    }
}
