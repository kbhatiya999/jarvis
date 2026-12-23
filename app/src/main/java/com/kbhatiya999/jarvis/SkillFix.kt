package com.kbhatiya999.jarvis

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kbhatiya999.jarvis.core.memory.Contract

/** T74 The one next step for an out-of-date Gemini skill, shared by Hand over and the Skill screen so neither sends the person to the other. */
internal class SkillFix(
    /** What has happened so far, in plain words; null before anything was asked. */
    val line: String?,
    /** The one button's words and action; null once Gemini has confirmed. */
    val label: String?,
    val run: () -> Unit,
    /** True when Gemini was asked or the skill recreated, so doing it over is offered as a quiet second choice. */
    val canRedo: Boolean,
)

@Composable
internal fun rememberSkillFix(vm: JarvisViewModel, openSkill: () -> Unit): SkillFix {
    val context = LocalContext.current
    val setup = vm.jarvis.app.setup
    val settings = vm.jarvis.app.choices.live()
    val helperOn = rememberA11yOn()
    val ws = setup.workingSet.observe()?.takeIf { setup.currentWorkingSet() != null }
    val expected = Contract.EXPECTED_SKILL_VERSION
    val version = ws?.takeIf { it.ready }?.handshake?.skillVersion ?: 0
    val store = remember { context.getSharedPreferences("screens", Context.MODE_PRIVATE) }
    var asked by remember { mutableStateOf(store.getInt("asked_skill", 0) == expected) }
    var failed by remember { mutableStateOf<String?>(null) }
    // Said once: the key is dropped as soon as "Done" has been shown.
    val done = remember(version) {
        (version >= expected && store.getInt("asked_skill", 0) == expected).also { if (it) store.edit().remove("asked_skill").apply() }
    }
    if (version >= expected) return SkillFix(if (done) "Done. Gemini is up to date." else null, null, {}, false)
    val pending = settings.skillPendingVerify || asked
    val check = {
        val note = vm.jarvis.app.handover.reconnectJarvisMemory()
        if ("could not" in note.lowercase() || "cannot" in note.lowercase() || "Accessibility" in note) failed = note
        else { failed = null; asked = true; store.edit().putInt("asked_skill", expected).apply() }
    }
    return when {
        !pending -> SkillFix(null, "Update Gemini", openSkill, false)
        !helperOn -> SkillFix("Jarvis needs its accessibility switch to check Gemini.", "Turn it on", { openAccessibilitySettings(context) }, true)
        asked -> SkillFix(failed ?: "Asked Gemini. It has not confirmed yet.", "Try again", check, true)
        else -> SkillFix(failed ?: "The new skill is in place. Gemini has not confirmed it yet.", "Check Gemini now", check, true)
    }
}
