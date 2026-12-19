package com.kbhatiya999.jarvis.living

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.kbhatiya999.jarvis.StageArt
import com.kbhatiya999.jarvis.cueEnergy
import com.kbhatiya999.jarvis.persona.PersonaPacks
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/*
 * 84/1.3 The persona in the world. A pack clip plays in the one continuous player (an MP4 through Media3, an animated WebP through
 * StageArt); with no clip for the moment, the pack's still shows; with no pack art at all a drawn stand-in figure is posed instead,
 * so Default Jarvis has a body from day one. Poses follow the unified clip slots ([Cue]).
 */

/** The unified clip slots for both packs (84/7.1 and 84/8.1 add them to the manifest): the reveal clips and the scenario clips. */
enum class Cue(val purpose: String, val pose: Pose) {
    IDLE("random_stage", Pose.IDLE),
    GREETING("wake_greeting", Pose.TALK),
    BACK_TO_WORK("back_to_work", Pose.TALK),
    LISTENING("listening", Pose.LISTEN),
    CELEBRATION("celebration_done", Pose.CELEBRATE),
    PEEK("peek", Pose.TALK),
    DELAYED("delayed", Pose.DELAY),
    MISSED("calm_recovery", Pose.CALM),
    URGENT("urgency_nudge", Pose.URGENT),
    FOCUS("focus_rehearsal", Pose.LISTEN),
    SPECIAL_MOVE("special_move", Pose.DANCE),
}

/** Arm angles (left upper, left fore, right upper, right fore) of the drawn stand-in. */
enum class Pose(val arms: FloatArray) {
    IDLE(floatArrayOf(8f, -6f, -8f, 6f)), TALK(floatArrayOf(28f, -55f, -32f, 48f)), LISTEN(floatArrayOf(-25f, -115f, 8f, 4f)),
    CELEBRATE(floatArrayOf(155f, 15f, -155f, -15f)), DELAY(floatArrayOf(-35f, -105f, -6f, 4f)), URGENT(floatArrayOf(6f, -4f, -96f, -6f)),
    CALM(floatArrayOf(-28f, -72f, 28f, 72f)), DANCE(floatArrayOf(70f, -30f, -165f, -20f)),
}

/** 95/1.4 True while the persona's pictures are static stills that the stage moves in code (see [livingStill]). */
const val STILLS_FIRST = true

/** One player for the whole session, so the persona never restarts or blinks when the work layer changes. */
@OptIn(UnstableApi::class)
@Composable
fun rememberWorldPlayer(): ExoPlayer {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build().apply { repeatMode = Player.REPEAT_MODE_ONE; volume = 0f } }
    DisposableEffect(Unit) { onDispose { player.release() } }
    return player
}

