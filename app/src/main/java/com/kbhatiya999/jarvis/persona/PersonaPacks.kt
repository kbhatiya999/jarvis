package com.kbhatiya999.jarvis.persona

import android.content.Context
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import com.kbhatiya999.jarvis.core.persona.pack.PackPersona
import com.kbhatiya999.jarvis.core.persona.pack.PackAsset
import com.kbhatiya999.jarvis.core.persona.pack.PackManifest
import java.io.File

/** 76/7.1 The installed packs as the app uses them: kept in settings as personas, and their files for the stage. */
object PersonaPacks {
    /** Call after every install and removal; a removed pack that was active falls back to the default persona. */
    fun sync(context: Context, settings: MemorySettings) {
        val store = PersonaPackStore(context)
        settings.installedPackPersonas = store.list().map { m -> PackPersona.json(m, PersonaPluginRegistry.builtIn.firstOrNull { it.id == m.id }) }
        if (settings.activePersonaPlugin().id != settings.activePersonaPluginId) settings.activePersonaPluginId = PersonaPluginRegistry.DEFAULT_ID
    }

    /** The files of the active persona's pack for [purpose]; all null when it has no pack. */
    data class Art(val still: File? = null, val clip: File? = null, val clipMs: Long? = null, val audio: File? = null)

    fun art(context: Context, personaId: String, purpose: String): Art {
        val store = PersonaPackStore(context)
        val manifest: PackManifest = store.manifest(personaId) ?: return Art()
        val dir = store.dir(personaId) ?: return Art()
        fun file(asset: PackAsset?) = asset?.let { File(dir, it.file) }?.takeIf { it.isFile }
        val clip = PackPersona.clip(manifest, purpose)
        return Art(file(PackPersona.still(manifest, purpose)), file(clip), clip?.durationMs, file(PackPersona.audio(manifest, purpose)))
    }
}
