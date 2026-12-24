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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.observe
import com.kbhatiya999.jarvis.domain.FreeWords
import com.kbhatiya999.jarvis.domain.MorningScreen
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
        data class Kept(val words: String) : Shape
        data class Found(val topic: String) : Shape
        data class Plan(val plan: StepPlan.Plan) : Shape
        data object Talk : Shape
    }

    var shape by mutableStateOf<Shape>(Shape.Day)
    var swampAsked by mutableIntStateOf(0)

    fun why(): String? = when (val s = shape) {
        Shape.Day -> null
        is Shape.Kept -> "You told me something to remember"
        is Shape.Found -> "You asked about ${s.topic}"
        is Shape.Plan -> StepPlan.whyLine(s.plan)
        Shape.Talk -> "You asked me something"
    }

    /** T105/T109 Typed words from the bar. Rules first; the rest is the normal talk. */
    fun told(vm: JarvisViewModel, host: LivingHost, words: String) {
        when (val want = FreeWords.of(words)) {
            FreeWords.Want.Swamped -> { shape = Shape.Day; swampAsked++ }
            FreeWords.Want.FillScreen -> com.kbhatiya999.jarvis.FanExtras.openAskedFullScreen(vm.getApplication())
            is FreeWords.Want.Music -> com.kbhatiya999.jarvis.VoiceQuickCommands.handle(vm.getApplication(), words)
            is FreeWords.Want.Recall -> shape = Shape.Found(want.topic)
            is FreeWords.Want.Keep -> {
                val outcome = host.actions.capture(want.words)
                host.note(outcome)
                if (outcome != Outcome.NOT_SAVED) shape = Shape.Kept(want.words) else { shape = Shape.Talk; vm.sendText(words) }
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
    val best = vm.jarvis.app.today.nowState().let { listOfNotNull(it.primary) + it.alternates }.map { it.id }
    val todos = LivingV2.reads.engageRows().sortedBy { best.indexOf(it.id).let { i -> if (i < 0) best.size else i } }.map {
        val due = it.dueMs
        NextStep.Todo(it.id, it.title, overdue = due != null && due < now && clock.localDate(due) != today, dueToday = due != null && clock.localDate(due) == today, movable = due == null)
    }
    val minute = nowMinute()
    val timed = day.appointments.filter { it.startMin >= minute }.sortedBy { it.startMin }.map { NextStep.Timed(it.id, it.title, hhmm(it.startMin)) }
    val late = LivingV2.reads.waitingItems().filter { w -> w.sinceMs != null && now - w.sinceMs > 3 * 86_400_000L }
        .map { MorningScreen.Line("late", "${it.who ?: "Someone"} owes you a reply", MorningScreen.Tone.FAINT, it.id) }
    return MorningScreen.of(MorningScreen.Input(nowHour(), fix, questions, timed, todos, late, toSend))
}

/** The top reads, the thumb acts: one sentence, up to three lines, two quiet doors and one card. */
@Composable
internal fun RedrawDay(vm: JarvisViewModel, host: LivingHost, fix: String?, onFix: () -> Unit, onLater: () -> Unit, questions: Int, toSend: Int) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var acted by remember { mutableIntStateOf(0) }
    // T104 drawn on opening and after your own action; anything that arrives meanwhile waits behind "Show"
    val drawn = remember(acted, fix, Redraw.shape) { screenOf(vm, host, fix, questions, toSend) }
    val latest = remember(stamp, acted, questions, toSend, fix) { screenOf(vm, host, fix, questions, toSend) }
    val empty = drawn.card.kind == NextStep.Kind.ADD && drawn.lines.isEmpty()
    val shown = if (empty) latest else drawn
    var all by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf<String?>(null) }
    var stoppedUndo by remember { mutableStateOf(false) }
    val savedPlan = remember(acted, Redraw.shape, stoppedUndo) { StepPlanStore.load(context) }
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
        Redraw.why()?.let { Text(it, style = LivingType.small, color = look.muted) }
        if (!empty && latest != drawn) LivingButtons { LivingButton("Something new · Show") { acted++ } }
        when (val s = Redraw.shape) {
            Redraw.Shape.Day -> {
                LivingCard {
                    Text(shown.say, style = LivingType.title, color = look.text)
                    (if (all) shown.lines + shown.hidden else shown.lines).forEach { line ->
                        Text(
                            "${line.time}  ${line.title}", style = LivingType.body,
                            color = when (line.tone) { MorningScreen.Tone.CARE -> look.amber; MorningScreen.Tone.FAINT -> look.muted; else -> look.text },
                            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { line.id?.let { host.open(LivingRoute.Item(it)) } }.padding(vertical = 4.dp),
                        )
                    }
                    if (shown.more > 0 && !all) LivingButtons { LivingButton("and ${shown.more} more today") { all = true } }
                }
                if (shown.doors.isNotEmpty()) LivingButtons { shown.doors.forEach { d -> LivingButton(d.label) { host.open(LivingRoute.Handover) } } }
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
            is Redraw.Shape.Kept -> KeptShape(vm, s.words)
            is Redraw.Shape.Found -> FoundShape(host, s.topic)
            is Redraw.Shape.Plan -> StepPlanView(
                initial = s.plan,
                onPause = { Redraw.shape = Redraw.Shape.Day; acted++ },
                onFinished = { title -> finished = title; Redraw.shape = Redraw.Shape.Day; acted++ },
                onStopped = { stoppedUndo = true; Redraw.shape = Redraw.Shape.Day; acted++ },
            )
            Redraw.Shape.Talk -> TalkShape(vm, host)
        }
    }
}

