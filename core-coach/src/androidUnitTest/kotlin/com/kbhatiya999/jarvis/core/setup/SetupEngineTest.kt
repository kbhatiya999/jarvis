package com.kbhatiya999.jarvis.core.setup

import com.kbhatiya999.jarvis.core.presenter.SettingsGroup
import dev.freellm.Provider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Setup registry invariants, re-auth expiry rules, and consent/opt-in safety gates. */
class SetupEngineTest {
    private val recipes = SetupRegistry.recipes()
    private val day = 24 * 3_600_000L
    private fun status(vararg pairs: Pair<String, StepStatus>): (String) -> StepStatus { val m = pairs.toMap(); return { m[it] ?: StepStatus() } }

    @Test fun registryInvariantsAndStubsHidden() {
        assertEquals(listOf("memory-graph", "gemini-hand-off", "device-wake", "free-llm", "surrealdb"), recipes.map { it.id })
        assertTrue(recipes.single { it.id == "surrealdb" }.visibleSteps.isEmpty())
        assertTrue(recipes.flatMap { it.visibleSteps }.none { it.mode == AutomationMode.PLANNED_STUB })

        val free = recipes.single { it.id == SetupRegistry.FREE_LLM }
        for (p in Provider.entries) {
            val key = free.steps.single { it.id == "free-llm.${p.snapshotId}.key" }
            val auto = free.steps.single { it.id == "free-llm.${p.snapshotId}.auto" }
            assertEquals(listOf<ReAuthTrigger>(ReAuthTrigger.ProviderRejected(p.snapshotId)), key.reAuth)
            assertEquals(AutomationMode.PLANNED_STUB, auto.mode)
            assertEquals(key.id, auto.upgrades)
        }
        val connector = recipes.single { it.id == SetupRegistry.GEMINI_HAND_OFF }.steps.single { it.id.endsWith(".connector") }
        assertEquals(AutomationMode.MANUAL_GUIDED, connector.mode)
    }

    @Test fun reAuthExpiryAndBadges() {
        val oauth = "memory-graph.oauth-sign-in"
        assertEquals(listOf(oauth), SetupEngine.stepsHitBy(ReAuthEvent.TokenRefused("memory-graph")).map { it.id })
        assertTrue(SetupEngine.expired(recipes, status(oauth to StepStatus(lastOkMs = null, refusedAtMs = 5)), 10).isEmpty(), "never set up is not expired")
        assertEquals(listOf(oauth), SetupEngine.expired(recipes, status(oauth to StepStatus(lastOkMs = 1, refusedAtMs = 5)), 10).map { it.step.id })
        assertTrue(SetupEngine.expired(recipes, status(oauth to StepStatus(lastOkMs = 9, refusedAtMs = 5)), 10).isEmpty(), "ready again after refusal")

        val p = Provider.entries.first()
        assertEquals(listOf("free-llm.${p.snapshotId}.key"), SetupEngine.stepsHitBy(ReAuthEvent.ProviderRejected(p.snapshotId)).map { it.id })
        assertTrue(SetupEngine.stepsHitBy(ReAuthEvent.ProviderRejected("nobody")).isEmpty())
        assertEquals(setOf("gemini-hand-off.connector", "gemini-hand-off.account"), SetupEngine.stepsHitBy(ReAuthEvent.AccountChanged("gemini-hand-off")).map { it.id }.toSet())
        assertTrue(SetupEngine.stepsHitBy(ReAuthEvent.AccountChanged("memory-graph")).isEmpty())

        val periodic = SetupRecipe("t", "T", SettingsGroup.HELP_ADVANCED, listOf(SetupStep("t.s", "t", "Check", AutomationMode.MANUAL_GUIDED, ReadyProbe.Never, reAuth = listOf(ReAuthTrigger.Every(30)))))
        assertTrue(SetupEngine.expired(listOf(periodic), { StepStatus(lastOkMs = 0) }, 29 * day).isEmpty())
        assertEquals(1, SetupEngine.expired(listOf(periodic), { StepStatus(lastOkMs = 0) }, 31 * day).size)

        val expired = SetupEngine.expired(recipes, status(oauth to StepStatus(1, 5), "gemini-hand-off.account" to StepStatus(1, 5)), 10)
        assertEquals(mapOf(SettingsGroup.GEMINI_MEMORY to 2), SetupEngine.badges(expired))
    }

    @Test fun runPolicyRequiresMatchingUserTapAndNeverRunsManualOrStub() {
        val intentStep = SetupRegistry.step("device-wake.battery")!!
        assertFalse(RunPolicy.mayRun(intentStep, null))
        assertFalse(RunPolicy.mayRun(intentStep, OptIn.fromUserTap("device-wake.accessibility")))
        assertTrue(RunPolicy.mayRun(intentStep, OptIn.fromUserTap(intentStep.id)))
        assertFalse(RunPolicy.mayRun(SetupRegistry.step("gemini-hand-off.connector")!!, OptIn.fromUserTap("gemini-hand-off.connector")))
        assertFalse(RunPolicy.mayRun(SetupRegistry.step("surrealdb.connect")!!, OptIn.fromUserTap("surrealdb.connect")))
    }

    @Test fun thirdPartyConsentWordsAreNeverClicked() {
        for (w in listOf("I agree", "Accept terms", "Accept all", "I understand the risk", "Privacy policy", "Continue anyway")) {
            assertTrue(RunPolicy.isThirdPartyConsent(w), w)
        }
        for (w in listOf("Save", "Next", "Done", "Add routine", "Turn on")) {
            assertFalse(RunPolicy.isThirdPartyConsent(w), w)
        }
    }
}
