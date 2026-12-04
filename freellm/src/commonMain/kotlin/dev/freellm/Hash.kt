package dev.freellm

/** FNV-1a, 64 bits, as 16 hex digits: a short fingerprint that only has to notice a change (not a security hash). */
object Fnv {
    fun hash(text: String): String {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (b in text.encodeToByteArray()) { h = h xor (b.toLong() and 0xff); h *= 0x100000001b3L }
        return h.toULong().toString(16).padStart(16, '0')
    }
}
