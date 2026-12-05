package com.kbhatiya999.jarvis.core.memory

enum class SetupStepId { KEY, SIGN_IN, DATABASE, CONNECTOR, SKILL, TEST, CONVERT }

enum class StepState {
    DONE,

    /** The one to do now. */
    CURRENT,

    /** Not yet: something before it is not done. */
    WAITING,

    /** The user chose to use only this phone. */
    SKIPPED,
}

/** An [optional] step is never what is "left to do": the chat banner and the "set up" total ignore it. */
data class SetupStep(val id: SetupStepId, val title: String, val state: StepState, val optional: Boolean = false)

/**
 * The order of setup, and where the user stands in it: the Gemini key, signing in to memory, a database in the Jarvis layout, then the Gemini
 * app (its connector, its skill, and a test that proves both). Each step waits for the one before it. The Gemini steps can be skipped. A last,
 * optional step brings the earlier memory over; it only opens once the rest is done, because its review is done with Gemini.
 */
object SetupGuide {
    fun steps(s: MemorySettings, hasKey: Boolean): List<SetupStep> {
        val skipped = s.geminiSkipped
        val tested = s.geminiTested
        // (id, title, complete)
        val plan = listOf(
            Triple(SetupStepId.KEY, "Gemini key & Google email", hasKey && s.webEmail() != null),
            Triple(SetupStepId.SIGN_IN, "Sign in to memory", s.neo4jConfigured && s.graphConnected),
            Triple(SetupStepId.DATABASE, "Prepare the database", s.memoryState == MemoryState.READY),
            Triple(SetupStepId.CONNECTOR, "Add the connector in Gemini", s.connectorAdded || tested || skipped),
            Triple(SetupStepId.SKILL, "Create the skill in Gemini", s.skillAdded || tested || skipped),
            Triple(SetupStepId.TEST, "Test it in Gemini", tested || skipped),
        )
        var currentTaken = false
        val required = plan.map { (id, title, complete) ->
            val gemini = id == SetupStepId.CONNECTOR || id == SetupStepId.SKILL || id == SetupStepId.TEST
            val state = when {
                complete -> if (gemini && skipped && !reallyDone(id, s)) StepState.SKIPPED else StepState.DONE
                !currentTaken -> { currentTaken = true; StepState.CURRENT }
                else -> StepState.WAITING
            }
            SetupStep(id, title, state)
        }
        val ready = required.all { it.state == StepState.DONE || it.state == StepState.SKIPPED }
        val importState = when {
            s.convertDone -> StepState.DONE
            s.convertSkipped -> StepState.SKIPPED
            ready -> StepState.CURRENT
            else -> StepState.WAITING
        }
        return required + SetupStep(SetupStepId.CONVERT, "Convert your earlier memory (optional)", importState, optional = true)
    }

    private fun reallyDone(id: SetupStepId, s: MemorySettings) = when (id) {
        SetupStepId.CONNECTOR -> s.connectorAdded || s.geminiTested
        SetupStepId.SKILL -> s.skillAdded || s.geminiTested
        SetupStepId.TEST -> s.geminiTested
        else -> true
    }

    /** "3 of 6": required steps done or skipped. */
    fun progress(steps: List<SetupStep>): Pair<Int, Int> {
        val required = steps.filter { !it.optional }
        return required.count { it.state == StepState.DONE || it.state == StepState.SKIPPED } to required.size
    }

    fun complete(steps: List<SetupStep>) = steps.none { !it.optional && (it.state == StepState.CURRENT || it.state == StepState.WAITING) }

    /** The step to do now; an optional step is never it. */
    fun current(steps: List<SetupStep>) = steps.firstOrNull { !it.optional && it.state == StepState.CURRENT }
}
