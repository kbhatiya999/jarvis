package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.kbhatiya999.jarvis.core.JarvisLog

/**
 * 57/1.1 Single shared Android audio-focus coordinator for [ActiveModeService] sessions and [AndroidAudio]
 * playback bursts so duplicate `AudioFocusRequest`s never fight each other.
 */
object AudioFocus {
    private const val TAG = "AudioFocus"
    private val main = Handler(Looper.getMainLooper())
    private var request: AudioFocusRequest? = null
    private val activeTokens = HashSet<Any>()
    private val listeners = LinkedHashMap<Any, (Int) -> Unit>()

    private val systemListener = AudioManager.OnAudioFocusChangeListener { change ->
        val name = when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> "GAIN"
            AudioManager.AUDIOFOCUS_LOSS -> "LOSS"
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> "LOSS_TRANSIENT"
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> "LOSS_TRANSIENT_CAN_DUCK"
            else -> change.toString()
        }
        JarvisLog.i(TAG, "audio focus changed: $name")
        val snapshot = synchronized(this) {
            if (change == AudioManager.AUDIOFOCUS_LOSS) {
                request = null
                activeTokens.clear()
            }
            listeners.values.toList()
        }
        snapshot.forEach { it(change) }
    }

    @Synchronized
    fun acquire(context: Context, token: Any, onChange: ((Int) -> Unit)? = null): Int {
        if (onChange != null) listeners[token] = onChange
        if (token in activeTokens || request != null) {
            activeTokens += token
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener(systemListener, main)
            .build()
        val res = try {
            context.applicationContext.getSystemService(AudioManager::class.java).requestAudioFocus(req)
        } catch (e: RuntimeException) {
            AudioManager.AUDIOFOCUS_REQUEST_FAILED
        }
        if (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            request = req
            activeTokens += token
        } else {
            listeners.remove(token)
        }
        return res
    }

    @Synchronized
    fun release(context: Context, token: Any) {
        listeners.remove(token)
        if (!activeTokens.remove(token)) return
        if (activeTokens.isNotEmpty()) return
        val req = request ?: return
        request = null
        try {
            context.applicationContext.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(req)
        } catch (e: RuntimeException) { }
    }
}
