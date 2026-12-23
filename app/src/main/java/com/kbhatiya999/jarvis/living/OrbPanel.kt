package com.kbhatiya999.jarvis.living

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.QuietMode
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.core.SettingsMerged
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.rememberActiveSwitch
import com.kbhatiya999.jarvis.rememberPermissionStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One choice of a row: its own list ([subs]) replaces the column; otherwise [act] runs. */
private class PanelChoice(val label: String, val on: Boolean = false, val subs: List<PanelChoice> = emptyList(), val act: () -> Unit = {})

/** One line of the vertical list: what it is, what it is set to now, and either choices or somewhere to go. */
private class PanelRow(val label: String, val value: String = "", val warn: Boolean = false, val choices: List<PanelChoice> = emptyList(), val go: (() -> Unit)? = null)

private val ROW = 44.dp
private val GAP = 4.dp

private fun hour(h: Int) = "%02d:00".format(h)

/**
 * 92/3.35 "Show all": everything the orb reaches, held open. A straight vertical list on the right, every row showing what it is set to;
 * the choices of the row under your thumb open on its left (touch or slide down the list). Changing a setting keeps the panel open, so
 * the new value is seen; going somewhere closes it. Tapping outside, Back or "Hide all" leaves. It removes nothing: the arc stays.
 */
