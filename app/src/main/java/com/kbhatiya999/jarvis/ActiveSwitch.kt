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
import kotlinx.coroutines.delay

/** Active mode as a switch: whether it is on now (the service is running and was turned on), and a way to turn it on or off. */
internal class ActiveSwitch(val enabled: Boolean, val set: (Boolean) -> Unit)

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

    LifecycleResumeEffect(Unit) {
        enabled = settings.activeEnabled && ActiveModeService.running
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        while (true) {
            enabled = settings.activeEnabled && ActiveModeService.running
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

    return ActiveSwitch(enabled) { on ->
        if (on) {
            val needed = buildList {
                if (!granted(context, Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (needed.isEmpty()) turnOn() else permissions.launch(needed.toTypedArray())
        } else {
            settings.activeEnabled = false
            ActiveModeService.stop(context)
            enabled = false
        }
    }
}

internal fun granted(context: android.content.Context, permission: String) =
    androidx.core.content.ContextCompat.checkSelfPermission(context, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
