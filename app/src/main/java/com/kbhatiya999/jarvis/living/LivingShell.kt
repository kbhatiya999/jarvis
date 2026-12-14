package com.kbhatiya999.jarvis.living

import com.kbhatiya999.jarvis.observe
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.QueueSheet
import com.kbhatiya999.jarvis.ActiveModeService
import com.kbhatiya999.jarvis.OneJarvis
import com.kbhatiya999.jarvis.StageEnvironment
import com.kbhatiya999.jarvis.core.presenter.UiShellContract
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.observeQueue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * 86/1.1 The living shell. Back to front: the persona's world, the persona, the line the persona says, and the work layer that fills the
 * screen and opens during a reveal. On top: title, Chat, Search, Stealth eye, Settings, plus Queue pill, Sources and Peek when applicable;
 * at the bottom: the dock (Calendar, Lists, Areas), Wake and Capture. Unfolded (600 dp and wider) shows Calendar on the left and Lists
 * (or Areas / open page) on the right. Tabletop keeps the world above the hinge and the work below it.
 */

@Composable
fun LivingShell(vm: JarvisViewModel) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val copy = memory.workingSet.observe()
    val catalogue = memory.catalogue.observe()
    val horizon = memory.horizon.observe()
    val changes = memory.changes.entries.observe()
    val dataStamp = remember(copy, catalogue, horizon, changes) { Any() }
    val personaId = settings.activePersonaPluginId
    val stealth = settings.stealthMode
    val look = LivingLook.of(personaId)
    // 86/1.10 the background stays alive in Battery Saver too (drawn at a capped rate); Stealth and "animations off" still freeze it
    val still = stealth || StageEnvironment.systemAnimationsOff(context)
    val reveal = rememberRevealState(if (still) RevealStyle.FADE else if (look.stage) RevealStyle.CURTAIN else RevealStyle.IRIS)
    val speed = RevealSpeed.of(settings.revealSpeed)
    var routeKey by rememberSaveable { mutableStateOf(LivingRoute.Calendar.key) }
    val route = LivingRoute.of(routeKey)
    var backKeys by rememberSaveable { mutableStateOf("") }
    var burst by remember { mutableIntStateOf(0) }
    var react by remember { mutableStateOf(Cue.IDLE) }
    var captureOpen by remember { mutableStateOf(false) }
    var queueOpen by remember { mutableStateOf(false) }
    var sourcesOpen by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    // 84/6.1 the real phone copy behind every living screen
    remember(vm) { install(vm.jarvis) }
    var settingsOpen by remember { mutableStateOf(false) }
    var peeking by remember { mutableStateOf(false) }
    var planMode by rememberSaveable { mutableStateOf(false) }
    var doneCount by remember { mutableIntStateOf(LivingData.reads.todayDoneCount()) }
    val scope = rememberCoroutineScope()
    val player = rememberWorldPlayer()
    val speak: (Cue) -> (String) -> Unit = { cue -> { _ -> CueAudio.play(context, personaId, cue, stealth) } }

    val host = remember(look, stealth, still, speed) {
        object : LivingHost {
            override val reads get() = LivingData.reads
            // a put-off step is met with the persona's "delayed" moment
            override val actions: LivingActions = object : LivingActions by LivingData.actions {
                override fun snooze(id: String, minutes: Int): Outcome = LivingData.actions.snooze(id, minutes).also {
                    scope.launch { reveal.play(RevealKind.SWITCH, speed, null, Cue.DELAYED, stealth, still) }
                }
            }
            override fun open(route: LivingRoute) {
                val from = LivingRoute.of(routeKey)
                backKeys = if (route.isPage) (backKeys.split('|').filter { it.isNotEmpty() } + from.key).takeLast(8).joinToString("|") else ""
                if (from.workspace == route.workspace) { routeKey = route.key; return }
                scope.launch {
                    reveal.play(RevealKind.SWITCH, speed, LivingLines.switchTo(look, route.workspace), LivingLines.cueFor(route.workspace), stealth, still, speak(LivingLines.cueFor(route.workspace))) { routeKey = route.key }
                }
            }
            override fun back() {
                val stack = backKeys.split('|').filter { it.isNotEmpty() }
                backKeys = stack.dropLast(1).joinToString("|")
                routeKey = stack.lastOrNull() ?: LivingRoute.of(LivingRoute.of(routeKey).workspace).key
            }
            override fun done(row: TaskRow) {
                val outcome = actions.done(row.id)
                doneCount += 1
                if (outcome != Outcome.APPLIED) note(outcome)
                scope.launch {
                    if (!stealth) burst += 1
                    val c = java.util.Calendar.getInstance()
                    val todayIso = "%04d-%02d-%02d".format(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH))
                    // nothing left for today: the finale, held longer
                    val last = reads.calendarDay(todayIso).let { it.hardDeadlines.isEmpty() && it.dueTasks.isEmpty() && it.missedHardDeadlines.isEmpty() }
                    val cue = if (last) Cue.SPECIAL_MOVE else Cue.CELEBRATION
                    reveal.play(RevealKind.DONE, if (last) RevealSpeed.LINGER else speed, LivingLines.done(look, doneCount), cue, stealth, still, speak(cue))
                }
            }
            override fun note(outcome: Outcome) { if (outcome != Outcome.APPLIED) note = outcome.words }
            override fun capture() { captureOpen = true }
            override fun peek() { if (!stealth) { peeking = true; react = Cue.IDLE } }
            override fun openQueue() { queueOpen = true }
            override fun openSettings() { settingsOpen = true }
            override fun react(cue: Cue) { react = cue }
            override fun beat(line: String) { if (!stealth) scope.launch { reveal.play(RevealKind.SWITCH, speed, line, Cue.DELAYED, stealth, still, speak(Cue.DELAYED)) } }
        }
    }

    // 84/9.1 + 86/1.1 a notification, a voice request or a settings page asks for a place by its route name
    LaunchedEffect(vm.screen, vm.inspectedItemId) {
        val asked = vm.screen ?: return@LaunchedEffect
        val target = when (asked) {
            "gemini" -> LivingRoute.Handover
            "day-plan" -> LivingRoute.DayPlan
            "review" -> LivingRoute.Review
            "journal" -> LivingRoute.Journal
            "item" -> vm.inspectedItemId?.let { LivingRoute.Item(it) } ?: LivingRoute.Calendar
            "areas", "para" -> vm.paraFocus?.takeIf { it != "archive" }?.let { LivingRoute.Item(it) } ?: LivingRoute.Para
            "lists", "explore", "engage" -> LivingRoute.Engage
            "horizons" -> LivingRoute.Horizons
            "intray", "inbox" -> LivingRoute.InTray
            "chat" -> LivingRoute.Coach
            "now", "today", "plan", "calendar", "mind" -> LivingRoute.Calendar
            else -> LivingRoute.Calendar
        }
        vm.paraFocus = null
        backKeys = ""
        routeKey = target.key
        vm.go(null)
    }

    CoachingTriggers()
    val choices = memory.choices.observe()
    // 86/3.1 go to where the pointed item stands, tint it for a while, then let go
    val pointed = memory.pointAt.observe()
    LaunchedEffect(pointed) {
        val id = pointed ?: return@LaunchedEffect
        val day = LivingData.reads.calendarDay(todayIso())
        val onCalendar = (day.hardDeadlines + day.dueTasks + day.missedHardDeadlines).any { it.id == id } || day.appointments.any { it.id == id }
        backKeys = ""
        routeKey = (if (onCalendar) LivingRoute.Calendar else LivingRoute.Engage).key
        delay(7000)
        memory.pointAt.value = null
    }
    // 86/3.3 the voice is told what is in front of them, as words
    LaunchedEffect(route, dataStamp, stealth) {
        val seen = when (route) {
            LivingRoute.Calendar -> LivingData.reads.calendarDay(todayIso()).let { d -> d.appointments.map { it.title } + (d.missedHardDeadlines + d.hardDeadlines + d.dueTasks).map { it.title } }
            LivingRoute.Engage -> LivingData.reads.list(ListKind.NEXT_ACTIONS).sections.flatMap { s -> s.rows.map { it.title } }
            LivingRoute.Para -> LivingData.reads.areaStatuses().map { it.title }
            else -> emptyList()
        }
        memory.screenNow = "open: ${route.key}" + if (stealth || seen.isEmpty()) "" else ". On screen: " + seen.take(10).joinToString("; ")
    }
    // 86/3.5 the first look at a day with something missed gets one persona moment
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("strip", android.content.Context.MODE_PRIVATE)
        val today = todayIso()
        if (prefs.getString("beat", "") != today && LivingData.reads.calendarDay(today).missedHardDeadlines.isNotEmpty()) {
            prefs.edit().putString("beat", today).apply()
            delay(3000) // after the greeting
            host.beat("Missed is not lost. One small step now.")
        }
    }
    // 86/3.5 the sky warms as the next leave time or hard deadline of today comes near
    var heat by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(dataStamp) {
        while (true) {
            val day = LivingData.reads.calendarDay(todayIso())
            val now = java.util.Calendar.getInstance().let { it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE) }
            val leave = day.appointments.map { (it.leaveMin ?: it.startMin) - now }
            val due = day.hardDeadlines.map { ((it.dueMs - System.currentTimeMillis()) / 60_000L).toInt() }
            val minutes = (leave + due).filter { it >= 0 }.minOrNull()
            heat = if (minutes == null) 0f else ((120 - minutes) / 120f).coerceIn(0f, 1f)
            delay(60_000)
        }
    }
    // 86/2.3 a change made here can be taken back while it has not left the phone yet
    var seenChanges by remember { mutableStateOf<Set<String>?>(null) }
    var undoIds by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(changes) {
        val ids = changes.map { it.id }.toSet()
        seenChanges?.let { before -> (ids - before).toList().takeIf { it.isNotEmpty() }?.let { undoIds = it } }
        seenChanges = ids
    }
    LaunchedEffect(undoIds) { if (undoIds.isNotEmpty()) { delay(8000); undoIds = emptyList() } }
    LaunchedEffect(note) { if (note != null) { delay(2600); note = null } }
    LaunchedEffect(personaId, stealth) {
        if (!stealth) reveal.progress.snapTo(1f)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        reveal.play(RevealKind.OPEN, speed, LivingLines.greeting(look, hour), Cue.GREETING, stealth, still, speak(Cue.GREETING))
    }
    BackHandler(enabled = peeking || route.isPage || captureOpen || queueOpen || sourcesOpen || settingsOpen) {
        when { peeking -> peeking = false; settingsOpen -> settingsOpen = false; sourcesOpen -> sourcesOpen = false; captureOpen -> captureOpen = false; queueOpen -> queueOpen = false; else -> host.back() }
    }

    CompositionLocalProvider(LocalLook provides look, LocalStealth provides stealth) {
        BoxWithConstraints(Modifier.fillMaxSize().background(look.sky)) {
            val wide = maxWidth >= 600.dp
            val posture = rememberPosture()
            val hingeTop = posture.hingeTopPx?.let { with(LocalDensity.current) { it.toDp() } }
            val mood = when {
                captureOpen -> WorldMood.LISTEN
                reveal.cue == Cue.LISTENING -> WorldMood.LISTEN
                else -> WorldMood.CALM
            }
            LivingWorld(look, mood, burst, moving = !still, heat = heat)
            if (!stealth) PersonaLayer(
                personaId, look, reveal.cue, moving = !still, player = player,
                // 87/4.1F room: the persona fills the whole screen behind the work
                modifier = if (hingeTop != null) Modifier.height(hingeTop) else Modifier,
            )
            reveal.line?.let { line ->
                Column(Modifier.safeDrawingPadding().padding(horizontal = 24.dp, vertical = 36.dp)) {
                    Text(line, style = LivingType.greeting, color = look.text, modifier = Modifier.semantics { contentDescription = line })
                    // 84/10.1 the line stands over the persona's picture: say whose words it is
                    Text("Jarvis coach line, not a quote", style = LivingType.small, color = look.muted)
                }
            }
            // the work layer
            Box(
                Modifier.fillMaxSize().let { if (hingeTop != null) it.padding(top = hingeTop) else it }
                    .revealMask(reveal.style) { reveal.progress.value }
                    .background(if (peeking) Color.Transparent else look.work),
            ) {
                if (!peeking) 
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 12.dp)) {
                    val barTitle = when {
                        route == LivingRoute.InTray -> "Clarify"
                        route == LivingRoute.Review -> "Weekly review"
                        else -> route.workspace.label
                    }
                    TopBar(
                        title = barTitle,
                        wideMode = if (wide && !route.fullScreen) planMode else null,
                        onMode = { planMode = it },
                        route = route,
                        vm = vm,
                        host = host,
                        stealth = stealth,
                        onToggleStealth = { memory.settings.stealthMode = !stealth },
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        CompositionLocalProvider(LocalDataStamp provides dataStamp, LocalPointed provides pointed) {
                            if (wide && !route.fullScreen) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                                // 87/1.3 Do: Calendar and Engage. Plan: PARA and Horizons. A page opens on the right.
                                val left = if (planMode) LivingRoute.Para else LivingRoute.Calendar
                                val right = when {
                                    route.isPage -> route
                                    planMode -> LivingRoute.Horizons
                                    else -> LivingRoute.Engage
                                }
                                Pane(left, vm, host, Modifier.weight(1f))
                                Pane(right, vm, host, Modifier.weight(1f))
                            } else Pane(route, vm, host, Modifier.fillMaxSize())
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    val reflecting = route.fullScreen || route.workspace == Workspace.HORIZONS || (wide && planMode)
                    CompositionLocalProvider(LocalDataStamp provides dataStamp) { JarvisStrip(vm, host, captureOnly = reflecting) }
                    if (!route.fullScreen) Dock(route.workspace, host)
                }
            }
            if (peeking && !stealth) Column(
                Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Jarvis coach line, not a quote", style = LivingType.small, color = look.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LivingButton("Back") { peeking = false }
                    LivingButton("Sources") { sourcesOpen = true }
                }
                JarvisStrip(vm, host)
            }
            if (reveal.playing) Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Skip") { reveal.skip() })
            CoachingWindowHost(vm, host)
            if (settingsOpen) Box(Modifier.align(Alignment.BottomCenter)) { LivingSettingsSheet(vm, { settingsOpen = false }) }
            if (sourcesOpen && !stealth) SourcesPane(personaId) { sourcesOpen = false }
            if (undoIds.isNotEmpty()) Box(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 190.dp)) {
                LivingButton("Undo", primary = true) {
                    undoIds.forEach { memory.undoChange(it) }
                    undoIds = emptyList()
                }
            }
            choices?.let { c ->
                Box(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(start = 18.dp, end = 18.dp, bottom = 190.dp)) {
                    Column(Modifier.clip(RoundedCornerShape(24.dp)).background(look.sheet).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(c.question, style = LivingType.body, color = look.text)
                        if (c.why.isNotBlank()) Text(c.why, style = LivingType.small, color = look.muted)
                        LivingButtons {
                            c.options.forEachIndexed { i, option ->
                                LivingButton(option, primary = i == c.recommended, tone = if (i == c.recommended) LivingTone.GO else LivingTone.NEUTRAL) {
                                    memory.choices.value = null
                                    if (OneJarvis.chat?.let { it.sendText(option); true } != true && !ActiveModeService.say(option)) vm.sendText(option)
                                }
                            }
                            LivingButton("Close") { memory.choices.value = null }
                        }
                    }
                }
            }
            note?.let { Text(it, style = LivingType.small, color = look.text, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp).clip(RoundedCornerShape(99.dp)).background(Color(0xE0222634)).padding(horizontal = 14.dp, vertical = 8.dp)) }
            AnimatedVisibility(captureOpen, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                CaptureSheet(host, onClose = { captureOpen = false })
            }
            if (queueOpen) {
                Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(onClickLabel = "Close the queue") { queueOpen = false })
                Box(Modifier.align(Alignment.BottomCenter)) { QueueSheet(vm) { queueOpen = false } }
            }
        }
    }
}

