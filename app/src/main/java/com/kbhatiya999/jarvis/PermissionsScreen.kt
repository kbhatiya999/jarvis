package com.kbhatiya999.jarvis

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Text
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun openAppDetails(context: Context) {
    context.startActivity(
        Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

internal fun openNotificationSettings(context: Context) {
    val intent = Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        openAppDetails(context)
    }
}

internal fun openBatterySettings(context: Context) {
    try {
        context.startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        openAppDetails(context)
    }
}

internal fun openAccessibilitySettings(context: Context) {
    context.startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

internal fun areNotificationsEnabled(context: Context): Boolean =
    (Build.VERSION.SDK_INT < 33 || granted(context, Manifest.permission.POST_NOTIFICATIONS)) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

internal fun isBatteryUnrestricted(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

internal data class PermissionStatus(
    val microphone: Boolean,
    val notifications: Boolean,
    val batteryUnrestricted: Boolean,
    val notificationAccess: Boolean,
    val accessibility: Boolean,
) {
    val all: List<Boolean>
        get() = listOf(
            microphone,
            notifications,
            batteryUnrestricted,
            notificationAccess,
            accessibility,
        )

    val grantedCount: Int get() = all.count { it }
    val missingCount: Int get() = all.size - grantedCount
}

internal fun readPermissionStatus(context: Context, accessibilityOn: Boolean = GeminiAccountWatcher.isEnabled(context)): PermissionStatus = PermissionStatus(
    microphone = granted(context, Manifest.permission.RECORD_AUDIO),
    notifications = areNotificationsEnabled(context),
    batteryUnrestricted = isBatteryUnrestricted(context),
    notificationAccess = RoutineListener.hasAccess(context),
    accessibility = accessibilityOn,
)

@Composable
internal fun rememberPermissionStatus(): Pair<PermissionStatus, () -> Unit> {
    val context = LocalContext.current
    // 72/1.3 Observe live accessibility state instead of reading once on resume.
    val a11yOn = rememberA11yOn()
    var tick by remember { mutableLongStateOf(0L) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose {}
    }
    val status = remember(tick, a11yOn) { readPermissionStatus(context, accessibilityOn = a11yOn) }
    return status to { tick++ }
}

@Composable
internal fun permissionsSummary(): String {
    val (status, _) = rememberPermissionStatus()
    val total = status.all.size
    return if (status.missingCount == 0) "All $total required on · mic, alerts, battery, a11y"
    else "${status.grantedCount} of $total on · mic, notifications, battery, accessibility"
}

@Composable
internal fun PermissionsChip() {
    val (status, _) = rememberPermissionStatus()
    Chip(if (status.missingCount == 0) "All on" else "${status.missingCount} off", if (status.missingCount == 0) ChipKind.Ok else ChipKind.Warn)
}

/** Unified view of every Android permission, special access, and Accessibility service Jarvis uses (`route: "permissions"`). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionsScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val (status, refresh) = rememberPermissionStatus()
    val a11yUi = rememberA11yUi()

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
    // T88 one step at a time: what to tap on the phone's page, then a tick. "Later" leaves it until tomorrow.
    val kept = remember { context.getSharedPreferences("screens", Context.MODE_PRIVATE) }
    val today = java.time.LocalDate.now().toString()
    var later by remember { mutableStateOf(kept.getStringSet("later_perm_$today", emptySet()).orEmpty()) }
    class Step(val name: String, val on: Boolean, val how: String, val go: () -> Unit)
    val steps = listOf(
        Step("Microphone", status.microphone, "Tap Allow while using the app.") { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        Step("Notifications", status.notifications, "Tap Allow.") {
            if (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else openNotificationSettings(context)
        },
        Step("Battery", status.batteryUnrestricted, "Find Jarvis and choose Unrestricted, or Don't optimise.") { openBatterySettings(context) },
        Step("Notification access", status.notificationAccess, "Turn on Jarvis, then Allow.") { openNotificationAccess(context) },
        Step("Accessibility", status.accessibility, "Open Jarvis in the list and turn it on. If it is greyed out, use App info below first.") { openAccessibilitySettings(context) },
    )
    Page("Permissions", onBack = { vm.closeScreen() }) {
        val next = steps.firstOrNull { !it.on && it.name !in later }
        val done = steps.count { it.on }
        Block(tone = if (next != null) CardTone.Highlight else CardTone.Plain) {
            Text("$done of ${steps.size} done", fontSize = 14.sp)
            if (next == null) Text(if (done == steps.size) "✓ All on. That's done." else "✓ Done for today. The rest can wait.", fontSize = 17.sp)
            else {
                Text(next.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(next.how, fontSize = 15.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("Open", ButtonKind.Open, compact = true) { next.go() }
                    AppButton("Later", ButtonKind.Text, compact = true) {
                        later = later + next.name
                        kept.edit().putStringSet("later_perm_$today", later).apply()
                    }
                }
            }
        }
        Group("All permissions") {
            PermissionRow(
                title = "Microphone",
                detail = "Lets you talk to Jarvis and use voice wake",
                on = status.microphone,
                onClick = {
                    if (status.microphone) openAppDetails(context)
                    else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
            )
            PermissionRow(
                title = "Notifications",
                detail = "Shows alerts when Jarvis reaches out or runs Active mode",
                on = status.notifications,
                onClick = {
                    if (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        openNotificationSettings(context)
                    }
                },
            )
            PermissionRow(
                title = "Show over other apps",
                detail = "The reminder card with your persona. Some payment apps object while this is on",
                on = ReminderCard.allowed(context),
                onClick = {
                    context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
            )
            PermissionRow(
                title = "Battery unrestricted",
                detail = "Keeps Active mode and wake listeners running in the background",
                on = status.batteryUnrestricted,
                onClick = { openBatterySettings(context) },
            )
            if (needsAutostart) {
                PermissionRow(
                    title = "Start after restart",
                    detail = "This phone's maker can stop apps after a restart. Allow autostart for Jarvis, or reminders may not ring",
                    on = false,
                    onClick = { openAppDetails(context) },
                )
            }
            PermissionRow(
                title = "Notification access",
                detail = "Lets the Hey Google routine notification wake Jarvis",
                on = status.notificationAccess,
                onClick = { openNotificationAccess(context) },
            )
            PermissionRow(
                title = "Accessibility — Jarvis",
                detail = when (a11yUi) {
                    is A11yUi.Pending -> "Turning off…"
                    A11yUi.StuckOn -> "Still on · Try again"
                    else -> "Active mode app wake, Gemini helper, and status indicator"
                },
                on = status.accessibility,
                last = true,
                onClick = { openAccessibilitySettings(context) },
            )
        }
        Block("Payment apps & quick toggle") {
            Hint("When Jarvis accessibility is on, a standing status-bar icon is shown. Turn on the \"Jarvis\" Accessibility shortcut or add the \"Jarvis accessibility\" Quick Settings tile to toggle it off fast before banking or payment apps.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(if (status.accessibility) "Manage in Accessibility" else "Turn on in Accessibility", ButtonKind.Open) { openAccessibilitySettings(context) }
                when (a11yUi) {
                    is A11yUi.Pending -> AppButton("Turning off…", ButtonKind.Secondary, enabled = false) {}
                    A11yUi.StuckOn -> AppButton("Still on · Try again", ButtonKind.Secondary) {
                        GeminiAccountWatcher.disable(context)
                    }
                    A11yUi.On -> AppButton("Turn off now", ButtonKind.Secondary) {
                        GeminiAccountWatcher.disable(context)
                    }
                    is A11yUi.Off -> Unit
                }
            }
        }
        Block("If a toggle is greyed out") {
            Hint("Android blocks Notification access and Accessibility toggles for apps installed outside the Play Store until you tap App info, ⋮, Allow restricted settings.")
            AppButton("App info", ButtonKind.Open) { openAppDetails(context) }
        }
    }
}

@Composable
private fun PermissionRow(title: String, detail: String, on: Boolean, last: Boolean = false, onClick: () -> Unit) {
    PrefRow(title, detail, onClick = onClick, last = last) {
        Chip(if (on) "On" else "Off", if (on) ChipKind.Ok else ChipKind.Warn)
    }
}

/** 144/1.1 Makers known to block apps from starting after a restart. There is no API to read the switch, so the row never shows as on. */
private val needsAutostart = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco", "oppo", "vivo", "realme", "oneplus", "huawei", "honor")
