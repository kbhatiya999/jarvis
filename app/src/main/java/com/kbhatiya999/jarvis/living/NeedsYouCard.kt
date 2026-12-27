package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.BillFollowUps
import com.kbhatiya999.jarvis.GeminiTalkController
import com.kbhatiya999.jarvis.GeminiTalkStore
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.KeptWordsBox
import com.kbhatiya999.jarvis.PhoneFaint
import com.kbhatiya999.jarvis.TypedReminderActions
import com.kbhatiya999.jarvis.VoiceSnapshot
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.domain.BillFollowUp
import com.kbhatiya999.jarvis.domain.DistressCheck
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.HeavyMoment
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.domain.KeptWords
import com.kbhatiya999.jarvis.domain.NeedsYou
import com.kbhatiya999.jarvis.domain.ReminderAsk
import com.kbhatiya999.jarvis.observe
import com.kbhatiya999.jarvis.openNotificationSettings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal sealed interface UndoTarget {
    data class Ask(val askId: String) : UndoTarget
    data class CardKey(val key: String) : UndoTarget
    data class MemorySignedOut(val ignoredDayIso: String) : UndoTarget
    data class TypedReminder(val reminder: TimedReminders.Reminder) : UndoTarget
    data class TypedReminders(val reminders: List<TimedReminders.Reminder>) : UndoTarget
    data class AskAction(val snapshot: GeminiTalkController.AskActionSnapshot) : UndoTarget
    data class PlanCard(val snapshot: GeminiTalkController.PlanActionSnapshot) : UndoTarget
}

/** W72: Shared helper opening exact-alarm or notification settings when the phone blocks a reminder. */
internal fun openAlertPermissionSettings(context: android.content.Context, errorText: String?) {
    val lower = errorText.orEmpty().lowercase()
    if ("exact alarm" in lower || "alarm" in lower) {
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                val i = android.content.Intent(
                    android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    android.net.Uri.parse("package:${context.packageName}"),
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
            } else {
                openNotificationSettings(context)
            }
        }.onFailure { openNotificationSettings(context) }
    } else {
        openNotificationSettings(context)
    }
}

/**
 * W72 agreed: Standalone confirmation card shown at the top of home after tapping "Remind me",
 * completely separate from "Can't tell".
 * - Only shows "Will ring: <name>, <time> (Once)" once the phone accepted the alarm.
 * - Main "Got it" closes quietly (reminder stays reachable under "See kept plans (N)").
 * - Small "Undo" cancels the alarm and restores the offer to PENDING.
 * - If blocked: "Reminder is not set." + calm reason + "Allow" (and quiet "Got it").
 */
@Composable
internal fun ReminderConfirmCard(
    result: GeminiTalkController.ConfirmResult,
    onGotIt: () -> Unit,
    onUndo: (GeminiTalkController.UndoSnapshot) -> Unit,
    onAllow: (String) -> Unit,
    inTalk: Boolean = false,
    inHeavyMoment: Boolean = false,
    heavyPaused: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val look = LocalLook.current
    val talkRev = GeminiTalkStore.revision.observe()
    var billDeclinedForId by remember { mutableStateOf<String?>(null) }
    LivingCard(modifier = modifier.widthIn(max = 520.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (result) {
                is GeminiTalkController.ConfirmResult.Armed -> {
                    val undo = result.undo
                    val coachId = result.coachItemId
                    val liveCoach = remember(coachId, talkRev) {
                        coachId?.let { id -> GeminiTalkStore.coachItems(context).firstOrNull { it.id == id } }
                    }
                    val billWords = result.words ?: liveCoach?.title.orEmpty()
                    val billNotifsOff = remember(coachId, talkRev) { BillFollowUps.notificationsOff(context) }
                    val askBill = coachId != null && billDeclinedForId != coachId && BillFollowUp.shouldAsk(
                        words = billWords,
                        alreadyOptedIn = liveCoach?.billFollowUp == true,
                        alreadySent = liveCoach?.billFollowUpSent == true,
                        inTalk = inTalk,
                        inHeavyMoment = inHeavyMoment || DistressCheck.isHeavy(billWords),
                        heavyPaused = heavyPaused,
                        notificationsOff = billNotifsOff,
                    )
                    Text(result.message, style = LivingType.title, color = look.go)
                    if (liveCoach?.billFollowUp == true && !liveCoach.billFollowUpSent) {
                        val anchor = liveCoach.billLastRangAtMs ?: liveCoach.preNudgeAtMs ?: liveCoach.dueMs ?: System.currentTimeMillis()
                        val nextAt = liveCoach.billFollowUpAtMs ?: BillFollowUps.nextMorningAfter(context, anchor)
                        Text(
                            BillFollowUp.confirmedLine(PhoneFaint.formatDateLabel(nextAt)),
                            style = LivingType.small,
                            color = look.muted,
                        )
                    } else if (askBill && coachId != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(BillFollowUp.QUESTION, style = LivingType.body, color = look.text)
                            LivingButtons {
                                LivingButton(BillFollowUp.ACTION_YES, primary = true, tone = LivingTone.GO) {
                                    BillFollowUps.enableForCoach(context, coachId, true)
                                }
                                LivingButton(BillFollowUp.ACTION_NO) {
                                    billDeclinedForId = coachId
                                    BillFollowUps.enableForCoach(context, coachId, false)
                                }
                            }
                        }
                    }
                    LivingButtons {
                        LivingButton(ReminderAsk.ACTION_GOT_IT, primary = !askBill, tone = if (askBill) LivingTone.NEUTRAL else LivingTone.GO) {
                            onGotIt()
                        }
                        if (undo != null) {
                            LivingButton(ReminderAsk.ACTION_UNDO) {
                                onUndo(undo)
                            }
                        }
                    }
                }
                is GeminiTalkController.ConfirmResult.CannotAlert -> {
                    val undo = result.undo
                    Text(ReminderAsk.NOT_SET_TITLE, style = LivingType.title, color = look.amber)
                    Text(calmCoachError(result.error), style = LivingType.body, color = look.text)
                    LivingButtons {
                        LivingButton(ReminderAsk.ACTION_ALLOW, primary = true, tone = LivingTone.GO) {
                            onAllow(result.error)
                        }
                        if (undo != null) {
                            LivingButton(ReminderAsk.ACTION_UNDO) {
                                onUndo(undo)
                            }
                        }
                        LivingButton(ReminderAsk.ACTION_GOT_IT) {
                            onGotIt()
                        }
                    }
                }
                GeminiTalkController.ConfirmResult.NeedsTime -> Unit
            }
            when (result) {
                is GeminiTalkController.ConfirmResult.Armed ->
                    CardReply(result.coachItemId?.let { "coach:$it" } ?: "card:reminder-set", result.words)
                is GeminiTalkController.ConfirmResult.CannotAlert -> CardReply("card:reminder-not-set")
                GeminiTalkController.ConfirmResult.NeedsTime -> Unit
            }
        }
    }
}

