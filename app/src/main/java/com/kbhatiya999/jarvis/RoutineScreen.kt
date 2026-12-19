package com.kbhatiya999.jarvis

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kbhatiya999.jarvis.core.RoutineTrigger
import com.kbhatiya999.jarvis.core.RoutineWake
import com.kbhatiya999.jarvis.core.WakeOutcome
import com.kbhatiya999.jarvis.living.LocalLook
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
 * 27/4.3 Wake from a Home routine (screen `routine`, opened from Talking & voice under the listening mode): wake Jarvis, even on the lock screen, with "Hey Google, hey Jarvis". Google does the
 * listening and runs a Google Home routine that sends this phone a notification; Jarvis hides it and answers. It costs no battery. The page shows what the phone needs (live, each with the button
 * that fixes it), the Google Home steps with the words the listener matches (both from `RoutineTrigger`, never typed again here), and the last wake attempts.
 */
@Composable
fun RoutineScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val context = LocalContext.current
    val activeSwitch = rememberActiveSwitch(vm)
    var tick by remember { mutableLongStateOf(0L) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    LaunchedEffect(Unit) { while (true) { delay(1_000); tick++ } }
    val checks = remember(tick) { SelfCheck.routineChecks(context) }
    val log = remember(tick) { RoutineWakeStore.read(context) }
    val ready = checks.all { it.ok == true }
    val clock = remember { SimpleDateFormat("d MMM, HH:mm:ss", Locale.getDefault()) }

    Page("Google Home wake", onBack = { vm.closeScreen() }) {
        Group("What this phone needs") {
            GroupNote("Wake Jarvis, even on the lock screen, with “Hey Google, hey Jarvis”. Google does the listening and runs a routine that sends this phone a notification; Jarvis hides it and answers. It costs no battery.")
            checks.forEachIndexed { i, c ->
                val isActiveMode = c.title == "Active mode is running"
                PrefRow(c.title, c.detail, last = i == checks.lastIndex) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip(if (c.ok == true) "OK" else "Fix", if (c.ok == true) ChipKind.Ok else ChipKind.Bad)
                        if (c.ok != true) {
                            if (isActiveMode) AppButton("Turn on", ButtonKind.Done) { activeSwitch.set(true) }
                            else if (c.fix != null && c.fixLabel != null) AppButton("Open", ButtonKind.Open, onClick = c.fix)
                        }
                    }
                }
            }
            GroupNote(if (ready) "All set on this phone. If it still does not wake, the routine in Google Home is the part to check." else "Fix each red line; this list updates by itself when you come back.", if (ready) look.muted else look.amber)
            if (checks.first().ok == false) {
                GroupNote("Greyed out? Android blocks this for apps from outside the Play Store: App info, ⋮, Allow restricted settings, then try again.")
                GroupActions {
                    AppButton("App info", ButtonKind.Open) {
                        context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}")))
                    }
                }
            }
            GroupNote("Active mode has to be running before the routine fires: a reboot, an install or a force stop turns it off, and only opening Jarvis turns it on again.")
        }

        Block("Set it up in Google Home, once") {
            CopyBlock("Words to paste in Google Home", RoutineTrigger.PHRASE, number = 1)
            Hint(RoutineTrigger.listensFor())
        }
        // 35/2.4: the Google Home steps as a Playbook: one at a time, the first sentence on screen and the rest behind "Why?" (the words are RoutineTrigger.homeSteps).
        val homeTitles = listOf("Open Home", "Name it", "The starter", "The action", "Save", "Try it", "If Gemini answers")
        val home = RoutineTrigger.homeSteps()
        Playbook(
            home.mapIndexed { i, t -> sentenceSplit(t).let { (line, more) -> PlaybookStep(homeTitles.getOrElse(i) { "Step ${i + 1}" }, line, more) } },
            key = "routine-home", finishLabel = "",
        )

        Group("Last wake attempts") {
            if (log.isEmpty()) GroupNote("None yet. When the routine runs, each notification Jarvis sees from Google Home, the Google app or Gemini is listed here: when, from which app, and what came of it.")
            log.forEachIndexed { i, a ->
                val good = a.outcome == WakeOutcome.WOKE
                PrefRow(
                    a.outcome.label + if (a.count > 1) " (×${a.count})" else "",
                    listOf(clock.format(Date(a.atMs)), RoutineWake.sourceName(a.packageName), a.detail.ifBlank { null }).filterNotNull().joinToString(" · "),
                    last = i == log.lastIndex,
                ) { Chip(if (good) "Woke" else "No", if (good) ChipKind.Ok else if (a.outcome == WakeOutcome.NO_MATCH) ChipKind.Neutral else ChipKind.Warn) }
            }
            if (log.isNotEmpty()) GroupActions { AppButton("Clear this list", ButtonKind.Text) { RoutineWakeStore.clear(context); tick++ } }
            GroupNote("The list holds the last 20 attempts and never the notification's text. Settings › Advanced & diagnostics › Self-check has the rest of the wake checks.")
        }
    }
}
