package com.kbhatiya999.jarvis

import android.content.Context
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.KeptAudio
import com.kbhatiya999.jarvis.core.TalkAudio
import com.kbhatiya999.jarvis.core.TalkAudioFile
import com.kbhatiya999.jarvis.core.TalkAudioStore
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.Executors

/**
 * 16/3.2: talks' microphone audio as WAV files (16 kHz mono 16-bit PCM) in the app's private `files/talks/` folder. Writes run on one
 * background thread, so the microphone's thread never waits on the disk; the header's sizes are filled in when a file is closed.
 */
class AndroidTalkAudio(context: Context) : TalkAudioStore {
    private val dir = File(context.filesDir, "talks").apply { mkdirs() }
    private val disk = Executors.newSingleThreadExecutor { r -> Thread(r, "talk-audio").apply { isDaemon = true } }

    override fun open(name: String): TalkAudioFile? = if (!TalkAudio.keepRecordings) null else try { // 23/3.1: null = nothing is recorded
        val raf = RandomAccessFile(File(dir, name), "rw").apply { setLength(0); write(header(0)) }
        object : TalkAudioFile {
            private var data = 0L

            override fun write(pcm: ByteArray) {
                val copy = pcm.copyOf()
                disk.execute { try { raf.write(copy); data += copy.size } catch (e: Exception) { JarvisLog.w(TAG, "audio write failed: ${e.message}") } }
            }

            override fun close() {
                disk.execute {
                    try {
                        raf.seek(0)
                        raf.write(header(data))
                        raf.close()
                    } catch (e: Exception) {
                        JarvisLog.w(TAG, "audio close failed: ${e.message}")
                    }
                }
            }
        }
    } catch (e: Exception) {
        JarvisLog.w(TAG, "could not open $name: ${e.message}")
        null
    }

    override fun list(): List<KeptAudio> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".wav") }.orEmpty().map { KeptAudio(it.name, it.length(), it.lastModified()) }

    override fun delete(name: String) {
        disk.execute { File(dir, name).delete() }
    }

    override fun readBytes(name: String): ByteArray? =
        try {
            // Run on the same single-thread executor so any queued write()/close() finishes before reading.
            disk.submit<ByteArray?> { File(dir, name).takeIf { it.isFile }?.readBytes() }.get()
        } catch (e: Exception) {
            JarvisLog.w(TAG, "could not read $name: ${e.message}")
            null
        }

    private companion object {
        const val TAG = "TalkAudio"
        const val RATE = 16_000
        const val CHANNELS = 1
        const val BITS = 16

        /** The 44-byte WAV header for [data] bytes of PCM. */
        fun header(data: Long): ByteArray {
            val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt((36 + data).toInt()).put("WAVE".toByteArray())
            b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(CHANNELS.toShort()).putInt(RATE)
                .putInt(RATE * CHANNELS * BITS / 8).putShort((CHANNELS * BITS / 8).toShort()).putShort(BITS.toShort())
            b.put("data".toByteArray()).putInt(data.toInt())
            return b.array()
        }
    }
}
