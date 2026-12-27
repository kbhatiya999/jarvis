package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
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
 * screen and opens during a reveal. On top: title, Chat, Search, Payment mode, Settings, plus Queue pill, Sources and Peek when applicable;
 * at the bottom: the dock (Calendar, Lists, Areas), Wake and Capture. Unfolded (600 dp and wider) shows Calendar on the left and Lists
 * (or Areas / open page) on the right. Tabletop keeps the world above the hinge and the work below it.
 */

@Composable
fun LivingShell(vm: JarvisViewModel) {
    val context = LocalContext.current
    val shell = vm.jarvis.app.shell
    val settings = vm.jarvis.app.choices.live()
    val copy = shell.workingSet.observe()
    val catalogue = shell.catalogue.observe()
    val horizon = shell.horizon.observe()
    val changes = shell.changes.observe()
    val reminders = vm.jarvis.agent.timedReminders.items.observe()
    val dataStamp = remember(copy, catalogue, horizon, changes, reminders, com.kbhatiya999.jarvis.KeptWordsBox.revision) { Any() }
    val personaId = settings.activePersonaPluginId
    val payment = settings.paymentMode // 107/1.1
    var paymentOpen by remember { mutableStateOf(false) }
    var paymentTalkNotice by remember { mutableStateOf(false) }
    LaunchedEffect(payment) { if (!payment) paymentTalkNotice = false }
    val look = LivingLook.plain() // T112: no persona colours
    // 86/1.10 the background stays alive in Battery Saver too (drawn at a capped rate); "animations off" still freezes it
    val still = StageEnvironment.systemAnimationsOff(context)
    val reveal = rememberRevealState(if (still) RevealStyle.FADE else if (look.stage) RevealStyle.CURTAIN else RevealStyle.IRIS)
    val speed = RevealSpeed.of(settings.revealSpeed)
    var routeKey by rememberSaveable { mutableStateOf(LivingRoute.Home.key) }
    val route = LivingRoute.of(routeKey)
    var backKeys by rememberSaveable { mutableStateOf("") }
    var burst by remember { mutableIntStateOf(0) }
    var react by remember { mutableStateOf(Cue.IDLE) }
    var captureOpen by rememberSaveable { mutableStateOf(false) }
    var queueOpen by remember { mutableStateOf(false) }
    var sourcesOpen by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    // 84/6.1 the real phone copy behind every living screen
    remember(vm) { install(vm.jarvis) }
    var panelOpen by remember { mutableStateOf(false) } // 92/3.35 "Everything"
    val orbScreen = remember { OrbScreen() }
    var peeking by remember { mutableStateOf(false) }
    var planMode by rememberSaveable { mutableStateOf(false) }
    var doneCount by remember { mutableIntStateOf(LivingData.reads.todayDoneCount()) }
    val scope = rememberCoroutineScope()
    val player = rememberWorldPlayer()

    val host = remember(look, still, speed) {
        object : LivingHost {
            override val reads get() = LivingData.reads
            // a put-off step is met with the persona's "delayed" moment
            override val actions: LivingActions = object : LivingActions by LivingData.actions {
                override fun snooze(id: String, minutes: Int): Outcome = LivingData.actions.snooze(id, minutes).also {
                    scope.launch { reveal.play(RevealKind.SWITCH, speed, null, Cue.DELAYED, still) }
                }
            }
            override fun open(route: LivingRoute) {
                val from = LivingRoute.of(routeKey)
                // T79a one history for every screen, so Back returns to the one you came from
                backKeys = when {
                    route == LivingRoute.Home -> ""
                    route.key == from.key -> backKeys
                    else -> (backKeys.split('|').filter { it.isNotEmpty() } + from.key).takeLast(8).joinToString("|")
                }
                if (from.workspace == route.workspace) { routeKey = route.key; return }
                scope.launch {
                    reveal.play(RevealKind.SWITCH, speed, LivingLines.switchTo(look, route.workspace), LivingLines.cueFor(route.workspace), still) { routeKey = route.key }
                }
            }
            override fun back() {
                val stack = backKeys.split('|').filter { it.isNotEmpty() }
                backKeys = stack.dropLast(1).joinToString("|")
                routeKey = stack.lastOrNull() ?: LivingRoute.Home.key
            }
            override fun done(row: TaskRow) {
                val outcome = actions.done(row.id)
                if (outcome != Outcome.NOT_SAVED) com.kbhatiya999.jarvis.TurnBookBox.done(context, row.id, row.title)
                doneCount += 1
                if (outcome != Outcome.APPLIED) note(outcome)
                scope.launch {
                    burst += 1
                    val c = java.util.Calendar.getInstance()
                    val todayIso = "%04d-%02d-%02d".format(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH))
                    // nothing left for today: the finale, held longer
                    val last = reads.calendarDay(todayIso).let { it.hardDeadlines.isEmpty() && it.dueTasks.isEmpty() && it.missedHardDeadlines.isEmpty() }
                    val cue = if (last) Cue.SPECIAL_MOVE else Cue.CELEBRATION
                    reveal.play(RevealKind.DONE, if (last) RevealSpeed.LINGER else speed, LivingLines.done(look, doneCount), cue, still)
                }
            }
            override fun note(outcome: Outcome) { if (outcome != Outcome.APPLIED) note = outcome.words }
            override fun capture() { captureOpen = true }
            override fun peek() { peeking = true; react = Cue.IDLE }
            override fun openQueue() { queueOpen = true }
            override fun openSettings() { vm.open("settings", null) }
            override fun react(cue: Cue) { react = cue }
            override fun beat(line: String) { scope.launch { reveal.play(RevealKind.SWITCH, speed, line, Cue.DELAYED, still) } }
        }
    }

    // 84/9.1 + 86/1.1 a notification, a voice request or a settings page asks for a place by its route name
    LaunchedEffect(vm.screen, vm.inspectedItemId) {
        val asked = vm.screen ?: return@LaunchedEffect
        val target = when (asked) {
            "gemini" -> LivingRoute.Handover
            "handover" -> LivingRoute.Handover
            "day-plan" -> LivingRoute.DayPlan
            "dayplan" -> LivingRoute.DayPlan
            "review" -> LivingRoute.Review
            "journal" -> LivingRoute.Journal
            "projects" -> LivingRoute.Projects
            "someday" -> LivingRoute.Someday
            "note" -> LivingRoute.Note
            "search" -> LivingRoute.Search
            // 92/3.31 Reference list is retired; route to PARA Resources
            "reference" -> {
                vm.showPage(com.kbhatiya999.jarvis.core.Screens.AREAS, Pillar.RESOURCES.label)
                LivingRoute.Para
            }
            "item" -> vm.inspectedItemId?.let { LivingRoute.Item(it) } ?: LivingRoute.Calendar
            "areas", "para" -> vm.paraFocus?.takeIf { it != "archive" }?.let { LivingRoute.Item(it) } ?: LivingRoute.Para
            "lists", "explore", "engage" -> LivingRoute.Engage
            "horizons" -> LivingRoute.Horizons
            "intray", "inbox" -> LivingRoute.InTray
            "chat" -> LivingRoute.Coach
            "coach" -> LivingRoute.Coach
            "home" -> LivingRoute.Home
            "now", "today", "plan", "calendar", "mind" -> LivingRoute.Calendar
            else -> LivingRoute.Home
        }
        vm.paraFocus = null
        backKeys = if (target == LivingRoute.Home) "" else if (target.key == routeKey) backKeys else (backKeys.split('|').filter { it.isNotEmpty() } + routeKey).takeLast(8).joinToString("|")
        routeKey = target.key
        vm.go(null)
    }

    // 90/4.1 a page asked for by voice or the strip, handed to whichever screen has a page of that name
    val asked = vm.pageAsk
    val pageAsk = remember(asked) { asked?.let { a -> PageAsk(a.page, a.id) { if (vm.pageAsk === a) vm.pageAsk = null } } }
    // 92/1.2 the arc: the GTD verbs, then PARA and Jarvis; each sector's first place is where a bare release lands
    val wake = com.kbhatiya999.jarvis.rememberWakeButton(vm)
    LaunchedEffect(wake.awake) { if (wake.awake) vm.clearQuietStopNotice() }
    // W9: tapping Talk asks only for the microphone in plain words — never Active mode's notifications/battery/accessibility wall.
    // Notifications on Android 13+ are offered once optionally when Talk starts so the Stop notification can show; Talk works even if refused.
    val shellActivity = remember(context) {
        var c: android.content.Context? = context
        while (c is android.content.ContextWrapper) {
            if (c is android.app.Activity) break
            c = c.baseContext
        }
        c as? android.app.Activity
    }
    var askMicDialog by remember { mutableStateOf(false) }
    var askNotifDialog by remember { mutableStateOf(false) }
    var notifOffered by rememberSaveable { mutableStateOf(false) }
    val talkNotifLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { _ ->
        vm.talkNow() // Talk starts whether notification permission is granted or refused.
    }
    fun startTalkWithOptionalNotif() {
        val needNotif = android.os.Build.VERSION.SDK_INT >= 33 &&
            !notifOffered &&
            !com.kbhatiya999.jarvis.granted(context, android.Manifest.permission.POST_NOTIFICATIONS)
        if (needNotif) {
            notifOffered = true
            askNotifDialog = true
        } else {
            vm.talkNow()
        }
    }
    val talkMicLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { ok ->
        if (ok) {
            startTalkWithOptionalNotif()
        } else if (shellActivity == null ||
            !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(shellActivity, android.Manifest.permission.RECORD_AUDIO)
        ) {
            com.kbhatiya999.jarvis.openAppDetails(context)
        }
    }
    val onTalkTap: () -> Unit = {
        when {
            vm.listening -> vm.toggleVoice()
            ActiveModeService.awake -> ActiveModeService.sleep(context)
            payment -> {
                paymentTalkNotice = true
                vm.talkNow() // Hits the single Payment mode gate in toggleVoice() and sets the paused status.
            }
            com.kbhatiya999.jarvis.granted(context, android.Manifest.permission.RECORD_AUDIO) -> startTalkWithOptionalNotif()
            else -> askMicDialog = true
        }
    }
    val crumbs = remember { Crumbs() }
    val orbSectors = remember(dataStamp, routeKey, payment) {
        val S = com.kbhatiya999.jarvis.core.Screens
        fun page(screen: String, name: String, subs: kotlin.collections.List<ArcItem> = emptyList(), label: String = name) = ArcItem(label, subs) { vm.showPage(screen, name) }
        fun place(label: String, route: LivingRoute) = ArcItem(label) { host.open(route) }
        // 92/2.1 ring 3: contexts under Next, the five levels under Horizons, recently opened folders under each pillar
        val contexts = LivingV2.reads.contexts().map { c -> ArcItem("@$c") { vm.showPage(S.LISTS, "Next:$c") } }
        val levels = listOf(5 to "H5 Purpose", 4 to "H4 Vision", 3 to "H3 Goals", 2 to "H2 Areas", 1 to "H1 Projects").map { (n, l) -> ArcItem(l) { vm.showPage(S.HORIZONS, "H$n") } }
        val recent = RecentFolders.ids(context)
        fun recentIn(p: Pillar) = LivingV2.reads.folders(p).filter { it.id in recent }.sortedBy { recent.indexOf(it.id) }.take(5)
            .map { f -> ArcItem(f.title.take(22)) { vm.showPage(S.AREAS, "Folder:${f.id}") } }
        listOf(
            ArcSector("My day", 0, listOf(place("My day", LivingRoute.Home), place("Coming up", LivingRoute.Calendar), page(S.LISTS, "Next", contexts, "To do"), page(S.LISTS, "Waiting", label = "Waiting for"), page(S.LISTS, "Checklists", label = "Lists"), page(S.CALENDAR, "Week"), page(S.CALENDAR, "Month"))),
            ArcSector("To sort", LivingData.reads.inboxCount(), listOf(place("To sort", LivingRoute.InTray), place("Send to Gemini", LivingRoute.Handover), ArcItem("To send") { host.openQueue() })),
            ArcSector("Working on", LivingV2.reads.projectIndex().count { it.stalled }, listOf(
                place("Weekly look-back", LivingRoute.Review), place("Working on", LivingRoute.Projects), ArcItem("Horizons", levels) { host.open(LivingRoute.Horizons) },
                place("Maybe later", LivingRoute.Someday), place("Day plan", LivingRoute.DayPlan), place("Journal", LivingRoute.Journal),
            )),
            ArcSector("My things", 0, Pillar.entries.map { p -> page(S.AREAS, p.label, recentIn(p), p.plain) }),
            ArcSector("Jarvis", 0, listOf(place("Home", LivingRoute.Home), place("Talk", LivingRoute.Coach), place("Ask", LivingRoute.Search), ArcItem("Settings") { vm.open("settings", null) }, ArcItem(if (payment) com.kbhatiya999.jarvis.core.PaymentMode.TITLE_ON else com.kbhatiya999.jarvis.core.PaymentMode.TITLE) { paymentOpen = true }, ArcItem("Sources") { sourcesOpen = true })),
        )
    }
    CoachingTriggers()
    val choices = shell.choices.observe()
    // 86/3.1 go to where the pointed item stands, tint it for a while, then let go
    val pointed = shell.pointAt.observe()
    LaunchedEffect(pointed) {
        val id = pointed ?: return@LaunchedEffect
        val day = LivingData.reads.calendarDay(todayIso())
        val onCalendar = (day.hardDeadlines + day.dueTasks + day.missedHardDeadlines).any { it.id == id } || day.appointments.any { it.id == id }
        backKeys = ""
        routeKey = (if (onCalendar) LivingRoute.Calendar else LivingRoute.Engage).key
        delay(7000)
        shell.pointAt.value = null
    }
    // 86/3.3 the voice is told what is in front of them, as words
    LaunchedEffect(route, dataStamp) {
        val seen = when (route) {
            LivingRoute.Home, LivingRoute.Calendar -> LivingData.reads.calendarDay(todayIso()).let { d -> d.appointments.map { it.title } + (d.missedHardDeadlines + d.hardDeadlines + d.dueTasks).map { it.title } }
            LivingRoute.Engage -> LivingData.reads.list(ListKind.NEXT_ACTIONS).sections.flatMap { s -> s.rows.map { it.title } }
            LivingRoute.Para -> LivingData.reads.areaStatuses().map { it.title }
            else -> emptyList()
        }
        shell.screenNow = "open: ${route.key}" + if (seen.isEmpty()) "" else ". On screen: " + seen.take(10).joinToString("; ")
    }
    // 86/3.5 the first look at a day with something missed gets one persona moment
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("strip", android.content.Context.MODE_PRIVATE)
        val today = todayIso()
        if (!com.kbhatiya999.jarvis.HeavyMomentStore.isCoachingPaused(context) &&
            prefs.getString("beat", "") != today &&
            LivingData.reads.calendarDay(today).missedHardDeadlines.isNotEmpty()
        ) {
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
        seenChanges?.let { before ->
            com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog.undoableNewIds(changes, before)
                .takeIf { it.isNotEmpty() }
                ?.let { undoIds = it }
        }
        seenChanges = ids
    }
    LaunchedEffect(undoIds) { if (undoIds.isNotEmpty()) { delay(20_000); undoIds = emptyList() } }
    LaunchedEffect(note) { if (note != null) { delay(2600); note = null } }
    LaunchedEffect(personaId) {
        reveal.progress.snapTo(1f)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        reveal.play(RevealKind.OPEN, speed, LivingLines.greeting(look, hour), Cue.GREETING, still)
    }
    // T79b the phone's Back closes any sheet or panel first, then the screen you came from; only the first screen leaves the app
    BackHandler(enabled = peeking || captureOpen || queueOpen || sourcesOpen || route != LivingRoute.Home) {
        when {
            peeking -> peeking = false; sourcesOpen -> sourcesOpen = false; captureOpen -> captureOpen = false; queueOpen -> queueOpen = false
            else -> host.back()
        }
    }

    var lastDay by rememberSaveable { mutableStateOf("") }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        val now = todayIso()
        if (REDRAW && lastDay.isNotEmpty() && lastDay != now) { Redraw.shape = Redraw.Shape.Day; host.open(LivingRoute.Home) }
        lastDay = now
        onPauseOrDispose {}
    }
    CompositionLocalProvider(LocalLook provides look) {
        // 92/3.9 the orbit's touches are caught here, above every screen, so taps under the line still reach the screen
        val orbit = remember { OrbitState() }
        // 92/3.17 a finger resting on the orbit line belongs to the orbit: text and rows under it must not long-press first
        val touch = androidx.compose.ui.platform.LocalViewConfiguration.current
        val guarded = remember(touch, orbit) {
            object : androidx.compose.ui.platform.ViewConfiguration by touch {
                override val longPressTimeoutMillis get() = if (orbit.onLine) 60_000L else touch.longPressTimeoutMillis
            }
        }
        CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides guarded) {
        BoxWithConstraints(Modifier.fillMaxSize().background(look.sky).onGloballyPositioned { orbit.shellOrigin = it.positionInRoot() }.let { if (BARE && !REDRAW) it.orbitCatch(orbit, orbScreen) else it }) {
            val wide = maxWidth >= 600.dp
            val posture = rememberPosture()
            val hingeTop = posture.hingeTopPx?.let { with(LocalDensity.current) { it.toDp() } }
            val mood = when {
                captureOpen -> WorldMood.LISTEN
                reveal.cue == Cue.LISTENING -> WorldMood.LISTEN
                else -> WorldMood.CALM
            }
            // 92/3.29 freeze the persona and world backdrop while reading Search results
            val backdropStill = still || route == LivingRoute.Search
            if (!REDRAW) LivingWorld(look, mood, burst, moving = !backdropStill, heat = heat)
            if (!REDRAW) PersonaLayer(
                personaId, look, reveal.cue, moving = !backdropStill, player = player,
                // 87/4.1F room: the persona fills the whole screen behind the work
                modifier = if (hingeTop != null) Modifier.height(hingeTop) else Modifier,
            )
            if (!REDRAW && route != LivingRoute.Home) reveal.line?.let { line ->
                Column(Modifier.safeDrawingPadding().padding(horizontal = 24.dp, vertical = 36.dp)) {
                    Text(line, style = LivingType.greeting, color = look.text, modifier = Modifier.semantics { contentDescription = line })
                    // 84/10.1 the line stands over the persona's picture: say whose words it is
                    Text("Jarvis coach line, not a quote", style = LivingType.small, color = look.muted)
                }
            }
            // T76a, ADR-030: the circles stay high, so every screen ends above them and nothing scrolls under one. With the keyboard up
            // they are behind it, so no room is kept then.
            val typingUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            val orbRoom = if (BARE && !REDRAW && !peeking && !typingUp) orbRoom(context).coerceAtMost(maxHeight * 0.45f) else 12.dp
            // the work layer (117/1.1 keep the top mostly clear on Coach home so the persona reads large)
            val homeVeil = remember(look) {
                Brush.verticalGradient(
                    0.00f to look.work.copy(alpha = 0.20f),
                    0.30f to look.work.copy(alpha = 0.55f), // row 85: dim behind anything to be read
                    0.70f to look.work.copy(alpha = 0.82f),
                    1.00f to look.work.copy(alpha = 0.90f),
                )
            }
            Box(
                Modifier.fillMaxSize().let { if (hingeTop != null) it.padding(top = hingeTop) else it }
                    .revealMask(reveal.style) { reveal.progress.value }
                    .let {
                        if (peeking) it
                        else if (REDRAW) it.background(look.sky) else it.background(
                            when (route) {
                                LivingRoute.Home -> homeVeil
                                LivingRoute.Search -> look.searchVeil
                                else -> look.workVeil
                            },
                        )
                    }, // 92/3.25, 92/3.29, 117/1.1
            ) {
                if (!peeking) 
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = orbRoom)) {
                    val barTitle = when {
                        route == LivingRoute.InTray -> "To sort"
                        route == LivingRoute.Review -> "Weekly look-back"
                        else -> route.workspace.label
                    }
                    if (!BARE) TopBar(
                        title = barTitle,
                        wideMode = if (wide && !route.fullScreen) planMode else null,
                        onMode = { planMode = it },
                        route = route,
                        vm = vm,
                        host = host,
                        payment = payment,
                        onPayment = { paymentOpen = true },
                    )
                    if (!BARE) Spacer(Modifier.height(10.dp))
                    if (REDRAW && !payment) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            ListeningWord(vm, modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.Start)
                            LivingIconPill(
                                onClickLabel = com.kbhatiya999.jarvis.core.PaymentMode.TITLE,
                                onClick = { paymentOpen = true },
                            ) { fg -> drawShieldIcon(fg, filled = false) }
                            LivingIconPill(
                                onClickLabel = "Settings",
                                onClick = { host.openSettings() },
                            ) { fg -> drawGearIcon(fg) }
                        }
                    }
                    // 92/3.19 the trail: where this page sits in the arc's own names; the earlier names go there when tapped
                    if (BARE) Breadcrumb(trailOf(route, crumbs.page, crumbs.detail)) { name ->
                        orbSectors.firstOrNull { it.label == name }?.items?.firstOrNull()?.go?.invoke()
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        CompositionLocalProvider(LocalDataStamp provides dataStamp, LocalPointed provides pointed, LocalPageAsk provides pageAsk, LocalOrbScreen provides orbScreen, LocalCrumbs provides crumbs) {
                            if (wide && route == LivingRoute.Home) {
                                val locked = rememberIsScreenLocked()
                                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                                    // 117/1.1 unfolded Coach home: coach left, today's context right (hidden in Payment mode and on a locked screen).
                                    CoachHomePane(vm, host, payment = payment, modifier = Modifier.weight(1f), showToday = false)
                                    if (!payment && !locked) Box(
                                        Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(look.workVeil).padding(12.dp),
                                    ) {
                                        CalendarPane(host, Modifier.fillMaxSize())
                                    } else Spacer(Modifier.weight(1f))
                                }
                            } else if (wide && !route.fullScreen) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                                // 87/1.3 Do: Calendar and Engage. Plan: PARA and Horizons. A page opens on the right.
                                val left = if (planMode) LivingRoute.Para else LivingRoute.Calendar
                                val right = when {
                                    route.isPage -> route
                                    planMode -> LivingRoute.Horizons
                                    else -> LivingRoute.Engage
                                }
                                Pane(left, vm, host, payment, Modifier.weight(1f))
                                Pane(right, vm, host, payment, Modifier.weight(1f))
                            } else Pane(route, vm, host, payment, Modifier.fillMaxSize())
                        }
                    }
                    // T102 / 145/40.47 the bar never moves: My day, the box, the plain Talk button, Everything
                    if (REDRAW && !peeking) {
                        val talkActive = vm.listening || wake.awake
                        val showPaymentTalkNotice = payment && paymentTalkNotice
                        val showQuietStopNotice = !payment && !talkActive && vm.stoppedForQuiet
                        if (showPaymentTalkNotice || showQuietStopNotice) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(look.card)
                                    .border(1.dp, look.line, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = if (showPaymentTalkNotice) {
                                        "Stopped while paying. Start again to talk."
                                    } else {
                                        "Stopped because I heard nothing."
                                    },
                                    style = LivingType.small,
                                    color = look.muted,
                                    modifier = Modifier.weight(1f),
                                )
                                if (showPaymentTalkNotice) {
                                    LivingCompactButton(com.kbhatiya999.jarvis.core.PaymentMode.START_AGAIN) { paymentOpen = true }
                                } else {
                                    LivingCompactButton("Dismiss") { vm.clearQuietStopNotice() }
                                }
                            }
                        }
                        RedrawBar(
                            listening = vm.listening || wake.awake,
                            onMyDay = { Redraw.shape = Redraw.Shape.Day; host.open(LivingRoute.Home) },
                            onTold = { Redraw.told(vm, host, it) },
                            onTalk = onTalkTap,
                            onCapture = { host.capture() },
                            onEverything = { panelOpen = true },
                            onDraftChanged = { Redraw.draftWords = it },
                            clearSignal = Redraw.clearDraftSignal,
                            clearMatch = Redraw.clearDraftMatch,
                        )
                    }
                    if (!BARE) {
                    Spacer(Modifier.height(8.dp))
                    val reflecting = route.fullScreen || route.workspace == Workspace.HORIZONS || (wide && planMode)
                    CompositionLocalProvider(LocalDataStamp provides dataStamp) { JarvisStrip(vm, host, captureOnly = reflecting) }
                    if (!route.fullScreen) Dock(route.workspace, host)
                    }
                }
            }
            if (peeking) Column(
                Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Jarvis coach line, not a quote", style = LivingType.small, color = look.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LivingButton("Back") { peeking = false }
                    LivingButton("Sources") { sourcesOpen = true }
                }
                JarvisStrip(vm, host)
            }
            if (reveal.playing) Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Skip") { reveal.skip() })
            CoachingWindowHost(vm, host)
            // 114/1.1 subtitle above the orb while a talk is on or a line is being spoken (hidden on Coach home, in Payment mode and on a locked screen)
            if (route != LivingRoute.Home) {
                ConversationSubtitle(payment = payment, modifier = Modifier.align(Alignment.BottomCenter))
            }
            // 145/40.47 ThumbOrbLayer and LivingSettingsSheet removed; RedrawBar owns Talk (tap) and quick add (hold / typing box).
            if (BARE && !peeking) CompositionLocalProvider(LocalOrbScreen provides orbScreen) {
                androidx.compose.foundation.text.selection.DisableSelection {
                    // 92/3.34 the second orb: quiet and listening (kept while !REDRAW; under REDRAW ListeningWord and Settings own these controls)
                    if (!REDRAW) ModeOrb(vm, orbit, wide, onPayment = { paymentOpen = true })
                    // T127 Everything opens as one full page with six plain rows
                    if (panelOpen) OrbPanel(vm, host, orbSectors, onPayment = { paymentOpen = true }, onClose = { panelOpen = false }, onSources = { sourcesOpen = true }, paymentOn = payment)
                }
            }
            // 107/1.1, 145/40.128 Stopped while paying: a quiet chip while it is on (tap for Start again and +30 min), and the one question
            if (payment) Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp).clip(RoundedCornerShape(50)).background(look.sheet).clickable { paymentOpen = true }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(com.kbhatiya999.jarvis.core.PaymentMode.TITLE_ON, color = look.muted, fontSize = 13.sp)
            }
            if (paymentOpen) com.kbhatiya999.jarvis.PaymentDialog(
                on = payment,
                onEnter = { m -> paymentOpen = false; com.kbhatiya999.jarvis.PaymentSwitch.enter(context, m) },
                onExit = { paymentOpen = false; com.kbhatiya999.jarvis.PaymentSwitch.exit(context, restore = true) },
                onPlus = { paymentOpen = false; com.kbhatiya999.jarvis.PaymentSwitch.plusThirty(context) },
                onDismiss = { paymentOpen = false },
            )
            if (sourcesOpen) SourcesPane(personaId) { sourcesOpen = false }
            if (undoIds.isNotEmpty()) Box(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = if (REDRAW) 80.dp else orbRoom)) {
                // 144/3.1 the button says what it takes back
                val one = changes.firstOrNull { it.id == undoIds.first() }
                val what = if (undoIds.size > 1) "${undoIds.size} changes" else one?.let { com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText.describe(it) { at -> com.kbhatiya999.jarvis.PhoneClock.describe(at) }.take(48) }.orEmpty()
                LivingButton(if (what.isEmpty()) "Undo" else "Undo: $what", primary = true) {
                    val allUndone = undoIds.asReversed().map { shell.undoChange(it) }.all { it }
                    undoIds = emptyList()
                    if (!allUndone) note = "Too late to undo"
                }
            }
            choices?.let { c ->
                LaunchedEffect(c) {
                    val exp = c.expiresAtMs ?: return@LaunchedEffect
                    val waitMs = (exp - System.currentTimeMillis()).coerceAtLeast(0L)
                    kotlinx.coroutines.delay(waitMs)
                    if (shell.choices.value === c) shell.choices.value = null
                }
                var typing by remember(c) { mutableStateOf(false) }
                var typed by remember(c) { mutableStateOf("") }
                val sendAnswer: (String) -> Unit = send@{ answer ->
                    val clean = answer.trim()
                    if (clean.isNotEmpty()) {
                        // 145/40.116 Heavy-moment safeguard on typed choice answer.
                        if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                                context = context,
                                rawWords = clean,
                                putInDraft = false,
                                onContinue = { continued ->
                                    shell.clearChoiceTray(c)
                                    shell.choices.value = null
                                    if (OneJarvis.chat?.let { it.sendText(continued); true } != true && !ActiveModeService.say(continued)) vm.sendText(continued)
                                },
                            )
                        ) {
                            return@send
                        }
                        shell.clearChoiceTray(c)
                        shell.choices.value = null
                        if (OneJarvis.chat?.let { it.sendText(clean); true } != true && !ActiveModeService.say(clean)) vm.sendText(clean)
                    }
                }
                Box(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(start = 18.dp, end = 18.dp, bottom = if (REDRAW) 80.dp else orbRoom)) {
                    Column(Modifier.clip(RoundedCornerShape(20.dp)).background(look.sheet).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(c.question, style = LivingType.body, color = look.text)
                        if (c.why.isNotBlank()) Text(c.why, style = LivingType.small, color = look.muted)
                        if (typing) {
                            OutlinedTextField(
                                value = typed,
                                onValueChange = { typed = it },
                                singleLine = true,
                                placeholder = { Text("Type which one", style = LivingType.small, color = look.muted) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            LivingButtons {
                                LivingButton("Send", primary = true, tone = LivingTone.GO) { sendAnswer(typed) }
                                LivingButton("Cancel") { typing = false }
                            }
                        } else {
                            LivingButtons {
                                c.options.take(com.kbhatiya999.jarvis.domain.ItemMatch.MAX_CHOICES).forEachIndexed { i, option ->
                                    LivingButton(option, primary = i == c.recommended, tone = if (i == c.recommended) LivingTone.GO else LivingTone.NEUTRAL) {
                                        val pick = c.onPick
                                        if (pick != null) { shell.choices.value = null; pick() } else sendAnswer(c.optionValues.getOrNull(i) ?: option)
                                    }
                                }
                                if (c.allowNone) LivingButton("None") { shell.choices.value = null }
                                if (c.allowType) LivingButton("Type it") { typing = true }
                                if (!c.allowNone) LivingButton("Close") { shell.choices.value = null }
                            }
                        }
                    }
                }
            }
            note?.let { Text(it, style = LivingType.small, color = look.text, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp).clip(RoundedCornerShape(99.dp)).background(look.card).padding(horizontal = 14.dp, vertical = 8.dp)) }
            AnimatedVisibility(captureOpen, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                CaptureSheet(host, onClose = { captureOpen = false })
            }
            if (queueOpen) {
                Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(onClickLabel = "Close the queue") { queueOpen = false })
                Box(Modifier.align(Alignment.BottomCenter)) { QueueSheet(vm) { queueOpen = false } }
            }
            if (askMicDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { askMicDialog = false },
                    containerColor = look.sheet,
                    titleContentColor = look.text,
                    textContentColor = look.text,
                    title = { Text("Allow the microphone?") },
                    text = { Text("Jarvis only needs the microphone to hear you when you tap Talk.") },
                    confirmButton = {
                        LivingButton("Allow", primary = true, tone = LivingTone.GO) {
                            askMicDialog = false
                            talkMicLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    dismissButton = {
                        LivingButton("Not now") { askMicDialog = false }
                    },
                )
            }
            if (askNotifDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = {
                        askNotifDialog = false
                        vm.talkNow()
                    },
                    containerColor = look.sheet,
                    titleContentColor = look.text,
                    textContentColor = look.text,
                    title = { Text("Show a Stop button?") },
                    text = { Text("Allow notifications so you can see and stop listening from your notification bar. You can still talk without it.") },
                    confirmButton = {
                        LivingButton("Allow", primary = true, tone = LivingTone.GO) {
                            askNotifDialog = false
                            talkNotifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    dismissButton = {
                        LivingButton("Not now") {
                            askNotifDialog = false
                            vm.talkNow()
                        }
                    },
                )
            }
        }
        }
    }
}

