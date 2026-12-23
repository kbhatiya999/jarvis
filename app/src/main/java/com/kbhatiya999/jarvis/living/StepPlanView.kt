package com.kbhatiya999.jarvis.living

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.domain.StepPlan

/** Local persistence for the active step plan (T110). Survives leaving the screen or app. */
internal object StepPlanStore {
    private const val PREFS = "screens"
    private const val KEY = "step_plan"
    private var lastStopped: StepPlan.Plan? = null

    fun load(context: Context): StepPlan.Plan? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        return StepPlan.decode(raw)
    }

    fun save(context: Context, plan: StepPlan.Plan) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, StepPlan.encode(plan)).apply()
    }

    fun stop(context: Context, plan: StepPlan.Plan) {
        lastStopped = plan
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    fun undoStop(context: Context): StepPlan.Plan? {
        val prev = lastStopped ?: return null
        lastStopped = null
        save(context, prev)
        return prev
    }

    fun hasUndo(): Boolean = lastStopped != null
}

/**
 * T110 One step at a time, with dot progress, Back, Not now / Stop this plan (asks first + Undo),
 * and an expandable list of all steps. Not gated by Fan extras (ADR-036).
 */
@Composable
internal fun StepPlanView(initial: StepPlan.Plan, onPause: () -> Unit, onFinished: (String) -> Unit, onStopped: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    var plan by remember(initial.id) { mutableStateOf(initial) }
    var showAll by remember(initial.id) { mutableStateOf(false) }
    var confirmStop by remember(initial.id) { mutableStateOf(false) }
    val step = plan.current

    fun update(next: StepPlan.Plan) {
        plan = next
        StepPlanStore.save(context, next)
    }

    LivingCard {
        Text(plan.title, style = LivingType.small, color = look.muted)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.semantics { contentDescription = StepPlan.stepLabel(plan) },
        ) {
            plan.steps.forEachIndexed { i, s ->
                val color = when {
                    i == plan.safeIndex -> look.accent
                    s.done -> look.text
                    else -> look.line
                }
                Box(Modifier.size(if (i == plan.safeIndex) 12.dp else 8.dp).clip(CircleShape).background(color))
            }
        }
        Text(StepPlan.stepLabel(plan), style = LivingType.small, color = look.muted)
        if (step != null) {
            Text(step.title, style = LivingType.title, color = look.text)
            val doneBefore = plan.steps.take(plan.safeIndex).count { it.done }
            val helper = buildString {
                if (plan.resumed && doneBefore > 0) {
                    append(if (doneBefore == 1) "Step 1 is done. " else "Steps 1 to $doneBefore are done. ")
                }
                step.note?.let { append(it) }
            }.trim()
            if (helper.isNotEmpty()) Text(helper, style = LivingType.body, color = look.muted)
        }
        if (confirmStop) {
            Text("Stop this plan? You can undo right after.", style = LivingType.body, color = look.amber)
            LivingButtons {
                LivingButton("Keep going") { confirmStop = false }
                LivingButton("Stop plan") {
                    StepPlanStore.stop(context, plan)
                    confirmStop = false
                    onStopped()
                }
            }
        } else {
            LivingButtons {
                if (!plan.isFirst) LivingButton("Back") { update(plan.back()) }
                LivingButton("Not now") {
                    StepPlanStore.save(context, plan.markResumed())
                    onPause()
                }
                LivingButton("Stop this plan") { confirmStop = true }
                LivingButton(if (plan.isLast) "Done, finish" else "Done, next", primary = true) {
                    val next = plan.doneAndNext()
                    if (plan.isLast) {
                        StepPlanStore.stop(context, next)
                        onFinished(plan.title)
                    } else {
                        update(next)
                    }
                }
            }
        }
    }

    LivingButtons {
        LivingButton(if (showAll) "Hide all steps" else "Show all ${plan.count} steps") { showAll = !showAll }
    }

    if (showAll) {
        LivingCard {
            plan.steps.forEachIndexed { i, s ->
                val prefix = when {
                    s.done -> "✓ "
                    i == plan.safeIndex -> "● "
                    else -> "${i + 1}. "
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { update(plan.goTo(i)); showAll = false }
                        .padding(vertical = 6.dp),
                ) {
                    Text("$prefix${s.title}", style = LivingType.body, color = if (i == plan.safeIndex) look.accent else look.text)
                    s.note?.let { Text(it, style = LivingType.small, color = look.muted) }
                }
            }
        }
    }
}
