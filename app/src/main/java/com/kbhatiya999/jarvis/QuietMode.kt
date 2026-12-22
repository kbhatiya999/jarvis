package com.kbhatiya999.jarvis

import android.content.Context
import com.kbhatiya999.jarvis.living.CueAudio

/**
 * 92/3.34 "Quiet", for an office or a public place: while the person's quiet lasts, Jarvis makes no sound of its own. No coach lines,
 * no chimes, nothing spoken unasked (a reminder arrives as a notification). Talking to Jarvis on purpose is still answered aloud.
 */
object QuietMode {
    fun on(context: Context): Boolean = AndroidPlatform.jarvis(context).memory.settings.quietUntil > System.currentTimeMillis()

    /** Cuts off whatever is sounding now and ends an open talk. */
    fun stopSounds(context: Context, vm: JarvisViewModel) {
        Speaker.stop()
        Chime.stop()
        CueAudio.stop()
        PersonaAudioVault.stopPlayback()
        if (ActiveModeService.awake) ActiveModeService.sleep(context)
        if (vm.listening) vm.toggleVoice()
    }
}
