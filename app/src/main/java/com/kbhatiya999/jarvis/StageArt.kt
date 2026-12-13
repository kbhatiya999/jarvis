package com.kbhatiya999.jarvis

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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What the stage shows: an animated clip, or a picture (a still, or a clip's first frame where it cannot move). */
internal sealed interface StageFrame {
    data class Moving(val drawable: Drawable) : StageFrame
    data class Picture(val bitmap: android.graphics.Bitmap) : StageFrame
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
    val picture = (if (moving) clip?.let { BitmapFactory.decodeFile(it.path) } else null) ?: still?.let { BitmapFactory.decodeFile(it.path) }
    return picture?.let { StageFrame.Picture(it) }
}

/** The pack's art, full-bleed, cross-fading over 250 ms when it changes ([fade] is false in the Still tier). */
@Composable
internal fun StageArt(still: File?, clip: File?, moving: Boolean, loop: Boolean, fade: Boolean, description: String, modifier: Modifier = Modifier) {
    val frame by produceState<StageFrame?>(null, still, clip, moving, loop) { value = withContext(Dispatchers.IO) { load(still, clip, moving, loop) } }
    Crossfade(frame, modifier.fillMaxSize(), animationSpec = if (fade) tween(250) else snap(), label = "stage art") { shown ->
        when (shown) {
            is StageFrame.Picture -> Image(shown.bitmap.asImageBitmap(), contentDescription = description, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
            is StageFrame.Moving -> AndroidView(
                factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP; contentDescription = description } },
                modifier = Modifier.fillMaxSize(),
                update = { view -> view.setImageDrawable(shown.drawable); (shown.drawable as? AnimatedImageDrawable)?.start() },
            )
            null -> Unit
        }
    }
}
