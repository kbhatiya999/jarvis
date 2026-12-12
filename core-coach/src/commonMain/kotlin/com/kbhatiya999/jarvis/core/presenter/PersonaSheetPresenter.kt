package com.kbhatiya999.jarvis.core.presenter

data class PersonaOption(val id: String, val name: String, val badge: String?, val subtitle: String, val active: Boolean, val builtIn: Boolean)

data class PersonaSheetState(val options: List<PersonaOption> = emptyList(), val message: Notice? = null)

sealed interface PersonaIntent {
    data object Refresh : PersonaIntent
    data class Select(val id: String) : PersonaIntent
    data object Close : PersonaIntent
}

/** Who is on stage: the built-in and imported personas, and the choice of one. */
class PersonaSheetPresenter(private val reads: CoachReads, private val actions: CoachActions, private val close: () -> Unit = {}) :
    Presenter<PersonaSheetState, PersonaIntent>(PersonaSheetState()) {
    override fun onIntent(intent: PersonaIntent) {
        when (intent) {
            PersonaIntent.Refresh -> refresh()
            PersonaIntent.Close -> close()
            is PersonaIntent.Select -> {
                val chosen = current.options.firstOrNull { it.id == intent.id }
                if (chosen == null) { set(current.copy(message = notice("That persona is not here."))); return }
                if (chosen.active) return
                actions.selectPersona(chosen.id)
                refresh(notice("${chosen.name} is on stage."))
            }
        }
    }

    private fun refresh(message: Notice? = null) {
        val active = reads.activePersonaId()
        set(PersonaSheetState(reads.personas().map { PersonaOption(it.id, it.displayName, it.badgeLabel, it.subtitle, it.id.equals(active, true), it.builtIn) }, message))
    }
}
