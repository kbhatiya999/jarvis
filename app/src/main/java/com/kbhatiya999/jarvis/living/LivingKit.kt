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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
 * a near-opaque work layer, serif headings, quiet cards, pill buttons sized to their words (never full width).
 */

/** Which world and which voice: Default Jarvis (night sky, iris) or a stage persona such as MJ (stadium, curtains). */
data class LivingLook(
    val stage: Boolean,
    val accent: Color,
    val second: Color,
    val sky: Color,
    val work: Color = Color(0xC7060810), // 92/3.25 ~0.78 reading veil over list area
    val text: Color = Color(0xFFF4F2EC),
    val muted: Color = Color(0xFFA8A9B4),
    val card: Color = Color(0xE6121214), // 89/1.1 Monolith: near-black surfaces
    val line: Color = Color(0x29FFFFFF),
    val warn: Color = Color(0xFFFF9B8A),
    val sheet: Color = Color(0xFF111113),
    val go: Color = Color(0xFF2FBF71),
    val onGo: Color = Color(0xFFFFFFFF),
    val move: Color = Color(0xFF8FB8FF),
    val onMove: Color = Color(0xFF081426),
    val onWarn: Color = Color(0xFF280B07),
    val amber: Color = Color(0xFFF5C451),
    val red: Color = Color(0xFFFF6B6B),
) {
    /** The operational coach is always Jarvis; a persona is only the motivational picture and its moments. */
    val name: String get() = "Jarvis"
    val onAccent: Color get() = if (accent == Color(0xFF0B6E99)) Color.White else Color(0xFF12100A)
    /** 92/3.25 Reading veil: keeps the persona visible at the top, ~0.78 over the list area, and ~0.88 in the bright bottom third. */
    val workVeil: Brush
        get() = Brush.verticalGradient(
            0.00f to work.copy(alpha = 0.62f),
            0.22f to work.copy(alpha = 0.78f),
            0.66f to work.copy(alpha = 0.78f),
            0.80f to work.copy(alpha = 0.88f),
            1.00f to work.copy(alpha = 0.88f),
        )
    /** 92/3.29 Uniform darker reading veil on Search (~0.88 alpha) so dense results stay legible. */
    val searchVeil: Brush
        get() = SolidColor(work.copy(alpha = 0.88f))

    companion object {
        val Default = LivingLook(stage = false, accent = Color(0xFF5FD4FF), second = Color(0xFF7A5CFF), sky = Color(0xFF050D1C))
        val Stage = LivingLook(stage = true, accent = Color(0xFFF0C24B), second = Color(0xFFD0407F), sky = Color(0xFF0E0610))
        /** T112 The one plain look, light: nothing behind the words. */
        val Light = LivingLook(
            stage = false, accent = Color(0xFF0B6E99), second = Color(0xFF5B3FD6), sky = Color(0xFFF4F4F6), work = Color(0xF2F4F4F6),
            text = Color(0xFF17171A), muted = Color(0xFF55565E), card = Color(0xFFFFFFFF), line = Color(0x29000000), warn = Color(0xFFB3261E),
            sheet = Color(0xFFFFFFFF), go = Color(0xFF147A43), move = Color(0xFF1F5FBF), onMove = Color(0xFFFFFFFF), onWarn = Color(0xFFFFFFFF),
            amber = Color(0xFF8A5A00), red = Color(0xFFB3261E),
        )
        val Dark = LivingLook(stage = false, accent = Color(0xFF5FD4FF), second = Color(0xFF7A5CFF), sky = Color(0xFF0B0B0D))
        fun plain(): LivingLook = if (com.kbhatiya999.jarvis.Ui.palette.dark) Dark else Light
    }
}

