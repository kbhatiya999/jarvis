package com.kbhatiya999.jarvis

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

/**
 * The pieces every screen is made of, so a button, a link, a switch and a copy field look and behave the same everywhere (the rules are on the design canvas):
 * one button (`AppButton`) in a few weights with one primary per screen, a pill to pick with (`ChoiceChip`), a website link that is never a button, a switch row that says what its state means, a copy block tied to
 * the field it fills, and a page with a back arrow and a title.
 */
object Ui {
    private val current = androidx.compose.runtime.mutableStateOf(Palette(com.kbhatiya999.jarvis.core.theme.Themes.DEFAULT))

    /** The colours of the theme in use. Reading it in a composable makes that composable redraw when the theme changes. */
    var palette: Palette
        get() = current.value
        set(v) { current.value = v }

    // Every colour a screen uses is one of these roles. A screen never writes a colour of its own (ThemeGuardTest): the theme decides (see Theme.kt).
    val Background get() = palette.background
    val Surface get() = palette.surface
    val Surface2 get() = palette.surface2
    val Line get() = palette.line
    val Text get() = palette.text
    val Muted get() = palette.muted
    val Accent get() = palette.accent
    val OnAccent get() = palette.onAccent
    val Ok get() = palette.ok
    val OkBg get() = palette.okBg
    val Warn get() = palette.warn
    val WarnBg get() = palette.warnBg
    val Bad get() = palette.bad
    val BadBg get() = palette.badBg

    /** A solid tint of the accent: the fill of the one card on a page that asks you to do something. */
    val Highlight get() = palette.highlight

    /** Button fills, all solid and strong against the page and the cards (a button is never an outline, and never a dim tint that reads as a card): [Secondary] for another real action, [Quiet] for cancel and skip. */
    val Secondary get() = palette.secondary
    val OnSecondary get() = palette.onSecondary
    val Quiet get() = palette.quiet
    val OnQuiet get() = palette.onQuiet
    val OnOk get() = palette.onOk
    val OnBad get() = palette.onBad

    /** One of six colours that tell apart the parts of a chart. */
    fun Chart(i: Int) = palette.chart[i % palette.chart.size]
}

/** How heavy a button is. [Done] is green and says a step is finished ("Copied ✓ Now paste it"). */
enum class ButtonKind { Primary, Secondary, Text, Danger, Done }

/**
 * The one button. Every button in the app is this, so none is drawn on its own: a screen picks a [kind] and nothing else about how it looks. One loud button per screen, the rest quiet but plainly
 * tappable (11/5): [Primary] (solid accent) is what you came to do; [Secondary] another real action: a light-blue block with bold blue text; [Text] a small action (back, drop, hide, add another):
 * bold blue text, no block; [Danger] red bold text on a light red block, always confirmed; [Done] (solid green) a finished step. A button that cannot be pressed has faded text and no fill (a Primary
 * or Done one keeps a dull block, so the main button is still seen). No outlines. The colours are the theme's (Theme.kt). `AppButtonGuardTest` fails for a screen that uses a Material button or chip directly.
 */
@Composable
fun AppButton(text: String, kind: ButtonKind = ButtonKind.Primary, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val m = modifier.heightIn(min = 48.dp)
    val (container, content) = when (kind) {
        ButtonKind.Primary -> Ui.Accent to Ui.OnAccent
        ButtonKind.Secondary -> Ui.Highlight to Ui.Accent
        ButtonKind.Danger -> Ui.BadBg to Ui.Bad
        ButtonKind.Done -> Ui.Ok to Ui.OnOk
        ButtonKind.Text -> Color.Transparent to Ui.Accent
    }
    val dullBlock = kind == ButtonKind.Primary || kind == ButtonKind.Done
    Button(
        onClick, m, enabled, shape = shape,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content, disabledContainerColor = if (dullBlock) Ui.Surface2 else Color.Transparent, disabledContentColor = Ui.Muted),
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
    ) { Text(text, color = if (enabled) content else Ui.Muted.copy(alpha = 0.7f), fontWeight = FontWeight.Bold) }
}

