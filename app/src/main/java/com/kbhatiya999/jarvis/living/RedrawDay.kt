package com.kbhatiya999.jarvis.living

import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.GeminiTalkStore
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.observe
import com.kbhatiya999.jarvis.domain.BillFollowUp
import com.kbhatiya999.jarvis.domain.DistressCheck
import com.kbhatiya999.jarvis.domain.FreeWords
import com.kbhatiya999.jarvis.domain.HeavyMoment
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.domain.KeptWords
import com.kbhatiya999.jarvis.domain.MorningScreen
import com.kbhatiya999.jarvis.domain.NeedsYou
import com.kbhatiya999.jarvis.domain.NextStep
import com.kbhatiya999.jarvis.domain.StepPlan
import kotlin.collections.List
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** T102 The redrawing screen: on, the bar stays at the bottom and the circles are gone. */
internal const val REDRAW = true

/** What the main screen is showing. It only changes from your own action (T104). */
internal object Redraw {
    sealed interface Shape {
        data object Day : Shape
        data class Kept(val words: String, val needsTime: Boolean = false, val reason: String? = null) : Shape
        data class Reminded(val id: String, val words: String, val atMs: Long, val unsynced: Boolean = true) : Shape
        data class Found(val topic: String) : Shape
        data class Plan(val plan: StepPlan.Plan) : Shape
        data object PlainAction : Shape
        data object Talk : Shape
    }

    var shape by mutableStateOf<Shape>(Shape.Day)
    var swampAsked by mutableIntStateOf(0)
    /** W30: Mirrored text from [RedrawBar] so "Talk it over with Gemini" takes what is typed. */
    var draftWords by mutableStateOf("")
    /** W65: Set when the person taps "Keep on phone" inside the NeedsYouCard so KeepPlanBox opens in GeminiTalkUi. */
    var openKeepForPending by mutableStateOf(false)
    /** W72: Clears the bottom box only after those exact words are saved on the phone. */
    var clearDraftSignal by mutableIntStateOf(0)
    var clearDraftMatch by mutableStateOf("")
    /** 145/40.127 Held outside the composable so Stop-reminder Undo survives leaving Home while the app runs. */
    var stoppedRemUndo by mutableStateOf<Pair<String, TimedReminders.Reminder?>?>(null)
    /** 148/4.1 The reminder whose Undo takes back a Done; a Stop's Undo leaves the book alone. */
    var doneUndoId: String? = null
    /** 145/40.129 Signals [RedrawBar] to focus the bottom input box when "Type a reminder" is tapped. */
    var focusBoxSignal by mutableIntStateOf(0)

    fun requestTypeReminder() {
        shape = Shape.Day
        focusBoxSignal++
    }

    fun clearDraftIfSaved(savedWords: String) {
        val clean = savedWords.trim()
        if (clean.isNotEmpty()) {
            clearDraftMatch = clean
            clearDraftSignal++
        }
    }

    fun why(): String? = when (val s = shape) {
        Shape.Day -> null
        is Shape.Kept -> "You told me something to remember"
        is Shape.Reminded -> "You asked for a reminder"
        is Shape.Found -> "You asked about ${s.topic}"
        is Shape.Plan -> StepPlan.whyLine(s.plan)
        Shape.PlainAction -> "You asked for something on this phone"
        Shape.Talk -> "You asked me something"
    }

    /** T105/T109 Typed words from the bar. Rules first; the rest is the normal talk. */
    fun told(vm: JarvisViewModel, host: LivingHost, words: String) {
        val trimmed = words.trim()
        // 145/40.116 Heavy-moment safeguard runs BEFORE any rule, chat, reminder, memory, or model call.
        if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                context = vm.getApplication(),
                rawWords = trimmed,
                onContinue = { continued -> told(vm, host, continued) },
            )
        ) {
            return
        }
        // 148/3.1 "what did you change?", "going to bed" and "bring back ..." are for the book, never read as anything else
        if (com.kbhatiya999.jarvis.TurnBookBox.isBookSentence(vm.getApplication(), trimmed)) {
            vm.sendText(trimmed)
            shape = Shape.Talk
            host.open(LivingRoute.Home)
            return
        }
        when (val want = FreeWords.of(trimmed)) {
            FreeWords.Want.Swamped -> { shape = Shape.Day; swampAsked++ }
            FreeWords.Want.FillScreen -> com.kbhatiya999.jarvis.FanExtras.openAskedFullScreen(vm.getApplication())
            is FreeWords.Want.Music -> com.kbhatiya999.jarvis.VoiceQuickCommands.handle(vm.getApplication(), trimmed)
            is FreeWords.Want.Recall -> shape = Shape.Found(want.topic)
            is FreeWords.Want.Remind -> {
                shape = when (val res = vm.sendText(trimmed)) {
                    is JarvisViewModel.TextOutcome.Reminded -> Shape.Reminded(res.id, res.words, res.atMs, unsynced = true)
                    is JarvisViewModel.TextOutcome.NeedsWhen -> Shape.Kept(res.words, needsTime = true, reason = res.reason)
                    else -> Shape.Talk
                }
            }
            is FreeWords.Want.StopReminder,
            is FreeWords.Want.DeleteItem,
            is FreeWords.Want.MoveReminder,
            FreeWords.Want.CheckSaved,
            FreeWords.Want.ChangePassword,
            FreeWords.Want.PaymentPause,
            -> {
                shape = when (vm.sendText(trimmed)) {
                    JarvisViewModel.TextOutcome.PlainChoice -> Shape.PlainAction
                    else -> Shape.Talk
                }
            }
            is FreeWords.Want.Keep -> {
                val outcome = host.actions.capture(want.words, bypassHeavy = com.kbhatiya999.jarvis.HeavyMomentStore.isCurrentlyBypassed(trimmed))
                host.note(outcome)
                if (outcome != Outcome.NOT_SAVED) {
                    val tid = vm.jarvis.chats.typedThread()
                    vm.jarvis.chats.add(tid, Message.USER, trimmed)
                    shape = Shape.Kept(want.words)
                } else {
                    shape = Shape.Talk
                    vm.sendText(trimmed)
                }
            }
            is FreeWords.Want.Talk -> { shape = Shape.Talk; vm.sendText(want.words) }
        }
        host.open(LivingRoute.Home)
    }
}

