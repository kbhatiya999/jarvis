package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/**
 * T55: Pure KMP detector for one-breath shopping lists, shop readback, and family requests.
 * Never sends anything to anyone: shopping items go onto an existing `:Note {kind: 'checklist'}`
 * (or a truthful phone capture when none exists), and family requests reuse Waiting For (T24).
 */
object ShoppingList {
    sealed interface Intent {
        data class AddItems(val listHint: String?, val items: List<String>) : Intent
        data class ReadList(val listHint: String?) : Intent
        data class FamilyRequest(val person: String?, val text: String) : Intent
    }

    private val SHOPPING_KEYWORDS = listOf(
        "shopping", "shop", "grocer", "kirana", "dukaan", "bazaar", "market", "errand", "buy", "store",
    )

    private val READ_PATTERNS = listOf(
        Regex("""^(?:what(?:'s| is| do i)?\s+(?:i\s+)?(?:need|have to get|to buy|to get|on the|on my)\s+(?:from\s+(?:the\s+)?)?(?:shop|store|market|bazaar|kirana|dukaan|shopping(?:\s+list)?|grocer(?:y|ies)(?:\s+list)?))\??$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:read(?:\s+back|\s+out)?\s+(?:the\s+|my\s+)?(?:shopping|grocery|groceries|shop)(?:\s+list)?)\??$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:i(?:'m| am)\s+at\s+the\s+(?:shop|store|market|bazaar|kirana|dukaan))\.?\??$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:at\s+the\s+(?:shop|store|market|bazaar|kirana|dukaan))\.?\??$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:(?:my\s+|the\s+)?(?:shopping|grocery|groceries)\s+list)\??$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:dukaan|bazaar|market)\s+se\s+kya\s+(?:lana|laana|lena)(?:\s+hai)?\??$""", RegexOption.IGNORE_CASE),
    )

    private val FAMILY_WORDS = setOf(
        "didi", "bhaiya", "bhai", "partner", "wife", "husband", "mom", "mum", "mummy", "maa", "ammi",
        "dad", "papa", "appa", "baba", "sister", "brother", "aunty", "aunt", "uncle", "chacha", "chachi",
        "mama", "mami", "nani", "nana", "dadi", "dada", "beta", "beti", "kids", "family",
    )

    private val NOT_ITEMS = setOf(
        "yes", "no", "ok", "okay", "sure", "thanks", "thank", "sorry", "hi", "hey", "hello", "haan", "nahi", "i", "we", "you", "he", "she", "they", "it",
        "call", "send", "pay", "book", "meet", "tell", "ask", "remind", "check", "go", "do", "make", "please", "then", "also", "but", "today", "tomorrow",
    )

