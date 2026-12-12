package com.kbhatiya999.jarvis.core.persona.pack

import com.kbhatiya999.jarvis.core.persona.PersonaPlugin
import com.kbhatiya999.jarvis.core.theme.ThemeSpec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 76/7.1 An installed pack as a persona, and which of its pictures, clips and bites a stage cue uses. Pure. */
object PackPersona {
    /** Pack colour names that differ from the theme's token names. */
    private val colorNames = mapOf("primary" to "text", "danger" to "bad")

    /**
     * The persona JSON the registry reads for [manifest]. [base] is the built-in persona with the same id (if any): its colours stay where the pack names none. `packOverlay` marks it as coming from
     * an installed pack, the only way a reserved id may be replaced.
     */
    fun json(manifest: PackManifest, base: PersonaPlugin? = null): String {
        val colors = LinkedHashMap<String, String>()
        base?.theme?.colors?.forEach { (k, v) -> colors[k] = ThemeSpec.hex(v) }
        manifest.tokens.colors.forEach { (k, v) -> colors[colorNames[k] ?: k] = v }
        fun text(s: String) = JsonPrimitive(s)
        fun list(l: List<String>) = JsonArray(l.map(::text))
        val fields = linkedMapOf(
            "id" to text(manifest.id),
            "displayName" to text(manifest.name),
            "badgeLabel" to text(manifest.name.uppercase().take(14)), // the badge on Now is the way onto the stage
            "subtitle" to text("Installed pack, version ${manifest.version}"),
            "packOverlay" to JsonPrimitive(true),
            "voiceTriggers" to list(listOf("${manifest.name.lowercase()} mode")),
            "theme" to JsonObject(mapOf("dark" to JsonPrimitive(manifest.tokens.dark), "colors" to JsonObject(colors.mapValues { text(it.value) }))),
            "prompt" to JsonObject(mapOf("styleInstructions" to text(manifest.coach.styleInstructions), "decisionLenses" to list(manifest.coach.decisionLenses))),
            "audio" to JsonObject(mapOf("sampleCatchphrases" to list(manifest.coach.linesByPurpose.values.flatten()))),
        )
        return JsonObject(fields).toString()
    }

    /** The still for [purpose]: its own, else any, preferring the tall (9:16) one. */
    fun still(manifest: PackManifest, purpose: String): PackAsset? {
        val mine = manifest.stills.filter { it.purpose == purpose }.ifEmpty { manifest.stills }
        return mine.firstOrNull { it.aspect == "9:16" } ?: mine.firstOrNull()
    }

    fun clip(manifest: PackManifest, purpose: String): PackAsset? = manifest.clips.firstOrNull { it.purpose == purpose }

    fun audio(manifest: PackManifest, purpose: String): PackAsset? = manifest.audio.firstOrNull { it.purpose == purpose }
}
