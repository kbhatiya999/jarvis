package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import com.kbhatiya999.jarvis.core.AudioIO
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Mic (via [MicHub]: 16 kHz, echo-cancelled) and speaker (24 kHz) for one voice session. While Jarvis speaks, whatever else is playing (music, a video, a podcast) is turned
 * down: the speaker asks for audio focus "may duck" when the first sound is queued and gives it back a moment after the last one has been heard, so the other audio returns to its
 * volume by itself. Every voice path (the chat, active mode, a talk Jarvis starts) plays through here, so all of them do it.
 */
class AndroidAudio(context: Context) : AudioIO {
    private val player = Player(context.applicationContext)
    private var listener: ((ByteArray) -> Unit)? = null

    @Synchronized
    override fun startCapture(onChunk: (ByteArray) -> Unit) {
        if (listener != null) return
        listener = onChunk.also { MicHub.add(it, echoCancel = true) }
    }

    @Synchronized
    override fun stopCapture() {
        listener?.let { MicHub.remove(it) }
        listener = null
    }

    override fun play(pcm: ByteArray) = player.play(pcm)
    override fun flush() = player.flush()
    override fun remainingMs(): Long = player.remainingMs()

    override fun shutdown() {
        stopCapture()
        player.release()
    }

    /** Streams PCM chunks to the speaker on its own thread. */
    private class Player(private val context: Context) {
        private val queue = LinkedBlockingQueue<ByteArray>()
        private var focus: AudioFocusRequest? = null
        /** When everything queued so far will have been heard (elapsed real time, ms): the end of the speech, however the chunks arrive. */
        @Volatile private var speechEndsAt = 0L
        private val enqueuedFrames = AtomicLong(0)
        @Volatile private var running = true
        private val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUT_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(
                AudioTrack.getMinBufferSize(OUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 4
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .apply { play() }

        private val thread = Thread {
            while (running) {
                val chunk = try { queue.poll(200, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { null }
                if (chunk != null && running) track.write(chunk, 0, chunk.size)
                else if (SystemClock.elapsedRealtime() > speechEndsAt + TAIL_MS) giveBackFocus()
            }
            giveBackFocus()
            // Released here, on the only thread that writes, so a write can't hit a dead track.
            try { track.stop() } catch (e: IllegalStateException) { }
            track.release()
        }.apply { name = "jarvis-speaker"; start() }

        fun play(pcm: ByteArray) {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            speechEndsAt = maxOf(speechEndsAt, now) + pcm.size / 2L * 1000 / OUT_RATE
            turnOthersDown()
            enqueuedFrames.addAndGet(pcm.size / 2L)
            queue.offer(pcm)
        }

        /** Other audio goes down while Jarvis speaks (the system lowers it; an app that handles focus itself does as it likes). Asked once per speech. */
        @Synchronized
        private fun turnOthersDown() {
            if (focus != null) return
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener { }
                .build()
            try { context.getSystemService(AudioManager::class.java).requestAudioFocus(request); focus = request } catch (e: RuntimeException) { }
        }

        @Synchronized
        private fun giveBackFocus() {
            val request = focus ?: return
            focus = null
            try { context.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(request) } catch (e: RuntimeException) { }
        }

        @Synchronized
        fun remainingMs(): Long {
            if (!running) return 0
            val played = track.playbackHeadPosition.toLong() and 0xffffffffL
            return maxOf(0L, (enqueuedFrames.get() - played) * 1000 / OUT_RATE)
        }

        @Synchronized
        fun flush() {
            if (!running) return
            speechEndsAt = SystemClock.elapsedRealtime()
            queue.clear()
            track.pause()
            track.flush()
            enqueuedFrames.set(0)
            track.play()
        }

        @Synchronized
        fun release() {
            running = false
            queue.clear()
        }
    }

    private companion object {
        const val OUT_RATE = 24000

        /** Other audio comes back this long after the last word has been heard, not in the middle of a pause between sentences. */
        const val TAIL_MS = 700L
    }
}
