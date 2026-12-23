package com.kbhatiya999.jarvis.living

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.core.ConversationFeed
import com.kbhatiya999.jarvis.core.ConversationState
import com.kbhatiya999.jarvis.core.SpeakerWho

/**
 * 114/1.1 One- or two-line subtitle above the orb on every screen of the living shell while a talk is on or a line is being spoken.
 * Observes [ConversationFeed] only; shows nothing in Payment mode or on a locked screen; has no pointer handlers so it never steals touches from the orb.
 */
@Composable
fun ConversationSubtitle(
    payment: Boolean,
    modifier: Modifier = Modifier,
) {
    if (payment) return
    val locked = rememberIsScreenLocked()
    if (locked) return
    val snapshot by ConversationFeed.snapshot.collectAsState()
    if (!snapshot.active) return

    val look = LocalLook.current
    val current = snapshot.currentLine
    val text = when {
        current != null && current.text.isNotBlank() -> {
            val prefix = if (current.who == SpeakerWho.YOU) "You: " else "Jarvis: "
            prefix + current.text.trim()
        }
        snapshot.state == ConversationState.Listening -> "Listening…"
        snapshot.state == ConversationState.Thinking -> "Thinking…"
        snapshot.state == ConversationState.Speaking -> "Speaking…"
        else -> return
    }
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, bottom = ORB_LIFT + ORB + 14.dp)
            .widthIn(max = 520.dp)
            .clip(shape)
            .background(look.sheet.copy(alpha = 0.88f))
            .border(1.dp, look.line, shape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            style = LivingType.body,
            color = if (current?.cutOff == true) look.muted else look.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { contentDescription = text },
        )
    }
}

@Composable
internal fun rememberIsScreenLocked(): Boolean {
    val context = LocalContext.current
    val km = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    var locked by remember(km) { mutableStateOf(km?.isKeyguardLocked == true) }
    DisposableEffect(context, km) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                locked = km?.isKeyguardLocked == true
            }
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        locked = km?.isKeyguardLocked == true
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
            }
        }
    }
    return locked
}