/**
 * W72 agreed: Separate lower card for the memory-save state after a reminder is set.
 * - Never says "Couldn't save" unless known ([GeminiTalk.SaveStatus.NOT_SAVED]).
 * - No primary-looking button (both "Set up saving" and "Not now" stay quiet/secondary).
 * - No "Check now", "Keep on phone", or "Dismiss".
 * - Survives stopping halfway through setup; says "Working" only after a real save.
 */
@Composable
internal fun MemorySaveNoticeCard(
    message: String,
    isWorking: Boolean,
    readyToTestSend: Boolean,
    onSetUpSaving: () -> Unit,
    onSendSavedWords: () -> Unit,
    onNotNow: () -> Unit,
    onGotIt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLook.current
    LivingCard(modifier = modifier.widthIn(max = 520.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = message,
                style = LivingType.body,
                color = if (isWorking) look.go else look.text,
            )
            LivingButtons {
                when {
                    isWorking -> LivingButton(ReminderAsk.ACTION_GOT_IT) { onGotIt() }
                    readyToTestSend -> {
                        LivingButton(ReminderAsk.ACTION_SEND_SAVED_WORDS) { onSendSavedWords() }
                        LivingButton(ReminderAsk.ACTION_NOT_NOW) { onNotNow() }
                    }
                    else -> {
                        LivingButton(ReminderAsk.ACTION_SET_UP_SAVING) { onSetUpSaving() }
                        LivingButton(ReminderAsk.ACTION_NOT_NOW) { onNotNow() }
                    }
                }
            }
            CardReply("card:save-notice")
        }
    }
}

/**
 * W65 (Agreed 2026-12-25) + W72: One calm "Needs you" card on home.
 * - Shows ONE item by default; `"1 other thing needs you"` / `"N other things need you"` opens all.
 * - Order (via [NeedsYou.decide]): reminder ahead -> save unconfirmed (W59, only before a reminder is set) ->
 *   reminder passed -> can't alert you (future armError) -> existing small/safe flags.
 * - Reminder confirmation ("Will ring...") lives in its own standalone [ReminderConfirmCard] (never merged here).
 * - Calm wording only: never "missed", "overdue", "failed", or "you forgot"; never red.
 * - Hidden while locked, in Payment mode, during an active talk, or on distress (enforced by caller).
 */
