/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

import java.util.Locale

/**
 * Deterministic removal of standalone hesitation sounds, independent of any cleanup model.
 *
 * This is the floor under the optional model pass: it runs for every dictation, with cleanup on or
 * off, and does not need a model to be installed. It only edits the sounds it recognises — quoted
 * text, compounds, measurements, names and URLs are returned untouched — and it repairs only the
 * whitespace and capitalisation its own removals leave behind.
 *
 * The language hint decides which list applies. An explicit language other than English or Russian
 * disables the filter (German "um" is a preposition, not a filler). Auto-detect and a missing hint
 * decide per token by script, so a mixed English/Russian transcript is filtered in both scripts.
 */
object HesitationFilter {
    private val ENGLISH = setOf(
        "uh", "uhh", "uhhh", "um", "umm", "ummm", "er", "erm", "hmm", "hmmm", "mm", "mmm",
    )
    private val RUSSIAN = setOf("э", "ээ", "эээ", "эм", "эмм", "мм", "ммм")

    /** Tokens that are also units when written next to a number: "20 um", "10 mm", "5 мм". */
    private val UNITS = setOf("um", "umm", "ummm", "mm", "mmm", "мм", "ммм")

    /**
     * Words that can follow a capitalised filler without turning it into a name: "Uh I think" is a
     * filler, "Um Smith" is a person. "I" is here because English always capitalises it.
     */
    private val FUNCTION_WORDS = setOf(
        "i", "i'm", "i’ve", "i'd", "i'll", "we", "we're", "you", "you're", "it", "it's", "that", "this",
        "so", "and", "but", "the", "a", "an", "my", "he", "she", "they", "there", "then", "well", "just",
        "like", "maybe", "actually", "no", "yes", "okay", "ok", "let", "let's",
    )

    /** Hyphen-like characters make a compound ("uh-huh", "uh‑huh"); they are never removed. */
    private val COMPOUND = setOf('-', '\u2010', '\u2011', '–', '—', '−', '_', '\'', '’', '@', '/', '\\')

    fun isFiller(token: String): Boolean {
        val folded = fold(token)
        return folded in ENGLISH || folded in RUSSIAN
    }

    fun apply(
        input: String,
        language: String? = null,
        protectedRanges: List<IntRange> = emptyList(),
    ): String {
        val code = language?.substringBefore('-')?.lowercase(Locale.ROOT).orEmpty()
        val allowEnglish = code.isEmpty() || code == "detect" || code == "en"
        val allowRussian = code.isEmpty() || code == "detect" || code == "ru"
        if (!allowEnglish && !allowRussian) return input

        val quoted = quotedPositions(input)
        val tokens = wordPattern.findAll(input).toList()
        val removals = mutableListOf<Removal>()
        for ((index, token) in tokens.withIndex()) {
            if (quoted[token.range.first]) continue
            if (protectedRanges.any { token.range.first in it }) continue
            val word = token.value
            val folded = fold(word)
            val script = scriptOf(word)
            val listed = when (script) {
                Script.LATIN -> allowEnglish && folded in ENGLISH
                Script.CYRILLIC -> allowRussian && folded in RUSSIAN
                Script.OTHER -> false
            }
            if (!listed) continue
            if (protectedContext(input, token.range, tokens.getOrNull(index + 1))) continue
            removals += removalFor(input, token.range, sentenceStart(input, token.range.first), quoted)
        }
        if (removals.isEmpty()) return input
        return rewrite(input, removals, protectedRanges)
    }

    /** True when the token is part of something larger and must keep its literal meaning. */
    private fun protectedContext(input: String, range: IntRange, next: MatchResult?): Boolean {
        val start = range.first
        val end = range.last + 1
        val previous = input.getOrNull(start - 1)
        val following = input.getOrNull(end)
        if (previous in COMPOUND || previous == '.') return true
        if (following in COMPOUND) return true
        // A dot glued to a following letter is a domain or filename, not a sentence end.
        if (following == '.' && input.getOrNull(end + 1)?.isLetterOrDigit() == true) return true
        // Units are written with a space too: "20 um", "use um 20", "10 mm", "5 мм".
        if (fold(input.substring(range)) in UNITS) {
            var before = start
            while (before > 0 && input[before - 1].isHorizontalSpace()) before--
            var after = end
            while (after < input.length && input[after].isHorizontalSpace()) after++
            if (input.getOrNull(before - 1)?.isDigit() == true || input.getOrNull(after)?.isDigit() == true) {
                return true
            }
        }
        // Capitalised tokens are names or acronyms unless they are clearly sentence-initial fillers.
        if (!input[start].isUpperCase()) return false
        val allUpper = input.substring(range).all { !it.isLetter() || it.isUpperCase() }
        val atSentenceStart = sentenceStart(input, start)
        val followedByPunctuation = following in listOf(',', '.', '!', '?', ';', ':')
        if (!atSentenceStart) return true
        if (followedByPunctuation) return false
        val nextWord = next?.value
        val nextIsLower = nextWord?.firstOrNull()?.isLowerCase() == true
        val nextIsFunction = nextWord != null && fold(nextWord) in FUNCTION_WORDS
        return !(nextIsLower || nextIsFunction || (allUpper && nextWord == null))
    }

