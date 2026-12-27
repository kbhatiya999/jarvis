package com.kbhatiya999.jarvis

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kbhatiya999.jarvis.core.ActiveMode
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.memory.AskWindows
import com.kbhatiya999.jarvis.core.app.AppChoices
import com.kbhatiya999.jarvis.core.memory.Tuning
import com.kbhatiya999.jarvis.core.memory.Weekly
import com.kbhatiya999.jarvis.domain.CoachTurn
import com.kbhatiya999.jarvis.domain.LockedVoiceTrial
import com.kbhatiya999.jarvis.domain.PhoneAbilities
import com.kbhatiya999.jarvis.living.LocalLook

/** 12/3.1 The limits that are on, in a few words ("no limits" when none is): for the Settings summary. */
internal fun limitsLabel(settings: AppChoices, active: ActiveMode): String {
    val on = buildList {
        if (active.quietHours) add("quiet hours")
        if (active.cooldownSeconds > 0) add("wait ${active.cooldownSeconds / 60} min")
        if (settings.dailyCap > 0) add("${settings.dailyCap} a day")
        if (settings.speakBudget > 0) add("${settings.speakBudget} interruptions a day")
    }
    return if (on.isEmpty()) "no limits" else on.joinToString(", ")
}

/**
 * 24/4.1 When Jarvis speaks up (screen `jarvis`, also `active`): how it reaches you, when it may, how often, and where and when out loud. It was one long page with how a talk goes and how you wake it;
 * those are [TalkingScreen] now. The listening-mode and quiet switches are also in the chat bar; they are the same settings.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SpeakUpScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val context = LocalContext.current
    val shell = vm.jarvis.app.shell
    val settings = vm.jarvis.app.choices.live()
    val active = vm.jarvis.active
    val activeSwitch = rememberActiveSwitch(vm)
    val gate = rememberPreflightGate(vm)
    val clock = vm.jarvis.agent.clock
    var quietOn by remember { mutableStateOf(active.quietHours) }
    var quietRanges by remember { mutableStateOf(active.quietRanges) }
    var privateAloud by remember { mutableStateOf(active.privateAloud) }
    var reviewDay by remember { mutableStateOf(settings.reviewWeeklyDay) }
    var reviewHour by remember { mutableStateOf(settings.reviewWeeklyAtMin / 60) }

    // Minimal proactive & quiet-hours core; limits, ask windows, stats, and cooldowns live on CoachingLimitsScreen.
    Page("Quiet & voice", onBack = { vm.closeScreen() }) {
        // 110/2.1 the three merged choices come first: how much, where it may speak, and my day
        Group("How Jarvis behaves") {
            SettingRow("active-mode", vm)
            SettingRow("pace", vm)
            SettingRow("speak-aloud", vm)
            SettingRow("martin-voice", vm)
            SettingRow("my-day", vm, last = true)
        }

        Group("Reaching you") {
            GroupNote("Out loud needs Active mode (the icon in the chat bar, or Voice). With it off, Jarvis still looks around and plans, and a notification lets you answer.")
            GroupActions { QuietMenu(shell, settings, clock::describe) }
            PrefRow("Next look around", shell.nextWake.observe()?.let { clock.describe(it.at) } ?: if (settings.proactive) "Not armed yet" else "Jarvis waits until you ask", onClick = { vm.open("now", "jarvis") }, last = true) {
                AppButton("Test now", ButtonKind.Text) { ActiveModeService.test(context) }
            }
        }

        Group("Weekly review") {
            GroupDetail {
                Text("Weekly review day", color = look.text)
                PrefChoice(
                    listOf(1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat", 7 to "Sun"),
                    reviewDay,
                ) { reviewDay = it; settings.reviewWeeklyDay = it }
                Text("Weekly review time", color = look.text)
                HourPicker(reviewHour) { h ->
                    reviewHour = h
                    settings.reviewWeeklyAtMin = h * 60
                }
                Hint("Opens at the chosen day and hour (default Sunday 18:00) and waits until noon the next day.")
            }
        }

        Group("When it may talk") {
            GroupDetail {
                Text("Private things out loud", color = look.text)
                PrefChoice(listOf(ActiveMode.PRIVATE_HEADPHONES to "Headphones only", ActiveMode.PRIVATE_ALWAYS to "Always", ActiveMode.PRIVATE_NEVER to "Never"), privateAloud) { privateAloud = it; active.privateAloud = it }
                Hint("A talk about a private thing that stays off the speaker arrives as a notification that does not show what it is about.")
                Hint("If Jarvis cannot speak right now, it posts a notification. Do Not Disturb, silent mode and a ringing phone always hold it back.")
            }
        }

        Group("More about talking") {
            PrefRow("Voice", talkingSummary(vm), onClick = { vm.open("talking", "jarvis") })
            PrefRow("Google Home wake", "Hey Google routine wake & lock-screen setup, per Google account", onClick = { vm.open("routine", "jarvis") })
            PrefRow("Last 7 days and snapshots", "How Jarvis did, brief cooldowns, and reviews", onClick = { vm.open("coaching-limits", "jarvis") }, last = true)
        }
    }
}

/**
 * Secondary coaching-tuning screen (route: `coaching-limits`): last 7 days adherence, rate limits,
 * ask windows, brief cooldowns, and review/suggestion switches.
 */
