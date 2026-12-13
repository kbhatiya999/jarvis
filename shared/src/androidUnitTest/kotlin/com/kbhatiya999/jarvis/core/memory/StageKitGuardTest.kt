package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import com.kbhatiya999.jarvis.core.CoachSources
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 76/6.1 to 76/6.5 The persona stage: its rules are pure Kotlin in `:core-coach` (`StageKit`, `StageLevels`), the screen has no buttons (owner rule, 2026-12-12), sound is off by default and goes through
 * `AudioFocus`, motion is Reduced by default and Still when the system removes animations, and the levels come from audio the app owns.
 */
class StageKitGuardTest {
    private fun code(name: String) = AppSources.file(name).readLines().filterNot { val t = it.trim(); t.startsWith("*") || t.startsWith("//") || t.startsWith("/*") }.joinToString("\n")
    private fun core(name: String) = CoachSources.of("../core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/stage/$name").readText()

    @Test fun theStageRulesArePureKotlin() {
        for (f in listOf("StageKit.kt", "StageLevels.kt")) for (bad in listOf("import android", "import androidx", "Memory", "Random", "System.currentTimeMillis")) assertFalse(bad in core(f), "$f is pure: no $bad")
        assertTrue("val DEFAULT = REDUCED" in core("StageKit.kt") && "if (systemAnimationsOff || batterySaver) STILL else chosen" in core("StageKit.kt"), "Reduced by default; the system forces Still")
        assertTrue("val soundEnabled: Boolean = false" in core("StageKit.kt") && "val ambientEnabled: Boolean = false" in core("StageKit.kt"), "sound and ambient motion are off by default")
    }

    @Test fun theStageScreenHasNoButtonsAndOffersTheGesturesToTalkBackToo() {
        val s = code("StageScreen.kt")
        for (button in listOf("Button(", "AppButton(", "IconButton(", "Chip(", "FloatingActionButton", "clickable(", "TextButton(")) assertFalse(button in s, "the stage has no $button")
        for (label in listOf("Play MJ Quote", "Stage alert", "Shuffle GIF")) assertFalse("\"$label\"" in s, "the old stage control $label is gone")
        assertTrue("BackHandler { vm.closeScreen() }" in s, "Back returns to the page before, it does not leave the app")
        assertTrue("detectTapGestures" in s && "detectVerticalDragGestures" in s && "onLongPress" in s, "tap, swipe up and long press")
        assertTrue("customActions" in s && "CustomAccessibilityAction(\"Open Today\"" in s && "CustomAccessibilityAction(\"Persona settings\"" in s && "CustomAccessibilityAction(\"Pulse the persona\"" in s, "TalkBack gets the same three actions")
        assertTrue("StageEvents.events.collect" in s && "StageKit.cue(" in s && "StageLevels.output" in s && "StageLevels.input" in s, "cues and levels drive the picture")
    }

    @Test fun soundIsGatedByTheCueAndAudioFocus() {
        val s = code("StageSound.kt")
        assertTrue("if (!cue.sound || CallPath.active || AndroidPlatform.stealth) return" in s && "AudioFocus.acquire(" in s && "AudioFocus.release(" in s, "no sound unless the cue allows it; focus is asked and given back")
        assertTrue("StageSound.play(context, cue, cueArt.audio)" in code("StageScreen.kt"))
    }

    @Test fun theLevelsComeFromAudioTheAppOwns() {
        assertTrue("StageLevels.feedInput(chunk)" in code("MicHub.kt"), "the mic recording feeds the input level")
        assertTrue("StageLevels.feedOutput(pcm)" in code("AndroidAudio.kt"), "the audio the app plays feeds the output level")
        assertFalse("Visualizer" in code("AndroidAudio.kt") + code("MicHub.kt") + code("StageScreen.kt"), "no Visualizer, so no extra permission")
    }

    @Test fun theMotionSettingsAreStoredAndCalmByDefault() {
        val settings = java.io.File("../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/MemorySettings.kt").readText()
        assertTrue("store.get(\"stage_sound\") == \"true\"" in settings && "store.get(\"stage_ambient\") == \"true\"" in settings && "MotionTier.parse(store.get(\"stage_motion\"))" in settings)
        assertTrue("Block(\"Stage\")" in code("AppearanceScreen.kt") && "stageSound" in code("AppearanceScreen.kt"), "the choices are under Appearance, in Look and Language")
        assertTrue("MotionTier.effective(" in code("StageEnvironment.kt") && "ANIMATOR_DURATION_SCALE" in code("StageEnvironment.kt") && "isPowerSaveMode" in code("StageEnvironment.kt"))
    }

    @Test fun aDoneTickIsTheTaskDoneCueOnlyWhenItSucceeded() {
        val tick = MemorySources.code().substringAfter("suspend fun tick(").substringBefore("suspend fun later(")
        assertTrue("if (it.ok)" in tick && "StageEvents.emit(CoachStageEvent.TaskDone)" in tick.substringAfter("if (it.ok)"))
    }

    @Test fun theStageDrawsThePackAndEveryPurposeHasAnEmitter() {
        val screen = code("StageScreen.kt")
        assertTrue("PersonaPacks.art(" in screen && "StageArt(" in screen && "StageEvents.takePending()" in screen)
        val art = code("StageArt.kt")
        assertTrue("Build.VERSION_CODES.P" in art && "BitmapFactory.decodeFile" in art && "tween(250)" in art, "animation from API 28, a still picture below")
        val service = code("ActiveModeService.kt")
        assertTrue("CoachStageEvent.FocusStart" in service && "CoachStageEvent.CalmRecovery" in service)
    }

    @Test fun startingTheAppNeverWritesTheThemeFromABackgroundThread() {
        assertTrue("runOnUiThread { com.kbhatiya999.jarvis.persona.PersonaPacks.sync(" in code("MainActivity.kt"), "the pack sync changes settings, so it runs on the main thread")
        assertTrue("if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) ThemeStore.applyPersonaTheme(theme) else mainHandler.post" in code("AndroidPlatform.kt"))
    }

    @Test fun nowHasNoManualStageButtonsAndAnEmptyPackBorrowsTheVaultPortrait() {
        for (label in listOf("Play MJ Quote", "Stage alert")) assertFalse("\"$label\"" in code("NowScreen.kt"), "Now no longer has $label")
        val stage = code("StageScreen.kt")
        assertTrue("PersonaPhotoRotator.cachedEntries(" in code("StageArt.kt") && "borrowedPortrait(" in stage && "borrowed.takeUnless { packArt || stealth }" in stage, "the vault photo only when the pack has none")
        assertTrue("if (tier != MotionTier.STILL)" in stage, "no motion on the art in Still")
        assertFalse(".safeDrawingPadding(),\n        contentAlignment" in stage, "the art reaches the screen edges; only the words keep clear of the bars")
    }

    @Test fun chatAndTheStageAlertHaveNoManualMediaButtons() {
        for (file in listOf("ChatScreen.kt", "FullScreenPersonaAlertActivity.kt")) for (label in listOf("Play MJ Quote", "Shuffle GIF")) assertFalse("\"$label\"" in code(file), "$label is gone from $file")
    }
}
