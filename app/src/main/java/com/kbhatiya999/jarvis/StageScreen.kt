package com.kbhatiya999.jarvis

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.MemoryCoachReads
import com.kbhatiya999.jarvis.core.presenter.StageIntent
import com.kbhatiya999.jarvis.core.presenter.StagePresenter
import com.kbhatiya999.jarvis.core.stage.CoachStageEvent
import com.kbhatiya999.jarvis.core.stage.MotionKind
import com.kbhatiya999.jarvis.core.stage.MotionTier
import com.kbhatiya999.jarvis.core.stage.StagePurpose
import com.kbhatiya999.jarvis.persona.PersonaPacks
import com.kbhatiya999.jarvis.core.stage.StageEvents
import com.kbhatiya999.jarvis.core.stage.StageKit
import com.kbhatiya999.jarvis.core.stage.StageLevels
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/**
 * 76/6.4 The full-bleed persona stage (route `stage`). Zero-button rule: nothing on it is a button. A tap makes the persona pulse, a long press opens the persona settings, a swipe up moves on to Today;
 * the same three things are custom accessibility actions for TalkBack. Motion and sound come from [CoachStageEvent]s through [StageKit] (tier, sound and ambient are settings; Still when the system
 * removes animations or Battery Saver is on), and the picture follows the mic and the coach's voice ([StageLevels]).
 */
@Composable
fun StageScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val presenter = remember { StagePresenter(MemoryCoachReads(memory)) }
    val state by presenter.state.collectAsState()
    val micLevel by StageLevels.input.collectAsState()
    val voiceLevel by StageLevels.output.collectAsState()
    val pulse = remember { Animatable(0f) }
    val kind = remember { mutableStateOf(MotionKind.NONE) }

    val personaId = memory.settings.activePersonaPluginId
    var purpose by remember { mutableStateOf<String?>(null) } // the clip playing now; null shows the still
    var cueTick by remember { mutableStateOf(0) }
    val art = remember(personaId, purpose) { PersonaPacks.art(context, personaId, purpose ?: StagePurpose.RANDOM_STAGE.key) }

    fun quiet() = CallPath.active || StageLevels.input.value > 0.02f || StageLevels.output.value > 0.02f
    fun stageContext() = StageEnvironment.context(context, memory.settings, quiet())

    // what happened while the stage was not open (a task just done) is played now instead of the greeting
    LaunchedEffect(Unit) { presenter.onIntent(StageIntent.Refresh); delay(300); StageEvents.emit(StageEvents.takePending() ?: CoachStageEvent.Wake) }
    LaunchedEffect(Unit) {
        StageEvents.events.collect { event ->
            val cue = StageKit.cue(event, stageContext())
            val cueArt = PersonaPacks.art(context, memory.settings.activePersonaPluginId, cue.purpose.key)
            StageSound.play(context, cue, cueArt.audio)
            if (cue.motion != MotionKind.NONE && cueArt.clip != null) { purpose = cue.purpose.key; cueTick++ }
            if (cue.motion != MotionKind.NONE) {
                kind.value = cue.motion
                pulse.snapTo(0f)
                pulse.animateTo(1f, tween(cue.durationMs.coerceAtLeast(200), easing = LinearEasing))
                pulse.snapTo(0f)
                kind.value = MotionKind.NONE
            }
        }
    }
    // a clip stays for its length, then the still comes back
    LaunchedEffect(cueTick) {
        if (purpose != null) { delay((art.clipMs ?: 2500L).coerceIn(1500L, 8000L)); purpose = null }
    }
    val tier = stageContext().tier
    // ambient motion: only when the person asked for it (and never in Still)
    val ambient = StageKit.ambient(stageContext())
    LaunchedEffect(ambient) { while (ambient) { delay(6000); StageEvents.emit(CoachStageEvent.Tap) } }

    val p = pulse.value
    val wave = sin(PI * p).toFloat()
    val scale = 1f + voiceLevel * 0.18f + micLevel * 0.08f + (if (kind.value == MotionKind.PULSE || kind.value == MotionKind.FLASH) 0.12f * wave else 0f)
    val sway = if (kind.value == MotionKind.SWAY) 4f * sin(2 * PI * p).toFloat() else 0f
    val alpha = if (kind.value == MotionKind.SETTLE) 0.75f + 0.25f * wave else 1f

    val openToday = { vm.go("now") }
    val openPersona = { vm.open("persona-plugins", "stage") }
    val pulseNow = { StageEvents.emit(CoachStageEvent.Tap) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Ui.Background, Ui.Accent.copy(alpha = 0.25f))))
            .pointerInput(Unit) { detectTapGestures(onTap = { pulseNow() }, onLongPress = { openPersona() }) }
            .pointerInput(Unit) {
                var dy = 0f
                detectVerticalDragGestures(onDragStart = { dy = 0f }, onDragEnd = { if (dy < -120f) openToday() }) { _, d -> dy += d }
            }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Pulse the persona") { pulseNow(); true },
                    CustomAccessibilityAction("Open Today") { openToday(); true },
                    CustomAccessibilityAction("Persona settings") { openPersona(); true },
                )
            }
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        val hasArt = art.still != null || art.clip != null
        if (hasArt) StageArt(
            art.still, if (purpose != null) art.clip else null, moving = tier != MotionTier.STILL && purpose != null, loop = tier == MotionTier.FULL,
            fade = tier != MotionTier.STILL, description = state.personaName.ifBlank { "Jarvis" },
            modifier = Modifier.graphicsLayer { scaleX = 1f + voiceLevel * 0.04f; scaleY = 1f + voiceLevel * 0.04f },
        )
        Column(
            modifier = if (hasArt) Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Ui.Background.copy(alpha = 0f), Ui.Background))).padding(top = 48.dp, bottom = 24.dp) else Modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!hasArt) Box(
                Modifier
                    .size(240.dp)
                    .graphicsLayer { scaleX = scale; scaleY = scale; rotationZ = sway; this.alpha = alpha }
                    .clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Ui.Accent, Ui.Accent.copy(alpha = 0.15f)))),
            )
            Text(state.personaName.ifBlank { "Jarvis" }, color = Ui.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = if (hasArt) 0.dp else 32.dp))
            if (state.headline.isNotBlank()) Text(state.headline, color = Ui.Muted, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp))
        }
    }
}