private fun todayIso(): String = java.util.Calendar.getInstance().let {
    "%04d-%02d-%02d".format(it.get(java.util.Calendar.YEAR), it.get(java.util.Calendar.MONTH) + 1, it.get(java.util.Calendar.DAY_OF_MONTH))
}

@Composable
private fun Pane(route: LivingRoute, vm: JarvisViewModel, host: LivingHost, modifier: Modifier) = when (route) {
    LivingRoute.Calendar -> CalendarPane(host, modifier)
    LivingRoute.Engage -> EngagePane(host, modifier)
    LivingRoute.Para -> ParaPane(host, modifier)
    LivingRoute.Horizons -> HorizonsPane(vm, host, modifier)
    LivingRoute.InTray -> InTrayPane(vm, host, modifier)
    is LivingRoute.Area -> AreaPane(route.id, host, modifier)
    LivingRoute.Coach -> CoachPane(vm, host, modifier)
    LivingRoute.Search -> LivingSearchPane(host, modifier)
    is LivingRoute.List -> ListPane(route.kind, host, modifier)
    is LivingRoute.Project -> ProjectPane(route.id, host, modifier)
    LivingRoute.Handover -> HandoverPane(vm, host, modifier)
    LivingRoute.Review -> WeeklyReviewPane(vm, host, modifier)
    LivingRoute.DayPlan -> DayPlanPane(vm, host, modifier)
    LivingRoute.Journal -> JournalPane(vm, host, modifier)
    is LivingRoute.Item -> ItemPane(route.id, vm, host, modifier)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopBar(
    title: String,
    route: LivingRoute,
    vm: JarvisViewModel,
    host: LivingHost,
    stealth: Boolean,
    onToggleStealth: () -> Unit,
    wideMode: Boolean? = null,
    onMode: (Boolean) -> Unit = {},
) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val tray = remember(stamp) { host.reads.inboxCount() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 87/1.3 unfolded: the Do / Plan switch takes the title's place
            if (wideMode != null) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LivingFilterChip("Do", selected = !wideMode) { onMode(false) }
                LivingFilterChip("Plan", selected = wideMode) { onMode(true) }
            } else Text(
                title,
                style = LivingType.title,
                color = look.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // 87/1.1 the In-Tray badge, gone at zero; the sync queue lives inside the In-Tray
            if (tray > 0 && route != LivingRoute.InTray) LivingCompactButton("In-Tray $tray", highlighted = true) { host.open(LivingRoute.InTray) }
            if (route.fullScreen) LivingCompactButton("Close") { host.back() }
            LivingIconPill(
                onClickLabel = "Search",
                highlighted = route == LivingRoute.Search,
                onClick = { host.open(LivingRoute.Search) },
            ) { fg ->
                val r = size.minDimension * 0.28f
                val cx = size.width * 0.42f
                val cy = size.height * 0.42f
                drawCircle(fg, radius = r, center = Offset(cx, cy), style = Stroke(width = 1.8.dp.toPx()))
                drawLine(
                    fg,
                    start = Offset(cx + r * 0.72f, cy + r * 0.72f),
                    end = Offset(size.width * 0.84f, size.height * 0.84f),
                    strokeWidth = 1.8.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            LivingIconPill(
                onClickLabel = if (stealth) "Show titles" else "Hide titles (Stealth)",
                highlighted = stealth,
                onClick = onToggleStealth,
            ) { fg ->
                val w = size.width
                val h = size.height
                drawOval(
                    fg,
                    topLeft = Offset(w * 0.10f, h * 0.26f),
                    size = androidx.compose.ui.geometry.Size(w * 0.80f, h * 0.48f),
                    style = Stroke(width = 1.6.dp.toPx()),
                )
                drawCircle(fg, radius = w * 0.13f, center = Offset(w * 0.5f, h * 0.5f))
                if (stealth) {
                    drawLine(
                        fg,
                        start = Offset(w * 0.18f, h * 0.82f),
                        end = Offset(w * 0.82f, h * 0.18f),
                        strokeWidth = 1.8.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
            LivingIconPill(
                onClickLabel = "Settings",
                onClick = { host.openSettings() },
            ) { fg ->
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val outerR = size.minDimension * 0.30f
                drawCircle(fg, radius = outerR, center = Offset(cx, cy), style = Stroke(width = 1.7.dp.toPx()))
                drawCircle(fg, radius = outerR * 0.35f, center = Offset(cx, cy))
                for (i in 0 until 6) {
                    val rad = (i * 60.0) * kotlin.math.PI / 180.0
                    val cos = kotlin.math.cos(rad).toFloat()
                    val sin = kotlin.math.sin(rad).toFloat()
                    drawLine(
                        fg,
                        start = Offset(cx + cos * outerR * 0.95f, cy + sin * outerR * 0.95f),
                        end = Offset(cx + cos * outerR * 1.38f, cy + sin * outerR * 1.38f),
                        strokeWidth = 1.8.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        if (look.stage && !stealth) LivingCompactButton("peek ›", modifier = Modifier.align(Alignment.End)) { host.peek() }
    }
}

@Composable
private fun Dock(selected: Workspace, host: LivingHost) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)) {
        Workspace.entries.forEach { w ->
            val on = w == selected
            Box(
                Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) look.text else Color.Transparent)
                    .clickable(role = Role.Tab, onClickLabel = w.label) { host.open(LivingRoute.of(w)) }.padding(horizontal = 14.dp, vertical = 11.dp),
            ) { Text(w.label, maxLines = 1, softWrap = false, fontSize = 14.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, color = if (on) look.sky else look.text) }
        }
    }
}

private val Workspace.label get() = when (this) {
    Workspace.CALENDAR -> "Calendar"
    Workspace.ENGAGE -> "Engage"
    Workspace.PARA -> "PARA"
    Workspace.HORIZONS -> "Horizons"
}

/** 84/9.1 + 86/1.1 The routes the living shell answers; the settings and setup forms have their own pages. */
val LIVING_SCREENS: Set<String?> = setOf(null, "calendar", "engage", "horizons", "intray", "inbox", "lists", "areas", "explore", "chat", "now", "today", "mind", "review", "plan", "para", "journal", "day-plan", "stage", "item", "gemini")
