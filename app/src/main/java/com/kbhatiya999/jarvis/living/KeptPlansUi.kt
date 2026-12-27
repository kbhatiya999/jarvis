package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kbhatiya999.jarvis.GeminiCoachAlarms
import com.kbhatiya999.jarvis.GeminiTalkController
import com.kbhatiya999.jarvis.GeminiTalkStore
import com.kbhatiya999.jarvis.PhoneFaint
import com.kbhatiya999.jarvis.VoiceSnapshot
import com.kbhatiya999.jarvis.domain.Faint
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.observe

/**
 * W46 + W44: Inline box to keep or update a plan and its dates on this phone with zero database,
 * key, email, or model call. Reuses `PhoneFaint`, `GeminiTalkStore`, `GeminiCoachAlarms`, and `DateWords`.
 *
 * Rules:
 * - Prefills stored date and reminder when editing (`existingId != null`) and keeps them unless changed.
 * - Re-saving the same words without changing the reminder toggle never silently removes a reminder.
 * - At most ONE reminder per plan, armed only when the person explicitly chose the stated time.
 */
@Composable
internal fun KeepPlanBox(
    initialWords: String = "",
    existingId: String? = null,
    initialDateMs: Long? = null,
    initialDateLabel: String? = null,
    initialRemindAtMs: Long? = null,
    initialReminderScheduled: Boolean = false,
    initialLevel: KeptPlan.ReminderLevel = KeptPlan.ReminderLevel.ONCE,
    heading: String = "Keep a plan on this phone",
    subtitle: String? = null,
    saveLabel: String = "Keep plan",
    cancelLabel: String = "Cancel",
    confirmCancelWhenTyped: Boolean = false,
    hasSavedPlan: Boolean = existingId != null,
    onSaved: (Faint.Item) -> Unit,
    onCancel: (() -> Unit)? = null,
    extraButtons: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val look = LocalLook.current
    var words by remember(existingId, initialWords) { mutableStateOf(initialWords) }
    var pickedDateMs by remember(existingId, initialDateMs) { mutableStateOf(initialDateMs) }
    var dateEdited by remember(existingId) { mutableStateOf(false) }
    var reminderEdited by remember(existingId) { mutableStateOf(false) }
    var selectedChoice by remember(existingId) { mutableStateOf(KeptPlan.ReminderChoice.NONE) }
    var selectedLevel by remember(existingId, initialLevel) { mutableStateOf(initialLevel) }
    var levelEdited by remember(existingId) { mutableStateOf(false) }
    var confirmCancel by remember(existingId) { mutableStateOf(false) }
    var refreshTick by remember(existingId) { mutableStateOf(0) }
    var error by remember(existingId) { mutableStateOf<String?>(null) }
    val canFullScreen = rememberCanUseFullScreenIntent()

    val now = System.currentTimeMillis()
    val hasWords = words.trim().isNotEmpty()
    val parsedDates = remember(words) { PhoneFaint.parseAllDates(words) }
    val futureDates = remember(parsedDates, now / 60_000L, refreshTick) { parsedDates.filter { it.first > now } }
    val keepStoredDate = existingId != null && !dateEdited && initialDateMs != null
    val activeDateMs: Long? = when {
        keepStoredDate -> initialDateMs
        dateEdited -> pickedDateMs
        else -> futureDates.firstOrNull()?.first ?: parsedDates.firstOrNull()?.first ?: initialDateMs
    }
    val activeDateLabel: String? = when {
        keepStoredDate -> initialDateLabel ?: initialDateMs?.let { PhoneFaint.formatDateLabel(it) }
        else -> parsedDates.firstOrNull { it.first == activeDateMs }?.second ?: activeDateMs?.let { PhoneFaint.formatDateLabel(it) }
    }
    val adjustQuiet: (Long) -> Long = remember(context) { { ms -> VoiceSnapshot.nextQuietEndMs(context, ms) } }
    val remindOptions = remember(activeDateMs, now / 60_000L, refreshTick) {
        KeptPlan.reminderOptions(activeDateMs, now, adjustQuiet)
    }
    val dayBeforeMs = remindOptions.dayBeforeMs
    val atTimeMs = remindOptions.atTimeMs
    val atTimeAfterDue = remindOptions.atTimeAfterDue
    val dayBeforeLabel = remember(dayBeforeMs) { dayBeforeMs?.let { PhoneFaint.formatChipDateLabel(it) } }
    val atTimeLabel = remember(atTimeMs) { atTimeMs?.let { PhoneFaint.formatChipDateLabel(it) } }
    val chosenRemindMs: Long? = when (selectedChoice) {
        KeptPlan.ReminderChoice.DAY_BEFORE -> dayBeforeMs
        KeptPlan.ReminderChoice.AT_TIME -> atTimeMs
        KeptPlan.ReminderChoice.NONE -> null
    }
    val storedRemindLabel = remember(initialRemindAtMs) {
        initialRemindAtMs?.let { PhoneFaint.formatChipDateLabel(it) }
    }
    val dateChangedFromStored = existingId != null && initialDateMs != null && activeDateMs != initialDateMs
    val preservingStoredReminder = existingId != null && initialReminderScheduled && !reminderEdited && !dateChangedFromStored
    val noPlanPrompt = remember(hasSavedPlan) { GeminiTalk.noPlanPrompt(hasSavedPlan) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (heading.isNotBlank()) {
            Text(heading, style = LivingType.title, color = look.text)
        }
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, style = LivingType.small, color = look.muted)
        }
        LivingField(
            value = words,
            onChange = {
                words = it
                error = null
                if (it.trim().isEmpty()) confirmCancel = false
            },
            hint = "Type it, for example: dentist 18 Jan, 7pm",
            lines = 2,
        )

        if (keepStoredDate && activeDateLabel != null) {
            Text("Stored date: $activeDateLabel", style = LivingType.small, color = look.text)
            Text(KeptPlan.NOT_ON_CALENDAR, style = LivingType.small, color = look.muted)
            val differentParsed = parsedDates.filter { it.first != initialDateMs }
            if (differentParsed.isNotEmpty()) {
                Text("New date in text — tap to switch:", style = LivingType.small, color = look.muted)
                LivingButtons {
                    LivingButton("Keep $activeDateLabel", primary = true) {
                        dateEdited = false
                        pickedDateMs = initialDateMs
                    }
                    differentParsed.forEach { (ms, label) ->
                        LivingButton("Use $label") {
                            dateEdited = true
                            pickedDateMs = ms
                            reminderEdited = true
                            selectedChoice = KeptPlan.ReminderChoice.NONE
                        }
                    }
                }
            }
        } else if (parsedDates.isNotEmpty()) {
            val allLabels = parsedDates.joinToString(" · ") { it.second }
            Text(
                if (parsedDates.size == 1) "Date: $allLabels" else "Dates: $allLabels",
                style = LivingType.small,
                color = look.text,
            )
            Text(KeptPlan.NOT_ON_CALENDAR, style = LivingType.small, color = look.muted)
            if (parsedDates.size > 1 || (existingId != null && initialDateMs != null)) {
                LivingButtons {
                    if (existingId != null && initialDateMs != null && parsedDates.none { it.first == initialDateMs }) {
                        val storedLbl = initialDateLabel ?: PhoneFaint.formatDateLabel(initialDateMs)
                        LivingButton("Keep $storedLbl", primary = activeDateMs == initialDateMs) {
                            dateEdited = false
                            pickedDateMs = initialDateMs
                        }
                    }
                    parsedDates.forEach { (ms, label) ->
                        LivingButton(label, primary = activeDateMs == ms) {
                            dateEdited = true
                            pickedDateMs = ms
                            reminderEdited = true
                            selectedChoice = KeptPlan.ReminderChoice.NONE
                        }
                    }
                }
            }
        } else if (hasWords) {
            Text("No date read yet. You can still keep it and add one later.", style = LivingType.small, color = look.muted)
        }

        if (preservingStoredReminder && storedRemindLabel != null) {
            Text("Reminder kept: $storedRemindLabel", style = LivingType.small, color = look.muted)
            LivingButtons {
                if (dayBeforeMs != null && dayBeforeLabel != null && (initialRemindAtMs == null || dayBeforeMs / 60_000L != initialRemindAtMs / 60_000L)) {
                    LivingButton("Remind me $dayBeforeLabel") {
                        reminderEdited = true
                        selectedChoice = KeptPlan.ReminderChoice.DAY_BEFORE
                        error = null
                    }
                }
                if (atTimeMs != null && atTimeLabel != null && (initialRemindAtMs == null || atTimeMs / 60_000L != initialRemindAtMs / 60_000L)) {
                    LivingButton(if (atTimeAfterDue) "Remind $atTimeLabel (after)" else "Remind me at $atTimeLabel") {
                        reminderEdited = true
                        selectedChoice = KeptPlan.ReminderChoice.AT_TIME
                        error = null
                    }
                }
                LivingButton("Turn off reminder") {
                    reminderEdited = true
                    selectedChoice = KeptPlan.ReminderChoice.NONE
                    error = null
                }
            }
            if (atTimeAfterDue && atTimeLabel != null) {
                Text("$atTimeLabel is after the plan time because of quiet hours.", style = LivingType.small, color = look.muted)
            }
            ReminderLevelPicker(
                selected = selectedLevel,
                canUseFullScreen = canFullScreen,
                onSelect = { lvl ->
                    selectedLevel = lvl
                    levelEdited = true
                },
                onOpenSettings = { GeminiCoachAlarms.openFullScreenIntentSettings(context) },
            )
        } else if (remindOptions.hasAny) {
            LivingButtons {
                if (dayBeforeMs != null && dayBeforeLabel != null) {
                    val picked = selectedChoice == KeptPlan.ReminderChoice.DAY_BEFORE
                    LivingButton(
                        label = if (picked) "Will remind $dayBeforeLabel" else "Remind me $dayBeforeLabel",
                        primary = false,
                        tone = if (picked) LivingTone.GO else LivingTone.NEUTRAL,
                        icon = if (picked) "\u2713" else null,
                    ) {
                        reminderEdited = true
                        selectedChoice = if (picked) KeptPlan.ReminderChoice.NONE else KeptPlan.ReminderChoice.DAY_BEFORE
                        error = null
                    }
                }
                if (atTimeMs != null && atTimeLabel != null) {
                    val picked = selectedChoice == KeptPlan.ReminderChoice.AT_TIME
                    val chipText = when {
                        picked && atTimeAfterDue -> "Will remind $atTimeLabel (after)"
                        picked -> "Will remind at $atTimeLabel"
                        atTimeAfterDue -> "Remind $atTimeLabel (after)"
                        else -> "Remind me at $atTimeLabel"
                    }
                    LivingButton(
                        label = chipText,
                        primary = false,
                        tone = if (picked) LivingTone.GO else LivingTone.NEUTRAL,
                        icon = if (picked) "\u2713" else null,
                    ) {
                        reminderEdited = true
                        selectedChoice = if (picked) KeptPlan.ReminderChoice.NONE else KeptPlan.ReminderChoice.AT_TIME
                        error = null
                    }
                }
            }
            if (atTimeAfterDue && atTimeLabel != null) {
                Text("$atTimeLabel is after the plan time because of quiet hours.", style = LivingType.small, color = look.muted)
            }
            Text(
                if (selectedChoice == KeptPlan.ReminderChoice.NONE) "No reminder unless you tap one."
                else "One reminder only. Tap again to turn it off.",
                style = LivingType.small,
                color = look.muted,
            )
            if (selectedChoice != KeptPlan.ReminderChoice.NONE) {
                ReminderLevelPicker(
                    selected = selectedLevel,
                    canUseFullScreen = canFullScreen,
                    onSelect = { lvl ->
                        selectedLevel = lvl
                        levelEdited = true
                    },
                    onOpenSettings = { GeminiCoachAlarms.openFullScreenIntentSettings(context) },
                )
            }
        } else if (remindOptions.datePassed) {
            Text("That time has passed. You can still keep the plan, with no reminder.", style = LivingType.small, color = look.muted)
        }

        error?.let { Text(it, style = LivingType.small, color = look.amber) }

        if (confirmCancel && hasWords && onCancel != null) {
            Text(noPlanPrompt.confirmQuestion, style = LivingType.small, color = look.warn)
            LivingButtons {
                LivingButton(noPlanPrompt.keepLabel) { confirmCancel = false }
                LivingButton(noPlanPrompt.closeLabel, primary = true, tone = LivingTone.DESTRUCTIVE) {
                    confirmCancel = false
                    onCancel()
                }
            }
        } else {
            LivingButtons {
                LivingButton(saveLabel, primary = true, tone = LivingTone.GO, enabled = hasWords) {
                    val clean = words.trim()
                    if (clean.isEmpty()) {
                        error = "Type something to keep first."
                        return@LivingButton
                    }
                    val tapNow = System.currentTimeMillis()
                    if (!preservingStoredReminder && reminderEdited && selectedChoice != KeptPlan.ReminderChoice.NONE) {
                        val pickedMs = chosenRemindMs
                        if (pickedMs == null || pickedMs <= tapNow) {
                            selectedChoice = KeptPlan.ReminderChoice.NONE
                            if (existingId != null && initialReminderScheduled) {
                                reminderEdited = false
                                error = "That time has passed. Your existing reminder is unchanged."
                            } else {
                                error = "That time has passed. Pick another option or tap $saveLabel again for no reminder."
                            }
                            refreshTick++
                            return@LivingButton
                        }
                    }
                    val freshRemindMs = chosenRemindMs?.takeIf { it > tapNow }
                    val mode = when {
                        preservingStoredReminder -> GeminiTalkController.ReminderMode.KEEP
                        !reminderEdited -> GeminiTalkController.ReminderMode.KEEP
                        freshRemindMs != null -> GeminiTalkController.ReminderMode.SET
                        else -> GeminiTalkController.ReminderMode.NONE
                    }
                    val saved = GeminiTalkController.keepPlan(
                        context = context,
                        rawWords = clean,
                        selectedDateMs = activeDateMs,
                        remindAtMs = if (mode == GeminiTalkController.ReminderMode.SET) freshRemindMs else null,
                        reminderMode = mode,
                        source = KeptPlan.SOURCE_PLAN,
                        existingId = existingId,
                        reminderLevel = selectedLevel,
                        levelEdited = levelEdited,
                    )
                    if (saved != null) {
                        error = null
                        onSaved(saved)
                    } else {
                        error = "Could not keep this on your phone."
                    }
                }
                if (onCancel != null) {
                    LivingButton(cancelLabel) {
                        if (confirmCancelWhenTyped && hasWords) {
                            confirmCancel = true
                        } else {
                            onCancel()
                        }
                    }
                }
            }
            if (confirmCancelWhenTyped && hasWords && onCancel != null) {
                Text(noPlanPrompt.hint, style = LivingType.small, color = look.muted)
            }
            extraButtons?.invoke()
        }
    }
}

