package com.kbhatiya999.jarvis

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.persona.PersonaPacks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 76/7.2 A pack with no pictures of its own borrows the persona's photo vault (cached or from the chosen folder), until a filled pack is installed. */
internal suspend fun borrowedPortrait(context: Context, settings: MemorySettings, personaId: String): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
    PersonaPhotoRotator.cachedEntries(context, personaId, settings.personaPhotoFolder(personaId)).firstNotNullOfOrNull { PersonaPhotoRotator.decodeEntry(context, it) }
}

/** 81/1.1 One still picture of the persona for [purpose]: the pack's still (else its clip's first frame), else the borrowed portrait. */
internal suspend fun personaPicture(context: Context, settings: MemorySettings, personaId: String, purpose: String): ImageBitmap? {
    val own = withContext(Dispatchers.IO) {
        val art = PersonaPacks.art(context, personaId, purpose)
        (art.still ?: art.clip)?.let { BitmapFactory.decodeFile(it.path) }
    }
    return (own ?: borrowedPortrait(context, settings, personaId))?.asImageBitmap()
}

/** What the stage shows: an animated clip, or a picture (a still, or a clip's first frame where it cannot move). */
internal sealed interface StageFrame {
    data class Moving(val drawable: Drawable) : StageFrame
    data class Picture(val bitmap: android.graphics.Bitmap) : StageFrame
}

/** 95/1.1 Decode no wider than about 1080 px: the stage never shows more, and a big still costs memory while it breathes. */
private fun decodeScaled(file: File): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 1080) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** Animated WebP needs `ImageDecoder` (API 28); below that, and in the Still tier, the clip's first frame or the still is shown. */
private fun load(still: File?, clip: File?, moving: Boolean, loop: Boolean): StageFrame? {
    if (clip != null && moving && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val drawable = runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(clip)) }.getOrNull()
        if (drawable is AnimatedImageDrawable) {
            drawable.repeatCount = if (loop) AnimatedImageDrawable.REPEAT_INFINITE else 0
            return StageFrame.Moving(drawable)
        }
    }
    val picture = (if (moving) clip?.let { decodeScaled(it) } else null) ?: still?.let { decodeScaled(it) }
    return picture?.let { StageFrame.Picture(it) }
}

/** The pack's art, full-bleed, cross-fading over 250 ms when it changes ([fade] is false in the Still tier). */
@Composable
internal fun StageArt(still: File?, clip: File?, moving: Boolean, loop: Boolean, fade: Boolean, description: String, modifier: Modifier = Modifier, energy: Float = 0.5f, beatKey: Any? = null) {
    val frame by produceState<StageFrame?>(null, still, clip, moving, loop) { value = withContext(Dispatchers.IO) { load(still, clip, moving, loop) } }
    Crossfade(frame, modifier.fillMaxSize(), animationSpec = if (fade) tween(250) else snap(), label = "stage art") { shown ->
        when (shown) {
            is StageFrame.Picture -> Image(shown.bitmap.asImageBitmap(), contentDescription = description, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize().livingStill(moving, energy, beatKey))
            is StageFrame.Moving -> AndroidView(
                factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP; contentDescription = description } },
                modifier = Modifier.fillMaxSize(),
                update = { view -> view.setImageDrawable(shown.drawable); if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) (shown.drawable as? AnimatedImageDrawable)?.start() }, // a Moving frame only exists from API 28
            )
            null -> Unit
        }
    }
}