private fun nowHour() = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

private fun screenOf(vm: JarvisViewModel, host: LivingHost, fix: String?, questions: Int, toSend: Int): MorningScreen.Screen {
    val clock = vm.jarvis.agent.clock
    val now = System.currentTimeMillis()
    val today = redrawToday()
    val day = host.reads.calendarDay(today)
    val catById = vm.jarvis.memory.livingCatalogue().associateBy { it.id }
    val best = vm.jarvis.app.today.nowState().let { listOfNotNull(it.primary) + it.alternates }.map { it.id }
    val holds = com.kbhatiya999.jarvis.TurnBookBox.holds(vm.getApplication())
    val engageTodos = LivingV2.reads.engageRows()
        .sortedBy { best.indexOf(it.id).let { i -> if (i < 0) best.size else i } }
        .mapNotNull {
            val dec = ItemMomentGate.check(
                title = it.title,
                dueMs = it.dueMs,
                clock = clock,
                nowMs = now,
                isFirm = it.dueKind?.trim()?.lowercase() == "hard",
                isBill = it.isBill,
                isAppointment = "Appointment" in it.kinds,
                hold = holds[it.id],
            )
            if (!dec.showOnCard) return@mapNotNull null
            NextStep.Todo(it.id, it.title, overdue = dec.allowOverdueLabel, dueToday = dec.isDueToday, movable = it.dueMs == null)
        }
    val seenIds = engageTodos.mapTo(HashSet()) { it.id }
    // Ensure overdue firm bills/deadlines (even Projects) and unanswered owed/medicine reminders keep "Nothing needs you now" honest.
    val missedFirm = day.missedHardDeadlines.mapNotNull { d ->
        if (d.id in seenIds) return@mapNotNull null
        val ce = catById[d.id]
        val dec = ItemMomentGate.check(
            title = d.title,
            dueMs = d.dueMs,
            clock = clock,
            nowMs = now,
            isFirm = d.hard,
            isBill = ce?.isBill == true,
            isAppointment = ce?.let { "Appointment" in it.kinds } == true,
            hold = holds[d.id],
        )
        if (!dec.showOnCard) return@mapNotNull null
        seenIds += d.id
        NextStep.Todo(d.id, d.title, overdue = dec.allowOverdueLabel, dueToday = dec.isDueToday, movable = false)
    }
    val unansweredOwed = vm.jarvis.agent.timedReminders.unanswered(now).recent.mapNotNull { r ->
        val key = r.aboutId ?: "local-rem:${r.id}"
        if (key in seenIds) return@mapNotNull null
        val dec = ItemMomentGate.checkReminder(r, catById, clock, now, holds = holds)
        if (!dec.showOnCard) return@mapNotNull null
        seenIds += key
        NextStep.Todo(key, r.text, overdue = dec.allowOverdueLabel, dueToday = dec.isDueToday, movable = false)
    }
    val todos = missedFirm + engageTodos + unansweredOwed
    val timed = day.appointments
        .filter {
            val isLocalRem = it.id.startsWith("local-rem:")
            (it.occurrenceStartMs >= now || isLocalRem) &&
                ItemMomentGate.check(
                    title = it.title,
                    dueMs = it.occurrenceStartMs,
                    clock = clock,
                    nowMs = now,
                    isBill = it.isBill,
                    isFuturePendingAlarm = it.occurrenceStartMs > now,
                    isAppointment = !isLocalRem,
                    hold = holds[it.id],
                ).showOnCard
        }
        .sortedBy { it.startMin }
        .map { NextStep.Timed(it.id, it.title, hhmm(it.startMin)) }
    val soonFmt = SimpleDateFormat("EEE, h:mm a", Locale.getDefault())
    val laterFmt = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
    val upcoming = com.kbhatiya999.jarvis.core.memory.local.LocalReminderFilter.visible(
        reminders = vm.jarvis.agent.timedReminders.pending(),
        catById = catById,
        clock = clock,
        nowMs = now,
        afterDayIso = today,
    )
        .map { r ->
            val label = if (r.at - now < 7 * 86_400_000L) soonFmt.format(java.util.Date(r.at)) else laterFmt.format(java.util.Date(r.at))
            MorningScreen.Line(label, r.text, MorningScreen.Tone.PLAIN, "local-rem:${r.id}")
        }
    val late = LivingV2.reads.waitingItems().filter { w -> w.sinceMs != null && now - w.sinceMs > 3 * 86_400_000L }
        .map { MorningScreen.Line("late", "${it.who ?: "Someone"} owes you a reply", MorningScreen.Tone.FAINT, it.id) }
    return MorningScreen.of(MorningScreen.Input(nowHour(), fix, questions, timed, todos, late, toSend, upcoming = upcoming))
}

