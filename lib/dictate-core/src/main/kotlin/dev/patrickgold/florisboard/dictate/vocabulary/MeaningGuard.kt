/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

/**
 * A fail-closed lexical guard, not a claim of semantic understanding.
 *
 * The model may delete hesitation sounds and immediate repetitions, change punctuation and
 * capitalisation, apply an explicit personal-vocabulary substitution, and fix a spelling the
 * bundled dictionary recognises. Every other change is judged individually: a disallowed word
 * substitution is reverted while the rest of the cleanup survives; a structural change (an
 * inserted word, a reordered sentence, a deleted content word) rejects the model output and the
 * caller keeps its pre-model text.
 *
 * Numbers, negations and symbols are whole-text invariants. The guard is lexical: it cannot prove
 * that punctuation did not change meaning.
 */
object MeaningGuard {
    private val negations = setOf(
        "no", "not", "never", "не", "нет", "ни", "нельзя", "без", "without", "don't", "isn't", "can't", "won't",
    )
    private val numeric = Regex("[+−-]?[0-9]+(?:[.,:/-][0-9]+)*[%₽$€£]?")
    private val symbols = Regex("[%₽$€£]")

    private fun words(text: String) = wordPattern.findAll(text).toList()

    fun anchors(text: String): List<String> = words(text).map { fold(it.value) }.filter {
        it in negations || it.any(Char::isDigit) || NumberNormalizer.isNumberWord(it)
    }

    /** True when [after] is exactly the text [repair] would commit. */
    fun accept(
        before: String,
        after: String,
        spellingFix: ((String, String) -> Boolean)? = null,
        protected: (String) -> Boolean = { false },
    ): Boolean = repair(before, after, spellingFix, protected) == after

    /**
     * Returns the text to commit: [after] when every edit is allowed, a copy of [after] with
     * disallowed substitutions reverted, or [before] when the model changed the structure.
     */
    fun repair(
        before: String,
        after: String,
        spellingFix: ((String, String) -> Boolean)? = null,
        protected: (String) -> Boolean = { false },
    ): String {
        if (after.isBlank() || after.length > before.length * 2 + 64 || "<|" in after) return before
        // Numbers and negations are never the model's to change.
        if (anchors(before) != anchors(after)) return before
        if (numeric.findAll(before).map { it.value }.toList() != numeric.findAll(after).map { it.value }.toList()) {
            return before
        }
        if (symbols.findAll(before).map { it.value }.toList() != symbols.findAll(after).map { it.value }.toList()) {
            return before
        }

        val source = words(before)
        val cleaned = words(after)
        val reverts = mutableListOf<Pair<IntRange, String>>()
        var i = 0
        var j = 0
        var lastKept: String? = null

        while (i < source.size && j < cleaned.size) {
            val beforeWord = source[i].value
            val afterWord = cleaned[j].value
            if (sameWord(beforeWord, afterWord)) {
                // "US" -> "us" and "iPhone" -> "Iphone" are not capitalisation choices.
                if (beforeWord != afterWord && hasInternalUpper(beforeWord)) {
                    reverts += cleaned[j].range to beforeWord
                }
                lastKept = normalizeApostrophes(fold(beforeWord))
                i++
                j++
                continue
            }
            if (canDelete(beforeWord, lastKept, protected)) {
                i++
                continue
            }
            // A single substitution, with the following word still aligned.
            if (i + 1 < source.size && j + 1 < cleaned.size && sameWord(source[i + 1].value, cleaned[j + 1].value)) {
                val allowed = spellingFix?.invoke(beforeWord, afterWord) == true
                if (!allowed) reverts += cleaned[j].range to beforeWord
                lastKept = normalizeApostrophes(fold(if (allowed) afterWord else beforeWord))
                i++
                j++
                continue
            }
            // A substitution followed only by trailing fillers: "recieved uh" -> "received".
            if (j == cleaned.size - 1 && allDeletable(source, i + 1, lastKept, protected)) {
                val allowed = spellingFix?.invoke(beforeWord, afterWord) == true
                if (!allowed) reverts += cleaned[j].range to beforeWord
                i = source.size
                j = cleaned.size
                break
            }
            // Inserted or reordered words: keep the pre-model text.
            return before
        }
        while (i < source.size) {
            if (!canDelete(source[i].value, lastKept, protected)) return before
            i++
        }
        if (j < cleaned.size) return before
        if (reverts.isEmpty()) return after

        val out = StringBuilder(after)
        for ((range, token) in reverts.sortedByDescending { it.first.first }) {
            out.replace(range.first, range.last + 1, token)
        }
        return out.toString()
    }

    private fun canDelete(token: String, lastKept: String?, protected: (String) -> Boolean): Boolean {
        if (protected(token)) return false
        val folded = normalizeApostrophes(fold(token))
        if (folded in negations) return false
        if (NumberNormalizer.isNumberWord(folded)) return false
        if (HesitationFilter.isFiller(folded)) return true
        return lastKept != null && folded == lastKept
    }

    private fun allDeletable(
        tokens: List<MatchResult>,
        from: Int,
        lastKept: String?,
        protected: (String) -> Boolean,
    ): Boolean = (from until tokens.size).all { canDelete(tokens[it].value, lastKept, protected) }

    private fun sameWord(a: String, b: String): Boolean =
        normalizeApostrophes(fold(a)) == normalizeApostrophes(fold(b))

    private fun normalizeApostrophes(text: String) = text.replace('’', '\'')

    /** "US", "USA" and "iPhone" carry meaning in their case; "Hello" at a sentence start does not. */
    private fun hasInternalUpper(token: String): Boolean = token.drop(1).any { it.isUpperCase() }
}
