package com.kbhatiya999.jarvis

import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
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
        SongsBlock()
        AppButton("Sources", ButtonKind.Text) { sources = true }
        AppButton("Packs and import", ButtonKind.Text) { vm.open("persona-plugins", "fan") }
    }
}

/** T125 Relax and Motivate folders, track list and Stop / Next / Play-Pause controls. Never autoplays. */
@Composable
private fun SongsBlock() {
    val context = LocalContext.current
    val look = LocalLook.current
    var mood by remember { mutableStateOf(SongLibrary.Mood.RELAX) }
    var refresh by remember { mutableStateOf(0) }
    val tracks = remember(mood, refresh) { SongLibrary.tracks(context, mood) }
    val hasFolder = remember(mood, refresh) { !SongLibrary.folderUri(context, mood).isNullOrBlank() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            SongLibrary.setFolder(context, mood, uri)
            refresh++
        }
    }
    Block("Songs") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SongLibrary.Mood.entries.forEach { m ->
                AppButton(m.label, if (m == mood) ButtonKind.Done else ButtonKind.Secondary) { mood = m }
            }
        }
        if (tracks.isEmpty()) {
            Text("No ${mood.label.lowercase()} songs yet. Pick a folder on this phone.", color = look.muted)
        } else {
            tracks.forEachIndexed { idx, track ->
                AppButton("▶ ${track.title}", ButtonKind.Secondary) {
                    SongPlaybackService.play(context, mood, idx)
                }
            }
            Text("Stops automatically after 30 minutes.", color = look.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Stop", ButtonKind.Text) { SongPlaybackService.stop(context) }
                AppButton("Next", ButtonKind.Secondary) { SongPlaybackService.next(context) }
                AppButton("Pause", ButtonKind.Secondary) { SongPlaybackService.pause(context) }
            }
        }
        AppButton(if (hasFolder) "Change ${mood.label} folder" else "Pick ${mood.label} folder", ButtonKind.Text) {
            picker.launch(null)
        }
    }
}
