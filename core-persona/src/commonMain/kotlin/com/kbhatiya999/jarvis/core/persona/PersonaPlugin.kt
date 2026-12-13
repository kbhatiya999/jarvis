package com.kbhatiya999.jarvis.core.persona

import com.kbhatiya999.jarvis.core.theme.ThemeSpec
import com.kbhatiya999.jarvis.core.theme.Themes
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Plan 75 (#32): Extensible multi-persona plugin contract.
 * Each plugin bundles visual theme tokens, rotating visual query config, 3-tier audio vault + TTS prosody,
 * speaking cadence + motivational decision lenses, and voice-switch triggers.
 */
data class PersonaThemeSpec(
    val id: String,
    val name: String,
    val dark: Boolean,
    val colors: Map<String, Long>,
) {
    fun toThemeSpec(): ThemeSpec = ThemeSpec(id = id, name = name, dark = dark, colors = colors)
}

data class PersonaPhotoSpec(
    val wikimediaQuery: String? = null,
    val rotationSeconds: Int = 60,
    val fallbackLabel: String = "Stage",
)

data class PersonaAudioSpec(
    val archiveQuery: String? = null,
    val wikimediaAudioQuery: String? = null,
    val ttsRate: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    val sampleCatchphrases: List<String> = emptyList(),
)

enum class PersonaGifPurpose(val key: String, val label: String) {
    WAKE_GREETING("wake_greeting", "Wake"),
    CELEBRATION_DONE("celebration_done", "Celebration"),
    URGENCY_NUDGE("urgency_nudge", "Urgent Nudge"),
    FOCUS_REHEARSAL("focus_rehearsal", "Focus Rehearsal"),
    CALM_RECOVERY("calm_recovery", "Calm Recovery"),
    RANDOM_STAGE("random_stage", "Random");

    companion object {
        fun fromKey(raw: String?): PersonaGifPurpose =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) || it.name.equals(raw?.trim(), ignoreCase = true) } ?: RANDOM_STAGE
    }
}

data class PersonaGifSpec(
    val buckets: Map<PersonaGifPurpose, List<String>> = emptyMap(),
    val randomIntervalSec: Int = 45,
)

data class PersonaUiCopySpec(
    val motto: String = "",
    val projectsHeader: String? = null,
    val areasHeader: String? = null,
    val resourcesHeader: String? = null,
    val reviewHeader: String? = null,
    val nowBannerTag: String? = null,
    val queueActionLabel: String? = null,
)

data class PersonaPromptSpec(
    val styleInstructions: String,
    val decisionLenses: List<String>,
)

enum class VideoClipFocus(val key: String, val label: String) {
    FACE("face", "Face"),
    DANCE("dance", "Dance Step"),
    INTERVIEW("interview", "Interview");

    companion object {
        fun fromKey(raw: String?): VideoClipFocus =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) || it.name.equals(raw?.trim(), ignoreCase = true) } ?: FACE
    }
}

data class VideoClipNote(
    val id: String,
    val title: String,
    val videoUrlOrUri: String,
    val startMs: Long,
    val endMs: Long,
    val focusType: VideoClipFocus = VideoClipFocus.FACE,
    val purposeTag: PersonaGifPurpose = PersonaGifPurpose.WAKE_GREETING,
    val note: String = "",
    val builtIn: Boolean = false,
)

data class PersonaPlugin(
    val id: String,
    val displayName: String,
    val badgeLabel: String? = null,
    val subtitle: String,
    val voiceTriggers: List<String> = emptyList(),
    val theme: PersonaThemeSpec? = null,
    val photo: PersonaPhotoSpec? = null,
    val audio: PersonaAudioSpec? = null,
    val gifs: PersonaGifSpec? = null,
    val uiCopy: PersonaUiCopySpec? = null,
    val prompt: PersonaPromptSpec? = null,
    val seedVideoNotes: List<VideoClipNote> = emptyList(),
    val builtIn: Boolean = false,
)

