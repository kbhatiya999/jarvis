package com.kbhatiya999.jarvis

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * The pieces every screen is made of, so a button, a link, a switch and a copy field look and behave the same everywhere (the rules are on the design canvas):
 * four levels of button with one primary per screen, a website link that is never a button, a switch row that says what its state means, a copy block tied to
 * the field it fills, and a page with a back arrow and a title.
 */
object Ui {
    val Accent = Color(0xFF4FC3F7)
    val Ink = Color(0xFF04202D)
    val Muted = Color(0xFF9AA4B8)
    val Surface = Color(0xFF161C2A)
    val Surface2 = Color(0xFF1E2638)
    val Line = Color(0xFF2A3450)
    val Ok = Color(0xFF7FE0A8)
    val OkBg = Color(0xFF123A2A)
    val Warn = Color(0xFFFFC266)
    val Bad = Color(0xFFFF8A80)
}

enum class ButtonKind { Primary, Secondary, Text, Danger }

/** One button. [kind] says its weight: Primary is what you came to do (one per screen), Secondary another real action, Text cancel or skip, Danger red and always confirmed. */
@Composable
fun AppButton(text: String, kind: ButtonKind = ButtonKind.Primary, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val m = modifier.heightIn(min = 48.dp)
    when (kind) {
        ButtonKind.Primary -> Button(onClick, m, enabled, shape = shape, colors = ButtonDefaults.buttonColors(containerColor = Ui.Accent, contentColor = Ui.Ink)) { Text(text, fontWeight = FontWeight.SemiBold) }
        ButtonKind.Secondary -> OutlinedButton(onClick, m, enabled, shape = shape) { Text(text, fontWeight = FontWeight.SemiBold) }
        ButtonKind.Text -> TextButton(onClick, m, enabled) { Text(text, color = if (enabled) Ui.Accent else Ui.Muted, fontWeight = FontWeight.SemiBold) }
        ButtonKind.Danger -> TextButton(onClick, m, enabled) { Text(text, color = Ui.Bad, fontWeight = FontWeight.SemiBold) }
    }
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
    NEO4J_DOCS("Neo4j docs", "neo4j.com", "N"),
    GEMINI("Gemini", "gemini.google.com", "G"),
}

/** The site a provider's key page is on. */
fun keySite(p: com.kbhatiya999.jarvis.core.memory.Provider) = when (p) {
    com.kbhatiya999.jarvis.core.memory.Provider.GEMINI -> WebSite.AI_STUDIO
    com.kbhatiya999.jarvis.core.memory.Provider.GROQ -> WebSite.GROQ
    com.kbhatiya999.jarvis.core.memory.Provider.OPENROUTER -> WebSite.OPENROUTER
}

/**
 * A button that opens a website in the browser. It is filled with a tint of the accent and outlined by it, so it reads as a button and not as a row of text: the site's tile
 * at the left, what you do there as the label, "Opens <site> · <host>" under it, and an arrow button at the right. Never the primary action (that is the filled accent
 * [AppButton]); one per place that sends you to a site.
 */
