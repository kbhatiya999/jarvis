package dev.freellm

import platform.Foundation.NSBundle
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import kotlinx.cinterop.ExperimentalForeignApi

internal actual object BundledData {
    /** The files go into the app bundle by name (the app target adds `freellmapi-catalog.json`, `freellmapi-source.json` and `overrides.json`); null when they were not added. */
    @OptIn(ExperimentalForeignApi::class)
    actual fun text(name: String): String? {
        val path = NSBundle.mainBundle.pathForResource(name.substringBeforeLast('.'), name.substringAfterLast('.', "")) ?: return null
        return NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)
    }
}
