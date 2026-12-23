package com.kbhatiya999.jarvis

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/**
 * T125 Relax and Motivate song folders picked by the person (SAF tree URIs, same mechanism as [PersonaAudioVault]).
 * Also supports asking for songs by mood (ADR-036). Never starts playback by itself.
 */
object SongLibrary {
    enum class Mood(val label: String, val prefKey: String) {
        RELAX("Relax", "relax_tree"),
        MOTIVATE("Motivate", "motivate_tree"),
    }

    data class Track(
        val id: String,
        val title: String,
        val uri: Uri,
        val mood: Mood,
        val source: String = "Your folder",
        val license: String = "user-local",
    )

    private const val PREFS = "jarvis_songs"
    private val EXTENSIONS = setOf(".mp3", ".ogg", ".wav", ".m4a")

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun folderUri(context: Context, mood: Mood): String? = prefs(context).getString(mood.prefKey, null)

    fun setFolder(context: Context, mood: Mood, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        prefs(context).edit().putString(mood.prefKey, uri.toString()).apply()
    }

    fun clearFolder(context: Context, mood: Mood) {
        prefs(context).edit().remove(mood.prefKey).apply()
    }

    fun tracks(context: Context, mood: Mood): List<Track> {
        val local = folderUri(context, mood)?.let { scanTree(context, it, mood) }.orEmpty()
        return if (local.isNotEmpty()) local else BundledMusic.tracks(mood)
    }

    /** ADR-036 (4): match simple mood words so songs can be asked for by mood. */
    fun moodFromWords(raw: String): Mood? {
        val s = raw.lowercase()
        val relaxWords = listOf("relax", "calm", "sleep", "unwind", "soft", "peace", "breathe", "slow")
        val motivateWords = listOf("motivate", "energy", "energetic", "pump", "focus", "get going", "upbeat", "start")
        return when {
            relaxWords.any { it in s } -> Mood.RELAX
            motivateWords.any { it in s } -> Mood.MOTIVATE
            else -> null
        }
    }

    private fun scanTree(context: Context, treeUriStr: String, mood: Mood): List<Track> = try {
        val treeUri = Uri.parse(treeUriStr)
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val out = ArrayList<Track>()
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null,
            null,
            null,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val id = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null) ?: continue
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else ""
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val lower = name.lowercase()
                if (EXTENSIONS.none { lower.endsWith(it) }) continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                val title = name.substringBeforeLast('.').ifBlank { name }
                out += Track(id = uri.toString(), title = title, uri = uri, mood = mood)
            }
        }
        out
    } catch (_: Exception) {
        emptyList()
    }
}

/** T126 placeholder for openly licensed (CC0 / CC BY) bundled tracks; returns empty until tracks are added. */
object BundledMusic {
    data class Credit(val title: String, val assetPath: String, val mood: SongLibrary.Mood, val author: String, val license: String, val sourceUrl: String)

    val credits: List<Credit> = emptyList()

    fun tracks(mood: SongLibrary.Mood): List<SongLibrary.Track> =
        credits.filter { it.mood == mood }.map {
            SongLibrary.Track(
                id = "asset:${it.assetPath}",
                title = it.title,
                uri = Uri.parse("asset:///${it.assetPath}"),
                mood = it.mood,
                source = it.author,
                license = it.license,
            )
        }
}
