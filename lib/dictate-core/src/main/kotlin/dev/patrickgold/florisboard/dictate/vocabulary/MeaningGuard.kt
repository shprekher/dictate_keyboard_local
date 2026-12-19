/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

import java.util.Locale

/**
 * A bounded lexical guard, not a claim of semantic understanding.
 *
 * Numbers, negations, symbols, internal word casing and protected personal terms are whole-text
 * invariants. Every other edit is judged locally against the model output:
 * - hesitation/repeat deletions, punctuation, capitalisation and personal aliases are allowed;
 * - a single-word replacement is allowed when [spellingFix] accepts it, without touching a
 *   protected term or an internal-capital token;
 * - a split or merge of adjacent words is allowed when [compoundFix] accepts it;
 * - any other edit is reverted locally: rejected substitutions restore the source word, rejected
 *   insertions are dropped, rejected deletions are re-inserted, and failed splits/merges return the
 *   source span. Punctuation and capitalisation produced by the model survive around those reverts.
 *
 * The guard is lexical: it cannot prove that a replacement or a punctuation change is semantically
 * right; the callbacks decide what lexical evidence is sufficient.
 */
object MeaningGuard {
    private val negations = setOf(
        "no", "not", "never", "не", "нет", "ни", "нельзя", "без", "without", "don't", "isn't", "can't", "won't",
    )
    private val numeric = Regex("[+−-]?[0-9]+(?:[.,:/-][0-9]+)*[%₽$€£]?")
    private val symbols = Regex("[%₽$€£]")
    private const val MAX_SHIFT = 16
    private const val TERMINAL = ".?!…"
    private const val OPENING_OR_JOINER = "([{\"'«„“—–-"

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
        compoundFix: ((String, String) -> Boolean)? = null,
    ): Boolean = repair(before, after, spellingFix, protected, compoundFix) == after

    /**
     * Returns the text to commit: [after] when no edit was reverted, otherwise a copy of [after]
     * with disallowed edits reverted locally. [before] is returned only when whole-text invariants
     * fail or the model output cannot be aligned.
     */
    fun repair(
        before: String,
        after: String,
        spellingFix: ((String, String) -> Boolean)? = null,
        protected: (String) -> Boolean = { false },
        compoundFix: ((String, String) -> Boolean)? = null,
    ): String {
        if (after.isBlank() || after.length > before.length * 2 + 64 || "<|" in after) return before
        // Numbers, negations, symbols and internal casing are never the model's to change.
        if (anchors(before) != anchors(after)) return before
        if (numeric.findAll(before).map { it.value }.toList() != numeric.findAll(after).map { it.value }.toList()) {
            return before
        }
        if (symbols.findAll(before).map { it.value }.toList() != symbols.findAll(after).map { it.value }.toList()) {
            return before
        }

        val source = words(before)
        val cleaned = words(after)
        if (source.isEmpty() || cleaned.isEmpty()) return if (source.isEmpty() && cleaned.isEmpty()) after else before
        if (source.indices.all { canDelete(source, it, protected) }) return before

        val ops = align(before, source, cleaned, spellingFix, protected, compoundFix) ?: return before
        val rebuilt = rebuild(after, cleaned, ops)
        return if (rebuilt == after) after else rebuilt
    }

    private sealed interface EditOp
    private data class Keep(val cleanedIndex: Int, val count: Int, val replacement: String? = null) : EditOp
    private data class Skip(val cleanedIndex: Int) : EditOp
    private data class Pending(val token: String, val punctuation: String = "") : EditOp

    /** Aligns source and cleaned tokens. Returns null when the output changed too much to trace. */
    private fun align(
        before: String,
        source: List<MatchResult>,
        cleaned: List<MatchResult>,
        spellingFix: ((String, String) -> Boolean)?,
        protected: (String) -> Boolean,
        compoundFix: ((String, String) -> Boolean)?,
    ): List<EditOp>? {
        val n = source.size
        val m = cleaned.size
        val ops = ArrayList<EditOp>(maxOf(n, m))
        var i = 0
        var j = 0
        while (i < n || j < m) {
            if (i < n && j < m && sameWord(source[i].value, cleaned[j].value)) {
                val beforeWord = source[i].value
                val replacement = if (beforeWord != cleaned[j].value && hasInternalUpper(beforeWord)) beforeWord else null
                ops += Keep(j, 1, replacement)
                i++
                j++
                continue
            }
            if (j >= m) {
                while (i < n) {
                    pendingFor(source, before, i, protected)?.let { ops += it }
                    i++
                }
                break
            }
            if (i >= n) {
                while (j < m) ops += Skip(j++)
                break
            }
            var anchorI = -1
            var anchorJ = -1
            var d = 1
            search@ while (d <= MAX_SHIFT) {
                var di = 0
                while (di <= d) {
                    val dj = d - di
                    val ai = i + di
                    val bj = j + dj
                    if (ai <= n && bj <= m) {
                        if (ai == n && bj == m) {
                            anchorI = ai
                            anchorJ = bj
                            break@search
                        }
                        if (ai < n && bj < m && sameWord(source[ai].value, cleaned[bj].value)) {
                            anchorI = ai
                            anchorJ = bj
                            break@search
                        }
                    }
                    di++
                }
                d++
            }
            if (anchorI < 0) {
                // Too far apart to resynchronise safely: fail closed for the whole output.
                if ((n - i) + (m - j) > 2 * MAX_SHIFT) return null
                reconcile(before, source, cleaned, i, n - i, j, m - j, spellingFix, protected, compoundFix, ops)
                i = n
                j = m
            } else {
                reconcile(before, source, cleaned, i, anchorI - i, j, anchorJ - j, spellingFix, protected, compoundFix, ops)
                i = anchorI
                j = anchorJ
            }
        }
        return ops
    }

    private fun reconcile(
        before: String,
        source: List<MatchResult>,
        cleaned: List<MatchResult>,
        si: Int,
        p: Int,
        cj: Int,
        q: Int,
        spellingFix: ((String, String) -> Boolean)?,
        protected: (String) -> Boolean,
        compoundFix: ((String, String) -> Boolean)?,
        ops: MutableList<EditOp>,
    ) {
        when {
            p == 0 -> for (k in 0 until q) ops += Skip(cj + k)
            q == 0 -> for (k in 0 until p) {
                pendingFor(source, before, si + k, protected)?.let { ops += it }
            }
            p == 1 && q in 2..4 && allowsCompound(source.subList(si, si + 1), cleaned.subList(cj, cj + q), compoundFix, protected) ->
                ops += Keep(cj, q)
            p == 1 && q >= 2 -> {
                ops += Keep(cj, 1, restoreCase(source[si].value, cleaned[cj].value))
                for (k in 1 until q) ops += Skip(cj + k)
            }
            p == 1 && q == 1 -> {
                val from = source[si].value
                val to = cleaned[cj].value
                ops += if (allowsSubstitution(from, to, spellingFix, protected)) {
                    Keep(cj, 1)
                } else {
                    Keep(cj, 1, restoreCase(from, to))
                }
            }
            q == 1 -> {
                // Source tokens that are accepted deletions (fillers, immediate repeats) do not
                // block a substitution or merge of the remaining words.
                val content = (0 until p).filter { !canDelete(source, si + it, protected) }
                when {
                    content.size == 1 -> {
                        val from = source[si + content.single()].value
                        val to = cleaned[cj].value
                        ops += if (allowsSubstitution(from, to, spellingFix, protected)) {
                            Keep(cj, 1)
                        } else {
                            Keep(cj, 1, restoreCase(from, to))
                        }
                    }
                    content.size >= 2 && p in 2..4 &&
                        allowsCompound(source.subList(si, si + p), cleaned.subList(cj, cj + 1), compoundFix, protected) ->
                        ops += Keep(cj, 1)
                    content.isNotEmpty() -> {
                        val first = content.first()
                        val from = source[si + first].value
                        val to = cleaned[cj].value
                        ops += if (allowsSubstitution(from, to, spellingFix, protected)) {
                            Keep(cj, 1)
                        } else {
                            Keep(cj, 1, restoreCase(from, to))
                        }
                        for (k in content.drop(1)) {
                            pendingFor(source, before, si + k, protected)?.let { ops += it }
                        }
                    }
                    else -> ops += Keep(cj, 1, restoreCase(source[si].value, cleaned[cj].value))
                }
            }
            else -> {
                val content = (0 until p).filter { !canDelete(source, si + it, protected) }
                val pairs = minOf(content.size, q)
                for (k in 0 until pairs) {
                    val from = source[si + content[k]].value
                    val to = cleaned[cj + k].value
                    ops += if (allowsSubstitution(from, to, spellingFix, protected)) {
                        Keep(cj + k, 1)
                    } else {
                        Keep(cj + k, 1, restoreCase(from, to))
                    }
                }
                for (k in pairs until content.size) {
                    pendingFor(source, before, si + content[k], protected)?.let { ops += it }
                }
                for (k in pairs until q) ops += Skip(cj + k)
            }
        }
    }

    /**
     * A source token that the model deleted without permission. Commas/colons that followed it
     * in the source are carried along when it is re-inserted before the next kept word.
     */
    private fun pendingFor(
        source: List<MatchResult>,
        before: String,
        index: Int,
        protected: (String) -> Boolean,
    ): Pending? {
        if (canDelete(source, index, protected)) return null
        val token = source[index]
        val next = source.getOrNull(index + 1)
        val punctuation = if (next != null) {
            before.substring(token.range.last + 1, next.range.first).trim().takeWhile { it in ",;:" }
        } else {
            ""
        }
        return Pending(token.value, punctuation)
    }

    private fun allowsSubstitution(
        from: String,
        to: String,
        spellingFix: ((String, String) -> Boolean)?,
        protected: (String) -> Boolean,
    ): Boolean {
        if (from.length > 40 || to.length > 40) return false
        if (from.any(Char::isDigit) || to.any(Char::isDigit)) return false
        if (protected(from) || protected(to)) return false
        if (hasInternalUpper(from) || hasInternalUpper(to)) return false
        return spellingFix?.invoke(from, to) == true
    }

    private fun allowsCompound(
        sourceSpan: List<MatchResult>,
        cleanedSpan: List<MatchResult>,
        compoundFix: ((String, String) -> Boolean)?,
        protected: (String) -> Boolean,
    ): Boolean {
        if (compoundFix == null) return false
        val fromTokens = sourceSpan.map { it.value }
        val toTokens = cleanedSpan.map { it.value }
        if ((fromTokens + toTokens).any { token ->
                token.length > 32 || token.any(Char::isDigit) || protected(token) || hasInternalUpper(token)
            }
        ) return false
        return compoundFix(fromTokens.joinToString(" "), toTokens.joinToString(" "))
    }

    private fun canDelete(source: List<MatchResult>, index: Int, protected: (String) -> Boolean): Boolean {
        val token = source[index].value
        if (protected(token) || hasInternalUpper(token)) return false
        val folded = normalizeApostrophes(fold(token))
        if (folded in negations) return false
        if (folded.any(Char::isDigit) || NumberNormalizer.isNumberWord(folded)) return false
        if (HesitationFilter.isFiller(folded)) return true
        // Only a repeated copy is deletable, never the first occurrence; this keeps a content
        // word "non-deletable" when reconciliation decides what has to be restored.
        val prev = source.getOrNull(index - 1)?.value
        return prev != null && sameWord(prev, token)
    }

    private fun rebuild(after: String, cleaned: List<MatchResult>, ops: List<EditOp>): String {
        val out = StringBuilder(after.length + 16)
        val pending = ArrayList<String>()
        var consumedEnd = 0
        var skippedSinceKeep = false
        var lastWasSkip = false
        for (op in ops) {
            when (op) {
                is Keep -> {
                    val first = cleaned[op.cleanedIndex]
                    val last = cleaned[op.cleanedIndex + op.count - 1]
                    var gap = after.substring(consumedEnd, first.range.first)
                    if (out.isEmpty()) {
                        gap = gap.trimStart { it == ' ' || it == '\t' || it == ',' || it == ';' || it == ':' }
                    } else if (skippedSinceKeep && out.last() in TERMINAL) {
                        val trimmedStart = gap.trimStart()
                        if (trimmedStart.isNotEmpty() && trimmedStart.first() in TERMINAL) {
                            val index = gap.indexOf(trimmedStart.first())
                            gap = gap.removeRange(index, index + 1)
                        }
                    }
                    out.append(gap)
                    if (pending.isNotEmpty()) {
                        if (out.isNotEmpty() && !out.last().isWhitespace() && out.last() !in OPENING_OR_JOINER) out.append(' ')
                        out.append(pending.joinToString(" "))
                        pending.clear()
                        out.append(' ')
                    }
                    out.append(op.replacement ?: after.substring(first.range.first, last.range.last + 1))
                    consumedEnd = last.range.last + 1
                    skippedSinceKeep = false
                    lastWasSkip = false
                }
                is Skip -> {
                    val token = cleaned[op.cleanedIndex]
                    val gap = after.substring(consumedEnd, token.range.first)
                    val trimmed = gap.trim()
                    if (trimmed.isNotEmpty() && trimmed.last() in TERMINAL && trimmed.all { it in ".?!…\"'»)]" }) {
                        out.append(trimmed)
                    }
                    consumedEnd = token.range.last + 1
                    skippedSinceKeep = true
                    lastWasSkip = true
                }
                is Pending -> pending += op.token + op.punctuation
            }
        }
        var suffix = after.substring(consumedEnd)
        if (pending.isNotEmpty()) {
            if (out.isNotEmpty() && !out.last().isWhitespace() && out.last() !in OPENING_OR_JOINER) out.append(' ')
            out.append(pending.joinToString(" "))
            pending.clear()
        }
        if (lastWasSkip && out.isNotEmpty() && out.last() in TERMINAL) {
            val trimmed = suffix.trim()
            if (trimmed.isNotEmpty() && trimmed.first() in TERMINAL && trimmed.all { it in ".?!…\"'»)]" }) suffix = ""
        }
        out.append(suffix)
        return out.toString()
    }

    /** Preserve source capitalisation unless the model token was capitalised and the source was not. */
    private fun restoreCase(source: String, model: String): String {
        if (source.any(Char::isUpperCase)) return source
        val letters = model.filter(Char::isLetter)
        if (letters.isEmpty()) return source
        if (letters.length > 1 && letters.all(Char::isUpperCase)) return source.uppercase(Locale.ROOT)
        if (model.firstOrNull()?.isUpperCase() == true) {
            return source.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        }
        return source
    }

    private fun sameWord(a: String, b: String): Boolean =
        normalizeApostrophes(fold(a)) == normalizeApostrophes(fold(b))

    private fun normalizeApostrophes(text: String) = text.replace('’', '\'')

    /** "US", "USA" and "iPhone" carry meaning in their case; "Hello" at a sentence start does not. */
    private fun hasInternalUpper(token: String): Boolean = token.drop(1).any { it.isUpperCase() }
}
