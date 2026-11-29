package com.kbhatiya999.jarvis

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kbhatiya999.jarvis.core.RoutineTrigger

/** The words to type in Google Home: the automation's name, the "Hey Google" phrase and the notification text. */
private const val ROUTINE_PHRASE = RoutineTrigger.PHRASE

private val ROUTINE_STEPS = listOf(
    "Open the Google Home app and tap + › Automation.",
    "Name: paste the phrase below (only you see it).",
    "Starter › Hey Google › paste the same phrase. The routine then starts when you say \"Hey Google, hey Jarvis\".",
    "Actions › Notify › message: the same phrase. It must say \"Hey Jarvis\"; that is what Jarvis looks for. (A routine made earlier with \"Jarvis wake up\" keeps working.)",
    "Save. Then lock the phone and say \"Hey Google, hey Jarvis\".",
    "If Gemini keeps answering after Jarvis wakes, turn off its follow-up listening (\"Continued conversation\") in Gemini's settings, so only Jarvis carries on.",
    "Does not wake? Settings, Help, Self-check shows which part is not working.",
)

internal fun openNotificationAccess(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(AndroidSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, RoutineListener.component(context).flattenToString())
    } else {
        Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
    try { context.startActivity(intent) } catch (e: Exception) { context.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
}

/**
 * Advanced: wake Jarvis from the lock screen with "Hey Google, hey Jarvis". Google does the listening and runs a Google Home routine that sends the phone a notification;
 * Jarvis hides it and answers. It costs no battery. It needs Notification access, and a routine made once in Google Home.
 */
@Composable
fun RoutineScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(RoutineListener.hasAccess(context)) }
    LifecycleResumeEffect(Unit) { access = RoutineListener.hasAccess(context); onPauseOrDispose {} }
    Page("Google Home routine", onBack = { vm.closeScreen() }) {
        Text("Wake Jarvis, even on the lock screen, with “Hey Google, hey Jarvis”. Google does the listening and runs a routine that sends this phone a notification; Jarvis hides it and answers. It costs no battery.", color = Ui.Muted)
        Group {
            PrefRow("Notification access", if (access) "Allowed" else "Needed so Jarvis can see the routine's notification", onClick = { openNotificationAccess(context) }, last = true) {
                Chip(if (access) "Allowed" else "Allow", if (access) ChipKind.Ok else ChipKind.Warn)
            }
        }
        if (!access) {
            Row {
                Column(Modifier.weight(1f)) { Hint("Greyed out? Android blocks this for apps from outside the Play Store: App info, ⋮, Allow restricted settings, then try again.") }
                AppButton("App info", ButtonKind.Text) {
                    context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                }
            }
        }
        if (!ActiveModeService.running) Hint("Active mode is off, so the routine has nothing to wake: turn Active mode on first (Chat, the three dots).", Ui.Warn)
        CopyBlock("Phrase to paste in Google Home", ROUTINE_PHRASE, number = 1)
        SectionLabel("Make the routine, once")
        ROUTINE_STEPS.forEachIndexed { i, step -> Text("${i + 1}. $step", fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) }
    }
}
