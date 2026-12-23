package com.kbhatiya999.jarvis.living

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.domain.HardRules
import kotlinx.coroutines.launch

/** 92/2.1 + 92/2.4 The PARA folders opened most recently, newest first (phone only, at most 12). */
object RecentFolders {
    private const val KEY = "recent_folders"
    private fun prefs(c: Context) = c.getSharedPreferences("orb", Context.MODE_PRIVATE)
    fun ids(c: Context): List<String> = prefs(c).getString(KEY, "").orEmpty().split('|').filter { it.isNotEmpty() }
    fun add(c: Context, id: String) = prefs(c).edit().putString(KEY, (listOf(id) + ids(c).filter { it != id }).take(12).joinToString("|")).apply()
}

/**
 * 92/2.5 A row that answers the thumb sideways: dragged right past 96 dp it calls [onRight] (done), left past 96 dp [onLeft] (the GTD
 * choices). It follows the thumb and springs back. Vertical scrolling is untouched.
 */
fun Modifier.thumbSwipe(onRight: () -> Unit, onLeft: () -> Unit): Modifier = composed {
    val x = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val right by rememberUpdatedState(onRight)
    val left by rememberUpdatedState(onLeft)
    this.graphicsLayer { translationX = x.value }.pointerInput(Unit) {
        val far = 96.dp.toPx()
        var passed = false
        detectHorizontalDragGestures(
            onDragStart = { passed = false },
            onDragEnd = {
                val v = x.value
                scope.launch { x.animateTo(0f) }
                if (v > far) right() else if (v < -far) left()
            },
            onDragCancel = { scope.launch { x.animateTo(0f) } },
        ) { change, amount ->
            change.consume()
            scope.launch { x.snapTo(x.value + amount) }
            val now = kotlin.math.abs(x.value + amount) > far
            if (now != passed) { passed = now; if (now) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
        }
    }
}

/**
 * 92/2.5 A next action you will not do now goes somewhere real, never a snooze: a Tickler date (it leaves every list until then), Someday,
 * Waiting for, or a Calendar date. Leaving it on its context list is the default, so "Keep it" closes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GtdChoicesSheet(id: String, title: String, host: LivingHost, onDone: () -> Unit) {
    val look = LocalLook.current
    var picking by remember { mutableStateOf<String?>(null) } // "tickler", "calendar", or "waiting"
    var waitWho by remember { mutableStateOf("") }
    var waitFollowUpMs by remember { mutableStateOf<Long?>(null) }
    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = look.sheet, contentColor = look.text) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = LivingType.title, color = look.text)
            when (picking) {
                "tickler" -> {
                    Text("Bring it back on", style = LivingType.small, color = look.muted)
                    DateWordsField(System.currentTimeMillis(), 8 * 60) { ms ->
                        val iso = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
                        host.note(LivingV2.actions.setTickler(id, iso)); onDone()
                    }
                }
                "calendar" -> {
                    Text("It must happen on", style = LivingType.small, color = look.muted)
                    DateWordsField(System.currentTimeMillis(), 9 * 60) { ms -> host.note(host.actions.pickDate(id, ms)); onDone() }
                }
                "waiting" -> {
                    Text("Waiting for whom?", style = LivingType.small, color = look.muted)
                    LivingField(waitWho, { waitWho = it }, "Name (optional)")
                    Text("Follow up on (optional)", style = LivingType.small, color = look.muted)
                    waitFollowUpMs?.let { ms ->
                        val label = java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))
                        LivingButtons {
                            Text("Follow up: $label", style = LivingType.small, color = look.text)
                            LivingButton("Clear date") { waitFollowUpMs = null }
                        }
                    } ?: DateWordsField(System.currentTimeMillis(), 9 * 60) { ms -> waitFollowUpMs = ms }
                    LivingButtons {
                        LivingButton("Save waiting", primary = true, tone = LivingTone.GO) {
                            host.note(host.actions.waiting(id, waitWho.trim().ifBlank { null }, waitFollowUpMs))
                            onDone()
                        }
                        LivingButton("Back") { picking = null }
                    }
                }
                else -> {
                    Text("Not now? Give it a real place.", style = LivingType.small, color = look.muted)
                    LivingButtons {
                        LivingButton("Bring back on a date") { picking = "tickler" }
                        LivingButton("Maybe later") { host.note(host.actions.move(id, "future")); onDone() }
                        LivingButton("Waiting for") { picking = "waiting" }
                        LivingButton("Calendar (a date)") { picking = "calendar" }
                    }
                    LivingButtons { LivingButton("Keep it on its list", onClick = onDone) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * 92/2.3 Reflect → Projects: every active GTD project in one flat list you can scan (not PARA folders), the focused ones starred, the
 * stalled ones marked with a way to give them a next action, folderless ones with Add note (which makes their PARA folder). The filters
 * sit at the bottom by the thumb, above the orb.
 */
@Composable
fun ProjectsPane(host: LivingHost, modifier: Modifier = Modifier, embedded: Boolean = false) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val all = remember(stamp, tick) { LivingV2.reads.projectIndex() }
    var show by remember { mutableStateOf("all") }
    var addNote by remember { mutableStateOf<ProjectIndexRow?>(null) }
    var addAction by remember { mutableStateOf<ProjectIndexRow?>(null) }
    var draft by remember { mutableStateOf("") }
    val rows = when (show) { "focus" -> all.filter { it.focus }; "stalled" -> all.filter { it.stalled }; else -> all }
    Column(modifier) {
        // 92/3.1 inside the review the step names the page, so the title goes
        if (!embedded) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Projects", style = LivingType.title, color = look.text, modifier = Modifier.weight(1f))
            Text("${all.size} active", style = LivingType.small, color = look.muted)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 6.dp)) {
            if (rows.isEmpty()) Text("Nothing here.", style = LivingType.body, color = look.muted, modifier = Modifier.padding(vertical = 12.dp))
            rows.forEach { p ->
                Row(
                    Modifier.fillMaxWidth().hairline(look.line).clickable(role = Role.Button) { host.open(LivingRoute.Project(p.id)) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(if (p.focus) "★" else "☆", color = if (p.focus) look.amber else look.muted,
                        modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Focus") { host.note(LivingV2.actions.setFocus(p.id, !p.focus)); tick++ }.padding(4.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, style = LivingType.body, color = look.text)
                        val line = when {
                            p.stalled -> "No next step · ${HardRules.STALLED_REASON}"
                            else -> listOfNotNull(p.next?.let { "next: $it" }, p.area, if (!p.hasFolder) "no folder" else null).joinToString(" · ")
                        }
                        line?.let { Text(it, style = LivingType.small, color = if (p.stalled) look.amber else look.muted) }
                    }
                    if (p.stalled) LivingCompactButton("+ Next action", highlighted = true) { draft = ""; addAction = p }
                    else if (!p.hasFolder) LivingCompactButton("Add note") { draft = ""; addNote = p }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LivingFilterChip("All", selected = show == "all") { show = "all" }
            LivingFilterChip("★ Focus ${all.count { it.focus }}", selected = show == "focus") { show = "focus" }
            LivingFilterChip("No next step ${all.count { it.stalled }}", selected = show == "stalled") { show = "stalled" }
        }
        if (!embedded) Spacer(Modifier.height(PILL_ROOM))
    }
    addNote?.let { p ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { addNote = null },
            title = { Text(p.title) },
            text = { Column { Text("No folder yet. A first note or link creates it in PARA."); LivingField(draft, { draft = it }, "Note, or a link https://…") } },
            confirmButton = { LivingButton("Add", primary = true, tone = LivingTone.GO) {
                val t = draft.trim(); val link = t.startsWith("http")
                if (t.isNotEmpty()) host.note(LivingV2.actions.addToFolder(p.id, t.lineSequence().first().take(80), if (link) null else t, if (link) t else null))
                addNote = null; tick++
            } },
            dismissButton = { LivingButton("Cancel") { addNote = null } },
        )
    }
    addAction?.let { p ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { addAction = null },
            title = { Text(p.title) },
            text = { Column { Text("The very next physical step for this project."); LivingField(draft, { draft = it }, "Call the insurer for a quote") } },
            confirmButton = { LivingButton("Add", primary = true, tone = LivingTone.GO) {
                val text = draft.trim()
                addAction = null
                if (text.isNotEmpty()) scope.launch {
                    val outcome = LivingV2.actions.addProjectNextAction(p.id, p.title, text)
                    host.note(outcome)
                    if (outcome == Outcome.NOT_SAVED) { draft = text; addAction = p } // 144/6.2 the words stay on screen
                    tick++
                }
            } },
            dismissButton = { LivingButton("Cancel") { addAction = null } },
        )
    }
}

