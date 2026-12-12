package com.kbhatiya999.jarvis.core.setup

/** Proof that the person tapped to run this one step. Only [fromUserTap] makes one, and it names the step, so a tap on one step runs no other. */
class OptIn private constructor(val stepId: String) {
    companion object { fun fromUserTap(stepId: String) = OptIn(stepId) }
}

enum class RunResult { STARTED, NEEDS_USER, DECLINED, UNSUPPORTED }

/** The platform's half of setup. The Android implementation lives in the app; nothing here knows Android. */
interface AutomationRunner {
    suspend fun run(step: SetupStep, optIn: OptIn?): RunResult
}

/** The rules every runner follows, in one place so the tests and the guard can check them. */
object RunPolicy {
    /** An automatic step runs only with the person's tap for that step; manual, clipboard and stub steps are never run by a runner. */
    fun mayRun(step: SetupStep, optIn: OptIn?): Boolean = when (step.mode) {
        AutomationMode.AUTO_INTENT, AutomationMode.AUTO_ACCESSIBILITY -> optIn != null && optIn.stepId == step.id
        AutomationMode.CLIPBOARD_PROBE, AutomationMode.MANUAL_GUIDED, AutomationMode.PLANNED_STUB -> false
    }

    private val CONSENT = Regex("""(?i)\b(i agree|agree|accept|terms|privacy policy|consent|risk|i understand|allow all|continue anyway|don't ask again)\b""")

    /** A button or checkbox whose words are consent to a third party's terms or risk: never clicked for the person. */
    fun isThirdPartyConsent(label: String): Boolean = CONSENT.containsMatchIn(label)
}
