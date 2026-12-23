package com.kbhatiya999.jarvis.core.memory

/**
 * 86/1.4 Pure KMP parser and mutator for `:Note {kind: 'checklist'}` body lines
 * (`"- [ ] item"` / `"- [x] item"`).
 */
object ChecklistLines {
    data class Item(
        val lineIndex: Int,
        val text: String,
        val checked: Boolean,
    )

    fun parse(body: String?): List<Item> {
        if (body.isNullOrBlank()) return emptyList()
        return body.lines().mapIndexedNotNull { idx, raw ->
            val trimmed = raw.trimStart()
            when {
                trimmed.startsWith("- [ ] ") -> Item(idx, trimmed.removePrefix("- [ ] "), checked = false)
                trimmed.startsWith("- [x] ") || trimmed.startsWith("- [X] ") ->
                    Item(idx, trimmed.drop(6), checked = true)
                else -> null
            }
        }
    }

    fun toggleLine(body: String, lineIndex: Int): String {
        val lines = body.lines().toMutableList()
        if (lineIndex !in lines.indices) return body
        val raw = lines[lineIndex]
        val indentLen = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
        val indent = raw.substring(0, indentLen)
        val trimmed = raw.substring(indentLen)
        lines[lineIndex] = when {
            trimmed.startsWith("- [ ] ") -> "$indent- [x] ${trimmed.removePrefix("- [ ] ")}"
            trimmed.startsWith("- [x] ") || trimmed.startsWith("- [X] ") ->
                "$indent- [ ] ${trimmed.drop(6)}"
            else -> raw
        }
        return lines.joinToString("\n")
    }

    fun uncheckAll(body: String): String = body.lines().joinToString("\n") { raw ->
        val indentLen = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
        val indent = raw.substring(0, indentLen)
        val trimmed = raw.substring(indentLen)
        if (trimmed.startsWith("- [x] ") || trimmed.startsWith("- [X] ")) {
            "$indent- [ ] ${trimmed.drop(6)}"
        } else {
            raw
        }
    }

    fun hasChecked(body: String?): Boolean = parse(body).any { it.checked }

    fun openItems(body: String?): List<Item> = parse(body).filter { !it.checked }

    /**
     * T55: Append unchecked `- [ ] <item>` lines, skipping items already open (case-insensitive).
     * Returns the updated body and the list of items actually added.
     */
    fun addItems(body: String?, items: List<String>): Pair<String, List<String>> {
        val existingOpen = openItems(body).map { it.text.trim().lowercase() }.toMutableSet()
        val added = mutableListOf<String>()
        for (raw in items) {
            val clean = raw.trim()
            if (clean.isEmpty()) continue
            val key = clean.lowercase()
            if (existingOpen.add(key)) {
                added += clean
            }
        }
        if (added.isEmpty()) return (body ?: "") to emptyList()
        val base = body?.trimEnd().orEmpty()
        val appended = added.joinToString("\n") { "- [ ] $it" }
        val next = if (base.isEmpty()) appended else "$base\n$appended"
        return next to added
    }

    /** T55: Short spoken/typed readback of open checklist items. */
    fun formatOpen(title: String, body: String?): String {
        val open = openItems(body)
        if (open.isEmpty()) return "Nothing open on $title."
        return "On $title: " + open.joinToString(", ") { it.text } + "."
    }
}
