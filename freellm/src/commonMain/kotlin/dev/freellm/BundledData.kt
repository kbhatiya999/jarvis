package dev.freellm

/**
 * Reads a file bundled with the library by its name under `dev/freellm/` (Android: a Java resource of the module; iOS: a file in the app bundle with that name). Null when it is not
 * there. This is the one platform seam of the catalogue: everything else is common code.
 */
internal expect object BundledData {
    fun text(name: String): String?
}
