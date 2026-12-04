package dev.freellm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * One free model as the router sees it: FreeLLMAPI's row for it ([Snapshot]) with the local [Overrides] on top. [duties] are what it is trusted with before it is graded (empty:
 * never picked for a duty, but listed); [pool] are limits shared by every model of the provider on one account (OpenRouter's 50 free requests a day, NVIDIA's 40 a minute).
 * [source] says where the numbers come from, in the order they were applied.
 */
data class TierModel(
    val provider: Provider,
    val id: String,
    val label: String,
    val duties: Set<Duty>,
    val tools: Boolean,
    val context: Int,
    val limits: Limits,
    val tier: TierClass,
    val rank: Int,
    val pool: Limits? = null,
    val day: DayBoundary = DayBoundary.UTC,
    val source: String,
    /** "YYYY-MM-DD": when the numbers were last checked (the snapshot's date, or an override's). */
    val checked: String,
    /** What was learned about it that the numbers do not say. */
    val note: String? = null,
) {
    val ref get() = ModelRef(provider, id)
}

/**
 * What the app knows better than the snapshot, applied on top of it and never written into it. Each [ModelOverride] is keyed by provider and model id; a provider's own facts
 * (day boundary, how it counts) are [ProviderSpec]s. Layers are applied in order, later ones over earlier ones.
 */
data class Overrides(val models: List<ModelOverride> = emptyList()) {
    operator fun plus(o: Overrides) = Overrides(models + o.models)

    companion object {
        /**
         * The file format (`overrides.json`): `{"models":[{"provider":"GROQ","id":"…","limits":{"tpm":null,"itpm":7000},"pool":{"rpm":40},"duties":["HEAVY"],"label":"…","note":"…","source":"…","checked":"YYYY-MM-DD","use":true}]}`.
         * In `limits` a number sets a window and an explicit `null` clears it (the snapshot's number is wrong); a window left out stays as the snapshot has it. An unknown key is an error.
         */
        fun parse(text: String): Overrides {
            val root = Json.parseToJsonElement(text) as? JsonObject ?: throw FormatException("overrides: not an object")
            val rows = root["models"] as? JsonArray ?: return Overrides()
            val known = setOf("provider", "id", "limits", "pool", "duties", "label", "note", "source", "checked", "use", "disabled", "context", "tools", "tier", "rank")
            return Overrides(rows.mapIndexed { i, r ->
                val o = r as? JsonObject ?: throw FormatException("overrides.models[$i] is not an object")
                (o.keys - known).firstOrNull()?.let { throw FormatException("overrides.models[$i]: unknown key \"$it\"") }
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                val p = s("provider")?.let { n -> Provider.entries.firstOrNull { it.name == n } } ?: throw FormatException("overrides.models[$i]: unknown provider \"${s("provider")}\"")
                fun patch(k: String): Map<Window, Int?>? = (o[k] as? JsonObject)?.let { l ->
                    l.entries.associate { (w, v) ->
                        val win = Window.entries.firstOrNull { it.name.equals(w, ignoreCase = true) } ?: throw FormatException("overrides.models[$i].$k: unknown window \"$w\"")
                        win to (if (v is JsonNull) null else (v as? JsonPrimitive)?.intOrNull ?: throw FormatException("overrides.models[$i].$k.$w is not a number"))
                    }
                }
                ModelOverride(
                    p, s("id") ?: throw FormatException("overrides.models[$i] lacks \"id\""),
                    limits = patch("limits"), pool = patch("pool")?.let { m -> Limits().let { l -> m.entries.fold(l) { a, (w, v) -> a.with(w, v) } } },
                    duties = (o["duties"] as? JsonArray)?.map { d -> Duty.entries.firstOrNull { it.name == (d as? JsonPrimitive)?.contentOrNull } ?: throw FormatException("overrides.models[$i]: unknown duty $d") }?.toSet(),
                    label = s("label"), note = s("note"), source = s("source"), checked = s("checked"),
                    use = (o["use"] as? JsonPrimitive)?.booleanOrNull, disabled = (o["disabled"] as? JsonPrimitive)?.booleanOrNull,
                    context = (o["context"] as? JsonPrimitive)?.intOrNull, tools = (o["tools"] as? JsonPrimitive)?.booleanOrNull,
                    tier = s("tier")?.let { Snapshot.tierOf(it) ?: throw FormatException("overrides.models[$i]: unknown tier \"$it\"") }, rank = (o["rank"] as? JsonPrimitive)?.intOrNull,
                )
            })
        }
    }
}

/** A change to one model's row. A null field leaves the snapshot's value. [use]: the app lists this model (see [ModelCatalogue.build]); [disabled]: drop it. */
data class ModelOverride(
    val provider: Provider,
    val id: String,
    /** Windows to set (a number) or clear (null) on the model's own limits. */
    val limits: Map<Window, Int?>? = null,
    /** Limits the model shares with the provider's other models on one account. */
    val pool: Limits? = null,
    val duties: Set<Duty>? = null,
    val label: String? = null,
    val note: String? = null,
    val source: String? = null,
    val checked: String? = null,
    val use: Boolean? = null,
    val disabled: Boolean? = null,
    val context: Int? = null,
    val tools: Boolean? = null,
    val tier: TierClass? = null,
    val rank: Int? = null,
) {
    val ref get() = ModelRef(provider, id)
}

/**
 * The catalogue the router and the ledger work from. [all] is every enabled row FreeLLMAPI lists for a provider the library can call, with the overrides applied; [models] is the
 * part the app uses: with [Select.LISTED] only what an override names (with duties, or `use`), with [Select.ALL] everything. [source] says which snapshot it was built from.
 */
