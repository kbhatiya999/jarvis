package com.kbhatiya999.jarvis.core.memory

/** What Aura's "Neo4j-<id>-Created-<date>.txt" file holds (105/1.1). Any field can be missing. */
data class AuraCredentials(val url: String?, val user: String?, val password: String?, val database: String?, val instanceId: String? = null) {
    /** 105/1.2 The Aura MCP address the Gemini connector needs, worked out from the database address (same instance id), so it is never asked for. */
    val mcpUrl: String? get() = mcpUrlFor(url) ?: instanceId?.takeIf { idOk(it) }?.let { "https://$it.mcp-instances.neo4j.io" }

    /** The file's text again, for saving a copy (same keys Aura writes). */
    fun toFileText(): String = buildString {
        url?.let { appendLine("NEO4J_URI=$it") }; user?.let { appendLine("NEO4J_USERNAME=$it") }
        password?.let { appendLine("NEO4J_PASSWORD=$it") }; database?.let { appendLine("NEO4J_DATABASE=$it") }
    }

    /** True when the text gave enough to connect: an address and a real (non-placeholder) password. */
    val usable get() = !url.isNullOrBlank() && !isPlaceholderPassword(password)

    /** Plain box names filled with a real value (never values). */
    fun filledFieldNames(): List<String> = buildList {
        if (!url.isNullOrBlank()) add("Address")
        if (!user.isNullOrBlank()) add("User")
        if (!isPlaceholderPassword(password)) add("Password")
        if (!database.isNullOrBlank()) add("Database")
    }

    /** Plain box names still empty or holding a placeholder (never values). */
    fun missingFieldNames(): List<String> = buildList {
        if (url.isNullOrBlank()) add("Address")
        if (user.isNullOrBlank()) add("User")
        if (isPlaceholderPassword(password)) add("Password")
        if (database.isNullOrBlank()) add("Database")
    }

    companion object {
        private const val KEY_URI = "NEO4J_URI"
        private const val KEY_USER = "NEO4J_USERNAME"
        private const val KEY_PASSWORD = "NEO4J_PASSWORD"
        private const val KEY_DATABASE = "NEO4J_DATABASE"
        private const val KEY_INSTANCE_ID = "AURA_INSTANCEID"

        private val KEY_ALIASES: List<Pair<String, String?>> = listOf(
            "NEO4J_URI" to KEY_URI,
            "NEO4J_URL" to KEY_URI,
            "NEO4J_USERNAME" to KEY_USER,
            "NEO4J_USER" to KEY_USER,
            "NEO4J_PASSWORD" to KEY_PASSWORD,
            "NEO4J_DATABASE" to KEY_DATABASE,
            "AURA_INSTANCEID" to KEY_INSTANCE_ID,
            "AURA_INSTANCENAME" to null, // boundary only so joined lines never swallow it
        )

        private val EXACT_PLACEHOLDERS = setOf(
            "password", "neo4j_password", "changeme", "change-me", "change_me", "todo", "tbd", "none", "null",
        )
        private val PLACEHOLDER_HINTS = listOf(
            "password", "pass", "secret", "token", "key", "here", "your", "paste", "replace", "insert", "enter", "fill", "change",
        )
        private val PLACEHOLDER_PHRASES = listOf(
            "your password", "your_password", "your-password",
            "paste password", "paste_password", "paste-password", "paste your",
            "replace with", "replace_with", "replace-with", "replace me", "replace this",
            "enter password", "insert password", "put password", "put your password",
            "type password", "type your password", "real password",
        )

        private fun idOk(id: String) = id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }
        private fun isKeyChar(c: Char) = c.isLetterOrDigit() || c == '_'
        private fun isHSpace(c: Char) = c == ' ' || c == '\t'
        private fun isMarkdownWrap(c: Char) = c == '*' || c == '_' || c == '`'
        private fun isValueBoundarySep(c: Char) = c == ' ' || c == '\t' || c == ';' || c == ',' || c == '|' || c == '`'

        /** Normalizes BOM/zero-width chars, non-breaking spaces, and smart quotes without altering ASCII password chars. */
        private fun normalizeForParse(text: String): String = buildString(text.length) {
            for (ch in text) {
                when (ch) {
                    '\uFEFF', '\u200B', '\u200C', '\u200D' -> Unit
                    '\u00A0', '\u2007', '\u202F', '\u2009', '\u200A' -> append(' ')
                    '\u201C', '\u201D', '\u201E', '\u201F' -> append('"')
                    '\u2018', '\u2019', '\u201A', '\u201B' -> append('\'')
                    else -> append(ch)
                }
            }
        }

        private class KeyMatch(val canonicalKey: String?, val valueStart: Int)