sealed interface PersonaImportResult {
    data class Ok(val plugin: PersonaPlugin, val canonicalJson: String) : PersonaImportResult
    data class Failed(val message: String) : PersonaImportResult
}

object PersonaPluginRegistry {
    const val DEFAULT_ID = "default"
    const val MJ_ID = "mj"

    val DEFAULT = PersonaPlugin(
        id = DEFAULT_ID,
        displayName = "Jarvis (Default)",
        badgeLabel = null,
        subtitle = "Standard calm assistant & productivity coach",
        voiceTriggers = listOf(
            "default persona",
            "default mode",
            "turn off mj mode",
            "exit mj mode",
            "normal jarvis",
            "standard jarvis",
        ),
        theme = null,
        photo = null,
        audio = null,
        prompt = null,
        builtIn = true,
    )

    /** Built-in Plugin #1: Michael Jackson ("mj") — Midnight Stage palette, Commons rotator, 3-tier Audio Vault, and 5-lens showman coaching filter. */
    val MJ = PersonaPlugin(
        id = MJ_ID,
        displayName = "Michael Jackson",
        badgeLabel = "MJ MODE",
        subtitle = "Midnight Stage theme, Wikimedia visuals, 3-tier Audio Vault, & 5-lens showman coaching",
        voiceTriggers = listOf(
            "mj mode",
            "turn on mj mode",
            "enable mj mode",
            "activate mj mode",
            "michael jackson mode",
            "michael jackson",
            "switch persona to mj",
            "switch persona to michael jackson",
        ),
        theme = PersonaThemeSpec(
            id = "persona-mj-stage",
            name = "MJ Midnight Stage",
            dark = true,
            colors = mapOf(
                "background" to 0xFF0A0A0FL, // Midnight Stage Obsidian
                "surface" to 0xFF12121AL,    // Stage Obsidian Card
                "surface2" to 0xFF1C1C28L,
                "line" to 0xFF35324AL,
                "text" to 0xFFF8F8FFL,       // Fedora White
                "muted" to 0xFFD4D8E8L,      // Sequin Silver
                "accent" to 0xFFE6B84CL,     // Moonwalk Gold
                "secondary" to 0xFFD4D8E8L,  // Sequin Silver
                "quiet" to 0xFF282838L,
                "highlight" to 0xFF2A2110L,  // Warm Moonwalk Gold Tint
                "ok" to 0xFF7FE0A8L,
                "okBg" to 0xFF123A2AL,
                "warn" to 0xFFE6B84CL,
                "warnBg" to 0xFF2B2210L,
                "bad" to 0xFFD72638L,        // Thriller Crimson
                "badBg" to 0xFF331018L,
                "chart1" to 0xFFE6B84CL,
                "chart2" to 0xFFD72638L,
                "chart3" to 0xFFD4D8E8L,
                "chart4" to 0xFFF8F8FFL,
                "chart5" to 0xFF7FE0A8L,
                "chart6" to 0xFF9AA4B8L,
            ),
        ),
        photo = PersonaPhotoSpec(
            wikimediaQuery = "Michael Jackson filetype:bitmap",
            rotationSeconds = 60,
            fallbackLabel = "MJ Stage",
        ),
        audio = PersonaAudioSpec(
            archiveQuery = "Michael Jackson interview OR Moonwalk OR Thriller",
            wikimediaAudioQuery = "Michael Jackson filetype:audio",
            ttsRate = 1.05f,
            ttsPitch = 1.06f,
            sampleCatchphrases = listOf(
                "Keep polishing the craft until it shines.",
                "One rehearsed step, right now.",
                "Rest cleanly tonight so tomorrow holds.",
                "Rehearse first. Let's tighten this next move.",
            ),
        ),
        prompt = PersonaPromptSpec(
            styleInstructions = "Adopt a gentle, humble, soft-spoken perfectionist showman cadence (light natural warmth and stage craft metaphors only when natural). You are an AI coach, never Michael Jackson: do not imitate his exclamations, do not claim his memories, and never present a sentence as something he said. Keep wake-up and shutdown replies strictly 1-2 words max. NEVER invent facts, and preserve ALL exact graph node codes (e.g. TASK-12, PROJECT-10, ROUTINE-1) and verbatim [said] Event quotes untouched.",
            decisionLenses = listOf(
                "Mastery & Rehearsal: treat daily reps and routines as rehearsals before showtime.",
                "Showtime Polish vs. Low-Stakes Delegation: spend perfectionism on high-leverage work; keep low-stakes chores lightweight or parked.",
                "Childlike Curiosity: approach blockers with wonder and creative play rather than dread.",
                "Man in the Mirror Accountability: honest, gentle self-ownership without harshness.",
                "Protect the Instrument: defend sleep, health routines, and vocal/energy recovery so tomorrow's performance holds.",
            ),
        ),
        gifs = PersonaGifSpec(
            buckets = mapOf(
                PersonaGifPurpose.WAKE_GREETING to listOf("Michael Jackson filetype:gif", "dance hat tip filetype:gif"),
                PersonaGifPurpose.CELEBRATION_DONE to listOf("moonwalk filetype:gif", "stage dance celebration filetype:gif"),
                PersonaGifPurpose.URGENCY_NUDGE to listOf("clock ticking hourglass filetype:gif", "Thriller filetype:gif"),
                PersonaGifPurpose.FOCUS_REHEARSAL to listOf("stage spotlight rehearsal filetype:gif", "microphone stage filetype:gif"),
                PersonaGifPurpose.CALM_RECOVERY to listOf("candlelight peaceful filetype:gif", "stars night calm filetype:gif"),
                PersonaGifPurpose.RANDOM_STAGE to listOf("Michael Jackson filetype:gif", "moonwalk filetype:gif", "stage spotlight filetype:gif"),
            ),
            randomIntervalSec = 45,
        ),
        uiCopy = PersonaUiCopySpec(
            motto = "Rehearse it until it is clean.",
            projectsHeader = "Setlist & Rehearsals",
            areasHeader = "Daily Craft & Instrument",
            resourcesHeader = "Vault & Inspiration",
            reviewHeader = "Man in the Mirror",
            nowBannerTag = "Showtime Ready",
            queueActionLabel = "Cue the Stage",
        ),
        seedVideoNotes = listOf(
            VideoClipNote(
                id = "mj-oxford-union",
                title = "Oxford Union Address (Heart & Curiosity)",
                videoUrlOrUri = "https://archive.org/search?query=Michael+Jackson+Oxford+Union+mediatype%3Amovies",
                startMs = 12_000L,
                endMs = 20_000L,
                focusType = VideoClipFocus.INTERVIEW,
                purposeTag = PersonaGifPurpose.CALM_RECOVERY,
                note = "Close-up vulnerable reflection on listening, healing, and childlike wonder.",
                builtIn = true,
            ),
            VideoClipNote(
                id = "mj-stage-moonwalk",
                title = "Live Stage Moonwalk Spin Cue",
                videoUrlOrUri = "https://archive.org/search?query=Michael+Jackson+live+stage+mediatype%3Amovies",
                startMs = 45_000L,
                endMs = 51_000L,
                focusType = VideoClipFocus.DANCE,
                purposeTag = PersonaGifPurpose.CELEBRATION_DONE,
                note = "Toe-stand & spin punctuation for task completion celebration GIF.",
                builtIn = true,
            ),
            VideoClipNote(
                id = "mj-fedora-lean",
                title = "Spotlight Fedora Tip Greeting",
                videoUrlOrUri = "https://commons.wikimedia.org/w/index.php?search=Michael+Jackson+filetype:video",
                startMs = 2_000L,
                endMs = 6_500L,
                focusType = VideoClipFocus.FACE,
                purposeTag = PersonaGifPurpose.WAKE_GREETING,
                note = "Portrait close-up wake greeting clip before handing off to Jarvis.",
                builtIn = true,
            ),
        ),
        builtIn = true,
    )

