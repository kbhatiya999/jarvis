package com.kbhatiya999.jarvis

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.kbhatiya999.jarvis.core.persona.pack.WebVtt
import com.kbhatiya999.jarvis.living.LivingButton
import com.kbhatiya999.jarvis.living.LivingButtons
import com.kbhatiya999.jarvis.living.LivingLook
import com.kbhatiya999.jarvis.living.LivingType
import com.kbhatiya999.jarvis.living.LocalLook
import kotlinx.coroutines.delay
import java.io.File

/**
 * T124 Full-screen clip view (ADR-032, ADR-034, ADR-035, ADR-036).
 * Plays once through via ExoPlayer, muted with optional WebVTT captions until tapped (unless the person turned sound on
 * and the phone is not silent/in-call/DND/quiet). Offers Not today, Again, Close, and source attribution.
 */
class ClipViewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val captionsPath = intent.getStringExtra(EXTRA_CAPTIONS)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Clip" }
        val credit = intent.getStringExtra(EXTRA_CREDIT).orEmpty()
        val license = intent.getStringExtra(EXTRA_LICENSE).orEmpty()
        val sourceUrl = intent.getStringExtra(EXTRA_SOURCE_URL).orEmpty()
        val closeLabel = intent.getStringExtra(EXTRA_CLOSE_LABEL).orEmpty().ifBlank { "Close" }
        val isSurprise = intent.getBooleanExtra(EXTRA_SURPRISE, false)
        val initialSound = FanExtras.startWithSound(this)

        setContent {
            val look = LivingLook.plain(dark = true)
            androidx.compose.runtime.CompositionLocalProvider(LocalLook provides look) {
                ClipScreen(
                    path = path,
                    captionsPath = captionsPath,
                    title = title,
                    credit = credit,
                    license = license,
                    sourceUrl = sourceUrl,
                    closeLabel = closeLabel,
                    isSurprise = isSurprise,
                    initialSound = initialSound,
                    onClose = { finish() },
                )
            }
        }
    }

    companion object {
        private const val EXTRA_PATH = "path"
        private const val EXTRA_CAPTIONS = "captions"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_CREDIT = "credit"
        private const val EXTRA_LICENSE = "license"
        private const val EXTRA_SOURCE_URL = "source_url"
        private const val EXTRA_CLOSE_LABEL = "close_label"
        private const val EXTRA_SURPRISE = "surprise"

        fun intent(
            context: Context,
            clipPath: String,
            captionsPath: String? = null,
            title: String,
            credit: String = "",
            license: String = "",
            sourceUrl: String = "",
            closeLabel: String = "Close",
            surprise: Boolean = false,
        ): Intent = Intent(context, ClipViewActivity::class.java).apply {
            putExtra(EXTRA_PATH, clipPath)
            putExtra(EXTRA_CAPTIONS, captionsPath)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_CREDIT, credit)
            putExtra(EXTRA_LICENSE, license)
            putExtra(EXTRA_SOURCE_URL, sourceUrl)
            putExtra(EXTRA_CLOSE_LABEL, closeLabel)
            putExtra(EXTRA_SURPRISE, surprise)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

@Composable
private fun ClipScreen(
    path: String,
    captionsPath: String?,
    title: String,
    credit: String,
    license: String,
    sourceUrl: String,
    closeLabel: String,
    isSurprise: Boolean,
    initialSound: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val look = LocalLook.current
    val file = remember(path) { File(path) }
    val exists = remember(path) { file.isFile && file.length() > 0 }
    val cues = remember(captionsPath) {
        if (captionsPath.isNullOrBlank()) emptyList()
        else runCatching { WebVtt.parse(File(captionsPath).readText()) }.getOrDefault(emptyList())
    }
    var soundOn by remember { mutableStateOf(initialSound) }
    var caption by remember { mutableStateOf<String?>(null) }

    val audioManager = remember { context.getSystemService(AudioManager::class.java) }
    var playerRef by remember { mutableStateOf<ExoPlayer?>(null) }

    val focusRequest = remember {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    playerRef?.pause()
                }
            }
            .build()
    }

    if (exists) {
        val player = remember(path) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                repeatMode = Player.REPEAT_MODE_OFF
                volume = if (initialSound) 1f else 0f
                prepare()
                playWhenReady = true
            }
        }
        playerRef = player

        LaunchedEffect(soundOn) {
            player.volume = if (soundOn) 1f else 0f
            if (soundOn) {
                audioManager?.requestAudioFocus(focusRequest)
            } else {
                audioManager?.abandonAudioFocusRequest(focusRequest)
            }
        }

        LaunchedEffect(player, cues) {
            if (cues.isNotEmpty()) {
                while (true) {
                    caption = WebVtt.activeAt(cues, player.currentPosition)
                    delay(250)
                }
            }
        }

        DisposableEffect(player) {
            onDispose {
                audioManager?.abandonAudioFocusRequest(focusRequest)
                player.release()
                playerRef = null
            }
        }

        Column(Modifier.fillMaxSize().background(look.bg)) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { soundOn = !soundOn },
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            this.player = player
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(look.card.copy(alpha = 0.85f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        if (soundOn) "Sound on · tap to mute" else "Muted · tap for sound",
                        style = LivingType.small,
                        color = look.text,
                    )
                }
                if (!caption.isNullOrBlank()) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(look.bg.copy(alpha = 0.82f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(caption!!, style = LivingType.body, color = look.text)
                    }
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(look.card)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, style = LivingType.title, color = look.text)
                val meta = buildString {
                    append("Clip from your files")
                    if (credit.isNotBlank()) append(" · $credit")
                    if (license.isNotBlank()) append(" ($license)")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(meta, style = LivingType.small, color = look.muted)
                    if (sourceUrl.startsWith("https://") || sourceUrl.startsWith("http://")) {
                        Text(
                            "Source ›",
                            style = LivingType.small,
                            color = look.accent,
                            modifier = Modifier.clickable(role = Role.Button) {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sourceUrl))) }
                            },
                        )
                    }
                }
                LivingButtons {
                    if (isSurprise) {
                        LivingButton("Not today") {
                            FanExtras.setNotToday(context)
                            onClose()
                        }
                    }
                    LivingButton("Again") {
                        player.seekTo(0)
                        player.playWhenReady = true
                    }
                    LivingButton(closeLabel, primary = true) { onClose() }
                }
            }
        }
    } else {
        Column(
            Modifier.fillMaxSize().background(look.bg).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = LivingType.title, color = look.text)
            Text("This clip file could not be opened.", style = LivingType.body, color = look.muted)
            LivingButtons { LivingButton("Close", primary = true) { onClose() } }
        }
    }
}