        private fun matchKeyAt(s: String, start: Int): KeyMatch? {
            if (start < 0 || start >= s.length) return null
            if (start > 0 && isKeyChar(s[start - 1])) return null
            for ((alias, canonical) in KEY_ALIASES) {
                if (start + alias.length > s.length) continue
                if (!s.regionMatches(start, alias, 0, alias.length, ignoreCase = true)) continue
                var p = start + alias.length
                while (p < s.length && isMarkdownWrap(s[p])) p++
                while (p < s.length && isHSpace(s[p])) p++
                if (p >= s.length || (s[p] != '=' && s[p] != ':')) continue
                p++ // skip '=' or ':'
                while (p < s.length && isMarkdownWrap(s[p])) p++
                while (p < s.length && isHSpace(s[p])) p++
                return KeyMatch(canonical, p)
            }
            return null
        }

        private fun startsExportKeyAt(s: String, pos: Int): Boolean {
            if (pos + 7 >= s.length) return false
            if (pos > 0 && isKeyChar(s[pos - 1])) return false
            if (!s.regionMatches(pos, "export", 0, 6, ignoreCase = true)) return false
            if (!isHSpace(s[pos + 6])) return false
            var p = pos + 6
            while (p < s.length && isHSpace(s[p])) p++
            return matchKeyAt(s, p) != null
        }

        private fun isNextKeyBoundary(s: String, pos: Int, atValueStart: Boolean): Boolean {
            if (pos >= s.length) return false
            if (s.startsWith("```", pos) || s.startsWith("~~~", pos)) return true
            if (!atValueStart && (pos == 0 || !isValueBoundarySep(s[pos - 1]))) return false
            return matchKeyAt(s, pos) != null || startsExportKeyAt(s, pos)
        }

        private fun stripOuterMarkdown(value: String): String {
            var v = value.trim()
            if (v.length >= 4 && v.startsWith("**") && v.endsWith("**")) v = v.substring(2, v.length - 2).trim()
            else if (v.length >= 4 && v.startsWith("__") && v.endsWith("__")) v = v.substring(2, v.length - 2).trim()
            else if (v.length >= 2 && v.startsWith("`") && v.endsWith("`") && v.indexOf('`', 1) == v.length - 1) {
                v = v.substring(1, v.length - 1)
            }
            return v
        }

        private fun readValue(s: String, valueStart: Int, canonicalKey: String?): Pair<String, Int> {
            var p = valueStart
            // Skip bold/italic marker wrapping a quoted or backticked value, e.g. **`value`**.
            if (p + 2 < s.length && (s.startsWith("**", p) || s.startsWith("__", p))) {
                val after = p + 2
                if (after < s.length && (s[after] == '"' || s[after] == '\'' || s[after] == '`')) p = after
            }
            if (p >= s.length || s[p] == '\n' || s[p] == '\r') return "" to p

            val first = s[p]
            // Quoted value: preserves '=', '#', ':', spaces, and key-like substrings inside quotes.
            if (first == '"' || first == '\'') {
                val buf = StringBuilder()
                var i = p + 1
                var closed = false
                while (i < s.length && s[i] != '\n' && s[i] != '\r') {
                    val c = s[i]
                    if (c == '\\' && i + 1 < s.length && (s[i + 1] == first || s[i + 1] == '\\')) {
                        buf.append(s[i + 1])
                        i += 2
                        continue
                    }
                    if (c == first) {
                        closed = true
                        i++
                        break
                    }
                    buf.append(c)
                    i++
                }
                if (closed) {
                    if (i < s.length && (s.startsWith("**", i) || s.startsWith("__", i))) i += 2
                    return buf.toString() to i
                }
                // Unclosed quote: fall through to unquoted read so the line isn't lost.
            }

            // Inline single-backtick span (not a ``` code fence).
            if (first == '`' && !s.startsWith("```", p)) {
                val buf = StringBuilder()
                var i = p + 1
                var closed = false
                while (i < s.length && s[i] != '\n' && s[i] != '\r') {
                    if (s[i] == '`') {
                        closed = true
                        i++
                        break
                    }
                    if (isNextKeyBoundary(s, i, atValueStart = (i == p + 1))) break
                    buf.append(s[i])
                    i++
                }
                if (closed) {
                    if (i < s.length && (s.startsWith("**", i) || s.startsWith("__", i))) i += 2
                    return buf.toString() to i
                }
            }

            // Unquoted value: stop at EOL or before the next known key / export KEY / code fence.
            var i = p
            var hitBoundary = false
            while (i < s.length && s[i] != '\n' && s[i] != '\r') {
                if (isNextKeyBoundary(s, i, atValueStart = (i == p))) {
                    hitBoundary = true
                    break
                }
                i++
            }
            var rawVal = s.substring(p, i)
            if (hitBoundary) {
                rawVal = rawVal.trimEnd(' ', '\t', ';', ',', '|', '`')
            } else {
                rawVal = rawVal.trimEnd()
            }
            rawVal = stripOuterMarkdown(rawVal)
            if (canonicalKey != KEY_PASSWORD) {
                // Trim trailing inline `# comment` only for non-password fields (passwords may contain '#').
                val hashComment = rawVal.indexOf(" #")
                if (hashComment > 0) rawVal = rawVal.substring(0, hashComment).trimEnd()
                val tabHash = rawVal.indexOf("\t#")
                if (tabHash > 0) rawVal = rawVal.substring(0, tabHash).trimEnd()
                if (canonicalKey == KEY_URI) {
                    // For an unquoted URI, drop trailing prose like "(copy from Aura)".
                    val spaceIdx = rawVal.indexOfFirst { it == ' ' || it == '\t' || it == ';' || it == ',' }
                    if (spaceIdx > 0) rawVal = rawVal.substring(0, spaceIdx)
                }
            }
            return rawVal to i
        }