/** The top reads, the thumb acts: one sentence, up to three lines, two quiet doors and one card. */
@Composable
internal fun RedrawDay(vm: JarvisViewModel, host: LivingHost, fix: String?, onFix: () -> Unit, onLater: () -> Unit, questions: Int, toSend: Int) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var acted by remember { mutableIntStateOf(0) }
    // T104 drawn on opening and after your own action; anything that arrives meanwhile waits behind "Show"
    val drawn = remember(acted, fix, Redraw.shape, com.kbhatiya999.jarvis.TurnBookBox.revision) { screenOf(vm, host, fix, questions, toSend) }
    val latest = remember(stamp, acted, questions, toSend, fix, com.kbhatiya999.jarvis.TurnBookBox.revision) { screenOf(vm, host, fix, questions, toSend) }
    val empty = drawn.card.kind == NextStep.Kind.ADD && drawn.lines.isEmpty() && drawn.upcoming.isEmpty()
    val shown = if (empty) latest else drawn
    var all by remember { mutableStateOf(false) }
    var allUpcoming by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf<String?>(null) }
    var stoppedUndo by remember { mutableStateOf(false) }
    val savedPlan = remember(acted, Redraw.shape, stoppedUndo) { StepPlanStore.load(context) }
    fun openLine(id: String?) {
        if (id == null) return
        if (id.startsWith("local-rem:")) {
            val rid = id.removePrefix("local-rem:")
            vm.jarvis.agent.timedReminders.items.value
                .firstOrNull { it.id == rid && it.status != TimedReminders.Status.CANCELLED }
                ?.let { r ->
                    Redraw.shape = Redraw.Shape.Reminded(r.id, r.text, r.at, unsynced = r.aboutId == null)
                }
            return
        }
        host.open(LivingRoute.Item(id))
    }
    // T123/T124 (ADR-036): on some mornings (1 in 4, rolled once a day), offer a short skippable surprise clip if Fan extras are on and nothing urgent is waiting.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (Redraw.shape == Redraw.Shape.Day && nowHour() in 6..11 && !com.kbhatiya999.jarvis.FanExtras.morningRolledToday(context)) {
            val hasUrgent = shown.card.kind == NextStep.Kind.FIX || shown.lines.any { it.tone == MorningScreen.Tone.CARE }
            if (!hasUrgent && com.kbhatiya999.jarvis.FanExtras.on(context)) {
                com.kbhatiya999.jarvis.FanExtras.markMorningRolled(context)
                com.kbhatiya999.jarvis.FanExtras.maybeLaunchSurpriseClip(
                    context = context,
                    moment = com.kbhatiya999.jarvis.domain.SurpriseClipRule.Moment.MORNING_OPEN,
                    hasUrgentOrLate = false,
                )
            }
        }
    }

    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.activity.compose.BackHandler(enabled = Redraw.shape != Redraw.Shape.Day) { Redraw.shape = Redraw.Shape.Day }
        androidx.compose.runtime.LaunchedEffect(Redraw.shape, vm.pendingPlainAction) {
            vm.preferredPlainItemId = (Redraw.shape as? Redraw.Shape.Reminded)?.id
            if (Redraw.shape == Redraw.Shape.PlainAction && vm.pendingPlainAction == null) {
                Redraw.shape = Redraw.Shape.Day
            }
        }
        val feedSnap by com.kbhatiya999.jarvis.core.ConversationFeed.snapshot.collectAsState()
        val cannotState = feedSnap.state as? com.kbhatiya999.jarvis.core.ConversationState.Cannot
        if (Redraw.shape == Redraw.Shape.Day && cannotState != null && cannotState.why.isNotBlank()) {
            val needKeys = com.kbhatiya999.jarvis.domain.KeyError.needsKeyScreen(cannotState.kind)
            LivingCard {
                Text(
                    if (needKeys) NeedsYou.TALK_STOPPED_FULL else cannotState.why,
                    style = LivingType.body,
                    color = if (needKeys) look.text else look.amber,
                )
                if (needKeys) {
                    LivingButtons {
                        LivingButton(NeedsYou.ACTION_TYPE_REMINDER, primary = true, tone = LivingTone.GO) {
                            Redraw.requestTypeReminder()
                        }
                        SmallQuietAction(NeedsYou.ACTION_MORE) { vm.open("accounts", vm.screen) }
                        SmallQuietAction(HeavyMoment.HELP_NOW_LABEL) {
                            com.kbhatiya999.jarvis.HeavyMomentStore.openHelpNow()
                        }
                    }
                }
                CardReply("card:talk-stopped")
            }
        }
        Redraw.why()?.let { Text(it, style = LivingType.small, color = look.muted) }
        if (Redraw.shape == Redraw.Shape.Day) {
            Redraw.stoppedRemUndo?.let { (msg, prev) ->
                LivingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(msg, style = LivingType.small, color = look.muted, modifier = Modifier.weight(1f))
                        if (prev != null) {
                            LivingButton(KeptPlan.UNDO_LABEL) {
                                if (prev.status == TimedReminders.Status.PENDING) {
                                    when (vm.jarvis.agent.timedReminders.restorePending(prev)) {
                                        TimedReminders.RestoreResult.RESTORED -> {
                                            val tid = vm.jarvis.chats.peekTyped() ?: vm.jarvis.chats.typedThread()
                                            vm.jarvis.chats.add(tid, Message.DECISION, "Reminder restored: ${prev.text}.")
                                            Redraw.stoppedRemUndo = null
                                            acted++
                                        }
                                        TimedReminders.RestoreResult.RESTORED_AS_MISSED -> {
                                            val tid = vm.jarvis.chats.peekTyped() ?: vm.jarvis.chats.typedThread()
                                            vm.jarvis.chats.add(tid, Message.DECISION, "Reminder restored (no timer): ${prev.text}.")
                                            Redraw.stoppedRemUndo = KeptPlan.BACK_NO_REMINDER_PASSED to null
                                            acted++
                                        }
                                        TimedReminders.RestoreResult.NOT_RESTORED -> {
                                            Redraw.stoppedRemUndo = null
                                        }
                                    }
                                } else {
                                    if (vm.jarvis.agent.timedReminders.restore(prev)) {
                                        if (Redraw.doneUndoId == prev.id) {
                                            com.kbhatiya999.jarvis.TurnBookBox.notDoneReminder(context, prev)
                                            Redraw.doneUndoId = null
                                        }
                                        val tid = vm.jarvis.chats.peekTyped() ?: vm.jarvis.chats.typedThread()
                                        vm.jarvis.chats.add(tid, Message.DECISION, "Reminder restored: ${prev.text}.")
                                        acted++
                                    }
                                    Redraw.stoppedRemUndo = null
                                }
                            }
                        } else {
                            LivingButton("Got it") { Redraw.stoppedRemUndo = null }
                        }
                    }
                }
            }
        }
        if (!empty && latest != drawn) LivingButtons { LivingButton("Something new · Show") { acted++ } }
        when (val s = Redraw.shape) {
            Redraw.Shape.Day -> {
                LivingCard {
                    Text(shown.say, style = LivingType.title, color = look.text)
                    (if (all) shown.lines + shown.hidden else shown.lines).forEach { line ->
                        Text(
                            "${line.time}  ${line.title}", style = LivingType.body,
                            color = when (line.tone) { MorningScreen.Tone.CARE -> look.amber; MorningScreen.Tone.FAINT -> look.muted; else -> look.text },
                            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { openLine(line.id) }.padding(vertical = 4.dp),
                        )
                    }
                    if (shown.more > 0 && !all) LivingButtons { LivingButton("and ${shown.more} more today") { all = true } }
                    if (shown.upcoming.isNotEmpty()) {
                        Text("Coming up \u00b7 not on your calendar", style = LivingType.small, color = look.muted, modifier = Modifier.padding(top = if (shown.lines.isNotEmpty()) 6.dp else 2.dp))
                        val shownUp = if (allUpcoming) shown.upcoming else shown.upcoming.take(3)
                        shownUp.forEach { line ->
                            Text(
                                "${line.time}  ${line.title}", style = LivingType.body,
                                color = look.text,
                                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { openLine(line.id) }.padding(vertical = 4.dp),
                            )
                        }
                        if (shown.upcoming.size > 3 && !allUpcoming) {
                            LivingButtons { LivingButton("and ${shown.upcoming.size - 3} more coming up") { allUpcoming = true } }
                        }
                    }
                }
                GeminiTalkHomeSection(vm)
                if (FirstPiece.on(context)) LivingButtons { LivingButton("Note") { host.open(LivingRoute.Note) } }
                if (savedPlan != null) {
                    LivingButtons {
                        LivingButton("Continue: ${savedPlan.title} (${savedPlan.safeIndex + 1}/${savedPlan.count})") {
                            Redraw.shape = Redraw.Shape.Plan(savedPlan.markResumed())
                        }
                    }
                } else if (stoppedUndo && StepPlanStore.hasUndo()) {
                    LivingButtons {
                        LivingButton("Plan stopped · Undo") {
                            StepPlanStore.undoStop(context)?.let { Redraw.shape = Redraw.Shape.Plan(it) }
                            stoppedUndo = false
                        }
                    }
                }
                NextStepCard(vm, host, fix, onFix, onLater, questions, given = shown.card, swampAsked = Redraw.swampAsked, onActed = { acted++ }, onDone = { finished = it })
                if (finished != null) DoneMoment(vm, finished!!) { finished = null }
                // asked once: coming back to the day later does not reopen the proposal
                androidx.compose.runtime.LaunchedEffect(Redraw.swampAsked) { if (Redraw.swampAsked > 0) Redraw.swampAsked = 0 }
            }
            is Redraw.Shape.Kept -> KeptShape(vm, s.words, s.needsTime, s.reason)
            is Redraw.Shape.Reminded -> RemindedShape(
                vm = vm,
                host = host,
                s = s,
                onStopped = { prev ->
                    Redraw.stoppedRemUndo = KeptPlan.STOPPED_UNDO to prev
                    acted++
                },
            )
            is Redraw.Shape.Found -> FoundShape(host, s.topic)
            is Redraw.Shape.Plan -> StepPlanView(
                initial = s.plan,
                onPause = { Redraw.shape = Redraw.Shape.Day; acted++ },
                onFinished = { title -> finished = title; Redraw.shape = Redraw.Shape.Day; acted++ },
                onStopped = { stoppedUndo = true; Redraw.shape = Redraw.Shape.Day; acted++ },
            )
            Redraw.Shape.PlainAction -> PlainActionCard(
                vm = vm,
                onConfirmed = { kind, res ->
                    when (kind) {
                        JarvisViewModel.PlainActionKind.STOP_REMINDER,
                        JarvisViewModel.PlainActionKind.DELETE_ITEM,
                        -> {
                            res?.undoTypedReminder?.let { prev ->
                                Redraw.stoppedRemUndo = (res.undoMessage ?: KeptPlan.STOPPED_UNDO) to prev
                                vm.clearPlainResult()
                            } ?: run {
                                if (res?.undoPlanSnapshot != null) vm.clearPlainResult()
                            }
                            acted++
                            Redraw.shape = Redraw.Shape.Day
                        }
                        JarvisViewModel.PlainActionKind.CHECK_SAVED,
                        JarvisViewModel.PlainActionKind.MOVE_REMINDER,
                        -> {
                            vm.clearPlainResult()
                            Redraw.shape = Redraw.Shape.Talk
                        }
                        JarvisViewModel.PlainActionKind.CHANGE_PASSWORD,
                        JarvisViewModel.PlainActionKind.PAYMENT_PAUSE,
                        -> {
                            Redraw.shape = Redraw.Shape.Day
                        }
                    }
                },
                onDismissed = { Redraw.shape = Redraw.Shape.Day },
                onKeptWords = { Redraw.shape = Redraw.Shape.Talk },
            )
            Redraw.Shape.Talk -> TalkShape(vm, host)
        }
    }
}