/** 145/40.127 Short status line with optional Undo snapshot for Delete, Stop reminder, and Done. */
internal data class PlanFeedback(
    val message: String,
    val undo: GeminiTalkController.PlanActionSnapshot? = null,
)

/** 145/40.127 Calm inline status + Undo (or Got it) row shared by KeptPlansCard and GeminiTalkHomeSection. */
@Composable
internal fun PlanFeedbackRow(
    feedback: PlanFeedback,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val look = LocalLook.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = feedback.message,
            style = LivingType.small,
            color = look.muted,
            modifier = Modifier.weight(1f),
        )
        if (feedback.undo != null) {
            LivingButton(KeptPlan.UNDO_LABEL) { onUndo() }
        } else {
            LivingButton("Got it") { onDismiss() }
        }
    }
}

/**
 * W46 + W44 + 145/40.127: Summary row for one kept plan.
 * Shows and uses ONLY stored dates (never re-parses relative words like "tomorrow 3pm").
 * Offers Done (keeps the plan findable) and Stop reminder whenever a reminder applies,
 * and Delete plan acts at once with Undo.
 */
@Composable
internal fun KeptPlanRow(
    item: Faint.Item,
    coach: GeminiTalk.CoachItem?,
    showKeptPrefix: Boolean = true,
    onFeedback: ((PlanFeedback) -> Unit)? = null,
    onChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val look = LocalLook.current
    var editing by remember(item.id) { mutableStateOf(false) }
    var confirmRemind by remember(item.id) { mutableStateOf(false) }
    var pickLevel by remember(item.id) { mutableStateOf(coach?.level ?: KeptPlan.ReminderLevel.ONCE) }
    var refreshTick by remember(item.id) { mutableStateOf(0) }
    val canFullScreen = rememberCanUseFullScreenIntent()

    val now = System.currentTimeMillis()
    val itemDateMs = item.dateMs
    val itemDateLabel = item.dateLabel ?: itemDateMs?.let { PhoneFaint.formatDateLabel(it) }
    val coachPreAt = coach?.preNudgeAtMs
    val coachSent = coach?.preNudgeSent == true
    val coachStopped = coach?.remindersUndone == true
    val coachNeedsConfirm = coach?.needsConfirm == true
    val coachAnswer = coach?.answer
    val coachDone = coachAnswer == "yes"
    val coachArmError = coach?.armError
    val coachLevel = coach?.level ?: KeptPlan.ReminderLevel.ONCE
    val coachRepeatPending = coach != null && KeptPlan.hasScheduledRepeat(
        level = coach.level,
        pendingRepeatAtMs = coach.pendingRepeatAtMs,
        repeatCount = coach.repeatCount,
        remindersUndone = coach.remindersUndone,
        preNudgeDismissed = coach.preNudgeDismissed,
        answer = coach.answer,
    )
    val reminderScheduled = KeptPlan.hasScheduledReminder(
        preNudgeAtMs = coachPreAt,
        preNudgeSent = coachSent,
        remindersUndone = coachStopped,
        needsConfirm = coachNeedsConfirm,
        answer = coachAnswer,
        nowMs = now,
    )
    val reminderActive = KeptPlan.hasActiveReminder(
        preNudgeAtMs = coachPreAt,
        preNudgeSent = coachSent,
        remindersUndone = coachStopped,
        needsConfirm = coachNeedsConfirm,
        answer = coachAnswer,
        armError = coachArmError,
        nowMs = now,
    )
    val reminderIsPast = coachPreAt != null &&
        coachPreAt <= now &&
        !coachSent &&
        !coachStopped &&
        !coachNeedsConfirm &&
        coachAnswer == null
    val hasReminder = reminderActive || reminderScheduled || coachRepeatPending || reminderIsPast ||
        (coachSent && coachAnswer == null && !coachStopped)
    val reminderLabel = remember(coachPreAt) { coachPreAt?.let { PhoneFaint.formatDateLabel(it) } }
    val baseStatusLine = KeptPlan.reminderStateLabel(
        hasDate = itemDateMs != null,
        reminderAtLabel = reminderLabel,
        active = reminderActive,
        reminded = coachSent,
        stopped = coachStopped,
        armError = coachArmError,
        isPast = reminderIsPast,
        done = coachDone,
    )
    val statusLine = KeptPlan.statusWithLevel(
        baseStatus = baseStatusLine,
        level = coachLevel,
        active = reminderActive,
        scheduled = reminderScheduled,
        repeatPending = coachRepeatPending,
        reminderAtLabel = reminderLabel,
        armError = coachArmError,
        fullScreenAllowed = canFullScreen,
    )
    val futureDateMs = itemDateMs?.takeIf { it > now }
    val adjustQuiet: (Long) -> Long = remember(context) { { ms -> VoiceSnapshot.nextQuietEndMs(context, ms) } }
    val rowRemindOptions = remember(futureDateMs, now / 60_000L, refreshTick) {
        KeptPlan.reminderOptions(futureDateMs, now, adjustQuiet)
    }
    val rowDayBeforeMs = rowRemindOptions.dayBeforeMs
    val rowAtTimeMs = rowRemindOptions.atTimeMs
    val rowAtTimeAfterDue = rowRemindOptions.atTimeAfterDue
    val rowDayBeforeLabel = remember(rowDayBeforeMs) { rowDayBeforeMs?.let { PhoneFaint.formatChipDateLabel(it) } }
    val rowAtTimeLabel = remember(rowAtTimeMs) { rowAtTimeMs?.let { PhoneFaint.formatChipDateLabel(it) } }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 4.dp)) {
        if (editing) {
            KeepPlanBox(
                initialWords = item.words,
                existingId = item.id,
                initialDateMs = itemDateMs,
                initialDateLabel = itemDateLabel,
                initialRemindAtMs = coachPreAt,
                initialReminderScheduled = reminderScheduled,
                initialLevel = coachLevel,
                heading = "Change plan",
                saveLabel = "Save changes",
                onSaved = {
                    editing = false
                    onChanged()
                },
                onCancel = { editing = false },
            )
            return@Column
        }

        Text(com.kbhatiya999.jarvis.domain.ReminderAsk.stripRemindPrefix(item.words), style = LivingType.body, color = look.text)
        if (itemDateMs != null && itemDateLabel != null) {
            Text(
                "$itemDateLabel \u00b7 ${KeptPlan.NOT_ON_CALENDAR}",
                style = LivingType.small,
                color = look.muted,
            )
        }
        Text(
            if (showKeptPrefix) "${KeptPlan.KEPT_ON_PHONE} \u00b7 $statusLine" else statusLine,
            style = LivingType.small,
            color = if (coachArmError != null || reminderIsPast) look.amber else look.muted,
        )
        if (coachLevel == KeptPlan.ReminderLevel.MUST_NOT_MISS && !canFullScreen && (reminderActive || reminderScheduled)) {
            Text(KeptPlan.FULL_SCREEN_NOT_ALLOWED, style = LivingType.small, color = look.amber)
            LivingButtons {
                LivingButton(KeptPlan.OPEN_FULL_SCREEN_SETTINGS) {
                    GeminiCoachAlarms.openFullScreenIntentSettings(context)
                }
            }
        }

        if (confirmRemind && futureDateMs != null && rowRemindOptions.hasAny) {
            Text("Pick one reminder (neither is on until tapped):", style = LivingType.small, color = look.text)
            ReminderLevelPicker(
                selected = pickLevel,
                canUseFullScreen = canFullScreen,
                onSelect = { pickLevel = it },
                onOpenSettings = { GeminiCoachAlarms.openFullScreenIntentSettings(context) },
            )
            if (rowAtTimeAfterDue && rowAtTimeLabel != null) {
                Text("$rowAtTimeLabel is after the plan time because of quiet hours.", style = LivingType.small, color = look.muted)
            }
            LivingButtons {
                if (rowDayBeforeMs != null && rowDayBeforeLabel != null) {
                    LivingButton("Remind me $rowDayBeforeLabel") {
                        if (rowDayBeforeMs > System.currentTimeMillis()) {
                            GeminiTalkController.setPlanReminder(context, item.id, futureDateMs, rowDayBeforeMs, pickLevel)
                        }
                        confirmRemind = false
                        refreshTick++
                        onChanged()
                    }
                }
                if (rowAtTimeMs != null && rowAtTimeLabel != null) {
                    LivingButton(if (rowAtTimeAfterDue) "Remind $rowAtTimeLabel (after)" else "Remind me at $rowAtTimeLabel") {
                        if (rowAtTimeMs > System.currentTimeMillis()) {
                            GeminiTalkController.setPlanReminder(context, item.id, futureDateMs, rowAtTimeMs, pickLevel)
                        }
                        confirmRemind = false
                        refreshTick++
                        onChanged()
                    }
                }
                LivingButton("Cancel") { confirmRemind = false }
            }
        } else {
            LivingButtons {
                if (hasReminder) {
                    LivingButton(KeptPlan.ACTION_DONE, tone = LivingTone.GO) {
                        val snap = GeminiTalkController.doneReminderWithSnapshot(context, item.id)
                        onFeedback?.invoke(PlanFeedback(KeptPlan.DONE_UNDO, snap))
                        onChanged()
                    }
                }
                if (reminderActive || reminderScheduled || coachRepeatPending) {
                    LivingButton(KeptPlan.STOP_REMINDER) {
                        val snap = GeminiTalkController.stopReminderWithSnapshot(context, item.id)
                        onFeedback?.invoke(PlanFeedback(KeptPlan.STOPPED_UNDO, snap))
                        onChanged()
                    }
                } else if (futureDateMs != null && rowRemindOptions.hasAny) {
                    LivingButton("Set reminder") {
                        pickLevel = coachLevel
                        confirmRemind = true
                    }
                }
                LivingButton("Change") { editing = true }
                LivingButton(KeptPlan.DELETE_PLAN, tone = LivingTone.DESTRUCTIVE) {
                    val snap = GeminiTalkController.deleteKeptPlanWithSnapshot(context, item.id)
                    onFeedback?.invoke(PlanFeedback(KeptPlan.DELETED_UNDO, snap))
                    onChanged()
                }
            }
        }
    }
}

