package com.kbhatiya999.jarvis.living

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.AndroidPlatform
import com.kbhatiya999.jarvis.GeminiHandOff
import com.kbhatiya999.jarvis.GeminiTalkController
import com.kbhatiya999.jarvis.GeminiTalkStore
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.PhoneFaint
import com.kbhatiya999.jarvis.QuietMode
import com.kbhatiya999.jarvis.VoiceSnapshot
import com.kbhatiya999.jarvis.domain.Faint
import com.kbhatiya999.jarvis.domain.FreeWords
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.domain.ReminderAsk
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.observe
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface HomeGeminiCard {
    data object KeepPlan : HomeGeminiCard
    data object KeptPlans : HomeGeminiCard
    data object SignedOutChoice : HomeGeminiCard
    data object Picker : HomeGeminiCard
    data object Verdict : HomeGeminiCard
    data class Reminders(val item: GeminiTalk.CoachItem, val summary: String) : HomeGeminiCard
    data class Coach(val item: GeminiTalk.CoachItem, val decision: GeminiTalk.CoachDecision) : HomeGeminiCard
}

/**
 * W30–W33 Home screen section for talking a project over with Gemini.
 * Keeps at most ONE Gemini card visible above the next-step card on Home; any extras sit behind
 * a compact "N more from Gemini" toggle. UI only renders pure rules from [GeminiTalk] (`:domain`).
 */
