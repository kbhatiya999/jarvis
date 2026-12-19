package com.kbhatiya999.jarvis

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

internal fun openAssistantSettings(context: Context) {
    try {
        context.startActivity(Intent(AndroidSettings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        try {
            context.startActivity(Intent(AndroidSettings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            context.startActivity(Intent(AndroidSettings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

private fun isAssistantRoleHeld(context: Context): Boolean {
    val roleHeld = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        try {
            context.getSystemService(android.app.role.RoleManager::class.java)
                ?.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT) == true
        } catch (_: Exception) {
            false
        }
    } else {
        false
    }
    return roleHeld || JarvisAssistant.isDefault(context)
}

internal fun openAccessibilitySettings(context: Context) {
    context.startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

// 72/1.7 Opens system "Display over other apps" settings for this package.
internal fun openOverlaySettings(context: Context) {
    val intent = Intent(
        AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        openAppDetails(context)
    }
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
    val defaultAssistant: Boolean,
    val notificationAccess: Boolean,
    val accessibility: Boolean,
    val overlay: Boolean = false,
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
    defaultAssistant = isAssistantRoleHeld(context),
    notificationAccess = RoutineListener.hasAccess(context),
    accessibility = accessibilityOn,
    overlay = AndroidSettings.canDrawOverlays(context),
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
    Page("Permissions", onBack = { vm.closeScreen() }) {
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
                title = "Battery unrestricted",
                detail = "Keeps Active mode and wake listeners running in the background",
                on = status.batteryUnrestricted,
                onClick = { openBatterySettings(context) },
            )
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
        Group("Optional") {
            PrefRow(
                "Default Digital Assistant",
                "Optional: enables lock-screen power-button wake without unlocking (replaces Gemini on power-button gesture).",
                onClick = { openAssistantSettings(context) },
                last = true,
            ) {
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Optional", ChipKind.Neutral)
                    Chip(if (status.defaultAssistant) "On" else "Off", if (status.defaultAssistant) ChipKind.Ok else ChipKind.Neutral)
                }
            }
            GroupActions {
                AppButton("Open Assistant Settings", ButtonKind.Open, compact = true) { openAssistantSettings(context) }
            }
            BlockDivider()
            // 72/1.7 Permanent Status dot row with On/Off chip and Allow action when missing.
            PrefRow(
                "Status dot",
                if (status.overlay) "Shows a corner dot with accessibility status."
                else "No dot. Using the notification instead.",
                onClick = { openOverlaySettings(context) },
                last = true,
            ) {
                androidx.compose.foundation.layout.Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Chip(if (status.overlay) "On" else "Off", if (status.overlay) ChipKind.Ok else ChipKind.Neutral)
                    if (!status.overlay) {
                        AppButton("Allow", ButtonKind.Done, compact = true) { openOverlaySettings(context) }
                    }
                }
            }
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
