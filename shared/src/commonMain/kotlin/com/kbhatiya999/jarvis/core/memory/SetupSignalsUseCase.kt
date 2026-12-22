package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.setup.ExpiredStep
import com.kbhatiya999.jarvis.core.setup.ReAuthEvent
import com.kbhatiya999.jarvis.core.setup.ReadyProbe
import com.kbhatiya999.jarvis.core.setup.SetupEngine
import com.kbhatiya999.jarvis.core.setup.SetupRegistry
import dev.freellm.Provider

/**
 * 131/1.1 Re-auth signals: what the app saw of each setup step, and which ones need doing again.
 * Extracted from `SetupSignalsOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class SetupSignalsUseCase(
    private val settings: MemorySettings,
    private val now: () -> Long,
) {
    /** Something refused a sign-in or a key: the steps that carry the matching trigger are marked refused (only a step that was ready once can then show as expired). */
    fun reportSetupEvent(event: ReAuthEvent) {
        val at = now()
        SetupEngine.stepsHitBy(event).forEach { settings.markSetupRefused(it.id, at) }
    }

    /** A step is ready again (a key test passed, the Gemini account matched): its refusal is cleared. */
    fun markSetupStepOk(stepId: String) = settings.markSetupOk(stepId, now())

    /** 78/2.1 Records whether key [keyId] of [p] was refused: reports [ReAuthEvent.ProviderRejected] only when no other saved key of [p] is unrefused; clears the step's refusal only when needed. */
    fun noteKeyAuth(p: Provider, keyId: String, refused: Boolean) {
        settings.setKeyRefused(p, keyId, refused)
        if (refused) {
            if (settings.keyEntries(p).none { it.hasKey && it.id != keyId && !settings.keyRefused(p, it.id) }) {
                reportSetupEvent(ReAuthEvent.ProviderRejected(p.snapshotId))
            }
        } else {
            val step = "${SetupRegistry.FREE_LLM}.${p.snapshotId}.key"
            val status = settings.setupStatus(step)
            if (status.lastOkMs == null || status.refusedAtMs != null) markSetupStepOk(step)
        }
    }

    /** Steps ready by a settings flag are noticed as ready (so a later refusal can show), and a signed-in flag cancels an old refusal of its own. */
    private fun observeSetupFlags() {
        val at = now()
        for (st in SetupRegistry.steps()) {
            val probe = st.probe as? ReadyProbe.SettingFlag ?: continue
            if (probe.key.startsWith("device:") || !st.visible) continue
            val status = settings.setupStatus(st.id)
            if (settings.setupFlag(probe.key) && (status.lastOkMs == null || status.refusedAtMs != null)) settings.markSetupOk(st.id, at)
        }
    }

    /** The steps that need doing again, from what was seen. */
    fun setupExpired(): List<ExpiredStep> {
        observeSetupFlags()
        // 110 a person on the database password never signs in to Aura: its sign-in and MCP-address steps are never "needs doing again"
        val passwordOnly = settings.connectionMode == ConnectionMode.PASSWORD
        return SetupEngine.expired(SetupRegistry.recipes(), { settings.setupStatus(it) }, now())
            .filterNot { passwordOnly && it.step.id.substringAfterLast('.') in setOf("oauth-sign-in", "mcp-url") }
    }
}
