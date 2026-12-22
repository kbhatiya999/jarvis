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

    /** True when the text gave enough to connect: an address and a password. */
    val usable get() = !url.isNullOrBlank() && !password.isNullOrEmpty()

    companion object {
        private fun idOk(id: String) = id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }

        /** `https://<id>.mcp-instances.neo4j.io` for an Aura database address (`neo4j+s://<id>.databases.neo4j.io`), else null. */
        fun mcpUrlFor(databaseUri: String?): String? {
            val host = databaseUri?.trim()?.substringAfter("://")?.substringBefore('/')?.substringBefore(':')?.lowercase() ?: return null
            val id = host.removeSuffix(".databases.neo4j.io").takeIf { it != host && idOk(it) } ?: return null
            return "https://$id.mcp-instances.neo4j.io"
        }

        /** Reads `KEY=value` lines (comments with `#` and blank lines skipped). Returns null if no known key is found. Never logs or echoes the values. */
        fun parse(text: String): AuraCredentials? {
            val map = HashMap<String, String>()
            for (raw in text.lineSequence()) {
                val line = raw.trim().removePrefix("\uFEFF")
                if (line.isEmpty() || line.startsWith("#")) continue
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                map[line.substring(0, eq).trim().uppercase()] = line.substring(eq + 1).trim().trim('"', '\'')
            }
            val url = map["NEO4J_URI"]
            val user = map["NEO4J_USERNAME"]
            val password = map["NEO4J_PASSWORD"]
            val database = map["NEO4J_DATABASE"]
            if (url == null && user == null && password == null && database == null && map["AURA_INSTANCEID"] == null) return null
            return AuraCredentials(url, user, password, database, map["AURA_INSTANCEID"])
        }
    }
}
