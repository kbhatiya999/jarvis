package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
    heading: String = "Keep a plan on this phone",
    saveLabel: String = "Keep plan",
    onSaved: (Faint.Item) -> Unit,
    onCancel: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val look = LocalLook.current
    var words by remember(existingId, initialWords) { mutableStateOf(initialWords) }
    var pickedDateMs by remember(existingId, initialDateMs) { mutableStateOf(initialDateMs) }
    var dateEdited by remember(existingId) { mutableStateOf(false) }
    var reminderEdited by remember(existingId) { mutableStateOf(false) }
    var wantReminder by remember(existingId, initialReminderScheduled) { mutableStateOf(initialReminderScheduled) }
    var remindAtDate by remember(existingId, initialRemindAtMs, initialDateMs) {
        mutableStateOf(initialRemindAtMs != null && initialDateMs != null && initialRemindAtMs == initialDateMs)
    }
    var error by remember(existingId) { mutableStateOf<String?>(null) }

    val now = System.currentTimeMillis()
    val parsedDates = remember(words) { PhoneFaint.parseAllDates(words) }
    val futureDates = remember(parsedDates, now / 60_000L) { parsedDates.filter { it.first > now } }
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
    val beforeTimeMs = remember(activeDateMs, now / 60_000L) {
        if (activeDateMs != null && activeDateMs > now) {
            GeminiTalk.planPreNudgeMs(activeDateMs, now, adjustQuiet)
        } else {
            null
        }
    }
    val chosenRemindMs = remember(activeDateMs, beforeTimeMs, remindAtDate, now / 60_000L) {
        if (activeDateMs == null || activeDateMs <= now) {
            null
        } else if (!remindAtDate && beforeTimeMs != null) {
            beforeTimeMs
        } else {
            adjustQuiet(activeDateMs).takeIf { it > now }
        }
    }
    val chosenRemindLabel = remember(chosenRemindMs) {
        chosenRemindMs?.let { PhoneFaint.formatDateLabel(it) }
    }
    val storedRemindLabel = remember(initialRemindAtMs) {
        initialRemindAtMs?.let { PhoneFaint.formatDateLabel(it) }
    }
    val dateChangedFromStored = existingId != null && initialDateMs != null && activeDateMs != initialDateMs
    val preservingStoredReminder = existingId != null && initialReminderScheduled && !reminderEdited && !dateChangedFromStored

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(heading, style = LivingType.title, color = look.text)
        LivingField(
            value = words,
            onChange = {
                words = it
                error = null
            },
            hint = "Write your plan and dates (e.g. dentist 18 Jan, 7pm)",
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
                            wantReminder = false
                        }
                    }
                }
            }
        } else if (parsedDates.isNotEmpty()) {
            val allLabels = parsedDates.joinToString(" · ") { it.second }
            Text(
                if (parsedDates.size == 1) "Date found: $allLabels" else "Dates found: $allLabels",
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
                            if (existingId != null && ms != initialDateMs) {
                                reminderEdited = true
                                wantReminder = false
                            }
                        }
                    }
                }
            }
        } else if (words.isNotBlank()) {
            Text("No date read yet. You can still keep it and add one later.", style = LivingType.small, color = look.muted)
        }

        if (preservingStoredReminder && storedRemindLabel != null) {
            Text("Keeping reminder: $storedRemindLabel", style = LivingType.small, color = look.muted)
            LivingButtons {
                LivingButton("Keep reminder", primary = true) {
                    reminderEdited = false
                    wantReminder = true
                }
                LivingButton("No reminder") {
                    reminderEdited = true
                    wantReminder = false
                }
                if (chosenRemindLabel != null) {
                    LivingButton("Use $chosenRemindLabel") {
                        reminderEdited = true
                        wantReminder = true
                    }
                }
            }
        } else if (chosenRemindMs != null && chosenRemindLabel != null) {
            Text(
                if (wantReminder) "Will set one reminder for: $chosenRemindLabel"
                else "No reminder unless you pick one.",
                style = LivingType.small,
                color = look.muted,
            )
            LivingButtons {
                LivingButton("No reminder", primary = !wantReminder) {
                    reminderEdited = true
                    wantReminder = false
                }
                LivingButton("Remind $chosenRemindLabel", primary = wantReminder, tone = LivingTone.GO) {
                    reminderEdited = true
                    wantReminder = true
                }
                if (beforeTimeMs != null && activeDateMs != null && activeDateMs > now) {
                    LivingButton(if (remindAtDate) "Use heads-up" else "Use exact time") {
                        remindAtDate = !remindAtDate
                        reminderEdited = true
                    }
                }
            }
        } else if (activeDateMs != null && activeDateMs <= now) {
            Text("That date has passed. No reminder will be set.", style = LivingType.small, color = look.muted)
        }

        error?.let { Text(it, style = LivingType.small, color = look.amber) }

        LivingButtons {
            LivingButton(saveLabel, primary = true, tone = LivingTone.GO) {
                val clean = words.trim()
                if (clean.isEmpty()) {
                    error = "Type something to keep first."
                    return@LivingButton
                }
                val mode = when {
                    preservingStoredReminder -> GeminiTalkController.ReminderMode.KEEP
                    !reminderEdited -> GeminiTalkController.ReminderMode.KEEP
                    wantReminder && chosenRemindMs != null -> GeminiTalkController.ReminderMode.SET
                    else -> GeminiTalkController.ReminderMode.NONE
                }
                val saved = GeminiTalkController.keepPlan(
                    context = context,
                    rawWords = clean,
                    selectedDateMs = activeDateMs,
                    remindAtMs = if (mode == GeminiTalkController.ReminderMode.SET) chosenRemindMs else null,
                    reminderMode = mode,
                    source = KeptPlan.SOURCE_PLAN,
                    existingId = existingId,
                )
                if (saved != null) {
                    error = null
                    onSaved(saved)
                } else {
                    error = "Could not keep this on your phone."
                }
            }
            if (onCancel != null) {
                LivingButton("Cancel") { onCancel() }
            }
        }
    }
}

