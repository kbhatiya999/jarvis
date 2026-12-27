package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.AndroidPlatform
import com.kbhatiya999.jarvis.TurnBookBox
import com.kbhatiya999.jarvis.domain.Rhythms
import com.kbhatiya999.jarvis.observe

/** 148/5.1 One small card for each repeating thing: the week's count, at most one setup question, and "how did it go?". */
@Composable
internal fun RhythmCards() {
    val context = LocalContext.current
    val reminders = remember { AndroidPlatform.jarvis(context).agent.timedReminders }.items.observe()
    // read on each redraw, so a new day or a changed reminder shows without a restart
    val cards = remember(TurnBookBox.revision, reminders, System.currentTimeMillis() / 60_000L) { TurnBookBox.rhythmCards(context) }
    cards.forEach { RhythmCard(it) }
}

@Composable
private fun RhythmCard(card: Rhythms.Card) {
    val context = LocalContext.current
    val look = LocalLook.current
    val r = card.rhythm
    val title = r.name.replaceFirstChar { it.uppercase() }
    fun say(words: String) {
        TurnBookBox.say(context, words, r.id)
    }
    LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
        Text(title, style = LivingType.title, color = look.text)
        val count = if (r.paused) "Paused" else "${card.done} of ${card.target} this week"
        Text(listOfNotNull(count, r.area).joinToString(" · "), style = LivingType.small, color = look.muted)
        if (r.paused) {
            LivingButtons { LivingButton("Start again") { say("resume it") } }
        }
        when (card.question) {
            Rhythms.Question.DAY_OFF -> {
                Text("Which is your usual day off?", style = LivingType.body, color = look.text)
                LivingButtons {
                    listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday").forEach { day ->
                        LivingButton(day.take(3)) { say(day) }
                    }
                    LivingButton("It varies") { say("it varies") }
                }
            }
            Rhythms.Question.PUSH -> {
                Text("If it gets tight, shall I push harder?", style = LivingType.body, color = look.text)
                LivingButtons {
                    LivingButton("Yes") { say("yes") }
                    LivingButton("No") { say("no") }
                }
            }
            null -> Unit
        }
        // one question at a time
        if (card.askHow && card.question == null) {
            Text("How did it go?", style = LivingType.body, color = look.text)
            LivingButtons {
                LivingButton("I went", primary = true) { say("i went") }
                LivingButton("Did half") { say("did half") }
                LivingButton("Not today") { say("not today") }
            }
        } else if (card.reminderAsks) {
            Text("Your reminder asks about it today.", style = LivingType.small, color = look.muted)
        }
        CardReply(r.id, r.name)
    }
}
