package com.kbhatiya999.jarvis.living

import android.content.Context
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp

private const val DRAFT_PREFS = "capture"
private const val DRAFT_KEY = "draft"

/** 84/2.1 (lane 1) Quick capture straight to the inbox, separate from Coach. */
@Composable
fun CaptureSheet(host: LivingHost, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(DRAFT_PREFS, Context.MODE_PRIVATE) }
    val initial = remember(prefs) { prefs.getString(DRAFT_KEY, "").orEmpty() }
    // Keep the cursor at the end when restoring a saved draft so typing picks up where it stopped.
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    var closed by remember { mutableStateOf(false) } // 144/5.2 typing while the sheet closes must not bring the draft back

    fun submit() {
        val trimmed = field.text.trim()
        if (trimmed.isNotEmpty() && !closed) {
            // 145/40.116 Heavy-moment safeguard: stop before capturing, keep words in the box.
            if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                    context = context,
                    rawWords = trimmed,
                    onContinue = { continued ->
                        val outcome = host.actions.capture(continued, bypassHeavy = true)
                        host.note(outcome)
                        if (outcome != Outcome.NOT_SAVED) {
                            closed = true
                            prefs.edit().remove(DRAFT_KEY).apply()
                            field = TextFieldValue("")
                            onClose()
                        }
                    },
                )
            ) {
                return
            }
            val outcome = host.actions.capture(trimmed)
            host.note(outcome)
            if (outcome == Outcome.NOT_SAVED) return
            closed = true
            prefs.edit().remove(DRAFT_KEY).apply()
            field = TextFieldValue("")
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
        Text("What is on your mind?", style = LivingType.title, color = look.text)
        OutlinedTextField(
            value = field,
            onValueChange = {
                val changed = !closed && it.text != field.text
                if (!closed) field = it
                if (changed) {
                    if (it.text.isEmpty()) prefs.edit().remove(DRAFT_KEY).apply()
                    else prefs.edit().putString(DRAFT_KEY, it.text).apply()
                }
            },
            modifier = Modifier.fillMaxWidth()
                .padding(vertical = 12.dp)
                .focusRequester(focusRequester),
            textStyle = LivingType.body,
            placeholder = {
                Text(
                    "Say it in your own words",
                    style = LivingType.body,
                    color = look.muted,
                )
            },
            maxLines = 4,
            shape = RoundedCornerShape(20.dp),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Default, // 92/3.19 the key is a new line; Save is the button
            ),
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
