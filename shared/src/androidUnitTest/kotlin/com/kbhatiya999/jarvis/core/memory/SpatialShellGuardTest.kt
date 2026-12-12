package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import com.kbhatiya999.jarvis.core.CoachSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 76/4.6 The shell is decided in one place. Screens do not compare route names or widths: `MainActivity` asks `UiShellContract` (pure, in `:core-coach`) which layout to draw, and every other screen only
 * passes `vm.screen` along as where it came from.
 */
class SpatialShellGuardTest {
    private fun code(name: String) = AppSources.file(name).readLines().filterNot { val t = it.trim(); t.startsWith("*") || t.startsWith("//") || t.startsWith("/*") }.joinToString("\n")
    private val contract get() = CoachSources.of("../core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/presenter/UiShellContract.kt").readText()

    @Test fun onlyMainActivityComparesTheCurrentScreen() {
        val hits = AppSources.kotlinFiles().filter { it.name != "MainActivity.kt" }.filter { Regex("""vm\.screen\s*(==|!=)""").containsMatchIn(it.readText()) }.map { it.name }
        assertEquals(emptyList(), hits, "a screen compares vm.screen: pass it on as the origin only, and let the shell decide")
    }

    @Test fun mainActivityAsksTheContractForTheLayout() {
        val main = code("MainActivity.kt")
        for (need in listOf("UiShellContract.isTopLevel(vm.screen)", "UiShellContract.navTab(vm.screen)", "UiShellContract.layout(", "WidthClass.EXPANDED")) assertTrue(need in main, "MainActivity uses $need")
        assertFalse("vm.screen == \"now\" || vm.screen == \"today\"" in main.substringBefore("when {"), "the old chain of route names that decided the bar is gone")
        assertTrue(main.lines().count { "BottomBar(" in it } == 1 && main.lines().count { "NavRail(" in it } == 1, "both the bar and the rail are placed here, once")
        assertTrue("!wide" in main && "val wide = layout.width == WidthClass.EXPANDED" in main, "the width decides which one")
    }

    @Test fun theContractIsPureAndSplitsAt600() {
        val c = contract
        assertTrue("EXPANDED_FROM_DP = 600" in c && "object UiShellContract" in c, "the width class is defined once")
        for (platform in listOf("android.", "androidx.", "Memory", "Jarvis(")) assertFalse(platform in c, "the contract is pure Kotlin: no $platform")
        assertTrue("d == Destination.QueueSheet -> state" in c && "ShellIntent.OpenQueue -> state.copy(sheet = Destination.QueueSheet)" in c, "the queue sheet opens only through OpenQueue (the pill)")
    }

    @Test fun theManifestKeepsTheFoldOnTheSameScreen() {
        val manifest = AppSources.manifest.readText()
        val main = Regex("""<activity[^>]*\.MainActivity"[^>]*>""", RegexOption.DOT_MATCHES_ALL).find(manifest)?.value ?: ""
        for (flag in listOf("screenSize", "smallestScreenSize", "screenLayout", "orientation")) assertTrue(flag in main, "MainActivity handles $flag itself, so unfolding keeps the page")
    }

    @Test fun theQueuePillStaysBelowTheStatusIcons() {
        fun src(name: String) = com.kbhatiya999.jarvis.core.AppSources.file(name).readText()
        assertTrue(".statusBarsPadding()" in src("QueueSheet.kt"), "the pill row starts below the status bar")
        assertTrue("it.consumeWindowInsets(androidx.compose.foundation.layout.WindowInsets.statusBars)" in src("MainActivity.kt"), "the page does not pad for it twice")
        assertTrue("windowInsetsTopHeight(" !in src("UiKit.kt"), "TopBarFrame's strip must respect consumed insets")
    }

    @Test fun theSheetBesideThePageIsFilledToTheBottom() {
        assertTrue("width(380.dp).fillMaxHeight().well(0.dp)" in com.kbhatiya999.jarvis.core.AppSources.file("MainActivity.kt").readText())
    }
}
