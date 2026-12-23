package com.kbhatiya999.jarvis

import android.content.Context
import com.kbhatiya999.jarvis.domain.FreeWords

/**
 * Lightweight on-device voice/text phrase handler shared by [JarvisViewModel], [ActiveModeService], and [Redraw].
 * Handles "fill the screen" (T120) and song play/pause/by-mood commands (T125) without adding model tools.
 */
object VoiceQuickCommands {
    fun handle(context: Context, said: String): Boolean {
        val trimmed = said.trim()
        if (trimmed.isEmpty()) return false
        return when (val want = FreeWords.of(trimmed)) {
            FreeWords.Want.FillScreen -> {
                FanExtras.openAskedFullScreen(context)
                true
            }
            is FreeWords.Want.Music -> {
                when (want.action) {
                    FreeWords.MusicAction.PAUSE -> SongPlaybackService.pause(context)
                    FreeWords.MusicAction.STOP -> SongPlaybackService.stop(context)
                    FreeWords.MusicAction.RESUME -> SongPlaybackService.resume(context)
                    FreeWords.MusicAction.NEXT -> SongPlaybackService.next(context)
                    FreeWords.MusicAction.RELAX -> SongPlaybackService.playMoodOrNotify(context, SongLibrary.Mood.RELAX)
                    FreeWords.MusicAction.MOTIVATE -> SongPlaybackService.playMoodOrNotify(context, SongLibrary.Mood.MOTIVATE)
                    FreeWords.MusicAction.PLAY -> {
                        val mood = SongLibrary.moodFromWords(trimmed) ?: SongPlaybackState.currentMood ?: SongLibrary.Mood.RELAX
                        SongPlaybackService.playMoodOrNotify(context, mood)
                    }
                }
                true
            }
            else -> false
        }
    }
}
