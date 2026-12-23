package com.kbhatiya999.jarvis.core.persona.pack

/**
 * Plan 77/2.1: Kotlin port of tools/persona_studio/validate.py. Two stages: structure (zip header facts) first, then manifest
 * and assets only when the structure is clean, so each bad pack yields one family of codes.
 *
 * Header sizes can lie, so every read goes through [PackEntries.read], which counts the bytes really produced and stops at the cap
 * (here: the size the header declared, itself already checked against the 2 MiB entry limit). A read that overruns the cap is TOO_LARGE.
 *
 * NFC note: commonMain has no Unicode normaliser, so [isNfcSafe] is stricter than Python: a name with any combining mark or
 * conjoining Hangul jamo is BAD_NAME (all precomposed names pass).
 */
class PackValidator(private val limits: PackLimits = PackLimits()) {
    fun validate(pack: PackEntries, mode: PackMode): PackResult {
        val structure = structureErrors(pack, mode)
        if (structure.isNotEmpty()) return PackResult(structure, null)
        return manifestStage(pack, mode)
    }

    private fun err(code: PackErrorCode, entry: String, msg: String) = PackError(code, if (entry.isEmpty()) msg else "$entry: $msg")

    private fun nameErrors(e: PackEntry): List<PackError> {
        val name = e.name
        val parts = name.replace('\\', '/').split('/')
        if (name.startsWith("/") || '\\' in name || ".." in parts || (name.length > 1 && name[1] == ':')) {
            return listOf(err(PackErrorCode.ZIP_SLIP, name, "path escapes the pack root"))
        }
        val out = ArrayList<PackError>()
        if (name.any { it.code > 127 } && !e.utf8Flag) out += err(PackErrorCode.BAD_NAME, name, "non-ASCII name without the UTF-8 flag")
        else if (!isNfcSafe(name)) out += err(PackErrorCode.BAD_NAME, name, "name is not NFC-normalised")
        if (name.any { it.code < 32 }) out += err(PackErrorCode.BAD_NAME, name, "control character in name")
        return out
    }

    private fun structureErrors(pack: PackEntries, mode: PackMode): List<PackError> {
        val out = ArrayList<PackError>()
        if (pack.zipBytes > limits.zipMax(mode)) out += err(PackErrorCode.ZIP_TOO_LARGE, "", "zip is ${pack.zipBytes} bytes, max ${limits.zipMax(mode)} for $mode")
        val entries = pack.entries
        if (entries.size > limits.entriesMax) out += err(PackErrorCode.TOO_MANY_ENTRIES, "", "${entries.size} entries, max ${limits.entriesMax}")
        for (e in entries) {
            out += nameErrors(e)
            if (e.isSymlink) out += err(PackErrorCode.SYMLINK, e.name, "symlink entries are not allowed")
            if (e.name.endsWith("/")) continue
            if (suffix(e.name) !in limits.allowedExtensions) out += err(PackErrorCode.BAD_EXTENSION, e.name, "extension not in ${limits.allowedExtensions.sorted()}")
            if (e.declaredSize > limits.entryBytesMax) out += err(PackErrorCode.TOO_LARGE, e.name, "${e.declaredSize} bytes uncompressed, max ${limits.entryBytesMax}")
            if (e.declaredSize > 0 && e.declaredSize.toDouble() / maxOf(e.compressedSize, 1L) > limits.ratioMax) {
                out += err(PackErrorCode.BOMB, e.name, "compression ratio over ${limits.ratioMax}:1")
            }
        }
        val total = entries.sumOf { it.declaredSize }
        if (total > limits.totalBytesMax) out += err(PackErrorCode.BOMB, "", "$total bytes uncompressed in total, max ${limits.totalBytesMax}")
        return out
    }

    private fun suffix(name: String): String {
        val last = name.substringAfterLast('/')
        val i = last.lastIndexOf('.')
        return if (i <= 0) "" else last.substring(i).lowercase()
    }

