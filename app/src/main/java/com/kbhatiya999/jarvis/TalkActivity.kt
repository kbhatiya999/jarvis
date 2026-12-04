package com.kbhatiya999.jarvis

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.kbhatiya999.jarvis.core.AsleepWake
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.TalkOpen

/**
 * "Jarvis Talk" in the launcher, so "Hey Google, open Jarvis Talk" wakes Jarvis in the background: Google's own
 * wake word does the listening (no battery for us), nothing shows, and whatever app you're in stays on screen.
 * With active mode on, its service answers and listens (also over the lock screen, if Google opens it there).
 * Otherwise it opens Jarvis and starts listening.
 */
class TalkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Set when Jarvis wanted to start a talk (its notification's Talk button, or a wake while active mode's service was not running).
        val about = intent.getStringExtra(EXTRA_CONTEXT)
        val mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        // 27/1.2: also the plain "open Jarvis Talk" (and the 27/1.1 asleep notification) brings a stopped service back, not only a talk Jarvis wanted to start.
        val open = AsleepWake.talkOpen(ActiveModeService.running, Settings(this).activeEnabled, mic)
        JarvisLog.i("Talk", "Jarvis Talk opened: ${open.name.lowercase()}")
        val talks = when (open) {
            TalkOpen.TALK -> true
            TalkOpen.START_THEN_TALK -> ActiveModeService.start(this).also { if (!it) JarvisLog.w("Talk", "could not start active mode from Jarvis Talk: opening the app") }
            TalkOpen.OPEN_APP -> false
        }
        if (talks) {
            if (about != null) ActiveModeService.talk(this, about) else ActiveModeService.talk(this)
        } else {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_TALK, true)
            )
        }
        finish()
    }

    companion object {
        const val EXTRA_CONTEXT = "context"
    }
}