@Composable
fun WebButton(site: WebSite, label: String, url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).clip(shape).background(Ui.Accent.copy(alpha = 0.14f), shape).border(1.5.dp, Ui.Accent, shape)
            .clickable(role = Role.Button) { GeminiHandOff.openInBrowser(context, url) }.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).background(Ui.Accent, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Text(site.initial, color = Ui.Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("Opens ${site.displayName} · ${site.host}", color = Ui.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(32.dp).background(Ui.Accent, CircleShape), contentAlignment = Alignment.Center) { Text("↗", color = Ui.Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
    }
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
    Column(modifier.fillMaxWidth().background(Ui.Surface, RoundedCornerShape(14.dp)).border(1.dp, Ui.Line, RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (number != null) Box(Modifier.size(22.dp).background(Ui.Accent, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) { Text("$number", color = Ui.Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            Text(label + if (long) " · long" else "", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(if (copied) "Copied" else "Not copied", color = if (copied) Ui.Ok else Ui.Muted, fontSize = 12.sp)
        }
        Text(
            if (enabled) value.replace('\n', ' ') else "Not available yet",
            fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Color(0xFFCFE3F5), maxLines = previewLines, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().background(Color(0xFF0B0F19), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
        )
        if (long && enabled) Text("${value.length} characters", color = Ui.Muted, fontSize = 12.sp)
        if (copied) {
            Button({ copyText(context, value, sensitive); onCopied() }, Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = Ui.OkBg, contentColor = Ui.Ok)) {
                Text("Copied ✓ Now paste it", fontWeight = FontWeight.SemiBold)
            }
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
fun PrefSwitch(title: String, state: String, checked: Boolean, last: Boolean = false, onChange: (Boolean) -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { onChange(!checked) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(state, color = Ui.Muted, fontSize = 13.sp)
            }
            Switch(checked = checked, onCheckedChange = onChange)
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
            ) { Text(label, color = if (on) Ui.Ink else Ui.Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/**
 * Tabs for the providers (Gemini, Groq, OpenRouter): one list or card per tab, so a list of models is never three lists stacked. [all]: a first tab, "All", for the whole list in
 * its real order. A provider with no key is dimmed; its tab still opens and says what is missing.
 */
@Composable
fun ProviderTabs(
    selected: com.kbhatiya999.jarvis.core.memory.Provider?, all: Boolean, hasKey: (com.kbhatiya999.jarvis.core.memory.Provider) -> Boolean,
    dot: (com.kbhatiya999.jarvis.core.memory.Provider) -> Color? = { null }, onSelect: (com.kbhatiya999.jarvis.core.memory.Provider?) -> Unit,
) {
    val tabs: List<com.kbhatiya999.jarvis.core.memory.Provider?> = (if (all) listOf(null) else emptyList()) + com.kbhatiya999.jarvis.core.memory.Provider.entries
    Row(Modifier.fillMaxWidth().background(Ui.Surface2, RoundedCornerShape(12.dp)).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        tabs.forEach { p ->
            val on = p == selected
            Box(
                Modifier.weight(if (p == null) 0.6f else 1f).heightIn(min = 40.dp).background(if (on) Ui.Accent else Color.Transparent, RoundedCornerShape(10.dp)).clickable { onSelect(p) }.padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    // A dot says how the provider's key is doing (green works, amber some models fail, red failing); no dot: no key, or not tested.
                    p?.let(dot)?.let { Box(Modifier.size(8.dp).background(it, CircleShape).border(1.dp, Ui.Ink.copy(alpha = 0.35f), CircleShape)) }
                    Text(
                        p?.label ?: "All", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                        color = when { on -> Ui.Ink; p != null && !hasKey(p) -> Ui.Muted.copy(alpha = 0.55f); else -> Ui.Muted },
                    )
                }
            }
        }
    }
}

/** A line of explanation under a control. */
@Composable
fun Hint(text: String, color: Color = Ui.Muted) = Text(text, color = color, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp))

/** A page: a back arrow, a title, and the content scrolling under them. Back (and the system back) calls [onBack]; a top-level page passes null and has no arrow. */
@Composable
fun Page(title: String, onBack: (() -> Unit)?, action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    if (onBack != null) BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) Box(Modifier.size(48.dp).clickable(onClick = onBack), contentAlignment = Alignment.Center) { Text("←", fontSize = 22.sp) } else Spacer(Modifier.size(16.dp))
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            action?.invoke()
        }
        HorizontalDivider(color = Ui.Line)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

// ---- the bottom bar: Chat, Today, Settings

private fun navIcon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
    PathParser().parsePathString(path).toNodes(), fill = null, stroke = SolidColor(Color.White), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
).build()

private val ChatIcon = navIcon("chat", "M4 5h16v11H9l-5 4z")
private val TodayIcon = navIcon("today", "M12 4a8 8 0 1 0 0.001 0zM12 8v4l3 2")
private val SettingsIcon = navIcon("settings", "M4 7h10M18 7h2M4 17h2M10 17h10M16 5a2 2 0 1 0 0.001 0zM8 15a2 2 0 1 0 0.001 0z")

/** Chat, Today and Settings. [selected] is "chat", "today" or "settings"; [onSelect] gets the one tapped. */
@Composable
fun BottomBar(selected: String, onSelect: (String) -> Unit) {
    Column {
        HorizontalDivider(color = Ui.Line)
        Row(Modifier.fillMaxWidth().background(Ui.Surface).navigationBarsPadding()) {
            listOf(Triple("chat", "Chat", ChatIcon), Triple("today", "Today", TodayIcon), Triple("settings", "Settings", SettingsIcon)).forEach { (id, label, icon) ->
                val on = id == selected
                Column(
                    Modifier.weight(1f).heightIn(min = 64.dp).clickable { onSelect(id) }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = if (on) Ui.Accent else Ui.Muted)
                    Text(label, color = if (on) Ui.Accent else Ui.Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}


/** The Gemini pages setup uses. */
enum class GeminiPage(val purpose: String) { CONNECTORS("Connectors"), SKILLS("Skills"), CHAT("A new chat") }

/** A link to a Gemini page, opening as the Google account whose email the person gave (the page it opens says which). */
@Composable
fun GeminiLink(page: GeminiPage, settings: com.kbhatiya999.jarvis.core.memory.MemorySettings, modifier: Modifier = Modifier) {
    settings.live()
    val who = settings.who()
    val url = when (page) {
        GeminiPage.CONNECTORS -> com.kbhatiya999.jarvis.core.memory.GeminiLinks.connectors(who)
        GeminiPage.SKILLS -> com.kbhatiya999.jarvis.core.memory.GeminiLinks.skills(who)
        GeminiPage.CHAT -> com.kbhatiya999.jarvis.core.memory.GeminiLinks.chat(who)
    }
    WebButton(WebSite.GEMINI, page.purpose + (who.email?.let { ", as $it" } ?: ""), url, modifier)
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
