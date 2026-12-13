package com.kbhatiya999.jarvis.core.memory.local

import kotlin.math.ln

/** A small built-in list of words that mean nearly the same, for hybrid search. */
internal object Synonyms {
    private val groups = listOf(
        "buy purchase shop", "call phone ring", "doctor physician clinic", "medicine medication meds pills", "mom mum mother", "dad father papa",
        "money cash payment pay", "bill invoice", "mail email", "meeting appointment", "gym exercise workout", "walk stroll", "run jog",
        "fix repair mend", "trip travel journey", "flight plane", "car vehicle", "home house flat apartment", "job work office",
        "food meal", "sleep nap rest", "study learn revise", "clean tidy wash", "present gift", "photo picture", "goal target aim",
    )

    private val byWord: Map<String, Set<String>> = HashMap<String, MutableSet<String>>().apply {
        groups.forEach { group ->
            val words = Words.tokens(group)
            words.forEach { w -> getOrPut(w) { HashSet() }.addAll(words.filter { it != w }) }
        }
    }

    /** [word] is stemmed, as [Words.tokens] gives it. */
    fun of(word: String): Set<String> = byWord[word].orEmpty()
}

/**
 * BM25 ranking over titles and text, with trigrams to find the words a typo was meant to be. Pure Kotlin, in memory; read-only once built, so
 * it may be searched from any thread. A word found in the title counts double.
 */
internal class Bm25TrigramSearch(docs: List<Doc>) {
    internal class DocScore(val score: Double, val matched: Int, val terms: Set<String>)

    private val count = docs.size

    /** term to (document, its BM25 term-frequency part times the field weight). */
    private val postings = HashMap<String, MutableList<Pair<Int, Double>>>()

    /** trigram to the terms that hold it. */
    private val grams = HashMap<String, MutableList<String>>()
    private val sortedTerms: List<String>
    private val docSurface: List<List<Pair<String, String>>>

    init {
        val titleSurface = docs.map { Words.surfaceTokens(it.title) }
        val textSurface = docs.map { Words.surfaceTokens(it.text) }
        docSurface = docs.indices.map { i -> titleSurface[i] + textSurface[i] }
        val titles = titleSurface.map { list -> list.map { it.second } }
        val texts = textSurface.map { list -> list.map { it.second } }
        val average = (titles.sumOf { it.size } + texts.sumOf { it.size }).toDouble() / maxOf(1, docs.size)
        docs.indices.forEach { i ->
            val inTitle = titles[i].toSet()
            val all = titles[i] + texts[i]
            val norm = K1 * (1 - B + B * all.size / maxOf(1.0, average))
            all.groupingBy { it }.eachCount().forEach { (term, tf) ->
                val field = if (term in inTitle) 2.0 else 1.0
                postings.getOrPut(term) { ArrayList() } += i to field * tf * (K1 + 1) / (tf + norm)
            }
        }
        postings.keys.forEach { term -> trigrams(term).forEach { grams.getOrPut(it) { ArrayList() } += term } }
        sortedTerms = postings.keys.sorted()
    }

    /** The terms a said word may stand for, each with how sure the match is: the word itself, a half word, a typo, a synonym. */
    private fun candidates(word: String, synonyms: Boolean): Map<String, Double> {
        val found = HashMap<String, Double>()
        fun offer(term: String, weight: Double) { if (weight > (found[term] ?: 0.0)) found[term] = weight }
        if (word in postings) offer(word, 1.0)
        if (word.length >= 3) {
            var i = sortedTerms.binarySearch(word).let { if (it < 0) -it - 1 else it }
            while (i < sortedTerms.size && sortedTerms[i].startsWith(word)) offer(sortedTerms[i++], 0.75)
        }
        if (word.length >= 4) {
            val own = trigrams(word)
            val shared = HashMap<String, Int>()
            own.forEach { g -> grams[g]?.forEach { shared[it] = (shared[it] ?: 0) + 1 } }
            val max = if (word.length >= 8) 2 else 1
            // A slip in a very short word can break every trigram it has, so those are compared with all terms.
            (if (word.length <= 4) sortedTerms else shared.keys).forEach { term ->
                if (Words.distance(word, term, max) <= max) offer(term, 0.55)
                else if (word.length >= 6 && 2.0 * (shared[term] ?: 0) / (own.size + trigrams(term).size) >= SIMILAR) offer(term, 0.4)
            }
        }
        if (synonyms) Synonyms.of(word).forEach { if (it in postings) offer(it, 0.5) }
        return found
    }

    /** For each document that matches: its score and how many of the [words] it matched. */
    fun score(words: List<String>, synonyms: Boolean): Map<Int, Pair<Double, Int>> =
        scoreWithTerms(words, synonyms).mapValues { (_, v) -> v.score to v.matched }

    /** 84/7.1 For each matching document: its score, how many query [words] matched, and which stemmed index terms hit. */
    fun scoreWithTerms(words: List<String>, synonyms: Boolean): Map<Int, DocScore> {
        val result = HashMap<Int, Pair<Double, Int>>()
        val termsByDoc = HashMap<Int, MutableSet<String>>()
        for (word in words) {
            val best = HashMap<Int, Double>()
            val wordTerms = HashMap<Int, MutableSet<String>>()
            candidates(word, synonyms).forEach { (term, weight) ->
                postings[term]?.forEach { (doc, part) ->
                    best[doc] = maxOf(best[doc] ?: 0.0, weight * part)
                    wordTerms.getOrPut(doc) { HashSet() } += term
                }
            }
            // How rare the said word is, over every form it matched, so that a rare typo never outranks the word itself.
            val idf = ln(1 + (count - best.size + 0.5) / (best.size + 0.5))
            best.forEach { (doc, s) ->
                val before = result[doc]
                result[doc] = ((before?.first ?: 0.0) + idf * s) to ((before?.second ?: 0) + 1)
                wordTerms[doc]?.let { termsByDoc.getOrPut(doc) { HashSet() }.addAll(it) }
            }
        }
        return result.mapValues { (doc, pair) -> DocScore(pair.first, pair.second, termsByDoc[doc].orEmpty()) }
    }

    /** Surface words from [docIndex] whose stemmed index token is in [terms], in appearance order. */
    fun matchedWords(docIndex: Int, terms: Set<String>): List<String> {
        if (terms.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for ((surface, stem) in docSurface[docIndex]) {
            if (stem in terms && seen.add(surface.lowercase())) out += surface
        }
        return out
    }

    private fun trigrams(word: String): Set<String> = "  $word ".windowed(3).toSet()

    private companion object {
        const val K1 = 1.2
        const val B = 0.5
        const val SIMILAR = 0.6
    }
}
