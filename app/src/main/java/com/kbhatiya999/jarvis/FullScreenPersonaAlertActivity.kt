package com.kbhatiya999.jarvis

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import com.kbhatiya999.jarvis.domain.FullScreenRule
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose
import com.kbhatiya999.jarvis.persona.PersonaPacks

/**
 * T119 (ADR-034, ADR-035) The full-screen view on a locked phone, and the one you ask for (T120), in the app's own look: the pack's picture, the words,
 * and Done, Not now, Close under the right thumb. Closing completes nothing. A due one leaves by itself; an asked-for one stays.
 */
class FullScreenPersonaAlertActivity : ComponentActivity() {
    private var isLockedNow by mutableStateOf(false)
    private var activePlanAlarm = false
    private var activeItemId: String? = null
    private var activeNotificationId = 0

    private fun readKeyguardLocked(): Boolean =
        getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true

    private fun refreshPlanAlarmState() {
        isLockedNow = readKeyguardLocked()
        if (activePlanAlarm) {
            val env = GeminiCoachAlarms.readEnvironment(this)
            if (KeptPlan.shouldDefer(env) || KeptPlan.shouldStayQuiet(env)) {
                GeminiCoachAlarms.silenceToQuiet(this, activeItemId, activeNotificationId, KeptPlan.quietReason(env))
                finish()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        refreshPlanAlarmState()
    }

    override fun onResume() {
        super.onResume()
        refreshPlanAlarmState()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        activeItemId = intent.getStringExtra(EXTRA_ITEM)
        activeNotificationId = intent.getIntExtra(EXTRA_NOTIFICATION, 0)
        refreshPlanAlarmState()
    }

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val due = intent.getBooleanExtra(EXTRA_DUE, false)
        val finishedMode = intent.getBooleanExtra(EXTRA_FINISHED, false)
        val planAlarm = intent.getBooleanExtra(EXTRA_PLAN_ALARM, false)
        val kind = when {
            finishedMode -> FullScreenRule.Kind.FINISHED
            due || planAlarm -> FullScreenRule.Kind.DUE
            else -> FullScreenRule.Kind.ASKED
        }
        val sensitive = intent.getBooleanExtra(EXTRA_SENSITIVE, false)
        val itemId = intent.getStringExtra(EXTRA_ITEM)
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION, 0)
        activePlanAlarm = planAlarm
        activeItemId = itemId
        activeNotificationId = notificationId
        isLockedNow = readKeyguardLocked()
        if (planAlarm) {
            // D-139: Explicitly chosen "Must not miss" alarm — never blocked by Fan extras,
            // but strictly silent during calls, driving/car mode, Do Not Disturb, Payment mode, silence, or quiet hours.
            val env = GeminiCoachAlarms.readEnvironment(this)
            if (KeptPlan.shouldDefer(env) || KeptPlan.shouldStayQuiet(env)) {
                GeminiCoachAlarms.silenceToQuiet(this, itemId, notificationId, KeptPlan.quietReason(env))
                finish()
                return
            }
            GeminiCoachAlarms.attachAlarmActivity(this, itemId)
        } else {
            FanExtras.whyPlain(this, kind, sensitive)?.let { why ->
                if (!due && !finishedMode) Toast.makeText(this, why, Toast.LENGTH_LONG).show()
                finish()
                return
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        enableEdgeToEdge()
        ThemeStore.init(this)
        if (!planAlarm) FanExtras.took(this, kind)
        val jarvis = AndroidPlatform.jarvis(this)
        val plugin = jarvis.memory.settings.activePersonaPlugin()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val rawBody = intent.getStringExtra(EXTRA_BODY).orEmpty()
        val laterLabel = intent.getStringExtra(EXTRA_LATER_LABEL)?.takeIf { it.isNotBlank() }
            ?: KeptPlan.ACTION_LATER_LABEL
        val showArt = !planAlarm || FanExtras.on(this)
        val art = if (showArt) PersonaPacks.art(this, plugin.id, PersonaGifPurpose.fromKey(intent.getStringExtra(EXTRA_PURPOSE)).key) else null
        fun clear() { if (notificationId != 0) getSystemService(NotificationManager::class.java).cancel(notificationId) }

        setContent {
            // Without this the buttons take the dark look on a light screen and "Stop reminder" is white on white.
            androidx.compose.runtime.CompositionLocalProvider(
                com.kbhatiya999.jarvis.living.LocalLook provides com.kbhatiya999.jarvis.living.LivingLook.plain(),
            ) {
            MaterialTheme(colorScheme = Ui.palette.colorScheme()) {
                Surface(Modifier.fillMaxSize(), color = Ui.Background) {
                    var ready by remember { mutableStateOf(false) }
                    // 145/40.99: Re-read lock state reactively whenever shown or resumed (not only at creation).
                    val isLocked = isLockedNow
                    val hidden = sensitive && isLocked
                    val planPreview = if (planAlarm && isLocked) {
                        PrivacyPolicy.lockScreenPreview(
                            sensitive = sensitive,
                            ordinaryTitle = "Reminder",
                            ordinaryText = "Unlock to see details",
                        )
                    } else {
                        null
                    }
                    val headline = when {
                        planPreview != null -> planPreview.title
                        hidden -> "Important reminder"
                        finishedMode -> "✓ Finished: $title"
                        else -> title
                    }
                    val body = when {
                        planPreview != null -> planPreview.text
                        hidden -> ""
                        else -> rawBody
                    }
                    if (planAlarm) {
                        BackHandler {
                            GeminiCoachAlarms.silenceToQuiet(this@FullScreenPersonaAlertActivity, itemId, notificationId)
                            finish()
                        }
                        DisposableEffect(Unit) {
                            onDispose {
                                GeminiCoachAlarms.detachAlarmActivity(this@FullScreenPersonaAlertActivity)
                            }
                        }
                    }
                    LaunchedEffect(Unit) {
                        delay(500) // a tap already on its way does nothing
                        ready = true
                        when {
                            planAlarm -> {
                                delay(KeptPlan.ALARM_RING_DURATION_MS)
                                GeminiCoachAlarms.silenceToQuiet(this@FullScreenPersonaAlertActivity, itemId, notificationId)
                                finish()
                            }
                            finishedMode -> { delay(4_000); finish() }
                            due -> { delay(60_000); finish() }
                        }
                    }
                    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            art?.still?.let { StageArt(it, null, moving = false, loop = false, fade = false, description = plugin.displayName) }
                        }
                        Text(headline, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ui.Text)
                        if (body.isNotBlank() && body != headline) Text(body, fontSize = 16.sp, color = Ui.Text)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (planAlarm && itemId != null) {
                                AppButton(KeptPlan.STOP_REMINDER, ButtonKind.Text) {
                                    if (!ready) return@AppButton
                                    sendBroadcast(
                                        Intent(this@FullScreenPersonaAlertActivity, ReminderActionReceiver::class.java)
                                            .setAction(GeminiCoachAlarms.ACTION_STOP)
                                            .putExtra(GeminiCoachAlarms.EXTRA_ITEM_ID, itemId)
                                            .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notificationId),
                                    )
                                    finish()
                                }
                                AppButton(laterLabel, ButtonKind.Secondary) {
                                    if (!ready) return@AppButton
                                    sendBroadcast(
                                        Intent(this@FullScreenPersonaAlertActivity, ReminderActionReceiver::class.java)
                                            .setAction(GeminiCoachAlarms.ACTION_LATER)
                                            .putExtra(GeminiCoachAlarms.EXTRA_ITEM_ID, itemId)
                                            .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notificationId),
                                    )
                                    finish()
                                }
                                if (!hidden) {
                                    AppButton(KeptPlan.ACTION_DONE, ButtonKind.Done) {
                                        if (!ready) return@AppButton
                                        sendBroadcast(
                                            Intent(this@FullScreenPersonaAlertActivity, ReminderActionReceiver::class.java)
                                                .setAction(GeminiCoachAlarms.ACTION_DONE)
                                                .putExtra(GeminiCoachAlarms.EXTRA_ITEM_ID, itemId)
                                                .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notificationId),
                                        )
                                        finish()
                                    }
                                }
                            } else {
                                AppButton("Close", ButtonKind.Text) { if (ready) finish() }
                                if (due) comeBack(System.currentTimeMillis()).first().let { (label, at) ->
                                    AppButton("Not now: $label", ButtonKind.Secondary) {
                                        if (!ready) return@AppButton
                                        jarvis.agent.timedReminders.armForStep(title, at, null, "stage-snooze")
                                        clear()
                                        finish()
                                    }
                                }
                                if (due && itemId != null) AppButton("Done", ButtonKind.Done) {
                                    if (!ready) return@AppButton
                                    sendBroadcast(ReminderActions.doneIntent(this@FullScreenPersonaAlertActivity, itemId, notificationId))
                                    finish()
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }

    companion object {
        const val EXTRA_PURPOSE = "purpose"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SENSITIVE = "sensitive"
        const val EXTRA_BODY = "body"
        const val EXTRA_DUE = "due"
        const val EXTRA_FINISHED = "finished"
        const val EXTRA_ITEM = "item"
        const val EXTRA_NOTIFICATION = "notification"
        const val EXTRA_PLAN_ALARM = "plan_alarm"
        const val EXTRA_LATER_LABEL = "later_label"

        /** T120 Finished full screen after completing a project; unlocked only, leaves by itself after 4 s. */
        fun finished(context: Context, title: String): Intent =
            Intent(context, FullScreenPersonaAlertActivity::class.java)
                .putExtra(EXTRA_FINISHED, true)
                .putExtra(EXTRA_PURPOSE, PersonaGifPurpose.CELEBRATION_DONE.key)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_BODY, "")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** One you ask for, or a preview. */
        fun intent(context: Context, purpose: PersonaGifPurpose, title: String, body: String): Intent =
            Intent(context, FullScreenPersonaAlertActivity::class.java)
                .putExtra(EXTRA_PURPOSE, purpose.key)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_BODY, body)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** A reminder whose time has come, for the locked phone. */
        fun due(context: Context, title: String, body: String, sensitive: Boolean, itemId: String?, notificationId: Int): Intent =
            intent(context, PersonaGifPurpose.URGENCY_NUDGE, title, body)
                .putExtra(EXTRA_DUE, true).putExtra(EXTRA_SENSITIVE, sensitive).putExtra(EXTRA_ITEM, itemId).putExtra(EXTRA_NOTIFICATION, notificationId)

        /** D-139: An explicitly chosen "Must not miss" plan reminder alarm (reuses this screen). */
        fun planAlarm(
            context: Context,
            title: String,
            body: String,
            sensitive: Boolean,
            itemId: String,
            notificationId: Int,
            laterLabel: String,
        ): Intent =
            intent(context, PersonaGifPurpose.URGENCY_NUDGE, title, body)
                .putExtra(EXTRA_PLAN_ALARM, true)
                .putExtra(EXTRA_SENSITIVE, sensitive)
                .putExtra(EXTRA_ITEM, itemId)
                .putExtra(EXTRA_NOTIFICATION, notificationId)
                .putExtra(EXTRA_LATER_LABEL, laterLabel)
    }
}
