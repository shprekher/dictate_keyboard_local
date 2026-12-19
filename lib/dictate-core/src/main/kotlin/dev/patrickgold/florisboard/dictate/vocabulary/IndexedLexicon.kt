/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

import java.nio.ByteBuffer
import java.nio.ByteOrder

fun interface Lexicon { fun contains(word: String): Boolean }

/** Read-only, thread-safe binary search over a memory-mapped UTF-8 pool and 32-bit offsets. */
class IndexedLexicon(buffer: ByteBuffer) : Lexicon {
    private val data = buffer.asReadOnlyBuffer().order(ByteOrder.BIG_ENDIAN)
    private val count: Int
    private val pool: Int
    init {
        require(data.remaining() >= 12 && data.getInt(0) == 0x44564c31) { "Invalid vocabulary header" }
        count = data.getInt(4)
        require(count in 1..5_000_000)
        pool = 8 + (count + 1) * 4
        require(pool <= data.limit())
        var previous = 0
        for (i in 0..count) {
            val offset = data.getInt(8 + i * 4)
            require(offset >= previous && offset <= data.limit() - pool)
            previous = offset
        }
        require(previous == data.limit() - pool)
    }
    override fun contains(word: String): Boolean {
        val bytes = fold(word).toByteArray(Charsets.UTF_8)
        var lo = 0
        var hi = count - 1
        while (lo <= hi) {
            val mid = (lo + hi).ushr(1)
            val start = pool + data.getInt(8 + mid * 4)
            val end = pool + data.getInt(12 + mid * 4)
            var comparison = 0
            for (i in 0 until minOf(bytes.size, end - start)) {
                comparison = (bytes[i].toInt() and 255) - (data.get(start + i).toInt() and 255)
                if (comparison != 0) break
            }
            if (comparison == 0) comparison = bytes.size - (end - start)
            when {
                comparison == 0 -> return true
                comparison < 0 -> hi = mid - 1
                else -> lo = mid + 1
            }
        }
        return false
    }
}

data class SpellingCandidate(val word: String, val score: Double, val editDistance: Int, val phoneticMatch: Boolean)
data class VocabularyAnalysis(val text: String, val candidates: Map<String, List<SpellingCandidate>>)

/** Absence from a dictionary is NOT evidence of an error. Fuzzy results are candidates only.
 * Bounded to eight unique tokens and one-edit neighbors per utterance; no full lexicon scan.
 */
