package com.kbhatiya999.jarvis.core.setup

import com.kbhatiya999.jarvis.core.presenter.SettingsGroup
import dev.freellm.Provider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 78/1.1 to 78/1.4: the registry's shape, what expires, what a runner may do. */
class SetupEngineTest {
    private val recipes = SetupRegistry.recipes()
    private val day = 24 * 3_600_000L

    @Test fun theRegisteredRecipesAreTheFiveTheOwnerNamed() {
        assertEquals(listOf("memory-graph", "gemini-hand-off", "device-wake", "free-llm", "surrealdb"), recipes.map { it.id })
        assertEquals(SettingsGroup.MODELS_KEYS, recipes.single { it.id == "free-llm" }.group)
    }

    @Test fun freeLlmHasAKeyStepAndAHiddenSlotForEveryProvider() {
        val free = recipes.single { it.id == SetupRegistry.FREE_LLM }
        for (p in Provider.entries) {
            val key = free.steps.single { it.id == "free-llm.${p.snapshotId}.key" }
            assertEquals(listOf<ReAuthTrigger>(ReAuthTrigger.ProviderRejected(p.snapshotId)), key.reAuth)
            val auto = free.steps.single { it.id == "free-llm.${p.snapshotId}.auto" }
            assertEquals(AutomationMode.PLANNED_STUB, auto.mode)
            assertEquals(key.id, auto.upgrades)
        }
    }

    @Test fun stubsAreInvisibleAndSurrealDbIsOnlyAStub() {
        assertTrue(SetupRegistry.recipes().single { it.id == "surrealdb" }.visibleSteps.isEmpty())
        assertTrue(recipes.flatMap { it.visibleSteps }.none { it.mode == AutomationMode.PLANNED_STUB })
    }

    @Test fun theConnectorStaysManualWithAStubSlotToUpgradeIt() {
        val steps = recipes.single { it.id == SetupRegistry.GEMINI_HAND_OFF }.steps
        assertEquals(AutomationMode.MANUAL_GUIDED, steps.single { it.id.endsWith(".connector") }.mode)
        assertEquals("gemini-hand-off.connector", steps.single { it.id.endsWith(".connector-auto") }.upgrades)
    }

    private fun status(vararg pairs: Pair<String, StepStatus>): (String) -> StepStatus { val m = pairs.toMap(); return { m[it] ?: StepStatus() } }

    @Test fun aRefusedTokenExpiresOnlyAStepThatWasReady() {
        val id = "memory-graph.oauth-sign-in"
        val refused = SetupEngine.stepsHitBy(ReAuthEvent.TokenRefused("memory-graph")).map { it.id }
        assertEquals(listOf(id), refused)
        assertTrue(SetupEngine.expired(recipes, status(id to StepStatus(lastOkMs = null, refusedAtMs = 5)), 10).isEmpty(), "never set up is not expired")
        val e = SetupEngine.expired(recipes, status(id to StepStatus(lastOkMs = 1, refusedAtMs = 5)), 10)
        assertEquals(listOf(id), e.map { it.step.id })
        assertEquals(SettingsGroup.GEMINI_MEMORY, e.single().group)
        assertEquals("memory", e.single().route)
        assertTrue(SetupEngine.expired(recipes, status(id to StepStatus(lastOkMs = 9, refusedAtMs = 5)), 10).isEmpty(), "ready again after the refusal")
    }

    @Test fun aProviderRejectionHitsOnlyThatProvidersKey() {
        val p = Provider.entries.first()
        assertEquals(listOf("free-llm.${p.snapshotId}.key"), SetupEngine.stepsHitBy(ReAuthEvent.ProviderRejected(p.snapshotId)).map { it.id })
        assertTrue(SetupEngine.stepsHitBy(ReAuthEvent.ProviderRejected("nobody")).isEmpty())
    }

    @Test fun anAccountChangeHitsTheGeminiStepsOnly() {
        val ids = SetupEngine.stepsHitBy(ReAuthEvent.AccountChanged("gemini-hand-off")).map { it.id }.toSet()
        assertEquals(setOf("gemini-hand-off.connector", "gemini-hand-off.account"), ids)
        assertTrue(SetupEngine.stepsHitBy(ReAuthEvent.AccountChanged("memory-graph")).isEmpty())
    }

    @Test fun anEveryTriggerExpiresAfterItsDays() {
        val step = SetupStep("t.s", "t", "Check", AutomationMode.MANUAL_GUIDED, ReadyProbe.Never, reAuth = listOf(ReAuthTrigger.Every(30)))
        val r = SetupRecipe("t", "T", SettingsGroup.HELP_ADVANCED, listOf(step))
        assertTrue(SetupEngine.expired(listOf(r), { StepStatus(lastOkMs = 0) }, 29 * day).isEmpty())
        assertEquals(1, SetupEngine.expired(listOf(r), { StepStatus(lastOkMs = 0) }, 31 * day).size)
    }

    @Test fun badgesCountPerGroup() {
        val a = SetupEngine.expired(recipes, status("memory-graph.oauth-sign-in" to StepStatus(1, 5), "gemini-hand-off.account" to StepStatus(1, 5)), 10)
        assertEquals(mapOf(SettingsGroup.GEMINI_MEMORY to 2), SetupEngine.badges(a))
    }

    @Test fun anAutomaticStepRunsOnlyWithATapForThatStep() {
        val intentStep = SetupRegistry.step("device-wake.battery")!!
        assertFalse(RunPolicy.mayRun(intentStep, null))
        assertFalse(RunPolicy.mayRun(intentStep, OptIn.fromUserTap("device-wake.accessibility")), "a tap on another step does not count")
        assertTrue(RunPolicy.mayRun(intentStep, OptIn.fromUserTap(intentStep.id)))
        val manual = SetupRegistry.step("gemini-hand-off.connector")!!
        assertFalse(RunPolicy.mayRun(manual, OptIn.fromUserTap(manual.id)), "a manual step is never run by a runner")
        val stub = SetupRegistry.step("surrealdb.connect")!!
        assertFalse(RunPolicy.mayRun(stub, OptIn.fromUserTap(stub.id)))
        assertNotNull(SetupRegistry.step("gemini-hand-off.skill"))
    }

    @Test fun thirdPartyConsentWordsAreNeverClicked() {
        for (w in listOf("I agree", "Accept terms", "Accept all", "I understand the risk", "Privacy policy", "Continue anyway")) assertTrue(RunPolicy.isThirdPartyConsent(w), w)
        for (w in listOf("Save", "Next", "Done", "Add routine", "Turn on")) assertFalse(RunPolicy.isThirdPartyConsent(w), w)
    }
}
