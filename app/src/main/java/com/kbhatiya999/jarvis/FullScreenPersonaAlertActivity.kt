package com.kbhatiya999.jarvis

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
import com.kbhatiya999.jarvis.core.memory.StealthMask
import com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose
import com.kbhatiya999.jarvis.persona.PersonaPacks

/**
 * Plan 75b (#34): Full-screen lock-screen Stage Alert Activity launched via
 * `NotificationCompat.setFullScreenIntent` (or previewed in Settings -> Persona plugins)
 * when a non-default persona is active.
 */
class FullScreenPersonaAlertActivity : ComponentActivity() {
    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            )
        }
        enableEdgeToEdge()
        ThemeStore.init(this)
        val jarvis = AndroidPlatform.jarvis(this)
        val settings = jarvis.memory.settings
        val plugin = settings.activePersonaPlugin()
        val purpose = PersonaGifPurpose.fromKey(intent.getStringExtra(EXTRA_PURPOSE))
        val headline = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: when (purpose) {
                PersonaGifPurpose.URGENCY_NUDGE -> "Showtime Countdown"
                PersonaGifPurpose.WAKE_GREETING -> "${plugin.displayName} Stage Wake"
                PersonaGifPurpose.CELEBRATION_DONE -> "Standing Ovation!"
                else -> "${plugin.displayName} Stage Check-In"
            }
        val body = intent.getStringExtra(EXTRA_BODY)?.takeIf { it.isNotBlank() }
            ?: plugin.audio?.sampleCatchphrases?.firstOrNull()
            ?: plugin.uiCopy?.motto?.takeIf { it.isNotBlank() }
            ?: "Step into the spotlight and lock in your next move."

        val hidden = settings.stealthMode // 76/8.1 generic words, no art, no persona; the snooze still keeps the real headline
        val art = if (hidden) null else PersonaPacks.art(this, plugin.id, purpose.key)

        setContent {
            val palette = Ui.palette
            MaterialTheme(colorScheme = palette.colorScheme()) {
                Surface(Modifier.fillMaxSize(), color = Ui.Background) {
                    var shuffleTick by remember { mutableIntStateOf(0) }
                    Box(Modifier.fillMaxSize()) {
                        // the pack's 9:16 art, the whole screen, cropped from the top; a pack with no still keeps the clip or photo view
                        val still = art?.still
                        if (still != null) {
                            StageArt(still, null, moving = false, loop = false, fade = false, description = plugin.displayName)
                        } else if (!hidden) {
                            PersonaGifView(
                                plugin = plugin,
                                purpose = purpose,
                                shuffleTick = shuffleTick,
                                localGifFolderUri = settings.personaGifFolder(plugin.id),
                                localPhotoFolderUri = settings.personaPhotoFolder(plugin.id),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                shuffleTick++
                            }
                        }
                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Ui.Background.copy(alpha = 0f), Ui.Background.copy(alpha = 0.85f), Ui.Background)))
                            .safeDrawingPadding()
                            .padding(start = 20.dp, end = 20.dp, top = 48.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(if (hidden) StealthMask.NOTE_TITLE else headline, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ui.Accent)
                        Text(if (hidden) StealthMask.NOTE_TEXT else body, fontSize = 16.sp, color = Ui.Text)

                        AppCard {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AppButton("Lock It In", ButtonKind.Done) {
                                    jarvis.memory.markAttentionAction()
                                    getSystemService(NotificationManager::class.java).cancel(AndroidProactive.NOTE_TALK)
                                    startActivity(
                                        Intent(this@FullScreenPersonaAlertActivity, MainActivity::class.java)
                                            .putExtra(MainActivity.EXTRA_OPEN, "now")
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                                    )
                                    finish()
                                }
                                AppButton("Snooze 15m", ButtonKind.Danger) {
                                    jarvis.agent.timedReminders.armForStep(
                                        headline,
                                        System.currentTimeMillis() + 15 * 60_000L,
                                        null,
                                        "stage-snooze",
                                    )
                                    getSystemService(NotificationManager::class.java).cancel(AndroidProactive.NOTE_TALK)
                                    Toast.makeText(this@FullScreenPersonaAlertActivity, "Snoozed 15 min", Toast.LENGTH_SHORT).show()
                                    finish()
                                }
                                AppButton("Dismiss", ButtonKind.Text) {
                                    getSystemService(NotificationManager::class.java).cancel(AndroidProactive.NOTE_TALK)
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
        const val EXTRA_BODY = "body"

        fun intent(context: Context, purpose: PersonaGifPurpose, title: String, body: String): Intent =
            Intent(context, FullScreenPersonaAlertActivity::class.java)
                .putExtra(EXTRA_PURPOSE, purpose.key)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_BODY, body)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