private fun todayIso(): String = java.util.Calendar.getInstance().let {
    "%04d-%02d-%02d".format(it.get(java.util.Calendar.YEAR), it.get(java.util.Calendar.MONTH) + 1, it.get(java.util.Calendar.DAY_OF_MONTH))
}

@Composable
private fun Pane(route: LivingRoute, vm: JarvisViewModel, host: LivingHost, payment: Boolean, modifier: Modifier) = when (route) {
    LivingRoute.Home -> CoachHomePane(vm, host, payment = payment, modifier = modifier)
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
    LivingRoute.Projects -> ProjectsPane(host, modifier)
    LivingRoute.Someday -> SomedayPane(host, modifier)
    LivingRoute.Note -> NotePage(vm, host, modifier)
    is LivingRoute.Item -> ItemPane(route.id, vm, host, modifier)
}

@OptIn(ExperimentalLayoutApi::class)
/**
 * 91/1.1 Temporary (owner, 2026-12-14): the top bar (with In-Tray, Search, Payment mode, Settings and peek), the dock, the Jarvis strip (next
 * action, Start, Not this, mic, capture) and Calendar's "N need you" are hidden so only the day shows. Set false to bring them all back.
 */
internal const val BARE = true

@Composable
private fun TopBar(
    title: String,
    route: LivingRoute,
    vm: JarvisViewModel,
    host: LivingHost,
    payment: Boolean,
    onPayment: () -> Unit,
    wideMode: Boolean? = null,
    onMode: (Boolean) -> Unit = {},
) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val tray = remember(stamp) { host.reads.inboxCount() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 87/1.3 unfolded: the Do / Plan switch takes the title's place
            if (wideMode != null) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LivingFilterChip("Do", selected = !wideMode) { onMode(false) }
                LivingFilterChip("Plan", selected = wideMode) { onMode(true) }
            } else Column(Modifier.weight(1f)) {
                // 89/1.2 title with what this place is for under it
                Text(title, style = LivingType.title.copy(fontSize = 20.sp), color = look.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                subtitleOf(route)?.let { Text(it, style = LivingType.small, color = look.muted, maxLines = 1) }
            }
            // 87/1.1 the In-Tray badge, gone at zero; the sync queue lives inside the In-Tray
            if (tray > 0 && route != LivingRoute.InTray) Row(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(99.dp)).background(look.go.copy(alpha = 0.14f)).border(1.dp, look.go.copy(alpha = 0.6f), RoundedCornerShape(99.dp))
                    .clickable(role = Role.Button, onClickLabel = "Open To sort") { host.open(LivingRoute.InTray) }.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("To sort", style = LivingType.small, color = look.go)
                Box(Modifier.size(22.dp).clip(CircleShape).background(look.go), contentAlignment = Alignment.Center) { Text("$tray", fontSize = 13.sp, color = look.onGo, fontWeight = FontWeight.Medium) }
            }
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
                onClickLabel = if (payment) com.kbhatiya999.jarvis.core.PaymentMode.TITLE_ON else com.kbhatiya999.jarvis.core.PaymentMode.TITLE,
                onClick = onPayment,
            ) { fg -> drawShieldIcon(fg, filled = payment) }
            LivingIconPill(
                onClickLabel = "Settings",
                onClick = { host.openSettings() },
            ) { fg -> drawGearIcon(fg) }
        }
        if (look.stage) LivingCompactButton("peek ›", modifier = Modifier.align(Alignment.End)) { host.peek() }
    }
}