/**
 * One choice among a few that are not a segmented row ([PrefChoice]): a pill, filled with the accent when it is the chosen one and a solid quiet block when it is not. A list of these
 * wraps. It is for picking or for a quick "add this" suggestion, never for an action ([AppButton]).
 */
@Composable
fun ChoiceChip(label: String, selected: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.heightIn(min = 40.dp).clip(shape).background(if (selected) Ui.Accent else Ui.Quiet, shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) Ui.OnAccent else Ui.OnQuiet, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

/**
 * The websites the app links to, by name. The icon is the site's own favicon when it is in the app (`icon` in `res/drawable`, none shipped yet), else the first letter on a
 * tile. Addresses are never written here: they come from the link objects in the shared module.
 */
enum class WebSite(val displayName: String, val host: String, val initial: String) {
    AI_STUDIO("Google AI Studio", "aistudio.google.com", "G"),
    GROQ("Groq Console", "console.groq.com", "G"),
    OPENROUTER("OpenRouter", "openrouter.ai", "O"),
    NEO4J_AURA("Neo4j Aura", "console.neo4j.io", "N"),
    GEMINI("Gemini", "gemini.google.com", "G"),
    NVIDIA_BUILD("NVIDIA Build", "build.nvidia.com", "N"),
}

/** The site a provider's key page is on. */
fun keySite(p: com.kbhatiya999.jarvis.core.memory.Provider) = when (p) {
    com.kbhatiya999.jarvis.core.memory.Provider.GEMINI -> WebSite.AI_STUDIO
    com.kbhatiya999.jarvis.core.memory.Provider.GROQ -> WebSite.GROQ
    com.kbhatiya999.jarvis.core.memory.Provider.OPENROUTER -> WebSite.OPENROUTER
    com.kbhatiya999.jarvis.core.memory.Provider.NVIDIA -> WebSite.NVIDIA_BUILD
}

/**
 * A button that opens a website in the browser. It is a solid block (the same fill as a Secondary [AppButton], strong against the page, never an outline or a dim tint), so it reads as a button and not as a row of text or a read-only card: the site's tile
 * at the left, what you do there as the label, "Opens <site> · <host>" under it, and an arrow button at the right. Never the primary action (that is the filled accent
 * [AppButton]); one per place that sends you to a site.
 */
@Composable
fun WebButton(site: WebSite, label: String, url: String, modifier: Modifier = Modifier, primary: Boolean = false, note: String? = null) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    // [primary]: the link IS the next thing to do (a setup step that starts on a website): the accent fill of the page's one main button, a verb for a label, nothing else competing.
    val fill = if (primary) Ui.Accent else Ui.Highlight
    val on = if (primary) Ui.OnAccent else Ui.Accent
    Row(
        modifier.fillMaxWidth().heightIn(min = if (primary) 72.dp else 64.dp).clip(shape).background(fill, shape)
            .clickable(role = Role.Button) { GeminiHandOff.openInBrowser(context, url) }.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = on, fontWeight = FontWeight.Bold, fontSize = if (primary) 18.sp else 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(note ?: "Opens ${site.displayName} in your browser (${site.host})", color = on.copy(alpha = 0.8f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(36.dp).background(on, CircleShape), contentAlignment = Alignment.Center) { Text("↗", color = if (primary) fill else Ui.Background, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
    }
}

/** How a card is filled: [Plain] for most, [Highlight] (a solid tint of the accent) for the one card on a page that asks you to do something. */
enum class CardTone { Plain, Highlight }

/**
 * The one card: a solid fill with rounded corners and room inside, and nothing else. Never an outline, so there is no frame with the page showing through and things floating in it:
 * the fill is the card. Every panel in the app is this ([onClick] makes the whole card tappable). `AppButtonGuardTest` fails for a border or a hand-made card in a screen.
 */
@Composable
fun AppCard(modifier: Modifier = Modifier, tone: CardTone = CardTone.Plain, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(if (tone == CardTone.Highlight) Ui.Highlight else Ui.Surface, shape)
            .let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = content,
    )
}

/** The fill behind a chat bubble or a block of text: a solid second surface with rounded corners. It is not a card (a card is [AppCard]); the theme's colours, never one of its own. */
fun Modifier.well(radius: androidx.compose.ui.unit.Dp = 8.dp, strong: Boolean = true): Modifier = this.background(if (strong) Ui.Surface2 else Ui.Surface, RoundedCornerShape(radius))

/** A card that explains something: a bold title over a muted paragraph. */
@Composable
fun InfoCard(title: String, text: String, modifier: Modifier = Modifier) = AppCard(modifier) {
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    Text(text, color = Ui.Muted, fontSize = 14.sp)
}

/**
 * One value to copy and paste somewhere else, tied to the field it fills: the number is the field's place in the form, a short preview shows what it is (and its size when it is
 * long), one wide button copies all of it and turns green saying what to do next, and stays so for a minute so you can see which values you already took.
 */
@Composable
fun CopyBlock(
    label: String, value: String, number: Int? = null, long: Boolean = false, sensitive: Boolean = false, enabled: Boolean = true, previewLines: Int = 2,
    modifier: Modifier = Modifier, onCopied: () -> Unit = {},
) {
    val context = LocalContext.current
    var copied by remember(label, value) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(60_000); copied = false } }
    AppCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (number != null) Box(Modifier.size(22.dp).background(Ui.Accent, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) { Text("$number", color = Ui.OnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            Text(label + if (long) " · long" else "", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(if (copied) "Copied" else "Not copied", color = if (copied) Ui.Ok else Ui.Muted, fontSize = 12.sp)
        }
        Text(
            if (enabled) value.replace('\n', ' ') else "Not available yet",
            fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Ui.Text, maxLines = previewLines, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().background(Ui.Surface2, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
        )
        if (long && enabled) Text("${value.length} characters", color = Ui.Muted, fontSize = 12.sp)
        if (copied) {
            AppButton("Copied ✓ Now paste it", ButtonKind.Done, modifier = Modifier.fillMaxWidth()) { copyText(context, value, sensitive); onCopied() }
        } else {
            AppButton(if (long) "Copy all" else "Copy", ButtonKind.Primary, enabled, Modifier.fillMaxWidth()) { copyText(context, value, sensitive); copied = true; onCopied() }
        }
    }
}

/** A small caption over a group of rows. */
@Composable
fun SectionLabel(text: String) = Text(text.uppercase(), color = Ui.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, modifier = Modifier.padding(start = 4.dp, top = 6.dp))

/** A rounded group of rows with thin lines between them. */
@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Ui.Surface, RoundedCornerShape(16.dp)), content = content)
}

