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
import androidx.compose.material3.Text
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
 * 86/1.5 Area detail page: shows the Area's health dot and reason, its projects, and its next actions.
 */
@Composable
fun AreaPane(id: String, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    var refreshTick by remember(id) { mutableIntStateOf(0) }
    val stamp = LocalDataStamp.current
    var activeRow by remember(id) { mutableStateOf<ListRow?>(null) }

    val detail = remember(id, refreshTick, stamp) { host.reads.areaDetail(id) }

    if (detail == null) {
        LivingPage("Part of life", host, modifier) {
            LivingCard {
                Text("This part of your life is not on this phone right now.", style = LivingType.body, color = look.muted)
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
        LivingHeader(area.title, area.reason) {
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
            if (!area.standard.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(area.standard, style = LivingType.small, color = look.muted)
            }
        }

        LivingCard {
            Text("Working on (${detail.projects.size})", style = LivingType.small, color = look.accent)
            if (detail.projects.isEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("Nothing you are working on here.", style = LivingType.body, color = look.muted)
            } else {
                detail.projects.forEach { proj ->
                    LivingRow(
                        title = proj.title,
                        detail = proj.detail,
                        trailing = proj.trailing,
                        onClick = { host.open(LivingRoute.Project(proj.id)) },
                    )
                }
            }
        }

        LivingCard {
            Text("Next (${detail.nextActions.size})", style = LivingType.small, color = look.accent)
            if (detail.nextActions.isEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("Nothing to do here right now.", style = LivingType.body, color = look.muted)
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
                            onClickLabel = "Mark ${row.title} done",
                            onClick = {
                                host.done(TaskRow(id = row.id, title = row.title, detail = row.detail))
                                refreshTick++
                            },
                        )
                        Column(Modifier.weight(1f)) {
                            Text(row.title, style = LivingType.body, color = look.text)
                            val sub = listOfNotNull(row.detail, row.trailing).joinToString(" · ")
                            if (sub.isNotBlank()) Text(sub, style = LivingType.small, color = look.muted)
                        }
                    }
                }
            }
        }

        LivingCard {
            Text("Waiting for (${detail.waiting.size})", style = LivingType.small, color = look.accent)
            if (detail.waiting.isEmpty()) Text("Waiting on nothing here.", style = LivingType.body, color = look.muted)
            detail.waiting.forEach { w -> LivingRow(title = w.title, detail = w.detail, trailing = null, onClick = { host.open(LivingRoute.Item(w.id)) }) }
        }

        // T98 what is kept: the notes and links filed under this same part of life; nothing is created here
        val kept = remember(id, stamp) {
            LivingV2.reads.folders(Pillar.AREAS).firstOrNull { it.id == id || it.title.equals(area.title, ignoreCase = true) }
                ?.let { LivingV2.reads.folderItems(it.id) }.orEmpty()
        }
        LivingCard {
            Text("Kept (${kept.size})", style = LivingType.small, color = look.accent)
            if (kept.isEmpty()) Text("Nothing kept here yet.", style = LivingType.body, color = look.muted)
            kept.forEach { item -> Text(item.title, style = LivingType.body, color = look.text, modifier = Modifier.padding(vertical = 4.dp)) }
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

private fun reasonColor(tone: AreaHealth.AreaTone, look: LivingLook) = when (tone) {
    AreaHealth.AreaTone.RED -> look.red
    AreaHealth.AreaTone.AMBER -> look.amber
    AreaHealth.AreaTone.GREEN -> look.muted
}
