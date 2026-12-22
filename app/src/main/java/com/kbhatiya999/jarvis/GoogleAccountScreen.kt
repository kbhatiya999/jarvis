package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import com.kbhatiya999.jarvis.living.LocalLook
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
    Page("Google accounts", onBack = { vm.closeScreen() }) { GoogleUsersBlock(vm) }
}

/** The Google users (the list, the default, add one, the guide): the page above and a section of Accounts (11/2.2). */
@Composable
internal fun GoogleUsersBlock(vm: JarvisViewModel) {
    val look = LocalLook.current
    val settings = vm.jarvis.memory.settings.live()
    var email by remember { mutableStateOf("") }
    val valid = email.isBlank() || GeminiLinks.isEmail(email)
    val emails = settings.googleEmails()
    run {
        Block("Google users") {
            Hint("Add every Google account you use with Gemini. Jarvis opens Gemini and AI Studio as them, and sets up and tests the Google Home wake routine in each one (Talking & voice, Google Home wake). Emails are used for that and nothing else: never sent to a model.")
            if (emails.isEmpty()) Hint("None yet.")
            // The email gets the whole width (it used to wrap beside two buttons); what can be done with it sits on its own line under it.
            emails.forEachIndexed { i, e ->
                val default = e == settings.webEmail()
                if (i > 0) BlockDivider()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(e, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = look.text)
                        Text((if (default) "Default. " else "") + (settings.routineAccounts()[e]?.let { "Wake routine is set up" } ?: "No wake routine yet"), color = look.muted, fontSize = 13.sp)
                    }
                    if (default) Chip("Default", ChipKind.Ok)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (!default) AppButton("Make default", ButtonKind.Text) { settings.googleEmail = e }
                    AppButton("Remove", ButtonKind.Danger) { settings.removeGoogleEmail(e) }
                }
            }
            BlockDivider()
            BlockTitle("Add a Google user")
            OutlinedTextField(
                value = email, onValueChange = { email = it }, label = { Text("Email") }, placeholder = { Text("you@gmail.com") }, singleLine = true, isError = !valid,
                colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
            )
            if (!valid) Hint("That does not look like an email address.", look.red)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppButton("Add", ButtonKind.Done, enabled = email.isNotBlank() && valid) { if (settings.addGoogleEmail(email)) email = "" }
            }
        }
        InfoCard("If a page opens as the wrong account",
            "The page may ignore the email: Google decides. In the page, tap your picture at the top right and choose the right account once. " +
                "In the Gemini app the wake test switches to each account for you; for anything else, change the account under your picture in the Gemini app.")
    }
}
