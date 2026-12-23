package com.kbhatiya999.jarvis.living

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.JarvisViewModel

/**
 * T127 Everything: one plain page reached from the bar's Everything button.
 * Six everyday rows first (ADR-038: "My day" everywhere, never mixed with "Today"),
 * then an "Also" section keeping Add note, Ask, Hand over, Payment mode, Fan corner
 * and Sources reachable in two taps without deleting ThumbOrb or LivingSettingsSheet.
 */
@Composable
internal fun OrbPanel(
    vm: JarvisViewModel,
    host: LivingHost,
    sectors: List<ArcSector>,
    onPayment: () -> Unit,
    onClose: () -> Unit,
    onSources: () -> Unit = {},
    paymentOn: Boolean = false,
) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val trayCount = remember(stamp) { host.reads.inboxCount() }
    BackHandler { onClose() }

    fun leave(go: () -> Unit) { onClose(); go() }

    Box(
        Modifier.fillMaxSize().background(look.sheet)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("You opened Everything", style = LivingType.small, color = look.muted, modifier = Modifier.weight(1f))
                ListeningWord(vm)
            }
            Text(
                "Where to?",
                fontFamily = FontFamily.Serif,
                fontSize = 32.sp,
                lineHeight = 38.sp,
                color = look.text,
                modifier = Modifier.padding(top = 8.dp, bottom = 18.dp),
            )

            EverythingRow("My day", "what is set and what is due") {
                leave { Redraw.shape = Redraw.Shape.Day; host.open(LivingRoute.Home) }
            }
            EverythingRow("To do", "by where you are") {
                leave { host.open(LivingRoute.Engage) }
            }
            EverythingRow("Coming up", "the next weeks") {
                leave { host.open(LivingRoute.Calendar) }
            }
            EverythingRow("Working on", "bigger things") {
                leave { host.open(LivingRoute.Para) }
            }
            val trayHint = when {
                trayCount == 0 -> "nothing to sort"
                trayCount == 1 -> "1 note"
                else -> "$trayCount notes"
            }
            EverythingRow("To sort", trayHint) {
                leave { host.open(LivingRoute.InTray) }
            }
            EverythingRow("Settings", "quiet, voice, your data") {
                leave { vm.open("settings", null) }
            }

            Spacer(Modifier.height(22.dp))
            Text("Also", style = LivingType.small, color = look.muted, modifier = Modifier.padding(bottom = 6.dp))

            EverythingRow("Add note", "capture a thought or task") {
                leave { host.capture() }
            }
            EverythingRow("Ask", "search notes, tasks and archive") {
                leave { host.open(LivingRoute.Search) }
            }
            EverythingRow("Hand over", "review and send to Gemini") {
                leave { host.open(LivingRoute.Handover) }
            }
            EverythingRow("Payment mode", if (paymentOn) "on — Jarvis is paused" else "pause for banking or paying") {
                leave { onPayment() }
            }
            EverythingRow("Fan corner", "clips, songs and persona extras") {
                leave { vm.open("fan", null) }
            }
            EverythingRow("Sources", "credits and licences") {
                leave { onSources() }
            }
            if (sectors.isNotEmpty()) {
                EverythingRow("Weekly look-back", "check open loops") {
                    leave { host.open(LivingRoute.Review) }
                }
            }

            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                LivingCompactButton("\u2039 Back") { onClose() }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun EverythingRow(title: String, hint: String, onClick: () -> Unit) {
    val look = LocalLook.current
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = look.line)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 58.dp)
                .clickable(role = Role.Button) { onClick() }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = LivingType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.Normal), color = look.text, maxLines = 1)
                if (hint.isNotEmpty()) {
                    Text(hint, style = LivingType.small, color = look.muted, maxLines = 1)
                }
            }
            Text("\u203a", fontSize = 22.sp, color = look.muted, modifier = Modifier.padding(start = 12.dp))
        }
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