@Composable
internal fun GeminiTalkHomeSection(vm: JarvisViewModel) {
    val context = LocalContext.current
    val look = LocalLook.current
    val settings = vm.jarvis.app.choices.live()
    if (settings.paymentMode) return

    val rev = GeminiTalkStore.revision.observe()
    val faintRev = PhoneFaint.revision.observe()
    val keptPlanCount = remember(faintRev) {
        PhoneFaint.list(context).count { KeptPlan.isCoachedSource(it.source) && it.state != Faint.State.NOT_DOING }
    }
    val preferred = remember(rev) { GeminiTalkStore.preferredChannel(context) }
    val pending = remember(rev) { GeminiTalkStore.pending(context) }
    val verdict = remember(rev, faintRev, pending) { GeminiTalkController.verdict(context) }
    var showPicker by remember { mutableStateOf(false) }
    var showKeepPlan by remember { mutableStateOf(false) }
    var showKeptPlans by remember { mutableStateOf(false) }
    val appInstalled = remember(rev, showPicker) { GeminiHandOff.installed(context) }

    var showSignedOutChoice by remember { mutableStateOf(false) }
    var launchNotice by remember { mutableStateOf<String?>(null) }
    var showAllCards by remember { mutableStateOf(false) }
    var pickingForId by remember { mutableStateOf<String?>(null) }
    var notedReminderAsk by remember { mutableStateOf(false) }
    var notedWords by remember { mutableStateOf("") }
    var planNotice by remember { mutableStateOf<String?>(null) }
    val planUndos = remember(rev) { GeminiTalkStore.planUndos(context) }

    fun handlePlanUndo(snap: GeminiTalkController.PlanActionSnapshot) {
        val res = GeminiTalkController.undoPlanAction(context, snap)
        planNotice = res.message
    }

    fun handleDismissUndo(undoId: String) {
        GeminiTalkStore.removePlanUndo(context, undoId)
    }

    val expectedEmail = settings.webEmail()
    val hasSavedMemoryConfig = settings.hasSavedMemoryConfig
    val memoryConfigured = settings.neo4jConfigured
    val linkState = GeminiTalk.memoryLinkState(
        hasSavedConfig = hasSavedMemoryConfig,
        configured = memoryConfigured,
    )
    val memorySignedOut = linkState != GeminiTalk.MemoryLinkState.SIGNED_IN
    val skillAdded = settings.skillAdded
    val checkAbility = remember(memoryConfigured, rev, showPicker) {
        GeminiTalkController.checkAbility(context)
    }
    val effectiveChannel = preferred?.let { ch ->
        if (ch == GeminiTalk.Channel.APP && !appInstalled) GeminiTalk.Channel.WEB else ch
    }
    val beforeLeavingNote = remember(effectiveChannel, checkAbility, linkState, skillAdded, Redraw.draftWords) {
        GeminiTalk.beforeLeavingNote(
            channel = effectiveChannel,
            checkAbility = checkAbility,
            linkState = linkState,
            skillAdded = skillAdded,
            hasTypedWords = Redraw.draftWords.isNotBlank(),
        )
    }
    val pickerSetupNotice = remember(memoryConfigured, hasSavedMemoryConfig, skillAdded, expectedEmail) {
        GeminiTalk.setupNotice(
            memorySignedIn = memoryConfigured,
            memoryConfigured = memoryConfigured,
            skillAdded = skillAdded,
            expectedEmail = expectedEmail,
            wordsKept = false,
            datesKept = false,
            hasSavedMemoryConfig = hasSavedMemoryConfig,
        )
    }
    val keptStillExists = remember(pending.keptItemId, faintRev) {
        val kid = pending.keptItemId
        kid == null || PhoneFaint.list(context).any { it.id == kid && it.state != Faint.State.NOT_DOING }
    }
    val wordsStillKept = pending.wordsKept && keptStillExists
    val datesStillKept = pending.datesKept && keptStillExists
    val verdictSetupNotice = remember(memoryConfigured, hasSavedMemoryConfig, skillAdded, expectedEmail, wordsStillKept, datesStillKept) {
        GeminiTalk.setupNotice(
            memorySignedIn = memoryConfigured,
            memoryConfigured = memoryConfigured,
            skillAdded = skillAdded,
            expectedEmail = expectedEmail,
            wordsKept = wordsStillKept,
            datesKept = datesStillKept,
            hasSavedMemoryConfig = hasSavedMemoryConfig,
        )
    }

    val hasSeenTypeHint = remember(rev) { GeminiTalkStore.hasSeenTypeForReminderHint(context) }
    val draftAsksReminder = remember(Redraw.draftWords) { FreeWords.asksForReminder(Redraw.draftWords) }
    val draftMatchesNotedAsk = notedReminderAsk &&
        Redraw.draftWords.trim().isNotEmpty() &&
        KeptPlan.isDuplicatePlan(notedWords, Redraw.draftWords)

    fun launchWith(channel: GeminiTalk.Channel, rememberChoice: Boolean) {
        showPicker = false
        Redraw.openKeepForPending = false
        val draftAtLaunch = Redraw.draftWords
        launchNotice = "Opening ${GeminiTalk.channelLabel(channel)}\u2026"
        GeminiTalkController.startTalk(
            context = context,
            rawWords = draftAtLaunch,
            preferred = channel,
            rememberChoice = rememberChoice,
            onResult = { res ->
                launchNotice = res.message
                // W72: Empty the bottom box ONLY after those exact words are saved on the phone.
                if (res.ok && draftAtLaunch.isNotBlank() && GeminiTalkStore.pending(context).wordsKept) {
                    Redraw.clearDraftIfSaved(draftAtLaunch)
                }
            },
        )
    }

    fun proceedToGemini() {
        if (preferred == null) {
            showPicker = true
        } else {
            launchWith(preferred, rememberChoice = false)
        }
    }

    val shownNotice = (launchNotice ?: pending.notice)?.takeIf { it.isNotBlank() }
    val verdictCanKeepHere = pending.active &&
        (verdict.status == GeminiTalk.SaveStatus.NOT_SAVED || verdict.status == GeminiTalk.SaveStatus.CANNOT_CHECK)
    val verdictKeptItem = remember(pending.keptItemId, pending.keptInCard, faintRev) {
        val kid = pending.keptItemId
        if (pending.keptInCard && kid != null) {
            PhoneFaint.list(context).firstOrNull { it.id == kid && it.state != Faint.State.NOT_DOING }
        } else {
            null
        }
    }
    // W65: "Can't tell" / "Not saved" sits in the single NeedsYouCard unless the person opened Keep on phone or already kept it in the card.
    val verdictInNeedsYouCard = verdictCanKeepHere && verdictKeptItem == null && !Redraw.openKeepForPending
    val showVerdictCard = pending.active && verdict.status != GeminiTalk.SaveStatus.IDLE && !verdictInNeedsYouCard
    val verdictKeepBoxOpen = showVerdictCard && verdictCanKeepHere && verdictKeptItem == null
    val showChannelChoice = GeminiTalk.showWhereItOpens(preferred, appInstalled)

    // W30 + W46 + W52 (D-138): Hide "Keep a plan" while the result card box is open; hide "Where it opens" when no Gemini app.
    LivingButtons {
        if (!verdictKeepBoxOpen) {
            LivingButton("Keep a plan") {
                showPicker = false
                showSignedOutChoice = false
                showKeptPlans = false
                showKeepPlan = !showKeepPlan
            }
        }
        if (keptPlanCount > 0) {
            LivingButton("Your plans ($keptPlanCount)") {
                showPicker = false
                showSignedOutChoice = false
                showKeepPlan = false
                showKeptPlans = !showKeptPlans
            }
        }
        LivingButton("Talk it over with Gemini") {
            // 145/40.116 Heavy-moment safeguard on the Gemini hand-over box: stop before saving or opening Gemini.
            val draftCheck = Redraw.draftWords
            if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                    context = context,
                    rawWords = draftCheck,
                    onContinue = { _ ->
                        showKeepPlan = false
                        showKeptPlans = false
                        if (draftCheck.isNotBlank()) {
                            val noted = GeminiTalkController.noteWordsBeforeLeaving(context, draftCheck)
                            notedReminderAsk = noted.askedReminder
                            notedWords = draftCheck.trim()
                        }
                        if (memorySignedOut) {
                            showPicker = false
                            showSignedOutChoice = true
                        } else {
                            showSignedOutChoice = false
                            proceedToGemini()
                        }
                    },
                )
            ) {
                return@LivingButton
            }
            showKeepPlan = false
            showKeptPlans = false
            // W60: Persist typed words and any reminder ask BEFORE Gemini opens (even when signed out).
            val draft = Redraw.draftWords
            if (draft.isNotBlank()) {
                val noted = GeminiTalkController.noteWordsBeforeLeaving(context, draft)
                notedReminderAsk = noted.askedReminder
                notedWords = draft.trim()
            } else {
                notedReminderAsk = false
                notedWords = ""
            }
            if (memorySignedOut) {
                showPicker = false
                showSignedOutChoice = true
            } else {
                showSignedOutChoice = false
                proceedToGemini()
            }
        }
        if (showChannelChoice && preferred != null) {
            val other = GeminiTalk.otherChannel(preferred)
            if (other != GeminiTalk.Channel.APP || appInstalled) {
                LivingButton("Use ${if (other == GeminiTalk.Channel.APP) "app" else "web"}") {
                    launchWith(other, rememberChoice = false)
                }
            }
            LivingButton("Change app or web") { showPicker = !showPicker }
        }
    }

    // W30 / W60 / Fix #9: Plain pre-leave line under the buttons.
    val anyChoiceOpen = showPicker || showKeepPlan || showKeptPlans || (showSignedOutChoice && memorySignedOut)
    if (!showVerdictCard && !anyChoiceOpen) {
        val lineText = when {
            draftMatchesNotedAsk -> GeminiTalk.ASK_SAVED_LINE
            draftAsksReminder -> "You asked for a reminder. It will be saved on this phone before Gemini opens."
            verdictInNeedsYouCard -> null
            Redraw.draftWords.isBlank() && !hasSeenTypeHint && shownNotice == null -> GeminiTalk.TYPE_FOR_REMINDER_HINT
            else -> shownNotice ?: beforeLeavingNote
        }
        if (lineText != null) {
            Text(lineText, style = LivingType.small, color = look.muted)
        }
    }

    // Build ordered list of eligible cards so at most ONE card shows above NextStepCard by default.
    val now = System.currentTimeMillis()
    val ctx = remember(rev, now / 60_000L) {
        GeminiTalk.CoachContext(
            nowMs = now,
            paymentMode = AndroidPlatform.paymentOn(context),
            silenced = QuietMode.on(context),
            quietHours = VoiceSnapshot.isQuietHourAt(context, now),
        )
    }
    val coachItems = remember(rev) { GeminiTalkStore.coachItems(context) }
    val allAsks = remember(rev) { GeminiTalkStore.reminderAsks(context) }
    val keptPlanIds = remember(faintRev) {
        PhoneFaint.list(context)
            .filter { KeptPlan.isCoachedSource(it.source) && it.state != Faint.State.NOT_DOING }
            .map { it.id }
            .toSet()
    }
    val cards = buildList<HomeGeminiCard> {
        if (showKeepPlan) add(HomeGeminiCard.KeepPlan)
        if (showKeptPlans) add(HomeGeminiCard.KeptPlans)
        if (showSignedOutChoice && memorySignedOut) add(HomeGeminiCard.SignedOutChoice)
        if (showPicker) add(HomeGeminiCard.Picker)
        if (showVerdictCard) add(HomeGeminiCard.Verdict)
        coachItems.forEach { item ->
            val isPassed = ReminderAsk.isPassedCoachReminder(
                preNudgeAtMs = item.preNudgeAtMs,
                preNudgeSent = item.preNudgeSent,
                preNudgeDismissed = item.preNudgeDismissed,
                remindersUndone = item.remindersUndone,
                needsConfirm = item.needsConfirm,
                answer = item.answer,
                nowMs = now,
            )
            val isFutureErr = ReminderAsk.isFutureArmError(
                hasArmError = !item.armError.isNullOrBlank(),
                preNudgeAtMs = item.preNudgeAtMs,
                dueMs = item.dueMs,
                preNudgeSent = item.preNudgeSent,
                preNudgeDismissed = item.preNudgeDismissed,
                remindersUndone = item.remindersUndone,
                needsConfirm = item.needsConfirm,
                answer = item.answer,
                nowMs = now,
            )
            // W72 + 145/40.130: Kept-plan reminders stay reachable via "Your plans (N)" and unanswered/swiped/missed ones live in NeedsYouCard.
            val isKeptPlanItem = item.id in keptPlanIds
            val isUnansweredSavedPlan = isKeptPlanItem && ReminderAsk.isUnansweredSavedPlanReminder(
                preNudgeAtMs = item.preNudgeAtMs,
                preNudgeSent = item.preNudgeSent,
                preNudgeDismissed = item.preNudgeDismissed,
                remindersUndone = item.remindersUndone,
                needsConfirm = item.needsConfirm,
                answer = item.answer,
                nowMs = now,
            )
            val shownInNeedsYou = isPassed || isFutureErr || isUnansweredSavedPlan
            if (!shownInNeedsYou && !isKeptPlanItem && item.remindersAnnounced && !item.remindersUndone && !item.needsConfirm && item.dueMs != null && item.answer == null) {
                GeminiTalkController.formatRemindersSummary(item)?.let { summary ->
                    add(HomeGeminiCard.Reminders(item, summary))
                }
            }
            val contained = GeminiTalkController.isContainedNow(context, item)
            val decision = GeminiTalk.decideCoach(item.copy(contained = contained), ctx)
            // Blocker 2: Suppress duplicate AskRemind against ALL ReminderAsk statuses (PENDING, SET, REFUSED, DONE, DROPPED).
            val coveredByW57 = decision is GeminiTalk.CoachDecision.AskRemind &&
                ReminderAsk.coversCoachOffer(
                    asks = allAsks,
                    itemId = decision.itemId,
                    itemAboutId = item.aboutId,
                    itemTitle = decision.title,
                    itemCreatedMs = item.createdMs,
                )
            val heavyPaused = com.kbhatiya999.jarvis.HeavyMomentStore.isCoachingPaused(context, now)
            val dupOfNeedsYou = isUnansweredSavedPlan && decision is GeminiTalk.CoachDecision.ShowPreNudge
            if (decision != GeminiTalk.CoachDecision.Silent && !coveredByW57 && !heavyPaused && !dupOfNeedsYou) {
                add(HomeGeminiCard.Coach(item, decision))
            }
        }
    }

    if (!showKeptPlans && (!planNotice.isNullOrBlank() || planUndos.isNotEmpty())) {
        LivingCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                planNotice?.takeIf { it.isNotBlank() }?.let { msg ->
                    PlanNoticeRow(message = msg, onDismiss = { planNotice = null })
                }
                planUndos.forEach { snap ->
                    PlanUndoRow(
                        snapshot = snap,
                        includeWords = true,
                        onUndo = { handlePlanUndo(snap) },
                        onDismiss = { handleDismissUndo(snap.id) },
                    )
                }
            }
        }
    }

    if (cards.isNotEmpty()) {
        val visible = if (showAllCards) cards else cards.take(1)
        visible.forEach { card ->
            when (card) {
                HomeGeminiCard.KeepPlan -> LivingCard {
                    KeepPlanBox(
                        initialWords = Redraw.draftWords,
                        onSaved = { saved ->
                            Redraw.clearDraftIfSaved(saved.words)
                            Redraw.draftWords = ""
                            showKeepPlan = false
                            showKeptPlans = true
                        },
                        onCancel = { showKeepPlan = false },
                    )
                }
                HomeGeminiCard.KeptPlans -> KeptPlansCard(
                    notice = planNotice,
                    onUndo = { snap -> handlePlanUndo(snap) },
                    onDismissUndo = { id -> handleDismissUndo(id) },
                    onDismissNotice = { planNotice = null },
                    onClose = { showKeptPlans = false },
                )
                HomeGeminiCard.SignedOutChoice -> LivingCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Gemini cannot save this yet.", style = LivingType.body, color = look.text)
                        if (draftMatchesNotedAsk) {
                            Text(GeminiTalk.ASK_SAVED_LINE, style = LivingType.small, color = look.text)
                        } else if (Redraw.draftWords.isBlank() && !hasSeenTypeHint) {
                            Text(GeminiTalk.TYPE_FOR_REMINDER_HINT, style = LivingType.small, color = look.muted)
                        }
                        LivingButtons {
                            LivingButton(
                                if (linkState == GeminiTalk.MemoryLinkState.NOT_SET_UP) "Set up memory" else "Sign in first",
                                primary = true,
                            ) {
                                showSignedOutChoice = false
                                vm.open("memory", vm.screen)
                            }
                            LivingButton("Go anyway") {
                                showSignedOutChoice = false
                                proceedToGemini()
                            }
                        }
                    }
                }
                HomeGeminiCard.Picker -> PickerCard(
                    appInstalled = appInstalled,
                    preferred = preferred,
                    beforeLeavingNote = beforeLeavingNote,
                    setupNotice = pickerSetupNotice,
                    askSavedLine = if (draftMatchesNotedAsk) GeminiTalk.ASK_SAVED_LINE else null,
                    typeHintLine = if (Redraw.draftWords.isBlank() && !hasSeenTypeHint) GeminiTalk.TYPE_FOR_REMINDER_HINT else null,
                    look = look,
                    onPick = { ch -> launchWith(ch, rememberChoice = true) },
                    onSetup = { route -> vm.open(route, vm.screen) },
                    onCancel = { showPicker = false },
                )
                HomeGeminiCard.Verdict -> VerdictCard(
                    verdict = verdict,
                    attemptId = pending.attemptId,
                    initialWords = if (wordsStillKept) pending.words else "",
                    pendingKeptId = pending.keptItemId,
                    keptInCard = pending.keptInCard,
                    wordsKept = pending.wordsKept,
                    canReadMemory = checkAbility == GeminiTalk.CheckAbility.CAN_CHECK,
                    appInstalled = appInstalled,
                    shownNotice = shownNotice,
                    setupNotice = verdictSetupNotice,
                    linkState = linkState,
                    faintRev = faintRev,
                    talkRev = rev,
                    look = look,
                    onRetry = {
                        GeminiTalkController.retryOtherWay(context) { res -> launchNotice = res.message }
                    },
                    onSetup = { route -> vm.open(route, vm.screen) },
                    onDismiss = {
                        launchNotice = null
                        Redraw.openKeepForPending = false
                        GeminiTalkController.dismissPending(context)
                    },
                )
                is HomeGeminiCard.Reminders -> LivingCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            card.summary,
                            style = LivingType.body,
                            color = if (card.item.armError != null) look.amber else look.text,
                        )
                        Text(KeptPlan.NOT_ON_CALENDAR, style = LivingType.small, color = look.muted)
                        LivingButtons {
                            LivingButton("Got it") { GeminiTalkController.dismissReminderNotice(context, card.item.id) }
                            LivingButton(KeptPlan.STOP_REMINDER) { GeminiTalkController.stopReminder(context, card.item.id) }
                        }
                    }
                }
                is HomeGeminiCard.Coach -> CoachCard(
                    context = context,
                    item = card.item,
                    decision = card.decision,
                    now = now,
                    look = look,
                    picking = pickingForId == card.item.id,
                    onTogglePick = { pickingForId = if (pickingForId == card.item.id) null else card.item.id },
                    onPicked = { ms ->
                        GeminiTalkController.setItemDate(context, card.item.id, ms)
                        pickingForId = null
                    },
                )
            }
        }
        if (cards.size > 1) {
            LivingButtons {
                LivingButton(if (showAllCards) "Show less" else "Show ${cards.size - 1} more") {
                    showAllCards = !showAllCards
                }
            }
        }
    }
}