@Composable
internal fun OrbPanel(
    vm: JarvisViewModel,
    host: LivingHost,
    sectors: List<ArcSector>,
    onPayment: () -> Unit,
    onClose: () -> Unit,
) {
    val look = LocalLook.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val shell = vm.jarvis.app.shell
    val choices = vm.jarvis.app.choices
    val active = vm.jarvis.active
    val listening = rememberActiveSwitch(vm)
    val (permissions, _) = rememberPermissionStatus()
    var changed by remember { mutableIntStateOf(0) } // the settings below are not observable: a change redraws the values
    var selected by remember { mutableStateOf("Quiet") }
    var deeper by remember { mutableStateOf<List<PanelChoice>?>(null) }
    BackHandler { if (deeper != null) deeper = null else onClose() }

    fun set(change: () -> Unit) { change(); changed++ }
    fun leave(go: () -> Unit) { onClose(); go() }
    changed // read, so the rows are rebuilt after a change

    fun arc(item: ArcItem): PanelChoice = PanelChoice(
        item.label,
        subs = if (item.subs.isEmpty()) emptyList() else listOf(PanelChoice("All ${item.label}") { leave(item.go) }) + item.subs.map(::arc),
    ) { leave(item.go) }

    val quietUntil = choices.quietUntil
    val quiet = quietUntil > System.currentTimeMillis()
    fun hush(q: Memory.QuietFor) = set { QuietMode.stopSounds(context, vm); shell.quietFor(q) }

    val ranges = active.quietRanges.ifEmpty { listOf(HourRange.NIGHT) }
    val range = ranges.first()
    fun quietRange(r: HourRange) = set { active.quietHours = true; active.quietRanges = listOf(r) + ranges.drop(1); shell.planNextWake() }
    val free = choices.freeFromHour

    // T84 six rows understood without opening them; everything else sits under More, nothing removed
    val rows = buildList {
        val folded = mutableListOf<PanelChoice>()
        fun more(row: PanelRow) {
            folded += PanelChoice(
                if (row.value.isEmpty()) row.label else "${row.label}: ${row.value}",
                subs = row.choices,
            ) { row.go?.invoke() }
        }
        add(PanelRow("Add") { leave { host.capture() } })
        add(PanelRow("Today") { leave { host.open(LivingRoute.Calendar) } })
        add(PanelRow("To do") { leave { host.open(LivingRoute.Engage) } })
        add(PanelRow("Ask") { leave { host.open(LivingRoute.Search) } })
        add(PanelRow(
            "Quiet", if (quiet) "till ${SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(quietUntil))}" else "Off", warn = quiet,
            choices = listOf(
                PanelChoice("1 hour") { hush(Memory.QuietFor.HOUR) },
                PanelChoice("Till 6 pm") { hush(Memory.QuietFor.EVENING) },
                PanelChoice("Till 7 am") { hush(Memory.QuietFor.TOMORROW) },
                PanelChoice("Off", on = !quiet) { set { shell.clearQuiet() } },
            ),
        ))
        add(PanelRow("Settings") { leave { vm.open("settings", null) } })
        sectors.forEach { s -> more(PanelRow(s.label, if (s.count > 0) "${s.count}" else "", warn = s.count > 0, choices = s.items.map(::arc))) }
        val modes = listOf(ListenMode.OFF to "Off", ListenMode.ACTIVE to "Active", ListenMode.HYPER to "Always listening")
        more(PanelRow("Listening", modes.first { it.first == listening.mode }.second,
            choices = modes.map { (m, l) -> PanelChoice(l, on = listening.mode == m) { set { listening.choose(m) } } }))
        more(PanelRow("Speak aloud", active.speakAloud.label.removeSuffix(" only"),
            choices = SettingsMerged.SpeakAloud.entries.map { s -> PanelChoice(s.label, on = active.speakAloud == s) { set { active.speakAloud = s } } }))
        more(PanelRow("Jarvis starts", active.pace.label,
            choices = SettingsMerged.Pace.entries.map { p -> PanelChoice(p.label, on = active.pace == p) { set { active.pace = p; shell.planNextWake() } } }))
        more(PanelRow(
            "My day", if (active.quietHours) HourRange.describe(ranges).removePrefix("quiet ") else "Any hour",
            choices = listOf(
                PanelChoice("Quiet from", subs = listOf(21, 22, 23, 0).map { h -> PanelChoice(hour(h), on = active.quietHours && range.from == h) { quietRange(HourRange(h, range.to)) } }),
                PanelChoice("Quiet until", subs = listOf(5, 6, 7, 8, 9).map { h -> PanelChoice(hour(h), on = active.quietHours && range.to == h) { quietRange(HourRange(range.from, h)) } }),
                PanelChoice("Free from", subs = listOf(0, 17, 18, 19, 20).map { h -> PanelChoice(if (h == 0) "Not set" else hour(h), on = free == h) { set { choices.freeFromHour = h } } }),
                PanelChoice("No quiet hours", on = !active.quietHours) { set { active.quietHours = false; shell.planNextWake() } },
            ),
        ))
        more(PanelRow("Stop everything") { leave(onPayment) })
        more(PanelRow(
            "Setup", if (permissions.missingCount > 0) "${permissions.missingCount} off" else "", warn = permissions.missingCount > 0,
            choices = listOfNotNull(
                PanelChoice("Permissions") { leave { vm.open("permissions", "settings") } },
                PanelChoice("All settings") { leave { vm.open("settings", null) } },
            ),
        ))
        add(PanelRow("More", choices = folded))
    }

    Box(
        Modifier.fillMaxSize().background(look.sheet.copy(alpha = 0.94f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Hide all") { onClose() },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp)) {
            // every row fits: on a short screen they get thinner rather than scroll, so sliding down the list only picks
            val listHeight = maxHeight - 60.dp
            val rowHeight = minOf(ROW, (listHeight - GAP * (rows.size - 1)) / rows.size)
            val step = with(density) { (rowHeight + GAP).toPx() }
            val top = listHeight - rowHeight * rows.size - GAP * (rows.size - 1)
            val now by rememberUpdatedState(rows)
            val listWidth = minOf(220.dp, maxWidth * 0.55f)

            Column(
                Modifier.align(Alignment.TopEnd).offset(y = top).width(listWidth)
                    .pointerInput(step) {
                        awaitEachGesture {
                            var y = awaitFirstDown().also { it.consume() }.position.y
                            fun at() = now.getOrNull((y / step).toInt().coerceIn(0, now.lastIndex))
                            fun pick() { at()?.let { if (it.label != selected) { selected = it.label; deeper = null } } }
                            pick()
                            while (true) {
                                val ch = awaitPointerEvent().changes.firstOrNull() ?: break
                                ch.consume()
                                if (!ch.pressed) { at()?.go?.invoke(); break }
                                y = ch.position.y
                                pick()
                            }
                        }
                    },
                verticalArrangement = Arrangement.spacedBy(GAP),
            ) {
                rows.forEach { row ->
                    val on = row.label == selected
                    val shape = RoundedCornerShape(12.dp)
                    Row(
                        Modifier.fillMaxWidth().height(rowHeight).clip(shape).background(if (on) look.accent.copy(alpha = 0.22f) else look.card)
                            .livingOutline(if (on) look.accent else look.line, shape).padding(horizontal = 12.dp)
                            .semantics(mergeDescendants = true) { onClick { selected = row.label; deeper = null; row.go?.invoke(); true } },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(row.label, style = LivingType.body, color = look.text, maxLines = 1)
                        Text(row.value, style = LivingType.small, color = if (row.warn) look.amber else look.muted, maxLines = 1)
                    }
                }
            }

            val index = rows.indexOfFirst { it.label == selected }
            val choices = deeper ?: rows.getOrNull(index)?.choices.orEmpty()
            if (choices.isNotEmpty()) {
                // level with the row they belong to, moved up as far as needed to stay on screen
                val wanted = top + (rowHeight + GAP) * index
                val height = 48.dp * (choices.size + if (deeper != null) 1 else 0)
                val y = minOf(wanted, listHeight - height).coerceAtLeast(0.dp)
                Column(
                    Modifier.align(Alignment.TopEnd).offset(x = -(listWidth + 10.dp), y = y)
                        .widthIn(max = maxWidth - listWidth - 10.dp).heightIn(max = listHeight - y).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(GAP),
                ) {
                    if (deeper != null) PanelChip("‹ Back", false) { deeper = null }
                    choices.forEach { c ->
                        PanelChip(c.label + if (c.subs.isNotEmpty()) " ›" else "", c.on) { if (c.subs.isNotEmpty()) deeper = c.subs else { c.act(); deeper = null } }
                    }
                }
            }

            OrbPanelSwitch("Hide all", Modifier.align(Alignment.BottomEnd), onClose)
        }
    }
}

@Composable
private fun PanelChip(label: String, on: Boolean, tap: () -> Unit) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(99.dp)
    Box(
        Modifier.heightIn(min = 44.dp).clip(shape).background(if (on) look.go else look.card).livingOutline(if (on) look.go else look.line, shape)
            .clickable { tap() }.padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = LivingType.body.copy(fontWeight = if (on) FontWeight.Medium else FontWeight.Normal), color = if (on) look.onGo else look.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** 92/3.35 The preview switch: under the orb to open the panel, in the panel to close it. */
@Composable
internal fun OrbPanelSwitch(label: String, modifier: Modifier = Modifier, tap: () -> Unit) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(99.dp)
    Box(
        modifier.heightIn(min = 44.dp).widthIn(min = 92.dp).clip(shape).background(look.card).livingOutline(look.line, shape).clickable { tap() }
            .semantics { contentDescription = "$label: everything the orb can do, and its settings" }.padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = LivingType.small, color = look.text, maxLines = 1)
    }
}
