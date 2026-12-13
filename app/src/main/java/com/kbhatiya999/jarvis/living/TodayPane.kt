package com.kbhatiya999.jarvis.living

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** 84/2.1 (lane 1) Today: greeting, slipping collapsed, current focus, later today, routines, sync status, and bad-day recovery. */
@Composable
fun TodayPane(host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    var refreshTick by remember { mutableIntStateOf(0) }
    val today = key(refreshTick) { host.reads.today() }
    var slippingExpanded by rememberSaveable { mutableStateOf(false) }

    val refresh: () -> Unit = { refreshTick++ }
    val openProjectFor: (TaskRow) -> (() -> Unit)? = { row ->
        row.projectId?.let { pid -> { host.open(LivingRoute.Project(pid)) } }
    }

    val emptyDay = today.now == null && today.slipping.isEmpty() && today.later.isEmpty()
    val everythingSlipping = today.now == null && today.later.isEmpty() && today.slipping.isNotEmpty()

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LivingHeader(greetingForHour(), doneSubtitle(today.doneToday, today.plannedToday))
        LivingButtons { LivingButton("Plan day") { host.open(LivingRoute.DayPlan) } }

        if (today.status.offline || today.status.signedOut) {
            SyncBannerCard(today.status, host)
        }

        when {
            emptyDay -> EmptyDayCard(host)
            everythingSlipping -> EverythingSlippingSection(
                slipping = today.slipping,
                host = host,
                openProjectFor = openProjectFor,
                onChanged = refresh,
            )
            else -> {
                if (today.slipping.isNotEmpty()) {
                    SlippingGroupCard(
                        slipping = today.slipping,
                        expanded = slippingExpanded,
                        onToggle = { slippingExpanded = !slippingExpanded },
                        openProjectFor = openProjectFor,
                        onMoveAllTomorrow = {
                            val day = tomorrowMs()
                            today.slipping.forEach { host.note(host.actions.pickDate(it.id, day)) }
                            refresh()
                        },
                    )
                }
                today.now?.let { now ->
                    NowFocusCard(
                        now = now,
                        onOpenProject = openProjectFor(now),
                        onDone = { host.done(now); refresh() },
                        onSnooze = { host.note(host.actions.snooze(now.id, 30)); refresh() },
                        onTomorrow = { host.note(host.actions.pickDate(now.id, tomorrowMs())); refresh() },
                        onDrop = { host.note(host.actions.drop(now.id)); refresh() },
                    )
                }
                if (today.later.isNotEmpty()) {
                    LivingCard {
                        Text("Later today", style = LivingType.small, color = look.accent)
                        Spacer(Modifier.height(4.dp))
                        today.later.forEach { row ->
                            LivingRow(
                                title = row.title,
                                detail = row.detail,
                                trailing = row.dueMs?.let(::formatTime),
                                onClick = openProjectFor(row),
                            )
                        }
                    }
                }
            }
        }

        if (today.routines.isNotEmpty()) {
            RoutinesStripCard(today.routines)
        }

        SyncStatusFooter(today.status, host)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SyncBannerCard(status: SyncStatus, host: LivingHost) {
    val look = LocalLook.current
    LivingCard {
        val heading = when {
            status.offline && status.signedOut -> "Offline and signed out"
            status.offline -> "Offline"
            else -> "Sync paused"
        }
        val detail = when {
            status.offline -> buildString {
                append("Changes stay on this phone until you're back online.")
                if (status.queued > 0) append(" ${status.queued} waiting to sync.")
            }
            else -> "Sign in again to resume syncing."
        }
        Text(heading, style = LivingType.small, color = look.warn)
        Text(detail, style = LivingType.body, color = look.text, modifier = Modifier.padding(top = 4.dp))
        if (status.signedOut || status.queued > 0) {
            LivingButtons {
                if (status.signedOut) LivingButton("Settings") { host.openSettings() }
                if (status.queued > 0) LivingButton("Queue") { host.openQueue() }
            }
        }
    }
}

@Composable
private fun EmptyDayCard(host: LivingHost) {
    val look = LocalLook.current
    LivingCard(highlight = true) {
        Text("Clear", style = LivingType.small, color = look.accent)
        Text(
            "Nothing planned. Capture one thing or pick from Next actions",
            style = LivingType.body,
            color = look.text,
            modifier = Modifier.padding(top = 6.dp),
        )
        LivingButtons {
            LivingButton("Capture", primary = true) { host.capture() }
            LivingButton("Next actions") { host.open(LivingRoute.List(ListKind.NEXT_ACTIONS)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EverythingSlippingSection(
    slipping: List<TaskRow>,
    host: LivingHost,
    openProjectFor: (TaskRow) -> (() -> Unit)?,
    onChanged: () -> Unit,
) {
    val look = LocalLook.current
    val first = slipping.first()
    val rest = slipping.drop(1)

    LivingCard(highlight = true) {
        Text("Reset", style = LivingType.small, color = look.warn)
        Text(
            "Pick one, drop the rest to tomorrow",
            style = LivingType.title,
            color = look.text,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            "${slipping.size} overdue ${if (slipping.size == 1) "item" else "items"}",
            style = LivingType.small,
            color = look.muted,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(6.dp))
        LivingRow(
            title = first.title,
            detail = first.detail,
            trailing = slippingTrailing(first),
            onClick = openProjectFor(first),
        )
        FlowRow(
            Modifier.padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LivingButton(if (rest.isEmpty()) "Focus on this" else "Keep this, rest tomorrow", primary = true) {
                host.note(host.actions.move(first.id, "today"))
                val day = tomorrowMs()
                rest.forEach { host.note(host.actions.pickDate(it.id, day)) }
                onChanged()
            }
            LivingButton("All to tomorrow") {
                val day = tomorrowMs()
                slipping.forEach { host.note(host.actions.pickDate(it.id, day)) }
                onChanged()
            }
        }
    }

    if (rest.isNotEmpty()) {
        LivingCard {
            Text("Overdue", style = LivingType.small, color = look.muted)
            Spacer(Modifier.height(4.dp))
            rest.forEach { row ->
                LivingRow(
                    title = row.title,
                    detail = row.detail,
                    trailing = slippingTrailing(row),
                    onClick = openProjectFor(row),
                )
            }
        }
    }
}

@Composable
private fun SlippingGroupCard(
    slipping: List<TaskRow>,
    expanded: Boolean,
    onToggle: () -> Unit,
    openProjectFor: (TaskRow) -> (() -> Unit)?,
    onMoveAllTomorrow: () -> Unit,
) {
    val look = LocalLook.current
    LivingCard {
        Row(
            Modifier.fillMaxWidth()
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (expanded) "Collapse slipping items" else "Expand slipping items",
                    onClick = onToggle,
                )
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Slipping", style = LivingType.body, color = look.warn, modifier = Modifier.weight(1f))
            Text("${slipping.size} · ${if (expanded) "Hide" else "Show"}", style = LivingType.small, color = look.muted)
        }
        AnimatedVisibility(expanded) {
            Column {
                Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp).height(0.5.dp).background(look.line))
                slipping.forEach { row ->
                    LivingRow(
                        title = row.title,
                        detail = row.detail,
                        trailing = slippingTrailing(row),
                        onClick = openProjectFor(row),
                    )
                }
                LivingButtons {
                    LivingButton("Move all to tomorrow", onClick = onMoveAllTomorrow)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NowFocusCard(
    now: TaskRow,
    onOpenProject: (() -> Unit)?,
    onDone: () -> Unit,
    onSnooze: () -> Unit,
    onTomorrow: () -> Unit,
    onDrop: () -> Unit,
) {
    val look = LocalLook.current
    LivingCard(highlight = true, onClick = onOpenProject) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Now", style = LivingType.small, color = look.accent, modifier = Modifier.weight(1f))
            if (onOpenProject != null) Text("Open project", style = LivingType.small, color = look.muted)
        }
        Text(safe(now.title), style = LivingType.title, color = look.text, modifier = Modifier.padding(top = 6.dp))
        nowMeta(now)?.let { meta ->
            Text(meta, style = LivingType.small, color = look.muted, modifier = Modifier.padding(top = 4.dp))
        }
        FlowRow(
            Modifier.padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LivingButton("Done", primary = true, onClick = onDone)
            LivingButton("+30 min", onClick = onSnooze)
            LivingButton("Tomorrow", onClick = onTomorrow)
            LivingButton("Not now", onClick = onDrop)
        }
    }
}

@Composable
private fun RoutinesStripCard(routines: List<RoutineRow>) {
    val look = LocalLook.current
    LivingCard {
        Text("Routines", style = LivingType.small, color = look.muted)
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            routines.forEach { routine ->
                Column(
                    Modifier.clip(RoundedCornerShape(14.dp))
                        .background(look.card)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(safe(routine.title), style = LivingType.body, color = look.text)
                    formatWindow(routine.winStartMin, routine.winEndMin)?.let { win ->
                        Text(win, style = LivingType.small, color = look.muted)
                    }
                    when {
                        routine.streak > 0 -> Text("${routine.streak}d streak", style = LivingType.small, color = look.accent)
                        routine.forming -> Text("Forming", style = LivingType.small, color = look.muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncStatusFooter(status: SyncStatus, host: LivingHost) {
    val look = LocalLook.current
    val clickable = status.queued > 0
    Text(
        text = formatSyncLine(status),
        style = LivingType.small,
        color = if (status.offline || status.signedOut) look.warn else look.muted,
        modifier = Modifier.fillMaxWidth()
            .let { if (clickable) it.clickable(role = Role.Button, onClickLabel = "Show the queue") { host.openQueue() } else it }
            .padding(horizontal = 4.dp, vertical = 4.dp),
    )
}
