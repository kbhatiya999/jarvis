package com.kbhatiya999.jarvis.core.persona.pack

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

sealed interface PackInstallResult {
    data class Installed(val manifest: PackManifest, val replaced: Boolean) : PackInstallResult
    data class NotNewer(val id: String, val installedVersion: Int, val offeredVersion: Int) : PackInstallResult
    data class Invalid(val errors: List<PackError>) : PackInstallResult
    data class Failed(val message: String) : PackInstallResult
}

/**
 * Plan 77/2.2: validates a pack zip and unpacks it into `<root>/<id>/` (root is `filesDir/personas`). No Android classes, so it is unit tested on the JVM.
 *
 * Every byte is counted: the incoming stream is copied to a temp zip with a cap (5 MiB bundled, 25 MiB saf), and unpacking reads
 * each entry through a counted loop capped at the size the validator accepted (at most 2 MiB) plus a 40 MiB total, whatever
 * the headers say. Files go into a temp dir under `<root>/.tmp` and the dir is swapped in with a rename; a pack replaces an installed
 * one only when its manifest `version` is HIGHER.
 */
class PackInstaller(private val root: File, private val validator: PackValidator = PackValidator(), private val limits: PackLimits = PackLimits()) {
    private val idRegex = Regex("^[a-z0-9_-]{2,32}$")

    fun install(input: InputStream, mode: PackMode): PackInstallResult {
        val work = File(root, ".tmp/${UUID.randomUUID()}")
        try {
            if (!work.mkdirs()) return PackInstallResult.Failed("cannot create ${work.path}")
            val zip = File(work, "in.zip")
            val cap = limits.zipMax(mode)
            val copied = try { copyCapped(input, zip, cap) } catch (e: IOException) { return PackInstallResult.Failed("read failed: ${e.message}") }
            if (copied > cap) return PackInstallResult.Invalid(listOf(PackError(PackErrorCode.ZIP_TOO_LARGE, "zip is over $cap bytes for $mode")))
            val result = validator.validateFile(zip, mode)
            val manifest = result.manifest ?: return PackInstallResult.Invalid(result.errors)
            val installed = manifest(manifest.id)
            if (installed != null && manifest.version <= installed.version) return PackInstallResult.NotNewer(manifest.id, installed.version, manifest.version)
            val out = File(work, "out")
            val unpackError = FilePackEntries.open(zip).use { entries -> unpack(zip, entries.entries, out) }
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

    /** Copies at most cap+1 bytes; returns the count read (cap+1 means over the cap). */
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

    private fun unpack(zip: File, entries: List<PackEntry>, out: File): PackError? {
        val accepted = entries.associate { it.name to it.declaredSize }
        out.mkdirs()
        val outCanonical = out.canonicalPath + File.separator
        var total = 0L
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val entryCap = accepted[e.name] ?: return PackError(PackErrorCode.BAD_NAME, "${e.name}: not in the validated entry list")
                if (e.isDirectory) continue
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
                        if (n > entryCap) return PackError(PackErrorCode.TOO_LARGE, "${e.name}: more than the $entryCap bytes its header declares")
                        if (total > limits.totalBytesMax) return PackError(PackErrorCode.BOMB, "more than ${limits.totalBytesMax} bytes in total")
                        fos.write(buf, 0, r)
                    }
                }
            }
        }
        return null
    }

    fun list(): List<PackManifest> =
        root.listFiles { f -> f.isDirectory && idRegex.matches(f.name) }.orEmpty().sortedBy { it.name }.mapNotNull { manifest(it.name) }

    fun manifest(id: String): PackManifest? {
        if (!idRegex.matches(id)) return null
        val f = File(File(root, id), PackValidator.MANIFEST)
        if (!f.isFile || f.length() > limits.entryBytesMax) return null
        return ManifestParser.parse(f.readBytes()).manifest
    }

    fun dir(id: String): File? = if (idRegex.matches(id)) File(root, id).takeIf { it.isDirectory } else null

    fun delete(id: String): Boolean = idRegex.matches(id) && File(root, id).let { it.isDirectory && it.deleteRecursively() }
}