/** A row: the title, one line under it, then what shows its state; a tap opens its page when [onClick] is given. */
@Composable
fun PrefRow(title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, last: Boolean = false, leading: (@Composable () -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Column {
        Row(
            Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                if (subtitle != null) Text(subtitle, color = Ui.Muted, fontSize = 13.sp)
            }
            trailing()
            if (onClick != null) Text("›", color = Ui.Muted, fontSize = 20.sp)
        }
        if (!last) HorizontalDivider(color = Ui.Line)
    }
}

/** A switch row: a title, one line saying what the current state means, the switch. The whole row is tappable. */
@Composable
fun PrefSwitch(title: String, state: String, checked: Boolean, last: Boolean = false, locked: Boolean = false, onChange: (Boolean) -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { onChange(!checked) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (locked) Ui.Muted else Ui.Text)
                Text(state, color = Ui.Muted, fontSize = 13.sp)
            }
            // Locked: greyed out; a tap on the row asks for the code instead.
            Switch(checked = checked, onCheckedChange = onChange, enabled = !locked)
        }
        if (!last) HorizontalDivider(color = Ui.Line)
    }
}

/** A choice of a few, side by side: the chosen one is filled. */
@Composable
fun <T> PrefChoice(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    Row(modifier.fillMaxWidth().background(Ui.Surface2, RoundedCornerShape(12.dp)).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).background(if (on) Ui.Accent else Color.Transparent, RoundedCornerShape(10.dp)).clickable { onSelect(value) }.padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (on) Ui.OnAccent else Ui.Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/**
 * Tabs for the providers (Gemini, Groq, OpenRouter, NVIDIA): one list or card per tab, so a list of models is never four lists stacked. The row scrolls sideways when the tabs do not fit. [all]: a first tab, "All", for the whole list in
 * its real order. A provider with no key is dimmed; its tab still opens and says what is missing. [greyedOut]: a provider whose free limit is small and shared by all its models is greyed
 * (dimmer still): it still opens and says why.
 */
@Composable
fun ProviderTabs(
    selected: com.kbhatiya999.jarvis.core.memory.Provider?, all: Boolean, hasKey: (com.kbhatiya999.jarvis.core.memory.Provider) -> Boolean,
    dot: (com.kbhatiya999.jarvis.core.memory.Provider) -> Color? = { null }, greyedOut: (com.kbhatiya999.jarvis.core.memory.Provider) -> Boolean = { false },
    onSelect: (com.kbhatiya999.jarvis.core.memory.Provider?) -> Unit,
) {
    val tabs: List<com.kbhatiya999.jarvis.core.memory.Provider?> = (if (all) listOf(null) else emptyList()) + com.kbhatiya999.jarvis.core.memory.Provider.entries
    Row(Modifier.fillMaxWidth().background(Ui.Surface2, RoundedCornerShape(12.dp)).padding(3.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        tabs.forEach { p ->
            val on = p == selected
            Box(
                Modifier.heightIn(min = 40.dp).background(if (on) Ui.Accent else Color.Transparent, RoundedCornerShape(10.dp)).clickable { onSelect(p) }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    // A dot says how the provider's key is doing (green works, amber some models fail, red failing); no dot: no key, or not tested.
                    p?.let(dot)?.let { Box(Modifier.size(8.dp).background(it, CircleShape).border(1.dp, Ui.OnAccent.copy(alpha = 0.35f), CircleShape)) }
                    Text(
                        p?.label ?: "All", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                        color = when { on -> Ui.OnAccent; p != null && greyedOut(p) -> Ui.Muted.copy(alpha = 0.4f); p != null && !hasKey(p) -> Ui.Muted.copy(alpha = 0.55f); else -> Ui.Muted },
                    )
                }
            }
        }
    }
}

/** A line of explanation under a control. */
@Composable
fun Hint(text: String, color: Color = Ui.Muted) = Text(text, color = color, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp))