@Composable
internal fun NeedsYouCard(
    vm: JarvisViewModel,
    host: LivingHost,
    items: List<NeedsYou.Item>,
    pendingTalk: GeminiTalkStore.PendingTalk,
    pendingVerdict: GeminiTalk.SaveVerdict,
    pendingAskForTalk: ReminderAsk.Ask?,
    canReadMemory: Boolean,
    wordsStillKept: Boolean,
    hasKeptPlanForPending: Boolean,
    didNotRingByKey: Map<String, GeminiTalk.CoachItem>,
    askWordsByKey: Map<String, String> = emptyMap(),
    askKeptItemIdsByKey: Map<String, String> = emptyMap(),
    savedPlanIds: Set<String> = emptySet(),
    questionsCount: Int = 0,
    handoverCount: Int = 0,
    todayIso: String,
    nowMs: Long,
    showAll: Boolean,
    onToggleShowAll: () -> Unit,
    onFixNeedKey: (String) -> Unit,
    onOpenKeepForPending: () -> Unit,
    onUndoMemoryIgnore: () -> Unit,
    onSnoozeMemoryIgnore: () -> Unit,
    onConfirmResult: (GeminiTalkController.ConfirmResult, String?) -> Unit = { _, _ -> },
    stillToDo: TimedReminders.Unanswered = TimedReminders.Unanswered(emptyList(), emptyList()),
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val look = LocalLook.current
    var pickingForKey by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var undoTarget by remember { mutableStateOf<UndoTarget?>(null) }
    var showStillMore by rememberSaveable { mutableStateOf(false) }
    var showStillOlder by rememberSaveable { mutableStateOf(false) }
    var pickingStillId by remember { mutableStateOf<String?>(null) }
    var stillErrorById by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(stillToDo.recent.size) { if (stillToDo.recent.size <= 1) showStillMore = false }
    LaunchedEffect(stillToDo.older.isEmpty()) { if (stillToDo.older.isEmpty()) showStillOlder = false }

    fun handleUndo(target: UndoTarget) {
        when (target) {
            is UndoTarget.Ask -> GeminiTalkController.undoSnoozeReminderAsk(context, target.askId)
            is UndoTarget.CardKey -> GeminiTalkStore.clearNeedsYouSnooze(context, target.key)
            is UndoTarget.MemorySignedOut -> onUndoMemoryIgnore()
            is UndoTarget.TypedReminder -> {
                vm.jarvis.agent.timedReminders.restore(target.reminder)
                // does nothing when the button was "not needed" rather than "done"
                com.kbhatiya999.jarvis.TurnBookBox.notDoneReminder(context, target.reminder)
            }
            is UndoTarget.TypedReminders -> vm.jarvis.agent.timedReminders.restoreAll(target.reminders)
            is UndoTarget.AskAction -> GeminiTalkController.undoAskAction(context, target.snapshot)
            is UndoTarget.PlanCard -> GeminiTalkController.undoCardPlanAction(context, target.snapshot)
        }
        undoTarget = null
        statusMessage = null
    }

    fun openAlertFix(errorText: String?) = openAlertPermissionSettings(context, errorText)

    fun handleConfirm(res: GeminiTalkController.ConfirmResult, fallbackPickKey: String, savedWords: String? = null) {
        when (res) {
            is GeminiTalkController.ConfirmResult.Armed -> {
                pickingForKey = null
                undoTarget = null
                statusMessage = null
                onConfirmResult(res, savedWords)
            }
            is GeminiTalkController.ConfirmResult.CannotAlert -> {
                pickingForKey = null
                undoTarget = null
                statusMessage = null
                onConfirmResult(res, savedWords)
            }
            GeminiTalkController.ConfirmResult.NeedsTime -> {
                pickingForKey = fallbackPickKey
            }
        }
    }

    val statusLine = statusMessage
    val undo = undoTarget
    if (items.isEmpty()) {
        if (statusLine != null || undo != null) {
            LivingCard(modifier = modifier.widthIn(max = 520.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        statusLine ?: "Hidden for now.",
                        style = LivingType.small,
                        color = look.muted,
                        modifier = Modifier.weight(1f),
                    )
                    if (undo != null) {
                        LivingButton(ReminderAsk.ACTION_UNDO) { handleUndo(undo) }
                    } else {
                        LivingButton(ReminderAsk.ACTION_GOT_IT) { statusMessage = null }
                    }
                }
            }
        }
        return
    }

    val visible = if (showAll) items else items.take(1)
    LivingCard(modifier = modifier.widthIn(max = 520.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (statusLine != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        statusLine,
                        style = LivingType.small,
                        color = look.muted,
                        modifier = Modifier.weight(1f),
                    )
                    if (undo != null) {
                        LivingButton(ReminderAsk.ACTION_UNDO) { handleUndo(undo) }
                    } else {
                        LivingButton(ReminderAsk.ACTION_GOT_IT) { statusMessage = null }
                    }
                }
            }

            visible.forEachIndexed { idx, item ->
                if (idx > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(look.line))
                if (item.kind == NeedsYou.Kind.STILL_TO_DO) {
                    StillToDoSection(
                        stillToDo = stillToDo,
                        nowMs = nowMs,
                        showMore = showStillMore,
                        showOlder = showStillOlder,
                        pickingForId = pickingStillId,
                        errorById = stillErrorById,
                        onToggleMore = { showStillMore = !showStillMore },
                        onToggleOlder = { showStillOlder = !showStillOlder },
                        onTogglePick = { id ->
                            pickingStillId = if (pickingStillId == id) null else id
                        },
                        onDone = { r ->
                            val tr = vm.jarvis.agent.timedReminders
                            if (tr.dismiss(r.id)) {
                                com.kbhatiya999.jarvis.TurnBookBox.doneReminder(context, r)
                                TypedReminderActions.cancelNotice(context, r.id)
                                if (pickingStillId == r.id) pickingStillId = null
                                stillErrorById = stillErrorById - r.id
                                undoTarget = UndoTarget.TypedReminder(r)
                                statusMessage = ReminderAsk.DONE_STATUS
                            }
                        },
                        onLater = { r ->
                            val tr = vm.jarvis.agent.timedReminders
                            val now = System.currentTimeMillis()
                            val laterAt = VoiceSnapshot.nextQuietEndMs(context, now + KeptPlan.LATER_MS)
                            val carriedBillAt = if (r.billFollowUp && !r.billFollowUpSent) {
                                BillFollowUps.nextMorningAfter(context, laterAt)
                            } else {
                                null
                            }
                            when (val res = tr.addAt(
                                text = r.text,
                                atMs = laterAt,
                                aboutId = r.aboutId,
                                billFollowUp = r.billFollowUp,
                                billFollowUpSent = r.billFollowUpSent,
                                billFollowUpAt = carriedBillAt,
                            )) {
                                is TimedReminders.Result.Ok -> {
                                    KeptWordsBox.follow(
                                        context,
                                        KeptWords.thingOfReminder(r.id, r.aboutId),
                                        KeptWords.thingOfReminder(res.reminder.id, res.reminder.aboutId),
                                    )
                                    if (res.reminder.id != r.id) tr.dismiss(r.id)
                                    TypedReminderActions.cancelNotice(context, r.id)
                                    if (pickingStillId == r.id) pickingStillId = null
                                    stillErrorById = stillErrorById - r.id
                                    undoTarget = null
                                    statusMessage = TypedReminderActions.formatWillRemindAt(res.reminder.at, now)
                                }
                                is TimedReminders.Result.Error -> {
                                    stillErrorById = stillErrorById + (r.id to res.message)
                                }
                            }
                        },
                        onDrop = { r ->
                            val tr = vm.jarvis.agent.timedReminders
                            if (tr.dismiss(r.id)) {
                                TypedReminderActions.cancelNotice(context, r.id)
                                if (pickingStillId == r.id) pickingStillId = null
                                stillErrorById = stillErrorById - r.id
                                undoTarget = UndoTarget.TypedReminder(r)
                                statusMessage = ReminderAsk.MARKED_NOT_NEEDED
                            }
                        },
                        onChangeTime = { r, newMs ->
                            val tr = vm.jarvis.agent.timedReminders
                            val now = System.currentTimeMillis()
                            val carriedBillAt = if (r.billFollowUp && !r.billFollowUpSent) {
                                BillFollowUps.nextMorningAfter(context, newMs)
                            } else {
                                null
                            }
                            when (val res = tr.addAt(
                                text = r.text,
                                atMs = newMs,
                                aboutId = r.aboutId,
                                billFollowUp = r.billFollowUp,
                                billFollowUpSent = r.billFollowUpSent,
                                billFollowUpAt = carriedBillAt,
                            )) {
                                is TimedReminders.Result.Ok -> {
                                    KeptWordsBox.follow(
                                        context,
                                        KeptWords.thingOfReminder(r.id, r.aboutId),
                                        KeptWords.thingOfReminder(res.reminder.id, res.reminder.aboutId),
                                    )
                                    if (res.reminder.id != r.id) tr.dismiss(r.id)
                                    TypedReminderActions.cancelNotice(context, r.id)
                                    pickingStillId = null
                                    stillErrorById = stillErrorById - r.id
                                    undoTarget = null
                                    statusMessage = TypedReminderActions.formatWillRemindAt(res.reminder.at, now)
                                }
                                is TimedReminders.Result.Error -> {
                                    stillErrorById = stillErrorById + (r.id to res.message)
                                }
                            }
                        },
                        onClearOlder = {
                            val tr = vm.jarvis.agent.timedReminders
                            val changed = tr.dismissAll(stillToDo.older.map { it.id }.toSet())
                            if (changed.isNotEmpty()) {
                                changed.forEach { TypedReminderActions.cancelNotice(context, it.id) }
                                val changedIds = changed.map { it.id }.toSet()
                                if (pickingStillId in changedIds) pickingStillId = null
                                stillErrorById = stillErrorById - changedIds
                                showStillOlder = false
                                undoTarget = UndoTarget.TypedReminders(changed)
                                statusMessage = NeedsYou.olderMarkedNotNeededMessage(changed.size)
                            }
                        },
                    )
                    return@forEachIndexed
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = item.title,
                        style = if (visible.size == 1) LivingType.title else LivingType.body.copy(fontWeight = FontWeight.Medium),
                        color = look.text,
                    )
                    if (item.detail.isNotBlank()) {
                        Text(item.detail, style = LivingType.body, color = look.text)
                    }
                    item.extraNote?.takeIf { it.isNotBlank() }?.let { note ->
                        Text(note, style = LivingType.small, color = look.muted)
                    }

                    val isPickingHere = pickingForKey == item.key
                    LivingButtons {
                        when (item.kind) {
                            NeedsYou.Kind.STILL_TO_DO -> Unit
                            NeedsYou.Kind.REMINDER_AHEAD -> {
                                val askId = item.key.removePrefix("ask:")
                                val isPickTime = item.actionLabel == ReminderAsk.ACTION_PICK_TIME
                                LivingButton(
                                    label = item.actionLabel,
                                    primary = true,
                                    tone = LivingTone.GO,
                                ) {
                                    if (isPickTime) {
                                        pickingForKey = if (isPickingHere) null else item.key
                                    } else {
                                        handleConfirm(
                                            GeminiTalkController.confirmReminderAsk(context, askId),
                                            fallbackPickKey = item.key,
                                            savedWords = askWordsByKey[item.key],
                                        )
                                    }
                                }
                                LivingButton(ReminderAsk.ACTION_NO) {
                                    pickingForKey = null
                                    undoTarget = null
                                    statusMessage = null
                                    GeminiTalkController.refuseReminderAsk(context, askId)
                                }
                                if (item.canNotNow) {
                                    LivingButton(ReminderAsk.ACTION_NOT_NOW) {
                                        pickingForKey = null
                                        if (GeminiTalkController.snoozeReminderAsk(context, askId, nowMs, todayIso)) {
                                            undoTarget = UndoTarget.Ask(askId)
                                            statusMessage = "Hidden for now."
                                        }
                                    }
                                }
                            }
                            NeedsYou.Kind.SAVE_UNCONFIRMED -> {
                                val cantTellAction = GeminiTalk.cantTellAction(
                                    status = pendingVerdict.status,
                                    canReadMemory = canReadMemory,
                                    reminderAsked = pendingAskForTalk != null,
                                )
                                LivingButton(
                                    label = item.actionLabel,
                                    primary = true,
                                    tone = LivingTone.GO,
                                ) {
                                    when (cantTellAction) {
                                        GeminiTalk.CantTellAction.CHECK_NOW -> {
                                            statusMessage = "Checking memory\u2026"
                                            undoTarget = null
                                            GeminiTalkController.checkNow(context) { msg ->
                                                if (msg != null) statusMessage = msg else statusMessage = null
                                            }
                                        }
                                        GeminiTalk.CantTellAction.REMIND_ANYWAY -> {
                                            val ask = pendingAskForTalk
                                            if (ask != null && ask.dueMs?.let { it > System.currentTimeMillis() } == true) {
                                                handleConfirm(
                                                    GeminiTalkController.confirmReminderAsk(context, ask.id),
                                                    fallbackPickKey = item.key,
                                                    savedWords = ask.words,
                                                )
                                            } else {
                                                pickingForKey = if (isPickingHere) null else item.key
                                            }
                                        }
                                        GeminiTalk.CantTellAction.OPEN_GEMINI -> {
                                            val msg = GeminiTalkController.openGeminiOnly(context)
                                            if (!msg.startsWith("Gemini is open") && !msg.startsWith("Opening Gemini")) {
                                                undoTarget = null
                                                statusMessage = msg
                                            }
                                        }
                                        null -> {
                                            if (pendingVerdict.offerOtherChannel == GeminiTalk.Channel.WEB) {
                                                GeminiTalkController.retryOtherWay(context) { res ->
                                                    undoTarget = null
                                                    statusMessage = res.message
                                                }
                                            } else {
                                                onOpenKeepForPending()
                                            }
                                        }
                                    }
                                }
                                if (item.canNotNow) {
                                    LivingButton(ReminderAsk.ACTION_NOT_NOW) {
                                        GeminiTalkStore.snoozeNeedsYou(context, item.key, todayIso)
                                        undoTarget = UndoTarget.CardKey(item.key)
                                        statusMessage = "Hidden for now."
                                    }
                                }
                            }
                            NeedsYou.Kind.REMINDER_PASSED -> {
                                val isAsk = item.key.startsWith("ask_passed:")
                                val rawId = if (isAsk) item.key.removePrefix("ask_passed:") else item.key.removePrefix("coach_missed:")
                                val isSavedPlan = if (isAsk) {
                                    askKeptItemIdsByKey[item.key]?.let { it in savedPlanIds } == true
                                } else {
                                    rawId in savedPlanIds
                                }
                                LivingButton(
                                    label = ReminderAsk.ACTION_NEW_TIME,
                                    primary = true,
                                    tone = LivingTone.GO,
                                ) {
                                    pickingForKey = if (isPickingHere) null else item.key
                                }
                                LivingButton(ReminderAsk.ACTION_DONE) {
                                    pickingForKey = null
                                    if (isAsk) {
                                        val snap = GeminiTalkController.doneReminderAskWithSnapshot(context, rawId)
                                        undoTarget = snap?.let { UndoTarget.AskAction(it) }
                                    } else {
                                        val snap = GeminiTalkController.doneReminderForCard(context, rawId)
                                        undoTarget = UndoTarget.PlanCard(snap)
                                    }
                                    statusMessage = ReminderAsk.DONE_STATUS
                                }
                                if (isSavedPlan) {
                                    LivingButton(KeptPlan.STOP_REMINDER) {
                                        pickingForKey = null
                                        if (isAsk) {
                                            val snap = GeminiTalkController.stopReminderAskWithSnapshot(context, rawId)
                                            undoTarget = snap?.let { UndoTarget.AskAction(it) }
                                        } else {
                                            val snap = GeminiTalkController.stopReminderForCard(context, rawId)
                                            undoTarget = UndoTarget.PlanCard(snap)
                                        }
                                        statusMessage = ReminderAsk.REMINDER_STOPPED_PLAN_KEPT
                                    }
                                } else {
                                    LivingButton(ReminderAsk.ACTION_DROP) {
                                        pickingForKey = null
                                        if (isAsk) {
                                            val snap = GeminiTalkController.dropReminderAskWithSnapshot(context, rawId)
                                            undoTarget = snap?.let { UndoTarget.AskAction(it) }
                                        } else {
                                            val snap = GeminiTalkController.stopReminderForCard(context, rawId)
                                            undoTarget = UndoTarget.PlanCard(snap)
                                        }
                                        statusMessage = ReminderAsk.MARKED_NOT_NEEDED
                                    }
                                }
                            }
                            NeedsYou.Kind.CANT_ALERT -> {
                                // Blocker 4: Future reminder with arm error — plain "can't alert you" + Fix, never Done/Drop.
                                LivingButton(item.actionLabel, primary = true, tone = LivingTone.GO) {
                                    openAlertFix(item.detail)
                                }
                                if (item.canNotNow) {
                                    LivingButton(ReminderAsk.ACTION_NOT_NOW) {
                                        GeminiTalkStore.snoozeNeedsYou(context, item.key, todayIso)
                                        undoTarget = UndoTarget.CardKey(item.key)
                                        statusMessage = "Hidden for now."
                                    }
                                }
                            }
                            NeedsYou.Kind.PERMISSION_OFF, NeedsYou.Kind.SETUP_UNFINISHED -> {
                                LivingButton(item.actionLabel, primary = true, tone = LivingTone.GO) {
                                    onFixNeedKey(item.key)
                                    val route = item.route
                                    if (route != null && !com.kbhatiya999.jarvis.core.SetupGate.Need.entries.any { it.name == item.key }) {
                                        vm.open(route, "settings")
                                    }
                                }
                                if (item.canNotNow) {
                                    LivingButton(ReminderAsk.ACTION_NOT_NOW) {
                                        GeminiTalkStore.snoozeNeedsYou(context, item.key, todayIso)
                                        undoTarget = UndoTarget.CardKey(item.key)
                                        statusMessage = "Hidden for now."
                                    }
                                }
                            }
                            NeedsYou.Kind.MODEL_LIMIT -> {
                                LivingButton(item.actionLabel, primary = true, tone = LivingTone.GO) {
                                    Redraw.requestTypeReminder()
                                }
                                SmallQuietAction(NeedsYou.ACTION_MORE) {
                                    vm.open("accounts", vm.screen)
                                }
                                SmallQuietAction(HeavyMoment.HELP_NOW_LABEL) {
                                    com.kbhatiya999.jarvis.HeavyMomentStore.openHelpNow()
                                }
                                if (item.canNotNow) {
                                    LivingButton(ReminderAsk.ACTION_NOT_NOW) {
                                        GeminiTalkStore.snoozeNeedsYou(context, item.key, todayIso)
                                        undoTarget = UndoTarget.CardKey(item.key)
                                        statusMessage = "Hidden for now."
                                    }
                                }
                            }
                            NeedsYou.Kind.QUESTION_WAITING, NeedsYou.Kind.HANDOVER_WAITING -> {
                                LivingButton(item.actionLabel, primary = true, tone = LivingTone.GO) {
                                    host.open(LivingRoute.Handover)
                                }
                                if (item.canNotNow) {
                                    LivingButton(ReminderAsk.ACTION_NOT_NOW) {
                                        GeminiTalkStore.snoozeNeedsYou(context, item.key, todayIso)
                                        undoTarget = UndoTarget.CardKey(item.key)
                                        statusMessage = "Hidden for now."
                                    }
                                }
                            }
                            NeedsYou.Kind.MEMORY_SIGNED_OUT -> {
                                LivingButton(item.actionLabel, primary = true, tone = LivingTone.GO) {
                                    vm.open(item.route ?: "memory", vm.screen)
                                }
                                if (item.canNotNow) {
                                    LivingButton(ReminderAsk.ACTION_NOT_NOW) {
                                        onSnoozeMemoryIgnore()
                                        undoTarget = UndoTarget.MemorySignedOut(todayIso)
                                        statusMessage = "Hidden for now."
                                    }
                                }
                            }
                        }
                    }

                    if (isPickingHere) {
                        DateWordsField(baseMs = System.currentTimeMillis(), defaultMinute = 9 * 60) { pickedMs ->
                            val result: GeminiTalkController.ConfirmResult = when (item.kind) {
                                NeedsYou.Kind.REMINDER_AHEAD -> {
                                    val askId = item.key.removePrefix("ask:")
                                    GeminiTalkController.confirmReminderAsk(context, askId, remindAtMsOverride = pickedMs)
                                }
                                NeedsYou.Kind.SAVE_UNCONFIRMED -> {
                                    val ask = pendingAskForTalk
                                    if (ask != null) {
                                        GeminiTalkController.confirmReminderAsk(context, ask.id, remindAtMsOverride = pickedMs)
                                    } else if (pendingTalk.words.isNotBlank()) {
                                        val prevFaint = pendingTalk.keptItemId?.let { id -> PhoneFaint.list(context).firstOrNull { it.id == id } }
                                        val prevCoach = pendingTalk.keptItemId?.let { id -> GeminiTalkStore.coachItems(context).firstOrNull { it.id == id } }
                                        val safePicked = VoiceSnapshot.nextQuietEndMs(context, pickedMs)
                                        val nowPick = System.currentTimeMillis()
                                        val hadAlarmBefore = prevCoach != null && KeptPlan.hasScheduledReminder(
                                            preNudgeAtMs = prevCoach.preNudgeAtMs,
                                            preNudgeSent = prevCoach.preNudgeSent,
                                            remindersUndone = prevCoach.remindersUndone,
                                            needsConfirm = prevCoach.needsConfirm,
                                            answer = prevCoach.answer,
                                            nowMs = nowPick,
                                        )
                                        val (saved, armErr) = GeminiTalkController.keepPlanWithResult(
                                            context = context,
                                            rawWords = pendingTalk.words,
                                            selectedDateMs = pickedMs,
                                            remindAtMs = safePicked,
                                            reminderMode = GeminiTalkController.ReminderMode.SET,
                                            source = KeptPlan.SOURCE_GEMINI,
                                            existingId = pendingTalk.keptItemId,
                                            reminderLevel = KeptPlan.ReminderLevel.ONCE,
                                            levelEdited = true,
                                        )
                                        if (saved != null) {
                                            GeminiTalkController.markPendingKept(context, pendingTalk.attemptId, saved)
                                            val undoSnap = GeminiTalkController.UndoSnapshot(
                                                ask = null,
                                                coachItemId = saved.id,
                                                prevCoachItem = prevCoach,
                                                prevFaintDateMs = prevFaint?.dateMs,
                                                prevFaintDateLabel = prevFaint?.dateLabel,
                                                hadFaintBefore = prevFaint != null,
                                                hadScheduledAlarmBefore = hadAlarmBefore,
                                            )
                                            if (!armErr.isNullOrBlank()) {
                                                GeminiTalkController.ConfirmResult.CannotAlert(armErr, undo = undoSnap)
                                            } else {
                                                GeminiTalkController.ConfirmResult.Armed(
                                                    message = ReminderAsk.willRingLine(pendingTalk.words, PhoneFaint.formatDateLabel(safePicked)),
                                                    undo = undoSnap,
                                                    coachItemId = saved.id,
                                                    words = pendingTalk.words,
                                                )
                                            }
                                        } else {
                                            GeminiTalkController.ConfirmResult.CannotAlert("Could not keep this on your phone.")
                                        }
                                    } else {
                                        GeminiTalkController.ConfirmResult.NeedsTime
                                    }
                                }
                                NeedsYou.Kind.REMINDER_PASSED -> {
                                    if (item.key.startsWith("ask_passed:")) {
                                        val askId = item.key.removePrefix("ask_passed:")
                                        GeminiTalkController.confirmReminderAsk(context, askId, remindAtMsOverride = pickedMs)
                                    } else {
                                        val cid = item.key.removePrefix("coach_missed:")
                                        if (didNotRingByKey.containsKey(item.key)) {
                                            GeminiTalkController.rescheduleCoachItem(context, cid, pickedMs)
                                        } else {
                                            GeminiTalkController.ConfirmResult.NeedsTime
                                        }
                                    }
                                }
                                else -> GeminiTalkController.ConfirmResult.NeedsTime
                            }
                            if (result is GeminiTalkController.ConfirmResult.NeedsTime) {
                                pickingForKey = null
                                undoTarget = null
                                statusMessage = "Pick a coming time."
                            } else {
                                val exactSavedWords = askWordsByKey[item.key]
                                    ?: pendingTalk.words.takeIf { item.kind == NeedsYou.Kind.SAVE_UNCONFIRMED }
                                handleConfirm(result, fallbackPickKey = item.key, savedWords = exactSavedWords)
                            }
                        }
                    }
                    CardReply(KeptWords.thingOfCard(item.key), item.detail)
                }
            }

            if (items.size > 1) {
                val expandLabel = if (showAll) {
                    "Show less"
                } else {
                    NeedsYou.alsoWaitingLine(
                        hidden = items.drop(1),
                        stillToDoCount = stillToDo.recent.size + stillToDo.older.size,
                        questionCount = questionsCount,
                        handoverCount = handoverCount,
                    )
                }
                QuietExpandLine(expandLabel, onToggleShowAll)
            }
        }
    }
}

