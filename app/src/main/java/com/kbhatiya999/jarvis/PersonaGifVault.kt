package com.kbhatiya999.jarvis

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.graphics.Matrix
import android.os.Build
import android.os.PowerManager
import android.provider.DocumentsContract
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose
import com.kbhatiya999.jarvis.core.persona.PersonaGifSpec
import com.kbhatiya999.jarvis.core.persona.PersonaPlugin
import java.io.File

/**
 * Plan 75b (#34): Purpose-mapped & random animated GIF vault for PersonaPlugins.
 * Fetches & caches Wikimedia Commons `filetype:gif` animations per purpose bucket (`wake_greeting`,
 * `celebration_done`, `urgency_nudge`, `focus_rehearsal`, `calm_recovery`, `random_stage`),
 * scans optional SAF local GIF folders, animates via `ImageDecoder` / `AnimatedImageDrawable`
 * on API 28+, and falls back cleanly to static downsampled frames / cached photos when offline,
 * on `isLowRamDevice`, or when Battery Saver is active.
 */
object PersonaGifVault {
    private const val TAG = "PersonaGif"

    data class GifEntry(
        val id: String,
        val label: String,
        val purpose: PersonaGifPurpose,
        val file: File? = null,
        val contentUri: Uri? = null,
    )

    fun shouldAnimate(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val am = context.getSystemService(ActivityManager::class.java)
        val pm = context.getSystemService(PowerManager::class.java)
        return am?.isLowRamDevice != true && pm?.isPowerSaveMode != true
    }

    fun entriesFor(
        context: Context,
        pluginId: String,
        purpose: PersonaGifPurpose,
        localTreeUri: String?,
    ): List<GifEntry> {
        val out = ArrayList<GifEntry>()
        if (!localTreeUri.isNullOrBlank()) {
            val saf = scanLocalGifs(context, localTreeUri, purpose)
            val tagged = saf.filter { purpose == PersonaGifPurpose.RANDOM_STAGE || purpose.key in it.label.lowercase() }
            out += tagged.ifEmpty { saf }
        }
        return out
    }

    fun decodeDrawableOrBitmap(context: Context, entry: GifEntry): Pair<Drawable?, Bitmap?> {
        if (shouldAnimate(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val src = when {
                    entry.file != null -> ImageDecoder.createSource(entry.file)
                    entry.contentUri != null -> ImageDecoder.createSource(context.contentResolver, entry.contentUri)
                    else -> null
                }
                if (src != null) {
                    val d = ImageDecoder.decodeDrawable(src) { decoder, info, _ ->
                        val maxDim = maxOf(info.size.width, info.size.height)
                        if (maxDim > 640) decoder.setTargetSampleSize(maxDim / 480)
                    }
                    if (d is AnimatedImageDrawable) d.start()
                    return d to null
                }
            } catch (e: OutOfMemoryError) {
                JarvisLog.w(TAG, "Low-RAM GIF fallback for ${entry.label}", e)
            } catch (e: Exception) {
                JarvisLog.w(TAG, "GIF decode fallback for ${entry.label}: ${e.message}")
            }
        }
        val bmp = try {
            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
            when {
                entry.file != null -> BitmapFactory.decodeFile(entry.file.absolutePath, opts)
                entry.contentUri != null -> context.contentResolver.openInputStream(entry.contentUri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
        return null to bmp
    }

    private fun scanLocalGifs(context: Context, treeUriStr: String, purpose: PersonaGifPurpose): List<GifEntry> = try {
        val treeUri = Uri.parse(treeUriStr)
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val out = ArrayList<GifEntry>()
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null,
            null,
            null,
        )?.use { c ->
            while (c.moveToNext() && out.size < 20) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: id
                val mime = c.getString(2).orEmpty().lowercase()
                if (mime == "image/gif" || name.endsWith(".gif", ignoreCase = true)) {
                    out += GifEntry("saf_gif:$id", name, purpose, contentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id))
                }
            }
        }
        out
    } catch (e: Exception) {
        JarvisLog.w(TAG, "SAF GIF scan skipped: ${e.message}")
        emptyList()
    }
}

/**
 * Animated or static stage visual view for a [PersonaPlugin] & [PersonaGifPurpose],
 * falling back seamlessly to cached [PersonaPhotoRotator] photos or badge text.
 */
@Composable
fun PersonaGifView(
    plugin: PersonaPlugin,
    purpose: PersonaGifPurpose,
    shuffleTick: Int,
    localGifFolderUri: String?,
    localPhotoFolderUri: String?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val gifEntries = remember(plugin.id, purpose, localGifFolderUri, shuffleTick) {
        PersonaGifVault.entriesFor(context, plugin.id, purpose, localGifFolderUri)
    }
    val chosenGif = remember(gifEntries, shuffleTick) {
        if (gifEntries.isEmpty()) null else gifEntries[shuffleTick % gifEntries.size]
    }
    val decodedGif = remember(chosenGif?.id, shuffleTick) {
        chosenGif?.let { PersonaGifVault.decodeDrawableOrBitmap(context, it) }
    }
    val fallbackPhoto = remember(plugin.id, localPhotoFolderUri, shuffleTick) {
        if (decodedGif?.first != null || decodedGif?.second != null) null
        else PersonaPhotoRotator.cachedEntries(context, plugin.id, localPhotoFolderUri)
            .takeIf { it.isNotEmpty() }
            ?.let { list -> PersonaPhotoRotator.decodeEntry(context, list[shuffleTick % list.size]) }
    }

    val clickMod = if (onClick != null) modifier.clickable(role = Role.Button, onClick = onClick) else modifier
    val animDrawable = decodedGif?.first
    val staticBitmap = decodedGif?.second ?: fallbackPhoto
    Box(clickMod) {
        when {
            animDrawable != null -> {
                AndroidView(
                    factory = { ctx ->
                        ImageView(ctx).apply {
                            scaleType = ImageView.ScaleType.MATRIX
                            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                val iv = v as ImageView
                                iv.drawable?.let { applyTopCenterCrop(iv, it) }
                            }
                        }
                    },
                    update = { view ->
                        view.setImageDrawable(animDrawable)
                        view.post { applyTopCenterCrop(view, animDrawable) }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && animDrawable is AnimatedImageDrawable) {
                            animDrawable.start()
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            staticBitmap != null -> {
                Image(
                    bitmap = staticBitmap.asImageBitmap(),
                    contentDescription = "${plugin.displayName} ${purpose.label}",
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            else -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(plugin.badgeLabel ?: plugin.displayName, color = Ui.Accent, fontSize = 12.sp)
                }
            }
        }
        // Subtle Obsidian bottom vignette for portrait headroom & text readability
        Box(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Ui.Background.copy(alpha = 0.72f)))),
        )
    }
}

private fun applyTopCenterCrop(view: ImageView, drawable: Drawable) {
    val vw = view.width.toFloat()
    val vh = view.height.toFloat()
    val dw = drawable.intrinsicWidth.toFloat()
    val dh = drawable.intrinsicHeight.toFloat()
    if (vw <= 0f || vh <= 0f || dw <= 0f || dh <= 0f) return
    val scale = maxOf(vw / dw, vh / dh)
    val dx = (vw - dw * scale) * 0.5f
    // TopCenter headroom bias (0f vertical offset so faces & stage silhouettes are never cropped at top)
    val matrix = Matrix().apply {
        setScale(scale, scale)
        postTranslate(dx, 0f)
    }
    view.imageMatrix = matrix
}
