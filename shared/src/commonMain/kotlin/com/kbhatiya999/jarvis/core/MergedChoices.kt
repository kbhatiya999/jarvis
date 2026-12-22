package com.kbhatiya999.jarvis.core

/**
 * 110/1.2 Where the merged settings ([SettingsMerged]) are kept and how an install that never chose is read. An install that already had any of the old values is read as before (the nearest level, so nothing
 * changes for it); a new install gets the quiet choices: [SettingsMerged.Pace.RARELY] and [SettingsMerged.SpeakAloud.HEADPHONES] (D-108, to be confirmed by the owner).
 */
object MergedChoices {
    private const val PACE = "pace"
    private const val SPEAK_ALOUD = "speak_aloud"
    private val OLD_KEYS = listOf("neo4j_url", "daily_cap", "ask_per_day", "cooldown_seconds", "speak_budget", "speaker_ok", "speak_when_locked", "speak_on_calls", "quiet_hours", "quiet_ranges")

    fun existingInstall(store: KeyValueStore): Boolean = OLD_KEYS.any { store.get(it) != null }

    fun pace(store: KeyValueStore): SettingsMerged.Pace =
        SettingsMerged.Pace.of(store.get(PACE))
            ?: if (existingInstall(store)) SettingsMerged.Pace.nearest(store.get("daily_cap")?.toIntOrNull() ?: 0) else SettingsMerged.Pace.RARELY

    fun setPace(store: KeyValueStore, p: SettingsMerged.Pace) = store.set(PACE, p.key)

    fun speakAloud(store: KeyValueStore): SettingsMerged.SpeakAloud =
        SettingsMerged.SpeakAloud.of(store.get(SPEAK_ALOUD))
            ?: if (existingInstall(store)) SettingsMerged.SpeakAloud.nearest(store.get("speaker_ok") != "false", store.get("speak_when_locked") != "false") else SettingsMerged.SpeakAloud.HEADPHONES

    fun setSpeakAloud(store: KeyValueStore, s: SettingsMerged.SpeakAloud) = store.set(SPEAK_ALOUD, s.key)

    /** 129/1.1 All active quiet stretches of "My day" (empty when quiet hours are off). */
    fun quietRanges(store: KeyValueStore): List<HourRange> =
        if (store.get("quiet_hours") == "false") emptyList()
        else (HourRange.parse(store.get("quiet_ranges")) ?: listOf(HourRange.NIGHT)).filterNot { it.isEmpty }

    /** The primary quiet stretch of "My day", derived from all active quiet ranges (empty when quiet hours are off). */
    fun quiet(store: KeyValueStore): HourRange = SettingsMerged.primaryQuiet(quietRanges(store))
}
