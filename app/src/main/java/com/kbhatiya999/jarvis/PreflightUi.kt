package com.kbhatiya999.jarvis

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kbhatiya999.jarvis.core.memory.Preflight
import com.kbhatiya999.jarvis.core.memory.Preflight.Fix
import com.kbhatiya999.jarvis.core.memory.Preflight.Target
import com.kbhatiya999.jarvis.living.LocalLook

private tailrec fun Context.preflightActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.preflightActivity()
    else -> null
}

@Composable
internal fun rememberPreflightSnapshot(vm: JarvisViewModel): Pair<Preflight.Snapshot, () -> Unit> {
    val context = LocalContext.current
    val settings = vm.jarvis.memory.settings.live()
    var tick by remember { mutableLongStateOf(0L) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose {}
    }
    val wakeReady = vm.wakeModelReady
    val running = ActiveModeService.running
    val snap = remember(
        tick,
        wakeReady,
        running,
        settings.proactive,
        settings.handOffInBrowser,
        settings.geminiFillMode,
        settings.geminiSpeakForMe,
        settings.googleEmail,
        settings.connectorAdded,
        settings.skillAdded,
    ) {
        Preflight.Snapshot(
            micGranted = granted(context, Manifest.permission.RECORD_AUDIO),
            notificationsEnabled = areNotificationsEnabled(context),
            batteryUnrestricted = isBatteryUnrestricted(context),
            accessibilityEnabled = GeminiAccountWatcher.isEnabled(context),
            assistantDefault = JarvisAssistant.isDefault(context),
            wakeModelReady = wakeReady,
            activeRunning = vm.settings.activeEnabled && running,
            proactiveEnabled = settings.proactive,
            handOffInBrowser = settings.handOffInBrowser,
            geminiAppInstalled = GeminiHandOff.installed(context),
            fillMode = settings.geminiFillMode,
            speakForMe = settings.geminiSpeakForMe,
            hasGoogleEmail = settings.webEmail() != null,
            connectorAdded = settings.connectorAdded,
            skillAdded = settings.skillAdded,
        )
    }
    return snap to { tick++ }
}

private data class PendingPreflight(
    val target: Target,
    val autoApply: Boolean,
    val apply: () -> Unit,
)

internal class PreflightGate(
    val snapshot: Preflight.Snapshot,
    private val onGate: (Target, () -> Unit) -> Unit,
    private val onInspect: (Target) -> Unit,
) {
    fun checkAndApply(target: Target, apply: () -> Unit) {
        if (Preflight.hardMissing(target, snapshot).isEmpty()) apply()
        else onGate(target, apply)
    }

    fun inspect(target: Target) = onInspect(target)
}

@Composable
internal fun rememberPreflightGate(vm: JarvisViewModel): PreflightGate {
    val context = LocalContext.current
    val activity = remember(context) { context.preflightActivity() }
    val (snap, refresh) = rememberPreflightSnapshot(vm)
    var pending by remember { mutableStateOf<PendingPreflight?>(null) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        refresh()
        if (!ok && (activity == null || !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO))) {
            openAppDetails(context)
        }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        refresh()
        if (!ok && (activity == null || !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS))) {
            openNotificationSettings(context)
        }
    }

    LaunchedEffect(snap, pending) {
        val p = pending ?: return@LaunchedEffect
        if (p.autoApply && Preflight.hardMissing(p.target, snap).isEmpty()) {
            val action = p.apply
            pending = null
            action()
        } else if (!p.autoApply && Preflight.evaluate(p.target, snap).isEmpty()) {
            pending = null
        }
    }

    val gate = remember(snap) {
        PreflightGate(
            snapshot = snap,
            onGate = { target, apply -> pending = PendingPreflight(target, autoApply = true, apply = apply) },
            onInspect = { target -> pending = PendingPreflight(target, autoApply = false, apply = {}) },
        )
    }

    pending?.let { current ->
        PreflightDialog(
            vm = vm,
            target = current.target,
            snapshot = snap,
            autoApply = current.autoApply,
            onRequestMic = {
                if (!granted(context, Manifest.permission.RECORD_AUDIO)) micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                else openAppDetails(context)
            },
            onRequestNotifications = {
                if (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings(context)
                }
            },
            onRefresh = refresh,
            onDismiss = { pending = null },
        )
    }

    return gate
}