@Composable
fun CoachingLimitsScreen(vm: JarvisViewModel) {
    val shell = vm.jarvis.app.shell
    val settings = vm.jarvis.app.choices.live()
    val clock = vm.jarvis.agent.clock
    var briefNote by remember { mutableStateOf<String?>(null) }
    val week = shell.weeklyReport()
    val weekLines = Weekly.lines(week)
    val adherence = shell.adherenceLines()
    val counted = "Counted from what Jarvis raised and how you answered. A kind of thing you rarely answer in a part of the day waits for the digest there; one you usually answer may speak. It needs ${Tuning.MIN_SAMPLE} answers before it changes anything."

    Page("Limits", onBack = { vm.closeScreen() }) {
        Group("Last 7 days") {
            weekLines.forEachIndexed { i, line -> PrefRow(line, last = i == weekLines.lastIndex) }
            if (adherence.isEmpty()) GroupNote(counted)
        }
        if (adherence.isNotEmpty()) Group("Routines") {
            adherence.forEachIndexed { i, line ->
                PrefRow(line, last = i == adherence.lastIndex)
            }
            GroupNote(counted)
        }

        val asks = shell.currentWorkingSet()?.askWindows
        Group("Ask windows") {
            val said = asks?.let { AskWindows.lines(it) }.orEmpty()
            if (said.isNotEmpty()) said.forEachIndexed { i, line ->
                PrefRow(line, "From what you said, kept in your memory", last = i == said.lastIndex)
            }
            else GroupNote("Nothing written in your memory yet. Tell Jarvis when it may ask (\"ask me between 9 and 11 on weekdays, two things at a time, three times a day\", or \"ask me about MongoDB on weekends\"); it is handed to Gemini, which keeps it. Until then these apply.")
            GroupNote("Outside the hours, Jarvis keeps things for the next window. Your own reminders and timers, and the morning and evening you switched on, are not held. A hard deadline due within a day may still reach you as a quiet notification, never aloud.")
        }

        Group("Horizon Snapshots") {
            com.kbhatiya999.jarvis.core.memory.Briefs.Kind.entries.forEachIndexed { idx, kind ->
                val lastRun = settings.briefLast(kind)
                PrefRow(
                    kind.title.replaceFirstChar { it.uppercase() },
                    (lastRun?.let { "Last run ${clock.describe(it.at)}" } ?: "Not run yet") + " · at most every ${com.kbhatiya999.jarvis.core.memory.Briefs.age(settings.briefCooldownMinutes(kind) * 60_000L)}",
                    last = idx == com.kbhatiya999.jarvis.core.memory.Briefs.Kind.entries.lastIndex,
                ) {
                    AppButton("Run now", ButtonKind.Secondary) { briefNote = "Running the ${kind.title}…"; vm.runBrief(kind) { briefNote = it } }
                }
            }
            briefNote?.let { GroupNote(it) }
            settings.briefRuns().firstOrNull()?.let { GroupNote("Last brief: " + it.line(clock::describe)) }
        }

        Group("Reviews") {
            GroupNote("Reviews are a card in Review and a line in the evening wrap, never a voice: the weekly one on Sunday evening, the monthly one from the first Sunday, the yearly one in the last week of December. Suggestions are cards and digest lines, never interruptions. An item you answer Not now twice is muted for ${com.kbhatiya999.jarvis.core.memory.Suggest.MUTE_DAYS} days.")
        }
    }
}

