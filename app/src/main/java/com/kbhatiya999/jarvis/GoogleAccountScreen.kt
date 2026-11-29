package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.memory.GeminiLinks

/**
 * The Google users: the emails whose accounts the person uses with Gemini and AI Studio. An email is used for one thing, to open a Google website as that user, so the right account opens
 * without switching in the browser. A Gemini key picks its user on its own card; the default one opens everything else (Gemini's connector, skill and chat pages). There are no account
 * numbers: Google numbers the accounts of a browser by the order they were signed in, which changes; an email does not.
 */
@Composable
fun GoogleAccountScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    var email by remember { mutableStateOf("") }
    val valid = email.isBlank() || GeminiLinks.isEmail(email)
    val emails = settings.googleEmails()
    Page("Google users", onBack = { vm.closeScreen() }) {
        Hint("Jarvis opens Google's websites (AI Studio, Gemini) as one of these users, so the right account opens by default. An email is used for that and nothing else: it is never sent to a model, and it is not part of a key.")
        if (emails.isEmpty()) Hint("None yet.")
        else Group {
            emails.forEachIndexed { i, e ->
                val default = e == settings.webEmail()
                PrefRow(e, if (default) "Default: opens Gemini's connector, skill and chat pages" else null, last = i == emails.lastIndex) {
                    if (default) Chip("Default", ChipKind.Ok) else AppButton("Make default", ButtonKind.Text) { settings.googleEmail = e }
                    AppButton("Remove", ButtonKind.Danger) { settings.removeGoogleEmail(e) }
                }
            }
        }
        SectionLabel("Add a Google user")
        OutlinedTextField(
            value = email, onValueChange = { email = it }, label = { Text("Email") }, placeholder = { Text("you@gmail.com") }, singleLine = true, isError = !valid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
        )
        if (!valid) Hint("That does not look like an email address.", Ui.Bad)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton("Add", ButtonKind.Primary, enabled = email.isNotBlank() && valid) { if (settings.addGoogleEmail(email)) email = "" }
        }
        InfoCard("If a page opens as the wrong account",
            "The page may ignore the email: Google decides. In the page, tap your picture at the top right and choose the right account once. " +
                "In the Gemini app on this phone the account is the one shown under your picture there: change it in the Gemini app, not here.")
    }
}
