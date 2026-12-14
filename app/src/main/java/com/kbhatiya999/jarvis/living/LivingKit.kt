package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry

/*
 * 84/1.2 The shared look of the living UI. Every lane draws with these so the screens read as one system:
 * 88/2.1 zero widgets: no cards, borders, chips or boxed buttons. Words float on the dimmed stage; only the go action is a pill.
 */

/** Which world and which voice: Default Jarvis (night sky, iris) or a stage persona such as MJ (stadium, curtains). */
data class LivingLook(
    val stage: Boolean,
    val accent: Color,
    val second: Color,
    val sky: Color,
    val work: Color = Color(0x80060810),
    val text: Color = Color(0xFFF4F2EC),
    val muted: Color = Color(0xFFA8A9B4),
    val card: Color = Color(0x00000000), // 88/2.1 no boxes
    val line: Color = Color(0x22FFFFFF),
    val warn: Color = Color(0xFFFF9B8A),
    val sheet: Color = Color(0xEB0B0B0F), // 88/2.1 a smoked veil, not a grey sheet
    val go: Color = Color(0xFF66E3A4),
    val onGo: Color = Color(0xFF071F14),
    val move: Color = Color(0xFF8FB8FF),
    val onMove: Color = Color(0xFF081426),
    val onWarn: Color = Color(0xFF280B07),
    val amber: Color = Color(0xFFF5C451),
    val red: Color = Color(0xFFFF6B6B),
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
    val hero = TextStyle(fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.Light)
    val title = TextStyle(fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Medium)
    val body = TextStyle(fontSize = 15.sp, lineHeight = 21.sp)
    val small = TextStyle(fontSize = 13.sp, lineHeight = 17.sp)
}

/** 86/1.1 A new value whenever the phone copy changes, so an open pane (and both panes when unfolded) reads again. */
val LocalDataStamp = compositionLocalOf<Any> { Unit }

/** 86 Which system a block belongs to (docs/ui-design/requirements.md section 1a). The words live only here. */
enum class Layer(val label: String) {
    HARD_LANDSCAPE("GTD · HARD LANDSCAPE"), WEEKLY_REVIEW("GTD · WEEKLY REVIEW"), IN_TRAY("GTD · IN-TRAY"), NEXT_ACTIONS("GTD · NEXT ACTIONS"),
    WAITING("GTD · WAITING FOR"), SOMEDAY("GTD · SOMEDAY"), CHECKLISTS("GTD · CHECKLISTS"), PROJECTS("PARA · PROJECTS"), AREAS("PARA · AREAS"),
    REFERENCE("PARA · RESOURCES & ARCHIVE"), PROJECT("PARA · PROJECT"), AREA("PARA · AREA"), ACTION("GTD · NEXT ACTION"),
    HORIZONS("GTD · HORIZONS"), AREAS_REVIEW("H2 · AREAS REVIEW")
}

@Composable
fun LayerTag(layer: Layer, modifier: Modifier = Modifier) =
    Text(layer.label, modifier, style = LivingType.small.copy(fontWeight = FontWeight.Medium, letterSpacing = 1.sp), color = LocalLook.current.accent)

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
    // 88/2.1 a group of words in open space: breathing room instead of a box; a highlight is a thin gold thread on the left
    val look = LocalLook.current
    Column(
        modifier.fillMaxWidth()
            .let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }
            .let { if (highlight) it.drawBehind { drawLine(look.accent, Offset(0f, 4.dp.toPx()), Offset(0f, size.height - 4.dp.toPx()), 2.dp.toPx()) }.padding(start = 12.dp) else it }
            .padding(vertical = 10.dp),
        content = content,
    )
}

/** Purpose colours for small buttons: neutral, go, move, destructive. */
enum class LivingTone { NEUTRAL, GO, MOVE, DESTRUCTIVE }

/** A pill button sized to its words. [primary] or [tone] tints the pill by purpose. */
@Composable
fun LivingButton(
    label: String,
    primary: Boolean = false,
    tone: LivingTone = LivingTone.NEUTRAL,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // 88/2.1 only the primary action is a pill; everything else is a word in its purpose colour
    val look = LocalLook.current
    val colour = when (tone) {
        LivingTone.GO -> look.go
        LivingTone.MOVE -> look.move
        LivingTone.DESTRUCTIVE -> look.warn
        LivingTone.NEUTRAL -> look.accent
    }
    val onColour = when (tone) {
        LivingTone.GO -> look.onGo
        LivingTone.MOVE -> look.onMove
        LivingTone.DESTRUCTIVE -> look.onWarn
        LivingTone.NEUTRAL -> look.onAccent
    }
    Box(
        modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(99.dp))
            .let { if (primary) it.background(colour) else it }
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = if (primary) 14.dp else 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = LivingType.body.copy(fontSize = 15.sp, fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal),
            color = if (primary) onColour else if (tone == LivingTone.NEUTRAL) look.text else colour,
        )
    }
}

/** Compact pill for top-bar actions (Chat, queue, Sources, Peek). */
@Composable
fun LivingCompactButton(
    label: String,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // 88/2.1 a small word, gold when it asks for attention
    val look = LocalLook.current
    Box(
        modifier.heightIn(min = 36.dp).clickable(role = Role.Button, onClickLabel = label, onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = LivingType.small.copy(fontWeight = FontWeight.Medium), color = if (highlighted) look.accent else look.muted)
    }
}