/** W46 + 145/40.127: Lists plans kept on this phone (reusing `PhoneFaint` + `GeminiTalkStore`). */
@Composable
internal fun KeptPlansCard(
    feedback: PlanFeedback? = null,
    onFeedback: ((PlanFeedback) -> Unit)? = null,
    onUndo: (() -> Unit)? = null,
    onDismissFeedback: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val look = LocalLook.current
    val faintRev = PhoneFaint.revision.observe()
    val talkRev = GeminiTalkStore.revision.observe()
    val plans = remember(faintRev, talkRev) {
        PhoneFaint.list(context)
            .filter { KeptPlan.isCoachedSource(it.source) && it.state != Faint.State.NOT_DOING }
            .sortedByDescending { it.createdMs }
    }
    val coachById = remember(talkRev) {
        GeminiTalkStore.coachItems(context).associateBy { it.id }
    }
    LivingCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (feedback != null) {
                PlanFeedbackRow(
                    feedback = feedback,
                    onUndo = { onUndo?.invoke() },
                    onDismiss = { onDismissFeedback?.invoke() },
                )
            }
            Text(
                if (plans.isEmpty()) "No plans on this phone yet" else "Plans on this phone (${plans.size})",
                style = LivingType.title,
                color = look.text,
            )
            if (plans.isEmpty()) {
                Text("No database, key, or email needed to keep a plan here.", style = LivingType.small, color = look.muted)
            } else {
                plans.forEach { item ->
                    KeptPlanRow(
                        item = item,
                        coach = coachById[item.id],
                        onFeedback = onFeedback,
                    )
                }
            }
            LivingButtons {
                LivingButton("Done") { onClose() }
            }
        }
    }
}

