package com.kbhatiya999.jarvis.core.presenter

data class SettingsState(
    val groups: List<SettingsGroup> = SettingsGroup.entries.toList(),
    val open: SettingsGroup? = null,
    val advancedOpen: Boolean = false,
    val badges: Map<SettingsGroup, Int> = emptyMap(),
    /** Inside the fold of Help and Advanced. */
    val advancedEntries: List<String> = SettingsGroup.ADVANCED_ENTRIES,
)

sealed interface SettingsIntent {
    data object Refresh : SettingsIntent
    data class OpenGroup(val group: SettingsGroup) : SettingsIntent
    data object CloseGroup : SettingsIntent
    data object ToggleAdvanced : SettingsIntent
}

/** Settings as seven groups and one Advanced fold. It decides what is shown; the fields inside a group stay in the shell until plan 78 gives them recipes. */
class SettingsPresenter(private val reads: CoachReads) : Presenter<SettingsState, SettingsIntent>(SettingsState()) {
    override fun onIntent(intent: SettingsIntent) {
        when (intent) {
            SettingsIntent.Refresh -> set(current.copy(badges = reads.settingsBadges().filterValues { it > 0 }))
            is SettingsIntent.OpenGroup -> set(current.copy(open = intent.group))
            SettingsIntent.CloseGroup -> set(current.copy(open = null))
            SettingsIntent.ToggleAdvanced -> set(current.copy(advancedOpen = !current.advancedOpen))
        }
    }
}
