package com.kbhatiya999.jarvis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import com.kbhatiya999.jarvis.core.stage.CoachStageEvent
import com.kbhatiya999.jarvis.core.stage.StageEvents
import com.kbhatiya999.jarvis.core.stage.StageKit
import com.kbhatiya999.jarvis.core.stage.StageLevels
import com.kbhatiya999.jarvis.core.stage.StageMorph
import com.kbhatiya999.jarvis.core.stage.StagePurpose
import com.kbhatiya999.jarvis.persona.PersonaPacks
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onSubscription

/** 81/1.1 Whether the app has had its wake greeting since the process started (the stage or the Now page shows it, not both). */
internal object LivingStage {
    var woke = false
}

/**
 * 81/1.1 The living stage behind the Now page: when the app wakes or a task is marked done, the persona's art comes in once, over the page (it takes no touches), and dissolves into a dimmed
 * backdrop behind it. The rules are [StageMorph]'s; the picture is a still, so nothing loops.
 */
@Composable
fun NowStageBackdrop(vm: JarvisViewModel, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings = vm.jarvis.memory.settings.live()
    val personaId = settings.activePersonaPluginId

    // Battery Saver and "remove animations" are not Compose state: look again when the app comes back or the saver is switched
    var phoneTick by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { phoneTick++ }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) { phoneTick++ }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    val plan = remember(phoneTick, personaId, settings.stealthMode, settings.stageMotion) {
        StageMorph.plan(
            defaultPersona = personaId == PersonaPluginRegistry.DEFAULT_ID,
            stealth = settings.stealthMode,
            batterySaver = StageEnvironment.batterySaver(context),
            tier = StageEnvironment.context(context, settings, quiet = false).tier,
        )
    }

    var picture by remember(personaId) { mutableStateOf<ImageBitmap?>(null) }
    val veil = remember { Animatable(0f) }

    LaunchedEffect(personaId, plan) {
        veil.snapTo(0f)
        if (!plan.backdrop) return@LaunchedEffect
        picture = personaPicture(context, settings, personaId, StagePurpose.RANDOM_STAGE.key)
        if (!plan.entrance) return@LaunchedEffect

        // a task done while neither the stage nor Now was open waits on the bus; any other held moment goes back to wait for the stage
        val held = StageEvents.takePending()
        if (held != null && !StageMorph.entersOn(held)) StageEvents.emit(held)
        val first = held?.takeIf(StageMorph::entersOn) ?: CoachStageEvent.Wake.takeUnless { LivingStage.woke }
        LivingStage.woke = true

        StageEvents.events.onSubscription { if (first != null) emit(first) }.filter(StageMorph::entersOn).collectLatest { event ->
            val quiet = CallPath.active || StageLevels.input.value > 0.02f || StageLevels.output.value > 0.02f
            val cue = StageKit.cue(event, StageEnvironment.context(context, settings, quiet))
            picture = personaPicture(context, settings, personaId, cue.purpose.key)
            StageSound.play(context, cue, PersonaPacks.art(context, personaId, cue.purpose.key).audio)
            if (picture == null) return@collectLatest
            veil.animateTo(StageMorph.ENTRANCE_ALPHA, tween(StageMorph.ENTER_MS))
            delay(StageMorph.HOLD_MS)
            veil.animateTo(0f, tween(StageMorph.DISSOLVE_MS))
        }
    }

    Box(Modifier.fillMaxSize()) {
        val art = picture.takeIf { plan.backdrop }
        if (art != null) Image(
            art, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
            modifier = Modifier.matchParentSize().graphicsLayer { alpha = StageMorph.BACKDROP_ALPHA },
        )
        content()
        if (art != null && plan.entrance) Image(
            art, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
            modifier = Modifier.matchParentSize().graphicsLayer { alpha = veil.value },
        )
    }
}
