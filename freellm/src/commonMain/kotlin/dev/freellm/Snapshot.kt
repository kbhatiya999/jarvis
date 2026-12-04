package dev.freellm

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The text is not what the parser was told to expect (a file whose format FreeLLMAPI changed, an overrides file with a typo): the message says where. */
class FormatException(message: String) : Exception(message)

/** One note FreeLLMAPI keeps on a model ("Thinking tokens use output cap"). */
@Serializable
data class SnapshotQuirk(val slug: String = "", val title: String = "", val body: String = "", val severity: String = "")

/** A model's own per-minute and per-day caps as FreeLLMAPI lists them; a window it does not list is null. */
@Serializable
data class SnapshotLimits(val rpm: Int? = null, val rpd: Int? = null, val tpm: Int? = null, val tpd: Int? = null)

/**
 * One chat model row of FreeLLMAPI's catalogue, as it is published (`models[]`): [platform] is its provider id (see [Provider.snapshotId]); [limits] are its own per-model caps;
 * [sizeLabel] is the tier; [intelligenceRank] counts from 1 for the best. Keys the library does not use are ignored; keys it needs and the row lacks are a [FormatException].
 */
@Serializable
data class SnapshotModel(
    val platform: String,
    val modelId: String,
    val displayName: String? = null,
    val intelligenceRank: Int,
    val speedRank: Int? = null,
    val sizeLabel: String,
    val limits: SnapshotLimits,
    val monthlyTokenBudget: String? = null,
    /** Null when the catalogue does not know (about a sixth of its rows, none of the four providers' listed ones); the library then assumes [UNKNOWN_CONTEXT]. */
    val contextWindow: Int? = null,
    /** Null or "text" for a chat model; "image" and "audio" rows are media models, which the library does not use. */
    val modality: String? = null,
    val enabled: Boolean,
    val supportsVision: Boolean = false,
    val supportsTools: Boolean,
    val quirks: List<SnapshotQuirk> = emptyList(),
) {
    /** The tier; a row whose label is not one of the four (FreeLLMAPI uses "Gateway", "Preview", "120B MoE", "—" for some rows) counts as the smallest. */
    val tier: TierClass get() = Snapshot.tierOf(sizeLabel) ?: TierClass.SMALL
    val hasKnownTier: Boolean get() = Snapshot.tierOf(sizeLabel) != null
    val isChat: Boolean get() = modality == null || modality == "text"
}

@Serializable
private data class SnapshotPlatform(val id: String, val name: String)

@Serializable
private data class SnapshotFile(val version: String, val generatedAt: String, val tier: String? = null, val platforms: List<SnapshotPlatform>, val models: List<SnapshotModel>)

/**
 * FreeLLMAPI's public catalogue (the monthly tier of `GET https://api.freellmapi.co/v1/latest`, which every free install of theirs pulls without a key), read as published. The
 * parser needs only `version`, `generatedAt`, `platforms[]` and `models[]` (each with `platform`, `modelId`, `intelligenceRank`, `sizeLabel`, `limits`, `contextWindow`, `enabled`,
 * `supportsTools`); everything else in the file (embeddings, quirks, search engines, keys it has never heard of) is ignored. A key it needs that is missing, of another type, or a tier it
 * does not know is a [FormatException] naming the row: when FreeLLMAPI changes its format the failure is loud (the module's snapshot test, and the sync script that runs it), never a wrong number.
 */
data class Snapshot(val version: String, val generatedAt: String, val tier: String?, val platforms: Map<String, String>, val models: List<SnapshotModel>) {
    companion object {
        /** The context assumed for a chat model whose row has none: small enough not to send a big request blind. */
        const val UNKNOWN_CONTEXT = 32_768

        private val json = Json { ignoreUnknownKeys = true }

        /** The tier a `sizeLabel` names (Frontier, Large, Medium, Small), or null for any other label. */
        fun tierOf(label: String): TierClass? = when (label.lowercase()) {
            "frontier" -> TierClass.FRONTIER; "large" -> TierClass.LARGE; "medium" -> TierClass.MEDIUM; "small" -> TierClass.SMALL
            else -> null
        }

        fun parse(text: String): Snapshot {
            val file = try {
                json.decodeFromString(SnapshotFile.serializer(), text)
            } catch (e: SerializationException) {
                throw FormatException("the snapshot's format is not what the library reads: ${e.message?.lineSequence()?.firstOrNull()?.take(300)}")
            } catch (e: IllegalArgumentException) {
                throw FormatException("the snapshot's format is not what the library reads: ${e.message?.lineSequence()?.firstOrNull()?.take(300)}")
            }
            if (file.models.isEmpty()) throw FormatException("the snapshot's models[] is empty")
            // The tiers are the one vocabulary the ordering depends on: if almost none of the rows of the providers the library can call carry one of the four known labels, the format changed.
            val mine = file.models.filter { m -> m.isChat && Provider.entries.any { it.snapshotId == m.platform } }
            if (mine.isNotEmpty() && mine.count { it.hasKnownTier } * 2 < mine.size) throw FormatException("fewer than half of the rows of the supported providers carry a known sizeLabel (Frontier, Large, Medium, Small): the tier vocabulary changed")
            return Snapshot(file.version, file.generatedAt, file.tier, file.platforms.associate { it.id to it.name }, file.models)
        }
    }
}

/**
 * Where the bundled snapshot came from, written by the sync script next to the file (`freellmapi-source.json`): the URL, the snapshot's own version, time and tier, when it was fetched, the
 * SHA-256 of the file exactly as fetched, the Ed25519 signature the feed sent with it (base64, over those exact bytes), FreeLLMAPI's repository commit at that time (the code licence and the
 * docs it was read against), and the licence note.
 */
@Serializable
data class SnapshotSource(
    val url: String, val snapshotVersion: String, val generatedAt: String, val tier: String, val fetchedAt: String, val sha256: String, val signature: String,
    val repository: String, val repositoryCommit: String, val licence: String, val licenceNote: String,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): SnapshotSource = try {
            json.decodeFromString(serializer(), text)
        } catch (e: SerializationException) {
            throw FormatException("the source record is not readable: ${e.message?.lineSequence()?.firstOrNull()}")
        }
    }
}
