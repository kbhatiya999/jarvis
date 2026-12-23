package com.kbhatiya999.jarvis.living

import androidx.compose.runtime.LaunchedEffect
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.observe

/**
 * T78c, T91 The one box: say or type, to add something, ask what you said or talk to the coach. The last answer and what was saved stand above it, with a way to take it back;
 * tapping them opens the whole conversation.
 */
/** T87/T60 What happens to what Jarvis hears, the same words wherever it is told. */
internal const val HEARING_TRUTH = "Your voice goes to Google to become text. Other companies' models get none of your words unless you allow it; background check-ins may send them a short summary."

@Composable
internal fun CoachBox(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val context = LocalContext.current
    val chats = vm.jarvis.chats
    chats.threads.observe()
    val noLines = remember { Watchable<List<Message>>(emptyList()) }
    val messages = (chats.peekTyped()?.let { chats.messagesOf(it) } ?: noLines).observe()
    // Only what answered the last thing typed; an old conversation is not repeated on the first screen.
    var sentAfter by rememberSaveable { mutableStateOf(-1) }
    val since = if (sentAfter < 0) emptyList() else messages.drop(sentAfter)
    val reply = since.lastOrNull { it.role == Message.JARVIS }?.text
    val saved = since.lastOrNull { it.role == Message.DECISION && it.text.startsWith("Saved: ") }?.text
    var input by rememberSaveable { mutableStateOf("") }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) vm.talkNow() }
    fun send(text: String) {
        sentAfter = messages.size
        vm.sendText(text)
    }

    // T87 said once by the box, before you first use it: the same truth as the privacy screen
    val told = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("screens", android.content.Context.MODE_PRIVATE)
    var tellHearing by remember { mutableStateOf(!told.getBoolean("told_hearing", false)) }
    LaunchedEffect(Unit) { told.edit().putBoolean("told_hearing", true).apply() } // shown this once only
    Column(modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (tellHearing) LivingCard {
            Text(HEARING_TRUTH, style = LivingType.small, color = look.text)
            LivingButtons { LivingButton("Got it") { tellHearing = false } }
        }
        if (sentAfter >= 0 && (reply != null || saved != null || vm.asking)) LivingCard {
            Column(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open the conversation") { host.open(LivingRoute.Coach) },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (vm.asking) Text("Working on it…", style = LivingType.small, color = look.muted)
                reply?.let { Text(it, style = LivingType.body, color = look.text, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                saved?.let { Text(it, style = LivingType.small, color = look.go) }
            }
            if (saved != null) LivingButtons { LivingButton("I didn't mean that") { send("I was joking") } }
        }
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            textStyle = LivingType.body,
            placeholder = { Text("Say or type here", style = LivingType.body, color = look.muted) },
            maxLines = 4,
            shape = RoundedCornerShape(20.dp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = look.text,
                unfocusedTextColor = look.text,
                cursorColor = look.accent,
                focusedBorderColor = look.accent,
                unfocusedBorderColor = look.line,
                focusedContainerColor = look.card,
                unfocusedContainerColor = look.card,
            ),
        )
        LivingButtons {
            LivingButton("Add", primary = input.isNotBlank()) {
                if (input.isNotBlank()) {
                    send(input)
                    input = ""
                }
            }
            LivingButton("What did I say?") { input = "What did I say about " }
            LivingButton(if (vm.listening) "Stop" else "Talk") {
                if (vm.listening) vm.toggleVoice()
                else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.talkNow()
                else mic.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}
