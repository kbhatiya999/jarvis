package com.kbhatiya999.jarvis

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.KeyboardCapitalization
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
import dev.freellm.Provider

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

    /** 35/4.1 The fill of a button that goes somewhere else ([ButtonKind.Open]) and the words on it. */
    val Open get() = palette.open
    val OnOpen get() = palette.onOpen

    /** One of six colours that tell apart the parts of a chart. */
    fun Chart(i: Int) = palette.chart[i % palette.chart.size]
}

/**
 * 35/4.1, 37/3.1 What a button is for, and so its colour (one colour per purpose, so a glance tells them apart): [Primary] blue, the one main thing you came to do in a block: ask, send, talk, test, run,
 * make or get something; [Secondary] slate, another action that stays here (copy, refresh, share, change); [Open] violet, goes somewhere else (a website, another tab or screen, a system setting) and does
 * nothing by itself; [Danger] red, removes or undoes, always confirmed; [Done] green, yes: it commits what you chose or typed, or turns something on (Save, Add, Accept, Allow, Turn on, Sign in, Start,
 * Set up, Use it, Unlock, the last step of a playbook), and a finished step ("Copied ✓"); [Text] no block, a small move (back, hide, skip, cancel). One blue button at most in a block: when a block has both
 * a thing to run and a thing to confirm, the run is blue and the confirm is green.
 */
enum class ButtonKind { Primary, Secondary, Open, Text, Danger, Done }

/**
 * The one button. Every button in the app is this, so none is drawn on its own: a screen picks a [kind] (what it is for, see [ButtonKind]: blue main, slate another action, violet goes somewhere, red
 * removes, green confirms or turns on, text a small move) and nothing else about how it looks. A button that cannot be pressed has faded text and a dull block (a Text one has none). A button is **never full width** (35/1.3): it is as wide as its label, so no caller passes `fillMaxWidth`; [compact] (36 dp, 13 sp) is the size a playbook uses. No outlines. The colours are the theme's (Theme.kt). `AppButtonGuardTest` fails for a screen that uses a Material button or chip directly.
 */
@Composable
fun AppButton(text: String, kind: ButtonKind = ButtonKind.Primary, enabled: Boolean = true, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val m = modifier.heightIn(min = if (compact) 36.dp else 48.dp)
    val (container, content) = when (kind) {
        ButtonKind.Primary -> Ui.Accent to Ui.OnAccent
        ButtonKind.Secondary -> Ui.Secondary to Ui.OnSecondary
        ButtonKind.Open -> Ui.Open to Ui.OnOpen
        ButtonKind.Danger -> Ui.Bad to Ui.OnBad
        ButtonKind.Done -> Ui.Ok to Ui.OnOk
        ButtonKind.Text -> Color.Transparent to Ui.Accent
    }
    val dullBlock = kind != ButtonKind.Text
    Button(
        onClick, m, enabled, shape = shape,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content, disabledContainerColor = if (dullBlock) Ui.Surface2 else Color.Transparent, disabledContentColor = Ui.Muted),
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
        contentPadding = if (compact) androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp) else ButtonDefaults.ContentPadding,
    ) { Text(text, color = if (enabled) content else Ui.Muted.copy(alpha = 0.7f), fontWeight = FontWeight.Bold, fontSize = if (compact) 13.sp else androidx.compose.ui.unit.TextUnit.Unspecified) }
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
fun keySite(p: dev.freellm.Provider) = when (p) {
    dev.freellm.Provider.GEMINI -> WebSite.AI_STUDIO
    dev.freellm.Provider.GROQ -> WebSite.GROQ
    dev.freellm.Provider.OPENROUTER -> WebSite.OPENROUTER
    dev.freellm.Provider.NVIDIA -> WebSite.NVIDIA_BUILD
}