/** T105 "Got it": shows saved words and asks when to remind. Uses addAt so earlier reminders are never cancelled. */
@Composable
private fun KeptShape(vm: JarvisViewModel, words: String, needsTime: Boolean = false, reason: String? = null) {
    val look = LocalLook.current
    var error by remember(words) { mutableStateOf<String?>(null) }
    var picking by remember(words) { mutableStateOf(false) }
    val tonight = remember { Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 19); set(Calendar.MINUTE, 0) } }
    val tomorrow = remember { Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0) } }
    fun name(ms: Long) = SimpleDateFormat("EEEE d MMMM, h:mm a", Locale.getDefault()).format(java.util.Date(ms))
    fun remind(ms: Long) {
        when (val res = vm.jarvis.agent.timedReminders.addAt(words, ms)) {
            is TimedReminders.Result.Ok -> {
                error = null
                picking = false
                val tid = vm.jarvis.chats.peekTyped() ?: vm.jarvis.chats.typedThread()
                vm.jarvis.chats.add(tid, Message.DECISION, "Reminder set: ${res.reminder.text} — ${name(res.reminder.at)} (on this phone only).")
                Redraw.shape = Redraw.Shape.Reminded(res.reminder.id, res.reminder.text, res.reminder.at, unsynced = true)
            }
            is TimedReminders.Result.Error -> error = res.message
        }
    }
    LivingCard {
        Text(if (needsTime) "No reminder set yet: $words" else "Got it: $words", style = LivingType.title, color = look.text)
        Text(reason ?: if (needsTime) "When should I remind you?" else "It is kept. When should I bring it back?", style = LivingType.body, color = look.muted)
        error?.let { Text(it, style = LivingType.small, color = look.amber) }
        LivingButtons {
            if (tonight.timeInMillis > System.currentTimeMillis()) LivingButton("Tonight, 7 pm") { remind(tonight.timeInMillis) }
            LivingButton("Tomorrow, 9 am") { remind(tomorrow.timeInMillis) }
            LivingButton("I'll say the date") { picking = true }
            LivingButton("No date, just keep it") { Redraw.shape = Redraw.Shape.Day }
        }
        if (picking) DateWordsField(System.currentTimeMillis(), 9 * 60) { ms -> remind(ms) }
        CardReply("card:kept:${words.hashCode()}", words)
    }
}