/**
 * 24/4.1 Talking & voice (screen `talking`): how a talk goes (how long it waits, cutting it off, the chimes, the names it listens for) and how you wake it by voice (the word "Jarvis", its battery
 * floor, the speech model, the App watcher); the Google Home routine is its own page one row under the listening mode (27/4.3). The listening mode is the first row. Recordings are in Privacy & data, one row away.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TalkingScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val context = LocalContext.current
    val active = vm.jarvis.active
    vm.jarvis.app.choices.live()
    // 72/1.3 Observe live accessibility state instead of reading once on resume.
    val watcherOn = rememberA11yOn()
    // 145/40.136 (V1): single abilities list drives mode text, speech model row, and trial readiness.
    val abilities = rememberPhoneAbilities(vm)
    val trialAbility = abilities.lockedTrial
    // 145/40.137 Slice 1: single "Coach speaks first" switch on Voice settings (ON by default).
    val coachRev = CoachVoiceRunner.revision
    val coachOn = remember(context, coachRev) { CoachVoiceRunner.isEnabled(context) }
    // 145/40.134 Trial T1 state & history (phone-only, reactive on revision bump).
    val trialRev = LockedVoiceTrialRunner.revision
    val armedAtMs = remember(context, trialRev) { LockedVoiceTrialRunner.armedPlannedAtMs(context) }
    val trialRuns = remember(context, trialRev) { LockedVoiceTrialRunner.loadRuns(context) }
    var trialOpen by remember { mutableStateOf(armedAtMs > 0L) }
    var trialNote by remember { mutableStateOf<String?>(null) }
    var pendingTrialDelay by remember { mutableStateOf<Long?>(null) }
    val trialMicLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val delay = pendingTrialDelay
        pendingTrialDelay = null
        PhoneAbilitiesController.bump()
        if (granted && delay != null) {
            val res = LockedVoiceTrialRunner.start(context, delay)
            trialNote = res.message
            if (res.ok) trialOpen = true
        } else if (!granted) {
            trialNote = "Allow the microphone first so the trial can listen."
        }
    }
    val trialNotifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        PhoneAbilitiesController.bump()
    }
    fun fixTrial() {
        when (trialAbility.fix) {
            PhoneAbilities.FixKind.ALLOW_MIC -> trialMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
            PhoneAbilities.FixKind.ALLOW_NOTIFICATIONS -> {
                if (android.os.Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) {
                    trialNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings(context)
                }
            }
            PhoneAbilities.FixKind.DOWNLOAD_MODEL,
            PhoneAbilities.FixKind.RETRY_MODEL -> PhoneAbilitiesController.startDownload(context, manual = true)
            PhoneAbilities.FixKind.TURN_OFF_PAYMENT -> PaymentSwitch.exit(context, restore = true)
            PhoneAbilities.FixKind.RAISE_VOLUME -> PhoneAbilitiesController.raiseMediaVolume(context)
            else -> Unit
        }
    }
    fun startTrial(delayMs: Long) {
        trialOpen = true
        if (!trialAbility.works) {
            trialNote = trialAbility.why
            return
        }
        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            val res = LockedVoiceTrialRunner.start(context, delayMs)
            trialNote = res.message
        } else {
            pendingTrialDelay = delayMs
            trialMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Page("Voice", onBack = { vm.closeScreen() }) {
        Group("Listening mode") {
            SettingRow("active-mode", vm)
            PrefSwitch(
                title = CoachTurn.SWITCH_TITLE,
                state = if (coachOn) CoachTurn.SWITCH_CAPTION_ON else CoachTurn.SWITCH_CAPTION_OFF,
                checked = coachOn,
            ) { on ->
                CoachVoiceRunner.setEnabled(context, on)
            }
            // 27/4.3 Its own page: a live checklist, the Google Home steps and the last wake attempts.
            val routineReady = SelfCheck.routineChecks(context).all { it.ok == true }
            PrefRow("Google Home wake", if (routineReady) "Set up on this phone: say “${com.kbhatiya999.jarvis.core.RoutineTrigger.spoken()}”, even locked" else "Needs a fix on this phone; also the routine in Google Home", onClick = { vm.open("routine", "talking") }, last = true) {
                Chip(if (routineReady) "Ready" else "Fix", if (routineReady) ChipKind.Ok else ChipKind.Warn)
            }
        }
        Group("How a talk goes") {
            PrefRow("Talk recordings", "Keep them or not, and delete them: in Privacy & data", onClick = { vm.open("privacy", "talking") }, last = true)
        }

        // ---- reaching it
        Group("Waking Jarvis by voice") {
            GroupNote("Offline, on the phone; nothing leaves it. It rests in quiet hours, and below 20% battery unless charging. Only the word “Jarvis” wakes it; after it, say anything.")
            PrefRow("Start talks from the background", if (watcherOn) "Jarvis accessibility is allowed" else "Needs Jarvis accessibility permission", onClick = { openAccessibilitySettings(context) }) {
                Chip(if (watcherOn) "Allowed" else "Allow", if (watcherOn) ChipKind.Ok else ChipKind.Warn)
            }
            val modelState = abilities.snapshot.speechModel
            val modelSummary = when (modelState) {
                is PhoneAbilities.SpeechModelState.Ready -> "On this phone (about 40 MB). Ready."
                is PhoneAbilities.SpeechModelState.Downloading -> "Getting my hearing (${modelState.percent}%)"
                is PhoneAbilities.SpeechModelState.LoadFailed -> "Failed to load: ${modelState.reason}"
                is PhoneAbilities.SpeechModelState.DownloadFailed -> "Download failed: ${modelState.reason}"
                is PhoneAbilities.SpeechModelState.Missing -> when (abilities.snapshot.network) {
                    PhoneAbilities.NetworkKind.WIFI -> "Missing (about 40 MB). Gets it on Wi-Fi."
                    PhoneAbilities.NetworkKind.MOBILE -> "Missing (about 40 MB). On mobile data — tap to download."
                    PhoneAbilities.NetworkKind.METERED_WIFI -> "Missing (about 40 MB). Metered Wi-Fi — tap to download."
                    PhoneAbilities.NetworkKind.NONE -> "Missing (about 40 MB). Connect to download."
                }
            }
            PrefRow("Speech model", modelSummary, last = true) {
                when (modelState) {
                    is PhoneAbilities.SpeechModelState.Downloading -> Text("${modelState.percent}%", color = look.go)
                    is PhoneAbilities.SpeechModelState.Ready -> Chip("Ready", ChipKind.Ok)
                    is PhoneAbilities.SpeechModelState.LoadFailed -> AppButton("Download again", ButtonKind.Primary) {
                        PhoneAbilitiesController.startDownload(context, manual = true)
                    }
                    is PhoneAbilities.SpeechModelState.DownloadFailed -> AppButton("Try again", ButtonKind.Primary) {
                        PhoneAbilitiesController.startDownload(context, manual = true)
                    }
                    is PhoneAbilities.SpeechModelState.Missing -> AppButton("Download", ButtonKind.Primary) {
                        PhoneAbilitiesController.startDownload(context, manual = true)
                    }
                }
            }
            if (modelState is PhoneAbilities.SpeechModelState.LoadFailed) {
                GroupNote("The speech file on this phone failed to load (${modelState.reason}).", look.red)
            } else if (modelState is PhoneAbilities.SpeechModelState.DownloadFailed) {
                GroupNote("Could not download the speech file: ${modelState.reason}", look.red)
            }
        }

        // 145/40.134 Trial T1: speak first and listen offline on a locked phone.
        Group("Trial") {
            PrefRow(
                LockedVoiceTrial.ROW_TITLE,
                when {
                    armedAtMs > 0L -> "Scheduled for ${LockedVoiceTrialRunner.formatClockTime(armedAtMs)}"
                    !trialAbility.works -> trialAbility.why
                    trialRuns.isNotEmpty() -> "Last run: ${trialRuns.first().outcome.label}"
                    else -> "Offline chime, question, and yes / no / later"
                },
                onClick = { trialOpen = !trialOpen },
                last = true,
            ) {
                if (armedAtMs > 0L) Chip("Armed", ChipKind.Ok)
                else if (!trialAbility.works) Chip("Not ready", ChipKind.Warn)
            }
        }
        if (trialOpen || armedAtMs > 0L) {
            Block {
                if (armedAtMs > 0L) {
                    Text(
                        LockedVoiceTrial.ARMED_INSTRUCTION,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = look.text,
                    )
                    Text(
                        "Scheduled for ${LockedVoiceTrialRunner.formatClockTime(armedAtMs)}. Keep media volume above 0.",
                        fontSize = 13.sp,
                        color = look.muted,
                    )
                    AppButton(LockedVoiceTrial.CANCEL_LABEL, ButtonKind.Secondary, compact = true) {
                        LockedVoiceTrialRunner.cancel(context)
                        trialNote = null
                    }
                } else {
                    Text(
                        "Offline, no network, no model call. Chimes, asks “Can you talk?” on media volume, and listens for yes, no, or later.",
                        fontSize = 13.sp,
                        color = look.muted,
                    )
                    if (!trialAbility.works) {
                        Text(
                            trialAbility.why,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (trialAbility.state == PhoneAbilities.AbilityState.BROKE) look.red else look.amber,
                        )
                        val fixLabel = trialAbility.fixLabel
                        if (fixLabel != null) {
                            AppButton(fixLabel, ButtonKind.Primary, compact = true) { fixTrial() }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppButton(LockedVoiceTrial.START_TWO_MIN_LABEL, ButtonKind.Primary, enabled = trialAbility.works, compact = true) {
                            startTrial(LockedVoiceTrial.TWO_MIN_MS)
                        }
                        AppButton(LockedVoiceTrial.START_ONE_HOUR_LABEL, ButtonKind.Secondary, enabled = trialAbility.works, compact = true) {
                            startTrial(LockedVoiceTrial.ONE_HOUR_MS)
                        }
                        AppButton(LockedVoiceTrial.CANCEL_LABEL, ButtonKind.Text, compact = true) {
                            trialOpen = false
                            trialNote = null
                        }
                    }
                }
                trialNote?.let { Text(it, fontSize = 13.sp, color = look.muted) }
                BlockDivider()
                Text("Past runs (this phone only)", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = look.text)
                if (trialRuns.isEmpty()) {
                    Text("No runs yet.", fontSize = 13.sp, color = look.muted)
                } else {
                    trialRuns.forEach { run ->
                        Text(
                            LockedVoiceTrial.formatRunLine(run, LockedVoiceTrialRunner::formatClockTime),
                            fontSize = 13.sp,
                            color = look.text,
                        )
                    }
                }
            }
        }
    }
}

/** An hour of the day, chosen from a menu ("11 pm", "midnight"). */
@Composable
internal fun HourPicker(hour: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AppButton(HourRange.hourLabel(hour), ButtonKind.Secondary) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (0..23).forEach { h -> DropdownMenuItem(text = { Text(HourRange.hourLabel(h)) }, onClick = { onPick(h); open = false }) }
        }
    }
}
