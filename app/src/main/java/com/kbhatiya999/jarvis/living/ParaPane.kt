package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background

import androidx.compose.ui.draw.clip

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 87/2.3 PARA (information vault): four pillars of flat folders. A folder holds notes and links and nothing deeper. Moves are queued for
 * Gemini and show as pending; a project going to Archive first asks what to keep (Finish).
 */
@Composable
fun ParaPane(host: LivingHost, modifier: Modifier = Modifier, openFolder: String? = null) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val names = Pillar.entries.map { it.label }
    val pages = rememberSwipePages(names)
    var tick by remember { mutableIntStateOf(0) }
    var opened by remember(openFolder) { mutableStateOf(openFolder?.let { id -> Pillar.entries.firstNotNullOfOrNull { p -> LivingV2.reads.folders(p).firstOrNull { it.id == id } } }) }
    var moving by remember { mutableStateOf<FolderRow?>(null) }
    var extracting by remember { mutableStateOf<FolderRow?>(null) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    // 92/2.4 every opened folder goes to the front of the recent list the arc's ring 3 shows
    androidx.compose.runtime.LaunchedEffect(opened?.id) { opened?.id?.let { RecentFolders.add(context, it) } }
    // 92/2.4 a folder asked for from ring 3 ("Folder:id"): its pillar's page, then the folder itself
    val ask = LocalPageAsk.current
    androidx.compose.runtime.LaunchedEffect(ask?.id) {
        val a = ask ?: return@LaunchedEffect
        if (!a.name.startsWith("Folder:")) return@LaunchedEffect
        val id = a.name.removePrefix("Folder:")
        val f = Pillar.entries.firstNotNullOfOrNull { p -> LivingV2.reads.folders(p).firstOrNull { it.id == id } }
        a.done()
        if (f != null) { pages.scrollToPage(Pillar.entries.indexOf(f.pillar)); opened = f }
    }

    androidx.compose.foundation.layout.Box(modifier) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 92/3.27 one vault-level search row above the four-pillar pager (not floating over Areas standards, not repeated per pillar)
            val searchShape = RoundedCornerShape(20.dp)
            Row(
                Modifier
                    .clip(searchShape)
                    .background(look.card)
                    .livingOutline(look.line, searchShape)
                    .clickable(role = Role.Button, onClickLabel = "Search") { host.open(LivingRoute.Search) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("🔍", style = LivingType.small)
                Text("Search all four, Archive included", style = LivingType.body, color = look.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SwipePages(names, pages, Modifier.weight(1f).fillMaxWidth()) { name ->
                val pillar = Pillar.entries.first { it.label == name }
                val folders = remember(stamp, tick, pillar) { LivingV2.reads.folders(pillar) }
                PageScroll {
                    LayerTag(when (pillar) { Pillar.PROJECTS -> Layer.PROJECTS; Pillar.AREAS -> Layer.AREAS; else -> Layer.REFERENCE })
                    // T130 Working on overview on the first page: active projects with next step, plus Parts of life, Maybe later, Kept and finished, and Goals.
                    if (pillar == Pillar.PROJECTS) {
                        val activeProjects = remember(stamp, tick) { host.reads.projectsList() }
                        val countWord = when (activeProjects.size) {
                            0 -> "Nothing active yet."
                            1 -> "One bigger thing."
                            else -> "${activeProjects.size} bigger things."
                        }
                        Text(
                            countWord,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                            fontSize = androidx.compose.ui.unit.TextUnit(28f, androidx.compose.ui.unit.TextUnitType.Sp),
                            color = look.text,
                            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                        )
                        activeProjects.take(8).forEach { p ->
                            Row(
                                Modifier.fillMaxWidth().clickable(role = Role.Button) { host.open(LivingRoute.Item(p.id)) }.hairline(look.line).padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.title, style = LivingType.body, color = look.text)
                                    val hint = p.detail?.takeIf { it.isNotBlank() } ?: "no next step yet"
                                    val isStalled = p.detail.isNullOrBlank()
                                    Text(hint, style = LivingType.small, color = if (isStalled) look.amber else look.muted)
                                }
                                Text("\u203a", color = look.muted, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                        if (activeProjects.size > 8) {
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Start) {
                                LivingCompactButton("All projects (${activeProjects.size})") { host.open(LivingRoute.Projects) }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("Also", style = LivingType.small, color = look.muted)
                        listOf(
                            Triple("Parts of life", "home, health, money, work") { scope.launch { pages.animateScrollToPage(Pillar.entries.indexOf(Pillar.AREAS)) }; Unit },
                            Triple("Maybe later", "someday ideas") { host.open(LivingRoute.Someday) },
                            Triple("Kept and finished", "saved notes and archive") { scope.launch { pages.animateScrollToPage(Pillar.entries.indexOf(Pillar.ARCHIVE)) }; Unit },
                            Triple("Goals and bigger picture", "horizons") { host.open(LivingRoute.Horizons) },
                        ).forEach { (title, sub, go) ->
                            Row(
                                Modifier.fillMaxWidth().clickable(role = Role.Button) { go() }.hairline(look.line).padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(title, style = LivingType.body, color = look.text)
                                    Text(sub, style = LivingType.small, color = look.muted)
                                }
                                Text("\u203a", color = look.muted, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("Folders with notes or links", style = LivingType.small, color = look.muted)
                    }
                    if (folders.isEmpty()) LivingCard { Text("Nothing here yet.", style = LivingType.body, color = look.muted) }
                    folders.forEach { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { opened = f }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(f.title, style = LivingType.body, color = look.text)
                                // 92/3.24 + 92/3.31 Archive folders use only paused / done / dropped / archived
                                val archiveBadge = if (pillar == Pillar.ARCHIVE) when (f.status) {
                                    "waiting", "paused" -> "paused"
                                    "done" -> "done"
                                    "dropped", "declined", "lapsed" -> "dropped"
                                    else -> "archived"
                                } else null
                                val sub = listOfNotNull(f.standard?.let { "Standard: $it" }, "${f.notes} notes".takeIf { f.notes > 0 }, "${f.links} links".takeIf { f.links > 0 }, archiveBadge).joinToString(" · ")
                                if (sub.isNotEmpty()) Text(sub, style = LivingType.small, color = look.muted)
                                f.pending?.let { Text(it, style = LivingType.small, color = look.amber) }
                            }
                            LivingCompactButton("Move") { moving = f }
                        }
                    }
                    // 92/3.27 shrink bottom spacer now that the floating pill is gone, keeping orb clearance below PageScroll's PILL_ROOM
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
    opened?.let { f -> FolderSheet(f, host, onMove = { moving = f; opened = null }, onExtract = { extracting = f; opened = null }, onClose = { opened = null; tick++ }) }
    moving?.let { f ->
        MoveSheet(f, onPick = { to ->
            moving = null
            if (to == Pillar.ARCHIVE && f.pillar == Pillar.PROJECTS) extracting = f
            else { host.note(LivingV2.actions.moveTo(f.id, to)); tick++ }
        }, onClose = { moving = null })
    }
    extracting?.let { f -> ExtractSheet(f, host, onClose = { extracting = null; tick++ }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ParaSheet(onClose: () -> Unit, content: @Composable () -> Unit) {
    val look = LocalLook.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = look.sheet, contentColor = look.text) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

@Composable
private fun FolderSheet(f: FolderRow, host: LivingHost, onMove: () -> Unit, onExtract: () -> Unit, onClose: () -> Unit) {
    val look = LocalLook.current
    val items = remember(f.id) { LivingV2.reads.folderItems(f.id) }
    var adding by remember { mutableStateOf<Boolean?>(null) } // true: a link, false: a note
    var text by remember { mutableStateOf("") }
    ParaSheet(onClose) {
        LayerTag(when (f.pillar) { Pillar.PROJECTS -> Layer.PROJECT; Pillar.AREAS -> Layer.AREA; else -> Layer.REFERENCE })
        Text(f.title, style = LivingType.title, color = look.text)
        f.standard?.let { Text("Standard: $it", style = LivingType.body, color = look.muted) }
        if (items.isEmpty()) Text("No notes or links yet.", style = LivingType.small, color = look.muted)
        items.forEach { LivingRow(it.title, if (it.url != null) "link" else it.body?.take(80)) }
        adding?.let { link ->
            LivingField(text, { text = it }, if (link) "https://…" else "Note")
            LivingButtons {
                LivingButton("Save", primary = true, tone = LivingTone.GO) {
                    val t = text.trim()
                    if (t.isNotEmpty()) host.note(LivingV2.actions.addToFolder(f.id, if (link) t.take(60) else t.lineSequence().first().take(80), if (link) null else t, if (link) t else null))
                    adding = null; text = ""
                }
                LivingButton("Cancel") { adding = null }
            }
        }
        // two levels only: notes and links, never a folder inside a folder
        LivingButtons {
            LivingButton("Add note") { adding = false }
            LivingButton("Add link") { adding = true }
            LivingButton("Move", tone = LivingTone.MOVE, onClick = onMove)
            if (f.pillar == Pillar.PROJECTS) LivingButton("Finish", tone = LivingTone.MOVE, onClick = onExtract)
        }
    }
}

// 92/3.29 internal so LivingSearchPane can open the same PARA move sheet on archived folder hits
@Composable
internal fun MoveSheet(f: FolderRow, onPick: (Pillar) -> Unit, onClose: () -> Unit) {
    val look = LocalLook.current
    ParaSheet(onClose) {
        LayerTag(Layer.REFERENCE)
        Text("Move ${f.title} to", style = LivingType.title, color = look.text)
        LivingButtons {
            Pillar.entries.forEach { p ->
                if (p == f.pillar) LivingCompactButton("${p.plain} · here") {} // the current pillar cannot be picked
                else LivingButton(p.plain, tone = LivingTone.MOVE) { onPick(p) }
            }
        }
        if (f.pillar == Pillar.PROJECTS) Text("A project being finished first asks what to keep (Finish).", style = LivingType.small, color = look.muted)
        Text("Gemini makes the move at the next hand-over; it shows here as pending now.", style = LivingType.small, color = look.muted)
    }
}

@Composable
private fun ExtractSheet(f: FolderRow, host: LivingHost, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val look = LocalLook.current
    val items = remember(f.id) { LivingV2.reads.folderItems(f.id) }
    val targets = remember { LivingV2.reads.folders(Pillar.AREAS) + LivingV2.reads.folders(Pillar.RESOURCES) }
    var keep by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    ParaSheet(onClose) {
        LayerTag(Layer.PROJECT)
        Text("Finish", style = LivingType.title, color = look.text)
        Text("Finished. Keep anything from it? ${f.title} moves to Finished and old; nothing is deleted.", style = LivingType.small, color = look.muted)
        items.forEach { item ->
            Text(item.title, style = LivingType.body, color = look.text)
            LivingChips(listOf<Pair<String?, String>>(null to "Leave in folder") + targets.map { it.id to "${it.pillar.label}: ${it.title}" }, { it == keep[item.id] }) { to ->
                keep = if (to == null) keep - item.id else keep + (item.id to to)
            }
        }
        LivingButtons {
            LivingButton("Archive the folder", primary = true, tone = LivingTone.MOVE) {
                val out = LivingV2.actions.completeAndExtract(f.id, keep)
                host.note(out)
                if (out != Outcome.NOT_SAVED) {
                    val clipped = com.kbhatiya999.jarvis.FanExtras.maybeLaunchSurpriseClip(
                        context = context,
                        moment = com.kbhatiya999.jarvis.domain.SurpriseClipRule.Moment.BIG_FINISH,
                        hasUrgentOrLate = false,
                    )
                    if (!clipped && com.kbhatiya999.jarvis.FanExtras.whyPlain(context, com.kbhatiya999.jarvis.domain.FullScreenRule.Kind.FINISHED, false) == null) {
                        context.startActivity(com.kbhatiya999.jarvis.FullScreenPersonaAlertActivity.finished(context, f.title))
                    }
                }
                onClose()
            }
            LivingButton("Cancel", onClick = onClose)
        }
        Text("Queued for Gemini; shown here as pending.", style = LivingType.small, color = look.muted)
    }
}
