package com.kbhatiya999.jarvis.living

import android.app.KeyguardManager
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.AndroidPlatform
import com.kbhatiya999.jarvis.TurnBookBox
import com.kbhatiya999.jarvis.domain.LookBack
import com.kbhatiya999.jarvis.observe

/** 148/8.2 The old things to look back on; none while the phone is locked, so no name is shown there. */
@Composable
private fun oldThings(): List<LookBack.Old> {
    val context = LocalContext.current
    val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    val reminders = remember { AndroidPlatform.jarvis(context).agent.timedReminders }.items.observe()
    return remember(locked, TurnBookBox.revision, reminders, System.currentTimeMillis() / 60_000L) {
        if (locked) emptyList() else TurnBookBox.oldThings(context)
    }
}

/** 148/8.2 One late birthday wish, offered on one day only. */
@Composable
internal fun LateWishCard() {
    val context = LocalContext.current
    val look = LocalLook.current
    val old = oldThings()
    LaunchedEffect(old) { TurnBookBox.offerWish(context, old) }
    val offer = remember(old, TurnBookBox.revision) { TurnBookBox.lateWish(context, old) } ?: return
    LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
        Text(offer.reply, style = LivingType.body, color = look.text)
        LivingButtons {
            LivingButton("Wished", primary = true) { TurnBookBox.answer(context, offer.id, true) }
            LivingButton("Leave it") { TurnBookBox.answer(context, offer.id, false) }
        }
    }
}

/** 148/8.2 In the weekly review: what went by last week, said once, then a few old things to let go or keep. */
@Composable
internal fun LookBackCards() {
    val context = LocalContext.current
    val look = LocalLook.current
    val old = oldThings()
    LaunchedEffect(old) { TurnBookBox.lookBack(context, old) }
    val week = remember(old, TurnBookBox.revision) { TurnBookBox.weekLine(context) }
    val offers = remember(old, TurnBookBox.revision) { TurnBookBox.toOffer(context, old) }
    if (old.isNotEmpty() && week != null) {
        LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
            Text(week.reply, style = LivingType.body, color = look.text)
            LivingButtons { LivingButton("OK") { TurnBookBox.seen(context, week.id) } }
        }
    }
    LaunchedEffect(offers) { TurnBookBox.offered(context, offers) }
    offers.forEach { item ->
        LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
            Text(item.title, style = LivingType.body, color = look.text)
            Text("Was for ${spokenDay(item.dateIso)}. Let it go?", style = LivingType.small, color = look.muted)
            LivingButtons {
                LivingButton("Let it go") { TurnBookBox.answerOld(context, item, true) }
                LivingButton("Keep") { TurnBookBox.answerOld(context, item, false) }
            }
        }
    }
}

/** 148/8.2 Home: what was let go, folded away, each with its way back. Nothing while the phone is locked. */
@Composable
internal fun LetGoFold() {
    val context = LocalContext.current
    val look = LocalLook.current
    if (context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return
    var open by remember { mutableStateOf(false) }
    val gone = remember(TurnBookBox.revision) { TurnBookBox.letGoList(context) }
    if (gone.isEmpty()) return
    SmallQuietAction(if (open) "Hide let go" else "Let go (${gone.size})") { open = !open }
    if (!open) return
    LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
        gone.forEach { turn ->
            Text(turn.name, style = LivingType.body, color = look.text)
            LivingButtons { LivingButton("Bring back") { TurnBookBox.bringBack(context, turn.thing) } }
        }
    }
}

private fun spokenDay(iso: String): String = runCatching {
    java.time.LocalDate.parse(iso).format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))
}.getOrDefault(iso)