/** W2/W3 Clear confirmation for an offline reminder: what, day, time, unsynced note, notifications warning, Change and Undo. */
@Composable
private fun RemindedShape(
    vm: JarvisViewModel,
    host: LivingHost,
    s: Redraw.Shape.Reminded,
    onStopped: (TimedReminders.Reminder?) -> Unit = {},
) {
    val look = LocalLook.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var picking by remember(s.id) { mutableStateOf(false) }
    var error by remember(s.id) { mutableStateOf<String?>(null) }
    var billDeclined by remember(s.id) { mutableStateOf(false) }
    val timedItems = vm.jarvis.agent.timedReminders.items.observe()
    val liveRem = timedItems.firstOrNull { it.id == s.id }
    val isPending = liveRem == null || liveRem.status == TimedReminders.Status.PENDING
    val feedSnap by com.kbhatiya999.jarvis.core.ConversationFeed.snapshot.collectAsState()
    val heavyRev = com.kbhatiya999.jarvis.HeavyMomentStore.revision
    val notifsOff = remember(s.id, picking) { !com.kbhatiya999.jarvis.areNotificationsEnabled(context) }
    val billNotifsOff = remember(s.id, picking) { com.kbhatiya999.jarvis.BillFollowUps.notificationsOff(context) }
    val heavyPaused = remember(heavyRev, s.id) { com.kbhatiya999.jarvis.HeavyMomentStore.isCoachingPaused(context) }
    val inHeavy = com.kbhatiya999.jarvis.HeavyMomentStore.isOpen || DistressCheck.isHeavy(s.words)
    val askBillFollowUp = !billDeclined && BillFollowUp.shouldAsk(
        words = s.words,
        alreadyOptedIn = liveRem?.billFollowUp == true,
        alreadySent = liveRem?.billFollowUpSent == true,
        inTalk = feedSnap.active,
        inHeavyMoment = inHeavy,
        heavyPaused = heavyPaused,
        notificationsOff = billNotifsOff,
    )
    val whenLabel = remember(s.atMs) {
        SimpleDateFormat("EEEE d MMMM, h:mm a", Locale.getDefault()).format(java.util.Date(s.atMs))
    }
    LivingCard {
        val heading = when (liveRem?.status) {
            TimedReminders.Status.SAID, TimedReminders.Status.MISSED -> "Reminder rang: ${s.words}"
            TimedReminders.Status.QUIET -> "Reminder (quiet): ${s.words}"
            else -> "Reminder set: ${s.words}"
        }
        Text(heading, style = LivingType.title, color = look.text)
        Text(whenLabel, style = LivingType.body, color = look.text)
        Text(
            if (s.unsynced) "On this phone only \u00b7 not on your calendar." else "Not on your calendar.",
            style = LivingType.small,
            color = look.muted,
        )
        com.kbhatiya999.jarvis.QuietHoursApprovals.pickedTimeNote(context, s.atMs)?.let { note ->
            Text(note, style = LivingType.small, color = look.text)
        }
        if (liveRem?.billFollowUp == true && !liveRem.billFollowUpSent) {
            val nextMorningAt = liveRem.billFollowUpAt ?: com.kbhatiya999.jarvis.BillFollowUps.nextMorningAfter(context, liveRem.billLastRangAt ?: s.atMs)
            Text(
                BillFollowUp.confirmedLine(com.kbhatiya999.jarvis.PhoneFaint.formatDateLabel(nextMorningAt)),
                style = LivingType.small,
                color = look.muted,
            )
        } else if (askBillFollowUp) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(BillFollowUp.QUESTION, style = LivingType.body, color = look.text)
                LivingButtons {
                    LivingButton(BillFollowUp.ACTION_YES, primary = true, tone = LivingTone.GO) {
                        com.kbhatiya999.jarvis.BillFollowUps.enableForTimed(context, s.id, true)
                    }
                    LivingButton(BillFollowUp.ACTION_NO) {
                        billDeclined = true
                        com.kbhatiya999.jarvis.BillFollowUps.enableForTimed(context, s.id, false)
                    }
                }
            }
        }
        if (notifsOff) {
            Text(
                "Notifications are off, so this won't alert you until you turn them on.",
                style = LivingType.small,
                color = look.amber,
            )
            LivingButtons {
                LivingButton("Turn on notifications") {
                    val intent = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(intent) }
                }
            }
        }
        error?.let { Text(it, style = LivingType.small, color = look.amber) }
        LivingButtons {
            LivingButton("Change") { picking = !picking }
            LivingButton(KeptPlan.STOP_REMINDER) {
                Redraw.doneUndoId = null
                if (isPending) {
                    val prev = vm.jarvis.agent.timedReminders.items.value.firstOrNull {
                        it.id == s.id && it.status == TimedReminders.Status.PENDING
                    }
                    val cancelled = vm.jarvis.agent.timedReminders.cancelById(s.id)
                    if (cancelled) {
                        val tid = vm.jarvis.chats.peekTyped() ?: vm.jarvis.chats.typedThread()
                        vm.jarvis.chats.add(tid, Message.DECISION, "Reminder stopped: ${s.words}.")
                        onStopped(prev)
                    } else {
                        host.note(Outcome.NOT_SAVED)
                    }
                } else {
                    val prev = vm.jarvis.agent.timedReminders.items.value.firstOrNull { it.id == s.id }
                    val dismissed = vm.jarvis.agent.timedReminders.dismiss(s.id)
                    if (dismissed) {
                        com.kbhatiya999.jarvis.TypedReminderActions.cancelNotice(context, s.id)
                        val tid = vm.jarvis.chats.peekTyped() ?: vm.jarvis.chats.typedThread()
                        vm.jarvis.chats.add(tid, Message.DECISION, "Reminder stopped: ${s.words}.")
                        onStopped(prev)
                    } else {
                        host.note(Outcome.NOT_SAVED)
                    }
                }
                Redraw.shape = Redraw.Shape.Day
            }
            LivingButton("Done") {
                if (!isPending && (liveRem?.status == TimedReminders.Status.SAID || liveRem?.status == TimedReminders.Status.MISSED)) {
                    val prev = liveRem
                    if (vm.jarvis.agent.timedReminders.dismiss(s.id)) {
                        prev?.let { com.kbhatiya999.jarvis.TurnBookBox.doneReminder(context, it) }
                        Redraw.doneUndoId = prev?.id
                        com.kbhatiya999.jarvis.TypedReminderActions.cancelNotice(context, s.id)
                        val tid = vm.jarvis.chats.peekTyped() ?: vm.jarvis.chats.typedThread()
                        vm.jarvis.chats.add(tid, Message.DECISION, "Reminder dismissed: ${s.words}.")
                        onStopped(prev)
                    } else {
                        host.note(Outcome.NOT_SAVED)
                    }
                }
                Redraw.shape = Redraw.Shape.Day
            }
        }
        if (picking) {
            DateWordsField(s.atMs, 9 * 60) { newMs ->
                when (val res = vm.jarvis.agent.timedReminders.moveById(s.id, newMs, includeRung = true)) {
                    is TimedReminders.Result.Ok -> {
                        error = null
                        picking = false
                        val updated = SimpleDateFormat("EEEE d MMMM, h:mm a", Locale.getDefault()).format(java.util.Date(res.reminder.at))
                        val tid = vm.jarvis.chats.peekTyped() ?: vm.jarvis.chats.typedThread()
                        vm.jarvis.chats.add(tid, Message.DECISION, "Reminder moved: ${res.reminder.text} — $updated (on this phone only).")
                        Redraw.shape = s.copy(atMs = res.reminder.at)
                    }
                    is TimedReminders.Result.Error -> error = res.message
                }
            }
        }
        CardReply(KeptWords.thingOfReminder(s.id, liveRem?.aboutId), s.words)
    }
}

