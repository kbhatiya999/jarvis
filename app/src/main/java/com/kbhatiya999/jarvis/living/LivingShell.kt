package com.kbhatiya999.jarvis.living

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.QueueSheet
import com.kbhatiya999.jarvis.StageEnvironment
import com.kbhatiya999.jarvis.core.presenter.UiShellContract
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.observeQueue
import com.kbhatiya999.jarvis.rememberWakeButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * 84/1.2 The living shell. Back to front: the persona's world, the persona, the line the persona says, and the work layer that fills the
 * screen and opens during a reveal. On top: the Queue pill, Peek and Settings; at the bottom: the dock (Today, Coach, Explore) and Capture.
 * Unfolded (600 dp and wider) shows two panes: Today or a list on the left, Coach or a project on the right. Tabletop keeps the world
 * above the hinge and the work below it.
 */

@Composable
fun LivingShell(vm: JarvisViewModel) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val personaId = settings.activePersonaPluginId
    val stealth = settings.stealthMode
    val look = LivingLook.of(personaId)
    val still = stealth || StageEnvironment.batterySaver(context) || StageEnvironment.systemAnimationsOff(context)
    val reveal = rememberRevealState(if (still) RevealStyle.FADE else if (look.stage) RevealStyle.CURTAIN else RevealStyle.IRIS)
    val speed = RevealSpeed.of(settings.revealSpeed)
    var routeKey by rememberSaveable { mutableStateOf(LivingRoute.Today.key) }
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
    var doneCount by remember { mutableIntStateOf(LivingData.reads.today().doneToday) }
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
                    // nothing left for today: the finale, held longer
                    val last = reads.today().let { it.now == null && it.later.isEmpty() && it.slipping.isEmpty() }
                    val cue = if (last) Cue.SPECIAL_MOVE else Cue.CELEBRATION
                    reveal.play(RevealKind.DONE, if (last) RevealSpeed.LINGER else speed, LivingLines.done(look, doneCount), cue, stealth, still, speak(cue))
                }
            }
            override fun note(outcome: Outcome) { if (outcome != Outcome.APPLIED) note = outcome.words }
            override fun capture() { captureOpen = true }
            override fun peek() { if (!stealth) scope.launch { reveal.play(RevealKind.PEEK, speed, LivingLines.peek(look), react.takeIf { it != Cue.IDLE } ?: Cue.PEEK, false, still, speak(Cue.PEEK)); react = Cue.IDLE } }
            override fun openQueue() { queueOpen = true }
            override fun openSettings() { settingsOpen = true }
            override fun react(cue: Cue) { react = cue }
        }
    }

    // 84/9.1 a notification, a voice request or a settings page asks for a place by its old route name
    LaunchedEffect(vm.screen, vm.inspectedItemId) {
        val asked = vm.screen ?: return@LaunchedEffect
        val target = when (asked) {
            "gemini" -> LivingRoute.Handover
            "day-plan" -> LivingRoute.DayPlan
            "review", "plan" -> LivingRoute.Review
            "journal" -> LivingRoute.Journal
            "item" -> vm.inspectedItemId?.let { LivingRoute.Item(it) } ?: LivingRoute.Today
            "para" -> vm.paraFocus?.takeIf { it != "archive" }?.let { LivingRoute.Item(it) } ?: LivingRoute.Explore
            "chat" -> LivingRoute.Coach
            else -> LivingRoute.Today
        }
        vm.paraFocus = null
        backKeys = ""
        routeKey = target.key
        vm.go(null)
    }

    CoachingTriggers()
    LaunchedEffect(note) { if (note != null) { delay(2600); note = null } }
    LaunchedEffect(personaId, stealth) {
        if (!stealth) reveal.progress.snapTo(1f)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        reveal.play(RevealKind.OPEN, speed, LivingLines.greeting(look, hour), Cue.GREETING, stealth, still, speak(Cue.GREETING))
    }
    BackHandler(enabled = route.isPage || captureOpen || queueOpen || sourcesOpen || settingsOpen) {
        when { settingsOpen -> settingsOpen = false; sourcesOpen -> sourcesOpen = false; captureOpen -> captureOpen = false; queueOpen -> queueOpen = false; else -> host.back() }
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
            LivingWorld(look, mood, burst, moving = !still)
            if (!stealth) PersonaLayer(
                personaId, look, reveal.cue, moving = !still, player = player,
                modifier = Modifier.padding(top = 120.dp, bottom = if (hingeTop != null) 0.dp else 120.dp).let { if (hingeTop != null) it.height(hingeTop) else it },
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
                    .background(look.work),
            ) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 12.dp)) {
                    TopBar(vm, host, stealth) { sourcesOpen = true }
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            val left = if (route is LivingRoute.List || route == LivingRoute.Explore) route else LivingRoute.Today
                            val right = if (route.isPage && route !is LivingRoute.List) route else LivingRoute.Coach
                            Pane(left, vm, host, Modifier.weight(1f))
                            Pane(right, vm, host, Modifier.weight(1f))
                        } else Pane(route, vm, host, Modifier.fillMaxSize())
                    }
                    Dock(vm, route.workspace, host)
                }
            }
            if (reveal.playing) Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Skip") { reveal.skip() })
            CoachingWindowHost(vm, host)
            if (settingsOpen) Box(Modifier.align(Alignment.BottomCenter)) { LivingSettingsSheet(vm, { settingsOpen = false }) }
            if (sourcesOpen && !stealth) SourcesPane(personaId) { sourcesOpen = false }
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

