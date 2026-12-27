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
import androidx.compose.runtime.LaunchedEffect
import com.kbhatiya999.jarvis.ActiveModeService
import com.kbhatiya999.jarvis.GeminiTalkController
import com.kbhatiya999.jarvis.GeminiTalkStore
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.PhoneAbilitiesController
import com.kbhatiya999.jarvis.PhoneFaint
import com.kbhatiya999.jarvis.core.ConversationFeed
import com.kbhatiya999.jarvis.core.ConversationState
import com.kbhatiya999.jarvis.core.SetupGate
import com.kbhatiya999.jarvis.core.SpeakerWho
import com.kbhatiya999.jarvis.domain.DistressCheck
import com.kbhatiya999.jarvis.domain.Faint
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.domain.NeedsYou
import com.kbhatiya999.jarvis.domain.PhoneAbilities
import com.kbhatiya999.jarvis.domain.ReminderAsk
import com.kbhatiya999.jarvis.granted
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.observe
import com.kbhatiya999.jarvis.openAccessibilitySettings
import com.kbhatiya999.jarvis.openBatterySettings
import com.kbhatiya999.jarvis.openNotificationAccess
import com.kbhatiya999.jarvis.openNotificationSettings
import com.kbhatiya999.jarvis.rememberPermissionStatus
import com.kbhatiya999.jarvis.rememberPhoneAbilities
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
        val context = LocalContext.current
        val look = LocalLook.current
        val firstPieceOn = FirstPiece.on(context)
        Box(modifier.fillMaxSize().padding(top = 48.dp, start = 4.dp, end = 4.dp), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(look.card).livingOutline(look.line, RoundedCornerShape(20.dp)).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    com.kbhatiya999.jarvis.core.PaymentMode.stoppedLine(firstPieceOn),
                    style = LivingType.body,
                    color = look.text,
                )
                LivingButton(com.kbhatiya999.jarvis.core.PaymentMode.START_AGAIN, primary = true) {
                    com.kbhatiya999.jarvis.PaymentSwitch.exit(context, restore = true)
                }
            }
        }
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
    val memSettings = vm.jarvis.memory.settings.live()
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
    val talkRev = GeminiTalkStore.revision.observe()
    val faintRev = PhoneFaint.revision.observe()
    val nowMs = System.currentTimeMillis()
    val today = java.time.LocalDate.now().toString()
    val asked = remember { context.getSharedPreferences("screens", android.content.Context.MODE_PRIVATE) }
    var later by remember { mutableStateOf(asked.getString("later_fix", null) == today) }
    val blocking = permissionNeeds.firstOrNull { it == SetupGate.Need.NOTIFICATIONS }.takeUnless { later }

    val memoryLinkState = GeminiTalk.memoryLinkState(
        hasSavedConfig = settings.hasSavedMemoryConfig,
        configured = settings.neo4jConfigured,
    )
    val memoryNotReady = memoryLinkState != GeminiTalk.MemoryLinkState.SIGNED_IN
    LaunchedEffect(memoryNotReady) {
        GeminiTalkStore.onMemorySignedOutObserved(context, memoryNotReady)
    }

    val pendingTalk = remember(talkRev) { GeminiTalkStore.pending(context) }
    val pendingVerdict = remember(talkRev, faintRev, pendingTalk) { GeminiTalkController.verdict(context) }
    val canReadMemory = remember(settings.neo4jConfigured, talkRev) {
        GeminiTalkController.checkAbility(context) == GeminiTalk.CheckAbility.CAN_CHECK
    }
    val dataStamp = LocalDataStamp.current
    val timedItems = vm.jarvis.agent.timedReminders.items.observe()
    val timedReminderTexts = remember(dataStamp, timedItems, talkRev, faintRev, pendingTalk.attemptId) {
        vm.jarvis.agent.timedReminders.pending().map { it.text }
    }
    val stillToDo = remember(timedItems, nowMs / 60_000L, com.kbhatiya999.jarvis.TurnBookBox.revision) {
        // 148/3.1 an item put off leaves this card; a reminder typed on its own stays, so it can be found
        val holds = com.kbhatiya999.jarvis.TurnBookBox.holds(context)
        val today = java.time.LocalDateTime.now().let {
            com.kbhatiya999.jarvis.domain.ItemMoment.effectiveDayIso(it.toLocalDate().toString(), it.hour)
        }
        fun shown(r: com.kbhatiya999.jarvis.core.agent.TimedReminders.Reminder): Boolean {
            // 148/8.2 let go by a yes: typed ones leave this card too
            if (com.kbhatiya999.jarvis.TurnBookBox.letGo(context, r, holds)) return false
            val hold = r.aboutId?.let(holds::get) ?: return true
            // 148/4.1 "done" answers what had rung by then, not a later ring
            val doneAt = hold.doneAtMs
            if (doneAt != null) return today > hold.untilIso || r.at > doneAt
            return today > hold.untilIso || hold.dayIso == today
        }
        val all = vm.jarvis.agent.timedReminders.unanswered(nowMs)
        all.copy(recent = all.recent.filter(::shown), older = all.older.filter(::shown))
    }
    val stillToDoRef = remember(stillToDo) {
        if (stillToDo.recent.isEmpty() && stillToDo.older.isEmpty()) {
            null
        } else {
            NeedsYou.StepRef(
                key = "still_to_do",
                title = "Still to do",
                why = "",
                actionLabel = "Done",
                canNotNow = false,
            )
        }
    }
    val reminderOffers = remember(talkRev, faintRev, nowMs / 60_000L, today, timedReminderTexts) {
        GeminiTalkController.eligibleReminderOffers(context, timedReminderTexts, nowMs, today)
    }
    val pendingAskForTalk = remember(talkRev, faintRev, pendingTalk.attemptId, timedReminderTexts) {
        GeminiTalkController.pendingAskForCurrentTalk(context, timedReminderTexts, nowMs)
    }
    val keptStillExists = remember(pendingTalk.keptItemId, faintRev) {
        val kid = pendingTalk.keptItemId
        kid == null || PhoneFaint.list(context).any { it.id == kid && it.state != Faint.State.NOT_DOING }
    }
    val wordsStillKept = pendingTalk.wordsKept && keptStillExists
    val hasKeptPlanForPending = pendingTalk.keptItemId != null && pendingTalk.keptInCard && keptStillExists
    val hasReminderSetForPending = remember(talkRev, faintRev, pendingTalk, nowMs / 60_000L) {
        GeminiTalkController.hasReminderSetForPending(context, pendingTalk, nowMs)
    }
    val routedToSaveNotice = remember(talkRev, faintRev, pendingTalk, nowMs / 60_000L) {
        GeminiTalkController.shouldRouteSaveNoticeForPending(context, pendingTalk, nowMs)
    }
    val setupAttempt = remember(talkRev) { GeminiTalkStore.saveNoticeSetupAttempt(context) }
    val setupStartedForTalk = pendingTalk.active && setupAttempt != null && setupAttempt == pendingTalk.attemptId
    val routeForSaveNotice = (routedToSaveNotice || setupStartedForTalk) &&
        pendingTalk.active &&
        (pendingVerdict.status == GeminiTalk.SaveStatus.CANNOT_CHECK ||
            pendingVerdict.status == GeminiTalk.SaveStatus.NOT_SAVED ||
            (setupStartedForTalk && pendingVerdict.status == GeminiTalk.SaveStatus.SAVED))
    val showW72SaveNotice = remember(routeForSaveNotice, talkRev, today) {
        routeForSaveNotice && GeminiTalkStore.shouldShowSaveNotice(context, today)
    }
    LaunchedEffect(showW72SaveNotice, today) {
        if (showW72SaveNotice) GeminiTalkStore.markSaveNoticeShown(context, today)
    }
    var confirmNotice by remember { mutableStateOf<GeminiTalkController.ConfirmResult?>(null) }

    val askWordsByKey = remember(reminderOffers) {
        buildMap {
            reminderOffers.ahead.forEach { put("ask:${it.id}", it.words) }
            reminderOffers.passed.forEach { put("ask_passed:${it.id}", it.words) }
        }
    }
    val askKeptItemIdsByKey = remember(reminderOffers) {
        buildMap {
            reminderOffers.passed.forEach { ask ->
                ask.keptItemId?.let { put("ask_passed:${ask.id}", it) }
            }
        }
    }
    val savedPlanIds = remember(faintRev) {
        PhoneFaint.list(context)
            .filter { KeptPlan.isCoachedSource(it.source) && it.state != Faint.State.NOT_DOING }
            .map { it.id }
            .toSet()
    }

    val aheadRefs = reminderOffers.ahead.map { ask ->
        val isFuture = ask.dueMs?.let { it > nowMs } == true
        NeedsYou.StepRef(
            key = "ask:${ask.id}",
            title = ReminderAsk.TITLE_AHEAD,
            why = ReminderAsk.displayName(ask.words),
            actionLabel = if (isFuture) ReminderAsk.ACTION_REMIND else ReminderAsk.ACTION_PICK_TIME,
            secondaryActions = listOf(ReminderAsk.ACTION_NO),
            canNotNow = ReminderAsk.canSnoozeNow(ask, nowMs),
            extraNote = listOfNotNull(
                ask.dateLabel,
                if (ask.dueMs != null) KeptPlan.NOT_ON_CALENDAR else null,
            ).joinToString(" \u00b7 ").ifBlank { null },
        )
    }

    val saveUnconfirmedRef = remember(pendingTalk, pendingVerdict, pendingAskForTalk, canReadMemory, wordsStillKept, hasKeptPlanForPending, routedToSaveNotice, setupStartedForTalk, Redraw.openKeepForPending, talkRev, today) {
        val showInCard = pendingTalk.active &&
            (pendingVerdict.status == GeminiTalk.SaveStatus.CANNOT_CHECK || pendingVerdict.status == GeminiTalk.SaveStatus.NOT_SAVED) &&
            !hasKeptPlanForPending &&
            !routedToSaveNotice &&
            !setupStartedForTalk &&
            !Redraw.openKeepForPending &&
            !GeminiTalkStore.isNeedsYouSnoozed(context, "save_unconfirmed", today)
        if (!showInCard) {
            null
        } else {
            val cantTellAct = GeminiTalk.cantTellAction(
                status = pendingVerdict.status,
                canReadMemory = canReadMemory,
                reminderAsked = pendingAskForTalk != null,
            )
            val actionLabel = when {
                cantTellAct != null -> GeminiTalk.cantTellActionLabel(cantTellAct)
                pendingVerdict.offerOtherChannel == GeminiTalk.Channel.WEB -> "Try Gemini web"
                else -> "Keep on phone"
            }
            val extra = when (cantTellAct) {
                GeminiTalk.CantTellAction.OPEN_GEMINI -> GeminiTalk.cantTellLookForLine(pendingTalk.words)
                GeminiTalk.CantTellAction.REMIND_ANYWAY -> pendingAskForTalk?.dateLabel?.let { "Ask time: $it" }
                else -> null
            }
            NeedsYou.StepRef(
                key = "save_unconfirmed",
                title = pendingVerdict.headline.ifBlank { GeminiTalk.VERDICT_CANT_TELL },
                why = pendingVerdict.detail.orEmpty(),
                actionLabel = actionLabel,
                canNotNow = true,
                extraNote = extra,
            )
        }
    }

    val askKeptIds = remember(reminderOffers) {
        (reminderOffers.ahead.mapNotNull { it.keptItemId } + reminderOffers.passed.mapNotNull { it.keptItemId }).toSet()
    }
    val didNotRingItems = remember(talkRev, savedPlanIds, nowMs / 60_000L, askKeptIds) {
        GeminiTalkController.passedCoachItems(context, nowMs, excludeIds = askKeptIds, savedPlanIds = savedPlanIds)
    }
    val didNotRingByKey = remember(didNotRingItems) {
        didNotRingItems.associateBy { "coach_missed:${it.id}" }
    }
    val passedRefs = reminderOffers.passed.map { ask ->
        NeedsYou.StepRef(
            key = "ask_passed:${ask.id}",
            title = ReminderAsk.TITLE_PASSED,
            why = listOfNotNull(ReminderAsk.displayName(ask.words), ask.dateLabel).joinToString(" \u00b7 "),
            actionLabel = ReminderAsk.ACTION_NEW_TIME,
            secondaryActions = listOf(ReminderAsk.ACTION_DONE, ReminderAsk.ACTION_DROP),
            canNotNow = false,
        )
    } + didNotRingItems.map { item ->
        val wasFired = item.preNudgeSent
        val whenText = when {
            wasFired -> formatWasLabel(item.billLastRangAtMs ?: item.preNudgeAtMs ?: item.dueMs ?: nowMs, nowMs)
            item.armError != null -> calmCoachError(item.armError)
            else -> "Did not ring (${PhoneFaint.formatDateLabel(item.preNudgeAtMs ?: item.dueMs ?: nowMs)})"
        }
        NeedsYou.StepRef(
            key = "coach_missed:${item.id}",
            title = if (wasFired) "Still to do" else ReminderAsk.TITLE_PASSED,
            why = "${ReminderAsk.displayName(item.title)} \u00b7 $whenText",
            actionLabel = ReminderAsk.ACTION_NEW_TIME,
            secondaryActions = listOf(ReminderAsk.ACTION_DONE, ReminderAsk.ACTION_DROP),
            canNotNow = false,
        )
    }

    // Blocker 4: Future items with armError show as plain "Can't alert you" with Fix, never Done/Drop.
    val cantAlertRefs = remember(talkRev, nowMs / 60_000L, today) {
        GeminiTalkController.cantAlertCoachItems(context, nowMs)
            .filterNot { GeminiTalkStore.isNeedsYouSnoozed(context, "cant_alert:${it.id}", today) }
            .map { item ->
                NeedsYou.StepRef(
                    key = "cant_alert:${item.id}",
                    title = "Can't alert you",
                    why = "${ReminderAsk.displayName(item.title)} \u00b7 ${calmCoachError(item.armError)}",
                    actionLabel = "Fix",
                    canNotNow = true,
                )
            }
    }

    // 145/40.141 Replaced by the non-dismissible MemorySignedOutBanner pinned at the top of every screen.
    val showMemoryNotice = false
    val memoryNoticeRef: NeedsYou.StepRef? = null

    val unsnoozedPermissions = permissionNeeds
        .filter { it != blocking }
        .map { it.toStepRef().copy(canNotNow = true) }
        .filterNot { GeminiTalkStore.isNeedsYouSnoozed(context, it.key, today) }
    val unsnoozedSetup = (
        setupNeeds.map { it.toStepRef().copy(canNotNow = true) } + queueView.authIssues.map {
            NeedsYou.StepRef(
                key = "auth:${it.stepId}",
                title = it.line,
                why = "Setup step needs attention again.",
                actionLabel = "Fix",
                route = it.route ?: "settings",
                canNotNow = true,
            )
        }
        ).filterNot { GeminiTalkStore.isNeedsYouSnoozed(context, it.key, today) }

    val modelLimitNow = System.currentTimeMillis() < settings.geminiQuotaUntil &&
        !GeminiTalkStore.isNeedsYouSnoozed(context, "model_limit", today)
    val questionsNow = if (REDRAW && !GeminiTalkStore.isNeedsYouSnoozed(context, "question_waiting", today)) {
        queueView.needsAskingCount
    } else 0
    val handoverNow = if (!GeminiTalkStore.isNeedsYouSnoozed(context, "handover_waiting", today)) {
        queueView.count
    } else 0

    val needsItems = NeedsYou.decide(
        NeedsYou.Signals(
            remindersAhead = aheadRefs,
            stillToDo = stillToDoRef,
            stillToDoRecent = stillToDo.recent.isNotEmpty(),
            saveUnconfirmed = saveUnconfirmedRef,
            remindersPassed = passedRefs,
            cantAlert = cantAlertRefs,
            permissionsOff = unsnoozedPermissions,
            setupUnfinished = unsnoozedSetup,
            queueWaitingCount = handoverNow,
            needsAskingCount = questionsNow,
            modelLimitReached = modelLimitNow,
            memoryNotice = memoryNoticeRef,
        ),
    )

    // W65: Silent during an active talk or distress.
    // 145/40.116 Also pause coaching nudges/cards for 24 h after "Not now" / Back on the heavy-moment screen.
    val heavyRev = com.kbhatiya999.jarvis.HeavyMomentStore.revision
    val heavyPaused = remember(heavyRev, nowMs / 60_000L) {
        com.kbhatiya999.jarvis.HeavyMomentStore.isCoachingPaused(context, nowMs)
    }
    val inDistress = snapshot.lines.takeLast(3).any { DistressCheck.isHeavy(it.text) } ||
        DistressCheck.isHeavy(Redraw.draftWords)
    val suppressNeedsYou = snapshot.active || inDistress || heavyPaused

    val trustedCardDone = remember(heavyRev) { com.kbhatiya999.jarvis.HeavyMomentStore.isTrustedCardDone(context) }
    val showTrustedCard = com.kbhatiya999.jarvis.domain.HeavyMoment.shouldShowTrustedCard(
        alreadyHandled = trustedCardDone,
        paymentMode = payment,
        locked = locked,
        inTalk = snapshot.active,
        inDistress = inDistress,
        paused = heavyPaused,
    )
    val trustedPhonePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            com.kbhatiya999.jarvis.HeavyMomentStore.readPickedPhone(context, result.data?.data)?.let { person ->
                com.kbhatiya999.jarvis.HeavyMomentStore.saveTrustedPerson(context, person)
            }
        }
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        gateRefresh()
        PhoneAbilitiesController.bump()
        if (ok && vm.settings.activeEnabled && !payment && !ActiveModeService.running) {
            ActiveModeService.start(context)
            PhoneAbilitiesController.onModeEnabled(context)
        }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        gateRefresh()
        PhoneAbilitiesController.bump()
    }
    val abilities = rememberPhoneAbilities(vm)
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

    // T77 only a missing notification permission stops your own things from reaching you; the rest waits in NeedsYouCard.
    // T87 "Later" puts it off until tomorrow, never an hour.
    val blockingTitle = blocking?.title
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
        // 145/40.136 (V1): Honest hearing line on Home when it cannot hear; nothing extra when all is well.
        val hearNotice = PhoneAbilitiesController.lastNotice
        if (!suppressNeedsYou && abilities.showHomeHearBanner) {
            val hear = abilities.hearName
            val downloading = abilities.snapshot.speechModel as? PhoneAbilities.SpeechModelState.Downloading
            LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (downloading != null) "Getting my hearing \u00b7 ${downloading.percent}%" else PhoneAbilities.SAY_CANT_HEAR_PREFIX,
                        style = LivingType.body.copy(fontWeight = FontWeight.SemiBold),
                        color = if (hear.state == PhoneAbilities.AbilityState.BROKE) look.red else look.amber,
                    )
                    Text(hear.why, style = LivingType.small, color = look.text)
                    val label = hear.fixLabel
                    if (label != null) {
                        LivingButtons {
                            LivingButton(label, primary = true) {
                                when (hear.fix) {
                                    PhoneAbilities.FixKind.ALLOW_MIC -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    PhoneAbilities.FixKind.ALLOW_NOTIFICATIONS -> {
                                        if (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) {
                                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            openNotificationSettings(context)
                                        }
                                    }
                                    PhoneAbilities.FixKind.DOWNLOAD_MODEL,
                                    PhoneAbilities.FixKind.RETRY_MODEL -> PhoneAbilitiesController.startDownload(context, manual = true)
                                    PhoneAbilities.FixKind.START_LISTENING -> {
                                        if (!granted(context, Manifest.permission.RECORD_AUDIO)) {
                                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        } else {
                                            PhoneAbilitiesController.restartListening(context)
                                        }
                                    }
                                    PhoneAbilities.FixKind.TURN_ON_LISTENING -> {
                                        vm.settings.activeEnabled = true
                                        ActiveModeService.start(context)
                                        PhoneAbilitiesController.onModeEnabled(context)
                                    }
                                    PhoneAbilities.FixKind.TURN_OFF_PAYMENT ->
                                        com.kbhatiya999.jarvis.PaymentSwitch.exit(context, restore = true)
                                    PhoneAbilities.FixKind.RAISE_VOLUME -> PhoneAbilitiesController.raiseMediaVolume(context)
                                    PhoneAbilities.FixKind.OPEN_VOICE_SETTINGS -> vm.open("talking", null)
                                    else -> Unit
                                }
                            }
                        }
                    }
                    CardReply("card:hearing")
                }
            }
            Spacer(Modifier.height(8.dp))
        } else if (!suppressNeedsYou && abilities.snapshot.mediaVolumeZero && !hearNotice.isNullOrBlank()) {
            LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(hearNotice, style = LivingType.small, color = look.text)
                    Text("Media volume is 0, so I showed this instead of speaking.", style = LivingType.small, color = look.muted)
                    LivingButtons {
                        LivingButton("Turn up volume", primary = true) { PhoneAbilitiesController.raiseMediaVolume(context) }
                        LivingButton("Dismiss") { PhoneAbilitiesController.dismissNotice() }
                    }
                    CardReply("card:volume")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        // W72 agreed: Standalone confirmation card sits at the top, never sharing a card with "Can't tell".
        val activeConfirm = confirmNotice
        if (!suppressNeedsYou && activeConfirm != null && activeConfirm !is GeminiTalkController.ConfirmResult.NeedsTime) {
            ReminderConfirmCard(
                result = activeConfirm,
                inTalk = snapshot.active,
                inHeavyMoment = com.kbhatiya999.jarvis.HeavyMomentStore.isOpen || inDistress,
                heavyPaused = heavyPaused,
                onGotIt = { confirmNotice = null },
                onUndo = { undo ->
                    GeminiTalkController.undoConfirmReminderAsk(context, undo)
                    confirmNotice = null
                },
                onAllow = { err ->
                    openAlertPermissionSettings(context, err)
                    confirmNotice = null
                },
            )
            Spacer(Modifier.height(8.dp))
        }
        // W65: Single calm "Needs you" card on home (replaces the old folded line, separate signed-out row, and door rows).
        // Silent during an active talk or distress; never rendered when locked or in Payment mode.
        if (!suppressNeedsYou) {
            NeedsYouCard(
                vm = vm,
                host = host,
                items = needsItems,
                pendingTalk = pendingTalk,
                pendingVerdict = pendingVerdict,
                pendingAskForTalk = pendingAskForTalk,
                canReadMemory = canReadMemory,
                wordsStillKept = wordsStillKept,
                hasKeptPlanForPending = hasKeptPlanForPending,
                didNotRingByKey = didNotRingByKey,
                askWordsByKey = askWordsByKey,
                askKeptItemIdsByKey = askKeptItemIdsByKey,
                savedPlanIds = savedPlanIds,
                questionsCount = questionsNow,
                handoverCount = handoverNow,
                todayIso = today,
                nowMs = nowMs,
                showAll = showRest,
                onToggleShowAll = { showRest = !showRest },
                onFixNeedKey = { key ->
                    SetupGate.Need.entries.firstOrNull { it.name == key }?.let(::fixNeed)
                },
                onOpenKeepForPending = { Redraw.openKeepForPending = true },
                onUndoMemoryIgnore = { GeminiTalkStore.undoIgnoreSignedOutLine(context) },
                onSnoozeMemoryIgnore = { GeminiTalkStore.ignoreSignedOutLine(context, today) },
                onConfirmResult = { res, savedWords ->
                    confirmNotice = res
                    if (res is GeminiTalkController.ConfirmResult.Armed && !savedWords.isNullOrBlank()) {
                        Redraw.clearDraftIfSaved(savedWords)
                    }
                },
                stillToDo = stillToDo,
            )
            Spacer(Modifier.height(8.dp))
        }
        // 145/40.133 Show at most one extra question card at a time (speaking first); defer trusted person while a reminder card is showing. Never dropped.
        val visibleNeeds = if (showRest) needsItems else needsItems.take(1)
        val showingReminderConfirm = !suppressNeedsYou && activeConfirm != null && activeConfirm !is GeminiTalkController.ConfirmResult.NeedsTime
        val showingReminderCard = !suppressNeedsYou && (
            showingReminderConfirm || visibleNeeds.any {
                it.kind == NeedsYou.Kind.REMINDER_AHEAD ||
                    it.kind == NeedsYou.Kind.STILL_TO_DO ||
                    it.kind == NeedsYou.Kind.REMINDER_PASSED ||
                    it.kind == NeedsYou.Kind.CANT_ALERT
            }
        )
        val showSpeakUpCard = !suppressNeedsYou && memSettings.showProactiveResetCard
        val showTrustedCardNow = showTrustedCard && !showSpeakUpCard && !showingReminderCard
        // 145/40.118 One-time home card for existing installs that ran the old proactive reset.
        if (showSpeakUpCard) {
            LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        com.kbhatiya999.jarvis.domain.ConsentWording.SPEAK_UP_RESET_MESSAGE,
                        style = LivingType.body,
                        color = look.text,
                    )
                    LivingButtons {
                        LivingButton(com.kbhatiya999.jarvis.domain.ConsentWording.SPEAK_UP_TURN_OFF_LABEL, primary = true) {
                            memSettings.answerProactiveResetCard(keepOn = false)
                            vm.jarvis.app.shell.planNextWake()
                        }
                        LivingButton(com.kbhatiya999.jarvis.domain.ConsentWording.SPEAK_UP_KEEP_ON_LABEL) {
                            memSettings.answerProactiveResetCard(keepOn = true)
                        }
                    }
                    CardReply("card:speak-up")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        // 145/40.116 One quiet card asked once on a calm day to pick a trusted person (no contacts permission).
        if (showTrustedCardNow) {
            LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        com.kbhatiya999.jarvis.domain.HeavyMoment.TRUSTED_CARD_QUESTION,
                        style = LivingType.body,
                        color = look.text,
                    )
                    LivingButtons {
                        LivingButton(com.kbhatiya999.jarvis.domain.HeavyMoment.TRUSTED_CARD_CHOOSE, primary = true) {
                            runCatching {
                                trustedPhonePicker.launch(com.kbhatiya999.jarvis.HeavyMomentStore.pickTrustedPhoneIntent())
                            }
                        }
                        LivingButton(com.kbhatiya999.jarvis.domain.HeavyMoment.NOT_NOW_LABEL) {
                            com.kbhatiya999.jarvis.HeavyMomentStore.markTrustedCardDone(context)
                        }
                    }
                    CardReply("card:trusted-person")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        TurnNotice()
        LateWishCard()
        RhythmCards()
        LetGoFold()
        if (REDRAW) RedrawDay(vm, host, fix = blockingTitle, onFix = { blocking?.let(::fixNeed) }, onLater = { later = true; asked.edit().putString("later_fix", today).apply() }, questions = queueView.needsAskingCount, toSend = queueView.count)
        else {
        // 79: words over the picture always have a backing
        LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
            // T78a a short written hello, different by day; never spoken
            Text(remember { hello() }, style = LivingType.title, color = look.text)
            if (showToday) TodayLines(vm, host, Modifier.padding(top = 4.dp))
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
                val cannotState = snapshot.state as? ConversationState.Cannot
                val needKeys = cannotState != null && com.kbhatiya999.jarvis.domain.KeyError.needsKeyScreen(cannotState.kind)
                val statusText = when (val s = snapshot.state) {
                    ConversationState.Listening -> "Listening…"
                    ConversationState.Thinking -> "Thinking…"
                    ConversationState.Speaking -> "Speaking…"
                    is ConversationState.Cannot -> if (needKeys) NeedsYou.TALK_STOPPED_FULL else s.why.ifBlank { "Can't listen right now" }
                    ConversationState.Idle -> ""
                }
                Text(
                    text = statusText,
                    style = LivingType.body,
                    color = look.text,
                    maxLines = if (needKeys) 3 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (needKeys) {
                    LivingButtons {
                        LivingButton(NeedsYou.ACTION_TYPE_REMINDER, primary = true, tone = LivingTone.GO) {
                            Redraw.requestTypeReminder()
                        }
                        SmallQuietAction(NeedsYou.ACTION_MORE) { vm.open("accounts", vm.screen) }
                        SmallQuietAction(com.kbhatiya999.jarvis.domain.HeavyMoment.HELP_NOW_LABEL) {
                            com.kbhatiya999.jarvis.HeavyMomentStore.openHelpNow()
                        }
                    }
                }
            }
        }
        }

        Spacer(Modifier.height(8.dp))
        NextStepCard(vm, host, fix = blockingTitle, onFix = { blocking?.let(::fixNeed) }, onLater = { later = true; asked.edit().putString("later_fix", today).apply() }, questions = queueView.needsAskingCount)

        }
        // W72 agreed: Separate lower memory-save notice after a reminder is set (no Check now / Keep on phone / Dismiss).
        if (!suppressNeedsYou && showW72SaveNotice) {
            val isWorking = setupStartedForTalk && pendingVerdict.status == GeminiTalk.SaveStatus.SAVED
            val canSaveNow = !memoryNotReady && settings.skillAdded
            val readyToTestSend = setupStartedForTalk && canSaveNow && !isWorking && wordsStillKept
            val noticeText = when {
                isWorking -> ReminderAsk.WORKING_LINE
                readyToTestSend -> "Saving is connected. Send the saved words to test it."
                else -> ReminderAsk.memorySaveNotice(pendingVerdict.status, reminderSet = hasReminderSetForPending)
                    ?: "Jarvis can't tell if a note of this was saved to your memory."
            }
            val setupRoute = if (memoryNotReady) "memory" else "set-gemini"
            Spacer(Modifier.height(8.dp))
            MemorySaveNoticeCard(
                message = noticeText,
                isWorking = isWorking,
                readyToTestSend = readyToTestSend,
                onSetUpSaving = {
                    GeminiTalkStore.markSaveNoticeSetupStarted(context, pendingTalk.attemptId)
                    vm.open(setupRoute, vm.screen)
                },
                onSendSavedWords = {
                    GeminiTalkController.startTalk(
                        context = context,
                        rawWords = pendingTalk.words,
                        preferred = GeminiTalk.Channel.WEB,
                        rememberChoice = false,
                        reuseKeptItem = true,
                    )
                },
                onNotNow = { GeminiTalkStore.snoozeSaveNotice(context, today) },
                onGotIt = {
                    GeminiTalkStore.clearSaveNoticeSetupStarted(context)
                    GeminiTalkStore.resetSaveNotice(context)
                },
            )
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

private fun SetupGate.Need.toStepRef(): NeedsYou.StepRef = when (this) {
    SetupGate.Need.NOTIFICATIONS -> NeedsYou.StepRef(
        key = name,
        title = "A phone setting is off",
        why = "Reminders may not ring while notifications are off.",
        actionLabel = "Turn on",
    )
    SetupGate.Need.BATTERY -> NeedsYou.StepRef(
        key = name,
        title = "A phone setting is off",
        why = "Reminders may not ring on time while battery saving restricts Jarvis.",
        actionLabel = "Turn on",
    )
    SetupGate.Need.ACCESSIBILITY -> NeedsYou.StepRef(
        key = name,
        title = "A phone setting is off",
        why = "Sending to Gemini and screen-reading wake won't work until this is on.",
        actionLabel = "Turn on",
    )
    SetupGate.Need.MICROPHONE -> NeedsYou.StepRef(
        key = name,
        title = "A phone setting is off",
        why = "Talking to Jarvis and voice wake won't work until the mic is allowed.",
        actionLabel = "Turn on",
    )
    SetupGate.Need.NOTIFICATION_ACCESS -> NeedsYou.StepRef(
        key = name,
        title = "A phone setting is off",
        why = "Your wake phrase routine won't start Jarvis until this is on.",
        actionLabel = "Turn on",
    )
    else -> NeedsYou.StepRef(
        key = name,
        title = title,
        why = why,
        actionLabel = needButtonLabel(this),
    )
}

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