/**
 * A screen with a top bar: the bar and the strip under the status icons share one solid surface that is not the page's colour, so it is clear where the screen's controls end and its content
 * begins. [bar] is what goes in the band; [body] is the page below it. Every screen is made with this, through [Page] or on its own (the chat).
 */
@Composable
fun TopBarFrame(bar: @Composable ColumnScope.() -> Unit, body: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Ui.Surface))
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Column(Modifier.fillMaxWidth().background(Ui.Surface), content = bar)
            body()
        }
    }
}

/** A page: the band with a back arrow, a title and an optional [action] at the right, then [content], which scrolls, then an optional [bottom] that stays put under it (a message bar). */
@Composable
fun Page(title: String, onBack: (() -> Unit)?, action: (@Composable () -> Unit)? = null, bottom: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    if (onBack != null) BackHandler(onBack = onBack)
    TopBarFrame(bar = {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) Box(Modifier.size(48.dp).clickable(onClick = onBack), contentAlignment = Alignment.Center) { Text("←", fontSize = 22.sp) } else Spacer(Modifier.size(16.dp))
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            action?.invoke()
        }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
        bottom?.invoke()
    }
}

/**
 * The three dots: a menu for what is not needed on the screen all the time. A solid round button at the right of a top bar; [content] is its items ([MenuItem]), each given a way to close
 * the menu. Put the things a person rarely needs here, and what they need now on the screen.
 */
@Composable
fun OverflowMenu(modifier: Modifier = Modifier, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier.padding(end = 4.dp)) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(Ui.Quiet, CircleShape).clickable(role = Role.Button) { open = true }, contentAlignment = Alignment.Center) {
            Text("⋮", color = Ui.OnQuiet, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { content { open = false } }
    }
}

/** One item of an [OverflowMenu]. */
@Composable
fun MenuItem(label: String, enabled: Boolean = true, onClick: () -> Unit) = DropdownMenuItem(text = { Text(label) }, onClick = onClick, enabled = enabled)


// ---- the bottom bar: Chat, Today, Settings