@Composable
private fun PreflightDialog(
    vm: JarvisViewModel,
    target: Target,
    snapshot: Preflight.Snapshot,
    autoApply: Boolean,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val look = LocalLook.current
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val items = Preflight.evaluate(target, snapshot)
    val hard = items.filter { it.hard }
    val soft = items.filterNot { it.hard }
    val allHardOk = hard.isEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = look.sheet,
        titleContentColor = look.text,
        textContentColor = look.text,
        title = {
            Text(if (autoApply) "Required before turning on ${target.title}" else "${target.title} requirements")
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hard.isNotEmpty()) {
                    Text("Missing required items:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = look.red)
                    hard.forEach { item ->
                        PreflightItemRow(
                            vm = vm,
                            item = item,
                            onRequestMic = onRequestMic,
                            onRequestNotifications = onRequestNotifications,
                            onFixApplied = {
                                when (item.fix) {
                                    Fix.ENABLE_TYPING -> settings.geminiFillMode = "type"
                                    Fix.ENABLE_SEND_OR_SPEAK -> settings.geminiFillMode = "send"
                                    Fix.DISABLE_SPEAK_FOR_ME -> settings.geminiSpeakForMe = false
                                    Fix.USE_GEMINI_APP -> settings.handOffInBrowser = false
                                    Fix.PROACTIVE -> { settings.proactive = true; memory.planNextWake() }
                                    Fix.ACTIVE_MODE -> {
                                        if (granted(context, Manifest.permission.RECORD_AUDIO) && areNotificationsEnabled(context)) {
                                            vm.settings.activeEnabled = true
                                            ActiveModeService.start(context)
                                        } else {
                                            onRequestMic()
                                        }
                                    }
                                    else -> Unit
                                }
                                onRefresh()
                            },
                            onNavigateAway = onDismiss,
                        )
                    }
                }
                if (soft.isNotEmpty()) {
                    Text("Recommended:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = look.amber)
                    soft.forEach { item ->
                        PreflightItemRow(
                            vm = vm,
                            item = item,
                            onRequestMic = onRequestMic,
                            onRequestNotifications = onRequestNotifications,
                            onFixApplied = {
                                when (item.fix) {
                                    Fix.PROACTIVE -> { settings.proactive = true; memory.planNextWake() }
                                    Fix.ACTIVE_MODE -> {
                                        if (granted(context, Manifest.permission.RECORD_AUDIO) && areNotificationsEnabled(context)) {
                                            vm.settings.activeEnabled = true
                                            ActiveModeService.start(context)
                                        } else {
                                            onRequestMic()
                                        }
                                    }
                                    else -> Unit
                                }
                                onRefresh()
                            },
                            onNavigateAway = onDismiss,
                        )
                    }
                }
                if (autoApply && !allHardOk) {
                    Text(
                        "Turns on automatically once all required items are ready.",
                        fontSize = 12.sp,
                        color = look.muted,
                    )
                }
                vm.wakeError?.let { Text(it, fontSize = 12.sp, color = look.red) }
            }
        },
        confirmButton = {
            AppButton(if (allHardOk) "Done" else "Cancel", if (allHardOk) ButtonKind.Done else ButtonKind.Text, onClick = onDismiss)
        },
    )
}

@Composable
private fun PreflightItemRow(
    vm: JarvisViewModel,
    item: Preflight.Item,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onFixApplied: () -> Unit,
    onNavigateAway: () -> Unit,
) {
    val look = LocalLook.current
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.fix.label, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = look.text)
            Text(item.detail, fontSize = 12.sp, color = look.muted)
        }
        when (item.fix) {
            Fix.MIC -> AppButton("Allow Mic", ButtonKind.Done, compact = true) { onRequestMic() }
            Fix.NOTIFICATIONS -> AppButton("Allow alerts", ButtonKind.Done, compact = true) { onRequestNotifications() }
            Fix.SPEECH_MODEL -> {
                val p = vm.wakeDownload
                if (p != null) {
                    Text("${(p * 100).toInt()}%", fontSize = 13.sp, color = look.go, fontWeight = FontWeight.SemiBold)
                } else {
                    AppButton("Download", ButtonKind.Done, compact = true) { vm.downloadModel() }
                }
            }
            Fix.BATTERY -> AppButton("Unrestrict battery", ButtonKind.Open, compact = true) { openBatterySettings(context) }
            Fix.ACCESSIBILITY -> AppButton("Accessibility", ButtonKind.Open, compact = true) { openAccessibilitySettings(context) }
            Fix.ASSISTANT -> AppButton("Assistant", ButtonKind.Open, compact = true) { openAssistantSettings(context) }
            Fix.GOOGLE_EMAIL -> AppButton("Set email", ButtonKind.Open, compact = true) { onNavigateAway(); vm.open("google-account", vm.screen) }
            Fix.GEMINI_CONNECTOR -> AppButton("Connector", ButtonKind.Open, compact = true) { onNavigateAway(); vm.open("gemini-connector", vm.screen) }
            Fix.GEMINI_SKILL -> AppButton("Skill", ButtonKind.Open, compact = true) { onNavigateAway(); vm.open("gemini-skill", vm.screen) }
            Fix.GEMINI_APP_INSTALL -> AppButton("Get Gemini", ButtonKind.Open, compact = true) {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${GeminiHandOff.GEMINI_PACKAGE}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Fix.ACTIVE_MODE -> AppButton("Enable Active", ButtonKind.Done, compact = true) { onFixApplied() }
            Fix.ENABLE_TYPING -> AppButton("Enable typing", ButtonKind.Done, compact = true) { onFixApplied() }
            Fix.ENABLE_SEND_OR_SPEAK -> AppButton("Use Type & send", ButtonKind.Done, compact = true) { onFixApplied() }
            Fix.DISABLE_SPEAK_FOR_ME -> AppButton("Turn off Live", ButtonKind.Done, compact = true) { onFixApplied() }
            Fix.USE_GEMINI_APP -> AppButton("Use Gemini app", ButtonKind.Done, compact = true) { onFixApplied() }
            Fix.PROACTIVE -> AppButton("Enable alerts", ButtonKind.Done, compact = true) { onFixApplied() }
        }
    }
}

/**
 * Inline warning drawn below a toggle that is currently turned ON while one or more prerequisites
 * are missing. Tapping Fix opens the pre-flight dialog listing every missing step.
 */
@Composable
internal fun PreflightInlineWarning(target: Target, gate: PreflightGate) {
    val look = LocalLook.current
    val items = Preflight.evaluate(target, gate.snapshot)
    if (items.isEmpty()) return
    val hard = items.filter { it.hard }
    val shown = if (hard.isNotEmpty()) hard else items
    val prefix = if (hard.isNotEmpty()) "Needs: " else "Recommended: "
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            prefix + shown.joinToString(", ") { it.fix.label },
            color = if (hard.isNotEmpty()) look.red else look.amber,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        AppButton("Fix", ButtonKind.Open, compact = true) { gate.inspect(target) }
    }
}