val LocalLook = staticCompositionLocalOf { LivingLook.Default }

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
    HARD_LANDSCAPE("HARD LANDSCAPE"), WEEKLY_REVIEW("WEEKLY REVIEW"), IN_TRAY("IN-TRAY"), NEXT_ACTIONS("NEXT ACTIONS"),
    WAITING("WAITING FOR"), SOMEDAY("SOMEDAY"), CHECKLISTS("CHECKLISTS"), PROJECTS("PROJECTS"), AREAS("AREAS"),
    REFERENCE("RESOURCES & ARCHIVE"), PROJECT("PROJECT"), AREA("AREA"), ACTION("NEXT ACTION"),
    HORIZONS("HORIZONS"), AREAS_REVIEW("H2 · AREAS REVIEW")
}

/** 91/1.2 hidden while [BARE] is on. */
@Composable
fun LayerTag(layer: Layer, modifier: Modifier = Modifier) {
    if (!BARE) Text(layer.label, modifier, style = LivingType.small.copy(fontWeight = FontWeight.Medium, letterSpacing = 1.sp), color = LocalLook.current.accent)
}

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
    // 89/1.1 a quiet near-black surface with a hairline border and small corners
    val look = LocalLook.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(look.card)
            .border(1.dp, if (highlight) look.go.copy(alpha = 0.7f) else look.line, shape)
            .let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 12.dp),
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
    icon: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    // 89/1.1 the main action is a filled pill; the rest are outlined, tinted by purpose
    val look = LocalLook.current
    val colour = when (tone) {
        LivingTone.GO -> look.go
        LivingTone.MOVE -> look.move
        LivingTone.DESTRUCTIVE -> look.warn
        LivingTone.NEUTRAL -> if (primary) look.go else look.text
    }
    val shape = RoundedCornerShape(12.dp)
    val bg = when {
        !enabled -> look.muted.copy(alpha = 0.14f)
        primary -> colour
        else -> look.card
    }
    val borderColor = when {
        !enabled -> look.line
        primary -> colour
        tone == LivingTone.NEUTRAL -> look.line
        else -> colour.copy(alpha = 0.55f)
    }
    val fg = when {
        !enabled -> look.muted
        primary -> when (tone) {
            LivingTone.MOVE -> look.onMove
            LivingTone.DESTRUCTIVE -> look.onWarn
            LivingTone.NEUTRAL, LivingTone.GO -> look.onGo
        }
        tone == LivingTone.NEUTRAL -> look.text
        else -> colour
    }
    val iconFg = when {
        !enabled -> look.muted
        primary -> fg
        tone == LivingTone.NEUTRAL -> look.muted
        else -> colour
    }
    Row(
        modifier.heightIn(min = 44.dp).clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .let { if (enabled) it.clickable(role = Role.Button, onClickLabel = label, onClick = onClick) else it }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        icon?.let { Text(it, style = LivingType.body.copy(fontSize = 15.sp), color = iconFg) }
        Text(label, style = LivingType.body.copy(fontSize = 14.sp, fontWeight = if (primary && enabled) FontWeight.Medium else FontWeight.Normal), color = fg, maxLines = 1)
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
    // 89/1.1 small outlined tag; green when it asks for attention
    val look = LocalLook.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.heightIn(min = 44.dp).clip(shape)
            .background(if (highlighted) look.go.copy(alpha = 0.14f) else Color.Transparent)
            .border(1.dp, if (highlighted) look.go.copy(alpha = 0.7f) else look.line, shape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = LivingType.small.copy(fontWeight = FontWeight.Medium), color = if (highlighted) look.go else look.text)
    }
}

