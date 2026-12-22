package com.kbhatiya999.jarvis.persona

import android.content.Context
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.persona.pack.PackInstallResult
import com.kbhatiya999.jarvis.core.persona.pack.PackMode

/**
 * Plan 77/2.3: installs the starter packs shipped in every zip in `assets/personas/mj` (validated in BUNDLED mode, so at most 5 MiB and no
 * `user-local` licence). Runs once per app install or upgrade (keyed on the package's last update time); a pack already installed
 * at the same or a higher version is left alone, so a user's newer import is never downgraded.
 */
object BundledPacks {
    private const val TAG = "BundledPacks"
    private const val DIR = "personas/mj"
    private const val LOCAL_DIR = "personas/local"
    private const val PREFS = "persona_bundled"
    private const val KEY = "installedForUpdateTime"

    fun install(context: Context, store: PersonaPackStore = PersonaPackStore(context)): List<PackInstallResult> {
        val app = context.applicationContext
        val stamp = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (stamp != 0L && prefs.getLong(KEY, -1L) == stamp) return emptyList()
        val results = ArrayList<PackInstallResult>()
        val names = runCatching { app.assets.list(DIR).orEmpty().filter { it.endsWith(".zip") }.sorted() }.getOrDefault(emptyList())
        for (name in names) {
            val result = runCatching { app.assets.open("$DIR/$name").use { store.install(it, PackMode.BUNDLED) } }
                .getOrElse { PackInstallResult.Failed(it.message ?: "cannot open asset") }
            if (result is PackInstallResult.Invalid || result is PackInstallResult.Failed) JarvisLog.w(TAG, "$name: $result")
            results += result
        }
        // the owner's own packs (user-local media, git-ignored): installed like an import, after the public ones so a higher version wins
        val local = runCatching { app.assets.list(LOCAL_DIR).orEmpty().filter { it.endsWith(".zip") }.sorted() }.getOrDefault(emptyList())
        for (name in local) {
            val result = runCatching { app.assets.open("$LOCAL_DIR/$name").use { store.install(it, PackMode.SAF) } }
                .getOrElse { PackInstallResult.Failed(it.message ?: "cannot open asset") }
            JarvisLog.i(TAG, "local $name: $result")
            results += result
        }
        if (results.none { it is PackInstallResult.Failed }) prefs.edit().putLong(KEY, stamp).apply()
        return results
    }
}
