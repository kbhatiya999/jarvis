package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.GeminiTalkController
import com.kbhatiya999.jarvis.GeminiTalkStore
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.PhoneFaint
import com.kbhatiya999.jarvis.VoiceSnapshot
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.domain.NeedsYou
import com.kbhatiya999.jarvis.domain.ReminderAsk
import com.kbhatiya999.jarvis.openNotificationSettings

internal sealed interface UndoTarget {
    data class Ask(val askId: String) : UndoTarget
    data class CardKey(val key: String) : UndoTarget
    data class MemorySignedOut(val ignoredDayIso: String) : UndoTarget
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
    modifier: Modifier = Modifier,
) {
    val look = LocalLook.current
    LivingCard(modifier = modifier.widthIn(max = 520.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (result) {
                is GeminiTalkController.ConfirmResult.Armed -> {
                    val undo = result.undo
                    Text(result.message, style = LivingType.title, color = look.go)
                    LivingButtons {
                        LivingButton(ReminderAsk.ACTION_GOT_IT, primary = true, tone = LivingTone.GO) {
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
    todayIso: String,
    nowMs: Long,
    showAll: Boolean,
    onToggleShowAll: () -> Unit,
    onFixNeedKey: (String) -> Unit,
    onOpenKeepForPending: () -> Unit,
    onUndoMemoryIgnore: () -> Unit,
    onSnoozeMemoryIgnore: () -> Unit,
    onConfirmResult: (GeminiTalkController.ConfirmResult, String?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val look = LocalLook.current
    var pickingForKey by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var undoTarget by remember { mutableStateOf<UndoTarget?>(null) }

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
                        LivingButton(ReminderAsk.ACTION_UNDO) {
                            when (undo) {
                                is UndoTarget.Ask -> GeminiTalkController.undoSnoozeReminderAsk(context, undo.askId)
                                is UndoTarget.CardKey -> GeminiTalkStore.clearNeedsYouSnooze(context, undo.key)
                                is UndoTarget.MemorySignedOut -> onUndoMemoryIgnore()
                            }
                            undoTarget = null
                            statusMessage = null
                        }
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
                        LivingButton(ReminderAsk.ACTION_UNDO) {
                            when (undo) {
                                is UndoTarget.Ask -> GeminiTalkController.undoSnoozeReminderAsk(context, undo.askId)
                                is UndoTarget.CardKey -> GeminiTalkStore.clearNeedsYouSnooze(context, undo.key)
                                is UndoTarget.MemorySignedOut -> onUndoMemoryIgnore()
                            }
                            undoTarget = null
                            statusMessage = null
                        }
                    } else {
                        LivingButton(ReminderAsk.ACTION_GOT_IT) { statusMessage = null }
                    }
                }
            }

            visible.forEach { item ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = item.title,
                        style = if (visible.size == 1) LivingType.title else LivingType.body.copy(fontWeight = FontWeight.Medium),
                        color = if (item.kind == NeedsYou.Kind.MODEL_LIMIT) look.amber else look.text,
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
                                if (!hasKeptPlanForPending && item.actionLabel != "Keep on phone") {
                                    LivingButton("Keep on phone") { onOpenKeepForPending() }
                                }
                                if (item.canNotNow) {
                                    LivingButton(ReminderAsk.ACTION_NOT_NOW) {
                                        GeminiTalkStore.snoozeNeedsYou(context, item.key, todayIso)
                                        undoTarget = UndoTarget.CardKey(item.key)
                                        statusMessage = "Hidden for now."
                                    }
                                }
                                LivingButton("Dismiss") {
                                    pickingForKey = null
                                    undoTarget = null
                                    statusMessage = null
                                    GeminiTalkController.dismissPending(context)
                                }
                            }
                            NeedsYou.Kind.REMINDER_PASSED -> {
                                val isAsk = item.key.startsWith("ask_passed:")
                                val rawId = if (isAsk) item.key.removePrefix("ask_passed:") else item.key.removePrefix("coach_missed:")
                                LivingButton(
                                    label = ReminderAsk.ACTION_NEW_TIME,
                                    primary = true,
                                    tone = LivingTone.GO,
                                ) {
                                    pickingForKey = if (isPickingHere) null else item.key
                                }
                                LivingButton(ReminderAsk.ACTION_DONE) {
                                    pickingForKey = null
                                    undoTarget = null
                                    statusMessage = null
                                    if (isAsk) GeminiTalkController.doneReminderAsk(context, rawId)
                                    else GeminiTalkController.doneReminder(context, rawId)
                                }
                                LivingButton(ReminderAsk.ACTION_DROP) {
                                    pickingForKey = null
                                    undoTarget = null
                                    statusMessage = null
                                    if (isAsk) GeminiTalkController.dropReminderAsk(context, rawId)
                                    else GeminiTalkController.stopReminder(context, rawId)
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
                                    vm.open("accounts", vm.screen)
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
                }
            }

            if (items.size > 1) {
                LivingButtons {
                    LivingButton(if (showAll) "Show less" else NeedsYou.moreLabel(items.size - 1)) {
                        onToggleShowAll()
                    }
                }
            }
        }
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