/**
 * A button that opens a website in the browser. It is a solid block (the violet of an Open [AppButton], 35/4.1, strong against the page, never an outline or a dim tint), so it reads as a button and not as a row of text or a read-only card: the site's tile
 * at the left, what you do there as the label, "Opens <site> · <host>" under it, and an arrow button at the right. Never the primary action (that is the filled accent
 * [AppButton]); one per place that sends you to a site.
 */
@Composable
fun WebButton(site: WebSite, label: String, url: String, modifier: Modifier = Modifier, primary: Boolean = false, note: String? = null) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(12.dp)
    // [primary]: the link IS the next thing to do (a setup step that starts on a website): the accent fill of the page's one main button. 35/1.3: as wide as its label, never full width; [note] is only
    // what a screen reader says (where it goes), not a second line on screen.
    val fill = if (primary) Ui.Accent else Ui.Open
    val on = if (primary) Ui.OnAccent else Ui.OnOpen
    Row(
        modifier.heightIn(min = 40.dp).clip(shape).background(fill, shape)
            .clickable(role = Role.Button, onClickLabel = note ?: "Opens ${site.displayName} (${site.host}) in your browser") { GeminiHandOff.openInBrowser(context, url) }.padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, color = on, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("↗", color = on, fontSize = 16.sp, fontWeight = FontWeight.Bold)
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
 * One value to copy and paste somewhere else, tied to the field it fills (35/1.3): one compact row, the number of the field, its name over a one-line preview (and its size when it is long), and a
 * button sized to its label at the right that copies all of it and turns green saying what to do next, and stays so for a minute so you can see which values you already took.
 */
@Composable
fun CopyBlock(
    label: String, value: String, number: Int? = null, long: Boolean = false, sensitive: Boolean = false, enabled: Boolean = true, previewLines: Int = 1,
    modifier: Modifier = Modifier, onCopied: () -> Unit = {},
) {
    val context = LocalContext.current
    var copied by remember(label, value) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(60_000); copied = false } }
    Row(modifier.fillMaxWidth().well(12.dp).padding(start = 10.dp, top = 6.dp, bottom = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (number != null) Box(Modifier.size(22.dp).background(Ui.Accent, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) { Text("$number", color = Ui.OnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        Column(Modifier.weight(1f)) {
            Text(label + if (long && enabled) " · ${value.length} characters" else "", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (enabled) value.replace('\n', ' ') else "Not available yet",
                fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Ui.Muted, maxLines = previewLines, overflow = TextOverflow.Ellipsis,
            )
        }
        if (copied) AppButton("Copied ✓", ButtonKind.Done, compact = true) { copyText(context, value, sensitive); onCopied() }
        else AppButton("Copy", ButtonKind.Secondary, enabled, compact = true) { copyText(context, value, sensitive); copied = true; onCopied() }
    }
}

/**
 * One step of a [Playbook] (35/1.2): a short [title], ONE sentence [line], optional detail [more] hidden behind "Why?", an optional [image] hidden behind "Picture", a [content] slot for the
 * fields, copy rows and compact buttons the step needs, and [ready] (false keeps Next off until something happened).
 */
class PlaybookStep(
    val title: String,
    val line: String,
    val more: String? = null,
    val image: Int? = null,
    val ready: Boolean = true,
    val content: @Composable ColumnScope.() -> Unit = {},
)

/**
 * The one guided step-by-step flow of the app (35/1.2). A progress line on top (one thin segment per step: green for a done step, the accent for this one, tapping a done segment goes back to it, and
 * "Step 2 of 4" beside it); under it ONLY the current step: its title, one sentence, "Why?" and "Picture" as small text buttons that open the detail, the step's own content, and a row of compact
 * buttons sized to their label (Back as text, Next solid; the last step's button is [finishLabel]). Nothing else shows, so a playbook fits a 360 x 780 dp phone without scrolling (pictures and the
 * detail open on a tap). [key] keeps where the person stopped across a trip to the browser or a rotation; it starts at the first step. [showNav] false leaves out Back and Next when a step brings
 * its own actions (the setup overview). 37/1.2 [title] is the short caption of the block ("Gemini API key"); [onCancel] adds a Cancel text button to the row for a flow that can be left.
 */
@Composable
fun Playbook(
    steps: List<PlaybookStep>, key: Any = "playbook", finishLabel: String = "Done", onFinish: () -> Unit = {}, showNav: Boolean = true, startAt: Int = 0, modifier: Modifier = Modifier,
    title: String? = null, onCancel: (() -> Unit)? = null,
) {
    if (steps.isEmpty()) return
    var index by androidx.compose.runtime.saveable.rememberSaveable(key = "$key/at") { mutableStateOf(startAt.coerceIn(0, steps.lastIndex)) }
    var furthest by androidx.compose.runtime.saveable.rememberSaveable(key = "$key/furthest") { mutableStateOf(index) }
    val i = index.coerceIn(0, steps.lastIndex)
    val step = steps[i]
    var why by remember(key, i) { mutableStateOf(false) }
    var picture by remember(key, i) { mutableStateOf(false) }
    AppCard(modifier) {
        if (title != null) BlockTitle(title) // 37/1.2 a playbook is a block: it can carry the short title of what it is for
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Step ${i + 1} of ${steps.size}", color = Ui.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                steps.forEachIndexed { n, _ ->
                    Box(Modifier.weight(1f).heightIn(min = 24.dp).clickable(enabled = n <= furthest && n != i, role = Role.Button) { index = n }, contentAlignment = Alignment.Center) {
                        Box(Modifier.fillMaxWidth().heightIn(min = 5.dp, max = 5.dp).background(if (n == i) Ui.Accent else if (n < i || n < furthest) Ui.Ok else Ui.Line, RoundedCornerShape(3.dp)))
                    }
                }
            }
        }
        Text((if (i < furthest && i < steps.lastIndex) "✓ " else "") + step.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(step.line, fontSize = 14.sp)
        if (step.more != null || step.image != null) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (step.more != null) AppButton(if (why) "Hide" else "Why?", ButtonKind.Text, compact = true) { why = !why }
            if (step.image != null) AppButton(if (picture) "Hide picture" else "Picture", ButtonKind.Text, compact = true) { picture = !picture }
        }
        if (why && step.more != null) Text(step.more, color = Ui.Muted, fontSize = 13.sp)
        if (picture && step.image != null) androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(step.image), contentDescription = step.title, contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(10.dp)),
        )
        step.content(this)
        if (showNav) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            if (onCancel != null) AppButton("Cancel", ButtonKind.Text, compact = true) { onCancel() }
            if (i > 0) AppButton("Back", ButtonKind.Text, compact = true) { index = i - 1 }
            Spacer(Modifier.weight(1f))
            if (i < steps.lastIndex) AppButton("Next", ButtonKind.Primary, step.ready, compact = true) { index = i + 1; if (i + 1 > furthest) furthest = i + 1 }
            else if (finishLabel.isNotEmpty()) AppButton(finishLabel, ButtonKind.Done, step.ready, compact = true) { onFinish() }
        }
    }
}

