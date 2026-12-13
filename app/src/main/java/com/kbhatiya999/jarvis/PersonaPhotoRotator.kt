package com.kbhatiya999.jarvis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.persona.PersonaPhotoSpec
import java.io.File

/**
 * Plan 75 (#32): Rotating visual loader for PersonaPlugins (default Plugin #1: Michael Jackson 'mj').
 * - Tier A: SAF local image folder (if configured for this plugin).
 * - Nothing is downloaded (84/9.7): pictures come from the user's own folder or an imported pack.
 */
object PersonaPhotoRotator {
    private const val TAG = "PersonaPhoto"
    private const val MAX_DIM_PX = 512

    data class PhotoEntry(
        val id: String,
        val label: String,
        val file: File? = null,
        val contentUri: Uri? = null,
    )

    fun cachedEntries(context: Context, pluginId: String, localTreeUri: String?): List<PhotoEntry> {
        val out = ArrayList<PhotoEntry>()
        if (!localTreeUri.isNullOrBlank()) {
            out += scanLocalFolder(context, localTreeUri)
        }
        return out
    }

    fun decodeEntry(context: Context, entry: PhotoEntry): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (entry.contentUri != null) {
            context.contentResolver.openInputStream(entry.contentUri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        } else if (entry.file != null) {
            BitmapFactory.decodeFile(entry.file.absolutePath, bounds)
        }
        var sample = 1
        while (bounds.outWidth / sample > MAX_DIM_PX || bounds.outHeight / sample > MAX_DIM_PX) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        if (entry.contentUri != null) {
            context.contentResolver.openInputStream(entry.contentUri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        } else if (entry.file != null) {
            BitmapFactory.decodeFile(entry.file.absolutePath, opts)
        } else null
    } catch (e: OutOfMemoryError) {
        JarvisLog.w(TAG, "Low-RAM bitmap fallback for ${entry.label}", e)
        null
    } catch (e: Exception) {
        JarvisLog.w(TAG, "Failed decoding photo ${entry.label}: ${e.message}")
        null
    }

    private fun scanLocalFolder(context: Context, treeUriStr: String): List<PhotoEntry> = try {
        val treeUri = Uri.parse(treeUriStr)
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val out = ArrayList<PhotoEntry>()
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
            while (c.moveToNext() && out.size < 24) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: id
                val mime = c.getString(2).orEmpty().lowercase()
                if (mime.startsWith("image/") || name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp")) {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                    out += PhotoEntry(id = "saf:$id", label = name, contentUri = uri)
                }
            }
        }
        out
    } catch (e: Exception) {
        JarvisLog.w(TAG, "SAF photo scan skipped: ${e.message}")
        emptyList()
    }
}