/** D-139: Checks full-screen alarm permission and refreshes when returning from phone settings. */
@Composable
private fun rememberCanUseFullScreenIntent(): Boolean {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var allowed by remember(context) { mutableStateOf(GeminiCoachAlarms.canUseFullScreenIntent(context)) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                allowed = GeminiCoachAlarms.canUseFullScreenIntent(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return allowed
}

/** D-139 / 145/40.127: Content-sized level chips ("Once", "Keep until done", "Ring like an alarm") with plain one-line meaning. */
@Composable
private fun ReminderLevelPicker(
    selected: KeptPlan.ReminderLevel,
    canUseFullScreen: Boolean,
    onSelect: (KeptPlan.ReminderLevel) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val look = LocalLook.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LivingButtons {
            KeptPlan.ReminderLevel.entries.forEach { level ->
                val picked = selected == level
                LivingButton(
                    label = level.label,
                    primary = false,
                    tone = if (picked) LivingTone.GO else LivingTone.NEUTRAL,
                    icon = if (picked) "\u2713" else null,
                ) {
                    onSelect(level)
                }
            }
        }
        Text(selected.meaning, style = LivingType.small, color = look.muted)
        if (selected == KeptPlan.ReminderLevel.MUST_NOT_MISS && !canUseFullScreen) {
            Text(KeptPlan.FULL_SCREEN_NOT_ALLOWED, style = LivingType.small, color = look.amber)
            LivingButtons {
                LivingButton(KeptPlan.OPEN_FULL_SCREEN_SETTINGS) { onOpenSettings() }
            }
        }
    }
}
