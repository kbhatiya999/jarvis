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
    val packDir = remember(plugin.id) { store.dir(plugin.id) }
    val manifest = remember(plugin.id) { store.manifest(plugin.id) }
    val sounds: List<File> = remember(plugin.id) {
        if (packDir == null) emptyList() else manifest?.audio.orEmpty().map { File(packDir, it.file) }.filter { it.isFile }
    }
    val clips = remember(plugin.id) {
        if (packDir == null) emptyList() else manifest?.clips.orEmpty().filter { it.file.endsWith(".mp4", ignoreCase = true) && File(packDir, it.file).isFile }
    }
    var clipsWithSound by remember { mutableStateOf(FanExtras.clipsWithSound(context)) }
    val still = remember(plugin.id) { PersonaPacks.art(context, plugin.id, PersonaGifPurpose.RANDOM_STAGE.key)?.still }
    Page("Fan corner", onBack = { vm.closeScreen() }) {
        Block(plugin.displayName) {
            if (still != null) Box(Modifier.fillMaxWidth().height(360.dp)) { StageArt(still, null, moving = false, loop = false, fade = false, description = plugin.displayName) }
            else Text("This pack has no picture yet.", color = look.muted)
            AppButton("Fill the screen", ButtonKind.Done) {
                context.startActivity(FullScreenPersonaAlertActivity.intent(context, PersonaGifPurpose.RANDOM_STAGE, plugin.displayName, ""))
            }
        }
        if (clips.isNotEmpty()) Block("Clips") {
            PrefSwitch("Clips start with sound", "Silent when the phone is silent, in calls or at night", clipsWithSound) {
                clipsWithSound = it
                FanExtras.setClipsWithSound(context, it)
            }
            clips.forEachIndexed { i, clip ->
                val clipFile = File(packDir!!, clip.file)
                val capFile = clip.captions?.let { File(packDir, it) }?.takeIf { it.isFile }
                AppButton("Play clip ${i + 1}", ButtonKind.Secondary) {
                    context.startActivity(
                        ClipViewActivity.intent(
                            context = context,
                            clipPath = clipFile.path,
                            captionsPath = capFile?.path,
                            title = plugin.displayName,
                            credit = clip.credit,
                            license = clip.license,
                            sourceUrl = clip.sourceUrl,
                            closeLabel = "Close",
                            surprise = false,
                        ),
                    )
                }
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