class VocabularyCorrector(
    private val lexicon: Lexicon,
    private val contextScore: (String?, String, String?) -> Double = { _, _, _ -> 0.0 },
    private val frequency: (String) -> Int = { 0 },
) {
    fun analyze(input: String, personal: PersonalVocabulary): VocabularyAnalysis {
        val corrected = personal.apply(input)
        val terms = personal.entries.flatMap { wordPattern.findAll(it.spelling).map { m -> fold(m.value) }.toList() }.toSet()
        val tokens = wordPattern.findAll(corrected).map { it.value }.toList()
        val context = tokens.groupingBy { fold(it) }.eachCount()
        val candidates = linkedMapOf<String, List<SpellingCandidate>>()
        for ((index, word) in tokens.withIndex()) {
            val key = fold(word)
            if (candidates.size >= 8) break
            if (key in terms || key in candidates || word.length !in 4..24 || word.any { !it.isLetter() } ||
                word.any { it.isUpperCase() } || lexicon.contains(key) || Slang.isProtected(key)) continue
            val alphabet = when {
                word.all { it in 'а'..'я' || it == 'ё' } -> "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
                word.all { it in 'a'..'z' } -> "abcdefghijklmnopqrstuvwxyz"
                else -> continue // No transliteration or cross-script substitutions.
            }
            val neighbors = mutableSetOf<String>()
            for (i in key.indices) {
                neighbors += key.removeRange(i, i + 1)
                if (i + 1 < key.length) neighbors += key.substring(0, i) + key[i + 1] + key[i] + key.substring(i + 2)
                for (letter in alphabet) neighbors += key.substring(0, i) + letter + key.substring(i + 1)
            }
            for (i in 0..key.length) for (letter in alphabet) neighbors += key.substring(0, i) + letter + key.substring(i)
            candidates[key] = neighbors.asSequence().filter { it != key && lexicon.contains(it) }
                .map {
                    val sameSound = phonetic(it) == phonetic(key)
                    val contextual = contextScore(tokens.getOrNull(index - 1)?.let(::fold), it, tokens.getOrNull(index + 1)?.let(::fold))
                        .takeIf { score -> score.isFinite() }?.coerceIn(-1.0, 1.0) ?: 0.0
                    // Corpus frequency (when available) and repetition in THIS utterance are independent signals.
                    SpellingCandidate(it, 1.0 + (if (sameSound) 0.3 else 0.0) +
                        kotlin.math.ln(1.0 + frequency(it).coerceAtLeast(0)) * 0.02 +
                        (if ((context[it] ?: 0) > 0) 0.2 else 0.0) + contextual, 1, sameSound)
                }.sortedWith(compareByDescending<SpellingCandidate> { it.score }.thenBy { it.word }).take(5).toList()
        }
        return VocabularyAnalysis(corrected, candidates)
    }

    fun isKnown(word: String): Boolean = lexicon.contains(fold(word))

    /**
     * A conservative, dictionary-backed spelling correction: an unknown token becomes a known one,
     * with the same first letter and script, at most two edits away (one transposition counts as
     * one). Real words are never "corrected" into other real words.
     */
    fun isSpellingFix(from: String, to: String): Boolean {
        val a = fold(from)
        val b = fold(to)
        if (a == b) return true
        if (a.length !in 3..32 || b.length !in 3..32) return false
        if (a.first() != b.first()) return false
        if (!sameScript(a, b)) return false
        if (!lexicon.contains(b) || lexicon.contains(a)) return false
        return damerau(a, b) <= 2
    }

    /**
     * A bounded replacement allowed during automatic cleanup.
     *
     * An unknown token may become a known one at up to two edits (three for long words of 8+
     * characters), including first-letter slips. Two known tokens are exchanged only for a bounded
     * ending/inflection change that keeps the shared stem: same script, same first letter, a common
     * prefix of at least `min(length) - 3` (and at least two characters) and at most three trailing
     * characters different — e.g. "школа" -> "школу", "there" -> "their", "to" -> "too". A bare
     * phonetic resemblance is not enough ("купить" -> "копить" and "компания" -> "кампания" are
     * rejected). Target membership in the bundled dictionary is always required. Capitalisation,
     * digits and personal-vocabulary protection are enforced by the caller.
     */
    fun isCleanupFix(from: String, to: String): Boolean {
        val a = normalizeForFix(from)
        val b = normalizeForFix(to)
        if (a == b) return true
        if (a.length !in 2..32 || b.length !in 2..32) return false
        if (a.any(Char::isDigit) || b.any(Char::isDigit)) return false
        if (a.any { !it.isLetter() && it != '\'' && it != '-' } || b.any { !it.isLetter() && it != '\'' && it != '-' }) return false
        if (!sameScript(a, b)) return false
        if (!lexicon.contains(b)) return false
        val distance = damerau(a, b)
        if (!lexicon.contains(a)) {
            val limit = if (a.length >= 8 && b.length >= 8) 3 else 2
            return distance <= limit
        }
        if (a.first() != b.first()) return false
        var shared = 0
        while (shared < a.length && shared < b.length && a[shared] == b[shared]) shared++
        val shortest = minOf(a.length, b.length)
        val suffix = maxOf(a.length, b.length) - shared
        return shared >= maxOf(2, shortest - 3) && suffix <= 3
    }

    /**
     * A bounded split or merge of adjacent tokens, e.g. "alot" -> "a lot", "кто то" -> "кто-то",
     * "some thing" -> "something". One side must be a single token and the other two to four; the
     * joined forms must be equal up to separators (hyphen/apostrophe/space) and one edit, use one
     * script, and every non-trivial resulting piece must be a known word or known hyphenated form.
     * Splitting a word that is already known (or a known hyphenated form) is rejected.
     */
    fun isCompoundFix(from: String, to: String): Boolean {
        if (from.length > 64 || to.length > 64) return false
        val sourceWords = wordPattern.findAll(from).map { it.value }.toList()
        val targetWords = wordPattern.findAll(to).map { it.value }.toList()
        if (sourceWords.isEmpty() || targetWords.isEmpty()) return false
        if (sourceWords.size > 4 || targetWords.size > 4) return false
        val sourceSingle = sourceWords.size == 1
        val targetSingle = targetWords.size == 1
        if (sourceSingle == targetSingle) return false
        val a = sourceWords.joinToString("") { canonicalForFix(it) }
        val b = targetWords.joinToString("") { canonicalForFix(it) }
        if (a.isEmpty() || b.isEmpty() || a.length > 48 || b.length > 48) return false
        if (a.any(Char::isDigit) || b.any(Char::isDigit)) return false
        if (!sameScript(a, b)) return false
        if (damerau(a, b) > 1) return false
        return if (sourceSingle) {
            if (knownCompound(sourceWords.single())) return false
            val target = targetWords
            target.any { it.length >= 2 } && target.all { it.length < 2 || knownCompound(it) }
        } else {
            knownCompound(targetWords.single())
        }
    }

    private fun normalizeForFix(word: String): String =
        fold(word).replace('’', '\'')

    private fun canonicalForFix(word: String): String =
        normalizeForFix(word).replace("-", "").replace("'", "")

    private fun knownCompound(word: String): Boolean {
        val folded = normalizeForFix(word)
        if (lexicon.contains(folded)) return true
        val parts = folded.split('-', '\'').filter { it.isNotEmpty() }
        if (parts.size < 2) return false
        return parts.all { it.length < 2 || lexicon.contains(it) }
    }

    private fun sameScript(a: String, b: String): Boolean {
        fun script(word: String): Int? {
            var latin = false
            var cyrillic = false
            for (char in word) {
                when (Character.UnicodeScript.of(char.code)) {
                    Character.UnicodeScript.LATIN -> latin = true
                    Character.UnicodeScript.CYRILLIC -> cyrillic = true
                    else -> if (char.isLetter()) return null
                }
            }
            return when {
                latin && !cyrillic -> 1
                cyrillic && !latin -> 2
                else -> null
            }
        }
        val left = script(a) ?: return false
        return left == script(b)
    }

    /** Optimal-string-alignment distance, bounded to the 32-character tokens accepted above. */
    private fun damerau(a: String, b: String): Int {
        val distance = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) distance[i][0] = i
        for (j in 0..b.length) distance[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                distance[i][j] = minOf(
                    distance[i - 1][j] + 1,
                    distance[i][j - 1] + 1,
                    distance[i - 1][j - 1] + cost,
                )
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    distance[i][j] = minOf(distance[i][j], distance[i - 2][j - 2] + 1)
                }
            }
        }
        return distance[a.length][b.length]
    }

    companion object {
        fun phonetic(word: String): String = fold(word).replace('ё', 'е').replace('й', 'и')
            .replace('з', 'с').replace('б', 'п').replace('д', 'т').replace('г', 'к').replace('в', 'ф')
            .replace("ph", "f").replace("ck", "k").replace(Regex("[aeiouаеёиоуыэюяьъ]"), "")
            .replace(Regex("(.)\\1+"), "$1")
    }
}

/** Open vocabulary remains protected even if it is absent here. These productive roots also prevent
 * suggestions for slang inflections without promoting them to standard dictionary errors.
 */
object Slang {
    private val roots = listOf("кринж", "вайб", "рофл", "имб", "чилл", "хайп", "краш", "флекс", "зашквар", "треш", "трэш")
    fun isProtected(word: String): Boolean = roots.any { fold(word).startsWith(it) }
}
