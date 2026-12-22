package com.kbhatiya999.jarvis

import android.content.Context
import com.kbhatiya999.jarvis.core.ActiveMode

/** Active mode settings, kept by the shared [ActiveMode] (the same rules as on iPhone). */
class Settings(context: Context) {
    private val active: ActiveMode = AndroidPlatform.jarvis(context).active
    private val memorySettings = AndroidPlatform.jarvis(context).memory.settings

    init {
        // Up to 0.6.0 these lived in SharedPreferences "jarvis_settings": copy them over once.
        if (!active.hasSettings) {
            val old = context.getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)
            active.enabled = old.getBoolean("active_enabled", true)
            active.quietHours = old.getBoolean("quiet_hours", true)
            active.lastPromptAt = old.getLong("last_prompt_at", 0)
        }
    }

    var activeEnabled by active::enabled
    var hyper by active::hyper
    val cooldownSeconds by active::cooldownSeconds
    var quietHours by active::quietHours
    var quietRanges by active::quietRanges
    val speakOnCalls by active::speakOnCalls
    val listenSeconds by active::listenSeconds
    val speakWhenLocked by active::speakWhenLocked
    val interruptMode by active::interruptMode
    var wakeActiveOnOpen by memorySettings::wakeActiveOnOpen
}
