package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.GeminiLinks

/**
 * Which Google account Gemini and AI Studio pages open as: its email, not a number. Google numbers the accounts of a browser by the order they were signed in, which differs
 * between browsers and changes on sign-out; an email does not go stale. One setting for every Gemini and AI Studio link.
 */
@Composable
fun GoogleAccountScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    var email by remember { mutableStateOf(settings.googleEmail) }
    val valid = email.isBlank() || GeminiLinks.isEmail(email)
    Page("Google account", onBack = { vm.closeScreen() }) {
        Text("Which Google account has your Gemini?", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Jarvis opens Gemini and Google AI Studio pages as this account. Type its email address.", color = Ui.Muted)
        OutlinedTextField(
            value = email, onValueChange = { email = it }, label = { Text("Email") }, placeholder = { Text("you@gmail.com") }, singleLine = true, isError = !valid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
        )
        Hint(if (valid) "Stays on this phone. It is only used to pick the account when a page opens." else "That does not look like an email address.", if (valid) Ui.Muted else Ui.Bad)
        Card("If a page opens as the wrong account",
            "Your browser decides. In the page, tap your picture at the top right and choose the right account once, or sign out of the others in that browser. " +
                "In the Gemini app on this phone the account is the one shown under your picture there: change it in the Gemini app, not here.")
        Card("Why not a number?",
            "Google numbers the accounts in a browser by the order you signed in: the first is 0, the next is 1. It differs from browser to browser and changes when you sign out, so a number goes stale. An email does not.")
        AppButton("Save", enabled = valid, modifier = Modifier.fillMaxWidth()) { settings.googleEmail = email; vm.closeScreen() }
        AppButton("Cancel", ButtonKind.Text, modifier = Modifier.fillMaxWidth()) { vm.closeScreen() }
    }
}

@Composable
private fun Card(title: String, text: String) {
    Column(Modifier.fillMaxWidth().background(Ui.Surface, RoundedCornerShape(16.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text(text, color = Ui.Muted, fontSize = 14.sp)
    }
}