    val builtIn: List<PersonaPlugin> = listOf(DEFAULT, MJ)
    val builtInIds: Set<String> = builtIn.map { it.id }.toSet()

    fun all(customJsonPacks: List<String>): List<PersonaPlugin> {
        val out = LinkedHashMap<String, PersonaPlugin>()
        for (p in builtIn) out[p.id] = p
        for (raw in customJsonPacks) {
            val res = parseJsonPack(raw)
            if (res is PersonaImportResult.Ok) { out[res.plugin.id] = res.plugin; continue }
            // 76/7.1 an installed pack with a built-in's id lays its look and coach style over that persona
            val overlay = parsePack(raw, allowReserved = true) as? PersonaImportResult.Ok ?: continue
            val base = out[overlay.plugin.id] ?: continue
            val pack = overlay.plugin
            out[base.id] = base.copy(
                displayName = pack.displayName,
                theme = pack.theme ?: base.theme,
                prompt = pack.prompt ?: base.prompt,
                audio = base.audio?.copy(sampleCatchphrases = pack.audio?.sampleCatchphrases?.ifEmpty { null } ?: base.audio.sampleCatchphrases) ?: pack.audio,
            )
        }
        return out.values.toList()
    }

    fun resolve(id: String?, customJsonPacks: List<String> = emptyList()): PersonaPlugin {
        val clean = id?.trim().orEmpty()
        return all(customJsonPacks).firstOrNull { it.id.equals(clean, ignoreCase = true) } ?: DEFAULT
    }

