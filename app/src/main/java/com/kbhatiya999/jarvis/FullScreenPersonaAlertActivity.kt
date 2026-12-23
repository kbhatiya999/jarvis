package com.kbhatiya999.jarvis

import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import com.kbhatiya999.jarvis.domain.FullScreenRule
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
    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val due = intent.getBooleanExtra(EXTRA_DUE, false)
        val finishedMode = intent.getBooleanExtra(EXTRA_FINISHED, false)
        val kind = when {
            finishedMode -> FullScreenRule.Kind.FINISHED
            due -> FullScreenRule.Kind.DUE
            else -> FullScreenRule.Kind.ASKED
        }
        val sensitive = intent.getBooleanExtra(EXTRA_SENSITIVE, false)
        FanExtras.whyPlain(this, kind, sensitive)?.let { why ->
            if (!due && !finishedMode) Toast.makeText(this, why, Toast.LENGTH_LONG).show()
            finish()
            return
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
        FanExtras.took(this, kind)
        val jarvis = AndroidPlatform.jarvis(this)
        val plugin = jarvis.memory.settings.activePersonaPlugin()
        // 145/5.2 asked when the screen is shown, not when the notice was posted
        val hidden = sensitive && getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val headline = when {
            hidden -> "Important reminder"
            finishedMode -> "✓ Finished: $title"
            else -> title
        }
        val body = if (hidden) "" else intent.getStringExtra(EXTRA_BODY).orEmpty()
        val itemId = intent.getStringExtra(EXTRA_ITEM)
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION, 0)
        val art = PersonaPacks.art(this, plugin.id, PersonaGifPurpose.fromKey(intent.getStringExtra(EXTRA_PURPOSE)).key)
        fun clear() { if (notificationId != 0) getSystemService(NotificationManager::class.java).cancel(notificationId) }

        setContent {
            MaterialTheme(colorScheme = Ui.palette.colorScheme()) {
                Surface(Modifier.fillMaxSize(), color = Ui.Background) {
                    var ready by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        delay(500) // a tap already on its way does nothing
                        ready = true
                        if (finishedMode) { delay(4_000); finish() }
                        else if (due) { delay(60_000); finish() }
                    }
                    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            art?.still?.let { StageArt(it, null, moving = false, loop = false, fade = false, description = plugin.displayName) }
                        }
                        Text(headline, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ui.Text)
                        if (body.isNotBlank() && body != headline) Text(body, fontSize = 16.sp, color = Ui.Text)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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

    companion object {
        const val EXTRA_PURPOSE = "purpose"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SENSITIVE = "sensitive"
        const val EXTRA_BODY = "body"
        const val EXTRA_DUE = "due"
        const val EXTRA_FINISHED = "finished"
        const val EXTRA_ITEM = "item"
        const val EXTRA_NOTIFICATION = "notification"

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
    }
}