    private val ASK_PATTERN = Regex(
        """^(?:ask|tell|check\s+with|remind\s+me\s+to\s+ask)\s+([A-Za-z][A-Za-z0-9'-]*)(?:\s+(?:about|for|to|that|if|whether))?\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val WANTS_PATTERN = Regex(
        """^([A-Za-z][A-Za-z0-9'-]*)\s+(?:wants|needs|asked\s+for|requested)\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val PROMISED_PATTERN = Regex(
        """^(?:i\s+)?promised\s+([A-Za-z][A-Za-z0-9'-]*)\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val ADD_TO_LIST_PATTERN = Regex(
        """^(?:add|put)\s+(.+?)\s+(?:to|on|onto)\s+(?:the\s+|my\s+)?([A-Za-z0-9 '\-]+?)\s*list\s*\.?$""",
        RegexOption.IGNORE_CASE,
    )

    private val PREFIX_ADD_PATTERN = Regex(
        """^(?:(shopping|grocery|groceries|shop|market|bazaar|kirana|dukaan)(?:\s+list)?\s*[:\-]\s*|buy\s+|get\s+from\s+(?:the\s+)?shop\s*[:\-]?\s*|need\s+from\s+(?:the\s+)?shop\s*[:\-]?\s*|from\s+(?:the\s+)?shop\s*[:\-]\s*|list\s*[:\-]\s*)(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val ITEM_SPLIT_REGEX = Regex("""(?:\s*[,;\n]\s*|\s+(?:and|plus|aur)\s+|\s*&\s*|\s*और\s*)""", RegexOption.IGNORE_CASE)

    fun detect(raw: String): Intent? {
        val text = raw.trim().trimEnd('.')
        if (text.isEmpty()) return null

        // 1. Read shopping list back ("what do I need from the shop?", "I am at the shop")
        if (READ_PATTERNS.any { it.matches(text) }) {
            return Intent.ReadList(listHint = "shopping")
        }

        // 2. Family / person request kept as Waiting For (never sent to anyone)
        ASK_PATTERN.matchEntire(text)?.let { m ->
            val person = m.groupValues[1].trim()
            val rest = m.groupValues[2].trim()
            if (person.lowercase() !in setOf("me", "gemini", "jarvis") && rest.isNotEmpty()) {
                return Intent.FamilyRequest(person = person, text = text)
            }
        }
        WANTS_PATTERN.matchEntire(text)?.let { m ->
            val person = m.groupValues[1].trim()
            if (person.lowercase() in FAMILY_WORDS) {
                return Intent.FamilyRequest(person = person, text = text)
            }
        }
        PROMISED_PATTERN.matchEntire(text)?.let { m ->
            val person = m.groupValues[1].trim()
            if (person.lowercase() !in setOf("me", "myself")) {
                return Intent.FamilyRequest(person = person, text = text)
            }
        }

        // 3. Explicit "add milk, bread, glue to the shopping list"
        ADD_TO_LIST_PATTERN.matchEntire(text)?.let { m ->
            val items = splitItems(m.groupValues[1])
            val hint = m.groupValues[2].trim().ifEmpty { "shopping" }
            if (items.isNotEmpty()) return Intent.AddItems(listHint = hint, items = items)
        }

        // 4. Explicit prefix: "shopping: milk, bread, glue", "buy milk, bread, glue"
        PREFIX_ADD_PATTERN.matchEntire(text)?.let { m ->
            val hint = m.groupValues[1].trim().ifEmpty { "shopping" }
            val items = splitItems(m.groupValues[2])
            if (items.isNotEmpty()) return Intent.AddItems(listHint = hint, items = items)
        }

        // 5. Bare comma/semicolon/newline list of 2+ short items (e.g. "milk, bread, glue")
        if ((',' in text || ';' in text || '\n' in text) && !text.endsWith('?')) {
            val items = splitItems(text)
            // 145/29.1 without "buy" or "list" only three or more short things that are not talk count
            val looksLikeList = items.size >= 3 && items.all { item ->
                val words = item.split(Regex("""\s+""")).filter { it.isNotEmpty() }
                words.size in 1..3 && words.first().lowercase() !in NOT_ITEMS && !item.contains("http://") && !item.contains("https://")
            }
            if (looksLikeList) {
                return Intent.AddItems(listHint = "shopping", items = items)
            }
        }

        return null
    }

    fun splitItems(raw: String): List<String> {
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<String>()
        for (part in raw.split(ITEM_SPLIT_REGEX)) {
            val clean = part.trim()
                .removePrefix("- [ ] ")
                .removePrefix("- [x] ")
                .removePrefix("- ")
                .removePrefix("* ")
                .trim()
                .trimEnd('.', ',', ';')
                .trim()
            if (clean.isEmpty()) continue
            if (seen.add(clean.lowercase())) {
                out += clean
            }
        }
        return out
    }

    /**
     * Picks the best non-archived `:Note {kind: 'checklist'}` entry.
     * Matches [hint] first, then common shopping keywords, then the sole checklist if there is only one.
     */
    fun findChecklist(entries: List<CatalogueEntry>, hint: String? = null): CatalogueEntry? {
        val checklists = entries.filter { !it.archived && "Checklist" in it.kinds }
        if (checklists.isEmpty()) return null
        val h = hint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (h != null) {
            checklists.firstOrNull { it.title.trim().lowercase() == h }?.let { return it }
            checklists.firstOrNull { h in it.title.lowercase() }?.let { return it }
        }
        checklists.firstOrNull { entry ->
            val t = entry.title.lowercase()
            SHOPPING_KEYWORDS.any { it in t }
        }?.let { return it }
        return checklists.singleOrNull()
    }
}
