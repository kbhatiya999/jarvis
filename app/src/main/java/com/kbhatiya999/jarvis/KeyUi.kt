package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.app.AppChoices
import com.kbhatiya999.jarvis.core.app.ModelsFacade
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import com.kbhatiya999.jarvis.core.memory.KeyHealth
import com.kbhatiya999.jarvis.core.memory.toKeyErrorKind
import com.kbhatiya999.jarvis.core.memory.PageTweak
import com.kbhatiya999.jarvis.core.memory.PingResult
import dev.freellm.Provider
import com.kbhatiya999.jarvis.core.memory.ProviderLinks
import com.kbhatiya999.jarvis.living.LocalLook


/** "3 min ago": how long since a key last worked or failed. */
internal fun ago(at: Long, now: Long = System.currentTimeMillis()): String {
    val s = ((now - at) / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86400 -> "${s / 3600} h ago"
        else -> "${s / 86400} d ago"
    }
}

/** What a key's last request or test found, formatted from its typed [KeyHealth.kind] with [p]'s real name (never classifies display text). */
internal fun healthLine(p: Provider, h: KeyHealth?): String {
    if (h == null) return "Not used or tested yet"
    val kind = h.kind
    val body = when {
        h.partial -> com.kbhatiya999.jarvis.domain.KeyError.stripTech(h.note)
        !h.ok && kind != null -> com.kbhatiya999.jarvis.domain.KeyError.format(
            kind.toKeyErrorKind(),
            provider = p.label,
            detail = h.note,
        )
        else -> com.kbhatiya999.jarvis.domain.KeyError.stripTech(h.note)
    }
    return (if (!h.ok) "✗ " else if (h.partial) "◐ " else "✓ ") + body + " · " + ago(h.at)
}

@Composable
internal fun KeyStatusChip(h: KeyHealth?) {
    when {
        h == null -> Chip("Not tested", ChipKind.Neutral)
        !h.ok -> Chip("Failing", ChipKind.Bad)
        h.partial -> Chip("Some models fail", ChipKind.Warn)
        else -> Chip("Works", ChipKind.Ok)
    }
}

/**
 * The page where a key for [p] is made, as a link row with the site's name (the key's own address if it has one, else the provider's page, opened as the Google account whose
 * email was given for Gemini). The address is built when the row is drawn from the current settings, so it cannot be a stale one. Every place that asks for a key has this next to it.
 */
@Composable
internal fun KeyPageButton(p: Provider, models: ModelsFacade, keyId: String? = null, label: String? = null) {
    val look = LocalLook.current
    models.live()
    WebButton(keySite(p), label ?: "Create an API key", models.keyPage(p, keyId))
}

/** AI Studio's projects page (a key's billing tier), as a link row. */
@Composable
internal fun StudioProjectsButton(models: ModelsFacade) {
    val look = LocalLook.current
    models.live()
    WebButton(WebSite.AI_STUDIO, "Billing tier of your project", com.kbhatiya999.jarvis.core.memory.GeminiLinks.studioProjects(models.studioEmail()))
}


/**
 * The Google user a Gemini key opens Google's website as, chosen on the key's own card from a dropdown of the emails given (see Google users). It is used for one thing: the website
 * button on the card (AI Studio) opens as that user by default, so nobody switches accounts on the page. It is not part of the key, and nothing but the address of that page uses it.
 */
@Composable
internal fun GoogleUserPicker(vm: JarvisViewModel, choices: AppChoices, models: ModelsFacade, keyId: String) {
    val look = LocalLook.current
    choices.live()
    models.live()
    var open by remember { mutableStateOf(false) }
    val emails = choices.googleEmails()
    val page = models.keyEntries(Provider.GEMINI).firstOrNull { it.id == keyId }?.page ?: PageTweak()
    val shown = page.email ?: choices.webEmail()
    fun choose(email: String?) { models.setPageTweak(Provider.GEMINI, keyId, PageTweak(email, page.url)); open = false }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Opens Google as", color = look.muted, fontSize = 13.sp)
            Text(shown ?: "the browser's own account", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = look.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            AppButton("Change ▾", ButtonKind.Secondary) { open = true }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                emails.forEach { e -> DropdownMenuItem(text = { Text(e + if (e == page.email) "  ✓" else "") }, onClick = { choose(e) }) }
                if (page.email != null) DropdownMenuItem(text = { Text("Use the default" + (choices.webEmail()?.let { " ($it)" } ?: "")) }, onClick = { choose(null) })
                DropdownMenuItem(text = { Text("Add an email…", color = look.go) }, onClick = { open = false; vm.open("google-account") })
            }
        }
    }
}


/**
 * 41/5.1 One-screen key entry: shows the provider link and paste field up front so a key takes one screen, with the step-by-step [Playbook] collapsible behind "How to get a key".
 */
@Composable
internal fun KeyPlaybook(
    p: Provider, key: Any, saveLabel: String, canSave: Boolean, onSave: () -> Unit,
    first: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit, paste: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
    title: String? = null, onCancel: (() -> Unit)? = null, note: String? = null,
) {
    val texts = com.kbhatiya999.jarvis.core.memory.ProviderLinks.keySteps(p)
    var guide by remember(key) { mutableStateOf(false) }
    Block(title) {
        note?.let { Hint(it) }
        paste()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onCancel != null) AppButton("Cancel", ButtonKind.Text, compact = true) { onCancel() }
            AppButton(if (guide) "Hide steps ▴" else "How to get a key ▾", ButtonKind.Text, compact = true) { guide = !guide }
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            AppButton(saveLabel, ButtonKind.Done, canSave, compact = true) { onSave() }
        }
        if (guide) {
            BlockDivider()
            first()
            Playbook(
                texts.mapIndexed { i, t ->
                    val (line, more) = sentenceSplit(t)
                    when (i) {
                        0 -> PlaybookStep("Open ${keySite(p).displayName}", line, more)
                        texts.lastIndex -> PlaybookStep("Paste and save", line, more, ready = canSave)
                        else -> PlaybookStep("Create the key", line, more)
                    }
                },
                key = "$key-guide", finishLabel = "",
            )
        }
    }
}
