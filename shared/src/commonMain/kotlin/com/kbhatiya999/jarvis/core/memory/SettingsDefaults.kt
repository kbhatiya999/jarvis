package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.ActiveMode

/**
 * 120/1.1 (G1) Fixed-in-code constants and defaults for levers that are no longer user-facing settings.
 * None of these are stored in preferences or drawn on a Settings screen.
 */
object SettingsDefaults {
    // ---- Fixed behaviour constants (previously pretending to be settings)
    const val AUTO_RANKING = true
    const val GEMINI_SKILLS_UI_V2 = true
    const val GEMINI_BASICS_MORNING = true
    val VOICE_FROM_URGENCY: Int = SpeakPolicy.DEFAULT_VOICE_FROM
    val BATCH_WINDOW_MINUTES: Int = (Batch.DEFAULT_WINDOW_MS / 60_000L).toInt()
    val BATCH_MAX_ITEMS: Int = Batch.DEFAULT_MAX_SPOKEN
    val READY_LEAD_MIN: Int = ReadyChecks.DEFAULT_LEAD_MIN
    val NEGLECT_THRESHOLD: Int = Neglect.DEFAULT_THRESHOLD
    const val INBOX_WALL = true
    const val VOICE_VOCABULARY = true
    const val CHANGES_READY_NOTICE = true
    val HANDOVER_BATCH_SIZE: Int = Offload.BATCH_100
    const val OFFLOAD_FIRST = true
    const val STAGE_SOUND = false
    const val STAGE_AMBIENT = false
    const val REVEAL_SPEED = "quick"
    const val SEARCH_MODE = "auto"

    // ---- Fixed ActiveMode constants
    const val CHIMES = true
    const val LISTEN_SECONDS = ActiveMode.DEFAULT_LISTEN
    const val INTERRUPT_MODE = ActiveMode.INTERRUPT_NAME

    // ---- Defaults for levers whose UI rows are removed in G4
    const val MORNING_PLAN = true
    const val EVENING_LOOK_BACK = true
    const val FLOOR_HOURS = 3
    const val IF_CANNOT_SPEAK = ActiveMode.CANNOT_NOTIFY
    const val WAKE_MIN_BATTERY = ActiveMode.DEFAULT_WAKE_MIN_BATTERY
    const val DEFAULT_PROACTIVE = true
    const val DEFAULT_POWERFUL = false
}
