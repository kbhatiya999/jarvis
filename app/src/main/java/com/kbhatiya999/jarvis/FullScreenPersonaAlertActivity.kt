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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose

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

        setContent {
            val palette = Ui.palette
            MaterialTheme(colorScheme = palette.colorScheme()) {
                Surface(Modifier.fillMaxSize(), color = Ui.Background) {
                    var shuffleTick by remember { mutableIntStateOf(0) }
                    var audioStatus by remember { mutableStateOf<String?>(null) }
                    val quoteLine = remember(plugin.id, purpose) {
                        plugin.audio?.sampleCatchphrases?.firstOrNull()
                            ?: plugin.uiCopy?.motto
                            ?: "Make it magic."
                    }

                    DisposableEffect(Unit) {
                        onDispose { PersonaAudioVault.stopPlayback() }
                    }

                    Column(
                        Modifier
                            .fillMaxSize()
                            .safeDrawingPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Chip(plugin.badgeLabel ?: plugin.displayName, ChipKind.Warn)
                            Chip(purpose.label, if (purpose == PersonaGifPurpose.URGENCY_NUDGE) ChipKind.Bad else ChipKind.Ok)
                        }

                        AppCard(tone = if (purpose == PersonaGifPurpose.URGENCY_NUDGE) CardTone.Highlight else CardTone.Plain) {
                            PersonaGifView(
                                plugin = plugin,
                                purpose = purpose,
                                shuffleTick = shuffleTick,
                                localGifFolderUri = settings.personaGifFolder(plugin.id),
                                localPhotoFolderUri = settings.personaPhotoFolder(plugin.id),
                                modifier = Modifier
                                    .widthIn(max = 210.dp)
                                    .aspectRatio(9f / 16f)
                                    .align(Alignment.CenterHorizontally)
                                    .clip(RoundedCornerShape(14.dp)),
                            ) {
                                shuffleTick++
                            }
                            Text(headline, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ui.Accent)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Chip("VIP Super Coach → Jarvis", ChipKind.Warn)
                                HorizontalDivider(color = Ui.Accent, modifier = Modifier.weight(1f))
                            }
                            Text(body, fontSize = 16.sp, color = Ui.Text)
                            Text("\u201C$quoteLine\u201D", fontSize = 14.sp, color = Ui.Muted)
                            audioStatus?.let { Text(it, fontSize = 12.sp, color = Ui.Accent) }
                        }

                        AppCard {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AppButton("Play MJ Quote", ButtonKind.Primary) {
                                    val (sMs, eMs) = settings.personaAudioTrim(plugin.id)
                                    PersonaAudioVault.playNextOrSpeak(
                                        this@FullScreenPersonaAlertActivity,
                                        plugin.id,
                                        plugin.audio,
                                        settings.personaAudioFolder(plugin.id),
                                        sMs,
                                        eMs,
                                    ) { audioStatus = it }
                                }
                                AppButton("Shuffle GIF", ButtonKind.Secondary) { shuffleTick++ }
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
