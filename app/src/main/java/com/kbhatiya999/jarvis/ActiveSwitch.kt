package com.kbhatiya999.jarvis

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kbhatiya999.jarvis.core.ListenMode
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
 * The one way to turn active mode on or off, used by the chat screen and the Active mode screen. Turning it on asks for the microphone (and, on
 * Android 13 and newer, notifications) first, then starts the service; turning it off stops it. [enabled] follows the real state: it is checked
 * when the screen comes back to the front and every second or so, since the service can stop by itself (the phone refuses a background start).
 */
@Composable
internal fun rememberActiveSwitch(vm: JarvisViewModel): ActiveSwitch {
    val context = LocalContext.current
    val settings = vm.settings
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

    fun turnOn() {
        settings.activeEnabled = true
        ActiveModeService.start(context)
        enabled = true
    }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true || granted(context, Manifest.permission.RECORD_AUDIO)) turnOn()
    }

    val switch = ActiveSwitch(enabled, hyper && enabled, { on ->
        if (on) {
            val needed = buildList {
                if (!granted(context, Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (needed.isEmpty()) turnOn() else permissions.launch(needed.toTypedArray())
        } else {
            settings.activeEnabled = false
            settings.hyper = false
            ActiveModeService.stop(context)
            enabled = false
            hyper = false
        }
    }, { on ->
        // Hyper listens all the time: it needs active mode's service, and takes effect at the service's next look at its microphone.
        settings.hyper = on
        hyper = on
        if (on && !(settings.activeEnabled && ActiveModeService.running)) {
            val needed = buildList {
                if (!granted(context, Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (needed.isEmpty()) turnOn() else permissions.launch(needed.toTypedArray())
        } else ActiveModeService.refreshWake(context)
    })
    return switch
}

internal fun granted(context: android.content.Context, permission: String) =
    androidx.core.content.ContextCompat.checkSelfPermission(context, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
