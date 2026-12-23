package com.kbhatiya999.jarvis.living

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
import androidx.compose.runtime.mutableFloatStateOf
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

    val swipeThresholdPx = with(LocalDensity.current) { 64.dp.toPx() }
    var dragTotal by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(host) {
                detectVerticalDragGestures(
                    onDragStart = { dragTotal = 0f },
                    onDragCancel = { dragTotal = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        dragTotal += dragAmount
                        if (dragTotal <= -swipeThresholdPx) {
                            dragTotal = 0f
                            host.open(LivingRoute.Coach)
                        }
                    },
                )
            },
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.Start,
    ) {
        // Leave the upper portion open so the shared PersonaLayer reads large.
        Spacer(Modifier.weight(1f))

        // Subtitles from ConversationFeed: last 3 lines, newest brightest.
        val recent = snapshot.lines.filter { it.text.isNotBlank() }.takeLast(3)
        LivingCard(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .semantics { contentDescription = "Conversation subtitles" },
        ) {
            if (recent.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                val statusText = when (val s = snapshot.state) {
                    ConversationState.Listening -> "Listening…"
                    ConversationState.Thinking -> "Thinking…"
                    ConversationState.Speaking -> "Speaking…"
                    is ConversationState.Cannot -> s.why.ifBlank { "Can't listen right now" }
                    ConversationState.Idle -> "Tap the orb to talk"
                }
                Text(
                    text = statusText,
                    style = LivingType.body,
                    color = if (snapshot.state == ConversationState.Idle) look.muted else look.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 129/1.1 One compact "Needs you" list by the orb from existing signals, one step at a time.
        if (needsItems.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            LivingCard(
                modifier = Modifier.widthIn(max = 520.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (needsItems.size == 1) "Needs you" else "Needs you · ${needsItems.size}",
                        style = LivingType.small.copy(fontWeight = FontWeight.Medium),
                        color = look.amber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    needsItems.forEachIndexed { index, item ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                            LivingButton(item.actionLabel, primary = index == 0) {
                                when (item.kind) {
                                    NeedsYou.Kind.PERMISSION_OFF, NeedsYou.Kind.SETUP_UNFINISHED -> {
                                        val need = SetupGate.Need.entries.firstOrNull { it.name == item.key }
                                        if (need != null) fixNeed(need)
                                        else vm.open(item.route ?: "settings", "settings")
                                    }
                                    NeedsYou.Kind.MODEL_LIMIT -> vm.open("models", "settings")
                                    NeedsYou.Kind.QUESTION_WAITING, NeedsYou.Kind.HANDOVER_WAITING ->
                                        host.open(LivingRoute.Handover)
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        CoachBox(vm, host)
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LivingButton("Full talk") { host.open(LivingRoute.Coach) }
            LivingButton("Calendar") { host.open(LivingRoute.Calendar) }
        }

        // Keep content clear of the floating orb at the bottom right.
        Spacer(Modifier.height(ORB_LIFT + ORB + 12.dp))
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
