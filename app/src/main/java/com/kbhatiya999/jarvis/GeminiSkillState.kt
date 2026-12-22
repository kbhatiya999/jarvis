package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.SkillUpdate

@Composable
internal fun skillDisplay(vm: JarvisViewModel): Pair<SkillUpdate.Display, com.kbhatiya999.jarvis.core.memory.Contract.Handshake?> {
    val setup = vm.jarvis.app.setup
    val settings = vm.jarvis.app.choices.live()
    val ws = setup.workingSet.observe()?.takeIf { setup.currentWorkingSet() != null }
    val status = SkillUpdate.status(ws?.handshake, known = ws != null && ws.ready)
    return SkillUpdate.describe(ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested).copy(status = status) to ws?.handshake
}

/** 34/1.2 True while a newer Gemini skill is waiting: the dot on the Gemini tab. */
@Composable
fun geminiUpdateWaiting(vm: JarvisViewModel): Boolean = SkillUpdate.updateWaiting(skillDisplay(vm).first.status)

/** 36/1.2 The dot on Sync in Settings: a newer skill is waiting, something waits to be handed over, or Aura is signed out. */
@Composable
fun geminiTabBadge(vm: JarvisViewModel): Boolean {
    val queue = vm.jarvis.app.queue
    val choices = vm.jarvis.app.choices.live()
    return geminiUpdateWaiting(vm) || queue.backlog().any || choices.memoryState == MemoryState.NO_LOGIN
}
