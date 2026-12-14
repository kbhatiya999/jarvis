package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp

/** 84/2.1 (lane 1) Quick capture straight to the inbox, separate from Coach. */
@Composable
fun CaptureSheet(host: LivingHost, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    var text by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    fun submit() {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) {
            host.note(host.actions.capture(trimmed))
            onClose()
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }

    Column(
        modifier.fillMaxWidth()
            .background(look.sheet, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .navigationBarsPadding()
            .imePadding()
            .padding(20.dp),
    ) {
        LayerTag(Layer.IN_TRAY)
        Text("Capture to inbox", style = LivingType.small, color = look.accent)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth()
                .padding(vertical = 12.dp)
                .focusRequester(focusRequester),
            textStyle = LivingType.body,
            placeholder = {
                Text(
                    if (stealth) "Type a note" else "What's on your mind?",
                    style = LivingType.body,
                    color = look.muted,
                )
            },
            maxLines = 4,
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = look.text,
                unfocusedTextColor = look.text,
                cursorColor = look.accent,
                focusedBorderColor = look.accent,
                unfocusedBorderColor = look.line,
                focusedContainerColor = look.card,
                unfocusedContainerColor = look.card,
                focusedPlaceholderColor = look.muted,
                unfocusedPlaceholderColor = look.muted,
            ),
        )
        LivingButtons {
            LivingButton("Save", primary = true) { submit() }
            LivingButton("Cancel") { onClose() }
        }
    }
}
