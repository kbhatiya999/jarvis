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

/**
 * W65 (Agreed 2026-12-25): One calm "Needs you" card on home.
 * - Shows ONE item by default; `"N more"` opens ALL remaining items (soonest first, none vanish).
 * - Order (via [NeedsYou.decide]): reminder ahead -> save unconfirmed (W59) -> reminder passed / did not ring ->
 *   existing small/safe flags.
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
    todayIso: String,
    nowMs: Long,
    showAll: Boolean,
    onToggleShowAll: () -> Unit,
    onFixNeedKey: (String) -> Unit,
    onOpenKeepForPending: () -> Unit,
    onUndoMemoryIgnore: () -> Unit,
    onSnoozeMemoryIgnore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val look = LocalLook.current
    var pickingForKey by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsWarning by remember { mutableStateOf(false) }
    var statusOffersFix by remember { mutableStateOf(false) }
    var undoTarget by remember { mutableStateOf<UndoTarget?>(null) }

    fun openAlertFix(errorText: String?) {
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

    fun applyConfirmResult(res: GeminiTalkController.ConfirmResult, fallbackPickKey: String) {
        when (res) {
            is GeminiTalkController.ConfirmResult.Armed -> {
                pickingForKey = null
                undoTarget = null
                statusIsWarning = false
                statusOffersFix = false
                statusMessage = "${res.message} (Once)"
            }
            is GeminiTalkController.ConfirmResult.CannotAlert -> {
                pickingForKey = null
                undoTarget = null
                statusIsWarning = true
                statusOffersFix = true
                statusMessage = calmCoachError(res.error)
            }
            GeminiTalkController.ConfirmResult.NeedsTime -> {
                pickingForKey = fallbackPickKey
                statusIsWarning = false
                statusOffersFix = false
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
                        color = if (statusIsWarning) look.amber else look.muted,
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
                            statusIsWarning = false
                            statusOffersFix = false
                        }
                    } else if (statusOffersFix) {
                        LivingButton("Fix") {
                            openAlertFix(statusLine)
                            statusMessage = null
                            statusIsWarning = false
                            statusOffersFix = false
                        }
                    } else {
                        LivingButton("Got it") {
                            statusMessage = null
                            statusIsWarning = false
                            statusOffersFix = false
                        }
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
                        color = if (statusIsWarning) look.amber else look.go,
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
                            statusIsWarning = false
                            statusOffersFix = false
                        }
                    } else if (statusOffersFix) {
                        LivingButton("Fix") {
                            openAlertFix(statusLine)
                            statusMessage = null
                            statusIsWarning = false
                            statusOffersFix = false
                        }
                    } else {
                        LivingButton("Got it") {
                            statusMessage = null
                            statusIsWarning = false
                            statusOffersFix = false
                        }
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
                                        applyConfirmResult(
                                            GeminiTalkController.confirmReminderAsk(context, askId),
                                            fallbackPickKey = item.key,
                                        )
                                    }
                                }
                                LivingButton(ReminderAsk.ACTION_NO) {
                                    pickingForKey = null
                                    undoTarget = null
                                    statusMessage = null
                                    statusIsWarning = false
                                    statusOffersFix = false
                                    GeminiTalkController.refuseReminderAsk(context, askId)
                                }
                                if (item.canNotNow) {
                                    LivingButton(ReminderAsk.ACTION_NOT_NOW) {
                                        pickingForKey = null
                                        if (GeminiTalkController.snoozeReminderAsk(context, askId, nowMs, todayIso)) {
                                            undoTarget = UndoTarget.Ask(askId)
                                            statusIsWarning = false
                                            statusOffersFix = false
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
                                                applyConfirmResult(
                                                    GeminiTalkController.confirmReminderAsk(context, ask.id),
                                                    fallbackPickKey = item.key,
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
                                    statusIsWarning = false
                                    statusOffersFix = false
                                    if (isAsk) GeminiTalkController.doneReminderAsk(context, rawId)
                                    else GeminiTalkController.doneReminder(context, rawId)
                                }
                                LivingButton(ReminderAsk.ACTION_DROP) {
                                    pickingForKey = null
                                    undoTarget = null
                                    statusMessage = null
                                    statusIsWarning = false
                                    statusOffersFix = false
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
                                        statusIsWarning = false
                                        statusOffersFix = false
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
                                        val safePicked = VoiceSnapshot.nextQuietEndMs(context, pickedMs)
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
                                            if (!armErr.isNullOrBlank()) {
                                                GeminiTalkController.ConfirmResult.CannotAlert(armErr)
                                            } else {
                                                GeminiTalkController.ConfirmResult.Armed("Will ring: ${PhoneFaint.formatDateLabel(safePicked)}")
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
                                statusIsWarning = false
                                statusOffersFix = false
                                statusMessage = "Pick a coming time."
                            } else {
                                applyConfirmResult(result, fallbackPickKey = item.key)
                            }
                        }
                    }
                }
            }

            if (items.size > 1) {
                LivingButtons {
                    LivingButton(if (showAll) "Show less" else "${items.size - 1} more") {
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