@Composable
fun PersonaLayer(personaId: String, look: LivingLook, cue: Cue, moving: Boolean, player: ExoPlayer, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val art = remember(personaId, cue) { PersonaPacks.art(context, personaId, cue.purpose) }
    val idle = remember(personaId) { PersonaPacks.art(context, personaId, Cue.IDLE.purpose) }
    val still = art.still ?: idle.still
    // 95/1.4 Until the AI clips exist, the pack's still with motion in code is the persona; a pack clip plays only for the special move.
    // Set STILLS_FIRST to false when the AI-made clips are installed and they should win again.
    val clip = (art.clip ?: idle.clip)?.takeIf { !(STILLS_FIRST && still != null && cue != Cue.SPECIAL_MOVE) }
    Box(modifier.fillMaxSize().semantics { contentDescription = "${if (look.stage) "Persona" else look.name}, ${cue.name.lowercase().replace('_', ' ')}" }) {
        when {
            clip != null && clip.extension.equals("mp4", true) -> VideoLoop(player, clip, moving)
            clip != null || still != null -> StageArt(still, clip, moving = moving, loop = true, fade = moving, description = if (look.stage) "Persona" else look.name, energy = cueEnergy(cue), beatKey = cue)
            look.stage -> DrawnPersona(look, cue.pose, moving)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoLoop(player: ExoPlayer, file: File, moving: Boolean) {
    LaunchedEffect(file) { player.setMediaItem(MediaItem.fromUri(file.toURI().toString())); player.prepare() }
    LaunchedEffect(moving) { player.playWhenReady = moving }
    AndroidView(
        factory = { PlayerView(it).apply {
            useController = false; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM; this.player = player
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } },
        modifier = Modifier.fillMaxSize(),
        update = { it.player = player },
    )
}

/** The drawn stand-in: a cool-toned humanoid in a navy coat for Jarvis; fedora, sequins, white glove and socks for a stage persona. */
@Composable
fun DrawnPersona(look: LivingLook, pose: Pose, moving: Boolean, modifier: Modifier = Modifier) {
    val springy = spring<Float>(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)
    val a0 by animateFloatAsState(pose.arms[0], springy, label = "lu")
    val a1 by animateFloatAsState(pose.arms[1], springy, label = "lf")
    val a2 by animateFloatAsState(pose.arms[2], springy, label = "ru")
    val a3 by animateFloatAsState(pose.arms[3], springy, label = "rf")
    val clock = rememberWorldClock(moving)
    Canvas(modifier.fillMaxSize()) {
        val t = clock()
        val s = min(size.width / 200f, size.height / 300f)
        translate((size.width - 200f * s) / 2f, size.height - 300f * s) {
            withTransform({ scale(s, s, Offset.Zero) }) { figure(look, pose, t, floatArrayOf(a0, a1, a2, a3)) }
        }
    }
}

private fun DrawScope.figure(look: LivingLook, pose: Pose, t: Float, arms: FloatArray) {
    val mj = look.stage
    val coat = if (mj) Color(0xFF121016) else Color(0xFF22355A)
    val skin = if (mj) Color(0xFFC99478) else Color(0xFFD3E3F4)
    drawOval(look.accent.copy(alpha = 0.35f), Offset(38f, 264f), Size(124f, 18f))
    if (!mj) rotate(t * 22f % 360f, Offset(100f, 64f)) {
        drawCircle(look.accent.copy(alpha = 0.8f), 50f, Offset(100f, 64f), style = Stroke(2f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3f, 8f))))
        drawCircle(look.accent.copy(alpha = 0.4f), 40f, Offset(100f, 64f), style = Stroke(1f))
    }
    val hop = when (pose) {
        Pose.CELEBRATE -> -16f * abs(sin(t * 7.5f))
        Pose.DANCE -> if (mj) 0f else -20f * abs(sin(t * 1.7f))
        else -> 0f
    }
    val sway = when {
        mj && (pose == Pose.IDLE || pose == Pose.TALK) -> 2f * sin(t * 2.6f)
        mj && pose == Pose.DANCE -> 9f * sin(t * 3.4f)
        pose == Pose.URGENT -> -3f
        else -> 0f
    }
    val flip = mj && pose == Pose.DANCE && sin(t * 1.7f) > 0.6f
    withTransform({ translate(0f, hop); rotate(sway, Offset(100f, 272f)); if (flip) scale(-1f, 1f, Offset(100f, 150f)) }) {
        // legs and shoes (MJ: short trousers, white socks, loafers)
        val legLen = if (mj) 84f else 96f
        drawPath(Path().apply { moveTo(84f, 172f); lineTo(99f, 172f); lineTo(97f, 172f + legLen); lineTo(85f, 172f + legLen); close(); moveTo(101f, 172f); lineTo(116f, 172f); lineTo(115f, 172f + legLen); lineTo(103f, 172f + legLen); close() }, if (mj) Color(0xFF0F0F12) else Color(0xFF1A2640))
        if (mj) { drawRect(Color.White, Offset(85f, 255f), Size(12f, 11f)); drawRect(Color.White, Offset(103f, 255f), Size(12f, 11f)) }
        drawRect(if (mj) Color.Black else Color(0xFF0A111E), Offset(78f, 266f), Size(20f, 7f)); drawRect(if (mj) Color.Black else Color(0xFF0A111E), Offset(102f, 266f), Size(20f, 7f))
        // body, breathing
        val breath = 1.5f * sin(t * 1.85f)
        translate(0f, breath) {
            drawPath(Path().apply { moveTo(70f, 104f); quadraticBezierTo(100f, 94f, 130f, 104f); lineTo(124f, 178f); lineTo(76f, 178f); close() }, coat)
            if (mj) {
                drawPath(Path().apply { moveTo(92f, 100f); lineTo(100f, 132f); lineTo(108f, 100f); close() }, Color(0xFFF4F4F4))
                listOf(80f to 112f, 84f to 130f, 79f to 150f, 118f to 114f, 116f to 134f, 121f to 152f, 88f to 165f, 112f to 163f).forEachIndexed { i, (x, y) ->
                    drawCircle(look.accent.copy(alpha = 0.3f + 0.7f * abs(sin(t * 2f + i))), 1.8f, Offset(x, y))
                }
                drawRect(Color(0xFF2B2B2B), Offset(78f, 170f), Size(44f, 6f))
            } else {
                drawPath(Path().apply { moveTo(92f, 100f); lineTo(100f, 124f); lineTo(108f, 100f); close() }, Color(0xFFEEF6FF))
                drawLine(look.accent, Offset(100f, 100f), Offset(86f, 146f), 2f); drawLine(look.accent, Offset(100f, 100f), Offset(114f, 146f), 2f)
                drawRect(look.accent, Offset(110f, 128f), Size(10f, 5f))
            }
        }
        // head: tilts to listen, tilts the other way when you put something off
        val tilt = when (pose) { Pose.LISTEN -> -7f; Pose.DELAY -> 9f; else -> 1.5f * sin(t * 1.85f) }
        rotate(tilt, Offset(100f, 96f)) {
            drawRect(skin, Offset(93f, 82f), Size(14f, 18f))
            drawOval(skin, Offset(81f, 41f), Size(38f, 46f))
            if (mj) {
                drawPath(Path().apply { moveTo(81f, 64f); quadraticBezierTo(79f, 42f, 100f, 42f); quadraticBezierTo(121f, 42f, 119f, 64f); lineTo(118f, 80f); quadraticBezierTo(115f, 60f, 100f, 54f); quadraticBezierTo(85f, 60f, 82f, 80f); close() }, Color(0xFF0B0B0B))
                drawPath(Path().apply { moveTo(72f, 47f); quadraticBezierTo(100f, 39f, 128f, 47f); lineTo(126f, 52f); quadraticBezierTo(100f, 45f, 74f, 52f); close() }, Color(0xFF0C0C0C))
                drawPath(Path().apply { moveTo(84f, 47f); quadraticBezierTo(83f, 22f, 100f, 22f); quadraticBezierTo(117f, 22f, 116f, 47f); close() }, Color(0xFF161616))
                drawRect(Color(0xFF3B3B3B), Offset(84f, 39f), Size(32f, 5f))
            } else {
                drawPath(Path().apply { moveTo(81f, 62f); quadraticBezierTo(80f, 38f, 100f, 38f); quadraticBezierTo(121f, 38f, 119f, 60f); quadraticBezierTo(112f, 47f, 99f, 48f); quadraticBezierTo(88f, 49f, 81f, 62f); close() }, Color(0xFF16233D))
                drawCircle(look.accent, 2.6f, Offset(119f, 68f))
            }
            val blink = if ((t % 4.6f) > 4.45f) 0.15f else 1f
            val eye = if (mj) Color(0xFF1A1010) else look.accent
            drawOval(eye, Offset(90.2f, 66f - 2.4f * blink), Size(5.6f, 4.8f * blink)); drawOval(eye, Offset(104.2f, 66f - 2.4f * blink), Size(5.6f, 4.8f * blink))
            val open = if (pose == Pose.TALK) 1f + 1.6f * abs(sin(t * 14f)) else 1f
            drawPath(Path().apply { moveTo(94f, 77f); quadraticBezierTo(100f, 77f + 3f * open, 106f, 77f) }, if (mj) Color(0xFF6B3B2B) else Color(0xFF5A6F8C), style = Stroke(2f))
        }
        arm(72f, arms[0], arms[1], coat, skin, glove = false)
        arm(128f, arms[2], arms[3], coat, if (mj) Color.White else skin, glove = mj)
    }
}

private fun DrawScope.arm(x: Float, upper: Float, fore: Float, coat: Color, hand: Color, glove: Boolean) {
    rotate(upper, Offset(x, 108f)) {
        drawRoundRect(coat, Offset(x - 8f, 102f), Size(16f, 46f), CornerRadius(8f))
        rotate(fore, Offset(x, 146f)) {
            drawRoundRect(coat, Offset(x - 7f, 140f), Size(14f, 42f), CornerRadius(7f))
            drawCircle(hand, if (glove) 8f else 7f, Offset(x, 186f))
        }
    }
}
