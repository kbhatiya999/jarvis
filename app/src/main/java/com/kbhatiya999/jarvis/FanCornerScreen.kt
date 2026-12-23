package com.kbhatiya999.jarvis

import android.media.MediaPlayer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose
import com.kbhatiya999.jarvis.living.LocalLook
import com.kbhatiya999.jarvis.living.SourcesPane
import com.kbhatiya999.jarvis.persona.PersonaPackStore
import com.kbhatiya999.jarvis.persona.PersonaPacks
import java.io.File

/** T116 The Fan corner: the pack's pictures, sounds and sources in one place. Packs and import stay on their own screen, reached from here. */
@Composable
fun FanCornerScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val look = LocalLook.current
    val plugin = vm.jarvis.app.choices.live().activePersonaPlugin()
    var sources by remember { mutableStateOf(false) }
    val player = remember { MediaPlayer() }
    DisposableEffect(Unit) { onDispose { player.release() } }
    if (sources) {
        SourcesPane(plugin.id) { sources = false }
        return
    }
    val store = remember { PersonaPackStore(context) }
    val sounds: List<File> = remember(plugin.id) {
        val dir = store.dir(plugin.id)
        if (dir == null) emptyList() else store.manifest(plugin.id)?.audio.orEmpty().map { File(dir, it.file) }.filter { it.isFile }
    }
    val still = remember(plugin.id) { PersonaPacks.art(context, plugin.id, PersonaGifPurpose.RANDOM_STAGE.key)?.still }
    Page("Fan corner", onBack = { vm.closeScreen() }) {
        Block(plugin.displayName) {
            if (still != null) Box(Modifier.fillMaxWidth().height(360.dp)) { StageArt(still, null, moving = false, loop = false, fade = false, description = plugin.displayName) }
            else Text("This pack has no picture yet.", color = look.muted)
            AppButton("Fill the screen", ButtonKind.Done) {
                context.startActivity(FullScreenPersonaAlertActivity.intent(context, PersonaGifPurpose.RANDOM_STAGE, plugin.displayName, ""))
            }
        }
        if (sounds.isNotEmpty()) Block("Sounds") {
            sounds.forEachIndexed { i, file ->
                AppButton("Play sound ${i + 1}", ButtonKind.Secondary) {
                    runCatching { player.reset(); player.setDataSource(file.path); player.prepare(); player.start() }
                }
            }
        }
        AppButton("Sources", ButtonKind.Text) { sources = true }
        AppButton("Packs and import", ButtonKind.Text) { vm.open("persona-plugins", "fan") }
    }
}
