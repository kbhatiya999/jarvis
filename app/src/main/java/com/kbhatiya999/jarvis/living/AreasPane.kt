package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.memory.AreaHealth

/**
 * 86/1.5 Areas tab: each area with a phone-computed red/amber/green dot and one short reason line,
 * opening to its projects and next actions, with Resources and Archive below.
 */
@Composable
fun AreasPane(host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    var refreshTick by remember { mutableIntStateOf(0) }
    val stamp = LocalDataStamp.current
    var activeResource by remember { mutableStateOf<ResourceRow?>(null) }
    var activeItemRow by remember { mutableStateOf<ListRow?>(null) }
    var showAllArchive by remember { mutableStateOf(false) }

    val areas = remember(refreshTick, stamp) { host.reads.areaStatuses() }
    val resources = remember(refreshTick, stamp) { host.reads.resources() }
    val archive = remember(refreshTick, stamp) { host.reads.archiveItems() }

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Focus areas", style = LivingType.small, color = look.muted)
        LayerTag(Layer.AREAS)
        if (areas.isEmpty()) {
            LivingCard {
                Text(
                    "No focus areas in the phone copy yet.",
                    style = LivingType.body,
                    color = look.muted,
                )
            }
        } else {
            areas.forEach { area ->
                AreaStatusCard(
                    area = area,
                    stealth = stealth,
                    onClick = { host.open(LivingRoute.Area(area.id)) },
                )
            }
        }

        Spacer(Modifier.height(2.dp))
        LayerTag(Layer.REFERENCE)
        if (resources.isEmpty()) {
            LivingCard {
                Text("No resources yet.", style = LivingType.body, color = look.muted)
            }
        } else {
            LivingCard {
                resources.forEach { res ->
                    val noteCount = res.notes.size
                    val trailing = when (noteCount) {
                        0 -> null
                        1 -> "1 note"
                        else -> "$noteCount notes"
                    }
                    LivingRow(
                        title = res.title,
                        detail = if (stealth) null else res.topic?.takeIf { it.isNotBlank() && it != res.title },
                        trailing = trailing,
                        onClick = { activeResource = res },
                    )
                }
            }
        }

        Spacer(Modifier.height(2.dp))
        Text("Archive (${archive.size})", style = LivingType.small, color = look.muted)
        if (archive.isEmpty()) {
            LivingCard {
                Text("Nothing archived.", style = LivingType.body, color = look.muted)
            }
        } else {
            val visibleArchive = if (showAllArchive) archive else archive.take(5)
            LivingCard {
                visibleArchive.forEach { item ->
                    LivingRow(
                        title = item.title,
                        detail = if (stealth) null else item.detail,
                        trailing = item.trailing,
                        onClick = { activeItemRow = item },
                    )
                }
                if (archive.size > 5) {
                    LivingButtons {
                        LivingButton(
                            if (showAllArchive) "Show fewer" else "Show all ${archive.size}",
                            tone = LivingTone.NEUTRAL,
                        ) { showAllArchive = !showAllArchive }
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
    }

    activeResource?.let { res ->
        ResourceNotesSheet(
            resource = res,
            stealth = stealth,
            onOpenNote = { note ->
                activeResource = null
                activeItemRow = note
            },
            onClose = { activeResource = null },
        )
    }

    activeItemRow?.let { row ->
        ItemSheet(
            row = row,
            host = host,
            onUpdated = { refreshTick++ },
            onClose = { activeItemRow = null },
        )
    }
}

/**
 * 86/1.5 Area detail page: shows the Area's health dot and reason, its projects, and its next actions.
 */
@Composable
fun AreaPane(id: String, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    var refreshTick by remember(id) { mutableIntStateOf(0) }
    val stamp = LocalDataStamp.current
    var activeRow by remember(id) { mutableStateOf<ListRow?>(null) }

    val detail = remember(id, refreshTick, stamp) { host.reads.areaDetail(id) }

    if (detail == null) {
        LivingPage("Area", host, modifier) {
            LivingCard {
                Text("This area isn't on this phone right now.", style = LivingType.body, color = look.muted)
            }
        }
        return
    }

    val area = detail.area

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LayerTag(Layer.AREA)
        LivingHeader(safe(area.title), area.reason) {
            LivingButton("Back") { host.back() }
        }

        LivingCard {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LivingStatusDot(area.tone)
                Text(
                    area.reason,
                    style = LivingType.body,
                    color = reasonColor(area.tone, look),
                    modifier = Modifier.weight(1f),
                )
                if (area.quietOk) {
                    Text("Quiet ok", style = LivingType.small, color = look.muted)
                }
            }
            if (!stealth && !area.standard.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(area.standard, style = LivingType.small, color = look.muted)
            }
        }

        LivingCard {
            Text("Projects (${detail.projects.size})", style = LivingType.small, color = look.accent)
            if (detail.projects.isEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("No active projects in this area.", style = LivingType.body, color = look.muted)
            } else {
                detail.projects.forEach { proj ->
                    LivingRow(
                        title = proj.title,
                        detail = if (stealth) null else proj.detail,
                        trailing = proj.trailing,
                        onClick = { host.open(LivingRoute.Project(proj.id)) },
                    )
                }
            }
        }

        LivingCard {
            Text("Next actions (${detail.nextActions.size})", style = LivingType.small, color = look.accent)
            if (detail.nextActions.isEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("No active next actions in this area.", style = LivingType.body, color = look.muted)
            } else {
                detail.nextActions.forEach { row ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { activeRow = row }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LivingTickCircle(
                            onClickLabel = "Mark ${safe(row.title)} done",
                            onClick = {
                                host.done(TaskRow(id = row.id, title = row.title, detail = row.detail))
                                refreshTick++
                            },
                        )
                        Column(Modifier.weight(1f)) {
                            Text(safe(row.title), style = LivingType.body, color = look.text)
                            if (!stealth) {
                                val sub = listOfNotNull(row.detail, row.trailing).joinToString(" · ")
                                if (sub.isNotBlank()) Text(sub, style = LivingType.small, color = look.muted)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
    }

    activeRow?.let { row ->
        ItemSheet(
            row = row,
            host = host,
            onUpdated = { refreshTick++ },
            onClose = { activeRow = null },
        )
    }
}

@Composable
private fun AreaStatusCard(
    area: AreaRow,
    stealth: Boolean,
    onClick: () -> Unit,
) {
    val look = LocalLook.current
    LivingCard(onClick = onClick) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LivingStatusDot(area.tone)
            Column(Modifier.weight(1f)) {
                Text(
                    safe(area.title),
                    style = LivingType.body.copy(fontWeight = FontWeight.Medium),
                    color = look.text,
                )
                Text(
                    area.reason,
                    style = LivingType.small,
                    color = reasonColor(area.tone, look),
                )
            }
            if (!stealth && area.quietOk) {
                Text("Quiet ok", style = LivingType.small, color = look.muted)
            }
        }
    }
}

private fun reasonColor(tone: AreaHealth.AreaTone, look: LivingLook) = when (tone) {
    AreaHealth.AreaTone.RED -> look.red
    AreaHealth.AreaTone.AMBER -> look.amber
    AreaHealth.AreaTone.GREEN -> look.muted
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ResourceNotesSheet(
    resource: ResourceRow,
    stealth: Boolean,
    onOpenNote: (ListRow) -> Unit,
    onClose: () -> Unit,
) {
    val look = LocalLook.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = look.sheet,
        contentColor = look.text,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(safe(resource.title), style = LivingType.title, color = look.text)
            if (resource.notes.isEmpty()) {
                Text("No notes stored under this resource.", style = LivingType.body, color = look.muted)
            } else {
                resource.notes.forEach { note ->
                    LivingCard(onClick = { onOpenNote(note) }) {
                        Text(safe(note.title), style = LivingType.body.copy(fontWeight = FontWeight.Medium), color = look.text)
                        if (!stealth && !note.detail.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(note.detail, style = LivingType.small, color = look.muted)
                        }
                    }
                }
            }
            LivingButtons {
                LivingButton("Close", onClick = onClose)
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}
