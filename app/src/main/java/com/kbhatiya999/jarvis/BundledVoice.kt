package com.kbhatiya999.jarvis

import android.content.Context
import android.content.res.AssetManager
import android.os.SystemClock
import com.kbhatiya999.jarvis.core.JarvisLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import org.json.JSONObject

/**
 * 111/1.38 Copies the bundled small voice from `app/src/main/assets/voice-local/martin/` into
 * `context.getExternalFilesDir("voice-direct")/martin/` off the main thread on first use or when
 * the asset `voice.json` `"bundle_id"` differs from the installed one.
 *
 * A build without `assets/voice-local/martin/` (e.g. a CI build) does nothing. A copy pushed with
 * `voice-phone-push` that lacks `"bundle_id"` counts as differing, so the bundled voice replaces it
 * once on the next app start. Writes into a temp folder first, then renames into place.
 */
internal object BundledVoice {
    private const val TAG = "DirectVoice"
    const val ASSET_PATH = "voice-local/martin"
    private const val COPY_BUFFER_BYTES = 64 * 1024

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bundled-voice-copy").apply { isDaemon = true }
    }
    private val stateLock = Any()

    @Volatile private var doneForProcess = false
    @Volatile private var inFlight = false

    /** Schedules the bundle check/copy off the main thread at most once per process. */
    fun ensureAsync(context: Context) {
        if (doneForProcess || inFlight) return
        val app = context.applicationContext
        val shouldStart = synchronized(stateLock) {
            if (doneForProcess || inFlight) {
                false
            } else {
                inFlight = true
                true
            }
        }
        if (!shouldStart) return
        executor.execute {
            var completedCheck = false
            try {
                completedCheck = ensureInstalled(app)
            } finally {
                synchronized(stateLock) {
                    inFlight = false
                    if (completedCheck) doneForProcess = true
                }
            }
        }
    }

    /**
     * Checks assets and installs/updates the voice folder when needed.
     * Returns `false` only if external storage is temporarily unavailable so a later call can retry.
     */
    private fun ensureInstalled(app: Context): Boolean {
        val assets = app.assets
        val assetEntries = try {
            assets.list(ASSET_PATH)?.toSet().orEmpty()
        } catch (_: IOException) {
            emptySet()
        }
        if (assetEntries.isEmpty() ||
            "model.onnx" !in assetEntries ||
            "tokens.txt" !in assetEntries ||
            "espeak-ng-data" !in assetEntries
        ) {
            JarvisLog.i(TAG, "event=bundle_absent path=$ASSET_PATH")
            return true
        }

        val targetDir = DirectVoice.voiceDir(app) ?: return false
        val assetBundleId = if ("voice.json" in assetEntries) readAssetBundleId(assets) else null
        val installedComplete = isComplete(targetDir)
        val installedBundleId = if (installedComplete) readFileBundleId(File(targetDir, "voice.json")) else null

        if (installedComplete && assetBundleId == installedBundleId) {
            JarvisLog.i(TAG, "event=bundle_up_to_date bundle_id=${assetBundleId ?: "none"}")
            return true
        }

        val parent = targetDir.parentFile ?: return false
        if (!parent.exists() && !parent.mkdirs()) {
            JarvisLog.w(TAG, "event=bundle_copy_failed reason=mkdirs_failed path=${parent.absolutePath}")
            return true
        }

        val tempDir = File(parent, "${targetDir.name}.tmp")
        val backupDir = File(parent, "${targetDir.name}.old")
        val startMs = SystemClock.elapsedRealtime()
        try {
            if (tempDir.exists()) tempDir.deleteRecursively()
            if (!tempDir.mkdirs()) throw IOException("could not create temp dir ${tempDir.absolutePath}")

            val bytes = copyAssetTree(assets, ASSET_PATH, tempDir)
            if (!isComplete(tempDir)) {
                throw IOException("copied bundle is incomplete")
            }

            if (backupDir.exists()) backupDir.deleteRecursively()
            val hadExisting = targetDir.exists()
            if (hadExisting && !targetDir.renameTo(backupDir)) {
                throw IOException("could not move existing voice folder aside")
            }
            if (!tempDir.renameTo(targetDir)) {
                if (hadExisting) backupDir.renameTo(targetDir)
                throw IOException("could not rename temp voice folder into place")
            }
            if (backupDir.exists()) backupDir.deleteRecursively()

            val copyMs = SystemClock.elapsedRealtime() - startMs
            JarvisLog.i(
                TAG,
                "event=bundle_copied bundle_id=${assetBundleId ?: "none"} bytes=$bytes copy_ms=$copyMs",
            )
        } catch (t: Throwable) {
            if (tempDir.exists()) tempDir.deleteRecursively()
            JarvisLog.w(
                TAG,
                "event=bundle_copy_failed reason=${t.javaClass.simpleName}: ${t.message.orEmpty().take(160)}",
                t,
            )
        }
        return true
    }

    private fun isComplete(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val onnx = File(dir, "model.onnx")
        val tokens = File(dir, "tokens.txt")
        val dataDir = File(dir, "espeak-ng-data")
        return onnx.isFile && onnx.length() > 0L &&
            tokens.isFile && tokens.length() > 0L &&
            dataDir.isDirectory && !dataDir.list().isNullOrEmpty()
    }

    private fun readAssetBundleId(assets: AssetManager): String? = try {
        assets.open("$ASSET_PATH/voice.json").bufferedReader(Charsets.UTF_8).use { reader ->
            parseBundleId(reader.readText())
        }
    } catch (_: Throwable) {
        null
    }

    private fun readFileBundleId(file: File): String? {
        if (!file.isFile) return null
        return try {
            parseBundleId(file.readText(Charsets.UTF_8))
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseBundleId(text: String): String? = try {
        JSONObject(text).optString("bundle_id").takeIf { it.isNotBlank() }
    } catch (_: Throwable) {
        null
    }

    private fun copyAssetTree(assets: AssetManager, assetPath: String, outFile: File): Long {
        val children = assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            outFile.parentFile?.mkdirs()
            assets.open(assetPath).use { input ->
                FileOutputStream(outFile).use { output ->
                    return input.copyTo(output, bufferSize = COPY_BUFFER_BYTES)
                }
            }
        }
        if (!outFile.exists() && !outFile.mkdirs()) {
            throw IOException("could not create dir ${outFile.absolutePath}")
        }
        var total = 0L
        for (child in children) {
            total += copyAssetTree(assets, "$assetPath/$child", File(outFile, child))
        }
        return total
    }
}