/** T105 "Got it": it is already kept; a date is added only if you pick one. */
@Composable
private fun KeptShape(vm: JarvisViewModel, words: String) {
    val look = LocalLook.current
    var said by remember(words) { mutableStateOf<String?>(null) }
    var picking by remember(words) { mutableStateOf(false) }
    val tonight = remember { Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 19); set(Calendar.MINUTE, 0) } }
    val saturday = remember { Calendar.getInstance().apply { do add(Calendar.DAY_OF_MONTH, 1) while (get(Calendar.DAY_OF_WEEK) != Calendar.SATURDAY); set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0) } }
    fun name(ms: Long) = SimpleDateFormat("EEEE d MMMM, h:mm a", Locale.getDefault()).format(java.util.Date(ms))
    fun remind(ms: Long) {
        vm.jarvis.agent.timedReminders.armForStep(words, ms, null, "kept")
        said = "I will bring it back ${name(ms)}."
        picking = false
    }
    LivingCard {
        Text("Got it: $words", style = LivingType.title, color = look.text)
        Text(said ?: "It is kept. When should I bring it back?", style = LivingType.body, color = look.muted)
        if (said == null) LivingButtons {
            if (tonight.timeInMillis > System.currentTimeMillis()) LivingButton("Tonight, 7 pm") { remind(tonight.timeInMillis) }
            LivingButton(SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(saturday.time)) { remind(saturday.timeInMillis) }
            LivingButton("I'll say the date") { picking = true }
            LivingButton("No date, just keep it") { Redraw.shape = Redraw.Shape.Day }
        }
        if (picking) DateWordsField(System.currentTimeMillis(), 9 * 60) { ms -> remind(ms) }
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
    }
}

/** T109 The normal talk's answer, here; offline the words are still kept and the talk says so. */
@Composable
private fun TalkShape(vm: JarvisViewModel, host: LivingHost) {
    val look = LocalLook.current
    val chats = vm.jarvis.chats
    chats.threads.observe()
    val thread = chats.peekTyped()
    val none = remember { Watchable<List<Message>>(emptyList()) }
    val messages = (thread?.let { chats.messagesOf(it) } ?: none).observe()
    val asked = messages.indexOfLast { it.role == Message.USER }
    val userText = if (asked >= 0) messages[asked].text else ""
    val after = if (asked < 0) emptyList() else messages.drop(asked + 1)
    val reply = after.lastOrNull { it.role == Message.JARVIS }?.text
    val saved = after.lastOrNull { it.role == Message.DECISION && it.text.startsWith("Saved: ") }?.text
    val context = androidx.compose.ui.platform.LocalContext.current
    val offerSteps = remember(userText, reply) { !reply.isNullOrBlank() && StepPlan.isHowDoI(userText) }
    LivingCard {
        saved?.let { Text(it, style = LivingType.small, color = look.muted) }
        Text(reply ?: if (vm.asking) "Thinking…" else "Kept what you said.", style = LivingType.body, color = look.text)
        LivingButtons {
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