/** Compact circular icon control for TopBar (Search, Settings, etc.). */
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
        modifier.size(44.dp).clip(CircleShape)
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
    val shape = RoundedCornerShape(20.dp)
    val bg = when {
        selected -> look.go
        isToday -> look.card
        else -> Color.Transparent
    }
    val borderColor = when {
        selected -> look.go
        isToday -> look.accent.copy(alpha = 0.55f)
        else -> look.line
    }
    val dayFg = if (selected) look.onGo else look.text
    val subFg = if (selected) look.onGo.copy(alpha = 0.85f) else look.muted
    Column(
        Modifier
            .widthIn(min = 44.dp)
            .heightIn(min = 44.dp)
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
            Text(monthShort, style = LivingType.small, color = subFg)
        } else {
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier.size(4.dp).clip(CircleShape)
                    .background(if (hasItems) (if (selected) look.onGo else look.go) else Color.Transparent),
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
            .size(44.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(20.dp)) {
            drawCircle(
                color = look.text.copy(alpha = 0.7f), // 89/1.1 ○ is a quiet outline
                style = Stroke(width = 1.6.dp.toPx()),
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
    // 89/1.1 outlined chip; the picked one glows green
    val look = LocalLook.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.heightIn(min = 44.dp).clip(shape)
            .background(if (selected) look.text.copy(alpha = 0.14f) else Color.Transparent)
            .border(1.dp, if (selected) look.text.copy(alpha = 0.7f) else look.line, shape)
            .clickable(role = Role.Tab, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = LivingType.small.copy(fontSize = 13.5.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal),
            color = if (selected) look.text else look.text.copy(alpha = 0.85f), maxLines = 1)
    }
}

/** 89/1.4 Text tabs inside a screen (Next, Waiting, Checklists): the picked one is white with a green line under it. */
@Composable
fun LivingSubTabs(names: kotlin.collections.List<String>, selected: Int, onPick: (Int) -> Unit) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().drawBehind { drawLine(look.line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }) {
        names.forEachIndexed { i, n ->
            val on = i == selected
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clickable(role = Role.Tab, onClickLabel = n) { onPick(i) }
                    .drawBehind { if (on) drawLine(look.text, Offset(size.width * 0.15f, size.height - 1.dp.toPx()), Offset(size.width * 0.85f, size.height - 1.dp.toPx()), 2.dp.toPx()) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Text(n, style = LivingType.body.copy(fontSize = 14.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal), color = if (on) look.text else look.muted) }
        }
    }
}

/** 89/1.4 A hairline under a list row. */
fun Modifier.hairline(color: Color): Modifier = drawBehind { drawLine(color, Offset(0f, size.height), Offset(size.width, size.height), 0.7.dp.toPx()) }

/** 89/1.6 + 90/1.2 A shape's 1 dp outline in [color], clipped to [shape]: the kit's one way for a screen to outline its own piece. */
fun Modifier.livingOutline(color: Color, shape: androidx.compose.ui.graphics.Shape): Modifier = clip(shape).border(1.dp, color, shape)

/** 90/2.1 Dark text on [LivingLook.amber]. */
val LivingLook.onAmber: Color get() = Color(0xFF412402)

/** 90/2.1 An amber frame around what needs the owner (the Needs you spotlight). */
@Composable
fun LivingFrame(content: @Composable ColumnScope.() -> Unit) {
    val look = LocalLook.current
    Column(Modifier.fillMaxWidth().livingOutline(look.amber, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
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
            .size(44.dp)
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
fun LivingField(value: String, onChange: (String) -> Unit, hint: String, lines: Int = 1) =
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth().padding(top = 8.dp), placeholder = { Text(hint) }, minLines = lines, maxLines = maxOf(lines, 8), singleLine = false, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Default)) // 92/3.19 the key is a new line

/** A scrolling page over a workspace, with Back. */
@Composable
fun LivingPage(title: String, host: LivingHost, modifier: Modifier = Modifier, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LivingHeader(title, subtitle) { LivingButton("Back") { host.back() } }
        content()
    }
}

@Composable
fun LivingRow(title: String, detail: String? = null, trailing: String? = null, onClick: (() -> Unit)? = null) {
    val look = LocalLook.current
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null) it.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick) else it }.padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = LivingType.body, color = look.text)
            if (detail != null) Text(detail, style = LivingType.small, color = look.muted)
        }
        if (trailing != null) Text(trailing, style = LivingType.body, color = look.muted)
    }
}
