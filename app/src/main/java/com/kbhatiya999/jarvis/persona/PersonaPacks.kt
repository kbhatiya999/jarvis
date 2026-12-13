package com.kbhatiya999.jarvis.persona

import android.content.Context
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import com.kbhatiya999.jarvis.core.persona.pack.PackAsset
import com.kbhatiya999.jarvis.core.persona.pack.PackManifest
import com.kbhatiya999.jarvis.core.persona.pack.PackPersona
import java.io.File

/** 76/7.1 + 84/7.1 The installed packs as the app uses them: kept in settings as personas, and their files for the stage. */
object PersonaPacks {
    const val FALLBACK_PURPOSE = "random_stage"

    /** Unified clip slots across packs (`Cue` in `living/PersonaLayer.kt`, plus `greeting` alias for `wake_greeting`). */
    val UNIFIED_PURPOSES: Set<String> = setOf(
        "greeting",
        "wake_greeting",
        "back_to_work",
        "listening",
        "celebration_done",
        "peek",
        "delayed",
        "calm_recovery",
        "urgency_nudge",
        "focus_rehearsal",
        "special_move",
        FALLBACK_PURPOSE,
    )

    /** Normalises a manifest or cue purpose slot; unknown slots fall back to [FALLBACK_PURPOSE]. */
    fun normalizePurpose(raw: String?): String {
        val clean = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return FALLBACK_PURPOSE
        return if (clean in UNIFIED_PURPOSES) clean else FALLBACK_PURPOSE
    }

    internal fun purposeAliases(purpose: String): List<String> = when (val norm = normalizePurpose(purpose)) {
        "greeting" -> listOf("greeting", "wake_greeting")
        "wake_greeting" -> listOf("wake_greeting", "greeting")
        else -> listOf(norm)
    }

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
        val targets = purposeAliases(purpose)
        val still = pickStill(manifest, targets) { file(it) != null }
        val clip = pickClip(manifest, targets) { file(it) != null }
        val audio = pickAudio(manifest.audio, targets) { file(it) != null }
        return Art(file(still), file(clip), clip?.durationMs, file(audio))
    }

    private fun pickStill(manifest: PackManifest, targets: List<String>, exists: (PackAsset) -> Boolean): PackAsset? {
        val available = manifest.stills.filter(exists)
        if (available.isEmpty()) return null
        val mine = targets.firstNotNullOfOrNull { slot ->
            available.filter { it.purpose != null && normalizePurpose(it.purpose) == slot }.takeIf { it.isNotEmpty() }
        } ?: available.filter { it.purpose != null && normalizePurpose(it.purpose) == FALLBACK_PURPOSE }.ifEmpty { available }
        return mine.firstOrNull { it.aspect == "9:16" } ?: mine.firstOrNull()
    }

    private fun pickClip(manifest: PackManifest, targets: List<String>, exists: (PackAsset) -> Boolean): PackAsset? {
        fun forSlot(slot: String): PackAsset? {
            val matches = manifest.clips.filter { normalizePurpose(it.purpose) == slot && exists(it) }
            // Return .mp4 for ExoPlayer when available; keep animated .webp working.
            return matches.firstOrNull { it.file.endsWith(".mp4", ignoreCase = true) } ?: matches.firstOrNull()
        }
        return targets.firstNotNullOfOrNull(::forSlot) ?: forSlot(FALLBACK_PURPOSE)
    }

    private fun pickAudio(audio: List<PackAsset>, targets: List<String>, exists: (PackAsset) -> Boolean): PackAsset? =
        targets.firstNotNullOfOrNull { slot -> audio.firstOrNull { normalizePurpose(it.purpose) == slot && exists(it) } }
}
