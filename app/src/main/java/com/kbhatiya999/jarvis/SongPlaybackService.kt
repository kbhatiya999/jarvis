package com.kbhatiya999.jarvis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * T125 Media3 [MediaSessionService] for Relax & Motivate songs.
 * Plays with the screen off, pauses on calls/focus loss, stops when headphones are pulled out,
 * stops in Payment mode, and auto-stops after 30 minutes. Never starts by itself.
 */
class SongPlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var audioManager: AudioManager? = null
    private val main = Handler(Looper.getMainLooper())
    private val autoStop = Runnable { stopSelfWithReset() }
    private var noisyRegistered = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                stopSelfWithReset()
            }
        }
    }

    private val focusRequest: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> stopSelfWithReset()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> player?.pause()
                }
            }
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AudioManager::class.java)
        val p = ExoPlayer.Builder(this).build().apply {
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    SongPlaybackState.isPlaying = isPlaying
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    SongPlaybackState.currentTitle = mediaItem?.mediaMetadata?.title?.toString()
                }
            })
        }
        player = p
        session = MediaSession.Builder(this, p).build()
        if (!noisyRegistered) {
            registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            noisyRegistered = true
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (AndroidPlatform.paymentOn(this)) {
            stopSelfWithReset()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_PLAY -> {
                val moodName = intent.getStringExtra(EXTRA_MOOD)
                val mood = SongLibrary.Mood.entries.firstOrNull { it.name == moodName } ?: SongLibrary.Mood.RELAX
                val startIndex = intent.getIntExtra(EXTRA_INDEX, 0)
                val tracks = SongLibrary.tracks(this, mood)
                if (tracks.isEmpty()) {
                    stopSelfWithReset()
                    return START_NOT_STICKY
                }
                val items = tracks.map { t ->
                    MediaItem.Builder()
                        .setMediaId(t.id)
                        .setUri(t.uri)
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(t.title)
                                .setArtist("Jarvis · ${mood.label}")
                                .build(),
                        )
                        .build()
                }
                val safeIdx = startIndex.coerceIn(0, items.lastIndex)
                audioManager?.requestAudioFocus(focusRequest)
                player?.let {
                    it.setMediaItems(items, safeIdx, 0L)
                    it.prepare()
                    it.playWhenReady = true
                }
                SongPlaybackState.currentMood = mood
                SongPlaybackState.currentTitle = tracks[safeIdx].title
                main.removeCallbacks(autoStop)
                main.postDelayed(autoStop, MAX_DURATION_MS)
            }
            ACTION_PAUSE -> player?.pause()
            ACTION_RESUME -> {
                if (AndroidPlatform.paymentOn(this)) {
                    stopSelfWithReset()
                } else {
                    audioManager?.requestAudioFocus(focusRequest)
                    player?.play()
                }
            }
            ACTION_NEXT -> player?.seekToNextMediaItem()
            ACTION_STOP -> stopSelfWithReset()
        }
        return START_NOT_STICKY
    }

    private fun stopSelfWithReset() {
        main.removeCallbacks(autoStop)
        player?.stop()
        audioManager?.abandonAudioFocusRequest(focusRequest)
        SongPlaybackState.isPlaying = false
        SongPlaybackState.currentTitle = null
        stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacks(autoStop)
        if (noisyRegistered) {
            runCatching { unregisterReceiver(noisyReceiver) }
            noisyRegistered = false
        }
        audioManager?.abandonAudioFocusRequest(focusRequest)
        session?.release()
        session = null
        player?.release()
        player = null
        SongPlaybackState.isPlaying = false
        SongPlaybackState.currentTitle = null
        super.onDestroy()
    }

    companion object {
        const val MAX_DURATION_MS = 30L * 60L * 1000L
        private const val ACTION_PLAY = "com.kbhatiya999.jarvis.songs.PLAY"
        private const val ACTION_PAUSE = "com.kbhatiya999.jarvis.songs.PAUSE"
        private const val ACTION_RESUME = "com.kbhatiya999.jarvis.songs.RESUME"
        private const val ACTION_NEXT = "com.kbhatiya999.jarvis.songs.NEXT"
        private const val ACTION_STOP = "com.kbhatiya999.jarvis.songs.STOP"
        private const val EXTRA_MOOD = "mood"
        private const val EXTRA_INDEX = "index"

        fun play(context: Context, mood: SongLibrary.Mood, index: Int = 0) {
            if (AndroidPlatform.paymentOn(context)) return
            context.startForegroundService(Intent(context, SongPlaybackService::class.java).apply {
                action = ACTION_PLAY
                putExtra(EXTRA_MOOD, mood.name)
                putExtra(EXTRA_INDEX, index)
            })
        }

        fun pause(context: Context) {
            if (!SongPlaybackState.isPlaying) return
            context.startService(Intent(context, SongPlaybackService::class.java).apply { action = ACTION_PAUSE })
        }

        fun playMoodOrNotify(context: Context, mood: SongLibrary.Mood) {
            if (AndroidPlatform.paymentOn(context)) return
            val tracks = SongLibrary.tracks(context, mood)
            if (tracks.isEmpty()) {
                android.widget.Toast.makeText(
                    context,
                    "No ${mood.label.lowercase()} songs yet. Pick a folder in Fan corner.",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
                return
            }
            play(context, mood, 0)
        }

        fun resume(context: Context) {
            context.startService(Intent(context, SongPlaybackService::class.java).apply { action = ACTION_RESUME })
        }

        fun next(context: Context) {
            context.startService(Intent(context, SongPlaybackService::class.java).apply { action = ACTION_NEXT })
        }

        fun stop(context: Context) {
            context.startService(Intent(context, SongPlaybackService::class.java).apply { action = ACTION_STOP })
        }

        fun stopIfPaymentMode(context: Context) {
            if (AndroidPlatform.paymentOn(context) && (SongPlaybackState.isPlaying || SongPlaybackState.currentTitle != null)) {
                runCatching { stop(context) }
            }
        }
    }
}

/** Lightweight shared playback state observed by Compose screens. */
object SongPlaybackState {
    var currentMood: SongLibrary.Mood? = null
    var currentTitle: String? = null
    var isPlaying: Boolean = false
}
