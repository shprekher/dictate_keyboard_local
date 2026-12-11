/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

/**
 * Splits a long transcript at sentence and paragraph boundaries so the cleanup model never sees a
 * prompt past its context limit. Without this, a long dictation fails the whole cleanup pass and the
 * raw transcript is committed.
 *
 * Each chunk carries the separator that followed it, so the caller can rejoin the model's answers
 * without losing paragraph breaks.
 */
object TranscriptChunker {
    /**
     * Conservative budget: inside the 2,048-token context the GEC checkpoint was trained with, and
     * well inside the 4,096-token context the generic Qwen checkpoints use, even for Russian BPE.
     */
    const val MAX_CHARS = 2_500

    data class Chunk(val text: String, val separatorAfter: String)

    fun chunk(text: String, maxChars: Int = MAX_CHARS): List<Chunk> {
        require(maxChars >= 200) { "Chunk budget is too small" }
        if (text.length <= maxChars) return listOf(Chunk(text, ""))

        val out = mutableListOf<Chunk>()
        val paragraph = Regex("\\n\\s*\\n")
        var cursor = 0
        for (match in paragraph.findAll(text)) {
            addBlock(text.substring(cursor, match.range.first), match.value, out, maxChars)
            cursor = match.range.last + 1
        }
        addBlock(text.substring(cursor), "", out, maxChars)
        return out.ifEmpty { listOf(Chunk(text, "")) }
    }

    private fun addBlock(block: String, separator: String, out: MutableList<Chunk>, maxChars: Int) {
        val trimmed = block.trim()
        if (trimmed.isEmpty()) return
        if (trimmed.length <= maxChars) {
            out += Chunk(trimmed, separator)
            return
        }
        val pieces = mutableListOf<String>()
        for (sentence in Regex("(?<=[.!?…])\\s+").split(trimmed)) {
            if (sentence.isBlank()) continue
            if (sentence.length <= maxChars) pieces += sentence else pieces += hardSplit(sentence, maxChars)
        }
        var current = StringBuilder()
        for (piece in pieces) {
            if (current.isNotEmpty() && current.length + 1 + piece.length > maxChars) {
                out += Chunk(current.toString(), " ")
                current = StringBuilder()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(piece)
        }
        if (current.isNotEmpty()) out += Chunk(current.toString(), separator)
    }

    private fun hardSplit(text: String, maxChars: Int): List<String> {
        val out = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + maxChars, text.length)
            if (end < text.length) {
                val space = text.lastIndexOf(' ', end)
                if (space > start) end = space
            }
            val piece = text.substring(start, end).trim()
            if (piece.isNotEmpty()) out += piece
            start = end
            while (start < text.length && text[start].isWhitespace()) start++
        }
        return out
    }
}