/** T106 Your own words with the day you said them; nothing is rewritten. */
@Composable
private fun FoundShape(host: LivingHost, topic: String) {
    val look = LocalLook.current
    val rows = remember(topic) { host.reads.search(topic) }
    var open by remember(topic) { mutableStateOf<ListRow?>(null) }
    LivingCard {
        val one = open
        if (one != null) {
            Text("\u201c${one.body?.takeIf { it.isNotBlank() } ?: one.title}\u201d", style = LivingType.title, color = look.text)
            one.detail?.let { Text("You said this: $it", style = LivingType.small, color = look.muted) }
            LivingButtons { LivingButton("Back to all") { open = null } }
        } else if (rows.isEmpty()) {
            Text("I found nothing you said about $topic.", style = LivingType.title, color = look.text)
            Text("I looked through your notes, lists and past talk on this phone.", style = LivingType.small, color = look.muted)
        } else {
            rows.take(6).forEach { row ->
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { if (row.isRemark) open = row else host.open(LivingRoute.Item(row.id)) }.padding(vertical = 6.dp)) {
                    Text(row.title, style = LivingType.body, color = look.text)
                    row.detail?.let { Text(it, style = LivingType.small, color = look.muted) }
                }
            }
        }
        CardReply("card:found:$topic")
    }
}

