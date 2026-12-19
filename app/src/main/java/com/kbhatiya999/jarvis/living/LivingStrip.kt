package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.kbhatiya999.jarvis.core.memory.DayClash
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.rememberWakeButton

/*
 * 86/2.3 The Jarvis strip (docs/ui-design/requirements.md section 3): row 1 says the one next action and opens Chat, row 2 holds
 * Start, Not this, the mic and quick capture. It is on every screen, and the mic never leaves it.
 */
@Composable
/** [captureOnly]: 87/1.2 while clarifying or reviewing there is no Start or Not this, only the mic and capture. */
fun JarvisStrip(vm: JarvisViewModel, host: LivingHost, captureOnly: Boolean = false) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val stamp = LocalDataStamp.current
    val wake = rememberWakeButton(vm)
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("strip", android.content.Context.MODE_PRIVATE) }
    val calendar = java.util.Calendar.getInstance()
    val today = "%04d-%02d-%02d".format(calendar.get(java.util.Calendar.YEAR), calendar.get(java.util.Calendar.MONTH) + 1, calendar.get(java.util.Calendar.DAY_OF_MONTH))
    val day = remember(stamp, today) { host.reads.calendarDay(today) }
    // the day's line, once: gone after the first tap on the strip
    var morning by remember { mutableStateOf(prefs.getString("morning", "") != today) }
    val nowMin = calendar.get(java.util.Calendar.HOUR_OF_DAY) * 60 + calendar.get(java.util.Calendar.MINUTE)
    fun minuteOf(ms: Long) = java.util.Calendar.getInstance().apply { timeInMillis = ms }.let { it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE) }
    val clash = DayClash.warning(
        nowMin,
        day.appointments.map { DayClash.Fixed(safe(it.title), it.startMin, it.endMin, it.leaveMin ?: it.startMin) },
        // a date-only item sits at midnight or the day's last minute: it has no time of its own
        (day.dueTasks + day.hardDeadlines).map { DayClash.Due(safe(it.title), minuteOf(it.dueMs)) }.filter { it.at in 1..1438 },
    )
    var skipped by rememberSaveable { mutableStateOf("") }
    var notThis by remember { mutableStateOf<ListRow?>(null) }
    var tick by remember { mutableStateOf(0) }
    // the context the item sits under in Next actions: why it can be done here
    fun contextOf(id: String): String? = host.reads.list(ListKind.NEXT_ACTIONS).sections.firstOrNull { s -> s.rows.any { it.id == id } }?.title?.uppercase()
    val next = remember(stamp, skipped, tick) {
        val passed = skipped.split('|').toSet()
        host.reads.list(ListKind.NEXT_ACTIONS).sections.asSequence().flatMap { it.rows }.firstOrNull { it.actionable && it.id !in passed }
    }
    val shape = RoundedCornerShape(14.dp) // 89/1.3 a bordered Monolith panel
    Column(
        Modifier.fillMaxWidth().clip(shape).background(look.card).border(1.dp, look.line, shape).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open chat") {
            prefs.edit().putString("morning", today).apply()
            morning = false
            host.open(LivingRoute.Coach)
        }.padding(horizontal = 6.dp, vertical = 2.dp)) {
            val line = when {
                wake.awake -> "Listening. Tap the mic to stop."
                captureOnly -> "Capture a thought or talk to Jarvis"
                next == null -> "Nothing waiting. Tap to talk it through."
                else -> safe(next.title)
            }
            if (!wake.awake && !captureOnly && next != null) Text("NEXT ACTION" + (contextOf(next.id)?.let { " · $it" } ?: ""), style = LivingType.small, color = look.muted)
            // 89/1.3 the coach's line with a live green dot
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(look.go))
                Text(line, style = LivingType.body.copy(fontWeight = FontWeight.Medium), color = look.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val second = when {
                wake.awake || captureOnly -> null
                clash != null -> clash
                morning -> "Today: ${day.appointments.size} fixed, ${day.dueTasks.size + day.hardDeadlines.size} due, ${day.missedHardDeadlines.size} overdue."
                stealth -> null
                else -> next?.detail?.takeIf { it.isNotBlank() }
            }
            second?.let { Text(it, style = LivingType.small, color = look.muted, maxLines = if (clash != null) 2 else 1, overflow = TextOverflow.Ellipsis) }
        }
        // 90/3.1 Jarvis offers the zoom that fits the moment; one tap opens it, Not now hides it for the day
        val offer = viewOffer(calendar)
        var offerGone by remember(today, offer) { mutableStateOf(offer == null || prefs.getBoolean("offer_${today}_${offer.second}", false)) }
        if (offer != null && !offerGone && !wake.awake && !captureOnly) {
            fun gone() { prefs.edit().putBoolean("offer_${today}_${offer.second}", true).apply(); offerGone = true }
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(offer.first, style = LivingType.small, color = look.muted, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                LivingCompactButton("Show ${offer.second.lowercase()}", highlighted = true) { gone(); vm.showPage(com.kbhatiya999.jarvis.core.Screens.CALENDAR, offer.second) }
                LivingCompactButton("Not now") { gone() }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (next != null && !captureOnly) {
                LivingButton("Start", primary = true, tone = LivingTone.GO, icon = "▶") { host.note(host.actions.move(next.id, "today")); tick++ }
                LivingButton("Not this") { notThis = next }
            }
            Spacer(Modifier.weight(1f))
            Box(
                // 89/1.3 the mic: a gold ring, filled green while listening
                Modifier.size(48.dp).clip(CircleShape).background(if (wake.awake) look.go else look.accent.copy(alpha = 0.16f)).border(2.dp, if (wake.awake) look.go else look.accent, CircleShape)
                    .clickable(role = Role.Button, onClickLabel = if (wake.awake) "Stop listening" else "Talk to Jarvis") { wake.onTap() }
                    .semantics { contentDescription = "Microphone" },
                contentAlignment = Alignment.Center,
            ) { MicGlyph(if (wake.awake) look.onGo else look.accent) }
            Box(
                Modifier.size(40.dp).clip(CircleShape).border(1.dp, look.line, CircleShape).clickable(role = Role.Button, onClickLabel = "Quick capture") { host.capture() },
                contentAlignment = Alignment.Center,
            ) { Text("+", fontSize = 24.sp, color = look.text) }
        }
    }
    notThis?.let { row ->
        // whatever the owner picks, this item is not offered again until the app restarts
        val passes = prefs.getInt("not_${row.id}", 0) + 1
        LaunchedEffect(row.id) { if (passes >= 3) host.beat("No shame. Shrink it, move it, or say what is in the way.") }
        NotThisSheet(row, host, onUpdated = { tick++ }, onClose = { prefs.edit().putInt("not_${row.id}", passes).apply(); skipped = "$skipped|${row.id}"; notThis = null }, stuck = passes >= 3)
    }
}

