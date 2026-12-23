package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.rememberActiveSwitch

/** T102 A word at the top that is always there; a tap stops listening, another starts it. */
@Composable
internal fun ListeningWord(vm: JarvisViewModel) {
    val look = LocalLook.current
    val listening = rememberActiveSwitch(vm)
    val off = listening.mode == ListenMode.OFF
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Text(
            if (off) "Not listening" else "\u25cf Listening", style = LivingType.small, color = if (off) look.muted else look.text,
            modifier = Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClickLabel = if (off) "Start listening" else "Stop listening") {
                listening.choose(if (off) ListenMode.ACTIVE else ListenMode.OFF)
            }.padding(horizontal = 8.dp, vertical = 12.dp),
        )
    }
}

/** T102 The bar no screen changes: My day, the box, a place for the talk circle, Everything. */
@Composable
internal fun RedrawBar(onMyDay: () -> Unit, onTold: (String) -> Unit, onDock: (Offset) -> Unit, onEverything: () -> Unit) {
    val look = LocalLook.current
    var words by rememberSaveable { mutableStateOf("") }
    fun send() {
        val said = words.trim()
        if (said.isNotEmpty()) { words = ""; onTold(said) }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        LivingCompactButton("My day") { onMyDay() }
        OutlinedTextField(
            value = words,
            onValueChange = { words = it },
            modifier = Modifier.weight(1f),
            textStyle = LivingType.body,
            placeholder = { Text("Type\u2026", style = LivingType.body, color = look.muted, maxLines = 1) },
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
        if (words.isNotBlank()) LivingCompactButton("Add") { send() }
        // the talk circle is drawn over this place by the orb layer, which keeps its hold and slide
        Spacer(Modifier.size(ORB).onGloballyPositioned { onDock(it.positionInRoot()) })
        if (words.isBlank()) LivingCompactButton("Everything") { onEverything() }
    }
}