/** T109 The normal talk's answer, here; offline the words are still kept and the talk says so. */
@Composable
private fun TalkShape(vm: JarvisViewModel, host: LivingHost) {
    val look = LocalLook.current
    val chats = vm.jarvis.chats
    chats.threads.observe()
    val thread = vm.lastTypedThreadId?.takeIf { chats.thread(it) != null } ?: chats.peekTyped()
    val none = remember { Watchable<List<Message>>(emptyList()) }
    val messages = (thread?.let { chats.messagesOf(it) } ?: none).observe()
    val asked = messages.indexOfLast { it.role == Message.USER }
    val userText = if (asked >= 0) messages[asked].text else ""
    val after = if (asked < 0) emptyList() else messages.drop(asked + 1)
    val reply = after.lastOrNull { it.role == Message.JARVIS }?.text
    val note = after.lastOrNull { it.role == Message.DECISION || it.role == Message.ROUTE }?.text
    val saved = after.lastOrNull { it.role == Message.DECISION && it.text.startsWith("Saved: ") }?.text
    val context = androidx.compose.ui.platform.LocalContext.current
    val errorForThread = vm.lastTypedError?.takeIf { it.threadId == thread }
    val visibleNote = note?.takeUnless { n ->
        // W22: once a key change cleared a failure, do not re-show that old failure line from chat history.
        errorForThread == null && n in vm.clearedFailureTexts
    }
    val offerSteps = remember(userText, reply) { !reply.isNullOrBlank() && StepPlan.isHowDoI(userText) }
    LivingCard {
        if (userText.isNotBlank()) Text("You: $userText", style = LivingType.small, color = look.muted)
        saved?.let { Text(it, style = LivingType.small, color = look.muted) }
        val openKeys = reply.isNullOrBlank() && !vm.asking &&
            com.kbhatiya999.jarvis.domain.KeyError.needsKeyScreen(errorForThread?.kind)
        val shownLine = when {
            !reply.isNullOrBlank() -> reply
            vm.asking -> "Thinking…"
            openKeys -> "${NeedsYou.SAVED_ON_PHONE}. ${NeedsYou.TALK_STOPPED_FULL}"
            errorForThread != null -> errorForThread.text
            !visibleNote.isNullOrBlank() -> visibleNote
            userText.isNotBlank() -> NeedsYou.SAVED_ON_PHONE
            else -> "Nothing sent yet."
        }
        Text(shownLine, style = LivingType.body, color = look.text)
        LivingButtons {
            if (openKeys) {
                LivingButton(NeedsYou.ACTION_TYPE_REMINDER, primary = true, tone = LivingTone.GO) {
                    Redraw.requestTypeReminder()
                }
                SmallQuietAction(NeedsYou.ACTION_MORE) { vm.open("accounts", vm.screen) }
                SmallQuietAction(HeavyMoment.HELP_NOW_LABEL) {
                    com.kbhatiya999.jarvis.HeavyMomentStore.openHelpNow()
                }
            }
            if (offerSteps) {
                LivingButton("Shall I keep these as steps?") {
                    StepPlan.fromAnswer(userText, reply!!)?.let { plan ->
                        StepPlanStore.save(context, plan)
                        Redraw.shape = Redraw.Shape.Plan(plan)
                    }
                }
            }
            LivingButton("Open the talk") { host.open(LivingRoute.Coach) }
        }
        CardReply("card:talk:${userText.hashCode()}", userText)
    }
}

