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

    companion object {
        private const val KEY_URI = "NEO4J_URI"
        private const val KEY_USER = "NEO4J_USERNAME"
        private const val KEY_PASSWORD = "NEO4J_PASSWORD"
        private const val KEY_DATABASE = "NEO4J_DATABASE"
        private const val KEY_INSTANCE_ID = "AURA_INSTANCEID"

        private fun idOk(id: String) = id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }

        private fun parseKeyValue(raw: String): Pair<String, String>? {
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.isEmpty() || line.startsWith("#")) return null
            val eq = line.indexOf('=')
            if (eq <= 0) return null
            val key = line.substring(0, eq).trim().uppercase()
            val value = line.substring(eq + 1).trim().trim('"', '\'')
            return key to value
        }

        /** True when [raw] is missing, blank, contains `REDACTED` (any case), or is wrapped like `<password>`. */
        fun isPlaceholderPassword(raw: String?): Boolean {
            val s = raw?.trim() ?: return true
            if (s.isEmpty()) return true
            if (s.contains("REDACTED", ignoreCase = true)) return true
            if (s.startsWith('<') && s.endsWith('>') && s.indexOf('>') == s.length - 1) return true
            return false
        }

        /** True when [text] has a `NEO4J_PASSWORD` line whose value is empty or an obvious placeholder. Never logs or echoes values. */
        fun hasPlaceholderPassword(text: String): Boolean {
            var found = false
            var value: String? = null
            for (raw in text.lineSequence()) {
                val kv = parseKeyValue(raw) ?: continue
                if (kv.first == KEY_PASSWORD) {
                    found = true
                    value = kv.second
                }
            }
            return found && isPlaceholderPassword(value)
        }

        /** `https://<id>.mcp-instances.neo4j.io` for an Aura database address (`neo4j+s://<id>.databases.neo4j.io`), else null. */
        fun mcpUrlFor(databaseUri: String?): String? {
            val host = databaseUri?.trim()?.substringAfter("://")?.substringBefore('/')?.substringBefore(':')?.lowercase() ?: return null
            val id = host.removeSuffix(".databases.neo4j.io").takeIf { it != host && idOk(it) } ?: return null
            return "https://$id.mcp-instances.neo4j.io"
        }

        /**
         * Reads `KEY=value` lines (comments with `#` and blank lines skipped). Returns null if no known key is found.
         * Placeholder or empty `NEO4J_PASSWORD` values are returned as null so they are never treated as passwords.
         * Never logs or echoes the values.
         */
        fun parse(text: String): AuraCredentials? {
            val map = HashMap<String, String>()
            for (raw in text.lineSequence()) {
                val kv = parseKeyValue(raw) ?: continue
                map[kv.first] = kv.second
            }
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