/** Compact circular icon control for TopBar (Search, Stealth eye, Settings). */
@Composable
fun LivingIconPill(
    onClickLabel: String,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    drawIcon: DrawScope.(Color) -> Unit,
) {
    val look = LocalLook.current
    val fg = if (highlighted) look.accent else look.text
    Box(
        modifier.size(36.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) { drawIcon(fg) }
    }
}

/** Calm date chip for the Calendar date strip. */
@Composable
fun LivingDatePill(
    dayNumber: String,
    weekdayShort: String,
    monthShort: String?,
    selected: Boolean,
    isToday: Boolean,
    hasItems: Boolean,
    onClick: () -> Unit,
) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(16.dp)
    val bg = Color.Transparent // 88/2.1 no boxes
    val borderColor = Color.Transparent
    val dayFg = if (selected) look.accent else if (isToday) look.text else look.text.copy(alpha = 0.6f)
    val subFg = if (selected) look.accent else look.muted
    Column(
        Modifier
            .clip(shape)
            .background(bg)
            .border(if (selected || isToday) 1.dp else 0.5.dp, borderColor, shape)
            .clickable(role = Role.Button, onClickLabel = "$weekdayShort $dayNumber", onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(weekdayShort, style = LivingType.small, color = subFg)
        Spacer(Modifier.height(2.dp))
        Text(dayNumber, style = LivingType.body.copy(fontWeight = FontWeight.Medium), color = dayFg)
        if (monthShort != null) {
            Text(monthShort, style = LivingType.small.copy(fontSize = 10.sp), color = subFg)
        } else {
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier.size(4.dp).clip(CircleShape)
                    .background(if (hasItems) look.accent else Color.Transparent),
            )
        }
    }
}

/** Tick circle for due tasks on Calendar. */
@Composable
fun LivingTickCircle(
    onClickLabel: String,
    onClick: () -> Unit,
) {
    val look = LocalLook.current
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(20.dp)) {
            drawCircle(
                color = look.go.copy(alpha = 0.85f),
                style = Stroke(width = 2.dp.toPx()),
            )
        }
    }
}

/** 86/1.5 Health dot for an Area (red, amber, green). */
@Composable
fun LivingStatusDot(
    tone: com.kbhatiya999.jarvis.core.memory.AreaHealth.AreaTone,
    modifier: Modifier = Modifier,
) {
    val look = LocalLook.current
    val color = when (tone) {
        com.kbhatiya999.jarvis.core.memory.AreaHealth.AreaTone.RED -> look.red
        com.kbhatiya999.jarvis.core.memory.AreaHealth.AreaTone.AMBER -> look.amber
        com.kbhatiya999.jarvis.core.memory.AreaHealth.AreaTone.GREEN -> look.go
    }
    Box(
        modifier
            .size(11.dp)
            .clip(CircleShape)
            .background(color),
    )
}

/** 86/1.4 Pill chip for horizontal scrollable filter rows (sized to content). */
@Composable
fun LivingFilterChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // 88/2.1 a word that glows when picked and sits in mist when not; the picked one gets a light-filament underline
    val look = LocalLook.current
    Box(
        modifier.heightIn(min = 36.dp).clickable(role = Role.Tab, onClickLabel = label, onClick = onClick)
            .drawBehind { if (selected) drawLine(look.accent, Offset(4.dp.toPx(), size.height - 6.dp.toPx()), Offset(size.width - 4.dp.toPx(), size.height - 6.dp.toPx()), 2.dp.toPx()) }
            .padding(horizontal = 4.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = LivingType.body.copy(fontSize = 14.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal),
            color = if (selected) look.text else look.text.copy(alpha = 0.55f),
            maxLines = 1,
        )
    }
}

/** 86/1.4 Tick box for Checklist lines. */
@Composable
fun LivingCheckbox(
    checked: Boolean,
    onClickLabel: String,
    onClick: () -> Unit,
) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(7.dp)
    Box(
        Modifier
            .size(30.dp)
            .clip(shape)
            .clickable(role = Role.Checkbox, onClickLabel = onClickLabel, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(20.dp)
                .clip(shape)
                .background(if (checked) look.go else Color.Transparent)
                .border(1.6.dp, if (checked) look.go else look.line, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Canvas(Modifier.size(12.dp)) {
                    drawLine(
                        color = look.onGo,
                        start = androidx.compose.ui.geometry.Offset(size.width * 0.16f, size.height * 0.52f),
                        end = androidx.compose.ui.geometry.Offset(size.width * 0.42f, size.height * 0.78f),
                        strokeWidth = 2.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                    drawLine(
                        color = look.onGo,
                        start = androidx.compose.ui.geometry.Offset(size.width * 0.42f, size.height * 0.78f),
                        end = androidx.compose.ui.geometry.Offset(size.width * 0.86f, size.height * 0.24f),
                        strokeWidth = 2.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                }
            }
        }
    }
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
fun LivingField(value: String, onChange: (String) -> Unit, hint: String, lines: Int = 1) {
    // 88/2.1 a glowing underline, not a box
    val look = LocalLook.current
    BasicTextField(
        value, onChange,
        Modifier.fillMaxWidth().padding(top = 10.dp)
            .drawBehind { drawLine(look.accent.copy(alpha = 0.7f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
            .padding(vertical = 8.dp),
        textStyle = LivingType.body.copy(color = look.text),
        cursorBrush = SolidColor(look.accent),
        minLines = lines, maxLines = maxOf(lines, 8), singleLine = lines == 1,
        decorationBox = { inner -> Box { if (value.isEmpty()) Text(hint, style = LivingType.body, color = look.muted); inner() } },
    )
}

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