/** 92/2.3 Reflect → Someday / Maybe on its own page: tap one to open it; the review decides what becomes active. */
@Composable
fun SomedayPane(host: LivingHost, modifier: Modifier = Modifier, embedded: Boolean = false) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    var tick by remember { mutableIntStateOf(0) }
    val items = remember(stamp, tick) { host.reads.somedayItems() }
    Column(modifier.verticalScroll(rememberScrollState())) {
        if (!embedded) Text("Maybe later", style = LivingType.title, color = look.text)
        Text("${items.size} incubating", style = LivingType.small, color = look.muted, modifier = Modifier.padding(bottom = 6.dp))
        if (items.isEmpty()) Text("Nothing incubating.", style = LivingType.body, color = look.muted)
        items.forEach { s ->
            Row(
                Modifier.fillMaxWidth().hairline(look.line).padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f).clickable(role = Role.Button) { host.open(LivingRoute.Item(s.id)) }) {
                    Text(s.title, style = LivingType.body, color = look.text)
                    s.detail?.let { Text(it, style = LivingType.small, color = look.muted) }
                }
                LivingCompactButton("Drop") {
                    host.note(host.actions.drop(s.id))
                    tick++
                }
            }
        }
        if (!embedded) Spacer(Modifier.height(PILL_ROOM))
    }
}
