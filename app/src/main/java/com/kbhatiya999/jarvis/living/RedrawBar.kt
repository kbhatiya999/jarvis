package com.kbhatiya999.jarvis.living

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.StageEnvironment
import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.domain.PhoneAbilities
import com.kbhatiya999.jarvis.rememberActiveSwitch
import com.kbhatiya999.jarvis.rememberPhoneAbilities

/** T102 / 145/40.136 A word at the top that always reads the real abilities list; a tap stops listening, another starts it. */
@Composable
internal fun ListeningWord(
    vm: JarvisViewModel,
    modifier: Modifier = Modifier.fillMaxWidth(),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.End,
) {
    val look = LocalLook.current
    val listening = rememberActiveSwitch(vm)
    val abilities = rememberPhoneAbilities(vm)
    val off = abilities.snapshot.chosenMode == PhoneAbilities.ChosenListenMode.OFF
    val textColor = when {
        abilities.isListening -> look.text
        abilities.showHomeHearBanner -> look.amber
        abilities.hearName.works -> look.text
        else -> look.muted
    }
    Row(modifier, horizontalArrangement = horizontalArrangement) {
        Text(
            abilities.headerText,
            style = LivingType.small,
            color = textColor,
            modifier = Modifier.heightIn(min = 44.dp).clickable(
                role = Role.Button,
                onClickLabel = if (off) "Start listening" else "Stop listening",
            ) {
                listening.choose(if (off) ListenMode.ACTIVE else ListenMode.OFF)
            }.padding(horizontal = 8.dp, vertical = 12.dp),
        )
    }
}

/**
 * T102 / 145/40.47 The bar no screen changes: My day, the box, a plain Talk button (tap = talk, hold = quick add/capture,
 * pulses while listening), and Everything. Replaces the docked ThumbOrbLayer circle.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RedrawBar(
    listening: Boolean,
    onMyDay: () -> Unit,
    onTold: (String) -> Unit,
    onTalk: () -> Unit,
    onCapture: () -> Unit,
    onEverything: () -> Unit,
    onDraftChanged: (String) -> Unit = {},
    clearSignal: Int = 0,
    clearMatch: String = "",
) {
    val look = LocalLook.current
    val context = LocalContext.current
    val view = LocalView.current
    var words by rememberSaveable { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val focusSig = Redraw.focusBoxSignal
    LaunchedEffect(focusSig) {
        if (focusSig > 0) {
            runCatching { focusRequester.requestFocus() }
            Redraw.focusBoxSignal = 0
        }
    }
    LaunchedEffect(words) { onDraftChanged(words) }
    val draftSig = com.kbhatiya999.jarvis.HeavyMomentStore.draftSignal
    LaunchedEffect(draftSig) {
        if (draftSig > 0) {
            val injected = com.kbhatiya999.jarvis.HeavyMomentStore.consumePendingDraft(context)
            if (!injected.isNullOrBlank()) {
                words = injected
                onDraftChanged(injected)
            }
        }
    }
    LaunchedEffect(Unit) {
        val pending = com.kbhatiya999.jarvis.HeavyMomentStore.consumePendingDraft(context)
        if (!pending.isNullOrBlank() && words.isBlank()) {
            words = pending
            onDraftChanged(pending)
        }
    }
    val heavyClearSig = com.kbhatiya999.jarvis.HeavyMomentStore.clearDraftSignal
    LaunchedEffect(heavyClearSig) {
        val match = com.kbhatiya999.jarvis.HeavyMomentStore.clearDraftMatch
        if (heavyClearSig > 0 && match.isNotBlank() && words.trim() == match.trim()) {
            words = ""
            onDraftChanged("")
        }
    }
    LaunchedEffect(clearSignal) {
        if (clearSignal > 0 && clearMatch.isNotBlank() && words.trim() == clearMatch.trim()) {
            words = ""
            onDraftChanged("")
        }
    }
    fun send() {
        val said = words.trim()
        if (said.isEmpty()) return
        // 145/40.116 Keep heavy-moment words in the input box and stop before sending anywhere.
        if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                context = context,
                rawWords = said,
                onContinue = { continued ->
                    words = ""
                    onDraftChanged("")
                    onTold(continued)
                },
            )
        ) {
            return
        }
        words = ""
        onDraftChanged("")
        onTold(said)
    }
    val ringPulse = remember { Animatable(0f) }
    val ringStill = remember(context) { StageEnvironment.systemAnimationsOff(context) }
    LaunchedEffect(listening, ringStill) {
        if (listening && !ringStill) {
            while (true) { ringPulse.snapTo(0f); ringPulse.animateTo(1f, tween(900, easing = LinearEasing)) }
        } else ringPulse.snapTo(0f)
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        LivingCompactButton("My day") { onMyDay() }
        OutlinedTextField(
            value = words,
            onValueChange = { words = it },
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
            textStyle = LivingType.body,
            placeholder = {
                Text(
                    "remind me at 5pm",
                    style = LivingType.body,
                    color = look.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            maxLines = 3,
            shape = RoundedCornerShape(20.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = look.text, unfocusedTextColor = look.text, cursorColor = look.accent,
                focusedBorderColor = look.accent, unfocusedBorderColor = look.line,
                focusedContainerColor = look.card, unfocusedContainerColor = look.card,
            ),
        )
        if (words.isNotBlank()) LivingCompactButton("Send", highlighted = true) { send() }
        Box(
            Modifier
                .size(ORB)
                .drawBehind {
                    if (listening) {
                        val t = if (ringStill) 0.5f else ringPulse.value
                        drawCircle(look.go.copy(alpha = 0.55f * (1f - t)), radius = size.minDimension / 2f + 4.dp.toPx() + 14.dp.toPx() * t, style = Stroke(width = 3.dp.toPx()))
                    }
                }
                .clip(CircleShape)
                .background(if (listening) look.go else look.accent.copy(alpha = 0.18f))
                .livingOutline(if (listening) look.go else look.accent, CircleShape)
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = "Talk",
                    onLongClickLabel = "Add note",
                    onClick = onTalk,
                    onLongClick = { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onCapture() },
                )
                .semantics { contentDescription = if (listening) "Listening. Tap to talk, hold to add note." else "Talk. Hold to add note." },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (listening) "Stop" else "Talk",
                style = LivingType.small.copy(fontSize = 13.sp),
                color = if (listening) look.onGo else look.text,
                maxLines = 1,
            )
        }
        if (words.isBlank()) LivingCompactButton("Everything") { onEverything() }
    }
}