    private fun removalFor(input: String, range: IntRange, sentenceStart: Boolean, quoted: BooleanArray): Removal {
        var start = range.first
        var end = range.last + 1
        var before = start
        while (before > 0 && input[before - 1].isHorizontalSpace()) before--
        // A comma on either side belongs to the filler, unless it closes a quoted literal.
        if (before > 0 && input[before - 1] == ',' && (before < 2 || !quoted[before - 2])) {
            start = before - 1
        }
        if (input.getOrNull(end) == ',') end++
        if (sentenceStart) {
            var punctuation = end
            while (input.getOrNull(punctuation) in listOf('.', '!', '?')) punctuation++
            if (punctuation > end && (punctuation == input.length || input[punctuation].isWhitespace())) {
                end = punctuation
            }
        }
        // Consume the following spaces so two words do not end up glued together.
        while (end < input.length && input[end].isHorizontalSpace()) end++
        // Before a boundary, take the preceding spaces too: "I uh." is "I.", not "I .".
        if (end == input.length || input[end] in "\r\n.,;:!?") {
            while (start > 0 && input[start - 1].isHorizontalSpace()) start--
        }
        return Removal(start, end, sentenceStart)
    }

    private fun rewrite(input: String, removals: List<Removal>, protectedRanges: List<IntRange>): String {
        val merged = merge(removals)
        val out = StringBuilder(input.length)
        val capitalize = mutableListOf<Int>()
        var cursor = 0
        for (removal in merged) {
            out.append(input, cursor, removal.start)
            val needsSpace = removal.start > 0 && removal.end < input.length &&
                !input[removal.start - 1].isWhitespace() && !input[removal.end].isWhitespace() &&
                input[removal.end] !in ".,;:!?"
            if (needsSpace) out.append(' ')
            if (removal.capitalize) {
                var letter = removal.end
                while (letter < input.length && !input[letter].isLetter()) letter++
                // A personal spelling keeps its own casing: "Uh, um, hello" must not become "Um, hello".
                if (letter < input.length && input[letter].isLowerCase() &&
                    protectedRanges.none { letter in it }
                ) {
                    capitalize += out.length + (letter - removal.end)
                }
            }
            cursor = removal.end
        }
        out.append(input, cursor, input.length)
        for (index in capitalize) {
            if (index < out.length && out[index].isLowerCase()) out[index] = out[index].uppercaseChar()
        }
        return out.toString()
    }

    private fun merge(removals: List<Removal>): List<Removal> {
        val out = mutableListOf<Removal>()
        for (removal in removals.sortedBy { it.start }) {
            val last = out.lastOrNull()
            if (last != null && removal.start <= last.end) {
                out[out.lastIndex] = Removal(
                    last.start, maxOf(last.end, removal.end), last.capitalize || removal.capitalize,
                )
            } else {
                out += removal
            }
        }
        return out
    }

    private fun scriptOf(word: String): Script {
        var latin = false
        var cyrillic = false
        for (char in word) {
            when (Character.UnicodeScript.of(char.code)) {
                Character.UnicodeScript.LATIN -> latin = true
                Character.UnicodeScript.CYRILLIC -> cyrillic = true
                else -> if (char.isLetter()) return Script.OTHER
            }
        }
        return when {
            latin && !cyrillic -> Script.LATIN
            cyrillic && !latin -> Script.CYRILLIC
            else -> Script.OTHER
        }
    }

    private fun quotedPositions(input: String): BooleanArray {
        val quoted = BooleanArray(input.length)
        var closing: Char? = null
        var escaped = false
        for (i in input.indices) {
            val c = input[i]
            if (closing != null) {
                quoted[i] = true
                val apostrophe = c in "'’" && input.getOrNull(i - 1)?.isLetterOrDigit() == true &&
                    input.getOrNull(i + 1)?.isLetterOrDigit() == true
                if (!escaped && c == closing && !apostrophe) closing = null
            } else if (!escaped) {
                closing = when (c) {
                    '"' -> '"'
                    '`' -> '`'
                    '\'' -> if (input.getOrNull(i - 1)?.isLetterOrDigit() != true) '\'' else null
                    '‘' -> '’'
                    '“' -> '”'
                    '„' -> '“'
                    '«' -> '»'
                    else -> null
                }
                quoted[i] = closing != null
            }
            escaped = c == '\\' && !escaped
        }
        return quoted
    }

    /** A token starts a sentence when only horizontal space separates it from a boundary. */
    private fun sentenceStart(input: String, start: Int): Boolean {
        var probe = start
        while (probe > 0 && input[probe - 1].isHorizontalSpace()) probe--
        return probe == 0 || input[probe - 1] in "\r\n.!?"
    }

    private fun Char.isHorizontalSpace() = this == ' ' || this == '\t'

    private enum class Script { LATIN, CYRILLIC, OTHER }

    private data class Removal(val start: Int, val end: Int, val capitalize: Boolean)
}
