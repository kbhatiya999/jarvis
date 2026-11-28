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
 * The page where a key for [p] is made, as a link row with the site's name (the key's own address if it has one, else the provider's page, opened as the Google account whose
 * email was given for Gemini). The address is built when the row is drawn from the current settings, so it cannot be a stale one. Every place that asks for a key has this next to it.
 */
@Composable
internal fun KeyPageButton(p: Provider, settings: MemorySettings, keyId: String? = null, label: String? = null) {
    settings.live()
    WebButton(keySite(p), label ?: "Create an API key", settings.keyPage(p, keyId))
}

/** AI Studio's projects page (a key's billing tier), as a link row. */
@Composable
internal fun StudioProjectsButton(settings: MemorySettings) {
    settings.live()
    WebButton(WebSite.AI_STUDIO, "Billing tier of your project", com.kbhatiya999.jarvis.core.memory.GeminiLinks.studioProjects(settings.who()))
}

