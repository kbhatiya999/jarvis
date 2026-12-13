package com.kbhatiya999.jarvis

import com.kbhatiya999.jarvis.core.stage.CoachStageEvent
import com.kbhatiya999.jarvis.core.stage.StageEvents
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kbhatiya999.jarvis.core.WakeAction
import kotlinx.coroutines.delay

/** What the Wake button in the bottom bar shows ([awake]) and does ([onTap]). */
internal class WakeButtonState(val awake: Boolean, val onTap: () -> Unit)

/**
 * The Wake button (09/3.6): wakes Jarvis up from any screen, like saying "Jarvis wake up". What a tap does is [WakeAction.next] (tested in shared): turn active mode on first when it is off (the same
 * permission path as the chat bar's person icon, [rememberActiveSwitch]) and wake once the service is up; wake it when it is on and idle; put it to sleep while a conversation is going; stop the
 * chat's own Talk while that listens. Whether a conversation is going is read from the service about twice a second, as the active switch reads its own state.
 */
@Composable
internal fun rememberWakeButton(vm: JarvisViewModel): WakeButtonState {
    val context = LocalContext.current
    val activeSwitch = rememberActiveSwitch(vm)
    var awake by remember { mutableStateOf(ActiveModeService.awake) }
    var wakeWhenUp by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            awake = ActiveModeService.awake
            delay(500)
        }
    }
    // Active mode was off: once the service is running, wake it (and give up if the permission is refused and it never starts).
    LaunchedEffect(wakeWhenUp, activeSwitch.enabled) {
        if (!wakeWhenUp) return@LaunchedEffect
        val until = System.currentTimeMillis() + 20_000L
        while (System.currentTimeMillis() < until) {
            if (activeSwitch.enabled && ActiveModeService.running) {
                delay(400)
                ActiveModeService.wake(context)
                break
            }
            delay(300)
        }
        wakeWhenUp = false
    }
    return WakeButtonState(awake = WakeAction.isAwake(awake, vm.listening)) {
        when (WakeAction.next(activeSwitch.enabled, awake, vm.listening)) {
            WakeAction.STOP_CHAT -> vm.toggleVoice()
            WakeAction.SLEEP -> ActiveModeService.sleep(context)
            WakeAction.WAKE -> { StageEvents.emit(CoachStageEvent.Wake); ActiveModeService.wake(context) } // 81/1.1 the entrance on Now
            WakeAction.ENABLE_AND_WAKE -> { wakeWhenUp = true; StageEvents.emit(CoachStageEvent.Wake); activeSwitch.set(true) }
        }
    }
}