/** 89/1.2 Icon tabs: icon over label; the active one is green with a line above it. */
@Composable
private fun Dock(selected: Workspace, host: LivingHost) {
    val look = LocalLook.current
    Row(Modifier.padding(top = 6.dp).fillMaxWidth().background(look.card).drawBehind { drawLine(look.line, Offset(0f, 0f), Offset(size.width, 0f), 0.7.dp.toPx()) }) {
        Workspace.entries.forEach { w ->
            val on = w == selected
            val fg = if (on) look.go else look.muted
            Column(
                Modifier.weight(1f).heightIn(min = 44.dp).clickable(role = Role.Tab, onClickLabel = w.label) { host.open(LivingRoute.of(w)) }
                    .drawBehind { if (on) drawLine(look.go, Offset(size.width * 0.3f, 1.dp.toPx()), Offset(size.width * 0.7f, 1.dp.toPx()), 2.5.dp.toPx()) }
                    .padding(top = 9.dp, bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Canvas(Modifier.size(22.dp)) { tabIcon(w, fg) }
                Text(w.label, maxLines = 1, softWrap = false, fontSize = 13.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, color = fg, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.tabIcon(w: Workspace, c: Color) {
    val s = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
    val W = size.width; val H = size.height
    when (w) {
        Workspace.CALENDAR -> {
            drawRoundRect(c, Offset(W * 0.14f, H * 0.2f), androidx.compose.ui.geometry.Size(W * 0.72f, H * 0.66f), androidx.compose.ui.geometry.CornerRadius(W * 0.08f), style = s)
            drawLine(c, Offset(W * 0.14f, H * 0.4f), Offset(W * 0.86f, H * 0.4f), s.width)
            drawLine(c, Offset(W * 0.34f, H * 0.1f), Offset(W * 0.34f, H * 0.28f), s.width, StrokeCap.Round)
            drawLine(c, Offset(W * 0.66f, H * 0.1f), Offset(W * 0.66f, H * 0.28f), s.width, StrokeCap.Round)
        }
        Workspace.ENGAGE -> { // a bolt: doing
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(W * 0.58f, H * 0.08f); lineTo(W * 0.24f, H * 0.56f); lineTo(W * 0.48f, H * 0.56f)
                lineTo(W * 0.40f, H * 0.92f); lineTo(W * 0.76f, H * 0.42f); lineTo(W * 0.52f, H * 0.42f); close()
            }
            drawPath(p, c, style = s)
        }
        Workspace.PARA -> { // a tag
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(W * 0.14f, H * 0.14f); lineTo(W * 0.52f, H * 0.14f); lineTo(W * 0.88f, H * 0.5f)
                lineTo(W * 0.52f, H * 0.86f); lineTo(W * 0.14f, H * 0.5f); close()
            }
            drawPath(p, c, style = s)
            drawCircle(c, W * 0.06f, Offset(W * 0.32f, H * 0.32f))
        }
        Workspace.HORIZONS -> { // a sunrise
            drawArc(c, 180f, 180f, false, Offset(W * 0.26f, H * 0.36f), androidx.compose.ui.geometry.Size(W * 0.48f, H * 0.48f), style = s)
            drawLine(c, Offset(W * 0.08f, H * 0.62f), Offset(W * 0.92f, H * 0.62f), s.width, StrokeCap.Round)
            drawLine(c, Offset(W * 0.5f, H * 0.08f), Offset(W * 0.5f, H * 0.22f), s.width, StrokeCap.Round)
            drawLine(c, Offset(W * 0.16f, H * 0.3f), Offset(W * 0.24f, H * 0.38f), s.width, StrokeCap.Round)
            drawLine(c, Offset(W * 0.84f, H * 0.3f), Offset(W * 0.76f, H * 0.38f), s.width, StrokeCap.Round)
            drawLine(c, Offset(W * 0.3f, H * 0.8f), Offset(W * 0.7f, H * 0.8f), s.width, StrokeCap.Round)
        }
    }
}

private fun subtitleOf(route: LivingRoute): String? = when (route) {
    LivingRoute.Calendar -> "Coming up"
    LivingRoute.Engage -> "Next actions"
    LivingRoute.Para -> "Projects, areas, resources"
    LivingRoute.Horizons -> "Altitude & review"
    else -> null
}

private val Workspace.label get() = when (this) {
    Workspace.CALENDAR -> "Calendar"
    Workspace.ENGAGE -> "To do"
    Workspace.PARA -> "My things"
    Workspace.HORIZONS -> "Horizons"
}

/** 84/9.1 + 86/1.1 The routes the living shell answers; the settings and setup forms have their own pages. */
val LIVING_SCREENS: Set<String?> = setOf(null, "home", "calendar", "engage", "horizons", "intray", "inbox", "lists", "areas", "explore", "chat", "coach", "now", "today", "mind", "review", "plan", "para", "projects", "someday", "note", "search", "journal", "day-plan", "dayplan", "stage", "item", "gemini", "handover")

/** 107/1.1, 145/40.128 Shield icon: outline when listening, filled when stopped while paying (neutral, never the persona colour). */
private fun DrawScope.drawShieldIcon(fg: Color, filled: Boolean) {
    val w = size.width
    val h = size.height
    val shield = Path().apply {
        moveTo(w * 0.5f, h * 0.12f)
        lineTo(w * 0.84f, h * 0.26f)
        lineTo(w * 0.84f, h * 0.52f)
        quadraticBezierTo(w * 0.84f, h * 0.76f, w * 0.5f, h * 0.9f)
        quadraticBezierTo(w * 0.16f, h * 0.76f, w * 0.16f, h * 0.52f)
        lineTo(w * 0.16f, h * 0.26f)
        close()
    }
    if (filled) drawPath(shield, fg) else drawPath(shield, fg, style = Stroke(width = 1.6.dp.toPx()))
}

/** 145/40.128 Outlined 8-tooth gear with a hollow centre hole (matches the outlined Search and Shield icons). */
private fun DrawScope.drawGearIcon(fg: Color) {
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val minDim = size.minDimension
    val rRoot = minDim * 0.33f
    val rOut = minDim * 0.46f
    val rHole = minDim * 0.16f
    val strokeW = 1.6.dp.toPx()
    val path = Path()
    for (i in 0 until 8) {
        val base = i * 45.0
        val angles = listOf(base - 14.0 to rRoot, base - 8.0 to rOut, base + 8.0 to rOut, base + 14.0 to rRoot)
        angles.forEachIndexed { idx, (deg, r) ->
            val rad = deg * kotlin.math.PI / 180.0
            val x = cx + (kotlin.math.cos(rad) * r).toFloat()
            val y = cy + (kotlin.math.sin(rad) * r).toFloat()
            if (i == 0 && idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
    }
    path.close()
    drawPath(path, fg, style = Stroke(width = strokeW, join = StrokeJoin.Round))
    drawCircle(fg, radius = rHole, center = Offset(cx, cy), style = Stroke(width = strokeW))
}