/** 90/3.1 The calendar zoom worth offering now, as the line and the page: the week from Sunday 5 pm to Monday noon, the month on its last two days and its first. */
internal fun viewOffer(now: java.util.Calendar): Pair<String, String>? {
    val dow = now.get(java.util.Calendar.DAY_OF_WEEK)
    val hour = now.get(java.util.Calendar.HOUR_OF_DAY)
    val dom = now.get(java.util.Calendar.DAY_OF_MONTH)
    val last = now.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
    return when {
        (dow == java.util.Calendar.SUNDAY && hour >= 17) || (dow == java.util.Calendar.MONDAY && hour < 12) -> "A new week. Look at it whole?" to "Week"
        dom >= last - 1 || dom == 1 -> "The month is turning. See the month?" to "Month"
        else -> null
    }
}

@Composable
private fun MicGlyph(color: Color) = androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
    val w = size.width
    val h = size.height
    val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.36f, h * 0.08f), androidx.compose.ui.geometry.Size(w * 0.28f, h * 0.50f), androidx.compose.ui.geometry.CornerRadius(w * 0.14f), style = stroke)
    drawArc(color, 0f, 180f, false, androidx.compose.ui.geometry.Offset(w * 0.22f, h * 0.22f), androidx.compose.ui.geometry.Size(w * 0.56f, h * 0.52f), style = stroke)
    drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.74f), androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.92f), stroke.width, stroke.cap)
}