private fun navIcon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
    PathParser().parsePathString(path).toNodes(), fill = null, stroke = SolidColor(Color.White), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
).build()

private val ChatIcon = navIcon("chat", "M4 5h16v11H9l-5 4z")
private val TodayIcon = navIcon("today", "M12 4a8 8 0 1 0 0.001 0zM12 8v4l3 2")
private val SettingsIcon = navIcon("settings", "M4 7h10M18 7h2M4 17h2M10 17h10M16 5a2 2 0 1 0 0.001 0zM8 15a2 2 0 1 0 0.001 0z")

/** A notebook with lines: the journal. */
private val JournalIcon = navIcon("journal", "M7 4h10a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H7zM7 4v16M10.5 9h4.5M10.5 13h4.5")

/** A power sign: wake Jarvis up (or put it to sleep). */
private val WakeIcon = navIcon("wake", "M12 3.5v8M7.4 6.8a7.5 7.5 0 1 0 9.2 0")

/** A check mark: done. */
private val CheckIcon = navIcon("done", "M5.5 12.5l4.2 4.2L18.5 7.5")

/** Asks for a short code (digits). [onDone] gets what was typed, or null when it was cancelled. A speed bump in front of something that spends the free allowances, not security. */
@Composable
fun CodeDialog(title: String, message: String, wrong: Boolean, onDone: (String?) -> Unit) {
    var code by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message, fontSize = 13.sp, color = Ui.Muted)
                androidx.compose.material3.OutlinedTextField(
                    value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                    isError = wrong,
                )
                if (wrong) Text("That is not the code.", fontSize = 12.sp, color = Ui.Bad)
            }
        },
        confirmButton = { AppButton("Unlock", ButtonKind.Primary, enabled = code.isNotEmpty()) { onDone(code) } },
        dismissButton = { AppButton("Cancel", ButtonKind.Text) { onDone(null) } },
    )
}

// ---- round icon buttons for a top bar (next to the three dots)

private val SearchIcon = navIcon("search", "M11 4a7 7 0 1 0 0.001 0zM16.5 16.5L21 21")

/** A person with arms up: Jarvis is listening for its name. */
private val ActivePersonIcon = navIcon("active", "M12 3.5a1.9 1.9 0 1 0 0.001 0zM12 8v6.5M12 9.5L7 6.5M12 9.5l5-3M12 14.5l-3.5 6M12 14.5l3.5 6")

/** The same person, arms down and struck through: Jarvis is not listening (10/5.4). */
private val OffPersonIcon = navIcon("active-off", "M12 3.5a1.9 1.9 0 1 0 0.001 0zM12 8v6.5M12 9.5L8 13M12 9.5l4 3.5M12 14.5l-3.5 6M12 14.5l3.5 6M4 4l16 16")

/** The person with sound waves on both sides: hyper mode, listening for the name all the time (10/5.4). */
private val HyperPersonIcon = navIcon("active-hyper", "M12 3.5a1.9 1.9 0 1 0 0.001 0zM12 8v6.5M12 9.5L7.5 7M12 9.5l4.5-2.5M12 14.5l-3 6M12 14.5l3 6M3.5 7.5c-1 1.7-1 3.8 0 5.5M20.5 7.5c1 1.7 1 3.8 0 5.5")

/** Two z's, a big one and a small one: Jarvis sleeps for a while. */
/** A four-pointed spark: Gemini (11/6). */
private val GeminiSparkIcon = navIcon("gemini", "M12 3c.6 4.6 3.4 7.4 9 9-5.6 1.6-8.4 4.4-9 9-.6-4.6-3.4-7.4-9-9 5.6-1.6 8.4-4.4 9-9z")

/** Sound bars: a hands-free talk, Gemini Live (11/6). */
private val LiveWaveIcon = navIcon("live", "M4 10v4M8 7v10M12 4v16M16 7v10M20 10v4")

private val ZzzIcon = navIcon("quiet", "M4.5 5.5h6l-6 7h6M13.5 11.5h5l-5 6.5h5")

/** How a bar icon looks: [Plain] is off, [Blue] is on (the accent), [Amber] is on and holding something back (a quiet). */
enum class IconTone { Plain, Blue, Amber, Green, Red }