@Composable
private fun Pane(route: LivingRoute, vm: JarvisViewModel, host: LivingHost, modifier: Modifier) = when (route) {
    LivingRoute.Today -> TodayPane(host, modifier)
    LivingRoute.Coach -> CoachPane(vm, host, modifier)
    LivingRoute.Explore -> ExplorePane(host, modifier)
    is LivingRoute.List -> ListPane(route.kind, host, modifier)
    is LivingRoute.Project -> ProjectPane(route.id, host, modifier)
    LivingRoute.Handover -> HandoverPane(vm, host, modifier)
    LivingRoute.Review -> ReviewPane(vm, host, modifier)
    LivingRoute.DayPlan -> DayPlanPane(vm, host, modifier)
    LivingRoute.Journal -> JournalPane(vm, host, modifier)
    is LivingRoute.Item -> ItemPane(route.id, vm, host, modifier)
}

@Composable
private fun TopBar(vm: JarvisViewModel, host: LivingHost, stealth: Boolean, onSources: () -> Unit) {
    val look = LocalLook.current
    val pill = UiShellContract.pill(observeQueue(vm))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (pill.visible) LivingButton(pill.label) { host.openQueue() }
        Spacer(Modifier.weight(1f))
        if (!stealth) LivingButton("Sources") { onSources() }
        if (!stealth) LivingButton("Peek") { host.peek() }
        LivingButton("Settings") { host.openSettings() }
    }
}

@Composable
private fun Dock(vm: JarvisViewModel, selected: Workspace, host: LivingHost) {
    val look = LocalLook.current
    val wake = rememberWakeButton(vm)
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(99.dp)).background(Color(0x12FFFFFF)).border(0.5.dp, look.line, RoundedCornerShape(99.dp)).padding(5.dp),
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            Workspace.entries.forEach { w ->
                val on = w == selected
                Box(
                    Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) look.accent else Color.Transparent)
                        .clickable(role = Role.Tab, onClickLabel = w.label) { host.open(LivingRoute.of(w)) }.padding(horizontal = 16.dp, vertical = 9.dp),
                ) { Text(w.label, fontSize = 14.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, color = if (on) look.onAccent else look.text) }
            }
        }
        LivingButton(if (wake.awake) "Sleep" else "Wake", primary = wake.awake) { wake.onTap() }
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(look.accent).clickable(role = Role.Button, onClickLabel = "Capture") { host.capture() },
            contentAlignment = Alignment.Center,
        ) { Text("+", fontSize = 26.sp, color = look.onAccent) }
    }
}

private val Workspace.label get() = when (this) { Workspace.TODAY -> "Today"; Workspace.COACH -> "Coach"; Workspace.EXPLORE -> "Explore" }

/** 84/9.1 The routes the living shell answers; the settings and setup forms have their own pages. */
val LIVING_SCREENS: Set<String?> = setOf(null, "chat", "now", "today", "mind", "review", "plan", "para", "journal", "day-plan", "stage", "item", "gemini")
