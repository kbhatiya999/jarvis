package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import com.kbhatiya999.jarvis.core.CoachSources
import com.kbhatiya999.jarvis.core.setup.AutomationMode
import com.kbhatiya999.jarvis.core.setup.ReadyProbe
import com.kbhatiya999.jarvis.core.setup.SetupRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 78/1.5 The setup registry names real things: settings keys, screens, drive plans; stubs stay hidden; the rules of the runner are in the code. */
class SetupRegistryGuardTest {
    private val steps = SetupRegistry.steps()
    private val settings = java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/MemorySettings.kt").readText()
    private val drive = CoachSources.of("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/GeminiDrive.kt").readText()
    private val main = AppSources.file("MainActivity.kt").readText()

    @Test fun stepIdsAreUniqueAndStartWithTheirRecipe() {
        assertEquals(steps.map { it.id }.distinct(), steps.map { it.id })
        assertTrue(steps.all { it.id.startsWith(it.recipeId + ".") })
    }

    @Test fun everyStepThatCanBeDoneHasARealProbe() {
        for (st in steps) {
            if (st.mode == AutomationMode.PLANNED_STUB) assertEquals(ReadyProbe.Never, st.probe, "${st.id}: a stub has no probe")
            else assertTrue(st.probe != ReadyProbe.Never, "${st.id} needs a probe")
            val p = st.probe
            if (p is ReadyProbe.SettingFlag && !p.key.startsWith("device:")) assertTrue("store.get(\"${p.key}\")" in settings, "${st.id}: ${p.key} is a settings key")
        }
    }

    @Test fun everyAccessibilityStepNamesADrivePlanThatExists() {
        for (st in steps.filter { it.mode == AutomationMode.AUTO_ACCESSIBILITY }) {
            val plan = st.drivePlan
            assertTrue(plan != null, "${st.id} names a drive plan")
            if (plan!!.startsWith("app:")) assertTrue(AppSources.file(plan.removePrefix("app:") + ".kt").exists(), "${st.id}: ${plan.removePrefix("app:")} exists") else assertTrue("fun $plan(" in drive, "${st.id}: GeminiDrive.$plan exists")
        }
        assertTrue(steps.filter { it.mode != AutomationMode.AUTO_ACCESSIBILITY }.all { it.drivePlan == null }, "only accessibility steps name a drive plan")
    }

    @Test fun everyIntentStepNamesItsIntentAndEveryVisibleStepOpensARealScreen() {
        assertTrue(steps.filter { it.mode == AutomationMode.AUTO_INTENT }.all { it.intent != null })
        for (st in steps.filter { it.visible }) assertTrue(st.route != null && "vm.screen == \"${st.route}\"" in main || "\"${st.route}\"" in AppSources.file("LivingShell.kt").readText().substringAfter("LIVING_SCREENS: Set"), "${st.id}: the screen ${st.route} exists")
    }

    @Test fun stubsStayHiddenEverywhere() {
        assertTrue(steps.filter { it.mode == AutomationMode.PLANNED_STUB }.none { it.visible })
        val appUses = AppSources.kotlinFiles().filter { "PLANNED_STUB" in it.readText() }
        assertTrue(appUses.isEmpty(), "no screen names a stub: $appUses")
        assertTrue(steps.filter { it.mode == AutomationMode.PLANNED_STUB && it.upgrades != null }.all { u -> steps.any { it.id == u.upgrades } }, "a stub upgrades a real step")
    }

    @Test fun theRunnerAndTheDrivesKeepTheirRules() {
        val runner = AppSources.file("AndroidAutomationRunner.kt").readText()
        assertTrue("RunPolicy.mayRun(step, optIn)" in runner, "the runner asks the policy before it runs anything")
        assertTrue("RunPolicy.isThirdPartyConsent(" in AppSources.file("GoogleHomeRoutineSetupAutomator.kt").readText(), "the Google Home drive never clicks a consent box")
    }

    @Test fun theSignalsAreHookedToTheirSources() {
        val code = MemorySources.code()
        assertTrue("ReAuthEvent.TokenRefused(com.kbhatiya999.jarvis.core.setup.SetupRegistry.MEMORY_GRAPH)" in code, "a refused Aura sign-in reports")
        assertTrue("ReAuthEvent.ProviderRejected(p.snapshotId)" in code, "a rejected key reports")
        assertTrue("setupExpiredImpl()" in code.substringAfter("fun Memory.queueViewImpl").substringBefore("\n}\n"), "the queue view shows what needs doing again")
        assertTrue("ReAuthEvent.AccountChanged(" in AppSources.file("GeminiAccountWatcher.kt").readText(), "a wrong Gemini account reports")
    }

    @Test fun theSetupScreenTakesItsWordsAndReAuthStateFromTheRegistry() {
        val screen = AppSources.file("SetupScreen.kt").readText()
        val used = Regex("""Step\(line\("([^"]+)"\)""").findAll(screen).map { it.groupValues[1] }.toList()
        assertEquals(SetupRegistry.parts().flatMap { it.lines }.map { it.key }.sorted(), used.sorted(), "every line is shown once, and the screen shows no other")
        assertEquals(SetupStepId.entries.map { it.name }.sorted(), SetupRegistry.parts().map { it.key }.sorted(), "one registry part for each part of the screen")
        assertTrue(SetupRegistry.parts().flatMap { it.stepIds }.all { SetupRegistry.step(it) != null }, "a part points at real steps")
        assertTrue("memory.setupExpired()" in screen, "the overview shows the same re-auth list as Settings")
    }
}
