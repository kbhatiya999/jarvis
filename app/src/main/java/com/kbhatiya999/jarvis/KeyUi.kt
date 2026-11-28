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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import com.kbhatiya999.jarvis.core.memory.KeyHealth
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.PageTweak
import com.kbhatiya999.jarvis.core.memory.PingResult
import com.kbhatiya999.jarvis.core.memory.Provider
import com.kbhatiya999.jarvis.core.memory.ProviderLinks

private val Good = Color(0xFF7FE0A8)
private val Bad = Color(0xFFE57373)
private val Warn = Color(0xFFFFC107)
private val Inset = Color(0xFF0F1626)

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

/** What a key's last request or test found, as one line under its name: "✗ the key was rejected (HTTP 401) · 3 min ago". */
internal fun healthLine(h: KeyHealth?) = h?.let { (if (!it.ok) "✗ " else if (it.partial) "◐ " else "✓ ") + it.note + " · " + ago(it.at) } ?: "Not used or tested yet"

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
 * Opens the page where a key for [p] is made, as that key's own page tweak says (or, with no [keyId], as the key in use does). The address is built when the button is
 * pressed, so it can never be a stale one. Every place that asks for a key has this next to it.
 */
@Composable
internal fun KeyPageButton(p: Provider, settings: MemorySettings, keyId: String? = null, label: String? = null) {
    val context = LocalContext.current
    settings.live()
    OutlinedButton(onClick = { GeminiHandOff.openInBrowser(context, settings.keyPage(p, keyId)) }) {
        Text(label ?: if (p == Provider.GEMINI) "Open Google AI Studio to create a key" else "Open ${p.label} to create a key")
    }
}

/** AI Studio's projects page (a key's billing tier), opened as the Gemini key in use: its own account if it has one, else the one chosen for Gemini links. */
@Composable
internal fun StudioProjectsButton(settings: MemorySettings) {
    val context = LocalContext.current
    settings.live()
    OutlinedButton(onClick = { GeminiHandOff.openInBrowser(context, GeminiLinks.studioProjects(settings.studioAccount())) }) { Text("Open AI Studio projects") }
}

/**
 * A small collapsed card, "Page that opens", for tweaking which page a key's button opens. Closed it shows only the address; open it offers, for every provider, an address
 * to use instead, and for Gemini the Google account the page opens as (the number after /u/). Empty means the default, so most keys never need it.
 */
@Composable
internal fun PageTweakCard(p: Provider, tweak: PageTweak, defaultAccount: Int, onChange: (PageTweak) -> Unit) {
    val context = LocalContext.current
    var open by remember(p) { mutableStateOf(false) }
    var menu by remember(p) { mutableStateOf(false) }
    var text by remember(p, tweak.url) { mutableStateOf(tweak.url.orEmpty()) }
    val address = ProviderLinks.keysPage(p, tweak, defaultAccount)
    Column(Modifier.fillMaxWidth().background(Inset, RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Page that opens" + if (tweak.isDefault) "" else "  ·  changed", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(address.removePrefix("https://"), fontSize = 11.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(if (open) "▴" else "▾", color = Color.Gray)
        }
        if (open) {
            if (p == Provider.GEMINI) {
                Text("Open as", fontSize = 12.sp, color = Color.LightGray)
                Box {
                    OutlinedButton(onClick = { menu = true }) { Text(tweak.account?.let { "Google account u/$it" } ?: "Same as Gemini links (u/$defaultAccount)") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Same as Gemini links (u/$defaultAccount)") }, onClick = { onChange(tweak.copy(account = null)); menu = false })
                        (0..GeminiLinks.MAX_ACCOUNT).forEach { n -> DropdownMenuItem(text = { Text("Google account u/$n") }, onClick = { onChange(tweak.copy(account = n)); menu = false }) }
                    }
                }
            }
            OutlinedTextField(
                text,
                { v ->
                    text = v
                    // Kept only once it is a whole http(s) address (or empty), so a half-typed one is not saved and does not wipe the field.
                    if (v.isBlank() || ProviderLinks.isAddress(v.trim())) onChange(tweak.copy(url = v.trim().ifBlank { null }))
                },
                label = { Text("Address to open instead (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(ProviderLinks.keysPage(p, PageTweak(account = tweak.account), defaultAccount).removePrefix("https://")) },
            )
            if (text.isNotBlank() && !ProviderLinks.isAddress(text.trim())) Note("Only addresses starting with https:// or http:// are opened; this one is ignored.", Warn)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { GeminiHandOff.openInBrowser(context, address) }) { Text("Open it") }
                TextButton(enabled = !tweak.isDefault, onClick = { text = ""; onChange(PageTweak()) }) { Text("Back to default") }
            }
        }
    }
}

/**
 * The per-model test of one key: a button, the model being asked, and the last result for each model. A key problem and a model problem look different: a key that is
 * refused fails every row the same way, a retired model fails one.
 */
@Composable
internal fun TestKeyRow(p: Provider, keyId: String, memory: Memory) {
    val settings = memory.settings.live()
    var progress by remember(keyId) { mutableStateOf<String?>(null) }
    val results = settings.pingResults(p, keyId)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(enabled = progress == null, onClick = {
                progress = "Starting…"
                memory.testKeyAsync(p, keyId, false, { if (it.isNotEmpty()) progress = it }) { progress = null }
            }) { Text(if (progress == null) "Test the ticked models" else "Testing…") }
            TextButton(enabled = progress == null, onClick = {
                progress = "Starting…"
                memory.testKeyAsync(p, keyId, true, { if (it.isNotEmpty()) progress = it }) { progress = null }
            }) { Text("Every free model") }
        }
        progress?.let { Note(it) }
        if (progress == null && results.isEmpty()) Note("Asks each model a tiny question with a tool call, the way a request does, and shows which answer. The ticked models and your own model names are tested; \"Every free model\" tests the whole free list (more requests, and OpenRouter's free models have a daily limit).")
        results.forEach { PingLine(it) }
    }
}

@Composable
private fun PingLine(r: PingResult) {
    val took = if (r.ms > 0) "  ·  ${"%.1f".format(r.ms / 1000.0)} s" else ""
    Text(
        (if (r.ok) "✓ " else "✗ ") + r.model + took + "  ·  " + r.note,
        fontSize = 12.sp, color = if (r.ok) Good else Bad,
    )
}