/** One round icon button of a top bar, the same size and look as the three dots; [tone] lights it. [label] is what a screen reader says and the tooltip. */
@Composable
fun IconAction(icon: ImageVector, label: String, tone: IconTone = IconTone.Plain, onClick: () -> Unit) {
    val fill = when (tone) { IconTone.Plain -> Ui.Quiet; IconTone.Blue -> Ui.Highlight; IconTone.Amber -> Ui.WarnBg; IconTone.Green -> Ui.Ok; IconTone.Red -> Ui.Bad }
    val tint = when (tone) { IconTone.Plain -> Ui.OnQuiet; IconTone.Blue -> Ui.Accent; IconTone.Amber -> Ui.Warn; IconTone.Green, IconTone.Red -> Ui.Background }
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(fill, CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp)) }
}

/** The search button of a bar: lit while the search is open. */
@Composable
fun SearchIconButton(open: Boolean, onClick: () -> Unit) =
    IconAction(SearchIcon, if (open) "Close search" else "Search messages", if (open) IconTone.Blue else IconTone.Plain, onClick)

/** The mode button of a bar (10/5.4): three icons in three colours, so the state is clear at a glance. Grey and struck through: not listening. Solid green: active mode. Solid red with waves: hyper mode (always listening). One tap goes to the next. */
@Composable
fun ActiveIconButton(mode: com.kbhatiya999.jarvis.core.ListenMode, onNext: () -> Unit) {
    val m = com.kbhatiya999.jarvis.core.ListenMode.values().first { it == mode }
    IconAction(
        when (m) { com.kbhatiya999.jarvis.core.ListenMode.OFF -> OffPersonIcon; com.kbhatiya999.jarvis.core.ListenMode.ACTIVE -> ActivePersonIcon; com.kbhatiya999.jarvis.core.ListenMode.HYPER -> HyperPersonIcon },
        when (m) {
            com.kbhatiya999.jarvis.core.ListenMode.OFF -> "Listening is off: tap for active mode"
            com.kbhatiya999.jarvis.core.ListenMode.ACTIVE -> "Active mode is on: tap for hyper mode, which listens all the time"
            com.kbhatiya999.jarvis.core.ListenMode.HYPER -> "Hyper mode is on, listening all the time: tap to turn it off"
        },
        when (m) { com.kbhatiya999.jarvis.core.ListenMode.OFF -> IconTone.Plain; com.kbhatiya999.jarvis.core.ListenMode.ACTIVE -> IconTone.Green; com.kbhatiya999.jarvis.core.ListenMode.HYPER -> IconTone.Red },
        onNext,
    )
}

