package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.core.memory.Preflight
import kotlinx.coroutines.delay

/** Active mode as a switch: whether it is on now (the service is running and was turned on), and a way to turn it on or off. */
internal class ActiveSwitch(val enabled: Boolean, val hyper: Boolean, val set: (Boolean) -> Unit, val setHyper: (Boolean) -> Unit) {
    /** 10/5.3: off, active or hyper: what the microphone is doing for Jarvis now. */
    val mode: ListenMode get() = ListenMode.of(enabled, hyper)

    /** One tap on the mode icon: off, then active, then hyper, then off again. */
    fun cycle() = when (mode.next()) {
        ListenMode.OFF -> set(false)
        ListenMode.ACTIVE -> if (mode == ListenMode.OFF) set(true) else setHyper(false)
        ListenMode.HYPER -> setHyper(true)
    }

    fun choose(m: ListenMode) = when (m) {
        ListenMode.OFF -> set(false)
        ListenMode.ACTIVE -> if (enabled) setHyper(false) else set(true)
        ListenMode.HYPER -> setHyper(true)
    }
}

/**
 * The one way to turn active mode on or off, used by the chat screen, Voice, Proactive, and RoutineScreen.
 * Turning Active or Hyper on runs through [rememberPreflightGate] so missing Mic, Notifications, or the
 * 40 MB offline speech model (for Hyper) open the pre-flight sheet instead of failing silently.
 */
@Composable
internal fun rememberActiveSwitch(vm: JarvisViewModel): ActiveSwitch {
    val context = LocalContext.current
    val settings = vm.settings
    val gate = rememberPreflightGate(vm)
    var enabled by remember { mutableStateOf(settings.activeEnabled && ActiveModeService.running) }
    var hyper by remember { mutableStateOf(settings.hyper) }

    LifecycleResumeEffect(Unit) {
        enabled = settings.activeEnabled && ActiveModeService.running
        hyper = settings.hyper
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        while (true) {
            enabled = settings.activeEnabled && ActiveModeService.running
            hyper = settings.hyper
            delay(1_000)
        }
    }

    fun applyActive(hyperMode: Boolean) {
        settings.activeEnabled = true
        settings.hyper = hyperMode
        hyper = hyperMode
        if (ActiveModeService.running) ActiveModeService.refreshWake(context)
        else ActiveModeService.start(context)
        enabled = true
        PhoneAbilitiesController.onModeEnabled(context)
    }

    return ActiveSwitch(
        enabled = enabled,
        hyper = hyper && enabled,
        set = { on ->
            if (on) {
                if (!AndroidPlatform.payment) { // 107/1.1 Payment mode: nothing listens
                    gate.checkAndApply(Preflight.Target.ACTIVE_MODE) { applyActive(hyperMode = false) }
                }
            } else {
                settings.activeEnabled = false
                settings.hyper = false
                ActiveModeService.stop(context)
                enabled = false
                hyper = false
                PhoneAbilitiesController.onExplicitStop(context)
            }
        },
        setHyper = { on ->
            if (on) {
                if (!AndroidPlatform.payment) { // 107/1.1 Payment mode: nothing listens
                    gate.checkAndApply(Preflight.Target.HYPER_MODE) { applyActive(hyperMode = true) }
                }
            } else {
                settings.hyper = false
                hyper = false
                ActiveModeService.refreshWake(context)
                PhoneAbilitiesController.bump()
            }
        },
    )
}

internal fun granted(context: android.content.Context, permission: String) =
    androidx.core.content.ContextCompat.checkSelfPermission(context, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