/** 145/40.131 Confirmation card for plain typed requests ("stop the dentist reminder", "delete that", etc.). Never acts without a tap. */
@Composable
internal fun PlainActionCard(
    vm: JarvisViewModel,
    onConfirmed: (JarvisViewModel.PlainActionKind, JarvisViewModel.PlainActionResult?) -> Unit = { _, _ -> },
    onDismissed: () -> Unit = {},
    onKeptWords: () -> Unit = {},
) {
    val action = vm.pendingPlainAction ?: return
    val look = LocalLook.current
    LivingCard {
        Text(action.heading, style = LivingType.title, color = look.text)
        action.detail?.let { Text(it, style = LivingType.small, color = look.muted) }
        LivingButtons {
            if (action.options.isNotEmpty()) {
                val tone = if (action.kind == JarvisViewModel.PlainActionKind.DELETE_ITEM) LivingTone.DESTRUCTIVE else LivingTone.NEUTRAL
                action.options.forEach { opt ->
                    LivingButton(opt.buttonLabel, primary = !action.ambiguous, tone = tone) {
                        val res = vm.confirmPlainAction(opt)
                        onConfirmed(action.kind, res)
                    }
                }
            } else {
                action.buttonLabel?.let { label ->
                    LivingButton(label, primary = true) {
                        val res = vm.confirmPlainAction(null)
                        onConfirmed(action.kind, res)
                    }
                }
            }
            if (action.ambiguous) {
                LivingButton(com.kbhatiya999.jarvis.domain.ItemMatch.NONE_OF_THESE) {
                    vm.dismissPlainAction()
                    onDismissed()
                }
            }
            LivingButton(com.kbhatiya999.jarvis.domain.ItemMatch.KEEP_THESE_WORDS) {
                vm.keepPlainActionWords()
                onKeptWords()
            }
        }
        CardReply("card:plain:${action.heading.hashCode()}", action.heading)
    }
}

/** 145/40.131 Inline result and Undo row for plain typed requests executed inside CoachPane or CoachBox. */
@Composable
internal fun PlainResultUndoCard(vm: JarvisViewModel) {
    val res = vm.lastPlainResult ?: return
    val look = LocalLook.current
    val context = androidx.compose.ui.platform.LocalContext.current
    LivingCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(res.text, style = LivingType.small, color = look.muted, modifier = Modifier.weight(1f))
            val typedPrev = res.undoTypedReminder
            val planSnap = res.undoPlanSnapshot
            if (typedPrev != null) {
                LivingButton(KeptPlan.UNDO_LABEL) {
                    when (vm.jarvis.agent.timedReminders.restorePending(typedPrev)) {
                        TimedReminders.RestoreResult.RESTORED -> {
                            val tid = vm.jarvis.chats.peekTyped() ?: vm.jarvis.chats.typedThread()
                            vm.jarvis.chats.add(tid, Message.DECISION, "Reminder restored: ${typedPrev.text}.")
                            if (Redraw.stoppedRemUndo?.second?.id == typedPrev.id) Redraw.stoppedRemUndo = null
                            vm.clearPlainResult()
                        }
                        TimedReminders.RestoreResult.RESTORED_AS_MISSED -> {
                            val tid = vm.jarvis.chats.peekTyped() ?: vm.jarvis.chats.typedThread()
                            vm.jarvis.chats.add(tid, Message.DECISION, "Reminder restored (no timer): ${typedPrev.text}.")
                            if (Redraw.stoppedRemUndo?.second?.id == typedPrev.id) Redraw.stoppedRemUndo = null
                            vm.setPlainResultNotice(KeptPlan.BACK_NO_REMINDER_PASSED)
                        }
                        TimedReminders.RestoreResult.NOT_RESTORED -> {
                            vm.clearPlainResult()
                        }
                    }
                }
            } else if (planSnap != null) {
                LivingButton(KeptPlan.UNDO_LABEL) {
                    val undoRes = com.kbhatiya999.jarvis.GeminiTalkController.undoPlanAction(context, planSnap)
                    if (!undoRes.message.isNullOrBlank()) {
                        vm.setPlainResultNotice(undoRes.message)
                    } else {
                        vm.clearPlainResult()
                    }
                }
            } else {
                LivingButton("Got it") { vm.clearPlainResult() }
            }
        }
    }
}

private fun redrawToday(): String = Calendar.getInstance().let { "%04d-%02d-%02d".format(it.get(Calendar.YEAR), it.get(Calendar.MONTH) + 1, it.get(Calendar.DAY_OF_MONTH)) }

private val DONE_LINES = listOf("That one is off your plate.", "Done is done. Nice.", "One less thing to carry.")

/** T115 A tick after your own Done, with a small picture and one stored line when Fan extras allow. Silent, in the free space, gone by itself. */
@Composable
private fun DoneMoment(vm: JarvisViewModel, title: String, over: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val look = LocalLook.current
    val private = remember(title) { com.kbhatiya999.jarvis.domain.PrivacyPolicy.isSensitive(null, title, "") }
    val extras = remember(title) { com.kbhatiya999.jarvis.FanExtras.small(context, private) }
    val still = remember(title) {
        if (!extras) null else com.kbhatiya999.jarvis.persona.PersonaPacks.art(context, vm.jarvis.app.choices.activePersonaPluginId, com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.CELEBRATION_DONE.key)?.still
    }
    androidx.compose.runtime.LaunchedEffect(title) { kotlinx.coroutines.delay(4_000); over() }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        still?.let { Box(Modifier.size(56.dp)) { com.kbhatiya999.jarvis.StageArt(it, null, moving = false, loop = false, fade = false, description = "") } }
        Column {
            Text("✓ Done", style = LivingType.body, color = look.text)
            if (extras) Text("${DONE_LINES[title.hashCode().mod(DONE_LINES.size)]} (Jarvis coach line, not a quote)", style = LivingType.small, color = look.muted)
        }
    }
}