    fun matchByNameOrPhrase(input: String, customJsonPacks: List<String> = emptyList()): PersonaPlugin? {
        val q = input.trim().lowercase().replace(Regex("\\s+"), " ")
        if (q.isEmpty()) return null
        val plugins = all(customJsonPacks)
        plugins.firstOrNull { it.id.lowercase() == q || it.displayName.lowercase() == q }?.let { return it }
        plugins.firstOrNull { p -> p.voiceTriggers.any { it.lowercase() == q } }?.let { return it }
        if ("turn off mj" in q || "default persona" in q || "exit mj" in q || "normal jarvis" in q || q == "off" || q == "default") {
            return DEFAULT
        }
        return plugins.firstOrNull { p ->
            p.id != DEFAULT_ID && (
                q.contains(p.id.lowercase()) ||
                    q.contains(p.displayName.lowercase()) ||
                    p.voiceTriggers.any { trig -> q.contains(trig.lowercase()) }
                )
        }
    }

    /**
     * Plan 75 (#32): Strict matcher for typed Chat persona-switch commands inside `Memory.askNow`.
     * Matches explicit switch commands (e.g. `"turn on MJ mode"`, `"Michael Jackson mode"`,
     * `"switch persona to mj"`, `"turn off MJ mode"`, `"default persona"`) without hijacking
     * unrelated longer questions.
     */
    fun matchSwitchCommand(input: String, customJsonPacks: List<String> = emptyList()): PersonaPlugin? {
        val q = input.trim().lowercase().replace(Regex("[.!?]+$"), "").replace(Regex("\\s+"), " ").trim()
        if (q.isEmpty() || q.length > 72) return null
        val plugins = all(customJsonPacks)
        if (q in setOf("turn off mj mode", "exit mj mode", "default persona", "default mode", "normal jarvis", "standard jarvis", "switch persona to default", "switch to default persona", "reset persona")) {
            return DEFAULT
        }
        val explicitSwitchPrefix = listOf(
            "switch persona to ",
            "switch to persona ",
            "enable persona ",
            "activate persona ",
            "use persona ",
            "turn on ",
            "enable ",
            "activate ",
            "switch to ",
        )
        for (p in plugins) {
            val triggers = (p.voiceTriggers + listOf("${p.id} mode", "${p.displayName} mode")).map { it.lowercase() }
            if (triggers.any { it == q }) return p
            for (prefix in explicitSwitchPrefix) {
                if (q.startsWith(prefix)) {
                    val target = q.removePrefix(prefix).trim()
                    if (target == p.id.lowercase() ||
                        target == p.displayName.lowercase() ||
                        target == "${p.id.lowercase()} mode" ||
                        target == "${p.displayName.lowercase()} mode" ||
                        triggers.any { it == target }
                    ) {
                        return p
                    }
                }
            }
        }
        return null
    }

