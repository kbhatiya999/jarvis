package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel

/**
 * 87/2.4 Horizons (GTD altitude and review): the review card, H5 to H3 folded, H2 areas review, H1 projects with Focus and live Stalled,
 * then Someday. Tapping a project opens it; one with no folder can get a first note or link.
 */
@Composable
fun HorizonsPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val stamp = LocalDataStamp.current
    var tick by remember { mutableIntStateOf(0) }
    val notes = remember(stamp, tick) { LivingV2.reads.horizonNotes() }
    val areas = remember(stamp, tick) { LivingV2.reads.areaReviews() }
    val projects = remember(stamp, tick) { LivingV2.reads.projectIndex() }
    val someday = remember(stamp) { host.reads.somedayItems() }
    var open by remember { mutableStateOf(setOf<Int>()) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var draft by remember { mutableStateOf("") }
    var addTo by remember { mutableStateOf<ProjectIndexRow?>(null) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LivingCard(onClick = { host.open(LivingRoute.Review) }) {
            LayerTag(Layer.WEEKLY_REVIEW)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Weekly review", style = LivingType.body, color = look.text, modifier = Modifier.weight(1f))
                LivingButton("Start", primary = true, tone = LivingTone.GO) { host.open(LivingRoute.Review) }
            }
        }
        LayerTag(Layer.HORIZONS)
        notes.forEach { n ->
            val name = when (n.level) { 5 -> "H5 · Purpose"; 4 -> "H4 · Vision, 3 to 5 years"; else -> "H3 · Goals, 1 to 2 years" }
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = if (n.level in open) open - n.level else open + n.level }.padding(vertical = 6.dp)) {
                Row { Text(name, style = LivingType.body, color = look.text, modifier = Modifier.weight(1f)); Text(if (n.level in open) "–" else "+", color = look.muted) }
                if (n.level in open) {
                    if (editing == n.level) {
                        LivingField(draft, { draft = it }, "Write it in your words", lines = 3)
                        LivingButtons {
                            LivingButton("Save", primary = true, tone = LivingTone.GO) { host.note(LivingV2.actions.setHorizon(n.level, draft.trim())); editing = null; tick++ }
                            LivingButton("Cancel") { editing = null }
                        }
                    } else {
                        Text(if (n.text.isBlank()) "Not written yet." else if (stealth) "Task" else n.text, style = LivingType.body, color = look.muted)
                        LivingButtons { LivingButton("Edit") { draft = n.text; editing = n.level } }
                    }
                }
            }
        }
        LayerTag(Layer.AREAS_REVIEW)
        areas.forEach { a ->
            val when_ = a.reviewedMs?.let { "reviewed " + java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(it)) } ?: "never reviewed"
            LivingRow(a.title, listOfNotNull(a.standard?.takeIf { !stealth }, "${a.stalled} stalled · $when_").joinToString(" · ")) { host.open(LivingRoute.Area(a.id)) }
        }
        val focused = projects.count { it.focus }
        Text("H1 · PROJECTS · $focused OF 8 FOCUSED", style = LivingType.small, color = look.accent)
        projects.forEach { p ->
            Row(Modifier.fillMaxWidth().pointed(p.id).clickable(role = Role.Button) { if (p.hasFolder) host.open(LivingRoute.Project(p.id)) else addTo = p }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (p.focus) "★" else "☆", color = if (p.focus) look.accent else look.muted, modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Focus") { host.note(LivingV2.actions.setFocus(p.id, !p.focus)); tick++ }.padding(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(safe(p.title), style = LivingType.body, color = look.text)
                    if (!stealth) Text(if (p.stalled) "No next action, waiting, or date" else p.next?.let { "Next: $it" } ?: "", style = LivingType.small, color = look.muted)
                }
                if (p.stalled) LivingCompactButton("Stalled", highlighted = true) {}
            }
        }
        LayerTag(Layer.SOMEDAY)
        if (someday.isEmpty()) Text("Nothing incubating.", style = LivingType.small, color = look.muted)
        someday.forEach { LivingRow(it.title, it.detail) { host.open(LivingRoute.Item(it.id)) } }
        LivingButtons { LivingButton("Journal") { host.open(LivingRoute.Journal) } }
    }
    addTo?.let { p ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { addTo = null },
            title = { Text(safe(p.title)) },
            text = { Column { Text("This project has no folder yet. Adding a note or link creates it."); LivingField(draft, { draft = it }, "Note, or a link https://…") } },
            confirmButton = { LivingButton("Add", primary = true, tone = LivingTone.GO) {
                val t = draft.trim(); val link = t.startsWith("http")
                if (t.isNotEmpty()) host.note(LivingV2.actions.addToFolder(p.id, t.lineSequence().first().take(80), if (link) null else t, if (link) t else null))
                draft = ""; addTo = null; tick++
            } },
            dismissButton = { LivingButton("Open project") { addTo = null; host.open(LivingRoute.Project(p.id)) } },
        )
    }
}

/** 87/3.1 In-Tray. Frame only: the clarify flow comes in its own step. */
@Composable
fun InTrayPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LayerTag(Layer.IN_TRAY)
        host.reads.list(ListKind.INBOX).sections.flatMap { it.rows }.forEach { LivingRow(it.title, it.detail) }
        com.kbhatiya999.jarvis.QueueSheet(vm) {}
    }
}
