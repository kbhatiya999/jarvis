package com.kbhatiya999.jarvis.persona

import com.kbhatiya999.jarvis.core.persona.pack.FilePackEntries
import com.kbhatiya999.jarvis.core.persona.pack.ImageSize
import com.kbhatiya999.jarvis.core.persona.pack.NotZipException
import com.kbhatiya999.jarvis.core.persona.pack.PackAsset
import com.kbhatiya999.jarvis.core.persona.pack.PackCoach
import com.kbhatiya999.jarvis.core.persona.pack.PackEntries
import com.kbhatiya999.jarvis.core.persona.pack.PackEntry
import com.kbhatiya999.jarvis.core.persona.pack.PackError
import com.kbhatiya999.jarvis.core.persona.pack.PackErrorCode
import com.kbhatiya999.jarvis.core.persona.pack.PackInstallResult
import com.kbhatiya999.jarvis.core.persona.pack.PackManifest
import com.kbhatiya999.jarvis.core.persona.pack.PackResult
import com.kbhatiya999.jarvis.core.persona.pack.PackTokens
import com.kbhatiya999.jarvis.core.persona.pack.PackValidator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.floor

/**
 * 84/7.1 SAF pack validation, parsing and streaming install with MP4 support, unified clip slots
 * (`PersonaPacks.UNIFIED_PURPOSES` with unknown slots falling back to `random_stage`),
 * a 300 MB total pack limit, and a 40 MB per-clip limit.
 */
internal class SafPackInstaller(private val root: File) {
    fun install(input: InputStream, existingManifest: (String) -> PackManifest?): PackInstallResult {
        val work = File(root, ".tmp/${UUID.randomUUID()}")
        try {
            if (!work.mkdirs()) return PackInstallResult.Failed("cannot create ${work.path}")
            val zip = File(work, "in.zip")
            val copied = try {
                copyCapped(input, zip, PACK_BYTES_MAX)
            } catch (e: IOException) {
                return PackInstallResult.Failed("read failed: ${e.message}")
            }
            if (copied > PACK_BYTES_MAX) {
                return PackInstallResult.Invalid(listOf(PackError(PackErrorCode.ZIP_TOO_LARGE, "Pack exceeds the 300 MB total limit")))
            }
            val result = validateZip(zip)
            val manifest = result.manifest ?: return PackInstallResult.Invalid(result.errors)
            val installed = existingManifest(manifest.id)
            if (installed != null && manifest.version <= installed.version) {
                return PackInstallResult.NotNewer(manifest.id, installed.version, manifest.version)
            }
            val out = File(work, "out")
            val unpackError = FilePackEntries.open(zip).use { entries -> unpack(zip, entries.entries, manifest, out) }
            if (unpackError != null) return PackInstallResult.Invalid(listOf(unpackError))
            val target = File(root, manifest.id)
            val old = File(work, "old")
            val replaced = target.exists()
            if (replaced && !target.renameTo(old)) return PackInstallResult.Failed("cannot move the installed pack aside")
            if (!out.renameTo(target)) {
                if (replaced) old.renameTo(target)
                return PackInstallResult.Failed("cannot move the new pack into place")
            }
            return PackInstallResult.Installed(manifest, replaced)
        } catch (e: IOException) {
            return PackInstallResult.Failed(e.message ?: "I/O error")
        } finally {
            work.deleteRecursively()
        }
    }

