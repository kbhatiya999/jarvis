package com.kbhatiya999.jarvis

import com.kbhatiya999.jarvis.core.JarvisLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Plan 75c-QW (#35a): Zero-login video search against Internet Archive (`mediatype:(movies)`)
 * and Wikimedia Commons (`filetype:video`) so timestamped VideoClipNotes can target real
 * interviews, speeches, and live stage footage cleanly alongside SAF local videos.
 */
object PersonaVideoVault {
    private const val TAG = "PersonaVideo"
    private const val USER_AGENT = "JarvisAndroidApp/1.0 (https://github.com/kbhatiya999/jarvis)"

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    data class VideoCandidate(
        val title: String,
        val source: String,
        val url: String,
    )

    suspend fun searchVideos(rawQuery: String): Pair<List<VideoCandidate>, String> = withContext(Dispatchers.IO) {
        val query = rawQuery.replace('+', ' ').trim().ifEmpty { "Michael Jackson" }
        val out = ArrayList<VideoCandidate>()
        out += searchInternetArchive(query)
        out += searchWikimediaVideo(query)
        val status = if (out.isEmpty()) "No public videos matched '$query'; paste any URL or pick a local SAF video."
        else "Found ${out.size} public video candidate(s) across Archive & Wikimedia."
        out to status
    }

    private fun searchInternetArchive(query: String): List<VideoCandidate> = try {
        val q = URLEncoder.encode("$query AND mediatype:(movies)", "UTF-8")
        val searchUrl = "https://archive.org/advancedsearch.php?q=$q&fl[]=identifier,title&rows=6&output=json"
        val body = client.newCall(Request.Builder().url(searchUrl).header("User-Agent", USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) return emptyList()
            r.body?.string().orEmpty()
        }
        val docs = JSONObject(body).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
        val out = ArrayList<VideoCandidate>()
        for (i in 0 until docs.length()) {
            val doc = docs.optJSONObject(i) ?: continue
            val id = doc.optString("identifier").takeIf { it.isNotBlank() } ?: continue
            val title = doc.optString("title").ifBlank { id }
            val metaUrl = "https://archive.org/metadata/$id/files"
            val metaBody = client.newCall(Request.Builder().url(metaUrl).header("User-Agent", USER_AGENT).build()).execute().use { r ->
                if (!r.isSuccessful) "" else r.body?.string().orEmpty()
            }
            var bestFile: String? = null
            if (metaBody.isNotBlank()) {
                val files = JSONObject(metaBody).optJSONArray("result")
                if (files != null) {
                    for (j in 0 until files.length()) {
                        val name = files.optJSONObject(j)?.optString("name").orEmpty()
                        val ext = name.substringAfterLast('.', "").lowercase()
                        if (ext in setOf("mp4", "webm", "ogv")) {
                            bestFile = name
                            if (ext == "mp4") break
                        }
                    }
                }
            }
            val direct = if (bestFile != null) {
                "https://archive.org/download/$id/${URLEncoder.encode(bestFile, "UTF-8").replace("+", "%20")}"
            } else {
                "https://archive.org/details/$id"
            }
            out += VideoCandidate(title = title.take(70), source = "Internet Archive", url = direct)
            if (out.size >= 4) break
        }
        out
    } catch (e: Exception) {
        JarvisLog.w(TAG, "Archive video search failed: ${e.message}")
        emptyList()
    }

    private fun searchWikimediaVideo(query: String): List<VideoCandidate> = try {
        val enc = URLEncoder.encode("$query filetype:video", "UTF-8")
        val url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search" +
            "&gsrsearch=$enc&gsrnamespace=6&gsrlimit=6&prop=imageinfo&iiprop=url|mime&format=json"
        val body = client.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) return emptyList()
            r.body?.string().orEmpty()
        }
        val pages = JSONObject(body).optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
        val out = ArrayList<VideoCandidate>()
        val keys = pages.keys()
        while (keys.hasNext() && out.size < 4) {
            val p = pages.optJSONObject(keys.next()) ?: continue
            val info = p.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
            val mime = info.optString("mime").lowercase()
            val dl = info.optString("url")
            if (dl.isBlank() || ("video" !in mime && "ogg" !in mime)) continue
            val title = p.optString("title").removePrefix("File:").take(70)
            out += VideoCandidate(title = title, source = "Wikimedia Commons", url = dl)
        }
        out
    } catch (e: Exception) {
        JarvisLog.w(TAG, "Wikimedia video search failed: ${e.message}")
        emptyList()
    }
}
