package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry

/*
 * 84/1.2 The shared look of the living UI. Every lane draws with these so the screens read as one system:
 * a near-opaque work layer, serif headings, quiet cards, pill buttons sized to their words (never full width).
 */

/** Which world and which voice: Default Jarvis (night sky, iris) or a stage persona such as MJ (stadium, curtains). */
data class LivingLook(
    val stage: Boolean,
    val accent: Color,
    val second: Color,
    val sky: Color,
    val work: Color = Color(0xE6060810),
    val text: Color = Color(0xFFF4F2EC),
    val muted: Color = Color(0xFFA8A9B4),
    val card: Color = Color(0x10FFFFFF),
    val line: Color = Color(0x22FFFFFF),
    val warn: Color = Color(0xFFFF9B8A),
    val sheet: Color = Color(0xFF12151F),
) {
    /** The operational coach is always Jarvis; a persona is only the motivational picture and its moments. */
    val name: String get() = "Jarvis"
    val onAccent: Color get() = Color(0xFF12100A)

    companion object {
        val Default = LivingLook(stage = false, accent = Color(0xFF5FD4FF), second = Color(0xFF7A5CFF), sky = Color(0xFF050D1C))
        val Stage = LivingLook(stage = true, accent = Color(0xFFF0C24B), second = Color(0xFFD0407F), sky = Color(0xFF0E0610))
        fun of(personaId: String) = if (personaId == PersonaPluginRegistry.DEFAULT_ID) Default else Stage
    }
}

val LocalLook = staticCompositionLocalOf { LivingLook.Default }
/** 76/8.1 carried into every living screen: titles masked, no persona, no sound. */
val LocalStealth = staticCompositionLocalOf { false }

object LivingType {
    val Serif = FontFamily.Serif
    val greeting = TextStyle(fontFamily = Serif, fontSize = 32.sp, lineHeight = 36.sp)
    val heading = TextStyle(fontFamily = Serif, fontSize = 34.sp, lineHeight = 36.sp)
    val title = TextStyle(fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Medium)
    val body = TextStyle(fontSize = 15.sp, lineHeight = 21.sp)
    val small = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
}

/** A title as Stealth allows it. */
@Composable
fun safe(title: String): String = if (LocalStealth.current) "Task" else title

@Composable
fun LivingHeader(title: String, subtitle: String? = null, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    val look = LocalLook.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(title, style = LivingType.heading, color = look.text)
            if (subtitle != null) Text(subtitle, style = LivingType.small, color = look.muted, modifier = Modifier.padding(top = 6.dp))
        }
        trailing()
    }
}

@Composable
fun LivingCard(modifier: Modifier = Modifier, highlight: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(look.card)
            .border(if (highlight) 1.dp else 0.5.dp, if (highlight) look.accent else look.line, shape)
            .let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        content = content,
    )
}

/** A pill button sized to its words. [primary] fills with the persona's accent; use one per card. */
@Composable
fun LivingButton(label: String, primary: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    Box(
        modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(99.dp))
            .background(if (primary) look.accent else Color(0x1FFFFFFF))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = LivingType.body.copy(fontSize = 14.sp, fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal), color = if (primary) look.onAccent else look.text) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LivingButtons(content: @Composable RowScope.() -> Unit) =
    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** One pick among a few: the picked one is filled. */
@Composable
fun <T> LivingChips(options: kotlin.collections.List<Pair<T, String>>, selected: (T) -> Boolean, onPick: (T) -> Unit) =
    LivingButtons { options.forEach { (value, label) -> LivingButton(label, primary = selected(value)) { onPick(value) } } }

/** A text field in the living look. */
@Composable
fun LivingField(value: String, onChange: (String) -> Unit, hint: String, lines: Int = 1) =
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth().padding(top = 8.dp), placeholder = { Text(hint) }, minLines = lines, maxLines = maxOf(lines, 8), singleLine = lines == 1)

/** A scrolling page over a workspace, with Back. */
@Composable
fun LivingPage(title: String, host: LivingHost, modifier: Modifier = Modifier, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LivingHeader(title, subtitle) { LivingButton("Back") { host.back() } }
        content()
    }
}

@Composable
fun LivingRow(title: String, detail: String? = null, trailing: String? = null, onClick: (() -> Unit)? = null) {
    val look = LocalLook.current
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }.padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(safe(title), style = LivingType.body, color = look.text)
            if (detail != null) Text(detail, style = LivingType.small, color = look.muted)
        }
        if (trailing != null) Text(trailing, style = LivingType.body, color = look.muted)
    }
}