/** The Gemini button of a bar (11/6): a round icon; a tap opens a menu (the app, or the web). Lit, with a count, while requests wait for Gemini. */
@Composable
fun GeminiIconButton(waiting: Int, onClick: () -> Unit) {
    Box {
        IconAction(GeminiSparkIcon, if (waiting > 0) "Gemini, $waiting waiting: choose the app or the web" else "Gemini: choose the app or the web", if (waiting > 0) IconTone.Blue else IconTone.Plain, onClick)
        if (waiting > 0) Box(Modifier.align(Alignment.TopEnd).size(18.dp).background(Ui.Accent, CircleShape), contentAlignment = Alignment.Center) {
            Text("$waiting", color = Ui.OnAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** The Gemini Live button of a bar (11/6): a hands-free talk in the Gemini app. */
@Composable
fun GeminiLiveIconButton(onClick: () -> Unit) = IconAction(LiveWaveIcon, "Talk in Gemini Live", IconTone.Plain, onClick)

/**
 * The quiet button of a bar (zzz): a tap offers an hour, this evening or tomorrow morning; while Jarvis is quiet the icon is amber and one tap speaks up again. The model can also set a quiet when
 * you ask for one in words, and the same icon shows it.
 */
@Composable
fun QuietIconButton(memory: com.kbhatiya999.jarvis.core.memory.Memory, describe: (Long) -> String) {
    val settings = memory.settings.live()
    var open by remember { mutableStateOf(false) }
    val until = settings.quietUntil
    val quiet = until > System.currentTimeMillis()
    Box {
        IconAction(ZzzIcon, if (quiet) "Quiet until ${describe(until)}: tap to speak up again" else "Quiet for a while", if (quiet) IconTone.Amber else IconTone.Plain) {
            if (quiet) memory.clearQuiet() else open = true
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Quiet for 1 hour") }, onClick = { memory.quietFor(com.kbhatiya999.jarvis.core.memory.Memory.QuietFor.HOUR); open = false })
            DropdownMenuItem(text = { Text("Quiet this evening") }, onClick = { memory.quietFor(com.kbhatiya999.jarvis.core.memory.Memory.QuietFor.EVENING); open = false })
            DropdownMenuItem(text = { Text("Quiet until tomorrow morning") }, onClick = { memory.quietFor(com.kbhatiya999.jarvis.core.memory.Memory.QuietFor.TOMORROW); open = false })
        }
    }
}

/**
 * The bottom row, left to right: Chat, Today, **Wake**, Journal, Settings. Four of them are tabs ([selected] is "chat", "today", "journal" or "settings"; [onSelect] gets the one tapped). Wake,
 * the round button in the middle, is not a tab and goes nowhere: it wakes Jarvis up from any screen (or puts it to sleep while it is awake: [awake], [onWake]), like saying "Jarvis wake up".
 */
@Composable
fun BottomBar(selected: String, awake: Boolean, onSelect: (String) -> Unit, onWake: () -> Unit) {
    Column {
        HorizontalDivider(color = Ui.Line)
        Row(Modifier.fillMaxWidth().background(Ui.Surface).navigationBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
            BarTab("chat", "Chat", ChatIcon, selected, onSelect)
            BarTab("today", "Today", TodayIcon, selected, onSelect)
            WakeButton(awake, onWake)
            BarTab("journal", "Journal", JournalIcon, selected, onSelect)
            BarTab("settings", "Settings", SettingsIcon, selected, onSelect)
        }
    }
}

@Composable
private fun RowScope.BarTab(id: String, label: String, icon: ImageVector, selected: String, onSelect: (String) -> Unit) {
    val on = id == selected
    Column(
        Modifier.weight(1f).heightIn(min = 64.dp).clickable { onSelect(id) }.padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (on) Ui.Accent else Ui.Muted)
        Text(label, color = if (on) Ui.Accent else Ui.Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

/** The round button in the middle of the bar: grey while Jarvis sleeps ("Wake"), the accent while a conversation is going ("Sleep"). */
@Composable
private fun RowScope.WakeButton(awake: Boolean, onWake: () -> Unit) {
    Column(
        Modifier.weight(1f).heightIn(min = 64.dp).clickable(onClickLabel = if (awake) "Put Jarvis to sleep" else "Wake Jarvis up", role = Role.Button, onClick = onWake).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(if (awake) Ui.Accent else Ui.Quiet, CircleShape), contentAlignment = Alignment.Center) {
            Icon(WakeIcon, contentDescription = null, tint = if (awake) Ui.OnAccent else Ui.OnQuiet, modifier = Modifier.size(24.dp))
        }
        Text(if (awake) "Sleep" else "Wake", color = if (awake) Ui.Accent else Ui.Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

/** A round tick for a row: empty, or filled green with a check once it is done (then it cannot be pressed again). The touch area is a full 48 dp. */
@Composable
fun TickBox(checked: Boolean, label: String, enabled: Boolean = true, onToggle: () -> Unit) {
    Box(Modifier.size(48.dp).clickable(enabled = enabled && !checked, onClickLabel = label, role = Role.Checkbox, onClick = onToggle), contentAlignment = Alignment.Center) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(if (checked) Ui.Ok else Ui.Quiet, CircleShape), contentAlignment = Alignment.Center) {
            if (checked) Icon(CheckIcon, contentDescription = "Done", tint = Ui.OnOk, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * The bar at the bottom of the chat and of Today: a text box and, beside it, Send and Gemini (offload at once) while there is text, or Talk (Stop while listening) while there is not. The one
 * place this is drawn. [onSend] and [onGemini] get the text; by default they are the chat's (`sendText`, `askGeminiNow`).
 */
@Composable
fun MessageBar(
    vm: JarvisViewModel, placeholder: String = "Message Jarvis",
    onSend: (String) -> Unit = { vm.sendText(it) }, onGemini: (String) -> Unit = { vm.askGeminiNow(it) },
) {
    val context = LocalContext.current
    val settings = vm.jarvis.memory.settings.live()
    var input by remember { mutableStateOf("") }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) vm.toggleVoice() }
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            placeholder = { Text(placeholder) },
            modifier = Modifier.weight(1f),
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend(input); input = "" }),
        )
        Spacer(Modifier.padding(4.dp))
        if (input.isNotBlank()) {
            // Gemini first: the one that asks Gemini now sits beside Send, so offloading is always one tap away.
            AppButton("Gemini", if (settings.offloadFirst) ButtonKind.Primary else ButtonKind.Secondary) { onGemini(input); input = "" }
            Spacer(Modifier.padding(2.dp))
            AppButton("Send", if (settings.offloadFirst) ButtonKind.Secondary else ButtonKind.Primary) { onSend(input); input = "" }
        } else {
            AppButton(if (vm.listening) "Stop" else "Talk", if (vm.listening) ButtonKind.Danger else ButtonKind.Primary) {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (granted || vm.listening) vm.toggleVoice() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}


/** The Gemini pages setup uses. */
enum class GeminiPage(val purpose: String, val label: String) { CONNECTORS("Connectors", "Open Gemini Connectors"), SKILLS("Skills", "Open Gemini Skills"), CHAT("A new chat", "Open a new Gemini chat") }

/** A link to a Gemini page, opening as the default Google user (the page it opens says which). */
@Composable
fun GeminiLink(page: GeminiPage, settings: com.kbhatiya999.jarvis.core.memory.MemorySettings, modifier: Modifier = Modifier, primary: Boolean = false) {
    settings.live()
    val email = settings.webEmail()
    val url = when (page) {
        GeminiPage.CONNECTORS -> com.kbhatiya999.jarvis.core.memory.GeminiLinks.connectors(email)
        GeminiPage.SKILLS -> com.kbhatiya999.jarvis.core.memory.GeminiLinks.skills(email)
        GeminiPage.CHAT -> com.kbhatiya999.jarvis.core.memory.GeminiLinks.chat(email)
    }
    WebButton(WebSite.GEMINI, page.label, url, modifier, primary, note = email?.let { "As $it" } ?: "In your browser's own account")
}


/** "Quiet for…": pauses Jarvis's speaking up for an hour, the evening or until tomorrow; while quiet it says until when, and one tap speaks up again. */
@Composable
fun QuietMenu(memory: com.kbhatiya999.jarvis.core.memory.Memory, describe: (Long) -> String, modifier: Modifier = Modifier) {
    val settings = memory.settings.live()
    var open by remember { mutableStateOf(false) }
    val until = settings.quietUntil
    Box(modifier) {
        if (until > System.currentTimeMillis()) {
            AppButton("Quiet until ${describe(until)}. Speak up again", ButtonKind.Text) { memory.clearQuiet() }
        } else {
            AppButton("Quiet for…", ButtonKind.Secondary) { open = true }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text("1 hour") }, onClick = { memory.quietFor(com.kbhatiya999.jarvis.core.memory.Memory.QuietFor.HOUR); open = false })
                DropdownMenuItem(text = { Text("This evening") }, onClick = { memory.quietFor(com.kbhatiya999.jarvis.core.memory.Memory.QuietFor.EVENING); open = false })
                DropdownMenuItem(text = { Text("Tomorrow morning") }, onClick = { memory.quietFor(com.kbhatiya999.jarvis.core.memory.Memory.QuietFor.TOMORROW); open = false })
            }
        }
    }
}


/** Copies [text]; [sensitive] hides it from the clipboard preview (a secret link). Android 13 and newer show their own confirmation. */
internal fun copyText(context: android.content.Context, text: String, sensitive: Boolean = false) {
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
    val clip = android.content.ClipData.newPlainText(if (sensitive) "Jarvis link" else text, text)
    if (sensitive) clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    clipboard.setPrimaryClip(clip)
}
