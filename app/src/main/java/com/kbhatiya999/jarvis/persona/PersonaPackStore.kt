package com.kbhatiya999.jarvis.persona

import android.content.Context
import com.kbhatiya999.jarvis.core.persona.pack.PackInstallResult
import com.kbhatiya999.jarvis.core.persona.pack.PackInstaller
import com.kbhatiya999.jarvis.core.persona.pack.PackManifest
import com.kbhatiya999.jarvis.core.persona.pack.PackMode
import com.kbhatiya999.jarvis.core.persona.pack.PackValidator
import java.io.File
import java.io.InputStream

/**
 * Plan 77/2.2 + 84/7.1: installed persona packs under `filesDir/personas/<id>/`.
 * Bundled packs stay under [PackInstaller] (5 MiB, v2 strict); SAF imports go through [SafPackInstaller]
 * (MP4 + WebP clips, unified clip slots, 300 MB total / 40 MB per-clip limits).
 */
class PersonaPackStore(context: Context) {
    private val root = File(context.applicationContext.filesDir, "personas").apply { mkdirs() }
    private val bundledInstaller = PackInstaller(root)
    private val safInstaller = SafPackInstaller(root)
    private val idRegex = Regex("^[a-z0-9_-]{2,32}$")

    fun install(input: InputStream, mode: PackMode): PackInstallResult = when (mode) {
        PackMode.BUNDLED -> bundledInstaller.install(input, mode)
        PackMode.SAF -> safInstaller.install(input, ::manifest)
    }

    fun list(): List<PackManifest> =
        root.listFiles { f -> f.isDirectory && idRegex.matches(f.name) }.orEmpty().sortedBy { it.name }.mapNotNull { manifest(it.name) }

    fun manifest(id: String): PackManifest? {
        if (!idRegex.matches(id)) return null
        val f = File(File(root, id), PackValidator.MANIFEST)
        if (!f.isFile || f.length() > SafPackInstaller.MANIFEST_BYTES_MAX) return null
        return safInstaller.parseManifest(f.readBytes()).manifest
    }

    fun dir(id: String): File? = bundledInstaller.dir(id)
    fun delete(id: String): Boolean = bundledInstaller.delete(id)
}
