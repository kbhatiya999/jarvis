package com.kbhatiya999.jarvis.setup

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.kbhatiya999.jarvis.core.setup.AutomationMode
import com.kbhatiya999.jarvis.core.setup.AutomationRunner
import com.kbhatiya999.jarvis.core.setup.IntentKind
import com.kbhatiya999.jarvis.core.setup.OptIn
import com.kbhatiya999.jarvis.core.setup.RunPolicy
import com.kbhatiya999.jarvis.core.setup.RunResult
import com.kbhatiya999.jarvis.core.setup.SetupStep

/**
 * 78/1.4 The Android half of setup. It runs a step only with the person's tap for that step ([RunPolicy.mayRun]).
 * `AUTO_INTENT` steps that are one system screen start it; the ones that need an Activity (the permission prompt, the Aura sign-in) and every
 * `AUTO_ACCESSIBILITY` step answer [RunResult.NEEDS_USER]: the screen named by the step's route hosts that run (the existing Gemini and Google Home drives).
 * Nothing here taps a third party's button: [RunPolicy.isThirdPartyConsent] is what every accessibility drive asks before it clicks.
 */
class AndroidAutomationRunner(private val context: Context) : AutomationRunner {
    override suspend fun run(step: SetupStep, optIn: OptIn?): RunResult {
        if (!RunPolicy.mayRun(step, optIn)) return RunResult.DECLINED
        return when (step.mode) {
            AutomationMode.AUTO_INTENT -> {
                val intent = step.intent?.let { intentFor(context, it) } ?: return RunResult.NEEDS_USER
                try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); RunResult.STARTED } catch (_: ActivityNotFoundException) { RunResult.NEEDS_USER }
            }
            AutomationMode.AUTO_ACCESSIBILITY -> RunResult.NEEDS_USER
            else -> RunResult.UNSUPPORTED
        }
    }

    companion object {
        /** The system screen of an intent step; null for the ones an Activity must start. */
        fun intentFor(context: Context, kind: IntentKind): Intent? = when (kind) {
            IntentKind.IGNORE_BATTERY_OPTIMIZATIONS -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            IntentKind.ACCESSIBILITY_SETTINGS -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            IntentKind.NOTIFICATION_SETTINGS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            IntentKind.ASSISTANT_SETTINGS -> Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            IntentKind.REQUEST_PERMISSIONS, IntentKind.OAUTH_SIGN_IN -> null
        }
    }
}
