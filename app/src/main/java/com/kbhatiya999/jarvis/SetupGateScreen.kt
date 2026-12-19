package com.kbhatiya999.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.SetupGate

/** 104/1.1 The permissions that are off right now, by the rule in [SetupGate] (the flag is `MemorySettings.setupGate`). */
internal fun setupGateMissing(context: Context, enabled: Boolean, geminiHomeConfirmed: Boolean, s: PermissionStatus): List<SetupGate.Need> =
    SetupGate.missing(enabled, SetupGate.Facts(
        microphone = s.microphone, notifications = s.notifications, notificationAccess = s.notificationAccess, accessibility = s.accessibility, battery = s.batteryUnrestricted,
        assistantApp = SelfCheck.assistantAppInstalled(context), homeApp = SelfCheck.homeAppInstalled(context), geminiHomeConfirmed = geminiHomeConfirmed,
        routineWoke = RoutineWakeStore.everWoke(context),
    ))

private fun openStorePage(context: Context, pkg: String) {
    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: Exception) { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** 104/1.1 "Finish setup": stands in front of the app while a required permission is off. Each row opens the page that grants it; the page goes by itself when all are on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SetupGateScreen(missing: List<SetupGate.Need>, refresh: () -> Unit, openRoutine: () -> Unit, confirmGeminiHome: () -> Unit, onSkip: () -> Unit) {
    val context = LocalContext.current
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    fun grant(need: SetupGate.Need) = when (need) {
        SetupGate.Need.MICROPHONE -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        SetupGate.Need.NOTIFICATIONS ->
            if (android.os.Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else openNotificationSettings(context)
        SetupGate.Need.NOTIFICATION_ACCESS -> openNotificationAccess(context)
        SetupGate.Need.ACCESSIBILITY -> openAccessibilitySettings(context)
        SetupGate.Need.BATTERY -> openBatterySettings(context)
        SetupGate.Need.GOOGLE_ASSISTANT -> openStorePage(context, "com.google.android.apps.bard")
        SetupGate.Need.GOOGLE_HOME -> openStorePage(context, "com.google.android.apps.chromecast.app")
        SetupGate.Need.GEMINI_HOME_LINK -> context.packageManager.getLaunchIntentForPackage("com.google.android.apps.bard")?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } ?: openStorePage(context, "com.google.android.apps.bard")
        SetupGate.Need.HEY_GOOGLE_ROUTINE -> openRoutine()
    }
    Page("Finish setup", onBack = null) {
        Block("${missing.size} to turn on") {
            Hint("Jarvis does not work properly until these are done. Tap each one, finish it, and come back: this page goes away by itself.")
        }
        Group("Still off") {
            missing.forEachIndexed { i, need ->
                PrefRow(need.title, need.why, onClick = { grant(need) }, last = i == missing.lastIndex) {
                    if (need == SetupGate.Need.GEMINI_HOME_LINK) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AppButton("Gemini settings", ButtonKind.Open, compact = true) { grant(need) }
                            AppButton("Done", ButtonKind.Done, compact = true) { confirmGeminiHome() }
                        }
                    } else AppButton(if (need == SetupGate.Need.HEY_GOOGLE_ROUTINE) "Set up" else "Turn on", ButtonKind.Done, compact = true) { grant(need) }
                }
            }
        }
        if (missing.any { it == SetupGate.Need.NOTIFICATION_ACCESS || it == SetupGate.Need.ACCESSIBILITY }) {
            Block("If a toggle is greyed out") {
                Hint("Android blocks Notification access and Accessibility for apps installed outside the Play Store until you tap App info, the three-dot menu, Allow restricted settings.")
                AppButton("App info", ButtonKind.Open) { openAppDetails(context) }
            }
        }
        Block {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Skip for now", ButtonKind.Text, compact = true) { onSkip() }
            }
            Hint("Skipping lasts until Jarvis is closed; the page comes back next time.")
        }
    }
}