    fun parseManifest(bytes: ByteArray): PackResult {
        val rootElem: JsonElement = try {
            Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (e: Exception) {
            return PackResult(listOf(PackError(PackErrorCode.BAD_MANIFEST, "manifest.json: not valid UTF-8 JSON: ${e.message?.take(120)}")), null)
        }
        val errs = ArrayList<PackError>()
        fun bad(path: String, msg: String) { errs += PackError(PackErrorCode.BAD_MANIFEST, "$path: $msg") }
        val obj = rootElem as? JsonObject ?: return PackResult(listOf(PackError(PackErrorCode.BAD_MANIFEST, "manifest.json: must be an object")), null)

        fun asObj(e: JsonElement?, path: String): JsonObject? = (e as? JsonObject).also { if (it == null) bad(path, "must be an object") }
        fun str(e: JsonElement?, path: String, min: Int = 0, max: Int = Int.MAX_VALUE): String? {
            val p = e as? JsonPrimitive
            if (p == null || !p.isString) { bad(path, "must be a string"); return null }
            val len = p.content.count { !it.isLowSurrogate() }
            if (len < min || len > max) { bad(path, "length must be $min..$max"); return null }
            return p.content
        }
        fun longVal(e: JsonElement?, path: String, min: Long = Long.MIN_VALUE, max: Long = Long.MAX_VALUE): Long? {
            val p = e as? JsonPrimitive
            val v = if (p == null || p.isString) null else p.longOrNull ?: p.doubleOrNull?.takeIf { it == floor(it) && abs(it) < 1e15 }?.toLong()
            if (v == null) { bad(path, "must be an integer"); return null }
            if (v < min || v > max) { bad(path, "must be in $min..$max"); return null }
            return v
        }
        fun numVal(e: JsonElement?, path: String, min: Double = -Double.MAX_VALUE, max: Double = Double.MAX_VALUE): Double? {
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
            val a = e as? JsonArray ?: run { bad(path, "must be an array"); return null }
            if (a.size > maxItems) bad(path, "at most $maxItems items")
            return a.mapIndexedNotNull { i, x -> str(x, "$path/$i") }
        }
        fun req(o: JsonObject, path: String, vararg keys: String) { for (k in keys) if (k !in o) bad(path, "$k required") }

        for (k in obj.keys) if (k !in TOP_KEYS) bad(k, "additional property not allowed")
        for (k in listOf("schema", "id", "name", "version", "aspects", "stills", "tokens", "coach")) if (k !in obj) bad(k, "required")
        obj["schema"]?.let { s -> longVal(s, "schema")?.let { if (it != 2L) bad("schema", "must be 2") } }
        val id = obj["id"]?.let { str(it, "id")?.also { s -> if (!ID_REGEX.matches(s)) bad("id", "must match ${ID_REGEX.pattern}") } }
        val name = obj["name"]?.let { str(it, "name", 1, 60) }
        val version = obj["version"]?.let { longVal(it, "version", 1, Int.MAX_VALUE.toLong()) }
        val aspects = obj["aspects"]?.let { a ->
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
        fun relFile(o: JsonObject, path: String): String? {
            val f = o["file"]?.let { str(it, "$path/file") } ?: run { if ("file" !in o) bad(path, "file required"); null } ?: return null
            if (f.isEmpty() || f[0] == '/' || f[0] == '\\' || '\\' in f || f.split('/').any { it == ".." }) {
                bad("$path/file", "must be a relative path without .. or backslash"); return null
            }
            return f
        }
        fun parsePurpose(o: JsonObject, path: String, required: Boolean): String? {
            val elem = o["purpose"]
            if (elem == null) {
                if (required) bad(path, "purpose required")
                return null
            }
            val raw = str(elem, "$path/purpose", 1) ?: return null
            return PersonaPacks.normalizePurpose(raw)
        }
        fun assets(key: String, extra: (JsonObject, String, MutableList<Pair<String, Any?>>) -> Unit): List<PackAsset> {
            val e = obj[key] ?: return emptyList()
            val arr = e as? JsonArray ?: run { bad(key, "must be an array"); return emptyList() }
            return arr.mapIndexedNotNull { i, x ->
                val path = "$key/$i"
                val o = asObj(x, path) ?: return@mapIndexedNotNull null
                val extras = ArrayList<Pair<String, Any?>>()
                extra(o, path, extras)
                val cr = credit(o, path)
                val f = relFile(o, path)
                if (cr == null || f == null) null else {
                    val m = extras.toMap()
                    PackAsset(f, cr.first, cr.second, cr.third, m["aspect"] as String?, m["purpose"] as String?, m["durationMs"] as Long?, m["captions"] as String?)
                }
            }
        }

        val stills = assets("stills") { o, p, ex ->
            req(o, p, "aspect")
            o["aspect"]?.let { enumStr(it, "$p/aspect", ASPECTS) }?.let { ex += "aspect" to it }
            parsePurpose(o, p, required = false)?.let { ex += "purpose" to it }
            o["bytes"]?.let { longVal(it, "$p/bytes", max = STILL_BYTES_MAX) }
        }
        val clips = assets("clips") { o, p, ex ->
            parsePurpose(o, p, required = true)?.let { ex += "purpose" to it }
            o["w"]?.let { longVal(it, "$p/w", min = 1, max = 4096) }
            o["h"]?.let { longVal(it, "$p/h", min = 1, max = 4096) }
            o["fps"]?.let { numVal(it, "$p/fps", min = 0.1, max = 120.0) }
            o["durationMs"]?.let { longVal(it, "$p/durationMs", min = 1) }?.let { ex += "durationMs" to it }
            o["bytes"]?.let { b ->
                val n = longVal(b, "$p/bytes", min = 0)
                if (n != null && n > CLIP_BYTES_MAX) errs += PackError(PackErrorCode.ASSET_TOO_BIG, "$p/bytes: clip exceeds the 40 MB per-clip limit")
            }
            o["captions"]?.let { ce ->
                val c = str(ce, "$p/captions")
                if (c != null && (c.isEmpty() || c[0] == '/' || c[0] == '\\' || '\\' in c || c.split('/').any { it == ".." })) {
                    bad("$p/captions", "must be a relative path without .. or backslash")
                } else if (c != null) {
                    ex += "captions" to c
                }
            }
        }
        val audio = assets("audio") { o, p, ex ->
            parsePurpose(o, p, required = true)?.let { ex += "purpose" to it }
            o["lufs"]?.let { numVal(it, "$p/lufs", -17.0, -15.0) }
            o["durationMs"]?.let { longVal(it, "$p/durationMs", min = 1) }?.let { ex += "durationMs" to it }
            o["bytes"]?.let { longVal(it, "$p/bytes", max = AUDIO_BYTES_MAX) }
            o["captions"]?.let { ce ->
                val c = str(ce, "$p/captions")
                if (c != null && (c.isEmpty() || c[0] == '/' || c[0] == '\\' || '\\' in c || c.split('/').any { it == ".." })) {
                    bad("$p/captions", "must be a relative path without .. or backslash")
                } else if (c != null) {
                    ex += "captions" to c
                }
            }
        }
        var font: PackAsset? = null
        obj["font"]?.let { fe ->
            asObj(fe, "font")?.let { o ->
                o["bytes"]?.let { longVal(it, "font/bytes", max = FONT_BYTES_MAX) }
                val cr = credit(o, "font")
                val f = relFile(o, "font")
                if (cr != null && f != null) font = PackAsset(f, cr.first, cr.second, cr.third)
            }
        }

        var tokens: PackTokens? = null
        obj["tokens"]?.let { te ->
            asObj(te, "tokens")?.let { t ->
                for (k in t.keys) if (k !in setOf("dark", "colors", "typography", "shape")) bad("tokens/$k", "additional property not allowed")
                req(t, "tokens", "dark", "colors", "typography", "shape")
                val dark = (t["dark"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.let { c -> if (c == "true") true else if (c == "false") false else null }
                if (t["dark"] != null && dark == null) bad("tokens/dark", "must be a boolean")
                val colors = t["colors"]?.let { asObj(it, "tokens/colors") }?.let { co ->
                    co.mapNotNull { (k, v) -> str(v, "tokens/colors/$k")?.also { s -> if (!COLOR_REGEX.matches(s)) bad("tokens/colors/$k", "must be #RRGGBB or #RRGGBBAA") }?.let { k to it } }.toMap()
                }
                var body: String? = null
                var display: String? = null
                t["typography"]?.let { asObj(it, "tokens/typography") }?.let { ty ->
                    for (k in ty.keys) if (k !in setOf("displayFont", "bodyStyle")) bad("tokens/typography/$k", "additional property not allowed")
                    req(ty, "tokens/typography", "bodyStyle")
                    body = ty["bodyStyle"]?.let { enumStr(it, "tokens/typography/bodyStyle", BODY_STYLES) }
                    display = ty["displayFont"]?.let { str(it, "tokens/typography/displayFont") }
                }
                val shape = t["shape"]?.let { asObj(it, "tokens/shape") }?.let { so ->
                    so.mapNotNull { (k, v) -> numVal(v, "tokens/shape/$k", min = 0.0)?.let { k to it } }.toMap()
                }
                if (dark != null && colors != null && body != null && shape != null) tokens = PackTokens(dark, colors, body, display, shape)
            }
        }

        var motion: JsonObject? = null
        obj["motion"]?.let { me ->
            asObj(me, "motion")?.let { m ->
                for (k in m.keys) if (k != "tierDefaults") bad("motion/$k", "additional property not allowed")
                m["tierDefaults"]?.let { asObj(it, "motion/tierDefaults") }?.let { td ->
                    for ((k, v) in td) {
                        if (k !in TIERS) bad("motion/tierDefaults/$k", "property name must be one of ${TIERS.sorted()}")
                        if (v !is JsonObject) bad("motion/tierDefaults/$k", "must be an object")
                    }
                }
                motion = m
            }
        }

        var coach: PackCoach? = null
        obj["coach"]?.let { ce ->
            asObj(ce, "coach")?.let { c ->
                for (k in c.keys) if (k !in setOf("styleInstructions", "decisionLenses", "linesByPurpose")) bad("coach/$k", "additional property not allowed")
                req(c, "coach", "styleInstructions", "decisionLenses", "linesByPurpose")
                val si = c["styleInstructions"]?.let { str(it, "coach/styleInstructions", 1) }
                val dl = c["decisionLenses"]?.let { strList(it, "coach/decisionLenses", 5) }
                val lp = c["linesByPurpose"]?.let { asObj(it, "coach/linesByPurpose") }?.let { lo ->
                    val merged = LinkedHashMap<String, MutableList<String>>()
                    for ((k, v) in lo) {
                        val slot = PersonaPacks.normalizePurpose(k)
                        strList(v, "coach/linesByPurpose/$k")?.let { lines ->
                            merged.getOrPut(slot) { ArrayList() }.addAll(lines)
                        }
                    }
                    merged.mapValues { it.value.toList() }
                }
                if (si != null && dl != null && lp != null) coach = PackCoach(si, dl, lp)
            }
        }

        if (errs.isNotEmpty()) return PackResult(errs, null)
        return PackResult(emptyList(), PackManifest(id!!, name!!, version!!.toInt(), aspects!!, stills, clips, audio, font, tokens!!, coach!!, motion))
    }

    private fun validateZip(file: File): PackResult = try {
        FilePackEntries.open(file).use(::validateEntries)
    } catch (e: NotZipException) {
        PackResult(listOf(PackError(PackErrorCode.NOT_ZIP, "${file.name}: ${e.message}")), null)
    } catch (e: IOException) {
        PackResult(listOf(PackError(PackErrorCode.NOT_ZIP, "${file.name}: ${e.message}")), null)
    }

    private fun validateEntries(pack: PackEntries): PackResult {
        val structure = structureErrors(pack)
        if (structure.isNotEmpty()) return PackResult(structure, null)
        val byName = pack.entries.associateBy { it.name }
        val mEntry = byName[PackValidator.MANIFEST]
            ?: return PackResult(listOf(PackError(PackErrorCode.NO_MANIFEST, "manifest.json is missing at the pack root")), null)
        if (mEntry.declaredSize > MANIFEST_BYTES_MAX) {
            return PackResult(listOf(PackError(PackErrorCode.TOO_LARGE, "manifest.json exceeds $MANIFEST_BYTES_MAX bytes")), null)
        }
        val bytes = pack.read(mEntry.name, mEntry.declaredSize)
            ?: return PackResult(listOf(PackError(PackErrorCode.TOO_LARGE, "manifest.json: more bytes than the header declares")), null)
        val parsed = parseManifest(bytes)
        val manifest = parsed.manifest ?: return parsed
        val errors = assetErrors(pack, byName, manifest)
        return if (errors.isEmpty()) PackResult(emptyList(), manifest) else PackResult(errors, null)
    }

    private fun structureErrors(pack: PackEntries): List<PackError> {
        val out = ArrayList<PackError>()
        if (pack.zipBytes > PACK_BYTES_MAX) {
            out += PackError(PackErrorCode.ZIP_TOO_LARGE, "Pack exceeds the 300 MB total limit (${pack.zipBytes} bytes)")
        }
        val entries = pack.entries
        if (entries.size > ENTRIES_MAX) {
            out += PackError(PackErrorCode.TOO_MANY_ENTRIES, "${entries.size} entries, max $ENTRIES_MAX")
        }
        for (e in entries) {
            out += nameErrors(e)
            if (e.isSymlink) out += PackError(PackErrorCode.SYMLINK, "${e.name}: symlink entries are not allowed")
            if (e.name.endsWith("/")) continue
            if (suffix(e.name) !in ALLOWED_EXTENSIONS) {
                out += PackError(PackErrorCode.BAD_EXTENSION, "${e.name}: extension not in ${ALLOWED_EXTENSIONS.sorted()}")
            }
            if (e.declaredSize > CLIP_BYTES_MAX) {
                out += PackError(PackErrorCode.TOO_LARGE, "${e.name}: exceeds the 40 MB single-file limit")
            }
            if (e.declaredSize > 0 && e.declaredSize.toDouble() / maxOf(e.compressedSize, 1L) > RATIO_MAX) {
                out += PackError(PackErrorCode.BOMB, "${e.name}: compression ratio over $RATIO_MAX:1")
            }
        }
        val total = entries.sumOf { it.declaredSize }
        if (total > PACK_BYTES_MAX) {
            out += PackError(PackErrorCode.BOMB, "Pack total uncompressed size exceeds the 300 MB limit")
        }
        return out
    }

    private fun nameErrors(e: PackEntry): List<PackError> {
        val name = e.name
        val parts = name.replace('\\', '/').split('/')
        if (name.startsWith("/") || '\\' in name || ".." in parts || (name.length > 1 && name[1] == ':')) {
            return listOf(PackError(PackErrorCode.ZIP_SLIP, "$name: path escapes the pack root"))
        }
        val out = ArrayList<PackError>()
        if (name.any { it.code > 127 } && !e.utf8Flag) out += PackError(PackErrorCode.BAD_NAME, "$name: non-ASCII name without the UTF-8 flag")
        else if (!PackValidator.isNfcSafe(name)) out += PackError(PackErrorCode.BAD_NAME, "$name: name is not NFC-normalised")
        if (name.any { it.code < 32 }) out += PackError(PackErrorCode.BAD_NAME, "$name: control character in name")
        return out
    }

    private fun assetErrors(pack: PackEntries, byName: Map<String, PackEntry>, m: PackManifest): List<PackError> {
        val out = ArrayList<PackError>()
        for (a in m.stills) {
            val e = byName[a.file]
            if (e == null) { out += PackError(PackErrorCode.MISSING_FILE, "${a.file}: stills entry not in the zip"); continue }
            if (e.declaredSize > STILL_BYTES_MAX) { out += PackError(PackErrorCode.ASSET_TOO_BIG, "${a.file}: stills max $STILL_BYTES_MAX bytes"); continue }
            val data = pack.read(a.file, e.declaredSize)
            if (data == null) { out += PackError(PackErrorCode.TOO_LARGE, "${a.file}: more bytes than the header declares"); continue }
            val size = ImageSize.of(data)
            if (size == null || !aspectOk(size.first, size.second, a.aspect ?: "9:16")) {
                out += PackError(PackErrorCode.BAD_ASPECT, "${a.file}: image $size is not ${a.aspect}")
            }
        }
        for (a in m.clips) {
            val e = byName[a.file]
            if (e == null) { out += PackError(PackErrorCode.MISSING_FILE, "${a.file}: clips entry not in the zip"); continue }
            val ext = suffix(a.file)
            if (ext !in CLIP_EXTENSIONS) { out += PackError(PackErrorCode.BAD_EXTENSION, "${a.file}: clip must be .mp4 or .webp"); continue }
            if (e.declaredSize > CLIP_BYTES_MAX) out += PackError(PackErrorCode.ASSET_TOO_BIG, "${a.file}: clip exceeds the 40 MB per-clip limit")
            a.captions?.let { cap ->
                val ce = byName[cap]
                when {
                    ce == null -> out += PackError(PackErrorCode.MISSING_FILE, "$cap: captions entry not in the zip")
                    suffix(cap) != ".vtt" -> out += PackError(PackErrorCode.BAD_EXTENSION, "$cap: captions must be .vtt")
                    ce.declaredSize > CAPTIONS_BYTES_MAX -> out += PackError(PackErrorCode.ASSET_TOO_BIG, "$cap: captions max $CAPTIONS_BYTES_MAX bytes")
                }
            }
        }
        for (a in m.audio) {
            val e = byName[a.file]
            if (e == null) { out += PackError(PackErrorCode.MISSING_FILE, "${a.file}: audio entry not in the zip"); continue }
            if (e.declaredSize > AUDIO_BYTES_MAX) out += PackError(PackErrorCode.ASSET_TOO_BIG, "${a.file}: audio max $AUDIO_BYTES_MAX bytes")
            a.captions?.let { cap ->
                val ce = byName[cap]
                when {
                    ce == null -> out += PackError(PackErrorCode.MISSING_FILE, "$cap: captions entry not in the zip")
                    suffix(cap) != ".vtt" -> out += PackError(PackErrorCode.BAD_EXTENSION, "$cap: captions must be .vtt")
                    ce.declaredSize > CAPTIONS_BYTES_MAX -> out += PackError(PackErrorCode.ASSET_TOO_BIG, "$cap: captions max $CAPTIONS_BYTES_MAX bytes")
                }
            }
        }
        m.font?.let { a ->
            val e = byName[a.file]
            if (e == null) out += PackError(PackErrorCode.MISSING_FILE, "${a.file}: font entry not in the zip")
            else if (e.declaredSize > FONT_BYTES_MAX) out += PackError(PackErrorCode.ASSET_TOO_BIG, "${a.file}: font max $FONT_BYTES_MAX bytes")
        }
        return out
    }

    private fun aspectOk(w: Int, h: Int, aspect: String): Boolean {
        val target = if (aspect == "4:5") 4.0 / 5.0 else 9.0 / 16.0
        return h != 0 && abs(w.toDouble() / h - target) / target <= 0.02
    }

    private fun copyCapped(input: InputStream, to: File, cap: Long): Long {
        var total = 0L
        to.outputStream().use { out ->
            val buf = ByteArray(16 * 1024)
            while (total <= cap) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), cap + 1 - total).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                total += n
            }
        }
        return total
    }

    private fun unpack(zip: File, entries: List<PackEntry>, manifest: PackManifest, out: File): PackError? {
        val assetCaps = buildMap {
            put(PackValidator.MANIFEST, MANIFEST_BYTES_MAX)
            manifest.stills.forEach { put(it.file, STILL_BYTES_MAX) }
            manifest.clips.forEach { put(it.file, CLIP_BYTES_MAX); it.captions?.let { c -> put(c, CAPTIONS_BYTES_MAX) } }
            manifest.audio.forEach { put(it.file, AUDIO_BYTES_MAX); it.captions?.let { c -> put(c, CAPTIONS_BYTES_MAX) } }
            manifest.font?.let { put(it.file, FONT_BYTES_MAX) }
        }
        val accepted = entries.associate { it.name to it.declaredSize }
        out.mkdirs()
        val outCanonical = out.canonicalPath + File.separator
        var total = 0L
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val declared = accepted[e.name] ?: return PackError(PackErrorCode.BAD_NAME, "${e.name}: not in the validated entry list")
                if (e.isDirectory) continue
                val entryCap = minOf(declared, assetCaps[e.name] ?: CLIP_BYTES_MAX)
                val dest = File(out, e.name)
                if (!dest.canonicalPath.startsWith(outCanonical)) return PackError(PackErrorCode.ZIP_SLIP, e.name)
                dest.parentFile?.mkdirs()
                var n = 0L
                dest.outputStream().use { fos ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val r = zin.read(buf)
                        if (r < 0) break
                        n += r
                        total += r
                        if (n > entryCap) {
                            val code = if (entryCap == CLIP_BYTES_MAX) PackErrorCode.ASSET_TOO_BIG else PackErrorCode.TOO_LARGE
                            return PackError(code, "${e.name}: exceeds limit ($entryCap bytes)")
                        }
                        if (total > PACK_BYTES_MAX) {
                            return PackError(PackErrorCode.BOMB, "Pack exceeds the 300 MB total limit")
                        }
                        fos.write(buf, 0, r)
                    }
                }
            }
        }
        return null
    }

    private fun suffix(name: String): String {
        val last = name.substringAfterLast('/')
        val i = last.lastIndexOf('.')
        return if (i <= 0) "" else last.substring(i).lowercase()
    }

    companion object {
        const val PACK_BYTES_MAX: Long = 300L * 1024 * 1024
        const val CLIP_BYTES_MAX: Long = 40L * 1024 * 1024
        const val STILL_BYTES_MAX: Long = 122_880L
        const val AUDIO_BYTES_MAX: Long = 81_920L
        const val CAPTIONS_BYTES_MAX: Long = 65_536L
        const val FONT_BYTES_MAX: Long = 153_600L
        const val MANIFEST_BYTES_MAX: Long = 2L * 1024 * 1024
        const val ENTRIES_MAX: Int = 200
        const val RATIO_MAX: Long = 100L

        private val ID_REGEX = Regex("^[a-z0-9_-]{2,32}$")
        private val COLOR_REGEX = Regex("^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$")
        private val ASPECTS = setOf("9:16", "4:5")
        private val LICENSES = setOf("CC0", "PD", "CC-BY-4.0", "CC-BY-SA-4.0", "user-local")
        private val BODY_STYLES = setOf("sans", "serif", "mono")
        private val TIERS = setOf("full", "reduced", "still")
        private val TOP_KEYS = setOf("schema", "id", "name", "version", "aspects", "stills", "clips", "audio", "font", "tokens", "motion", "coach")
        private val CLIP_EXTENSIONS = setOf(".mp4", ".webp")
        private val ALLOWED_EXTENSIONS = setOf(".webp", ".png", ".jpg", ".mp4", ".ogg", ".vtt", ".ttf", ".json")
    }
}