    private fun manifestStage(pack: PackEntries, mode: PackMode): PackResult {
        val byName = pack.entries.associateBy { it.name }
        val mEntry = byName[MANIFEST] ?: return PackResult(listOf(err(PackErrorCode.NO_MANIFEST, MANIFEST, "manifest.json is missing at the pack root")), null)
        val bytes = readCapped(pack, mEntry) ?: return PackResult(listOf(err(PackErrorCode.TOO_LARGE, MANIFEST, "more bytes than the header declares")), null)
        val parsed = ManifestParser.parse(bytes)
        val manifest = parsed.manifest ?: return PackResult(parsed.errors, null)
        val errors = assetErrors(pack, byName, manifest, mode)
        return if (errors.isEmpty()) PackResult(emptyList(), manifest) else PackResult(errors, null)
    }

    private fun readCapped(pack: PackEntries, e: PackEntry): ByteArray? = pack.read(e.name, minOf(e.declaredSize, limits.entryBytesMax))

    private fun assetErrors(pack: PackEntries, byName: Map<String, PackEntry>, m: PackManifest, mode: PackMode): List<PackError> {
        val out = ArrayList<PackError>()
        val items = m.stills.map { Triple("stills", limits.stillBytesMax, it) } + m.clips.map { Triple("clips", limits.clipBytesMax, it) } +
            m.audio.map { Triple("audio", limits.audioBytesMax, it) } + listOfNotNull(m.font?.let { Triple("font", limits.fontBytesMax, it) })
        for ((kind, cap, a) in items) {
            val e = byName[a.file]
            if (e == null) { out += err(PackErrorCode.MISSING_FILE, a.file, "$kind entry not in the zip"); continue }
            if (e.declaredSize > cap) out += err(PackErrorCode.ASSET_TOO_BIG, a.file, "${e.declaredSize} bytes, $kind max $cap")
            if (mode == PackMode.BUNDLED && a.license == "user-local") out += err(PackErrorCode.USER_LOCAL_BUNDLED, a.file, "user-local license is not allowed in a bundled pack")
            if (kind == "stills") {
                val data = readCapped(pack, e)
                if (data == null) { out += err(PackErrorCode.TOO_LARGE, a.file, "more bytes than the header declares"); continue }
                val size = ImageSize.of(data)
                if (size == null || !aspectOk(size.first, size.second, a.aspect ?: "9:16")) {
                    out += err(PackErrorCode.BAD_ASPECT, a.file, "image $size is not ${a.aspect}")
                }
            }
            if ((kind == "clips" || kind == "audio") && a.captions != null) {
                val capEntry = byName[a.captions]
                when {
                    capEntry == null -> out += err(PackErrorCode.MISSING_FILE, a.captions, "captions entry not in the zip")
                    suffix(a.captions) != ".vtt" -> out += err(PackErrorCode.BAD_EXTENSION, a.captions, "captions must be a .vtt file")
                    capEntry.declaredSize > limits.captionsBytesMax -> out += err(PackErrorCode.ASSET_TOO_BIG, a.captions, "${capEntry.declaredSize} bytes, captions max ${limits.captionsBytesMax}")
                }
            }
        }
        return out
    }

    private fun aspectOk(w: Int, h: Int, aspect: String): Boolean {
        val target = if (aspect == "4:5") 4.0 / 5.0 else 9.0 / 16.0
        return h != 0 && kotlin.math.abs(w.toDouble() / h - target) / target <= limits.aspectTolerance
    }

    companion object {
        const val MANIFEST = "manifest.json"

        fun isNfcSafe(s: String): Boolean = s.none { c ->
            val x = c.code
            x in 0x0300..0x036F || x in 0x1AB0..0x1AFF || x in 0x1DC0..0x1DFF || x in 0x20D0..0x20FF || x in 0xFE20..0xFE2F || x in 0x1100..0x11FF
        }
    }
}
