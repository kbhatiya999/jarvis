package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.ActiveMode
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.core.SettingsMerged
import dev.freellm.Provider

/**
 * 120/1.1 (G3) Typed read-only view of the owner-approved user choices (13 choices across 15 fields).
 *
 * Adding a new field requires explaining why it cannot be derived from the existing choices;
 * `PreferencesDietGuardTest` fails the build if the field count exceeds [MAX_FIELDS].
 *
 * Pure state/marks live in [AppStateStore], secrets in `platform.secrets`, and fixed tuning values
 * in [SettingsDefaults].
 */
data class UserPreferences(
    val listening: ListenMode,
    val speakAloud: SettingsMerged.SpeakAloud,
    val pace: SettingsMerged.Pace,
    val quietHours: Boolean,
    val quietRanges: List<HourRange>,
    val freeFromHour: Int,
    val privateAloud: String,
    val keepTalkRecordings: Boolean,
    val activePersonaId: String,
    val googleEmail: String,
    val configuredProviders: Set<Provider>,
    val paymentMode: Boolean,
    val quietUntil: Long,
    val weeklyReviewDay: Int,
    val weeklyReviewAtMin: Int,
) {
    companion object {
        const val MAX_FIELDS = 15

        fun from(settings: MemorySettings, active: ActiveMode): UserPreferences = UserPreferences(
            listening = ListenMode.of(active.enabled, active.hyper),
            speakAloud = active.speakAloud,
            pace = active.pace,
            quietHours = active.quietHours,
            quietRanges = active.quietRanges,
            freeFromHour = settings.freeFromHour,
            privateAloud = active.privateAloud,
            keepTalkRecordings = settings.keepTalkRecordings,
            activePersonaId = settings.activePersonaPluginId,
            googleEmail = settings.googleEmail,
            configuredProviders = settings.keys,
            paymentMode = settings.paymentMode,
            quietUntil = settings.quietUntil,
            weeklyReviewDay = settings.reviewWeeklyDay,
            weeklyReviewAtMin = settings.reviewWeeklyAtMin,
        )
    }
}
