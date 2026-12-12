package com.kbhatiya999.jarvis.persona

import android.content.Context
import com.kbhatiya999.jarvis.core.persona.pack.PackInstaller
import com.kbhatiya999.jarvis.core.persona.pack.PackInstallResult
import com.kbhatiya999.jarvis.core.persona.pack.PackManifest
import com.kbhatiya999.jarvis.core.persona.pack.PackMode
import java.io.File
import java.io.InputStream

/** Plan 77/2.2: installed persona packs under `filesDir/personas/<id>/`. All rules live in [PackInstaller]; this binds it to a Context. */
class PersonaPackStore(context: Context) {
    private val root = File(context.applicationContext.filesDir, "personas").apply { mkdirs() }
    private val installer = PackInstaller(root)

    fun install(input: InputStream, mode: PackMode): PackInstallResult = installer.install(input, mode)
    fun list(): List<PackManifest> = installer.list()
    fun manifest(id: String): PackManifest? = installer.manifest(id)
    fun dir(id: String): File? = installer.dir(id)
    fun delete(id: String): Boolean = installer.delete(id)
}