        /**
         * Scans normalized text for Aura credential key/value pairs. Handles multi-line files, single-line joined
         * pastes, `export ` prefixes, `KEY: value`, Markdown backticks/bold/code fences, smart quotes, and NBSPs.
         */
        private fun parseKeyValues(text: String): Map<String, String> {
            val s = normalizeForParse(text)
            val map = HashMap<String, String>()
            var i = 0
            var atLineStart = true
            while (i < s.length) {
                val c = s[i]
                if (c == '\n' || c == '\r') {
                    atLineStart = true
                    i++
                    continue
                }
                if (isHSpace(c)) {
                    i++
                    continue
                }
                if (s.startsWith("```", i) || s.startsWith("~~~", i)) {
                    i += 3
                    // Skip optional fence language tag on its own line (e.g. "```env\n" or "```bash ").
                    while (i < s.length && isKeyChar(s[i])) i++
                    atLineStart = false
                    continue
                }
                if (atLineStart && c == '#') {
                    // Skip `# KEY=...` commented-out lines, but keep scanning Aura header lines joined onto one line with real keys.
                    var p = i + 1
                    while (p < s.length && isHSpace(s[p])) p++
                    if (matchKeyAt(s, p) != null) {
                        while (i < s.length && s[i] != '\n' && s[i] != '\r') i++
                        continue
                    }
                    // Otherwise step past '#' and keep scanning in case keys were joined onto the same line.
                    atLineStart = false
                    i++
                    continue
                }
                atLineStart = false
                val match = matchKeyAt(s, i)
                if (match != null) {
                    val (value, next) = readValue(s, match.valueStart, match.canonicalKey)
                    if (match.canonicalKey != null) {
                        map[match.canonicalKey] = value
                    }
                    i = if (next > i) next else i + 1
                    continue
                }
                i++
            }
            return map
        }

        /** True when [raw] is missing, blank, contains `REDACTED`/`placeholder`, or is an obvious placeholder like `<password>`. */
        fun isPlaceholderPassword(raw: String?): Boolean {
            val s = raw?.trim() ?: return true
            if (s.isEmpty()) return true
            val lower = s.lowercase()
            if ("redacted" in lower) return true
            if ("placeholder" in lower) return true
            if (lower in EXACT_PLACEHOLDERS) return true
            if (s.all { it == '*' || it == '.' || it == '•' || it == '…' || it == 'x' || it == 'X' }) return true
            if (s.startsWith('<') && s.endsWith('>') && s.indexOf('>') == s.length - 1) return true
            if (s.startsWith('[') && s.endsWith(']') && s.indexOf(']') == s.length - 1 && PLACEHOLDER_HINTS.any { it in lower }) return true
            if (s.startsWith('(') && s.endsWith(')') && s.indexOf(')') == s.length - 1 && PLACEHOLDER_HINTS.any { it in lower }) return true
            if (PLACEHOLDER_PHRASES.any { it in lower }) return true
            return false
        }

        /** True when [text] has a `NEO4J_PASSWORD` entry whose value is empty or an obvious placeholder. Never logs or echoes values. */
        fun hasPlaceholderPassword(text: String): Boolean {
            val map = parseKeyValues(text)
            return map.containsKey(KEY_PASSWORD) && isPlaceholderPassword(map[KEY_PASSWORD])
        }

