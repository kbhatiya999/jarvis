package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.kbhatiya999.jarvis.core.JarvisLog

/**
 * The call audio path, for a conversation on the loudspeaker. Jarvis hears itself on the speaker unless the phone's echo canceller can subtract what it is playing, and the
 * echo canceller only works properly on the path calls use: the phone in the "communication" audio mode, a recorder made for voice communication, and playback marked as voice
 * communication. Recording alone with the canceller switched on (what the app did) leaves it without the call path, and Jarvis kept hearing its own voice and cutting itself off.
 *
 * [open] puts the phone in that mode and on the loudspeaker while the mic is listening; [close] puts it back. It does nothing when it would do harm: with headphones or a Bluetooth
 * headset there is no echo, and the call mode would drop Bluetooth to phone-call quality; and when a call, or another app's voice chat, already has the audio mode, it is theirs.
 * While it is on, [active] is true and the player sends Jarvis's voice as voice-communication audio (see AndroidAudio). The audio mode then reads as a call to everything else, so
 * code that asks "is a call going?" asks [otherCall] and never looks at the communication mode itself (`CallPathGuardTest` fails for one that does).
 */
object CallPath {
    private const val TAG = "CallPath"

    /** The call path is on, made by this app. */
    @Volatile var active = false
        private set

    private var holders = 0
    private var wasSpeakerphone = false

    /** Outputs of the phone itself: the loudspeaker is the one that echoes. Anything else (wired, USB, Bluetooth, a dock, a screen) means audio goes somewhere that does not feed the mic. */
    private val BUILT_IN = setOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_TELEPHONY)

    private fun onlyBuiltIn(am: AudioManager): Boolean = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).all { d ->
        d.type in BUILT_IN || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE)
    }

    /** Whether this is a good moment to use the call path: nobody else has the audio mode, and the sound comes from the phone's own speaker. */
    fun suitable(am: AudioManager): Boolean = am.mode == AudioManager.MODE_NORMAL && onlyBuiltIn(am)

    /** True when a phone call, or another app's voice chat, has the audio mode: not the one this app made itself. */
    fun otherCall(am: AudioManager): Boolean = am.mode == AudioManager.MODE_IN_CALL || (am.mode == AudioManager.MODE_IN_COMMUNICATION && !active)

    /** True when something other than this app's own call path has the audio mode set (a call, a voice chat, a ringing phone). */
    fun modeBusy(am: AudioManager): Boolean = am.mode != AudioManager.MODE_NORMAL && !(active && am.mode == AudioManager.MODE_IN_COMMUNICATION)

    /** Starts the call path (counted: it ends when every holder has closed it). Returns whether this caller now holds it. Call it before the recorder is made. */
    @Synchronized
    fun open(context: Context): Boolean {
        if (active) { holders++; return true }
        val am = context.getSystemService(AudioManager::class.java)
        if (!suitable(am)) {
            JarvisLog.i(TAG, "not used (audio mode ${am.mode}, only the phone's own outputs: ${onlyBuiltIn(am)})")
            return false
        }
        return try {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            toSpeaker(am)
            holders = 1
            active = true
            JarvisLog.i(TAG, "on: communication mode, loudspeaker")
            true
        } catch (e: RuntimeException) {
            JarvisLog.w(TAG, "could not start", e)
            try { am.mode = AudioManager.MODE_NORMAL } catch (e2: RuntimeException) { }
            false
        }
    }

    /** Ends one hold; the last one puts the audio mode and the route back. */
    @Synchronized
    fun close(context: Context) {
        if (!active) return
        if (--holders > 0) return
        val am = context.getSystemService(AudioManager::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.clearCommunicationDevice() else setSpeakerphone(am, wasSpeakerphone)
            am.mode = AudioManager.MODE_NORMAL
            JarvisLog.i(TAG, "off")
        } catch (e: RuntimeException) {
            JarvisLog.w(TAG, "could not stop", e)
        }
        active = false
    }

    private fun toSpeaker(am: AudioManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { am.setCommunicationDevice(it) }
        } else {
            wasSpeakerphone = isSpeakerphone(am)
            setSpeakerphone(am, true)
        }
    }

    @Suppress("DEPRECATION")
    private fun isSpeakerphone(am: AudioManager) = am.isSpeakerphoneOn

    @Suppress("DEPRECATION")
    private fun setSpeakerphone(am: AudioManager, on: Boolean) { am.isSpeakerphoneOn = on }
}
