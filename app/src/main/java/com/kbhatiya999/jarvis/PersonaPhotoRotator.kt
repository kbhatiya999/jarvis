package com.kbhatiya999.jarvis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.persona.PersonaPhotoSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Plan 75 (#32): Rotating visual loader for PersonaPlugins (default Plugin #1: Michael Jackson 'mj').
 * - Tier A: SAF local image folder (if configured for this plugin).
 * - Tier B: Wikimedia Commons API (`filetype:bitmap`) with descriptive User-Agent and local thumbnail disk cache.
 * - Offline / low-RAM fallback: decodes downsampled (`<= 512px`) cached files; fails gracefully without network.
 */
object PersonaPhotoRotator {
    private const val TAG = "PersonaPhoto"
    private const val USER_AGENT = "JarvisAndroidApp/1.0 (https://github.com/kbhatiya999/jarvis)"
    private const val MAX_CACHED_FILES = 12
    private const val MAX_DIM_PX = 512

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    data class PhotoEntry(
        val id: String,
        val label: String,
        val file: File? = null,
        val contentUri: Uri? = null,
    )

    private fun cacheDir(context: Context, pluginId: String): File =
        File(context.cacheDir, "persona_photos/${pluginId.lowercase()}").apply { mkdirs() }

    fun cachedEntries(context: Context, pluginId: String, localTreeUri: String?): List<PhotoEntry> {
        val out = ArrayList<PhotoEntry>()
        if (!localTreeUri.isNullOrBlank()) {
            out += scanLocalFolder(context, localTreeUri)
        }
        val files = cacheDir(context, pluginId).listFiles { f ->
            f.isFile && f.length() > 0L && f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")
        }?.sortedBy { it.name }.orEmpty()
        for (f in files) {
            out += PhotoEntry(id = f.name, label = f.nameWithoutExtension.replace('_', ' '), file = f)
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

    suspend fun fetchFromWikimedia(context: Context, pluginId: String, spec: PersonaPhotoSpec): String = withContext(Dispatchers.IO) {
        val query = spec.wikimediaQuery?.replace('+', ' ')?.trim().orEmpty()
        if (query.isEmpty()) return@withContext "No Wikimedia query defined for this persona."
        val dir = cacheDir(context, pluginId)
        try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val apiUrl = "https://commons.wikimedia.org/w/api.php?action=query&generator=search" +
                "&gsrsearch=$encoded&gsrnamespace=6&gsrlimit=$MAX_CACHED_FILES" +
                "&prop=imageinfo&iiprop=url|mime&iiurlwidth=$MAX_DIM_PX&format=json"
            val req = Request.Builder().url(apiUrl).header("User-Agent", USER_AGENT).build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext "Wikimedia returned HTTP ${resp.code}."
                resp.body?.string().orEmpty()
            }
            val pages = JSONObject(body).optJSONObject("query")?.optJSONObject("pages")
                ?: return@withContext "No Wikimedia photos matched '$query'."
            var saved = 0
            val keys = pages.keys()
            while (keys.hasNext() && saved < MAX_CACHED_FILES) {
                val p = pages.optJSONObject(keys.next()) ?: continue
                val info = p.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                val mime = info.optString("mime").lowercase()
                if (!mime.startsWith("image/") || "svg" in mime) continue
                val url = info.optString("thumburl").ifBlank { info.optString("url") }
                if (url.isBlank()) continue
                val ext = if ("png" in mime) "png" else if ("webp" in mime) "webp" else "jpg"
                val title = p.optString("title").removePrefix("File:")
                    .replace(Regex("[^A-Za-z0-9_-]"), "_").take(36).ifBlank { "photo_$saved" }
                val outFile = File(dir, "${title}.$ext")
                if (outFile.exists() && outFile.length() > 1024L) {
                    saved++
                    continue
                }
                val imgReq = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
                val ok = client.newCall(imgReq).execute().use { r ->
                    if (!r.isSuccessful) false
                    else {
                        val bytes = r.body?.bytes()
                        if (bytes != null && bytes.size in 512..(4 * 1024 * 1024)) {
                            outFile.writeBytes(bytes)
                            true
                        } else false
                    }
                }
                if (ok) saved++
            }
            trimCache(dir)
            if (saved > 0) "Cached $saved Wikimedia visual(s)." else "No usable images downloaded from Wikimedia."
        } catch (e: Exception) {
            JarvisLog.w(TAG, "Wikimedia photo fetch failed", e)
            "Offline or error fetching Wikimedia visuals (${e.message ?: "network"})."
        }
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

    private fun trimCache(dir: File) {
        val all = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
        if (all.size > MAX_CACHED_FILES) all.drop(MAX_CACHED_FILES).forEach { it.delete() }
    }
}