class ModelCatalogue(val all: List<TierModel>, val models: List<TierModel>, val source: SnapshotSource?, val snapshotVersion: String?) {
    enum class Select { ALL, LISTED }

    fun of(ref: ModelRef): TierModel? = models.firstOrNull { it.ref == ref }

    fun of(provider: Provider): List<TierModel> = models.filter { it.provider == provider }

    /** The models trusted with [duty] before any grade. */
    fun forDuty(duty: Duty): List<TierModel> = models.filter { duty in it.duties }

    /** The most one request to [ref] may come to by the catalogue alone (its smaller token limit), or null when it states none. */
    fun requestCap(ref: ModelRef): Int? = of(ref)?.let { m -> listOfNotNull(m.limits.tpm, m.limits.itpm, m.pool?.tpm, m.pool?.itpm).minOrNull() }

    /**
     * Whether [ref] is a model with a small budget (its request must be shrunk to fit): its token limit is under [SMALL_BELOW], whether the catalogue, or, for a model it does not
     * list, the provider's default budget ([TokenBudget.limit]) says so. Gemini's limits are far above any request an app is likely to make.
     */
    fun small(ref: ModelRef): Boolean = (requestCap(ref) ?: TokenBudget.limit(ref))?.let { it < SMALL_BELOW } ?: false

    companion object {
        const val SMALL_BELOW = 100_000
        private const val SNAPSHOT_FILE = "freellmapi-catalog.json"
        private const val SOURCE_FILE = "freellmapi-source.json"
        private const val OVERRIDES_FILE = "overrides.json"

        /**
         * Builds the catalogue from [snapshot] and the [layers] of overrides. Every override must name a model the snapshot has (unless it only adds `use` to nothing): an override
         * for a model FreeLLMAPI dropped is an error saying so, because the number it corrects (or the duty it gives) no longer has a row to apply to.
         */
        fun build(snapshot: Snapshot, source: SnapshotSource?, layers: List<Overrides>, select: Select = Select.ALL): ModelCatalogue {
            val byRef = HashMap<ModelRef, SnapshotModel>()
            for (m in snapshot.models) {
                if (!m.enabled || !m.isChat) continue
                val p = Provider.entries.firstOrNull { it.snapshotId == m.platform } ?: continue
                byRef[ModelRef(p, m.modelId)] = m
            }
            val all = layers.flatMap { it.models }
            val missing = all.filter { it.ref !in byRef && it.disabled != true }.map { it.ref }.distinct()
            if (missing.isNotEmpty()) throw FormatException("overrides name models the snapshot ${snapshot.version} does not list (FreeLLMAPI dropped or renamed them): ${missing.joinToString()}")
            val date = snapshot.generatedAt.take(10)
            val rows = ArrayList<TierModel>()
            for ((ref, m) in byRef) {
                val layered = all.filter { it.ref == ref }
                if (layered.any { it.disabled == true }) continue
                var t = TierModel(
                    ref.provider, ref.id, (m.displayName ?: m.modelId), emptySet(), m.supportsTools, m.contextWindow ?: Snapshot.UNKNOWN_CONTEXT, Limits(m.limits.rpm, m.limits.rpd, m.limits.tpm, null, m.limits.tpd), m.tier, m.intelligenceRank, null,
                    ProviderSpecs.of(ref.provider).day, "FreeLLMAPI snapshot ${snapshot.version}", date,
                )
                for (o in layered) {
                    var limits = t.limits
                    o.limits?.forEach { (w, v) -> limits = limits.with(w, v) }
                    t = t.copy(
                        limits = limits, pool = o.pool ?: t.pool, duties = o.duties ?: t.duties, label = o.label ?: t.label, note = o.note ?: t.note,
                        source = o.source?.let { t.source + "; " + it } ?: t.source, checked = o.checked ?: t.checked, context = o.context ?: t.context,
                        tools = o.tools ?: t.tools, tier = o.tier ?: t.tier, rank = o.rank ?: t.rank,
                    )
                }
                rows += t
            }
            val sorted = rows.sortedWith(compareBy({ it.provider.ordinal }, { it.rank }, { it.id }))
            // LISTED: the models an override lists, in the order they were listed (the app's own order of preference breaks ties between equal scores)
            val order = all.filter { it.use == true || it.duties?.isNotEmpty() == true }.map { it.ref }.distinct()
            val used = if (select == Select.ALL) sorted else order.mapNotNull { r -> sorted.firstOrNull { it.ref == r } }
            return ModelCatalogue(sorted, used, source, snapshot.version)
        }

        /** The bundled catalogue file, its source record and the library's own overrides as they are bundled; [extra] layers go on top. Fails with a [FormatException] when a bundled file is missing or unreadable. */
        fun bundled(vararg extra: Overrides, select: Select = Select.ALL): ModelCatalogue {
            val snapshot = Snapshot.parse(BundledData.text(SNAPSHOT_FILE) ?: throw FormatException("the bundled $SNAPSHOT_FILE is missing"))
            return build(snapshot, bundledSource(), listOf(bundledOverrides()) + extra, select)
        }

        fun bundledSource(): SnapshotSource? = BundledData.text(SOURCE_FILE)?.let { SnapshotSource.parse(it) }

        fun bundledOverrides(): Overrides = BundledData.text(OVERRIDES_FILE)?.let { Overrides.parse(it) } ?: Overrides()
    }
}