/**
 * 145/40.124 Unanswered typed reminders ("Still to do") rendered inside the single [NeedsYouCard].
 * No red, no word "late", no badge; all buttons sized to content.
 */
@Composable
private fun StillToDoSection(
    stillToDo: TimedReminders.Unanswered,
    nowMs: Long,
    showMore: Boolean,
    showOlder: Boolean,
    pickingForId: String?,
    errorById: Map<String, String>,
    onToggleMore: () -> Unit,
    onToggleOlder: () -> Unit,
    onTogglePick: (String) -> Unit,
    onDone: (TimedReminders.Reminder) -> Unit,
    onLater: (TimedReminders.Reminder) -> Unit,
    onDrop: (TimedReminders.Reminder) -> Unit,
    onChangeTime: (TimedReminders.Reminder, Long) -> Unit,
    onClearOlder: () -> Unit,
) {
    val look = LocalLook.current
    val recent = stillToDo.recent
    val older = stillToDo.older
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (recent.isNotEmpty()) {
            Text("Still to do", style = LivingType.small, color = look.muted)
            val first = recent.first()
            StillToDoRow(
                reminder = first,
                isPrimary = true,
                nowMs = nowMs,
                isPicking = pickingForId == first.id,
                errorText = errorById[first.id],
                onTogglePick = { onTogglePick(first.id) },
                onDone = { onDone(first) },
                onLater = { onLater(first) },
                onDrop = { onDrop(first) },
                onPickTime = { ms -> onChangeTime(first, ms) },
            )
            if (recent.size > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SmallQuietAction(if (showMore) "Show less" else NeedsYou.moreRemindersLabel(recent.size - 1), onToggleMore)
                }
                if (showMore) {
                    recent.drop(1).forEachIndexed { idx, r ->
                        if (idx > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(look.line))
                        StillToDoRow(
                            reminder = r,
                            isPrimary = false,
                            nowMs = nowMs,
                            isPicking = pickingForId == r.id,
                            errorText = errorById[r.id],
                            onTogglePick = { onTogglePick(r.id) },
                            onDone = { onDone(r) },
                            onLater = { onLater(r) },
                            onDrop = { onDrop(r) },
                            onPickTime = { ms -> onChangeTime(r, ms) },
                        )
                    }
                }
            }
        }
        if (older.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallQuietAction(if (showOlder) "Hide older" else NeedsYou.olderRemindersLabel(older.size), onToggleOlder)
                if (showOlder) {
                    LivingButton(ReminderAsk.ACTION_OLDER_NOT_NEEDED) { onClearOlder() }
                }
            }
            if (showOlder) {
                older.forEachIndexed { idx, r ->
                    if (idx > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(look.line))
                    StillToDoRow(
                        reminder = r,
                        isPrimary = false,
                        nowMs = nowMs,
                        isPicking = pickingForId == r.id,
                        errorText = errorById[r.id],
                        onTogglePick = { onTogglePick(r.id) },
                        onDone = { onDone(r) },
                        onLater = { onLater(r) },
                        onDrop = { onDrop(r) },
                        onPickTime = { ms -> onChangeTime(r, ms) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StillToDoRow(
    reminder: TimedReminders.Reminder,
    isPrimary: Boolean,
    nowMs: Long,
    isPicking: Boolean,
    errorText: String?,
    onTogglePick: () -> Unit,
    onDone: () -> Unit,
    onLater: () -> Unit,
    onDrop: () -> Unit,
    onPickTime: (Long) -> Unit,
) {
    val look = LocalLook.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClickLabel = "Change time", onClick = onTogglePick)
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = reminder.text,
                style = if (isPrimary) LivingType.title else LivingType.body.copy(fontWeight = FontWeight.Medium),
                color = look.text,
            )
        }
        Text(
            text = formatWasLabel(reminder.at, nowMs),
            style = LivingType.small,
            color = look.muted,
        )
        if (!errorText.isNullOrBlank()) {
            Text(text = errorText, style = LivingType.small, color = look.text)
        }
        LivingButtons {
            LivingButton("Done", primary = true, tone = LivingTone.GO, onClick = onDone)
            LivingButton("Later", onClick = onLater)
            SmallQuietAction(ReminderAsk.ACTION_DROP, onDrop)
        }
        if (isPicking) {
            val defaultMinute = remember(reminder.at) {
                val cal = Calendar.getInstance().apply { timeInMillis = reminder.at }
                cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            }
            DateWordsField(baseMs = System.currentTimeMillis(), defaultMinute = defaultMinute, onPick = onPickTime)
        }
        CardReply(KeptWords.thingOfReminder(reminder.id, reminder.aboutId), reminder.text)
    }
}

