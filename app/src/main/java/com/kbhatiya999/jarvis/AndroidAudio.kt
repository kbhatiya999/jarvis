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
 *
 * On the loudspeaker the mic would hear Jarvis and cut it off, so while the mic listens the phone is put on the call audio path ([CallPath]): the communication mode, and Jarvis's voice
 * played as voice-communication audio, which is what the echo canceller needs to subtract it. The path is closed when the mic stops and the last word has been heard.
 */
class AndroidAudio(private val context: Context) : AudioIO {
    private val player = Player(context.applicationContext)
    private var listener: ((ByteArray) -> Unit)? = null
    private var holdsPath = false

    @Synchronized
    override fun startCapture(onChunk: (ByteArray) -> Unit) {
        if (listener != null) return
        holdsPath = CallPath.open(context) // before the recorder is made: it is built for the mode the phone is in
        listener = onChunk.also { MicHub.add(it, echoCancel = true) }
    }

    @Synchronized
    override fun stopCapture() {
        listener?.let { MicHub.remove(it) }
        listener = null
        if (holdsPath) {
            holdsPath = false
            // Not in the middle of a sentence: the voice would jump to another output. When it has been heard, or at once if it is quiet.
            val app = context.applicationContext
            player.afterIdle { CallPath.close(app) }
        }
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
        /** Frames written to the current track. Only the speaker thread adds; a flush starts it again. */
        private val written = AtomicLong(0)
        @Volatile private var running = true
        /** The call path is on, so the next speech goes out as voice-communication audio (the echo canceller's reference, and the volume keys then set what you hear). */
        @Volatile private var wantVoice = false
        private var trackVoice = false
        /** Run on the speaker thread once nothing is playing (or when it stops). */
        @Volatile private var idleAction: (() -> Unit)? = null
        private var track = build(voice = false)

        private fun build(voice: Boolean): AudioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(if (voice) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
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
                if (chunk != null && running) {
                    retune()
                    track.write(chunk, 0, chunk.size)
                    written.addAndGet(chunk.size / 2L)
                } else if (SystemClock.elapsedRealtime() > speechEndsAt + TAIL_MS) {
                    giveBackFocus()
                    runIdleAction()
                }
            }
            giveBackFocus()
            runIdleAction()
            // Released here, on the only thread that writes, so a write can't hit a dead track.
            try { track.stop() } catch (e: IllegalStateException) { }
            track.release()
        }.apply { name = "jarvis-speaker"; start() }

        private fun runIdleAction() {
            val action = idleAction ?: return
            idleAction = null
            action()
        }

        /** Runs [action] when nothing is playing any more (on the speaker thread, so within a moment if it is quiet already). */
        fun afterIdle(action: () -> Unit) {
            idleAction = action
            if (!running) runIdleAction()
        }

        /**
         * Moves the voice to a track of the other kind when the call path has turned on or off. Only between speeches: a sentence is never moved to another output in the middle. Called by
         * the speaker thread, the only one that replaces the track, before it writes a chunk.
         */
        private fun retune() {
            val want = wantVoice
            if (want == trackVoice) return
            val played = track.playbackHeadPosition.toLong() and 0xffffffffL
            if (played < written.get()) return // still playing the last speech: the next one
            synchronized(this) {
                val old = track
                track = build(want)
                trackVoice = want
                enqueuedFrames.addAndGet(-written.get()) // what is left is what has not been written yet
                written.set(0)
                try { old.stop() } catch (e: IllegalStateException) { }
                old.release()
            }
        }

        fun play(pcm: ByteArray) {
            if (!running) return
            wantVoice = CallPath.active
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
            written.set(0)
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
