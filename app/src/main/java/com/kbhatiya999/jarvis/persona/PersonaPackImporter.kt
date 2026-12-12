package com.kbhatiya999.jarvis.persona

import android.content.Context
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import com.kbhatiya999.jarvis.core.persona.pack.PackError
import com.kbhatiya999.jarvis.core.persona.pack.PackInstallResult
import com.kbhatiya999.jarvis.core.persona.pack.PackMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

typealias PackImportResult = PackInstallResult

/**
 * Plan 77/2.4: Storage Access Framework import of a `.zip` pack. Not wired into any screen yet. Use
 * `rememberLauncherForActivityResult(importer.contract()) { uri -> if (uri != null) scope.launch { importer.importUri(context, uri) } }`
 * and launch it with `importer.mimeTypes`.
 */
class PersonaPackImporter {
    val mimeTypes: Array<String> = arrayOf("application/zip")

    fun contract(): ActivityResultContract<Array<String>, Uri?> = ActivityResultContracts.OpenDocument()

    /** Reads the document through a counted stream (25 MiB cap on bytes actually read), validates in SAF mode and installs. */
    suspend fun importUri(context: Context, uri: Uri): PackImportResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        try {
            val stream = app.contentResolver.openInputStream(uri)
                ?: return@withContext PackInstallResult.Failed("cannot open $uri")
            stream.use { PersonaPackStore(app).install(it, PackMode.SAF) }
        } catch (e: Exception) {
            PackInstallResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    companion object {
        fun describe(errors: List<PackError>): String = errors.joinToString("; ") { "${it.code}: ${it.detail}" }
    }
}