/** 35/1.4: a long instruction as one short sentence and the rest behind "Why?": the first sentence is the line, anything after it is the detail. */
internal fun sentenceSplit(text: String): Pair<String, String?> {
    val i = text.indexOf(". ")
    return if (i < 0 || i + 2 >= text.length) text to null else text.substring(0, i + 1) to text.substring(i + 2)
}

/**
 * 37/1.2 The one titled block: what a screen is made of. Related things sit together in one [Block] (an [AppCard] with a short [title] over its content), so a screen reads as a few logical groups and
 * nothing floats between them: no loose row, button or line of text at the top of a page. A block never holds another card. [tone] [CardTone.Highlight] is the one block that asks you to do something.
 * A list of rows ([PrefRow]) is a [Group] with the same title; both are blocks. `BlockGuardTest` fails for a loose control at the top of a page.
 */
@Composable
fun Block(title: String? = null, modifier: Modifier = Modifier, tone: CardTone = CardTone.Plain, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    AppCard(modifier, tone, onClick) {
        if (title != null) BlockTitle(title)
        content()
    }

/** 37/1.2 The short title of a [Block] or [Group]: small, bold, muted, one line. */
@Composable
fun BlockTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, color = Ui.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)

/** 37/1.2 A thin line between two items inside one [Block] (two suggestions, two entries), so they stay one block and do not nest cards. */
@Composable
fun BlockDivider() = HorizontalDivider(color = Ui.Line)

