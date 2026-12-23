package com.kbhatiya999.jarvis.core.persona.pack

import kotlinx.serialization.json.JsonObject

/** Plan 77/2.1: the stable error codes (same names as tools/persona_studio/validate.py). */
enum class PackErrorCode {
    ZIP_SLIP, TOO_LARGE, BOMB, NO_MANIFEST, BAD_ASPECT, SYMLINK, BAD_EXTENSION, BAD_NAME,
    NOT_ZIP, ZIP_TOO_LARGE, TOO_MANY_ENTRIES, BAD_MANIFEST, MISSING_FILE, ASSET_TOO_BIG, USER_LOCAL_BUNDLED,
}

data class PackError(val code: PackErrorCode, val detail: String)

enum class PackMode { BUNDLED, SAF }

/** Limits from `x-pack-limits` in tools/persona_studio/schema/manifest.v2.json. */
data class PackLimits(
    val entriesMax: Int = 200,
    val entryBytesMax: Long = 2L * 1024 * 1024,
    val totalBytesMax: Long = 40L * 1024 * 1024,
    val ratioMax: Long = 100,
    val bundledZipBytesMax: Long = 5L * 1024 * 1024,
    val safZipBytesMax: Long = 25L * 1024 * 1024,
    val stillBytesMax: Long = 122_880,
    val clipBytesMax: Long = 819_200,
    val audioBytesMax: Long = 81_920,
    val captionsBytesMax: Long = 65_536,
    val fontBytesMax: Long = 153_600,
    val aspectTolerance: Double = 0.02,
    val allowedExtensions: Set<String> = setOf(".webp", ".png", ".jpg", ".ogg", ".vtt", ".ttf", ".json"),
) {
    fun zipMax(mode: PackMode): Long = if (mode == PackMode.BUNDLED) bundledZipBytesMax else safZipBytesMax
}

/** One central-directory record. Sizes are what the zip header DECLARES; they may lie, so reads are capped. */
data class PackEntry(
    val name: String,
    val isSymlink: Boolean,
    val utf8Flag: Boolean,
    val declaredSize: Long,
    val compressedSize: Long,
)

interface PackEntries {
    /** Size of the zip file in bytes. */
    val zipBytes: Long
    val entries: List<PackEntry>

    /**
     * Reads the entry through a counted reader. Returns null when the entry is missing or holds MORE than [maxBytes]
     * real bytes (whatever its header says); never returns more than [maxBytes].
     */
    fun read(name: String, maxBytes: Long): ByteArray?
}

data class PackAsset(
    val file: String,
    val credit: String,
    val license: String,
    val sourceUrl: String,
    val aspect: String? = null,
    val purpose: String? = null,
    val durationMs: Long? = null,
    /** T122 optional relative path to a WebVTT (.vtt) captions file carrying the asset's own words. */
    val captions: String? = null,
)

data class PackCoach(
    val styleInstructions: String,
    val decisionLenses: List<String>,
    val linesByPurpose: Map<String, List<String>>,
)

data class PackTokens(
    val dark: Boolean,
    val colors: Map<String, String>,
    val bodyStyle: String,
    val displayFont: String?,
    val shape: Map<String, Double>,
)

data class PackManifest(
    val id: String,
    val name: String,
    val version: Int,
    val aspects: List<String>,
    val stills: List<PackAsset>,
    val clips: List<PackAsset>,
    val audio: List<PackAsset>,
    val font: PackAsset?,
    val tokens: PackTokens,
    val coach: PackCoach,
    val motion: JsonObject?,
)

data class PackResult(val errors: List<PackError>, val manifest: PackManifest?) {
    val isValid: Boolean get() = errors.isEmpty() && manifest != null
}