@Composable
internal fun SmallQuietAction(label: String, onClick: () -> Unit) {
    val look = LocalLook.current
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = LivingType.small, color = look.muted, maxLines = 1)
    }
}

@Composable
private fun QuietExpandLine(label: String, onClick: () -> Unit) {
    val look = LocalLook.current
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, style = LivingType.small, color = look.text)
    }
}

private fun calendarDayIndex(ms: Long): Long {
    val local = Calendar.getInstance().apply { timeInMillis = ms }
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
    }
    return utc.timeInMillis / (24L * 60L * 60L * 1000L)
}

/** 145/40.124 Plain past-time label: "was 6:00 PM" / "was yesterday 6:00 PM" / "was Tue 6:00 PM" / "was 18 Dec". */
internal fun formatWasLabel(atMs: Long, nowMs: Long): String {
    val daysAgo = calendarDayIndex(nowMs) - calendarDayIndex(atMs)
    return when {
        daysAgo <= 0L -> "was ${PhoneFaint.formatTimeLabel(atMs)}"
        daysAgo == 1L -> "was yesterday ${PhoneFaint.formatTimeLabel(atMs)}"
        daysAgo in 2L..6L -> "was ${SimpleDateFormat("EEE h:mm a", Locale.getDefault()).format(Date(atMs))}"
        else -> "was ${SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(atMs))}"
    }
}

/** Calmly rewords any system armError so W65 never displays "missed", "overdue", "failed", or "you forgot". */
internal fun calmCoachError(raw: String?): String {
    val clean = raw?.trim().orEmpty()
    if (clean.isEmpty()) return "Did not ring yet."
    val lower = clean.lowercase()
    return if (
        "missed" in lower ||
        "overdue" in lower ||
        "failed" in lower ||
        "you forgot" in lower
    ) {
        "Did not ring. Pick a new time."
    } else {
        clean
    }
}