        /** Plain status message naming which boxes were filled and which are missing (never values). */
        fun fillSummaryMessage(filled: List<String>, missing: List<String>, placeholderPassword: Boolean): String = buildString {
            if (filled.isNotEmpty()) append("Filled: ${filled.joinToString(", ")}.")
            if (missing.isNotEmpty()) {
                if (isNotEmpty()) append(' ')
                append("Still missing: ${missing.joinToString(", ")}.")
            }
            if (placeholderPassword) {
                if (isNotEmpty()) append(' ')
                append("The password in your file is a placeholder. Type the real one here.")
            } else if (missing.isEmpty()) {
                append(" Tap Test the connection.")
            }
        }

        /** `https://<id>.mcp-instances.neo4j.io` for an Aura database address (`neo4j+s://<id>.databases.neo4j.io`), else null. */
        fun mcpUrlFor(databaseUri: String?): String? {
            val host = databaseUri?.trim()?.substringAfter("://")?.substringBefore('/')?.substringBefore(':')?.lowercase() ?: return null
            val id = host.removeSuffix(".databases.neo4j.io").takeIf { it != host && idOk(it) } ?: return null
            return "https://$id.mcp-instances.neo4j.io"
        }

        /**
         * Reads Aura credential key/value pairs from messy real-world pastes or files. Returns null if no known key is found.
         * Placeholder or empty `NEO4J_PASSWORD` values are returned as null so they are never treated as passwords.
         * Never logs or echoes the values.
         */
        fun parse(text: String): AuraCredentials? {
            val map = parseKeyValues(text)
            val url = map[KEY_URI]
            val user = map[KEY_USER]
            val rawPassword = map[KEY_PASSWORD]
            val database = map[KEY_DATABASE]
            val instanceId = map[KEY_INSTANCE_ID]
            if (url == null && user == null && rawPassword == null && database == null && instanceId == null) return null
            val password = rawPassword?.takeUnless { isPlaceholderPassword(it) }
            return AuraCredentials(url, user, password, database, instanceId)
        }

        /**
         * Rewrites [original] replacing only the known Aura credential lines (`NEO4J_URI`, `NEO4J_USERNAME`,
         * `NEO4J_PASSWORD`, `NEO4J_DATABASE`) with the values in [updated]. Every other line (comments, blank
         * lines, `AURA_INSTANCEID`, custom notes) is kept unchanged, along with BOM and line-ending style.
         * Non-blank fields in [updated] whose key was absent from [original] are appended at the end.
         * Never logs or echoes the values.
         */
        fun rewriteFileText(original: String, updated: AuraCredentials): String {
            if (original.isEmpty()) return updated.toFileText()
            val newline = if ("\r\n" in original) "\r\n" else "\n"
            val replacements = linkedMapOf<String, String?>(
                KEY_URI to updated.url,
                KEY_USER to updated.user,
                KEY_PASSWORD to updated.password,
                KEY_DATABASE to updated.database,
            )
            val seen = HashSet<String>()
            val out = StringBuilder(original.length + 64)
            var i = 0
            var lastEndedWithNewline = false
            while (i < original.length) {
                val lf = original.indexOf('\n', i)
                val lineEnd: Int
                val ending: String
                if (lf < 0) {
                    lineEnd = original.length
                    ending = ""
                    lastEndedWithNewline = false
                } else if (lf > i && original[lf - 1] == '\r') {
                    lineEnd = lf - 1
                    ending = "\r\n"
                    lastEndedWithNewline = true
                } else {
                    lineEnd = lf
                    ending = "\n"
                    lastEndedWithNewline = true
                }
                val content = original.substring(i, lineEnd)
                val bom = if (content.startsWith("\uFEFF")) "\uFEFF" else ""
                val withoutBom = content.removePrefix("\uFEFF")
                val trimmed = withoutBom.trim()
                val eq = if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) withoutBom.indexOf('=') else -1
                if (eq > 0) {
                    val rawKey = withoutBom.substring(0, eq)
                    val upperKey = rawKey.trim().uppercase()
                    if (upperKey in replacements) {
                        seen.add(upperKey)
                        val newValue = replacements[upperKey]
                        if (newValue != null) {
                            val wsAfterEq = withoutBom.substring(eq + 1).takeWhile { it == ' ' || it == '\t' }
                            out.append(bom).append(rawKey).append('=').append(wsAfterEq).append(newValue).append(ending)
                        } else {
                            out.append(content).append(ending)
                        }
                    } else {
                        out.append(content).append(ending)
                    }
                } else {
                    out.append(content).append(ending)
                }
                i = if (lf < 0) original.length else lf + 1
            }
            for ((key, value) in replacements) {
                if (key !in seen && !value.isNullOrBlank()) {
                    if (out.isNotEmpty() && !lastEndedWithNewline) {
                        out.append(newline)
                        lastEndedWithNewline = true
                    }
                    out.append(key).append('=').append(value).append(newline)
                }
            }
            return out.toString()
        }
    }
}
