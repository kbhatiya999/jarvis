package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import com.kbhatiya999.jarvis.core.stage.CoachStageEvent
import com.kbhatiya999.jarvis.core.stage.StageCue
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * 76/6.5 A short soft tone for a stage cue, made on the spot (no sound files). It only plays when [StageCue.sound] is true (the person turned stage sounds on, no call or voice session is going),
 * asks for audio focus through [AudioFocus] first, and gives it back at once.
 */
object StageSound {
    private const val RATE = 22050
    private val token = Any()

    private fun frequency(event: CoachStageEvent): Double = when (event) {
        CoachStageEvent.Wake -> 523.25
        CoachStageEvent.TaskDone -> 659.25
        CoachStageEvent.Urgent -> 392.0
        CoachStageEvent.FocusStart -> 440.0
        CoachStageEvent.CalmRecovery -> 329.63
        CoachStageEvent.Speak, CoachStageEvent.Tap -> 493.88
    }

    /** The samples of a tone: a sine with a quick fade in and a long fade out, quiet (peak 0.25). Pure, so it can be tested. */
    fun samples(freq: Double, ms: Int): ShortArray {
        val n = RATE * ms / 1000
        return ShortArray(n) { i ->
            val t = i.toDouble() / RATE
            val fadeIn = (i / (RATE * 0.01)).coerceAtMost(1.0)
            val fadeOut = ((n - i).toDouble() / n).coerceIn(0.0, 1.0)
            (sin(2 * PI * freq * t) * 0.25 * fadeIn * fadeOut * Short.MAX_VALUE).toInt().toShort()
        }
    }

    /** [bite] is the pack's own `.ogg` for this cue, played instead of the tone. */
    fun play(context: Context, cue: StageCue, bite: File? = null) {
        if (!cue.sound || CallPath.active) return
        if (AndroidPlatform.payment) return // 107/1.1 Payment mode: nothing is posted
        val app = context.applicationContext
        if (bite != null) { playBite(app, bite); return }
        val pcm = samples(frequency(cue.event), 220)
        Thread {
            try {
                AudioFocus.acquire(app, token)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(260)
                track.release()
            } catch (_: Exception) {
            } finally {
                AudioFocus.release(app, token)
            }
        }.apply { name = "jarvis-stage-sound"; start() }
    }

    private fun playBite(app: Context, bite: File) {
        val player = MediaPlayer()
        fun done() { player.release(); AudioFocus.release(app, player) }
        try {
            AudioFocus.acquire(app, player)
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            player.setDataSource(bite.path)
            player.setOnCompletionListener { done() }
            player.setOnErrorListener { _, _, _ -> done(); true }
            player.setOnPreparedListener { it.start() }
            player.prepareAsync()
        } catch (_: Exception) {
            done()
        }
    }
}
