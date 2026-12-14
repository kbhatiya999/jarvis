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
fun JarvisStrip(vm: JarvisViewModel, host: LivingHost) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val stamp = LocalDataStamp.current
    val wake = rememberWakeButton(vm)
    var skipped by rememberSaveable { mutableStateOf("") }
    var notThis by remember { mutableStateOf<ListRow?>(null) }
    var tick by remember { mutableStateOf(0) }
    val next = remember(stamp, skipped, tick) {
        val passed = skipped.split('|').toSet()
        host.reads.list(ListKind.NEXT_ACTIONS).sections.asSequence().flatMap { it.rows }.firstOrNull { it.actionable && it.id !in passed }
    }
    val shape = RoundedCornerShape(26.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(look.sheet.copy(alpha = 0.94f)).border(0.5.dp, look.line, shape).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open chat") { host.open(LivingRoute.Coach) }.padding(horizontal = 6.dp, vertical = 2.dp)) {
            val line = when {
                wake.awake -> "Listening. Tap the mic to stop."
                next == null -> "Nothing waiting. Tap to talk it through."
                else -> safe(next.title)
            }
            Text(line, style = LivingType.body.copy(fontWeight = FontWeight.Medium), color = look.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!wake.awake && !stealth) next?.detail?.takeIf { it.isNotBlank() }?.let { Text(it, style = LivingType.small, color = look.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (next != null) {
                LivingButton("Start", primary = true, tone = LivingTone.GO) { host.note(host.actions.move(next.id, "today")); tick++ }
                LivingButton("Not this") { notThis = next }
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(if (wake.awake) look.go else look.accent)
                    .clickable(role = Role.Button, onClickLabel = if (wake.awake) "Stop listening" else "Talk to Jarvis") { wake.onTap() }
                    .semantics { contentDescription = "Microphone" },
                contentAlignment = Alignment.Center,
            ) { MicGlyph(look.onAccent) }
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(Color(0x1FFFFFFF)).clickable(role = Role.Button, onClickLabel = "Quick capture") { host.capture() },
                contentAlignment = Alignment.Center,
            ) { Text("+", fontSize = 24.sp, color = look.text) }
        }
    }
    notThis?.let { row ->
        // whatever the owner picks, this item is not offered again until the app restarts
        NotThisSheet(row, host, onUpdated = { tick++ }, onClose = { skipped = "$skipped|${row.id}"; notThis = null })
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