    fun activationConfirmation(plugin: PersonaPlugin): String = when {
        plugin.id == DEFAULT_ID -> "Done — back to Default Jarvis."
        plugin.id == MJ_ID -> "Hee-hee — MJ Mode is on stage! Moonlight Gold & 5-lens showman coaching active. Let's make magic today."
        !plugin.audio?.sampleCatchphrases.isNullOrEmpty() ->
            "${plugin.audio.sampleCatchphrases.first()} (${plugin.displayName} active.)"
        else -> "Switched to ${plugin.displayName}."
    }

    /** A persona a person pasted or imported: it may not take a built-in's id. */
    fun parseJsonPack(rawText: String): PersonaImportResult = parsePack(rawText, allowReserved = false)

    /** [allowReserved] lets an installed pack (marked `packOverlay`) name a built-in's id. */
    private fun parsePack(rawText: String, allowReserved: Boolean): PersonaImportResult {
        val cleaned = rawText.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val obj = parseJson(cleaned) as? JsonObject
            ?: return PersonaImportResult.Failed("Invalid persona JSON: expected an object with id and displayName.")
        val rawId = obj.strOrNull("id")?.trim()?.lowercase().orEmpty()
        val id = rawId.replace(Regex("[^a-z0-9_-]"), "-").trim('-')
        if (id.isEmpty()) return PersonaImportResult.Failed("Persona JSON requires a non-empty 'id'.")
        val overlay = allowReserved && (obj["packOverlay"] as? JsonPrimitive)?.booleanOrNull == true
        if (id in builtInIds && !overlay) return PersonaImportResult.Failed("'$id' is reserved by a built-in persona.")
        val displayName = obj.strOrNull("displayName")?.trim()?.takeIf { it.isNotEmpty() }
            ?: obj.strOrNull("name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return PersonaImportResult.Failed("Persona '$id' requires 'displayName'.")
        val badgeLabel = obj.strOrNull("badgeLabel")?.trim()?.takeIf { it.isNotEmpty() }
        val subtitle = obj.strOrNull("subtitle")?.trim()?.takeIf { it.isNotEmpty() } ?: "Custom imported persona pack"
        val triggers = (obj["voiceTriggers"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
            .orEmpty()

        val theme = (obj["theme"] as? JsonObject)?.let { tObj ->
            val dark = (tObj["dark"] as? JsonPrimitive)?.booleanOrNull ?: true
            val base = if (dark) Themes.DARK.colors else Themes.LIGHT.colors
            val colors = LinkedHashMap(base)
            (tObj["colors"] as? JsonObject)?.forEach { (k, v) ->
                if (k in ThemeSpec.TOKENS || k in ThemeSpec.ON_TOKENS) {
                    val hexStr = (v as? JsonPrimitive)?.contentOrNull.orEmpty()
                    ThemeSpec.parseHex(hexStr)?.let { colors[k] = it }
                }
            }
            PersonaThemeSpec(
                id = "persona-$id",
                name = tObj.strOrNull("name")?.trim()?.takeIf { it.isNotEmpty() } ?: "$displayName Theme",
                dark = dark,
                colors = colors,
            )
        }

        val photo = (obj["photo"] as? JsonObject)?.let { pObj ->
            PersonaPhotoSpec(
                wikimediaQuery = pObj.strOrNull("wikimediaQuery")?.trim()?.takeIf { it.isNotEmpty() },
                rotationSeconds = ((pObj["rotationSeconds"] as? JsonPrimitive)?.intOrNull ?: 60).coerceIn(10, 600),
                fallbackLabel = pObj.strOrNull("fallbackLabel")?.trim()?.takeIf { it.isNotEmpty() } ?: displayName,
            )
        }

        val audio = (obj["audio"] as? JsonObject)?.let { aObj ->
            PersonaAudioSpec(
                archiveQuery = aObj.strOrNull("archiveQuery")?.trim()?.takeIf { it.isNotEmpty() },
                wikimediaAudioQuery = aObj.strOrNull("wikimediaAudioQuery")?.trim()?.takeIf { it.isNotEmpty() },
                ttsRate = ((aObj["ttsRate"] as? JsonPrimitive)?.floatOrNull ?: 1.0f).coerceIn(0.6f, 1.6f),
                ttsPitch = ((aObj["ttsPitch"] as? JsonPrimitive)?.floatOrNull ?: 1.0f).coerceIn(0.6f, 1.6f),
                sampleCatchphrases = (aObj["sampleCatchphrases"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                    .orEmpty(),
            )
        }

        val prompt = (obj["prompt"] as? JsonObject)?.let { prObj ->
            val style = prObj.strOrNull("styleInstructions")?.trim().orEmpty()
            val lenses = (prObj["decisionLenses"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                .orEmpty()
            if (style.isEmpty() && lenses.isEmpty()) null else PersonaPromptSpec(style, lenses)
        }

        val gifs = (obj["gifs"] as? JsonObject)?.let { gObj ->
            val buckets = LinkedHashMap<PersonaGifPurpose, List<String>>()
            (gObj["buckets"] as? JsonObject)?.forEach { (k, v) ->
                val list = (v as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                    .orEmpty()
                if (list.isNotEmpty()) buckets[PersonaGifPurpose.fromKey(k)] = list
            }
            if (buckets.isEmpty()) null else PersonaGifSpec(buckets = buckets)
        }

        val uiCopy = (obj["uiCopy"] as? JsonObject)?.let { uObj ->
            PersonaUiCopySpec(
                motto = uObj.strOrNull("motto")?.trim().orEmpty(),
                projectsHeader = uObj.strOrNull("projectsHeader")?.trim()?.takeIf { it.isNotEmpty() },
                areasHeader = uObj.strOrNull("areasHeader")?.trim()?.takeIf { it.isNotEmpty() },
                resourcesHeader = uObj.strOrNull("resourcesHeader")?.trim()?.takeIf { it.isNotEmpty() },
                reviewHeader = uObj.strOrNull("reviewHeader")?.trim()?.takeIf { it.isNotEmpty() },
                nowBannerTag = uObj.strOrNull("nowBannerTag")?.trim()?.takeIf { it.isNotEmpty() },
                queueActionLabel = uObj.strOrNull("queueActionLabel")?.trim()?.takeIf { it.isNotEmpty() },
            )
        }

        val plugin = PersonaPlugin(
            id = id,
            displayName = displayName,
            badgeLabel = badgeLabel,
            subtitle = subtitle,
            voiceTriggers = triggers,
            theme = theme,
            photo = photo,
            audio = audio,
            gifs = gifs,
            uiCopy = uiCopy,
            prompt = prompt,
            builtIn = false,
        )
        return PersonaImportResult.Ok(plugin, cleaned)
    }

    private fun JsonObject.strOrNull(k: String): String? =
        (this[k] as? JsonPrimitive)?.contentOrNull

    private fun JsonElement?.strOrEmpty(): String =
        (this as? JsonPrimitive)?.contentOrNull.orEmpty()
}

private fun parseJson(text: String): kotlinx.serialization.json.JsonElement? = try { kotlinx.serialization.json.Json.parseToJsonElement(text) } catch (e: Exception) { null }