@Composable
private fun PickerCard(
    appInstalled: Boolean,
    preferred: GeminiTalk.Channel?,
    beforeLeavingNote: String,
    setupNotice: GeminiTalk.SetupNotice?,
    askSavedLine: String? = null,
    typeHintLine: String? = null,
    look: LivingLook,
    onPick: (GeminiTalk.Channel) -> Unit,
    onSetup: (String) -> Unit,
    onCancel: () -> Unit,
) {
    LivingCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Open Gemini where?", style = LivingType.title, color = look.text)
            Text(
                if (appInstalled) "${GeminiTalk.APP_NOTE} ${GeminiTalk.WEB_NOTE}"
                else "The Gemini app is not installed on this phone. ${GeminiTalk.WEB_NOTE}",
                style = LivingType.small,
                color = look.muted,
            )
            if (askSavedLine != null) {
                Text(askSavedLine, style = LivingType.small, color = look.text)
            } else if (typeHintLine != null) {
                Text(typeHintLine, style = LivingType.small, color = look.muted)
            }
            val pickerNote = if (setupNotice != null && setupNotice.route == "memory") {
                if (setupNotice.buttonLabel == "Set up memory") {
                    "Once set up, start with @jarvis on the web to save."
                } else {
                    "Once signed in, start with @jarvis on the web to save."
                }
            } else {
                beforeLeavingNote
            }
            Text(pickerNote, style = LivingType.body, color = look.text)
            if (setupNotice != null) {
                Text(setupNotice.line, style = LivingType.small, color = look.muted)
            }
            LivingButtons {
                if (appInstalled) {
                    LivingButton("Gemini app", primary = preferred == GeminiTalk.Channel.APP) {
                        onPick(GeminiTalk.Channel.APP)
                    }
                }
                LivingButton("Gemini web", primary = !appInstalled || preferred == GeminiTalk.Channel.WEB) {
                    onPick(GeminiTalk.Channel.WEB)
                }
                if (setupNotice != null) {
                    LivingButton(setupNotice.buttonLabel) { onSetup(setupNotice.route) }
                }
                LivingButton("Cancel") { onCancel() }
            }
        }
    }
}

