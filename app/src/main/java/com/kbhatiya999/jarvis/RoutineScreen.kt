package com.kbhatiya999.jarvis

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kbhatiya999.jarvis.core.RoutineTrigger
import com.kbhatiya999.jarvis.core.RoutineWake
import com.kbhatiya999.jarvis.core.WakeCheck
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
 * Wake from a Google Home routine (screen `routine`, opened from Talking & voice under the listening mode): shows phone readiness as one line when ready or only the failing checks,
 * one setup action with a phrase copy row and collapsible manual steps, and a calm summary of recent wake attempts with the older list collapsed by default.
 * All wake phrases and manual steps come from `RoutineTrigger`, and attempt entries never include notification text.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoutineScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val context = LocalContext.current
    val activeSwitch = rememberActiveSwitch(vm)
    var tick by remember { mutableLongStateOf(0L) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    LaunchedEffect(Unit) { while (true) { delay(1_000); tick++ } }

    val checks = remember(tick) { SelfCheck.routineChecks(context) }
    val failingChecks = checks.filter { it.ok != true }
    val ready = failingChecks.isEmpty()
    val log = remember(tick) { RoutineWakeStore.read(context) }
    val everWoke = remember(tick) { RoutineWakeStore.everWoke(context) }
    val blocker = remember(tick) { GoogleHomeRoutineSetupAutomator.blocker(context) }
    val outcome = remember(tick) { GoogleHomeRoutineSetupAutomator.outcome }
    val lastScreen = remember(tick) { GoogleHomeRoutineSetupAutomator.lastScreen }
    val clock = remember { SimpleDateFormat("d MMM, HH:mm:ss", Locale.getDefault()) }

    val settings = vm.jarvis.memory.settings.live()
    val emails = settings.googleEmails()
    val routineIn = settings.routineAccounts()
    val homeAccount = remember(tick) { GoogleHomeRoutineSetupAutomator.homeAccount }
    val clockDay = remember { SimpleDateFormat("d MMM", Locale.getDefault()) }

    val isA11yBlocker = blocker == "Setup help needs Accessibility turned on."
    val otherBlocker = blocker != null && !isA11yBlocker

    var manualOpen by rememberSaveable { mutableStateOf(otherBlocker) }
    LaunchedEffect(otherBlocker) { if (otherBlocker) manualOpen = true }
    var olderOpen by rememberSaveable { mutableStateOf(false) }
    var phraseCopied by remember { mutableStateOf(false) }
    LaunchedEffect(phraseCopied) { if (phraseCopied) { delay(60_000); phraseCopied = false } }

    val homeTitles = remember { listOf("Open Home", "Name it", "The starter", "The action", "Save", "Try it", "If Gemini answers") }
    val homeSteps = remember { RoutineTrigger.homeSteps() }

    Page("Google Home wake", onBack = { vm.closeScreen() }) {
        if (ready) {
            Group {
                Text(
                    "Phone ready · ${checks.size} of ${checks.size}",
                    fontSize = 14.sp,
                    color = look.text,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        } else {
            Group {
                failingChecks.forEachIndexed { i, c ->
                    val isActiveMode = c.title == "Active mode is running"
                    PrefRow(c.title, c.detail, last = i == failingChecks.lastIndex) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip("Fix", ChipKind.Bad)
                            if (isActiveMode) AppButton("Turn on", ButtonKind.Done, modifier = Modifier.heightIn(min = 44.dp)) { activeSwitch.set(true) }
                            else if (c.fix != null && c.fixLabel != null) AppButton("Open", ButtonKind.Open, modifier = Modifier.heightIn(min = 44.dp), onClick = c.fix)
                        }
                    }
                }
                if (checks.first().ok == false) {
                    GroupNote("Greyed out? Android blocks this for apps from outside the Play Store: App info, ⋮, Allow restricted settings, then try again.")
                    GroupActions {
                        AppButton("App info", ButtonKind.Open, modifier = Modifier.heightIn(min = 44.dp)) {
                            context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
                        }
                    }
                }
            }
        }

        // 109/1.3 the routine lives in one Google account of Home, and only Gemini on that same account can run it: one row per account
        Block("Google accounts") {
            if (emails.isEmpty()) {
                Hint("Add the Google accounts you use with Gemini (Settings, Google accounts). The routine only works in the account it was made in, and Gemini must be on that one.")
            } else {
                Hint("The routine works only in the account it was made in. Set it up in each account you use with Gemini.")
                emails.forEachIndexed { i, e ->
                    if (i > 0) BlockDivider()
                    val since = routineIn[e]
                    val tested = WakeTest.results.firstOrNull { it.first == e }?.second
                    val testing = WakeTest.running && WakeTest.current == e
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(e, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = look.text)
                            Text(
                                when {
                                    testing -> "Testing through Gemini…"
                                    tested != null -> WakeCheck.line(tested)
                                    since != null -> "Routine set up ${clockDay.format(java.util.Date(since))}"
                                    else -> "No routine yet"
                                },
                                fontSize = 13.sp, color = look.muted,
                            )
                        }
                        when {
                            tested == WakeCheck.Verdict.WOKE -> Chip("Works", ChipKind.Ok)
                            since != null -> Chip("Set up", ChipKind.Ok)
                            else -> Chip("Not yet", ChipKind.Bad)
                        }
                    }
                }
            }
            if (homeAccount != null) Hint("Google Home was last seen on ${homeAccount}.")
        }

        Block {
            Text("Wake Jarvis with your voice", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = look.text)
            Text("Jarvis sets up a Google Home routine for you. One with the same name is replaced.", fontSize = 14.sp, color = look.muted)

            if (outcome == GoogleHomeRoutineSetupAutomator.Outcome.RUNNING) {
                Text("Setting it up in Google Home" + (GoogleHomeRoutineSetupAutomator.targetAccount?.let { " ($it" + (if (GoogleHomeRoutineSetupAutomator.queueLeft > 0) ", ${GoogleHomeRoutineSetupAutomator.queueLeft} more)" else ")") } ?: "") + "…", fontSize = 14.sp, color = look.text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("Cancel", ButtonKind.Text, modifier = Modifier.heightIn(min = 44.dp)) {
                        GoogleHomeRoutineSetupAutomator.cancel(context)
                        tick++
                    }
                }
            } else {
                when {
                    outcome == GoogleHomeRoutineSetupAutomator.Outcome.TIMED_OUT -> {
                        Text("That didn't work. Want to try later?", fontSize = 14.sp, color = look.text)
                    }
                    everWoke -> {
                        Text("It has woken Jarvis.", fontSize = 14.sp, color = look.text)
                    }
                    outcome == GoogleHomeRoutineSetupAutomator.Outcome.SAVED -> {
                        Text("Done. Now try it: lock the phone and say it.", fontSize = 14.sp, color = look.text)
                    }
                    outcome == GoogleHomeRoutineSetupAutomator.Outcome.UNSURE -> {
                        Text("Saved, but I could not confirm it. Say it once to check.", fontSize = 14.sp, color = look.text)
                    }
                }

                if (blocker == null || isA11yBlocker) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        when {
                            blocker == null && outcome == GoogleHomeRoutineSetupAutomator.Outcome.TIMED_OUT -> {
                                AppButton("Try again", ButtonKind.Secondary, compact = true, modifier = Modifier.heightIn(min = 44.dp)) {
                                    GoogleHomeRoutineSetupAutomator.startAll(context, emails)
                                    tick++
                                }
                                AppButton("Show me the steps", ButtonKind.Text, compact = true, modifier = Modifier.heightIn(min = 44.dp)) {
                                    manualOpen = true
                                }
                            }
                            blocker == null -> {
                                AppButton(if (emails.size > 1) "Set it up for all" else "Set it up", ButtonKind.Done, compact = true, modifier = Modifier.heightIn(min = 44.dp)) {
                                    GoogleHomeRoutineSetupAutomator.startAll(context, emails)
                                    tick++
                                }
                            }
                            isA11yBlocker -> {
                                AppButton("Turn on setup help", ButtonKind.Open, modifier = Modifier.heightIn(min = 44.dp)) {
                                    context.startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                                if (outcome == GoogleHomeRoutineSetupAutomator.Outcome.TIMED_OUT) {
                                    AppButton("Show me the steps", ButtonKind.Text, compact = true, modifier = Modifier.heightIn(min = 44.dp)) {
                                        manualOpen = true
                                    }
                                }
                            }
                        }
                    }
                }
                if (blocker != null) {
                    Hint(blocker)
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Say: ${RoutineTrigger.spoken()}", fontSize = 14.sp, color = look.text, modifier = Modifier.weight(1f))
                AppButton(
                    if (phraseCopied) "Copied ✓" else "Copy",
                    ButtonKind.Secondary,
                    compact = true,
                    modifier = Modifier.heightIn(min = 44.dp),
                ) {
                    copyText(context, RoutineTrigger.STARTER)
                    phraseCopied = true
                }
            }

            // 108/1.4 the end-to-end test: Gemini is asked to run the routine, and the wake log says whether Jarvis woke
            val testRunning = remember(tick) { WakeTest.poll(context); WakeTest.running }
            val testVerdict = remember(tick) { WakeTest.verdict }.takeIf { emails.isEmpty() }
            val testBlocker = remember(tick) { WakeTest.blocker(context) }
            if (testVerdict != null) Text(WakeCheck.line(testVerdict), fontSize = 14.sp, color = look.text)
            else Text("Test it: Jarvis asks Gemini to run the routine, and listens for the wake. This wakes Jarvis on purpose.", fontSize = 13.sp, color = look.muted)
            if (!testRunning && outcome != GoogleHomeRoutineSetupAutomator.Outcome.RUNNING) {
                AppButton(if (emails.size > 1) "Test all through Gemini" else "Test it through Gemini", ButtonKind.Secondary, enabled = testBlocker == null, compact = true, modifier = Modifier.heightIn(min = 44.dp)) {
                    WakeTest.start(context, emails)
                    tick++
                }
            }
            if (testBlocker != null && !isA11yBlocker) Hint(testBlocker)

            AppButton(
                if (manualOpen) "Manual steps ▴" else "Manual steps ▾",
                ButtonKind.Text,
                modifier = Modifier.heightIn(min = 44.dp),
            ) { manualOpen = !manualOpen }

        }

        // 108/1.2 the manual steps are the Playbook, one at a time, with no "Step n of N" line or bar; the words to paste sit in the steps that need them
        if (manualOpen) {
            Playbook(
                homeSteps.mapIndexed { n, t ->
                    sentenceSplit(t).let { (line, more) ->
                        PlaybookStep(homeTitles.getOrElse(n) { "Step ${n + 1}" }, line, more) {
                            when (n) {
                                1 -> CopyBlock("Name and starter", RoutineTrigger.STARTER, number = 1)
                                3 -> { CopyBlock("Message to send", RoutineTrigger.PHRASE, number = 2); Hint(RoutineTrigger.listensFor()) }
                            }
                        }
                    }
                },
                key = "routine-home", finishLabel = "", showProgress = false,
            )
        }

        Group("Last wake attempts") {
            if (log.isEmpty()) {
                GroupNote("No wake yet.")
            } else {
                val latestWoke = log.firstOrNull()?.outcome == WakeOutcome.WOKE
                val hasNoMatch = log.any { it.outcome == WakeOutcome.NO_MATCH }
                if (!latestWoke && hasNoMatch) {
                    Text(
                        "Google sent notifications that were not \"${RoutineTrigger.PHRASE}\". Some may be other alerts.",
                        fontSize = 14.sp,
                        color = look.text,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    GroupActions {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppButton(
                                if (phraseCopied) "Copied ✓" else "Copy message",
                                ButtonKind.Secondary,
                                compact = true,
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                copyText(context, RoutineTrigger.PHRASE)
                                phraseCopied = true
                            }
                            if (blocker == null) {
                                AppButton(
                                    "Set it up again",
                                    ButtonKind.Secondary,
                                    compact = true,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) {
                                    GoogleHomeRoutineSetupAutomator.startAll(context, emails)
                                    tick++
                                }
                            }
                        }
                    }
                }
                GroupActions {
                    AppButton(
                        if (olderOpen) "Older attempts ▴" else "Older attempts ▾",
                        ButtonKind.Text,
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) { olderOpen = !olderOpen }
                }
                if (olderOpen) {
                    log.forEachIndexed { i, a ->
                        val good = a.outcome == WakeOutcome.WOKE
                        PrefRow(
                            a.outcome.label + if (a.count > 1) " (×${a.count})" else "",
                            listOf(clock.format(Date(a.atMs)), RoutineWake.sourceName(a.packageName), a.detail.ifBlank { null }).filterNotNull().joinToString(" · "),
                            last = i == log.lastIndex,
                        ) {
                            Chip(if (good) "Woke" else "No", if (good) ChipKind.Ok else ChipKind.Neutral)
                        }
                    }
                    GroupActions {
                        AppButton("Clear this list", ButtonKind.Text, modifier = Modifier.heightIn(min = 44.dp)) {
                            RoutineWakeStore.clear(context)
                            tick++
                        }
                    }
                }
            }
        }
    }
}