/** A block of rows with thin lines between them, under an optional short [title] (37/1.2: the block of a list of [PrefRow]). */
@Composable
fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Ui.Surface, RoundedCornerShape(16.dp))) {
        if (title != null) BlockTitle(title, Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp))
        content()
    }
}

/** 37/1.2 The buttons of a [Group], in one row under its rows (a Group has no padding of its own, so they sit lined up with the rows). */
@Composable
fun GroupActions(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content)

/** 37/1.2 What opens under a row of a [Group] (a day's items, the rhythm of a routine): padded like the rows, never a card inside the block. */
@Composable
fun GroupDetail(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

/** 37/1.2 A line of explanation inside a [Group], lined up with its rows. */
@Composable
fun GroupNote(text: String, color: Color = Ui.Muted) = Text(text, color = color, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

/** A row: the title, one line under it, then what shows its state; a tap opens its page when [onClick] is given. 40/2.2 [chip] is the small label of what the item is and where it lives ([ItemChip]). */
@Composable
fun PrefRow(title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, last: Boolean = false, leading: (@Composable () -> Unit)? = null, chip: String? = null, chipNote: String? = null, under: (@Composable RowScope.() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    var noteExpanded by remember(chipNote) { mutableStateOf(false) }
    Column {
        Row(
            Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                if (subtitle != null) Text(subtitle, color = Ui.Muted, fontSize = 13.sp)
                if (chip != null || under != null) {
                    Spacer(Modifier.size(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (chip != null) ItemChip(chip) // 40/2.2 what the item is and where it lives
                        under?.invoke(this)
                    }
                }
                if (chipNote != null) Text(
                    chipNote,
                    color = Ui.Muted,
                    fontSize = 12.sp,
                    maxLines = if (noteExpanded) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { noteExpanded = !noteExpanded }.padding(top = 2.dp),
                ) // 41/5.2 compact 1-line summary by default; tap to expand
            }
            trailing()
            if (onClick != null) Text("›", color = Ui.Muted, fontSize = 20.sp)
        }
        if (!last) HorizontalDivider(color = Ui.Line)
    }
}

/** A switch row: a title, one line saying what the current state means, the switch. The whole row is tappable. */
@Composable
fun PrefSwitch(
    title: String,
    state: String,
    checked: Boolean,
    last: Boolean = false,
    locked: Boolean = false,
    below: (@Composable () -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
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
        below?.invoke()
        if (!last) HorizontalDivider(color = Ui.Line)
    }
}

/** A choice of options: compact horizontal pills for short labels, or vertical full-width rows so longer options never truncate. */
@Composable
fun <T> PrefChoice(
    options: List<Pair<T, String>>,
    selected: T,
    modifier: Modifier = Modifier,
    vertical: Boolean = options.sumOf { it.second.length } > 24 || (options.size >= 3 && options.any { it.second.length > 9 }),
    onSelect: (T) -> Unit,
) {
    if (vertical) {
        Column(
            modifier.fillMaxWidth().background(Ui.Surface2, RoundedCornerShape(12.dp)).padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { (value, label) ->
                val on = value == selected
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 42.dp).background(if (on) Ui.Accent else Color.Transparent, RoundedCornerShape(10.dp)).clickable { onSelect(value) }.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(label, color = if (on) Ui.OnAccent else Ui.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (on) Text("✓", color = Ui.OnAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    } else {
        Row(modifier.fillMaxWidth().background(Ui.Surface2, RoundedCornerShape(12.dp)).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            options.forEach { (value, label) ->
                val on = value == selected
                Box(
                    Modifier.weight(1f).heightIn(min = 40.dp).background(if (on) Ui.Accent else Color.Transparent, RoundedCornerShape(10.dp)).clickable { onSelect(value) }.padding(horizontal = 4.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = if (on) Ui.OnAccent else Ui.Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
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
    selected: dev.freellm.Provider?, all: Boolean, hasKey: (dev.freellm.Provider) -> Boolean,
    dot: (dev.freellm.Provider) -> Color? = { null }, greyedOut: (dev.freellm.Provider) -> Boolean = { false },
    onSelect: (dev.freellm.Provider?) -> Unit,
) {
    val tabs: List<dev.freellm.Provider?> = (if (all) listOf(null) else emptyList()) + dev.freellm.Provider.entries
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
        Box(Modifier.fillMaxWidth().background(Ui.Surface).statusBarsPadding()) // nothing here when something above already took the status bar
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Column(Modifier.fillMaxWidth().background(Ui.Surface), content = bar)
            body()
        }
    }
}

internal val LocalPageScrollKey = androidx.compose.runtime.compositionLocalOf<String?> { null }
internal val LocalPageScrollStore = androidx.compose.runtime.compositionLocalOf<MutableMap<String, Int>?> { null }

/**
 * 69/2 Pinned high-attention banner when Jarvis Memory / Neo4j auth is signed out, expired, or disconnected.
 * Uses error container tint (`Ui.BadBg`) with left accent bar (`Ui.Bad`) and 1-tap `Sign in` to Memory reconnect/sign-in.
 */
@Composable
fun MemorySignedOutBanner(vm: JarvisViewModel, originScreen: String?) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    var busy by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(Ui.BadBg).height(IntrinsicSize.Min)) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(Ui.Bad))
        Row(
            Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Memory signed out — changes stay local until you sign in",
                color = Ui.Text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            AppButton(if (busy) "Opening…" else "Sign in", ButtonKind.Danger, enabled = !busy, compact = true) {
                if (settings.connectionMode == com.kbhatiya999.jarvis.core.memory.ConnectionMode.OAUTH && settings.mcpUrl.isNotBlank()) {
                    busy = true
                    SignInStatus.message = null
                    SignInStatus.origin = originScreen ?: "chat"
                    memory.startSignIn { page, _ ->
                        busy = false
                        if (page != null) {
                            GeminiHandOff.launchAuraSignIn(context, settings.webEmail(), page)
                        } else {
                            vm.open("memory", originScreen)
                        }
                    }
                } else {
                    vm.open("memory", originScreen)
                }
            }
        }
    }
    HorizontalDivider(color = Ui.Line)
}

/** A page: the band with a back arrow, a title and an optional [action] at the right, optional pinned [banner], then [content], which scrolls, then an optional [bottom] that stays put under it (a message bar). */
@Composable
fun Page(title: String, onBack: (() -> Unit)?, action: (@Composable () -> Unit)? = null, banner: (@Composable () -> Unit)? = null, bottom: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    if (onBack != null) BackHandler(onBack = onBack)
    val route = LocalPageScrollKey.current
    val store = LocalPageScrollStore.current
    val scrollKey = route?.let { "$it:$title" }
    val initialScroll = remember(scrollKey) { if (scrollKey != null && store != null) store[scrollKey] ?: 0 else 0 }
    val scrollState = remember(scrollKey) { ScrollState(initialScroll) }
    if (scrollKey != null && store != null) {
        androidx.compose.runtime.DisposableEffect(scrollKey, scrollState) {
            onDispose { store[scrollKey] = scrollState.value }
        }
    }
    TopBarFrame(bar = {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) Box(Modifier.size(48.dp).clickable(onClick = onBack), contentAlignment = Alignment.Center) { Text("←", fontSize = 22.sp) } else Spacer(Modifier.size(16.dp))
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            action?.let { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { it() } }
        }
    }) {
        banner?.invoke()
        Column(Modifier.weight(1f).verticalScroll(scrollState).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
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

/** 24/2.1 A line between the menu's actions and the way out of it (Settings). */
@Composable
fun MenuDivider() = HorizontalDivider(color = Ui.Line)


// ---- the bottom bar: Chat, Today, Structure, Wake, Gemini, Journal, Settings

private fun navIcon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
    PathParser().parsePathString(path).toNodes(), fill = null, stroke = SolidColor(Color.White), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
).build()

private val ChatIcon = navIcon("chat", "M4 5h16v11H9l-5 4z")
private val TodayIcon = navIcon("today", "M12 4a8 8 0 1 0 0.001 0zM12 8v4l3 2")

/** A folder: the structure of Projects, Areas, Resources and the Archive (31/2.4). */
private val ParaIcon = navIcon("para", "M4 6.5h6l2 2h8V18H4zM4 11.5h16")

private val SettingsIcon = navIcon("settings", "M4 7h10M18 7h2M4 17h2M10 17h10M16 5a2 2 0 1 0 0.001 0zM8 15a2 2 0 1 0 0.001 0z")

/** A notebook with lines: the journal. */
private val JournalIcon = navIcon("journal", "M7 4h10a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H7zM7 4v16M10.5 9h4.5M10.5 13h4.5")

/** A four-pointed spark: the Gemini tab (34/1.2). */
private val GeminiIcon = navIcon("gemini", "M12 3c.6 4.6 2.4 6.4 7 7-4.6.6-6.4 2.4-7 7-.6-4.6-2.4-6.4-7-7 4.6-.6 6.4-2.4 7-7z")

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
        confirmButton = { AppButton("Unlock", ButtonKind.Done, enabled = code.isNotEmpty()) { onDone(code) } },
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

/** A microphone: dictate in Gemini (14/9.1). */
private val MicIcon = navIcon("mic", "M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM6 11a6 6 0 0 0 12 0M12 17v4M9 21h6")
private val SendIcon = navIcon("send", "M22 2L11 13M22 2L15 22L11 13L2 9L22 2Z")

/** A globe: Gemini on the web (14/9.2). */
private val GlobeIcon = navIcon("globe", "M12 3a9 9 0 1 0 0.001 0zM3 12h18M12 3c2.6 2.6 3.9 5.6 3.9 9s-1.3 6.4-3.9 9M12 3C9.4 5.6 8.1 8.6 8.1 12s1.3 6.4 3.9 9")

/** A circle with a question mark: help (38/1.1), and the Help tab (39/1.2). */
private val HelpIcon = navIcon("help", "M12 3a9 9 0 1 0 0.001 0zM9.5 9.5a2.5 2.5 0 1 1 3.6 2.2c-.8.5-1.1 1-1.1 1.8M12 16.8v.2")

private val ZzzIcon = navIcon("quiet", "M4.5 5.5h6l-6 7h6M13.5 11.5h5l-5 6.5h5")

// ---- 22/5: the chats list, New chat and the kind of a chat

private val NewChatIcon = navIcon("new-chat", "M4 5h16v11H9l-5 4zM12 7.5v6M9 10.5h6")
private val ActivityIcon = navIcon("activity", "M3.5 12h4l2.5-6 4 12 2.5-6h4")

/** The New chat button of the chat's bar (22/5.2). */
@Composable
fun NewChatIconButton(onClick: () -> Unit) = IconAction(NewChatIcon, "New chat", IconTone.Plain, onClick)

/** The small icon that says what kind of chat a row of the Chats list is: a spoken talk (microphone), a typed one (a bubble), a friend, the Gemini app, background activity. */
@Composable
fun ThreadKindIcon(kind: com.kbhatiya999.jarvis.core.ThreadKind) {
    val (icon, label) = when (kind) {
        com.kbhatiya999.jarvis.core.ThreadKind.VOICE -> MicIcon to "Talk"
        com.kbhatiya999.jarvis.core.ThreadKind.TYPED -> ChatIcon to "Typed chat"
        com.kbhatiya999.jarvis.core.ThreadKind.CONTACT -> ActivePersonIcon to "Friend"
        com.kbhatiya999.jarvis.core.ThreadKind.GEMINI -> GeminiSparkIcon to "Gemini"
        com.kbhatiya999.jarvis.core.ThreadKind.ACTIVITY -> ActivityIcon to "Activity"
    }
    Icon(icon, contentDescription = label, tint = Ui.Muted, modifier = Modifier.size(20.dp))
}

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

/** 38/1.1 The "?" of a top bar: what this screen is for and how to use it, in a few short lines the screen shows when it is tapped. */
@Composable
fun HelpIconButton(onClick: () -> Unit) = IconAction(HelpIcon, "Help", IconTone.Plain, onClick)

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

/** Compact single-line top-bar warning pill for an outdated or missing Gemini skill. */
@Composable
fun SkillWarnPill(label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(Ui.WarnBg, shape)
            .clickable(role = Role.Button, onClickLabel = "Open Skill setup", onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = Ui.Warn,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
fun SettingsGearButton(badge: Boolean, onClick: () -> Unit) {
    Box {
        IconAction(SettingsIcon, "Settings", IconTone.Plain, onClick)
        if (badge) Box(Modifier.size(9.dp).align(Alignment.TopEnd).background(Ui.Warn, CircleShape))
    }
}

/**
 * Step 8.4 The bottom row, left to right: Chat, Now, **Wake**, Review, Structure.
 * Settings sits in the top bar ([SettingsGearButton]).
 */
@Composable
fun BottomBar(selected: String, awake: Boolean, onSelect: (String) -> Unit, onWake: () -> Unit) {
    Column {
        HorizontalDivider(color = Ui.Line)
        Row(Modifier.fillMaxWidth().background(Ui.Surface).navigationBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
            BarTab("chat", "Chat", ChatIcon, selected, onSelect)
            BarTab("now", "Now", TodayIcon, selected, onSelect)
            WakeButton(awake, onWake)
            BarTab("review", "Review", JournalIcon, selected, onSelect)
            BarTab("para", "Structure", ParaIcon, selected, onSelect)
        }
    }
}

/**
 * 76/4.2 The same four tabs and the Wake button as [BottomBar], as a rail down the left edge of a wide window (the unfolded inner display, a tablet): Chat, Now, Wake, Review, Structure.
 */
@Composable
fun NavRail(selected: String, awake: Boolean, onSelect: (String) -> Unit, onWake: () -> Unit) {
    Row(Modifier.fillMaxHeight().background(Ui.Surface).safeDrawingPadding()) {
        Column(Modifier.width(88.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            RailTab("chat", "Chat", ChatIcon, selected, onSelect)
            RailTab("now", "Now", TodayIcon, selected, onSelect)
            Column(
                Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(onClickLabel = if (awake) "Put Jarvis to sleep" else "Wake Jarvis up", role = Role.Button, onClick = onWake).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(if (awake) Ui.Accent else Ui.Quiet, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(WakeIcon, contentDescription = null, tint = if (awake) Ui.OnAccent else Ui.OnQuiet, modifier = Modifier.size(24.dp))
                }
                Text(if (awake) "Sleep" else "Wake", color = if (awake) Ui.Accent else Ui.Muted, fontSize = 10.sp, fontWeight = FontWeight.Medium)
            }
            RailTab("review", "Review", JournalIcon, selected, onSelect)
            RailTab("para", "Structure", ParaIcon, selected, onSelect)
        }
        VerticalDivider(color = Ui.Line)
    }
}

@Composable
private fun RailTab(id: String, label: String, icon: ImageVector, selected: String, onSelect: (String) -> Unit) {
    val on = id == selected
    Column(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onSelect(id) }.padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (on) Ui.Accent else Ui.Muted)
        Text(label, color = if (on) Ui.Accent else Ui.Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun RowScope.BarTab(id: String, label: String, icon: ImageVector, selected: String, onSelect: (String) -> Unit) {
    val on = id == selected
    Column(
        Modifier.weight(1f).heightIn(min = 60.dp).clickable { onSelect(id) }.padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (on) Ui.Accent else Ui.Muted)
        Text(label, color = if (on) Ui.Accent else Ui.Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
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
        Text(if (awake) "Sleep" else "Wake", color = if (awake) Ui.Accent else Ui.Muted, fontSize = 10.sp, fontWeight = FontWeight.Medium)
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
 * The bar at the bottom of the chat and of Today: a text box and, beside it, Send while there is text, or Talk (Stop while listening) while there is not. The one place this is drawn. [onSend] gets
 * the text; by default it is the chat's (`sendText`). 36/2.1 The "Gemini" button that offloaded at once is gone: only the Gemini tab hands work over.
 */
@Composable
fun MessageBar(
    vm: JarvisViewModel, placeholder: String = "Message Jarvis",
    onSend: (String) -> Unit = { vm.sendText(it) },
) {
    val context = LocalContext.current
    val settings = vm.jarvis.memory.settings.live()
    val rant = vm.jarvis.memory.rantState.observe()
    var input by remember { mutableStateOf("") }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) vm.toggleVoice() }
    val rantPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) vm.toggleRantMode() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (rant.active || vm.listening || vm.connected || ActiveModeService.awake) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (rant.active) {
                    Text(
                        "Rant Mode · ${rant.segments} seg · ${rant.chars} ch (silent)",
                        color = Ui.Accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    AppButton("Pause", ButtonKind.Secondary, compact = true) { vm.toggleRantMode() }
                    AppButton("Finish & Process", ButtonKind.Done, compact = true) { vm.finishRant() }
                } else {
                    ChoiceChip("Rant Mode (No Interrupt)", selected = false) {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (granted || ActiveModeService.awake) vm.toggleRantMode() else rantPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    rant.statusNote?.let { msg ->
                        Text(msg, color = Ui.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                }
            }
        } else {
            rant.statusNote?.let { msg ->
                Text(msg, color = Ui.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(placeholder) },
                modifier = Modifier
                    .weight(1f)
                    .onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && e.isCtrlPressed && input.isNotBlank()) {
                            onSend(input)
                            input = ""
                            true
                        } else {
                            false
                        }
                    },
                singleLine = false,
                maxLines = 5,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Default,
                ),
            )
            IconButton(
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (granted || vm.listening) vm.toggleVoice() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
                modifier = Modifier.size(40.dp).background(if (vm.listening) Ui.BadBg else Ui.Surface2, CircleShape),
            ) {
                Icon(
                    MicIcon,
                    contentDescription = if (vm.listening) "Stop voice" else "Talk",
                    tint = if (vm.listening) Ui.Bad else Ui.Muted,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = {
                    if (input.isNotBlank()) {
                        onSend(input)
                        input = ""
                    }
                },
                enabled = input.isNotBlank(),
                modifier = Modifier.size(40.dp).background(if (input.isNotBlank()) Ui.Accent else Ui.Surface2, CircleShape),
            ) {
                Icon(
                    SendIcon,
                    contentDescription = "Send",
                    tint = if (input.isNotBlank()) Ui.OnAccent else Ui.Muted,
                    modifier = Modifier.size(18.dp),
                )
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
    val clip = android.content.ClipData.newPlainText(if (sensitive) "Jarvis" else text, text)
    // 23/5.1: Android 13+ hides a sensitive clip from the clipboard preview; older versions ignore the extra (the key is the same string).
    if (sensitive) clip.description.extras = android.os.PersistableBundle().apply {
        putBoolean(if (android.os.Build.VERSION.SDK_INT >= 33) android.content.ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
    }
    clipboard.setPrimaryClip(clip)
}