@Composable
private fun VerdictCard(
    verdict: GeminiTalk.SaveVerdict,
    attemptId: String,
    initialWords: String,
    pendingKeptId: String?,
    keptInCard: Boolean,
    wordsKept: Boolean,
    canReadMemory: Boolean,
    appInstalled: Boolean,
    shownNotice: String?,
    setupNotice: GeminiTalk.SetupNotice?,
    linkState: GeminiTalk.MemoryLinkState,
    faintRev: Int,
    talkRev: Int,
    look: LivingLook,
    onRetry: () -> Unit,
    onSetup: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var actionFeedback by remember(attemptId) { mutableStateOf<String?>(null) }
    val canKeepHere = verdict.status == GeminiTalk.SaveStatus.NOT_SAVED || verdict.status == GeminiTalk.SaveStatus.CANNOT_CHECK
    val keptItem = remember(pendingKeptId, keptInCard, faintRev) {
        if (keptInCard && pendingKeptId != null) {
            PhoneFaint.list(context).firstOrNull { it.id == pendingKeptId && it.state != Faint.State.NOT_DOING }
        } else {
            null
        }
    }
    val keptCoach = remember(keptItem?.id, talkRev) {
        keptItem?.id?.let { id -> GeminiTalkStore.coachItems(context).firstOrNull { it.id == id } }
    }
    val keptOnPhone = canKeepHere && keptItem != null
    val headlineColor = when {
        keptOnPhone -> look.go
        verdict.status == GeminiTalk.SaveStatus.SAVED -> look.go
        else -> look.text
    }
    val cantTellAct = GeminiTalk.cantTellAction(
        status = verdict.status,
        canReadMemory = canReadMemory,
        reminderAsked = false,
    )
    // Cheap fix: update the item already kept from this Gemini hand-off instead of creating a second one.
    val existingPendingFaint = remember(pendingKeptId, faintRev) {
        pendingKeptId?.let { id -> PhoneFaint.list(context).firstOrNull { it.id == id && it.state != Faint.State.NOT_DOING } }
    }
    val existingPendingCoach = remember(existingPendingFaint, talkRev) {
        existingPendingFaint?.let { f -> GeminiTalkStore.coachItems(context).firstOrNull { it.id == f.id } }
    }
    val now = System.currentTimeMillis()
    val existingPendingDateMs = existingPendingFaint?.dateMs
    val existingPendingDateLabel = existingPendingFaint?.dateLabel
    val existingPendingPreAt = existingPendingCoach?.preNudgeAtMs
    val existingPendingScheduled = existingPendingCoach != null && KeptPlan.hasScheduledReminder(
        preNudgeAtMs = existingPendingPreAt,
        preNudgeSent = existingPendingCoach.preNudgeSent,
        remindersUndone = existingPendingCoach.remindersUndone,
        needsConfirm = existingPendingCoach.needsConfirm,
        answer = existingPendingCoach.answer,
        nowMs = now,
    )
    // W48: Never show "Gemini is open." / "Opening Gemini…" once back in Jarvis.
    val cleanNotice = remember(shownNotice, verdict.status) {
        if (verdict.status == GeminiTalk.SaveStatus.WAITING) shownNotice
        else GeminiTalk.cleanReturnNotice(shownNotice)
    }
    val detailText = verdict.detail
    val failureText = verdict.failureLine
    val whereText = verdict.where
    val offerOther = verdict.offerOtherChannel
    val showTryAgain = GeminiTalk.showTryGeminiAgain(verdict, linkState, appInstalled)
    LivingCard {
        val showSetupNotice = setupNotice != null && verdict.status != GeminiTalk.SaveStatus.SAVED
        val headline = GeminiTalk.verdictHeadline(verdict, keptOnPhone)
        val keptMemoryLines = GeminiTalk.keptCardMemoryLines(
            verdict = verdict,
            keptOnPhone = keptOnPhone,
            setupNotice = if (showSetupNotice) setupNotice else null,
            linkState = linkState,
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (canKeepHere && keptItem != null) {
                Text(headline, style = LivingType.title, color = headlineColor)
                KeptPlanRow(
                    item = keptItem,
                    coach = keptCoach,
                    showKeptPrefix = false,
                )
                LivingButtons {
                    LivingButton(KeptPlan.DONE_PLAN_STAYS, primary = true, tone = LivingTone.GO) { onDismiss() }
                    if (cantTellAct != null && cantTellAct != GeminiTalk.CantTellAction.REMIND_ANYWAY) {
                        LivingButton(GeminiTalk.cantTellActionLabel(cantTellAct)) {
                            if (cantTellAct == GeminiTalk.CantTellAction.CHECK_NOW) {
                                actionFeedback = "Checking memory\u2026"
                                GeminiTalkController.checkNow(context) { msg -> actionFeedback = msg }
                            } else {
                                val msg = GeminiTalkController.openGeminiOnly(context)
                                if (!msg.startsWith("Gemini is open") && !msg.startsWith("Opening Gemini")) {
                                    actionFeedback = msg
                                }
                            }
                        }
                    }
                    if (showTryAgain && offerOther != null) {
                        LivingButton("Try ${GeminiTalk.channelLabel(offerOther)}") { onRetry() }
                    }
                }
                actionFeedback?.let { Text(it, style = LivingType.small, color = look.muted) }
                if (cantTellAct == GeminiTalk.CantTellAction.OPEN_GEMINI) {
                    Text(GeminiTalk.cantTellLookForLine(keptItem.words), style = LivingType.small, color = look.muted)
                }
                if (cleanNotice != null) {
                    Text(cleanNotice, style = LivingType.small, color = look.muted)
                }
                if (linkState == GeminiTalk.MemoryLinkState.NOT_SET_UP && setupNotice != null) {
                    Text("Gemini cannot see this plan.", style = LivingType.small, color = look.muted)
                    Text(
                        KeptPlan.SETUP_MEMORY_LINK,
                        style = LivingType.small.copy(textDecoration = TextDecoration.Underline),
                        color = look.text,
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .clickable(role = Role.Button, onClickLabel = KeptPlan.SETUP_MEMORY_LINK) {
                                onSetup(setupNotice.route)
                            }
                            .padding(vertical = 8.dp),
                    )
                } else {
                    keptMemoryLines.forEach { line ->
                        Text(line, style = LivingType.small, color = look.muted)
                    }
                    if (showSetupNotice && setupNotice != null) {
                        Text(
                            setupNotice.buttonLabel,
                            style = LivingType.small.copy(textDecoration = TextDecoration.Underline),
                            color = look.text,
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .clickable(role = Role.Button, onClickLabel = setupNotice.buttonLabel) {
                                    onSetup(setupNotice.route)
                                }
                                .padding(vertical = 8.dp),
                        )
                    }
                }
            } else if (canKeepHere) {
                KeepPlanBox(
                    initialWords = existingPendingFaint?.words ?: initialWords,
                    existingId = existingPendingFaint?.id,
                    initialDateMs = existingPendingDateMs,
                    initialDateLabel = existingPendingDateLabel,
                    initialRemindAtMs = existingPendingPreAt,
                    initialReminderScheduled = existingPendingScheduled,
                    initialLevel = existingPendingCoach?.level ?: KeptPlan.ReminderLevel.ONCE,
                    heading = headline,
                    subtitle = failureText ?: detailText,
                    saveLabel = if (existingPendingFaint != null) "Save plan" else "Keep on phone",
                    cancelLabel = KeptPlan.NO_PLAN_TO_KEEP,
                    confirmCancelWhenTyped = true,
                    hasSavedPlan = existingPendingFaint != null,
                    onSaved = { saved ->
                        Redraw.openKeepForPending = false
                        GeminiTalkController.markPendingKept(context, attemptId, saved)
                    },
                    onCancel = {
                        Redraw.openKeepForPending = false
                        onDismiss()
                    },
                    extraButtons = if (showTryAgain && offerOther != null) {
                        {
                            LivingButtons {
                                LivingButton("Try ${GeminiTalk.channelLabel(offerOther)}") { onRetry() }
                            }
                        }
                    } else {
                        null
                    },
                )
                if (cleanNotice != null) {
                    Text(cleanNotice, style = LivingType.small, color = look.muted)
                }
                if (showSetupNotice && setupNotice != null && linkState != GeminiTalk.MemoryLinkState.NOT_SET_UP) {
                    Text(
                        setupNotice.buttonLabel,
                        style = LivingType.small.copy(textDecoration = TextDecoration.Underline),
                        color = look.text,
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .clickable(role = Role.Button, onClickLabel = setupNotice.buttonLabel) {
                                onSetup(setupNotice.route)
                            }
                            .padding(vertical = 8.dp),
                    )
                }
            } else {
                Text(headline, style = LivingType.title, color = headlineColor)
                if (detailText != null) {
                    Text(detailText, style = LivingType.body, color = look.text)
                }
                if (whereText != null) {
                    Text(whereText, style = LivingType.small, color = look.muted)
                }
                if (cleanNotice != null) {
                    Text(cleanNotice, style = LivingType.small, color = look.muted)
                }
                if (showSetupNotice && setupNotice != null) {
                    Text(setupNotice.line, style = LivingType.small, color = look.muted)
                }
                LivingButtons {
                    if (showTryAgain && offerOther != null) {
                        LivingButton("Try ${GeminiTalk.channelLabel(offerOther)}", primary = true) { onRetry() }
                    }
                    if (showSetupNotice && setupNotice != null) {
                        LivingButton(setupNotice.buttonLabel) { onSetup(setupNotice.route) }
                    }
                    LivingButton("Dismiss") { onDismiss() }
                }
            }
        }
    }
}

