package com.kbhatiya999.jarvis

import android.Manifest
import android.content.Context
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.core.ListenModeHost

/**
 * 15/3.1: the voice model's `set_listen_mode` on this phone: the same three states as the mode button on the bars (off, active, hyper), set the same way
 * ([ActiveSwitch]): the settings first, then the service. Turning it on needs the microphone permission, which only the app screen can ask for; by voice it says so instead.
 */
internal class AndroidListenMode(private val context: Context, private val jarvis: Jarvis) : ListenModeHost {
    override fun set(mode: ListenMode): String? {
        if (mode != ListenMode.OFF && AndroidPlatform.paymentOn(context)) return "Stopped while paying. Nothing changed." // 107/1.1 Payment mode: nothing listens
        when (mode) {
            ListenMode.OFF -> {
                jarvis.active.hyper = false
                // The talk that is going finishes first (the goodbye is said), then the service stops; it also clears "enabled" then.
                ActiveModeService.stopAfterTalk(context)
                if (!ActiveModeService.running) jarvis.active.enabled = false
            }
            ListenMode.ACTIVE, ListenMode.HYPER -> {
                if (!granted(context, Manifest.permission.RECORD_AUDIO)) return "The microphone permission is not given: it has to be switched on once in the Jarvis app."
                jarvis.active.hyper = mode == ListenMode.HYPER
                jarvis.active.enabled = true
                if (ActiveModeService.running) ActiveModeService.refreshWake(context) else ActiveModeService.start(context)
            }
        }
        return null
    }
}
