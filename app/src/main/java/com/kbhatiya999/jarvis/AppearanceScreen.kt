package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.theme.ThemeResult
import com.kbhatiya999.jarvis.core.theme.ThemeSpec
import com.kbhatiya999.jarvis.core.theme.Themes

/** The row on Settings: the theme in use, in a few words. */
internal fun themeSummary(): String = if (ThemeStore.selectedId == Themes.SYSTEM) "Matches the phone (${ThemeStore.current.name})" else ThemeStore.current.name

/**
 * Appearance: the theme. White is the default. Each theme is a card with its colours; one tap uses it. "Match the phone" is light by day and dark at night. Below, a person makes their own: copy
 * the current theme as text, change the colours in any editor, paste it back. A fork or port can also ship themes in `assets/themes` (one `.json` file each); they are listed here too.
 */
@Composable
fun AppearanceScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val selected = ThemeStore.selectedId
    val custom = ThemeStore.custom
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    Page("Appearance", onBack = { vm.closeScreen() }) {
        // 76/6.3 and 6.5: how much the persona stage moves, and whether it may make sounds (both calm by default)
        val stageSettings = vm.jarvis.memory.settings.live()
        Block("Stage") {
            Text("Motion")
            PrefChoice(listOf(com.kbhatiya999.jarvis.core.stage.MotionTier.FULL to "Full", com.kbhatiya999.jarvis.core.stage.MotionTier.REDUCED to "Reduced", com.kbhatiya999.jarvis.core.stage.MotionTier.STILL to "Still"), stageSettings.stageMotion) { stageSettings.stageMotion = it }
            Hint("Reduced is one short pulse. The phone's Remove animations setting and Battery Saver always make it Still.")
            PrefSwitch("Stage sounds", if (stageSettings.stageSound) "Short sounds on stage cues; never during a call or a voice session" else "Off", stageSettings.stageSound) { stageSettings.stageSound = it }
            PrefSwitch("Ambient motion", if (stageSettings.stageAmbient) "The persona keeps moving gently" else "Off: the persona moves only on a cue", stageSettings.stageAmbient, last = true) { stageSettings.stageAmbient = it }
        }
        // 84/1.1 the living world UI (preview until the switch-over) and how long a workspace switch shows the persona
        Block("New interface") {
            PrefSwitch("Living world", if (stageSettings.livingUi) "The work layer over the persona's world" else "Off: the classic screens", stageSettings.livingUi) { stageSettings.livingUi = it; vm.go(null) }
            Text("Reveal on a workspace switch")
            PrefChoice(listOf("quick" to "Quick", "peek" to "Peek", "linger" to "Linger"), stageSettings.revealSpeed) { stageSettings.revealSpeed = it }
            Hint("Opening the app, Done and Peek always show the persona for a moment. Tap the screen to skip. Stealth never opens the work layer.")
        }
        Block("Theme") {
            ThemeCard("Match the phone", "Light by day, dark at night", listOf(Themes.LIGHT, Themes.DARK), selected == Themes.SYSTEM, null) { ThemeStore.select(Themes.SYSTEM) }
            ThemeStore.available.forEach { t ->
                val own = custom.any { it.id == t.id }
                val where = if (t in Themes.builtIn) "built in" else if (own) "yours" else "shipped with this app"
                BlockDivider()
                ThemeCard(t.name, (if (t.dark) "Dark" else "Light") + " · " + where, listOf(t), selected == t.id, if (own) ({ ThemeStore.removeCustom(t.id) }) else null) { ThemeStore.select(t.id) }
            }
        }

        Block("Make your own") {
            Hint("A theme is a little text: a name, a base (light or dark) and the colours you want to change, like #E4572E. Copy the current theme to see every colour you can set, change what you like in any editor, copy it, and paste it here.")
            AppButton("Copy the current theme as text", ButtonKind.Secondary) {
                copyText(context, ThemeStore.current.toJson(asTemplate = true))
                failed = false
                message = "Copied. Change the name and the colours, then paste it back here."
            }
            AppButton("Paste a theme from the clipboard", ButtonKind.Done) {
                val text = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                when (val r = if (text.isEmpty()) ThemeResult.Failed("The clipboard is empty. Copy a theme first.") else ThemeStore.addCustom(text)) {
                    is ThemeResult.Ok -> { failed = false; message = "“${r.theme.name}” is added and in use." }
                    is ThemeResult.Failed -> { failed = true; message = r.message }
                }
            }
            message?.let { Hint(it, if (failed) Ui.Bad else Ui.Muted) }
        }
    }
}

/** One theme: its name, what it is, a few of its colours, and (for one the person pasted in) a way to remove it. */
@Composable
private fun ThemeCard(title: String, note: String, themes: List<ThemeSpec>, on: Boolean, remove: (() -> Unit)?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(note, color = Ui.Muted, fontSize = 13.sp)
            }
            if (on) Chip("In use", ChipKind.Ok)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            themes.forEach { t -> listOf("background", "surface", "accent", "secondary", "text").forEach { token -> Swatch(Color(t.color(token))) } }
        }
        if (remove != null) AppButton("Remove", ButtonKind.Text) { remove() }
    }
}

/** A round dot of a colour, set in a ring so a white or pale one still shows on a card. */
@Composable
private fun Swatch(color: Color) {
    Box(Modifier.size(30.dp).background(Ui.Line, CircleShape), contentAlignment = Alignment.Center) { Box(Modifier.size(26.dp).background(color, CircleShape)) }
}