@Composable
private fun CoachCard(
    context: Context,
    item: GeminiTalk.CoachItem,
    decision: GeminiTalk.CoachDecision,
    now: Long,
    look: LivingLook,
    picking: Boolean,
    onTogglePick: () -> Unit,
    onPicked: (Long) -> Unit,
) {
    when (decision) {
        GeminiTalk.CoachDecision.Silent -> Unit
        GeminiTalk.CoachDecision.OfferDatePick -> LivingCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("No date found: ${item.title}", style = LivingType.body, color = look.text)
                Text("Add a date if you want one reminder for this.", style = LivingType.small, color = look.muted)
                LivingButtons {
                    LivingButton("Pick a date") { onTogglePick() }
                    LivingButton("No date") { GeminiTalkController.answerItem(context, item.id, happened = false) }
                }
                if (picking) {
                    DateWordsField(now, 9 * 60) { ms -> onPicked(ms) }
                }
            }
        }
        is GeminiTalk.CoachDecision.AskRemind -> {
            val whenLabel = remember(decision.dueMs) { PhoneFaint.formatDateLabel(decision.dueMs) }
            val statedRemindMs = decision.remindAtMs
            val remindLabel = remember(statedRemindMs) {
                statedRemindMs?.let { PhoneFaint.formatDateLabel(it) }
            }
            if (statedRemindMs != null && statedRemindMs > now && remindLabel != null) {
                LivingCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Set a reminder?", style = LivingType.title, color = look.text)
                        Text("${decision.title} ($whenLabel)", style = LivingType.body, color = look.text)
                        Text(KeptPlan.NOT_ON_CALENDAR, style = LivingType.small, color = look.muted)
                        Text("One reminder on $remindLabel.", style = LivingType.small, color = look.muted)
                        LivingButtons {
                            LivingButton("Yes, remind me", primary = true) { GeminiTalkController.confirmMemoryRemind(context, decision.itemId) }
                            LivingButton("No thanks") { GeminiTalkController.declineMemoryRemind(context, decision.itemId) }
                        }
                    }
                }
            }
        }
        is GeminiTalk.CoachDecision.ShowPreNudge -> LivingCard {
            val isPlanItem = !item.fromMemory
            val offerLater = isPlanItem && (
                item.level == KeptPlan.ReminderLevel.KEEP_UNTIL_DONE ||
                    item.level == KeptPlan.ReminderLevel.MUST_NOT_MISS
                )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Reminder: ${decision.title}", style = LivingType.title, color = look.text)
                if (isPlanItem) {
                    Text(item.level.label, style = LivingType.small, color = look.muted)
                }
                if (decision.nextStep.isNotBlank() && decision.nextStep != decision.title) {
                    Text("Next step: ${decision.nextStep}", style = LivingType.body, color = look.muted)
                }
                LivingButtons {
                    if (isPlanItem) {
                        LivingButton(KeptPlan.ACTION_DONE, primary = true, tone = LivingTone.GO) {
                            GeminiTalkController.doneReminder(context, decision.itemId)
                        }
                        if (offerLater) {
                            LivingButton(KeptPlan.ACTION_LATER_LABEL) {
                                GeminiTalkController.laterReminder(context, decision.itemId)
                            }
                        }
                    } else {
                        LivingButton("Got it", primary = true) { GeminiTalkController.dismissPreNudge(context, decision.itemId) }
                    }
                    if (!item.remindersUndone) {
                        LivingButton(KeptPlan.STOP_REMINDER) { GeminiTalkController.stopReminder(context, decision.itemId) }
                    }
                }
            }
        }
        is GeminiTalk.CoachDecision.ShowPostAsk -> LivingCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(decision.title, style = LivingType.title, color = look.text)
                Text(decision.question, style = LivingType.body, color = look.text)
                LivingButtons {
                    LivingButton("Yes", primary = true) { GeminiTalkController.answerItem(context, decision.itemId, happened = true) }
                    LivingButton("Not yet") { GeminiTalkController.answerItem(context, decision.itemId, happened = false) }
                }
            }
        }
    }
}
