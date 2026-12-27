package com.kbhatiya999.jarvis

import android.accounts.AccountManager
import android.app.Activity
import android.media.AudioAttributes
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import com.kbhatiya999.jarvis.core.memory.greetAs
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import com.kbhatiya999.jarvis.living.LocalLook
import kotlinx.coroutines.launch

/**
 * Which Google account hand-over uses, pinned on every screen (owner, 2026-12-27): shows it or "not set", switches between
 * the saved ones and adds another. Android's own chooser gives one picked account; no permission, nothing is read.
 */
@Composable
fun HandoverAccountBar(vm: JarvisViewModel, topInset: Boolean) {
    val look = LocalLook.current
    val settings = vm.jarvis.memory.settings.live()
    val current = settings.webEmail()
    val emails = settings.googleEmails()
    var open by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<String?>(null) }
    fun use(email: String) { settings.addGoogleEmail(email, makeDefault = true) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val picked = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.trim().orEmpty()
        if (GeminiLinks.isEmail(picked.lowercase())) use(picked) else typing = true
    }
    val topMod = if (topInset) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)) else Modifier

    Column(Modifier.fillMaxWidth().then(topMod)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (current == null) "Hand-over account: not set" else "Hand-over:\n$current",
                color = if (current == null) look.red else look.muted,
                fontSize = 13.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            PersonaPick(vm)
            Box {
                AppButton(if (current == null) "Set ▾" else "Change ▾", ButtonKind.Open, compact = true) { open = true }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    emails.forEach { email ->
                        DropdownMenuItem(
                            text = { Text(if (email == current) "✓ $email" else email) },
                            trailingIcon = { AppButton("Remove", ButtonKind.Danger, compact = true) { open = false; removing = email } },
                            onClick = { open = false; use(email) },
                        )
                    }
                    DropdownMenuItem(text = { Text("Add a Google account") }, onClick = {
                        open = false
                        try {
                            picker.launch(AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null))
                        } catch (_: Exception) {
                            typing = true
                        }
                    })
                    DropdownMenuItem(text = { Text("Type an email") }, onClick = { open = false; typing = true })
                }
            }
        }
        HorizontalDivider(color = look.line, thickness = 0.7.dp)
    }

    removing?.let { email ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove from Jarvis?") },
            text = { Text("$email is forgotten by Jarvis only; the Google account is untouched. Any saved key stays, without an email.") },
            confirmButton = { AppButton("Remove", ButtonKind.Danger, compact = true) { settings.removeGoogleEmail(email); removing = null } },
            dismissButton = { AppButton("Cancel", ButtonKind.Open, compact = true) { removing = null } },
        )
    }

    if (typing) {
        AlertDialog(
            onDismissRequest = { typing = false },
            title = { Text("Google account for hand-over") },
            text = { OutlinedTextField(value = typed, onValueChange = { typed = it }, singleLine = true, label = { Text("Email") }) },
            confirmButton = {
                AppButton("Use it", ButtonKind.Primary, enabled = GeminiLinks.isEmail(typed.trim().lowercase()), compact = true) {
                    use(typed)
                    typed = ""
                    typing = false
                }
            },
            dismissButton = { AppButton("Cancel", ButtonKind.Open, compact = true) { typing = false } },
        )
    }
}

/** The persona on stage, changed in one tap from the same row (owner, 2026-12-27). */
@Composable
private fun PersonaPick(vm: JarvisViewModel) {
    val choices = vm.jarvis.app.choices
    choices.live()
    var open by remember { mutableStateOf(false) }
    val active = choices.activePersonaPlugin()
    val context = LocalContext.current
    val scope = rememberCoroutineScope() // outlives the menu, so closing it does not cancel the greeting
    var greeting by remember { mutableStateOf(false) }
    fun play(personaId: String, name: String, style: String) {
        if (greeting || AndroidPlatform.paymentOn(context)) return
        greeting = true
        Toast.makeText(context, "Getting a greeting…", Toast.LENGTH_SHORT).show()
        scope.launch {
            val made = vm.jarvis.memory.greetAs(name, style)
            greeting = false
            made.exceptionOrNull()?.let { Toast.makeText(context, "Plain greeting: ${it.message}", Toast.LENGTH_LONG).show() }
            Speaker.say(context, made.getOrNull() ?: "Hello, this is $name. Ready when you are.", usage = AudioAttributes.USAGE_MEDIA, personaId = personaId)
        }
    }
    Box {
        AppButton("${active.displayName.take(14)} ▾", ButtonKind.Open, compact = true) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            PersonaPluginRegistry.all(choices.personaPluginPacks()).forEach { p ->
                DropdownMenuItem(
                    text = { Text(if (p.id == active.id) "✓ ${p.displayName}" else p.displayName) },
                    trailingIcon = { AppButton("▶ Play", ButtonKind.Open, enabled = !greeting, compact = true) { play(p.id, p.displayName, p.prompt?.styleInstructions ?: p.subtitle) } },
                    onClick = {
                        open = false
                        choices.activePersonaPluginId = p.id
                        ThemeStore.applyPersonaTheme(p.theme?.toThemeSpec())
                    },
                )
            }
        }
    }
}
