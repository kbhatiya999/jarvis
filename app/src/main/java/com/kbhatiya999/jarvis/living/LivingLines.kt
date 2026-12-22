package com.kbhatiya999.jarvis.living

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import com.kbhatiya999.jarvis.persona.PersonaPacks

/*
 * 84/1.3 What the persona says during a reveal, and its sound. The words are Jarvis's or the stage persona's own coach lines (no
 * invented quotes). The sound is the pack's audio for the clip slot; it never plays on silent or vibrate, or while other audio plays.
 */
object LivingLines {
    fun greeting(look: LivingLook, hour: Int) = when {
        look.stage -> if (hour < 12) "Lights up. Let's hit the first mark." else if (hour < 18) "Back on stage. One mark at a time." else "Evening show. Finish clean."
        hour < 12 -> "Good morning. Let's start with what matters."
        hour < 18 -> "Good afternoon. Here's where we are."
        else -> "Good evening. A little left to land."
    }
    fun switchTo(look: LivingLook, to: Workspace) = when (to) {
        Workspace.CALENDAR -> if (look.stage) "Back on your mark." else "Your calendar."
        Workspace.ENGAGE -> if (look.stage) "Pick your move." else "What you can do now."
        Workspace.PARA -> if (look.stage) "Backstage. It's all here." else "Where things live."
        Workspace.HORIZONS -> if (look.stage) "The bigger picture." else "Why, and keeping it true."
    }
    fun done(look: LivingLook, n: Int) = if (look.stage) "Clean. That's $n today." else "That's $n today. Nicely done."
    fun peek(look: LivingLook) = if (look.stage) "Right here. Keep moving." else "Still here. Carry on."
    fun cueFor(to: Workspace) = if (to == Workspace.CALENDAR) Cue.BACK_TO_WORK else Cue.IDLE
}

object CueAudio {
    private var player: MediaPlayer? = null

    fun play(context: Context, personaId: String, cue: Cue) {
        if (!com.kbhatiya999.jarvis.AndroidPlatform.jarvis(context).memory.settings.stageSound) return
        if (com.kbhatiya999.jarvis.QuietMode.on(context)) return // 92/3.34
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL || audio.isMusicActive) return
        val file = PersonaPacks.art(context, personaId, cue.purpose).audio ?: return
        runCatching {
            player?.release()
            player = MediaPlayer().apply { setDataSource(file.absolutePath); setOnCompletionListener { it.release(); if (player === it) player = null }; prepare(); start() }
        }
    }

    fun stop() {
        runCatching { player?.release() }
        player = null
    }
}
