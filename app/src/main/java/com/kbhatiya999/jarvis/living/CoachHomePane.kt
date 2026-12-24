package com.kbhatiya999.jarvis.living

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.ConversationFeed
import com.kbhatiya999.jarvis.core.ConversationState
import com.kbhatiya999.jarvis.core.SetupGate
import com.kbhatiya999.jarvis.core.SpeakerWho
import com.kbhatiya999.jarvis.domain.NeedsYou
import com.kbhatiya999.jarvis.granted
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.openAccessibilitySettings
import com.kbhatiya999.jarvis.openBatterySettings
import com.kbhatiya999.jarvis.openNotificationAccess
import com.kbhatiya999.jarvis.openNotificationSettings
import com.kbhatiya999.jarvis.rememberPermissionStatus
import com.kbhatiya999.jarvis.setupGateMissing

/**
 * 117/1.1 + 129/1.1 Coach home screen (start route).
 * Sits over [LivingShell]'s shared [PersonaLayer] so the persona stays large with no second player.
 * Shows subtitles from [ConversationFeed] (yours and Jarvis's, newest brightest), one compact "Needs you"
 * list decided by [NeedsYou.decide] from existing signals (permissions, setup gate / expired setup steps,
 * queue waiting count, questions waiting, and model limit), and quick controls to open the full
 * talk ([CoachPane]) or Calendar. Swipe up opens [CoachPane].
 * Shows nothing in Payment mode beyond the payment chip, and nothing private on a locked screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoachHomePane(
    vm: JarvisViewModel,
    host: LivingHost,
    payment: Boolean,
    modifier: Modifier = Modifier,
    /** False when today's page already stands beside this one (unfolded), so it is not said twice. */
    showToday: Boolean = true,
) {
    if (payment) {
        Box(modifier.fillMaxSize())
        return
    }
    val locked = rememberIsScreenLocked()
    if (locked) {
        Box(modifier.fillMaxSize())
        return
    }

    val context = LocalContext.current
    val look = LocalLook.current
    val settings = vm.jarvis.app.choices.live()
    val snapshot by ConversationFeed.snapshot.collectAsState()
    val (gateStatus, gateRefresh) = rememberPermissionStatus()
    val missingNeeds = setupGateMissing(
        context = context,
        enabled = settings.setupGate,
        geminiHomeConfirmed = settings.geminiHomeConfirmed,
        s = gateStatus,
    )
    val queueView = vm.jarvis.app.queue.queueView()
    val (permissionNeeds, setupNeeds) = missingNeeds.partition { it.isPermissionNeed() }
    val needsItems = NeedsYou.decide(
        NeedsYou.Signals(
            permissionsOff = permissionNeeds.map { it.toStepRef() },
            setupUnfinished = setupNeeds.map { it.toStepRef() } + queueView.authIssues.map {
                NeedsYou.StepRef(
                    key = "auth:${it.stepId}",
                    title = it.line,
                    why = "Setup step needs attention again.",
                    actionLabel = "Fix",
                    route = it.route ?: "settings",
                )
            },
            queueWaitingCount = queueView.count,
            needsAskingCount = queueView.needsAskingCount,
            modelLimitReached = System.currentTimeMillis() < settings.geminiQuotaUntil,
        ),
    )

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { gateRefresh() }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { gateRefresh() }
    fun fixNeed(need: SetupGate.Need) {
        when (need) {
            SetupGate.Need.MICROPHONE -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            SetupGate.Need.NOTIFICATIONS ->
                if (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings(context)
                }
            SetupGate.Need.NOTIFICATION_ACCESS -> openNotificationAccess(context)
            SetupGate.Need.ACCESSIBILITY -> openAccessibilitySettings(context)
            SetupGate.Need.BATTERY -> openBatterySettings(context)
            SetupGate.Need.GOOGLE_ASSISTANT -> openPlayStore(context, "com.google.android.apps.bard")
            SetupGate.Need.GOOGLE_HOME -> openPlayStore(context, "com.google.android.apps.chromecast.app")
            SetupGate.Need.GEMINI_HOME_LINK ->
                context.packageManager.getLaunchIntentForPackage("com.google.android.apps.bard")
                    ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    ?: openPlayStore(context, "com.google.android.apps.bard")
            SetupGate.Need.HEY_GOOGLE_ROUTINE -> vm.open("routine", "settings")
        }
    }

    // T77 only a missing notification permission stops your own things from reaching you; the rest waits under "more"
    // T87 "Later" puts it off until tomorrow, never an hour
    val asked = remember { context.getSharedPreferences("screens", android.content.Context.MODE_PRIVATE) }
    val today = java.time.LocalDate.now().toString()
    var later by remember { mutableStateOf(asked.getString("later_fix", null) == today) }
    val blocking = permissionNeeds.firstOrNull { it == SetupGate.Need.NOTIFICATIONS }.takeUnless { later }
    val rest = needsItems.filter { it.kind != NeedsYou.Kind.QUESTION_WAITING && it.key != blocking?.name }
    var showRest by rememberSaveable { mutableStateOf(false) }

    // an upward drag that the page has no room to scroll opens the whole talk
    val swipeThresholdPx = with(LocalDensity.current) { 64.dp.toPx() }
    val openTalk = remember(host) {
        object : NestedScrollConnection {
            var total = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                total = if (available.y < 0f) total + available.y else 0f
                if (total <= -swipeThresholdPx) {
                    total = 0f
                    host.open(LivingRoute.Coach)
                }
                return Offset.Zero
            }
        }
    }

    Column(modifier.fillMaxSize()) {
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
    val tall = maxHeight
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nestedScroll(openTalk)
            .verticalScroll(rememberScrollState())
            .heightIn(min = tall),
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.Start,
    ) {
        if (REDRAW) RedrawDay(vm, host, fix = blocking?.let { n -> needsItems.firstOrNull { it.key == n.name }?.title }, onFix = { blocking?.let(::fixNeed) }, onLater = { later = true; asked.edit().putString("later_fix", today).apply() }, questions = queueView.needsAskingCount, toSend = queueView.count)
        else {
        // 79: words over the picture always have a backing
        LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
            // T78a a short written hello, different by day; never spoken
            Text(remember { hello() }, style = LivingType.title, color = look.text)
            if (showToday) TodayLines(host, Modifier.padding(top = 4.dp))
        }

        // Subtitles from ConversationFeed: last 3 lines, newest brightest.
        val recent = snapshot.lines.filter { it.text.isNotBlank() }.takeLast(3)
        if (recent.isNotEmpty() || snapshot.state != ConversationState.Idle) {
        Spacer(Modifier.height(8.dp))
        LivingCard(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .clickable(role = Role.Button, onClickLabel = "Open the conversation") { host.open(LivingRoute.Coach) }
                .semantics { contentDescription = "Conversation subtitles" },
        ) {
            if (recent.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    recent.forEachIndexed { index, line ->
                        val fromNewest = recent.lastIndex - index
                        val alpha = when (fromNewest) {
                            0 -> 1f
                            1 -> 0.72f
                            else -> 0.48f
                        }
                        val who = if (line.who == SpeakerWho.YOU) "You" else "Jarvis"
                        val baseColor = if (line.cutOff) look.muted else look.text
                        Text(
                            text = "$who: ${line.text.trim()}",
                            style = if (fromNewest == 0) LivingType.body.copy(fontWeight = FontWeight.Medium) else LivingType.body,
                            color = baseColor.copy(alpha = alpha),
                            maxLines = if (fromNewest == 0) 3 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                val cannotWhy = (snapshot.state as? ConversationState.Cannot)?.why
                val statusText = when (val s = snapshot.state) {
                    ConversationState.Listening -> "Listening…"
                    ConversationState.Thinking -> "Thinking…"
                    ConversationState.Speaking -> "Speaking…"
                    is ConversationState.Cannot -> com.kbhatiya999.jarvis.domain.KeyError.plain(s.why).ifBlank { "Can't listen right now" }
                    ConversationState.Idle -> ""
                }
                Text(
                    text = statusText,
                    style = LivingType.body,
                    color = look.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (cannotWhy != null && com.kbhatiya999.jarvis.domain.KeyError.needsKeyScreen(cannotWhy)) {
                    LivingButtons {
                        LivingButton("API keys") { vm.open("accounts", vm.screen) }
                    }
                }
            }
        }
        }

        Spacer(Modifier.height(8.dp))
        NextStepCard(vm, host, fix = blocking?.let { b -> needsItems.firstOrNull { it.key == b.name }?.title }, onFix = { blocking?.let(::fixNeed) }, onLater = { later = true; asked.edit().putString("later_fix", today).apply() }, questions = queueView.needsAskingCount)

        }
        // the other things that need you, folded into one quiet line
        if (rest.isNotEmpty()) Text(
            if (showRest) "Hide" else rest.first().title + if (rest.size > 1) " and ${rest.size - 1} more" else "",
            style = LivingType.small,
            color = look.text,
            modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(look.card)
                .clickable(role = Role.Button) { showRest = !showRest }.padding(horizontal = 12.dp, vertical = 8.dp),
        )
        if (rest.isNotEmpty() && showRest) {
            Spacer(Modifier.height(10.dp))
            LivingCard(
                modifier = Modifier.widthIn(max = 520.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (rest.size == 1) "Needs you" else "Needs you · ${rest.size}",
                        style = LivingType.small.copy(fontWeight = FontWeight.Medium),
                        color = look.amber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    rest.forEach { item ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = item.title,
                                    style = LivingType.small.copy(fontWeight = FontWeight.Medium),
                                    color = look.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = item.detail,
                                    style = LivingType.small,
                                    color = look.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            LivingButton(item.actionLabel) {
                                when (item.kind) {
                                    NeedsYou.Kind.PERMISSION_OFF, NeedsYou.Kind.SETUP_UNFINISHED -> {
                                        val need = SetupGate.Need.entries.firstOrNull { it.name == item.key }
                                        if (need != null) fixNeed(need)
                                        else vm.open(item.route ?: "settings", "settings")
                                    }
                                    NeedsYou.Kind.MODEL_LIMIT -> vm.open("accounts", vm.screen)
                                    NeedsYou.Kind.QUESTION_WAITING, NeedsYou.Kind.HANDOVER_WAITING ->
                                        host.open(LivingRoute.Handover)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Keep content clear of the floating orb at the bottom right.
        Spacer(Modifier.height(4.dp)) // T76a the shell keeps the room for the circles
    }
    }
    // the one box: never scrolls away
    if (!REDRAW) LivingCard(modifier = Modifier.widthIn(max = 520.dp).padding(top = 8.dp)) { CoachBox(vm, host) } // T102 the bar holds the box
    }
}

private fun SetupGate.Need.isPermissionNeed(): Boolean = when (this) {
    SetupGate.Need.MICROPHONE,
    SetupGate.Need.NOTIFICATIONS,
    SetupGate.Need.NOTIFICATION_ACCESS,
    SetupGate.Need.ACCESSIBILITY,
    SetupGate.Need.BATTERY,
    -> true
    SetupGate.Need.GOOGLE_ASSISTANT,
    SetupGate.Need.GOOGLE_HOME,
    SetupGate.Need.GEMINI_HOME_LINK,
    SetupGate.Need.HEY_GOOGLE_ROUTINE,
    -> false
}

private fun SetupGate.Need.toStepRef(): NeedsYou.StepRef = NeedsYou.StepRef(
    key = name,
    title = title,
    why = why,
    actionLabel = needButtonLabel(this),
)

private fun needButtonLabel(need: SetupGate.Need): String = when (need) {
    SetupGate.Need.HEY_GOOGLE_ROUTINE -> "Set up"
    SetupGate.Need.GEMINI_HOME_LINK -> "Open"
    else -> "Turn on"
}

private fun openPlayStore(context: Context, pkg: String) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (_: Exception) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** T78a One short line by the time of day, a different one each day. */
private fun hello(): String {
    val c = java.util.Calendar.getInstance()
    val part = when (c.get(java.util.Calendar.HOUR_OF_DAY)) {
        in 5..11 -> "Good morning."
        in 12..16 -> "Good afternoon."
        in 17..21 -> "Good evening."
        else -> "Still up?"
    }
    val more = listOf("", "Good to see you.", "One thing at a time.", "Here is your day.", "Take it easy.", "Let's keep it simple.", "Glad you're here.")
    return "$part ${more[c.get(java.util.Calendar.DAY_OF_YEAR) % more.size]}".trim()
}