/**
 * W46 + W44: Summary row for one kept plan.
 * Shows and uses ONLY stored dates (never re-parses relative words like "tomorrow 3pm").
 * Offers one-tap **Stop reminder** whenever a reminder is scheduled, even if notifications are off.
 */
@Composable
internal fun KeptPlanRow(
    item: Faint.Item,
    coach: GeminiTalk.CoachItem?,
    showKeptPrefix: Boolean = true,
    onChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val look = LocalLook.current
    var editing by remember(item.id) { mutableStateOf(false) }
    var confirmDelete by remember(item.id) { mutableStateOf(false) }
    var confirmRemind by remember(item.id) { mutableStateOf(false) }

    val now = System.currentTimeMillis()
    val itemDateMs = item.dateMs
    val itemDateLabel = item.dateLabel ?: itemDateMs?.let { PhoneFaint.formatDateLabel(it) }
    val coachPreAt = coach?.preNudgeAtMs
    val coachSent = coach?.preNudgeSent == true
    val coachStopped = coach?.remindersUndone == true
    val coachNeedsConfirm = coach?.needsConfirm == true
    val coachAnswer = coach?.answer
    val coachArmError = coach?.armError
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
    val reminderLabel = remember(coachPreAt) { coachPreAt?.let { PhoneFaint.formatDateLabel(it) } }
    val statusLine = KeptPlan.reminderStateLabel(
        hasDate = itemDateMs != null,
        reminderAtLabel = reminderLabel,
        active = reminderActive,
        reminded = coachSent,
        stopped = coachStopped,
        armError = coachArmError,
        isPast = reminderIsPast,
    )
    val futureDateMs = itemDateMs?.takeIf { it > now }
    val adjustQuiet: (Long) -> Long = remember(context) { { ms -> VoiceSnapshot.nextQuietEndMs(context, ms) } }
    val proposedRemindMs = remember(futureDateMs, now / 60_000L) {
        futureDateMs?.let { GeminiTalk.singleReminderTimeMs(it, now, adjustOutOfQuiet = adjustQuiet) }
            ?: futureDateMs?.let { adjustQuiet(it).takeIf { safe -> safe > now } }
    }
    val proposedRemindLabel = remember(proposedRemindMs) { proposedRemindMs?.let { PhoneFaint.formatDateLabel(it) } }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 4.dp)) {
        if (editing) {
            KeepPlanBox(
                initialWords = item.words,
                existingId = item.id,
                initialDateMs = itemDateMs,
                initialDateLabel = itemDateLabel,
                initialRemindAtMs = coachPreAt,
                initialReminderScheduled = reminderScheduled,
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

        Text(item.words, style = LivingType.body, color = look.text)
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

        if (confirmDelete) {
            Text("Delete this plan from your phone?", style = LivingType.small, color = look.warn)
            LivingButtons {
                LivingButton("Delete", primary = true, tone = LivingTone.DESTRUCTIVE) {
                    GeminiTalkController.deleteKeptPlan(context, item.id)
                    confirmDelete = false
                    onChanged()
                }
                LivingButton("Cancel") { confirmDelete = false }
            }
        } else if (confirmRemind && futureDateMs != null && proposedRemindMs != null && proposedRemindLabel != null) {
            Text("Set one reminder for $proposedRemindLabel?", style = LivingType.small, color = look.text)
            LivingButtons {
                LivingButton("Set reminder", primary = true, tone = LivingTone.GO) {
                    GeminiTalkController.setPlanReminder(context, item.id, futureDateMs, proposedRemindMs)
                    confirmRemind = false
                    onChanged()
                }
                LivingButton("Cancel") { confirmRemind = false }
            }
        } else {
            LivingButtons {
                if (reminderActive || reminderScheduled) {
                    LivingButton(KeptPlan.STOP_REMINDER) {
                        GeminiTalkController.stopReminder(context, item.id)
                        onChanged()
                    }
                } else if (futureDateMs != null && proposedRemindMs != null) {
                    LivingButton("Set reminder") { confirmRemind = true }
                }
                LivingButton("Change") { editing = true }
                LivingButton("Delete", tone = LivingTone.DESTRUCTIVE) { confirmDelete = true }
            }
        }
    }
}

/** W46: Lists plans kept on this phone (reusing `PhoneFaint` + `GeminiTalkStore`). */
@Composable
internal fun KeptPlansCard(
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
            Text(
                if (plans.isEmpty()) "No plans on this phone yet" else "Plans on this phone (${plans.size})",
                style = LivingType.title,
                color = look.text,
            )
            if (plans.isEmpty()) {
                Text("No database, key, or email needed to keep a plan here.", style = LivingType.small, color = look.muted)
            } else {
                plans.forEach { item ->
                    KeptPlanRow(item = item, coach = coachById[item.id])
                }
            }
            LivingButtons {
                LivingButton("Done") { onClose() }
            }
        }
    }
}
