package com.kbhatiya999.jarvis

import android.content.Context
import com.kbhatiya999.jarvis.domain.FreeWords

/**
 * Lightweight on-device voice phrase handler shared by [JarvisViewModel] and [ActiveModeService].
 * Handles "fill the screen" (T120) without adding model tools.
 */
object VoiceQuickCommands {
    fun handle(context: Context, said: String): Boolean {
        val trimmed = said.trim()
        if (trimmed.isEmpty()) return false
        return when (FreeWords.of(trimmed)) {
            FreeWords.Want.FillScreen -> {
                FanExtras.openAskedFullScreen(context)
                true
            }
            else -> false
        }
    }
}
