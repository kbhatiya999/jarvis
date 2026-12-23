package com.kbhatiya999.jarvis.core.persona.pack

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Hand port of tools/persona_studio/schema/manifest.v2.json (schema 2). Collects every problem as BAD_MANIFEST
 * (detail = JSON path plus message) and builds a [PackManifest] only when there is none.
 */
internal object ManifestParser {
    private val ID = Regex("^[a-z0-9_-]{2,32}$")
    private val COLOR = Regex("^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$")
    private val ASPECTS = setOf("9:16", "4:5")
    private val PURPOSES = setOf("wake_greeting", "celebration_done", "urgency_nudge", "focus_rehearsal", "calm_recovery", "random_stage")
    private val LICENSES = setOf("CC0", "PD", "CC-BY-4.0", "CC-BY-SA-4.0", "user-local")
    private val BODY_STYLES = setOf("sans", "serif", "mono")
    private val TIERS = setOf("full", "reduced", "still")
    private val TOP = setOf("schema", "id", "name", "version", "aspects", "stills", "clips", "audio", "font", "tokens", "motion", "coach")

    class Out(val manifest: PackManifest?, val errors: List<PackError>)

    fun parse(bytes: ByteArray): Out {
        val root: JsonElement = try {
            Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (e: Exception) {
            return Out(null, listOf(PackError(PackErrorCode.BAD_MANIFEST, "manifest.json: not valid UTF-8 JSON: ${e.message?.take(120)}")))
        }
        val errs = ArrayList<PackError>()
        fun bad(path: String, msg: String) { errs += PackError(PackErrorCode.BAD_MANIFEST, "$path: $msg") }
        if (root !is JsonObject) return Out(null, listOf(PackError(PackErrorCode.BAD_MANIFEST, "manifest.json: must be an object")))

        fun obj(e: JsonElement?, path: String): JsonObject? = (e as? JsonObject).also { if (it == null) bad(path, "must be an object") }
        fun str(e: JsonElement?, path: String, min: Int = 0, max: Int = Int.MAX_VALUE): String? {
            val p = e as? JsonPrimitive
            if (p == null || !p.isString) { bad(path, "must be a string"); return null }
            val len = p.content.count { !it.isLowSurrogate() }
            if (len < min || len > max) { bad(path, "length must be $min..$max"); return null }
            return p.content
        }
        fun long(e: JsonElement?, path: String, min: Long = Long.MIN_VALUE, max: Long = Long.MAX_VALUE): Long? {
            val p = e as? JsonPrimitive
            val v = if (p == null || p.isString) null else p.longOrNull ?: p.doubleOrNull?.takeIf { it == kotlin.math.floor(it) && kotlin.math.abs(it) < 1e15 }?.toLong()
            if (v == null) { bad(path, "must be an integer"); return null }
            if (v < min || v > max) { bad(path, "must be in $min..$max"); return null }
            return v
        }
        fun num(e: JsonElement?, path: String, min: Double = -Double.MAX_VALUE, max: Double = Double.MAX_VALUE): Double? {
            val p = e as? JsonPrimitive
            val v = if (p == null || p.isString) null else p.doubleOrNull
            if (v == null) { bad(path, "must be a number"); return null }
            if (v < min || v > max) { bad(path, "must be in $min..$max"); return null }
            return v
        }
        fun enumStr(e: JsonElement?, path: String, allowed: Set<String>): String? {
            val s = str(e, path) ?: return null
            if (s !in allowed) { bad(path, "must be one of ${allowed.sorted()}"); return null }
            return s
        }
        fun strList(e: JsonElement?, path: String, maxItems: Int = Int.MAX_VALUE): List<String>? {
            val a = e as? JsonArray
            if (a == null) { bad(path, "must be an array"); return null }
            if (a.size > maxItems) bad(path, "at most $maxItems items")
            return a.mapIndexedNotNull { i, x -> str(x, "$path/$i") }
        }

        // top level
        for (k in root.keys) if (k !in TOP) bad(k, "additional property not allowed")
        for (k in listOf("schema", "id", "name", "version", "aspects", "stills", "tokens", "coach")) if (k !in root) bad(k, "required")
        root["schema"]?.let { s -> long(s, "schema")?.let { if (it != 2L) bad("schema", "must be 2") } }
        val id = root["id"]?.let { str(it, "id")?.also { s -> if (!ID.matches(s)) bad("id", "must match ${ID.pattern}") } }
        val name = root["name"]?.let { str(it, "name", 1, 60) }
        val version = root["version"]?.let { long(it, "version", 1, Int.MAX_VALUE.toLong()) }
        val aspects = root["aspects"]?.let { a ->
            val arr = a as? JsonArray
            if (arr == null) { bad("aspects", "must be an array"); null } else {
                if (arr.isEmpty()) bad("aspects", "needs at least one item")
                val l = arr.mapIndexedNotNull { i, x -> enumStr(x, "aspects/$i", ASPECTS) }
                if (l.toSet().size != l.size) bad("aspects", "items must be unique")
                l
            }
        }

        fun credit(o: JsonObject, path: String): Triple<String, String, String>? {
            val c = o["credit"]?.let { str(it, "$path/credit", 1) } ?: run { if ("credit" !in o) bad(path, "credit required"); null }
            val l = o["license"]?.let { enumStr(it, "$path/license", LICENSES) } ?: run { if ("license" !in o) bad(path, "license required"); null }
            val s = o["sourceUrl"]?.let { str(it, "$path/sourceUrl", 1) } ?: run { if ("sourceUrl" !in o) bad(path, "sourceUrl required"); null }
            return if (c != null && l != null && s != null) Triple(c, l, s) else null
        }
        fun relPath(o: JsonObject, key: String, path: String, required: Boolean): String? {
            val f = o[key]?.let { str(it, "$path/$key") } ?: run { if (required && key !in o) bad(path, "$key required"); null } ?: return null
            if (f.isEmpty() || f[0] == '/' || f[0] == '\\' || '\\' in f || f.split('/').any { it == ".." }) {
                bad("$path/$key", "must be a relative path without .. or backslash"); return null
            }
            return f
        }
        fun file(o: JsonObject, path: String): String? = relPath(o, "file", path, required = true)
        fun assets(key: String, extra: (JsonObject, String, MutableList<Pair<String, Any?>>) -> Unit): List<PackAsset> {
            val e = root[key] ?: return emptyList()
            val arr = e as? JsonArray
            if (arr == null) { bad(key, "must be an array"); return emptyList() }
            return arr.mapIndexedNotNull { i, x ->
                val path = "$key/$i"
                val o = obj(x, path) ?: return@mapIndexedNotNull null
                val extras = ArrayList<Pair<String, Any?>>()
                extra(o, path, extras)
                val cr = credit(o, path)
                val f = file(o, path)
                if (cr == null || f == null) null else {
                    val m = extras.toMap()
                    PackAsset(f, cr.first, cr.second, cr.third, m["aspect"] as String?, m["purpose"] as String?, m["durationMs"] as Long?, m["captions"] as String?)
                }
            }
        }
        fun req(o: JsonObject, path: String, vararg keys: String) { for (k in keys) if (k !in o) bad(path, "$k required") }

        val stills = assets("stills") { o, p, ex ->
            req(o, p, "aspect")
            o["aspect"]?.let { enumStr(it, "$p/aspect", ASPECTS) }?.let { ex += "aspect" to it }
            o["bytes"]?.let { long(it, "$p/bytes", max = 122_880) }
        }
        val clips = assets("clips") { o, p, ex ->
            req(o, p, "purpose", "w", "h", "fps", "durationMs")
            o["purpose"]?.let { enumStr(it, "$p/purpose", PURPOSES) }?.let { ex += "purpose" to it }
            o["w"]?.let { long(it, "$p/w", max = 480) }
            o["h"]?.let { long(it, "$p/h", max = 480) }
            o["fps"]?.let { num(it, "$p/fps", max = 15.0) }
            o["durationMs"]?.let { long(it, "$p/durationMs", min = 1) }?.let { ex += "durationMs" to it }
            o["bytes"]?.let { long(it, "$p/bytes", max = 819_200) }
            relPath(o, "captions", p, required = false)?.let { ex += "captions" to it }
        }
        val audio = assets("audio") { o, p, ex ->
            req(o, p, "purpose", "durationMs")
            o["purpose"]?.let { enumStr(it, "$p/purpose", PURPOSES) }?.let { ex += "purpose" to it }
            o["lufs"]?.let { num(it, "$p/lufs", -17.0, -15.0) }
            o["durationMs"]?.let { long(it, "$p/durationMs", min = 1) }?.let { ex += "durationMs" to it }
            o["bytes"]?.let { long(it, "$p/bytes", max = 81_920) }
            relPath(o, "captions", p, required = false)?.let { ex += "captions" to it }
        }
        var font: PackAsset? = null
        root["font"]?.let { fe ->
            obj(fe, "font")?.let { o ->
                o["bytes"]?.let { long(it, "font/bytes", max = 153_600) }
                val cr = credit(o, "font")
                val f = file(o, "font")
                if (cr != null && f != null) font = PackAsset(f, cr.first, cr.second, cr.third)
            }
        }

        // tokens
        var tokens: PackTokens? = null
        root["tokens"]?.let { te ->
            obj(te, "tokens")?.let { t ->
                for (k in t.keys) if (k !in setOf("dark", "colors", "typography", "shape")) bad("tokens/$k", "additional property not allowed")
                req(t, "tokens", "dark", "colors", "typography", "shape")
                val dark = (t["dark"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.let { c -> if (c == "true") true else if (c == "false") false else null }
                if (t["dark"] != null && dark == null) bad("tokens/dark", "must be a boolean")
                val colors = t["colors"]?.let { obj(it, "tokens/colors") }?.let { co ->
                    co.mapNotNull { (k, v) -> str(v, "tokens/colors/$k")?.also { s -> if (!COLOR.matches(s)) bad("tokens/colors/$k", "must be #RRGGBB or #RRGGBBAA") }?.let { k to it } }.toMap()
                }
                var body: String? = null
                var display: String? = null
                t["typography"]?.let { obj(it, "tokens/typography") }?.let { ty ->
                    for (k in ty.keys) if (k !in setOf("displayFont", "bodyStyle")) bad("tokens/typography/$k", "additional property not allowed")
                    req(ty, "tokens/typography", "bodyStyle")
                    body = ty["bodyStyle"]?.let { enumStr(it, "tokens/typography/bodyStyle", BODY_STYLES) }
                    display = ty["displayFont"]?.let { str(it, "tokens/typography/displayFont") }
                }
                val shape = t["shape"]?.let { obj(it, "tokens/shape") }?.let { so ->
                    so.mapNotNull { (k, v) -> num(v, "tokens/shape/$k", min = 0.0)?.let { k to it } }.toMap()
                }
                if (dark != null && colors != null && body != null && shape != null) tokens = PackTokens(dark, colors, body, display, shape)
            }
        }

        // motion
        var motion: JsonObject? = null
        root["motion"]?.let { me ->
            obj(me, "motion")?.let { m ->
                for (k in m.keys) if (k != "tierDefaults") bad("motion/$k", "additional property not allowed")
                m["tierDefaults"]?.let { obj(it, "motion/tierDefaults") }?.let { td ->
                    for ((k, v) in td) {
                        if (k !in TIERS) bad("motion/tierDefaults/$k", "property name must be one of ${TIERS.sorted()}")
                        if (v !is JsonObject) bad("motion/tierDefaults/$k", "must be an object")
                    }
                }
                motion = m
            }
        }

        // coach
        var coach: PackCoach? = null
        root["coach"]?.let { ce ->
            obj(ce, "coach")?.let { c ->
                for (k in c.keys) if (k !in setOf("styleInstructions", "decisionLenses", "linesByPurpose")) bad("coach/$k", "additional property not allowed")
                req(c, "coach", "styleInstructions", "decisionLenses", "linesByPurpose")
                val si = c["styleInstructions"]?.let { str(it, "coach/styleInstructions", 1) }
                val dl = c["decisionLenses"]?.let { strList(it, "coach/decisionLenses", 5) }
                val lp = c["linesByPurpose"]?.let { obj(it, "coach/linesByPurpose") }?.let { lo ->
                    lo.mapNotNull { (k, v) ->
                        if (k !in PURPOSES) bad("coach/linesByPurpose/$k", "property name must be one of ${PURPOSES.sorted()}")
                        strList(v, "coach/linesByPurpose/$k")?.let { k to it }
                    }.toMap()
                }
                if (si != null && dl != null && lp != null) coach = PackCoach(si, dl, lp)
            }
        }

        if (errs.isNotEmpty()) return Out(null, errs)
        return Out(PackManifest(id!!, name!!, version!!.toInt(), aspects!!, stills, clips, audio, font, tokens!!, coach!!, motion), emptyList())
    }
}
