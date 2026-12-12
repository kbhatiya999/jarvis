package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.setup.ExpiredStep
import com.kbhatiya999.jarvis.core.setup.ReAuthEvent
import com.kbhatiya999.jarvis.core.setup.ReadyProbe
import com.kbhatiya999.jarvis.core.setup.SetupEngine
import com.kbhatiya999.jarvis.core.setup.SetupRegistry

// ---- 78/1.3 re-auth: what the app saw of each setup step, and which ones need doing again

/** Something refused a sign-in or a key: the steps that carry the matching trigger are marked refused (only a step that was ready once can then show as expired). */
internal fun Memory.reportSetupEventImpl(event: ReAuthEvent) {
    val at = now
    SetupEngine.stepsHitBy(event).forEach { settings.markSetupRefused(it.id, at) }
}

/** A step is ready again (a key test passed, the Gemini account matched): its refusal is cleared. */
internal fun Memory.markSetupStepOkImpl(stepId: String) = settings.markSetupOk(stepId, now)

/** Steps ready by a settings flag are noticed as ready (so a later refusal can show), and a signed-in flag cancels an old refusal of its own. */
private fun Memory.observeSetupFlags() {
    val at = now
    for (st in SetupRegistry.steps()) {
        val probe = st.probe as? ReadyProbe.SettingFlag ?: continue
        if (probe.key.startsWith("device:") || !st.visible) continue
        val status = settings.setupStatus(st.id)
        if (settings.setupFlag(probe.key) && (status.lastOkMs == null || status.refusedAtMs != null)) settings.markSetupOk(st.id, at)
    }
}

/** The steps that need doing again, from what was seen. */
internal fun Memory.setupExpiredImpl(): List<ExpiredStep> {
    observeSetupFlags()
    return SetupEngine.expired(SetupRegistry.recipes(), { settings.setupStatus(it) }, now)
}
