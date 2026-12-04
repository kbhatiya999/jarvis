package dev.freellm

internal actual object BundledData {
    actual fun text(name: String): String? =
        BundledData::class.java.classLoader?.getResourceAsStream("dev/freellm/$name")?.use { it.readBytes().decodeToString() }
}
